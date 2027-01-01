package vn.edu.qnu.events.registration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthSession;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.JwtService;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.outbox.OutboxPoller;
import vn.edu.qnu.events.student.OrgClass;
import vn.edu.qnu.events.student.OrgClassRepository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = { "app.scheduling.enabled=false", "spring.datasource.hikari.maximum-pool-size=12" })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RegistrationConcurrencyIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    @Autowired
    private OrgClassRepository orgClassRepository;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private AuthSessionRepository authSessionRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private NamedParameterJdbcTemplate jdbcTemplate;

    @Autowired
    private RegistrationIdempotencyCache idempotencyCache;

    @Autowired
    private OutboxPoller outboxPoller;

    @Autowired
    private DataSource dataSource;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private UUID k49Class1Id;
    private UUID k49Class2Id;
    private UUID ownerId;
    private String encodedDemoPassword;

    private final Set<UUID> createdEventIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdUserIds = ConcurrentHashMap.newKeySet();

    @BeforeEach
    void setUp() {
        idempotencyCache.clear();

        OrgClass class1 = orgClassRepository.findByCode("K49CNTT1").orElseThrow();
        OrgClass class2 = orgClassRepository.findByCode("K49CNTT2").orElseThrow();
        k49Class1Id = class1.getId();
        k49Class2Id = class2.getId();

        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        encodedDemoPassword = passwordEncoder.encode("Demo@12345");
    }

    @AfterEach
    void tearDown() {
        RegistrationItCleanup.cleanup(jdbcTemplate, createdEventIds, createdUserIds);
        createdEventIds.clear();
        createdUserIds.clear();
        idempotencyCache.clear();
    }

    private record StudentIdentity(UUID userId, UUID classId, String token) {
    }

    private record AttemptOutcome(
            StudentIdentity student,
            int httpStatus,
            String registrationId,
            String status,
            UUID poolId,
            Long waitOrder,
            Integer waitPosition,
            boolean alreadyRegistered,
            String errorCode
    ) {
    }

    private record CancelAttemptOutcome(
            StudentIdentity student,
            int httpStatus,
            String registrationId,
            String status,
            String errorCode
    ) {
    }

    private Event createPublishedEvent(String title, int quotaTotal, Set<UUID> audienceClassIds) {
        Instant now = Instant.now();
        Instant startAt = now.plus(1, ChronoUnit.DAYS);
        Instant endAt = startAt.plus(2, ChronoUnit.HOURS);
        Instant deadline = startAt.minus(2, ChronoUnit.HOURS);
        Instant attOpen = startAt.minus(15, ChronoUnit.MINUTES);
        Instant attClose = endAt.plus(30, ChronoUnit.MINUTES);

        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title,
                "Mô tả sự kiện kiểm thử đồng thời",
                "Hội trường A",
                startAt,
                endAt,
                deadline,
                attOpen,
                attClose,
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                quotaTotal,
                "WORKSHOP",
                5,
                audienceClassIds
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(now);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private StudentIdentity createStudentIdentity(String prefix, UUID classId) {
        String shortId = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        UUID userId = UUID.randomUUID();
        String loginId = prefix + "_" + shortId;
        String studentCode = "C_" + shortId;

        AppUser user = appUserRepository.save(new AppUser(
                userId,
                loginId,
                encodedDemoPassword,
                "Student " + loginId,
                studentCode,
                classId,
                Set.of("STUDENT")
        ));
        createdUserIds.add(userId);
        AuthSession session = authSessionRepository.save(new AuthSession(
                null,
                userId,
                Instant.now(),
                Instant.now().plus(1, ChronoUnit.DAYS)
        ));
        String token = jwtService.createToken(
                user.getId(),
                session.getId(),
                List.of("STUDENT"),
                classId,
                session.getExpiresAt()
        );
        return new StudentIdentity(userId, classId, token);
    }

    private List<StudentIdentity> createStudents(String prefix, UUID classId, int count) {
        List<StudentIdentity> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(createStudentIdentity(prefix, classId));
        }
        return list;
    }

    private UUID insertPool(
            UUID eventId,
            String scopeType,
            String scopeRef,
            int capacity,
            int priority,
            boolean allowOverflow,
            boolean mandatory,
            Instant reservedUntil
    ) {
        UUID poolId = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO event_pools (
                            id, event_id, scope_type, scope_ref, capacity, used,
                            priority, allow_overflow, is_mandatory, reserved_until
                        ) VALUES (
                            :id, :eventId, :scopeType, :scopeRef, :capacity, 0,
                            :priority, :allowOverflow, :mandatory, :reservedUntil
                        )
                        """,
                new MapSqlParameterSource()
                        .addValue("id", poolId, Types.OTHER)
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("scopeType", scopeType, Types.VARCHAR)
                        .addValue("scopeRef", scopeRef, Types.VARCHAR)
                        .addValue("capacity", capacity, Types.INTEGER)
                        .addValue("priority", priority, Types.INTEGER)
                        .addValue("allowOverflow", allowOverflow, Types.BOOLEAN)
                        .addValue("mandatory", mandatory, Types.BOOLEAN)
                        .addValue("reservedUntil", reservedUntil != null ? Timestamp.from(reservedUntil) : null, Types.TIMESTAMP)
        );
        return poolId;
    }

    private int queryPoolUsed(UUID poolId) {
        Integer used = jdbcTemplate.queryForObject(
                "SELECT used FROM event_pools WHERE id = :id",
                new MapSqlParameterSource("id", poolId),
                Integer.class
        );
        return used != null ? used : 0;
    }

    private int queryEventRegisteredCount(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT registered_count FROM events WHERE id = :id",
                new MapSqlParameterSource("id", eventId),
                Integer.class
        );
        return count != null ? count : 0;
    }

    private long queryEventNextWaitOrder(UUID eventId) {
        Long value = jdbcTemplate.queryForObject(
                "SELECT next_wait_order FROM events WHERE id = :id",
                new MapSqlParameterSource("id", eventId),
                Long.class
        );
        return value != null ? value : 0L;
    }

    private int queryRegistrationCountByStatusAndPool(UUID eventId, String status, UUID poolId) {
        Integer count = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM registrations
                        WHERE event_id = :eventId
                          AND status = :status
                          AND pool_id = :poolId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("status", status, Types.VARCHAR)
                        .addValue("poolId", poolId, Types.OTHER),
                Integer.class
        );
        return count != null ? count : 0;
    }

    private int queryCreateAuditCount(UUID eventId, UUID studentId) {
        Integer count = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM audit_logs
                        WHERE actor_id = :studentId
                          AND action = 'REGISTRATION_CREATE'
                          AND target_type = 'REGISTRATION'
                          AND outcome = 'SUCCESS'
                          AND details->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource()
                        .addValue("studentId", studentId, Types.OTHER)
                        .addValue("eventId", eventId.toString(), Types.VARCHAR),
                Integer.class
        );
        return count != null ? count : 0;
    }

    private void drainOutbox() {
        int iterations = 0;
        while (outboxPoller.pollOnce() > 0 && iterations++ < 20) {
            // drain all due batches so earlier PENDING rows in shared DB cannot starve assertions
        }
    }

    private int queryCancelAuditCount(UUID eventId, String outcome, String reasonCode) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId.toString(), Types.VARCHAR)
                .addValue("outcome", outcome, Types.VARCHAR);
        String reasonCondition;
        if (reasonCode == null) {
            reasonCondition = "AND reason_code IS NULL";
        } else {
            params.addValue("reasonCode", reasonCode, Types.VARCHAR);
            reasonCondition = "AND reason_code = :reasonCode";
        }
        Integer count = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM audit_logs
                        WHERE action = 'REGISTRATION_CANCEL'
                          AND outcome = :outcome
                          AND details->>'eventId' = :eventId
                        """ + reasonCondition,
                params,
                Integer.class
        );
        return count != null ? count : 0;
    }

    private List<Map<String, Object>> queryPromotedAudits(UUID eventId) {
        return jdbcTemplate.queryForList("""
                        SELECT actor_id,
                               actor_role,
                               target_id,
                               outcome,
                               details->>'promotedStudentId' AS promoted_student_id,
                               details->>'previousWaitOrder' AS previous_wait_order
                        FROM audit_logs
                        WHERE action = 'WAITLIST_PROMOTED'
                          AND details->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId.toString())
        );
    }

    private List<Map<String, Object>> querySkippedAudits(UUID eventId) {
        return jdbcTemplate.queryForList("""
                        SELECT actor_id,
                               actor_role,
                               target_id,
                               outcome,
                               reason_code,
                               details->>'candidateStudentId' AS candidate_student_id
                        FROM audit_logs
                        WHERE action = 'WAITLIST_PROMOTE_SKIPPED'
                          AND details->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId.toString())
        );
    }

    private List<Map<String, Object>> queryNotifyWaitlistOutboxRows(UUID eventId) {
        return jdbcTemplate.queryForList("""
                        SELECT status,
                               payload->>'userId' AS user_id,
                               payload->>'registrationId' AS registration_id,
                               payload->>'poolId' AS pool_id
                        FROM outbox_events
                        WHERE event_type = 'NOTIFY_WAITLIST_PROMOTED'
                          AND payload->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId.toString())
        );
    }

    private List<Map<String, Object>> queryWaitlistNotifications(UUID eventId) {
        return jdbcTemplate.queryForList("""
                        SELECT user_id::text AS user_id,
                               payload->>'registrationId' AS registration_id
                        FROM notifications
                        WHERE type = 'NOTIFY_WAITLIST_PROMOTED'
                          AND payload->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId.toString())
        );
    }

    private List<CancelAttemptOutcome> runConcurrentCancels(
            UUID eventId,
            List<StudentIdentity> students,
            String sharedIdempotencyKey,
            int threadPoolSize
    ) throws Exception {
        int totalRequests = students.size();
        ExecutorService executor = Executors.newFixedThreadPool(threadPoolSize);
        CountDownLatch readyLatch = new CountDownLatch(totalRequests);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(totalRequests);
        ConcurrentLinkedQueue<CancelAttemptOutcome> outcomes = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();

        try {
            for (StudentIdentity student : students) {
                executor.submit(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();

                        MockHttpServletRequestBuilder request = delete("/api/v1/events/" + eventId + "/registrations/me")
                                .header("Authorization", "Bearer " + student.token())
                                .header("X-Request-Id", "it-del-" + UUID.randomUUID());
                        if (sharedIdempotencyKey != null) {
                            request.header("Idempotency-Key", sharedIdempotencyKey);
                        }

                        MvcResult result = mockMvc.perform(request).andReturn();
                        int httpStatus = result.getResponse().getStatus();
                        String rawBody = result.getResponse().getContentAsString();
                        JsonNode body = objectMapper.readTree(rawBody);

                        String regId = body.hasNonNull("id") ? body.get("id").asText() : null;
                        String status = body.hasNonNull("status") ? body.get("status").asText() : null;
                        String errorCode = body.hasNonNull("code") ? body.get("code").asText() : null;

                        outcomes.add(new CancelAttemptOutcome(
                                student,
                                httpStatus,
                                regId,
                                status,
                                errorCode
                        ));
                    } catch (Throwable t) {
                        errors.add(t);
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }

            assertThat(readyLatch.await(15, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();
            assertThat(doneLatch.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        assertThat(errors).isEmpty();
        return List.copyOf(outcomes);
    }

    private List<AttemptOutcome> runConcurrentRegistrations(
            UUID eventId,
            List<StudentIdentity> students,
            String sharedIdempotencyKey,
            int threadPoolSize
    ) throws Exception {
        int totalRequests = students.size();
        ExecutorService executor = Executors.newFixedThreadPool(threadPoolSize);
        CountDownLatch readyLatch = new CountDownLatch(totalRequests);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(totalRequests);
        ConcurrentLinkedQueue<AttemptOutcome> outcomes = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();

        try {
            for (StudentIdentity student : students) {
                executor.submit(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();

                        MockHttpServletRequestBuilder request = post("/api/v1/events/" + eventId + "/registrations")
                                .header("Authorization", "Bearer " + student.token())
                                .header("X-Request-Id", "it-" + UUID.randomUUID());
                        if (sharedIdempotencyKey != null) {
                            request.header("Idempotency-Key", sharedIdempotencyKey);
                        }

                        MvcResult result = mockMvc.perform(request).andReturn();
                        int httpStatus = result.getResponse().getStatus();
                        String rawBody = result.getResponse().getContentAsString();
                        JsonNode body = objectMapper.readTree(rawBody);

                        String regId = body.hasNonNull("id") ? body.get("id").asText() : null;
                        String status = body.hasNonNull("status") ? body.get("status").asText() : null;
                        UUID poolId = body.hasNonNull("poolId") ? UUID.fromString(body.get("poolId").asText()) : null;
                        Long waitOrder = body.hasNonNull("waitOrder") ? body.get("waitOrder").asLong() : null;
                        Integer waitPosition = body.hasNonNull("waitPosition") ? body.get("waitPosition").asInt() : null;
                        boolean alreadyRegistered = body.hasNonNull("alreadyRegistered")
                                && body.get("alreadyRegistered").asBoolean();
                        String errorCode = body.hasNonNull("code") ? body.get("code").asText() : null;

                        outcomes.add(new AttemptOutcome(
                                student,
                                httpStatus,
                                regId,
                                status,
                                poolId,
                                waitOrder,
                                waitPosition,
                                alreadyRegistered,
                                errorCode
                        ));
                    } catch (Throwable t) {
                        errors.add(t);
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }

            assertThat(readyLatch.await(15, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();
            assertThat(doneLatch.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        assertThat(errors).isEmpty();
        return List.copyOf(outcomes);
    }

    @Test
    @DisplayName("C1.1: 2 SV tranh suất cuối của event_pool (capacity=1) -> 1 REGISTERED, 1 WAITING_LIST, không oversell")
    void c1_twoStudentsRaceForLastSeatInPool() throws Exception {
        Event event = createPublishedEvent("C1 Two Students Last Seat Pool", 1, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, false, null);

        List<StudentIdentity> racers = createStudents("c1_two", k49Class1Id, 2);
        List<AttemptOutcome> outcomes = runConcurrentRegistrations(event.getId(), racers, null, 2);

        assertThat(outcomes).hasSize(2);
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(201);
            assertThat(o.alreadyRegistered()).isFalse();
            assertThat(o.poolId()).isEqualTo(p1);
            assertThat(o.errorCode()).isNull();
        });

        List<AttemptOutcome> registered = outcomes.stream()
                .filter(o -> "REGISTERED".equals(o.status()))
                .toList();
        List<AttemptOutcome> waitlisted = outcomes.stream()
                .filter(o -> "WAITING_LIST".equals(o.status()))
                .toList();

        assertThat(registered).hasSize(1);
        assertThat(registered.get(0).waitOrder()).isNull();
        assertThat(registered.get(0).waitPosition()).isNull();

        assertThat(waitlisted).hasSize(1);
        assertThat(waitlisted.get(0).waitOrder()).isEqualTo(1L);
        assertThat(waitlisted.get(0).waitPosition()).isEqualTo(1);

        assertThat(queryPoolUsed(p1)).isEqualTo(1);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(1);
        assertThat(queryEventNextWaitOrder(event.getId())).isEqualTo(1L);
        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(2L);
    }

    @Test
    @DisplayName("C1.2: 10 SV burst tranh suất cuối cùng của event_pool (capacity=3, đã giữ 2) -> 1 REGISTERED, 9 WAITING_LIST FIFO")
    void c1_tenStudentsBurstRaceForFinalRemainingSeatInPool() throws Exception {
        Event event = createPublishedEvent("C1 Ten Students Burst Last Seat", 3, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 3, 1, false, false, null);

        // Pre-fill 2 seats sequentially leaving 1 final seat in P1
        List<StudentIdentity> prefill = createStudents("c1_pre", k49Class1Id, 2);
        for (StudentIdentity s : prefill) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"))
                    .andExpect(jsonPath("$.poolId").value(p1.toString()));
        }
        assertThat(queryPoolUsed(p1)).isEqualTo(2);

        List<StudentIdentity> racers = createStudents("c1_burst", k49Class1Id, 10);
        List<AttemptOutcome> outcomes = runConcurrentRegistrations(event.getId(), racers, null, 10);

        assertThat(outcomes).hasSize(10);
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(201);
            assertThat(o.alreadyRegistered()).isFalse();
            assertThat(o.poolId()).isEqualTo(p1);
            assertThat(o.errorCode()).isNull();
        });

        List<AttemptOutcome> registered = outcomes.stream()
                .filter(o -> "REGISTERED".equals(o.status()))
                .toList();
        List<AttemptOutcome> waitlisted = outcomes.stream()
                .filter(o -> "WAITING_LIST".equals(o.status()))
                .toList();

        assertThat(registered).hasSize(1);
        assertThat(waitlisted).hasSize(9);
        assertThat(waitlisted.stream().map(AttemptOutcome::waitOrder).toList())
                .containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, 9).boxed().toList());

        AttemptOutcome firstWait = waitlisted.stream()
                .filter(o -> Long.valueOf(1L).equals(o.waitOrder()))
                .findFirst()
                .orElseThrow();
        AttemptOutcome lastWait = waitlisted.stream()
                .filter(o -> Long.valueOf(9L).equals(o.waitOrder()))
                .findFirst()
                .orElseThrow();

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + firstWait.student().token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitOrder").value(1))
                .andExpect(jsonPath("$.waitPosition").value(1));

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + lastWait.student().token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitOrder").value(9))
                .andExpect(jsonPath("$.waitPosition").value(9));

        assertThat(queryPoolUsed(p1)).isEqualTo(3);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(3);
        assertThat(queryEventNextWaitOrder(event.getId())).isEqualTo(9L);
        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(12L);
    }

    @Test
    @DisplayName("C4.1: Pool còn chỗ nhưng events.quota_total đã đầy -> WAITING_LIST đúng pool, không trả 409 CAPACITY_FULL")
    void c4_poolHasRoomButEventQuotaTotalAlreadyFullTransitionsToWaitingList() throws Exception {
        Event event = createPublishedEvent("C4 Sequential Quota Total Full", 2, Set.of(k49Class1Id, k49Class2Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, false, null);
        UUID p2 = insertPool(event.getId(), "LOP", "K49CNTT2", 2, 2, false, false, null);

        List<StudentIdentity> class1Students = createStudents("c4_seq1", k49Class1Id, 2);
        for (StudentIdentity s : class1Students) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"))
                    .andExpect(jsonPath("$.poolId").value(p1.toString()));
        }

        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(2);
        assertThat(queryPoolUsed(p1)).isEqualTo(2);
        assertThat(queryPoolUsed(p2)).isEqualTo(0);

        StudentIdentity class2Student = createStudentIdentity("c4_seq2", k49Class2Id);
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + class2Student.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(p2.toString()))
                .andExpect(jsonPath("$.waitOrder").value(1))
                .andExpect(jsonPath("$.waitPosition").value(1))
                .andExpect(jsonPath("$.alreadyRegistered").value(false));

        assertThat(queryPoolUsed(p1)).isEqualTo(2);
        assertThat(queryPoolUsed(p2)).isEqualTo(0);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(2);
        assertThat(queryEventNextWaitOrder(event.getId())).isEqualTo(1L);
    }

    @Test
    @DisplayName("C4.2: Multi-pool concurrent race với quota_total=3 (P1 cap=3, P2 cap=3) -> 3 REGISTERED, 9 WAITING_LIST, không rò rỉ pool.used")
    void c4_concurrentMultiPoolRaceAgainstTightEventQuotaTotal() throws Exception {
        Event event = createPublishedEvent("C4 Concurrent Multi-Pool Quota Ceiling", 3, Set.of(k49Class1Id, k49Class2Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 3, 1, false, false, null);
        UUID p2 = insertPool(event.getId(), "LOP", "K49CNTT2", 3, 2, false, false, null);

        List<StudentIdentity> class1Racers = createStudents("c4_c1", k49Class1Id, 6);
        List<StudentIdentity> class2Racers = createStudents("c4_c2", k49Class2Id, 6);
        List<StudentIdentity> interleaved = new ArrayList<>(12);
        for (int i = 0; i < 6; i++) {
            interleaved.add(class1Racers.get(i));
            interleaved.add(class2Racers.get(i));
        }

        List<AttemptOutcome> outcomes = runConcurrentRegistrations(event.getId(), interleaved, null, 12);

        assertThat(outcomes).hasSize(12);
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(201);
            assertThat(o.alreadyRegistered()).isFalse();
            assertThat(o.errorCode()).isNull();
        });

        List<AttemptOutcome> registered = outcomes.stream()
                .filter(o -> "REGISTERED".equals(o.status()))
                .toList();
        List<AttemptOutcome> waitlisted = outcomes.stream()
                .filter(o -> "WAITING_LIST".equals(o.status()))
                .toList();

        assertThat(registered).hasSize(3);
        assertThat(waitlisted).hasSize(9);
        assertThat(waitlisted.stream().map(AttemptOutcome::waitOrder).toList())
                .containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, 9).boxed().toList());

        assertThat(waitlisted).allSatisfy(o -> {
            UUID expectedPool = k49Class1Id.equals(o.student().classId()) ? p1 : p2;
            assertThat(o.poolId()).isEqualTo(expectedPool);
        });

        int p1Used = queryPoolUsed(p1);
        int p2Used = queryPoolUsed(p2);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(3);
        assertThat(p1Used + p2Used).isEqualTo(3);
        assertThat(p1Used).isEqualTo(queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p1));
        assertThat(p2Used).isEqualTo(queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p2));
        assertThat(queryEventNextWaitOrder(event.getId())).isEqualTo(9L);
    }

    @Test
    @DisplayName("C5.1: Mandatory pool (allow_overflow=false) đầy dưới tải đồng thời -> WAITING_LIST đúng pool, không mượn pool phụ")
    void c5_concurrentMandatoryNoOverflowPoolNeverBorrowsFromFallbackPools() throws Exception {
        Event event = createPublishedEvent("C5 Isolated Mandatory No Overflow", 20, Set.of(k49Class1Id, k49Class2Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, true, null);
        UUID p2 = insertPool(event.getId(), "KHOA", "Khoa Công nghệ Thông tin", 8, 2, true, false, null);
        UUID p3 = insertPool(event.getId(), "ALL", "ALL", 10, 3, true, false, null);

        List<StudentIdentity> racers = createStudents("c5_iso", k49Class1Id, 12);
        List<AttemptOutcome> outcomes = runConcurrentRegistrations(event.getId(), racers, null, 12);

        assertThat(outcomes).hasSize(12);
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(201);
            assertThat(o.alreadyRegistered()).isFalse();
            assertThat(o.poolId()).isEqualTo(p1);
            assertThat(o.errorCode()).isNull();
        });

        List<AttemptOutcome> registered = outcomes.stream()
                .filter(o -> "REGISTERED".equals(o.status()))
                .toList();
        List<AttemptOutcome> waitlisted = outcomes.stream()
                .filter(o -> "WAITING_LIST".equals(o.status()))
                .toList();

        assertThat(registered).hasSize(2);
        assertThat(waitlisted).hasSize(10);
        assertThat(waitlisted.stream().map(AttemptOutcome::waitOrder).toList())
                .containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, 10).boxed().toList());

        assertThat(queryPoolUsed(p1)).isEqualTo(2);
        assertThat(queryPoolUsed(p2)).isEqualTo(0);
        assertThat(queryPoolUsed(p3)).isEqualTo(0);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(2);
        assertThat(queryEventNextWaitOrder(event.getId())).isEqualTo(10L);
    }

    @Test
    @DisplayName("C5.2: Race hỗn hợp: K49CNTT1 mandatory dừng tại P1 trong khi K49CNTT2 được overflow P2 -> P3")
    void c5_mixedConcurrentRaceMandatoryStopsWhileOverflowClassBorrows() throws Exception {
        Event event = createPublishedEvent("C5 Mixed Mandatory And Overflow Race", 6, Set.of(k49Class1Id, k49Class2Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, true, null);
        UUID p2 = insertPool(event.getId(), "KHOA", "Khoa Công nghệ Thông tin", 2, 2, true, false, null);
        UUID p3 = insertPool(event.getId(), "ALL", "ALL", 2, 3, true, false, null);

        List<StudentIdentity> class1Racers = createStudents("c5_m1", k49Class1Id, 6);
        List<StudentIdentity> class2Racers = createStudents("c5_m2", k49Class2Id, 6);
        List<StudentIdentity> interleaved = new ArrayList<>(12);
        for (int i = 0; i < 6; i++) {
            interleaved.add(class1Racers.get(i));
            interleaved.add(class2Racers.get(i));
        }

        List<AttemptOutcome> outcomes = runConcurrentRegistrations(event.getId(), interleaved, null, 12);

        assertThat(outcomes).hasSize(12);
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(201);
            assertThat(o.alreadyRegistered()).isFalse();
            assertThat(o.errorCode()).isNull();
        });

        List<AttemptOutcome> class1Outcomes = outcomes.stream()
                .filter(o -> k49Class1Id.equals(o.student().classId()))
                .toList();
        List<AttemptOutcome> class2Outcomes = outcomes.stream()
                .filter(o -> k49Class2Id.equals(o.student().classId()))
                .toList();

        assertThat(class1Outcomes).hasSize(6);
        assertThat(class1Outcomes).allSatisfy(o -> assertThat(o.poolId()).isEqualTo(p1));
        assertThat(class1Outcomes.stream().filter(o -> "REGISTERED".equals(o.status())).count()).isEqualTo(2);
        assertThat(class1Outcomes.stream().filter(o -> "WAITING_LIST".equals(o.status())).count()).isEqualTo(4);

        assertThat(class2Outcomes).hasSize(6);
        assertThat(class2Outcomes.stream()
                .filter(o -> "REGISTERED".equals(o.status()) && p2.equals(o.poolId())).count()).isEqualTo(2);
        assertThat(class2Outcomes.stream()
                .filter(o -> "REGISTERED".equals(o.status()) && p3.equals(o.poolId())).count()).isEqualTo(2);
        assertThat(class2Outcomes.stream()
                .filter(o -> "WAITING_LIST".equals(o.status()) && p2.equals(o.poolId())).count()).isEqualTo(2);

        List<AttemptOutcome> allWaitlisted = outcomes.stream()
                .filter(o -> "WAITING_LIST".equals(o.status()))
                .toList();
        assertThat(allWaitlisted).hasSize(6);
        assertThat(allWaitlisted.stream().map(AttemptOutcome::waitOrder).toList())
                .containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, 6).boxed().toList());

        assertThat(queryPoolUsed(p1)).isEqualTo(2);
        assertThat(queryPoolUsed(p2)).isEqualTo(2);
        assertThat(queryPoolUsed(p3)).isEqualTo(2);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(6);
        assertThat(queryEventNextWaitOrder(event.getId())).isEqualTo(6L);
    }

    @Test
    @DisplayName("C6.1: Double-click 10 request song song kèm Idempotency-Key trên pool còn chỗ -> 1x201 + 9x200 alreadyRegistered=true, used=1, 1 audit")
    void c6_doubleClickWithIdempotencyKeyOnPoolRegisteredIsIdempotent() throws Exception {
        Event event = createPublishedEvent("C6 Double Click Pool Registered", 5, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 5, 1, false, false, null);

        StudentIdentity student = createStudentIdentity("c6_reg", k49Class1Id);
        String idempotencyKey = "idem-c6-reg-" + UUID.randomUUID();
        List<AttemptOutcome> outcomes = runConcurrentRegistrations(
                event.getId(),
                Collections.nCopies(10, student),
                idempotencyKey,
                10
        );

        assertThat(outcomes).hasSize(10);
        List<AttemptOutcome> created = outcomes.stream()
                .filter(o -> o.httpStatus() == 201 && !o.alreadyRegistered())
                .toList();
        List<AttemptOutcome> replayed = outcomes.stream()
                .filter(o -> o.httpStatus() == 200 && o.alreadyRegistered())
                .toList();

        assertThat(created).hasSize(1);
        assertThat(replayed).hasSize(9);

        String expectedId = created.get(0).registrationId();
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.registrationId()).isEqualTo(expectedId);
            assertThat(o.status()).isEqualTo("REGISTERED");
            assertThat(o.poolId()).isEqualTo(p1);
            assertThat(o.errorCode()).isNull();
        });

        assertThat(queryPoolUsed(p1)).isEqualTo(1);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(1);
        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(1L);
        assertThat(queryCreateAuditCount(event.getId(), student.userId())).isEqualTo(1);
    }

    @Test
    @DisplayName("C6.2: Double-click 10 request song song kèm Idempotency-Key khi pool đầy (WAITING_LIST) -> giữ nguyên waitOrder=1, 1 audit")
    void c6_doubleClickWithIdempotencyKeyOnPoolWaitingListPreservesWaitOrder() throws Exception {
        Event event = createPublishedEvent("C6 Double Click Pool Waitlist With Key", 1, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, false, null);

        StudentIdentity holder = createStudentIdentity("c6_hold1", k49Class1Id);
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holder.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        StudentIdentity target = createStudentIdentity("c6_wait_k", k49Class1Id);
        String idempotencyKey = "idem-c6-wait-" + UUID.randomUUID();
        List<AttemptOutcome> outcomes = runConcurrentRegistrations(
                event.getId(),
                Collections.nCopies(10, target),
                idempotencyKey,
                10
        );

        assertThat(outcomes).hasSize(10);
        List<AttemptOutcome> created = outcomes.stream()
                .filter(o -> o.httpStatus() == 201 && !o.alreadyRegistered())
                .toList();
        List<AttemptOutcome> replayed = outcomes.stream()
                .filter(o -> o.httpStatus() == 200 && o.alreadyRegistered())
                .toList();

        assertThat(created).hasSize(1);
        assertThat(replayed).hasSize(9);

        String expectedId = created.get(0).registrationId();
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.registrationId()).isEqualTo(expectedId);
            assertThat(o.status()).isEqualTo("WAITING_LIST");
            assertThat(o.poolId()).isEqualTo(p1);
            assertThat(o.waitOrder()).isEqualTo(1L);
            assertThat(o.waitPosition()).isEqualTo(1);
            assertThat(o.errorCode()).isNull();
        });

        assertThat(queryPoolUsed(p1)).isEqualTo(1);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(1);
        assertThat(queryEventNextWaitOrder(event.getId())).isEqualTo(1L);
        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(2L);
        assertThat(queryCreateAuditCount(event.getId(), target.userId())).isEqualTo(1);
    }

    @Test
    @DisplayName("C6.3: Double-click 10 request song song KHÔNG Idempotency-Key khi pool đầy (WAITING_LIST) -> giữ nguyên waitOrder=1, 1 audit")
    void c6_doubleClickWithoutIdempotencyKeyOnPoolWaitingListPreservesWaitOrder() throws Exception {
        Event event = createPublishedEvent("C6 Double Click Pool Waitlist No Key", 1, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, false, null);

        StudentIdentity holder = createStudentIdentity("c6_hold2", k49Class1Id);
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holder.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        StudentIdentity target = createStudentIdentity("c6_wait_nok", k49Class1Id);
        List<AttemptOutcome> outcomes = runConcurrentRegistrations(
                event.getId(),
                Collections.nCopies(10, target),
                null,
                10
        );

        assertThat(outcomes).hasSize(10);
        List<AttemptOutcome> created = outcomes.stream()
                .filter(o -> o.httpStatus() == 201 && !o.alreadyRegistered())
                .toList();
        List<AttemptOutcome> replayed = outcomes.stream()
                .filter(o -> o.httpStatus() == 200 && o.alreadyRegistered())
                .toList();

        assertThat(created).hasSize(1);
        assertThat(replayed).hasSize(9);

        String expectedId = created.get(0).registrationId();
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.registrationId()).isEqualTo(expectedId);
            assertThat(o.status()).isEqualTo("WAITING_LIST");
            assertThat(o.poolId()).isEqualTo(p1);
            assertThat(o.waitOrder()).isEqualTo(1L);
            assertThat(o.waitPosition()).isEqualTo(1);
            assertThat(o.errorCode()).isNull();
        });

        assertThat(queryEventNextWaitOrder(event.getId())).isEqualTo(1L);
        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(2L);
        assertThat(queryCreateAuditCount(event.getId(), target.userId())).isEqualTo(1);
    }

    @Test
    @DisplayName("C2.1: 2 SV REGISTERED hủy đồng thời cùng pool -> đôn 2 người chờ khác nhau theo FIFO, đúng quota, audit & 2 outbox -> notifications")
    void c2_concurrentCancelsInSamePoolPromoteDistinctWaitlistStudentsFifo() throws Exception {
        Event event = createPublishedEvent("C2 Concurrent Cancel Promote", 2, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, true, null);

        List<StudentIdentity> holders = createStudents("c2_hold", k49Class1Id, 2);
        List<StudentIdentity> waiters = createStudents("c2_wait", k49Class1Id, 3);

        List<String> holderRegIds = new ArrayList<>();
        for (StudentIdentity h : holders) {
            MvcResult res = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + h.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"))
                    .andReturn();
            holderRegIds.add(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText());
        }
        for (int i = 0; i < waiters.size(); i++) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + waiters.get(i).token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                    .andExpect(jsonPath("$.waitOrder").value(i + 1));
        }

        List<CancelAttemptOutcome> cancelOutcomes = runConcurrentCancels(event.getId(), holders, null, 2);
        assertThat(cancelOutcomes).hasSize(2);
        assertThat(cancelOutcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(200);
            assertThat(o.status()).isEqualTo("CANCELLED");
            assertThat(o.errorCode()).isNull();
        });
        assertThat(cancelOutcomes)
                .extracting(CancelAttemptOutcome::registrationId)
                .containsExactlyInAnyOrderElementsOf(holderRegIds);

        for (StudentIdentity h : holders) {
            mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", "Bearer " + h.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
        }

        // W1 & W2 both promoted to REGISTERED (waitOrder cleared); W3 remains WAITING_LIST at position 1
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + waiters.get(0).token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()))
                .andExpect(jsonPath("$.waitOrder").doesNotExist());
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + waiters.get(1).token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()))
                .andExpect(jsonPath("$.waitOrder").doesNotExist());
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + waiters.get(2).token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitPosition").value(1));

        assertThat(queryPoolUsed(p1)).isEqualTo(2);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(2);
        assertThat(queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p1)).isEqualTo(2);

        assertThat(queryCancelAuditCount(event.getId(), "SUCCESS", null)).isEqualTo(2);
        List<Map<String, Object>> promotedAudits = queryPromotedAudits(event.getId());
        assertThat(promotedAudits).hasSize(2);
        assertThat(promotedAudits).allSatisfy(row -> {
            assertThat(row.get("actor_id")).isNull();
            assertThat(row.get("actor_role")).isEqualTo("SYSTEM");
            assertThat(row.get("outcome")).isEqualTo("SUCCESS");
        });
        assertThat(promotedAudits)
                .extracting(r -> String.valueOf(r.get("promoted_student_id")))
                .containsExactlyInAnyOrder(waiters.get(0).userId().toString(), waiters.get(1).userId().toString());
        assertThat(promotedAudits)
                .extracting(r -> String.valueOf(r.get("previous_wait_order")))
                .containsExactlyInAnyOrder("1", "2");

        drainOutbox();

        List<Map<String, Object>> outboxRows = queryNotifyWaitlistOutboxRows(event.getId());
        assertThat(outboxRows).hasSize(2);
        assertThat(outboxRows).allSatisfy(row -> assertThat(row.get("status")).isEqualTo("PROCESSED"));
        assertThat(outboxRows)
                .extracting(r -> String.valueOf(r.get("user_id")))
                .containsExactlyInAnyOrder(waiters.get(0).userId().toString(), waiters.get(1).userId().toString());

        List<Map<String, Object>> notifications = queryWaitlistNotifications(event.getId());
        assertThat(notifications)
                .extracting(r -> String.valueOf(r.get("user_id")))
                .containsExactlyInAnyOrder(waiters.get(0).userId().toString(), waiters.get(1).userId().toString());
    }

    @Test
    @DisplayName("C2.2: FOR UPDATE SKIP LOCKED bỏ qua W1 đang bị khóa row lock bởi TX khác và đôn W2 ngay lập tức")
    void cancelSkipsRowLockedWaitlistCandidateUsingSkipLocked() throws Exception {
        Event event = createPublishedEvent("C2 Direct SKIP LOCKED", 1, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);

        StudentIdentity holder = createStudentIdentity("skip_hold", k49Class1Id);
        StudentIdentity w1 = createStudentIdentity("skip_w1", k49Class1Id);
        StudentIdentity w2 = createStudentIdentity("skip_w2", k49Class1Id);

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holder.token()))
                .andExpect(status().isCreated());
        MvcResult w1Res = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w1.token()))
                .andExpect(status().isCreated())
                .andReturn();
        UUID w1RegId = UUID.fromString(objectMapper.readTree(w1Res.getResponse().getContentAsString()).get("id").asText());
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w2.token()))
                .andExpect(status().isCreated());

        try (Connection lockConn = dataSource.getConnection()) {
            lockConn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = lockConn.prepareStatement(
                        "SELECT id FROM registrations WHERE id = ? FOR UPDATE"
                )) {
                    ps.setObject(1, w1RegId);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertThat(rs.next()).isTrue();
                    }
                }

                // While lockConn holds FOR UPDATE on w1RegId, cancel must NOT block/deadlock and must promote w2!
                mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                                .header("Authorization", "Bearer " + holder.token()))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("CANCELLED"));
            } finally {
                lockConn.rollback();
            }
        }

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w1.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"));
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w2.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()));

        assertThat(queryPoolUsed(p1)).isEqualTo(1);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("C2.3: Race hỗn hợp Cancel (REGISTERED + WAITING_LIST) và Register mới cùng lúc -> 0 deadlock, bất biến DB khớp")
    void concurrentCancelsAndRegistrationsPreservePoolAndEventInvariants() throws Exception {
        Event event = createPublishedEvent("C2 Mixed Cancel Register Race", 6, Set.of(k49Class1Id, k49Class2Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 4, 1, false, true, null);
        UUID p2 = insertPool(event.getId(), "LOP", "K49CNTT2", 2, 2, false, true, null);

        List<StudentIdentity> p1Holders = createStudents("mix_p1h", k49Class1Id, 4);
        List<StudentIdentity> p2Holders = createStudents("mix_p2h", k49Class2Id, 2);
        List<StudentIdentity> p1Waiters = createStudents("mix_p1w", k49Class1Id, 4);
        List<StudentIdentity> p2Waiters = createStudents("mix_p2w", k49Class2Id, 2);

        for (StudentIdentity s : p1Holders) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"));
        }
        for (StudentIdentity s : p2Holders) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"));
        }
        for (StudentIdentity s : p1Waiters) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("WAITING_LIST"));
        }
        for (StudentIdentity s : p2Waiters) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("WAITING_LIST"));
        }

        List<StudentIdentity> freshP1 = createStudents("mix_new1", k49Class1Id, 2);
        List<StudentIdentity> freshP2 = createStudents("mix_new2", k49Class2Id, 2);

        List<Runnable> tasks = new ArrayList<>();
        // 3 P1 REGISTERED cancels, 1 P2 REGISTERED cancel, 2 P1 WAITING_LIST cancels, 4 new POSTs
        for (int i = 0; i < 3; i++) {
            StudentIdentity s = p1Holders.get(i);
            tasks.add(() -> {
                try {
                    int code = mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                                    .header("Authorization", "Bearer " + s.token()))
                            .andReturn().getResponse().getStatus();
                    assertThat(code).isEqualTo(200);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }
        tasks.add(() -> {
            try {
                int code = mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                                .header("Authorization", "Bearer " + p2Holders.get(0).token()))
                        .andReturn().getResponse().getStatus();
                assertThat(code).isEqualTo(200);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        for (int i = 2; i < 4; i++) {
            StudentIdentity s = p1Waiters.get(i);
            tasks.add(() -> {
                try {
                    int code = mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                                    .header("Authorization", "Bearer " + s.token()))
                            .andReturn().getResponse().getStatus();
                    assertThat(code).isEqualTo(200);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }
        for (StudentIdentity s : freshP1) {
            tasks.add(() -> {
                try {
                    int code = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                                    .header("Authorization", "Bearer " + s.token()))
                            .andReturn().getResponse().getStatus();
                    assertThat(code).isEqualTo(201);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }
        for (StudentIdentity s : freshP2) {
            tasks.add(() -> {
                try {
                    int code = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                                    .header("Authorization", "Bearer " + s.token()))
                            .andReturn().getResponse().getStatus();
                    assertThat(code).isEqualTo(201);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }

        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch readyLatch = new CountDownLatch(tasks.size());
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(tasks.size());
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();

        try {
            for (Runnable task : tasks) {
                executor.submit(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();
                        task.run();
                    } catch (Throwable t) {
                        errors.add(t);
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }
            assertThat(readyLatch.await(15, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();
            assertThat(doneLatch.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        assertThat(errors).isEmpty();

        int p1Used = queryPoolUsed(p1);
        int p2Used = queryPoolUsed(p2);
        int regCount = queryEventRegisteredCount(event.getId());
        int p1RegisteredRows = queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p1);
        int p2RegisteredRows = queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p2);

        assertThat(p1Used).isBetween(0, 4).isEqualTo(p1RegisteredRows);
        assertThat(p2Used).isBetween(0, 2).isEqualTo(p2RegisteredRows);
        assertThat(regCount).isBetween(0, 6).isEqualTo(p1Used + p2Used);
    }

    @Test
    @DisplayName("C2.4: 2 SV REGISTERED hủy đồng thời SAU registration_deadline & closed_early (trước start_at - 12h) -> vẫn đôn FIFO, chặn đăng ký lại 409 REGISTRATION_CLOSED")
    void c2_concurrentCancelsAfterRegistrationDeadlineAndEarlyClosePromoteDistinctFifo() throws Exception {
        Event event = createPublishedEvent("C2 Post-Deadline Concurrent Promote", 2, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, true, null);

        List<StudentIdentity> holders = createStudents("c2_pd_h", k49Class1Id, 2);
        List<StudentIdentity> waiters = createStudents("c2_pd_w", k49Class1Id, 3);

        for (StudentIdentity h : holders) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + h.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"));
        }
        for (int i = 0; i < waiters.size(); i++) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + waiters.get(i).token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                    .andExpect(jsonPath("$.waitOrder").value(i + 1));
        }

        // Close registration via both past deadline and registration_closed_early while start_at remains > 12h away
        jdbcTemplate.update("""
                        UPDATE events
                        SET registration_deadline = :pastDeadline,
                            registration_closed_early = true
                        WHERE id = :id
                        """,
                new MapSqlParameterSource()
                        .addValue("id", event.getId(), Types.OTHER)
                        .addValue("pastDeadline", Timestamp.from(Instant.now().minus(5, ChronoUnit.MINUTES)), Types.TIMESTAMP)
        );

        List<CancelAttemptOutcome> cancelOutcomes = runConcurrentCancels(event.getId(), holders, null, 2);
        assertThat(cancelOutcomes).hasSize(2);
        assertThat(cancelOutcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(200);
            assertThat(o.status()).isEqualTo("CANCELLED");
            assertThat(o.errorCode()).isNull();
        });

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + waiters.get(0).token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()))
                .andExpect(jsonPath("$.waitOrder").doesNotExist());
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + waiters.get(1).token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()))
                .andExpect(jsonPath("$.waitOrder").doesNotExist());
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + waiters.get(2).token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitPosition").value(1));

        assertThat(queryPoolUsed(p1)).isEqualTo(2);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(2);
        assertThat(queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p1)).isEqualTo(2);
        assertThat(queryCancelAuditCount(event.getId(), "SUCCESS", null)).isEqualTo(2);

        List<Map<String, Object>> promotedAudits = queryPromotedAudits(event.getId());
        assertThat(promotedAudits).hasSize(2);
        assertThat(promotedAudits)
                .extracting(r -> String.valueOf(r.get("promoted_student_id")))
                .containsExactlyInAnyOrder(waiters.get(0).userId().toString(), waiters.get(1).userId().toString());

        drainOutbox();

        List<Map<String, Object>> outboxRows = queryNotifyWaitlistOutboxRows(event.getId());
        assertThat(outboxRows).hasSize(2);
        assertThat(outboxRows).allSatisfy(row -> assertThat(row.get("status")).isEqualTo("PROCESSED"));
        assertThat(outboxRows)
                .extracting(r -> String.valueOf(r.get("user_id")))
                .containsExactlyInAnyOrder(waiters.get(0).userId().toString(), waiters.get(1).userId().toString());

        List<Map<String, Object>> notifications = queryWaitlistNotifications(event.getId());
        assertThat(notifications)
                .extracting(r -> String.valueOf(r.get("user_id")))
                .containsExactlyInAnyOrder(waiters.get(0).userId().toString(), waiters.get(1).userId().toString());

        // Re-registration after deadline must still be blocked with 409 REGISTRATION_CLOSED
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holders.get(0).token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));
    }

    @Test
    @DisplayName("C2.5: 2 hủy đồng thời skip chuỗi ứng viên không hợp lệ (PENALIZED, LOCKED, OUT_OF_POOL_SCOPE) và đôn đúng W3 & W5 theo FIFO")
    void c2_concurrentCancelsSkipIneligibleWaitlistHeadsAndPromoteNextValidFifo() throws Exception {
        Event event = createPublishedEvent("C2 Concurrent Skip Ineligible", 2, Set.of(k49Class1Id, k49Class2Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, true, null);

        List<StudentIdentity> holders = createStudents("c2_sk_h", k49Class1Id, 2);
        List<StudentIdentity> waiters = createStudents("c2_sk_w", k49Class1Id, 5);

        for (StudentIdentity h : holders) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + h.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"));
        }
        for (int i = 0; i < waiters.size(); i++) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + waiters.get(i).token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                    .andExpect(jsonPath("$.waitOrder").value(i + 1));
        }

        StudentIdentity w1Penalized = waiters.get(0);
        StudentIdentity w2Locked = waiters.get(1);
        StudentIdentity w3Valid = waiters.get(2);
        StudentIdentity w4OutOfPool = waiters.get(3);
        StudentIdentity w5Valid = waiters.get(4);

        jdbcTemplate.update("""
                        INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until)
                        VALUES (:id, :studentId, :eventId, :bannedUntil)
                        """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("studentId", w1Penalized.userId(), Types.OTHER)
                        .addValue("eventId", event.getId(), Types.OTHER)
                        .addValue("bannedUntil", Timestamp.from(Instant.now().plus(3, ChronoUnit.DAYS)), Types.TIMESTAMP)
        );
        jdbcTemplate.update(
                "UPDATE app_user SET status = 'LOCKED' WHERE id = :id",
                new MapSqlParameterSource("id", w2Locked.userId())
        );
        jdbcTemplate.update(
                "UPDATE app_user SET class_id = :newClassId WHERE id = :id",
                new MapSqlParameterSource()
                        .addValue("newClassId", k49Class2Id, Types.OTHER)
                        .addValue("id", w4OutOfPool.userId(), Types.OTHER)
        );

        List<CancelAttemptOutcome> cancelOutcomes = runConcurrentCancels(event.getId(), holders, null, 2);
        assertThat(cancelOutcomes).hasSize(2);
        assertThat(cancelOutcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(200);
            assertThat(o.status()).isEqualTo("CANCELLED");
            assertThat(o.errorCode()).isNull();
        });

        // W3 & W5 promoted distinctly; W1, W2 (LOCKED, checked via DB), and W4 stay WAITING_LIST
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w3Valid.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()))
                .andExpect(jsonPath("$.waitOrder").doesNotExist());
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w5Valid.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()))
                .andExpect(jsonPath("$.waitOrder").doesNotExist());

        for (StudentIdentity skippedStudent : List.of(w1Penalized, w2Locked, w4OutOfPool)) {
            String dbStatus = jdbcTemplate.queryForObject("""
                            SELECT status
                            FROM registrations
                            WHERE event_id = :eventId
                              AND student_id = :studentId
                              AND status <> 'CANCELLED'
                            """,
                    new MapSqlParameterSource()
                            .addValue("eventId", event.getId(), Types.OTHER)
                            .addValue("studentId", skippedStudent.userId(), Types.OTHER),
                    String.class
            );
            assertThat(dbStatus).isEqualTo("WAITING_LIST");
        }

        assertThat(queryPoolUsed(p1)).isEqualTo(2);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(2);
        assertThat(queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p1)).isEqualTo(2);

        List<Map<String, Object>> skippedAudits = querySkippedAudits(event.getId());
        assertThat(skippedAudits).isNotEmpty();
        assertThat(skippedAudits).allSatisfy(row -> {
            assertThat(row.get("actor_id")).isNull();
            assertThat(row.get("actor_role")).isEqualTo("SYSTEM");
            assertThat(row.get("outcome")).isEqualTo("REJECTED");
        });
        Set<String> distinctSkipPairs = skippedAudits.stream()
                .map(r -> r.get("candidate_student_id") + ":" + r.get("reason_code"))
                .collect(java.util.stream.Collectors.toSet());
        assertThat(distinctSkipPairs).containsExactlyInAnyOrder(
                w1Penalized.userId() + ":STUDENT_PENALIZED",
                w2Locked.userId() + ":USER_NOT_ACTIVE",
                w4OutOfPool.userId() + ":OUT_OF_POOL_SCOPE"
        );

        List<Map<String, Object>> promotedAudits = queryPromotedAudits(event.getId());
        assertThat(promotedAudits).hasSize(2);
        assertThat(promotedAudits)
                .extracting(r -> String.valueOf(r.get("promoted_student_id")))
                .containsExactlyInAnyOrder(w3Valid.userId().toString(), w5Valid.userId().toString());

        drainOutbox();

        List<Map<String, Object>> outboxRows = queryNotifyWaitlistOutboxRows(event.getId());
        assertThat(outboxRows).hasSize(2);
        assertThat(outboxRows).allSatisfy(row -> assertThat(row.get("status")).isEqualTo("PROCESSED"));
        assertThat(outboxRows)
                .extracting(r -> String.valueOf(r.get("user_id")))
                .containsExactlyInAnyOrder(w3Valid.userId().toString(), w5Valid.userId().toString());

        List<Map<String, Object>> notifications = queryWaitlistNotifications(event.getId());
        assertThat(notifications)
                .extracting(r -> String.valueOf(r.get("user_id")))
                .containsExactlyInAnyOrder(w3Valid.userId().toString(), w5Valid.userId().toString());
    }

    @Test
    @DisplayName("C2.6: Hủy đồng thời đa pool P1/P2 -> hoàn suất & đôn FIFO cô lập theo đúng pool_id, không rò rỉ chéo pool")
    void c2_concurrentCancelsAcrossDistinctPoolsRefundAndPromoteWithinExactPool() throws Exception {
        Event event = createPublishedEvent("C2 Multi-Pool Isolation", 4, Set.of(k49Class1Id, k49Class2Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, true, null);
        UUID p2 = insertPool(event.getId(), "LOP", "K49CNTT2", 2, 2, false, true, null);

        List<StudentIdentity> p1Holders = createStudents("c2_mp1h", k49Class1Id, 2);
        List<StudentIdentity> p1Waiters = createStudents("c2_mp1w", k49Class1Id, 3);
        List<StudentIdentity> p2Holders = createStudents("c2_mp2h", k49Class2Id, 2);
        List<StudentIdentity> p2Waiters = createStudents("c2_mp2w", k49Class2Id, 3);

        for (StudentIdentity s : p1Holders) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"))
                    .andExpect(jsonPath("$.poolId").value(p1.toString()));
        }
        for (StudentIdentity s : p2Holders) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"))
                    .andExpect(jsonPath("$.poolId").value(p2.toString()));
        }
        for (StudentIdentity s : p1Waiters) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                    .andExpect(jsonPath("$.poolId").value(p1.toString()));
        }
        for (StudentIdentity s : p2Waiters) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                    .andExpect(jsonPath("$.poolId").value(p2.toString()));
        }

        List<StudentIdentity> interleavedHolders = List.of(
                p1Holders.get(0), p2Holders.get(0), p1Holders.get(1), p2Holders.get(1)
        );
        List<CancelAttemptOutcome> cancelOutcomes = runConcurrentCancels(event.getId(), interleavedHolders, null, 4);
        assertThat(cancelOutcomes).hasSize(4);
        assertThat(cancelOutcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(200);
            assertThat(o.status()).isEqualTo("CANCELLED");
            assertThat(o.errorCode()).isNull();
        });

        for (StudentIdentity promotedP1 : List.of(p1Waiters.get(0), p1Waiters.get(1))) {
            mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", "Bearer " + promotedP1.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REGISTERED"))
                    .andExpect(jsonPath("$.poolId").value(p1.toString()))
                    .andExpect(jsonPath("$.waitOrder").doesNotExist());
        }
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + p1Waiters.get(2).token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()))
                .andExpect(jsonPath("$.waitPosition").value(1));

        for (StudentIdentity promotedP2 : List.of(p2Waiters.get(0), p2Waiters.get(1))) {
            mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", "Bearer " + promotedP2.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REGISTERED"))
                    .andExpect(jsonPath("$.poolId").value(p2.toString()))
                    .andExpect(jsonPath("$.waitOrder").doesNotExist());
        }
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + p2Waiters.get(2).token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(p2.toString()))
                .andExpect(jsonPath("$.waitPosition").value(1));

        assertThat(queryPoolUsed(p1)).isEqualTo(2);
        assertThat(queryPoolUsed(p2)).isEqualTo(2);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(4);
        assertThat(queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p1)).isEqualTo(2);
        assertThat(queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p2)).isEqualTo(2);

        drainOutbox();

        List<Map<String, Object>> outboxRows = queryNotifyWaitlistOutboxRows(event.getId());
        assertThat(outboxRows).hasSize(4);
        assertThat(outboxRows).allSatisfy(row -> assertThat(row.get("status")).isEqualTo("PROCESSED"));
        assertThat(outboxRows)
                .extracting(r -> r.get("user_id") + ":" + r.get("pool_id"))
                .containsExactlyInAnyOrder(
                        p1Waiters.get(0).userId() + ":" + p1,
                        p1Waiters.get(1).userId() + ":" + p1,
                        p2Waiters.get(0).userId() + ":" + p2,
                        p2Waiters.get(1).userId() + ":" + p2
                );
    }

    @Test
    @DisplayName("C2.7: Double-click 10 request DELETE /me song song (có & không Idempotency-Key) -> chỉ hoàn 1 suất, chỉ đôn W1, 1 audit & 1 outbox")
    void c2_concurrentDoubleCancelBySameStudentWithAndWithoutIdempotencyKeyPromotesOnlyOnce() throws Exception {
        verifyDoubleCancelPromotesOnlyOnce("idem-c2-dbl-" + UUID.randomUUID());
        verifyDoubleCancelPromotesOnlyOnce(null);
    }

    private void verifyDoubleCancelPromotesOnlyOnce(String sharedIdempotencyKey) throws Exception {
        Event event = createPublishedEvent("C2 Double Cancel " + (sharedIdempotencyKey != null ? "Key" : "NoKey"), 1, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);

        StudentIdentity holder = createStudentIdentity("c2_dbl_h", k49Class1Id);
        StudentIdentity w1 = createStudentIdentity("c2_dbl_w1", k49Class1Id);
        StudentIdentity w2 = createStudentIdentity("c2_dbl_w2", k49Class1Id);

        MvcResult holderReg = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holder.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andReturn();
        String holderRegId = objectMapper.readTree(holderReg.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w1.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitOrder").value(1));
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w2.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitOrder").value(2));

        List<CancelAttemptOutcome> outcomes = runConcurrentCancels(
                event.getId(),
                Collections.nCopies(10, holder),
                sharedIdempotencyKey,
                10
        );

        assertThat(outcomes).hasSize(10);
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(200);
            assertThat(o.registrationId()).isEqualTo(holderRegId);
            assertThat(o.status()).isEqualTo("CANCELLED");
            assertThat(o.errorCode()).isNull();
        });

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w1.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()))
                .andExpect(jsonPath("$.waitOrder").doesNotExist());
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w2.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitPosition").value(1));

        assertThat(queryPoolUsed(p1)).isEqualTo(1);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(1);
        assertThat(queryCancelAuditCount(event.getId(), "SUCCESS", null)).isEqualTo(1);

        List<Map<String, Object>> promotedAudits = queryPromotedAudits(event.getId());
        assertThat(promotedAudits).hasSize(1);
        assertThat(String.valueOf(promotedAudits.get(0).get("promoted_student_id"))).isEqualTo(w1.userId().toString());

        List<Map<String, Object>> outboxRows = queryNotifyWaitlistOutboxRows(event.getId());
        assertThat(outboxRows).hasSize(1);
        assertThat(String.valueOf(outboxRows.get(0).get("user_id"))).isEqualTo(w1.userId().toString());
    }

    @Test
    @DisplayName("C2.8: Đăng ký lại song song sau CANCELLED cùng lúc với hủy REGISTERED/WAITING_LIST -> 0 lỗi 500/uq_registrations_active, bất biến DB khớp")
    void c2_concurrentReRegistrationAfterCancelledAlongsideActiveCancelsPreservesInvariants() throws Exception {
        Event event = createPublishedEvent("C2 Concurrent ReRegister Race", 4, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 4, 1, false, true, null);

        List<StudentIdentity> reRegStudents = createStudents("c2_rereg", k49Class1Id, 3);
        List<String> previousCancelledIds = new ArrayList<>();
        for (StudentIdentity s : reRegStudents) {
            MvcResult regRes = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated())
                    .andReturn();
            previousCancelledIds.add(objectMapper.readTree(regRes.getResponse().getContentAsString()).get("id").asText());

            mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
        }

        List<StudentIdentity> holders = createStudents("c2_rr_h", k49Class1Id, 4);
        List<StudentIdentity> waiters = createStudents("c2_rr_w", k49Class1Id, 3);
        for (StudentIdentity h : holders) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + h.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"));
        }
        for (StudentIdentity w : waiters) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + w.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("WAITING_LIST"));
        }

        List<Runnable> tasks = new ArrayList<>();
        for (StudentIdentity s : reRegStudents) {
            tasks.add(() -> {
                try {
                    MvcResult res = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                                    .header("Authorization", "Bearer " + s.token())
                                    .header("X-Request-Id", "rr-post-" + UUID.randomUUID()))
                            .andReturn();
                    assertThat(res.getResponse().getStatus()).isEqualTo(201);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }
        for (int i = 0; i < 2; i++) {
            StudentIdentity h = holders.get(i);
            tasks.add(() -> {
                try {
                    MvcResult res = mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                                    .header("Authorization", "Bearer " + h.token())
                                    .header("X-Request-Id", "rr-delh-" + UUID.randomUUID()))
                            .andReturn();
                    assertThat(res.getResponse().getStatus()).isEqualTo(200);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }
        for (int i = 1; i < 3; i++) {
            StudentIdentity w = waiters.get(i);
            tasks.add(() -> {
                try {
                    MvcResult res = mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                                    .header("Authorization", "Bearer " + w.token())
                                    .header("X-Request-Id", "rr-delw-" + UUID.randomUUID()))
                            .andReturn();
                    assertThat(res.getResponse().getStatus()).isEqualTo(200);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }

        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch readyLatch = new CountDownLatch(tasks.size());
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(tasks.size());
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();

        try {
            for (Runnable task : tasks) {
                executor.submit(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();
                        task.run();
                    } catch (Throwable t) {
                        errors.add(t);
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }
            assertThat(readyLatch.await(15, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();
            assertThat(doneLatch.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        assertThat(errors).isEmpty();

        for (int i = 0; i < reRegStudents.size(); i++) {
            MvcResult meRes = mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", "Bearer " + reRegStudents.get(i).token()))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode body = objectMapper.readTree(meRes.getResponse().getContentAsString());
            assertThat(body.get("status").asText()).isIn("REGISTERED", "WAITING_LIST");
            assertThat(body.get("id").asText()).isNotEqualTo(previousCancelledIds.get(i));
        }

        int p1Used = queryPoolUsed(p1);
        int p1RegisteredRows = queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p1);
        int eventRegCount = queryEventRegisteredCount(event.getId());
        assertThat(p1Used).isBetween(0, 4).isEqualTo(p1RegisteredRows);
        assertThat(eventRegCount).isEqualTo(p1Used);
    }

    @Test
    @DisplayName("C3.1: Hủy đồng thời tại/sau mốc start_at - 12h -> toàn bộ REGISTERED bị chặn 409 CANCELLATION_CUTOFF_PASSED, toàn bộ WAITING_LIST hủy 200 thành công")
    void c3_concurrentCancelsAtOrAfter12hCutoffBlockAllRegisteredAndAllowAllWaitingList() throws Exception {
        Event event = createPublishedEvent("C3 Concurrent 12h Cutoff", 3, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 3, 1, false, true, null);

        List<StudentIdentity> holders = createStudents("c3_hold", k49Class1Id, 3);
        List<StudentIdentity> waiters = createStudents("c3_wait", k49Class1Id, 3);

        for (StudentIdentity h : holders) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + h.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"));
        }
        for (StudentIdentity w : waiters) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + w.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("WAITING_LIST"));
        }

        // Move start_at to now + 12h so by HTTP execution server_time >= start_at - 12h
        Instant nearStart = Instant.now().plus(12, ChronoUnit.HOURS);
        jdbcTemplate.update("""
                        UPDATE events
                        SET start_at = :startAt,
                            end_at = :endAt,
                            attendance_open_at = :startAt,
                            attendance_close_at = :endAt
                        WHERE id = :id
                        """,
                new MapSqlParameterSource()
                        .addValue("id", event.getId(), Types.OTHER)
                        .addValue("startAt", Timestamp.from(nearStart), Types.TIMESTAMP)
                        .addValue("endAt", Timestamp.from(nearStart.plus(2, ChronoUnit.HOURS)), Types.TIMESTAMP)
        );

        List<StudentIdentity> interleaved = List.of(
                holders.get(0), waiters.get(0),
                holders.get(1), waiters.get(1),
                holders.get(2), waiters.get(2)
        );
        List<CancelAttemptOutcome> outcomes = runConcurrentCancels(event.getId(), interleaved, null, 6);
        assertThat(outcomes).hasSize(6);

        Set<UUID> holderIds = holders.stream().map(StudentIdentity::userId).collect(java.util.stream.Collectors.toSet());
        Set<UUID> waiterIds = waiters.stream().map(StudentIdentity::userId).collect(java.util.stream.Collectors.toSet());

        List<CancelAttemptOutcome> holderOutcomes = outcomes.stream()
                .filter(o -> holderIds.contains(o.student().userId()))
                .toList();
        List<CancelAttemptOutcome> waiterOutcomes = outcomes.stream()
                .filter(o -> waiterIds.contains(o.student().userId()))
                .toList();

        assertThat(holderOutcomes).hasSize(3);
        assertThat(holderOutcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(409);
            assertThat(o.errorCode()).isEqualTo("CANCELLATION_CUTOFF_PASSED");
        });

        assertThat(waiterOutcomes).hasSize(3);
        assertThat(waiterOutcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(200);
            assertThat(o.status()).isEqualTo("CANCELLED");
            assertThat(o.errorCode()).isNull();
        });

        for (StudentIdentity h : holders) {
            mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", "Bearer " + h.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REGISTERED"));
        }
        for (StudentIdentity w : waiters) {
            mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", "Bearer " + w.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
        }

        assertThat(queryPoolUsed(p1)).isEqualTo(3);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(3);
        assertThat(queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", p1)).isEqualTo(3);

        assertThat(queryCancelAuditCount(event.getId(), "REJECTED", "CANCELLATION_CUTOFF_PASSED")).isEqualTo(3);
        assertThat(queryCancelAuditCount(event.getId(), "SUCCESS", null)).isEqualTo(3);
        assertThat(queryPromotedAudits(event.getId())).isEmpty();
        assertThat(queryNotifyWaitlistOutboxRows(event.getId())).isEmpty();
    }

    @Test
    @DisplayName("Review Focus #1 (QE-224): Multi-pool quotaTotal=5 < sum(pool.capacity)=8 với 12 SV đồng thời -> zero drift")
    void pooledQuotaTotalLessThanSumOfPoolCapacitiesHasZeroDrift() throws Exception {
        Event event = createPublishedEvent("QE-224 Pooled QuotaTotal < Sum(Capacity)", 5, Set.of(k49Class1Id, k49Class2Id));
        UUID poolClass1 = insertPool(event.getId(), "LOP", "K49CNTT1", 4, 1, false, false, null);
        UUID poolAll = insertPool(event.getId(), "ALL", "ALL", 4, 2, false, false, null);

        List<StudentIdentity> class1Racers = createStudents("rf1_c1", k49Class1Id, 6);
        List<StudentIdentity> class2Racers = createStudents("rf1_c2", k49Class2Id, 6);
        List<StudentIdentity> interleaved = new ArrayList<>(12);
        for (int i = 0; i < 6; i++) {
            interleaved.add(class1Racers.get(i));
            interleaved.add(class2Racers.get(i));
        }

        List<AttemptOutcome> outcomes = runConcurrentRegistrations(event.getId(), interleaved, null, 12);

        assertThat(outcomes).hasSize(12);
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(201);
            assertThat(o.alreadyRegistered()).isFalse();
            assertThat(o.errorCode()).isNull();
        });

        List<AttemptOutcome> registered = outcomes.stream()
                .filter(o -> "REGISTERED".equals(o.status()))
                .toList();
        List<AttemptOutcome> waitlisted = outcomes.stream()
                .filter(o -> "WAITING_LIST".equals(o.status()))
                .toList();

        assertThat(registered).hasSize(5);
        assertThat(waitlisted).hasSize(7);
        assertThat(waitlisted.stream().map(AttemptOutcome::waitOrder).toList())
                .containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, 7).boxed().toList());

        int poolAllUsed = queryPoolUsed(poolAll);
        int poolClass1Used = queryPoolUsed(poolClass1);
        int poolAllRegistered = queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", poolAll);
        int poolClass1Registered = queryRegistrationCountByStatusAndPool(event.getId(), "REGISTERED", poolClass1);

        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(5);
        assertThat(poolAllUsed + poolClass1Used).isEqualTo(5);
        assertThat(poolAllRegistered + poolClass1Registered).isEqualTo(5);
        assertThat(poolAllUsed).isEqualTo(poolAllRegistered).isLessThanOrEqualTo(4);
        assertThat(poolClass1Used).isEqualTo(poolClass1Registered).isLessThanOrEqualTo(4);
        assertThat(queryRegistrationCountByStatusAndPool(event.getId(), "WAITING_LIST", poolAll)
                + queryRegistrationCountByStatusAndPool(event.getId(), "WAITING_LIST", poolClass1)).isEqualTo(7);
        assertThat(queryEventNextWaitOrder(event.getId())).isEqualTo(7L);
    }
}
