package vn.edu.qnu.events.registration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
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
import vn.edu.qnu.events.student.OrgClassRepository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Deterministic exact-second boundary integration tests for QE-40 C3 (start_at - 12h vs start_at - 12h - 1s)
 * against real PostgreSQL 17 using a thread-safe MutableTestClock.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = { "app.scheduling.enabled=false", "spring.datasource.hikari.maximum-pool-size=5" })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(RegistrationCutoffBoundaryIT.TestClockConfig.class)
class RegistrationCutoffBoundaryIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class TestClockConfig {
        @Bean
        @Primary
        MutableTestClock testClock() {
            return new MutableTestClock();
        }
    }

    static final class MutableTestClock extends Clock {
        private final AtomicReference<Instant> fixedInstant = new AtomicReference<>();
        private final ZoneId zone;

        MutableTestClock() {
            this(ZoneOffset.UTC);
        }

        private MutableTestClock(ZoneId zone) {
            this.zone = zone;
        }

        void freeze(Instant instant) {
            fixedInstant.set(instant);
        }

        void reset() {
            fixedInstant.set(null);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableTestClock(zone);
        }

        @Override
        public Instant instant() {
            Instant fixed = fixedInstant.get();
            return fixed != null ? fixed : Clock.systemUTC().instant();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MutableTestClock testClock;

    @Autowired
    private EventRepository eventRepository;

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

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private UUID k49Class1Id;
    private UUID ownerId;
    private String encodedDemoPassword;

    private final Set<UUID> createdEventIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdUserIds = ConcurrentHashMap.newKeySet();

    @BeforeEach
    void setUp() {
        testClock.reset();
        idempotencyCache.clear();
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        encodedDemoPassword = passwordEncoder.encode("Demo@12345");
    }

    @AfterEach
    void tearDown() {
        testClock.reset();
        RegistrationItCleanup.cleanup(jdbcTemplate, createdEventIds, createdUserIds);
        createdEventIds.clear();
        createdUserIds.clear();
        idempotencyCache.clear();
    }

    private record StudentIdentity(UUID userId, String token) {
    }

    private record CancelAttemptOutcome(
            StudentIdentity student,
            int httpStatus,
            String status,
            String errorCode
    ) {
    }

    @Test
    @DisplayName("C3 Boundary (=): server_time == start_at - 12h chặn đồng loạt 2 REGISTERED (409 CANCELLATION_CUTOFF_PASSED) nhưng cho phép WAITING_LIST hủy 200")
    void c3_exactCutoffBoundaryBlocksConcurrentRegisteredAndAllowsWaitingList() throws Exception {
        Event event = createPublishedEvent("C3 Exact Boundary Equal", 2);
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, true);

        List<StudentIdentity> holders = createStudents("c3_eq_h", 2);
        StudentIdentity w1 = createStudentIdentity("c3_eq_w1");
        StudentIdentity w2 = createStudentIdentity("c3_eq_w2");

        for (StudentIdentity h : holders) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + h.token()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("REGISTERED"));
        }
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w1.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"));
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w2.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"));

        Instant fixedNow = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant exactCutoffStartAt = fixedNow.plus(12, ChronoUnit.HOURS);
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
                        .addValue("startAt", Timestamp.from(exactCutoffStartAt), Types.TIMESTAMP)
                        .addValue("endAt", Timestamp.from(exactCutoffStartAt.plus(2, ChronoUnit.HOURS)), Types.TIMESTAMP)
        );

        testClock.freeze(fixedNow);

        List<CancelAttemptOutcome> outcomes = runConcurrentCancels(
                event.getId(),
                List.of(holders.get(0), w1, holders.get(1))
        );
        assertThat(outcomes).hasSize(3);

        Set<UUID> holderIds = Set.of(holders.get(0).userId(), holders.get(1).userId());
        List<CancelAttemptOutcome> holderOutcomes = outcomes.stream()
                .filter(o -> holderIds.contains(o.student().userId()))
                .toList();
        List<CancelAttemptOutcome> waiterOutcomes = outcomes.stream()
                .filter(o -> w1.userId().equals(o.student().userId()))
                .toList();

        assertThat(holderOutcomes).hasSize(2);
        assertThat(holderOutcomes).allSatisfy(o -> {
            assertThat(o.httpStatus()).isEqualTo(409);
            assertThat(o.errorCode()).isEqualTo("CANCELLATION_CUTOFF_PASSED");
        });

        assertThat(waiterOutcomes).hasSize(1);
        assertThat(waiterOutcomes.get(0).httpStatus()).isEqualTo(200);
        assertThat(waiterOutcomes.get(0).status()).isEqualTo("CANCELLED");
        assertThat(waiterOutcomes.get(0).errorCode()).isNull();

        for (StudentIdentity h : holders) {
            mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", "Bearer " + h.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REGISTERED"));
        }
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w1.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w2.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitPosition").value(1));

        assertThat(queryPoolUsed(p1)).isEqualTo(2);
        assertThat(queryEventRegisteredCount(event.getId())).isEqualTo(2);
        assertThat(queryCancelAuditCount(event.getId(), "REJECTED", "CANCELLATION_CUTOFF_PASSED")).isEqualTo(2);
        assertThat(queryCancelAuditCount(event.getId(), "SUCCESS", null)).isEqualTo(1);
        assertThat(queryPromotedAuditCount(event.getId())).isEqualTo(0);
        assertThat(queryNotifyWaitlistOutboxRows(event.getId())).isEmpty();
    }

    @Test
    @DisplayName("C3 Boundary (-1s): server_time == start_at - 12h - 1s sau registration_deadline -> 2 hủy đồng thời thành công & đôn 2 FIFO + Outbox")
    void c3_oneSecondBeforeCutoffAfterRegistrationDeadlinePromotesConcurrently() throws Exception {
        Event event = createPublishedEvent("C3 One Second Before Cutoff", 2);
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, true);

        List<StudentIdentity> holders = createStudents("c3_1s_h", 2);
        List<StudentIdentity> waiters = createStudents("c3_1s_w", 3);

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

        Instant fixedNow = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant startAt = fixedNow.plus(12, ChronoUnit.HOURS).plusSeconds(1);
        jdbcTemplate.update("""
                        UPDATE events
                        SET start_at = :startAt,
                            end_at = :endAt,
                            registration_deadline = :pastDeadline,
                            registration_closed_early = true,
                            attendance_open_at = :startAt,
                            attendance_close_at = :endAt
                        WHERE id = :id
                        """,
                new MapSqlParameterSource()
                        .addValue("id", event.getId(), Types.OTHER)
                        .addValue("startAt", Timestamp.from(startAt), Types.TIMESTAMP)
                        .addValue("endAt", Timestamp.from(startAt.plus(2, ChronoUnit.HOURS)), Types.TIMESTAMP)
                        .addValue("pastDeadline", Timestamp.from(fixedNow.minus(10, ChronoUnit.MINUTES)), Types.TIMESTAMP)
        );

        testClock.freeze(fixedNow);

        List<CancelAttemptOutcome> outcomes = runConcurrentCancels(event.getId(), holders);
        assertThat(outcomes).hasSize(2);
        assertThat(outcomes).allSatisfy(o -> {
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
        assertThat(queryCancelAuditCount(event.getId(), "SUCCESS", null)).isEqualTo(2);

        List<Map<String, Object>> promotedAudits = jdbcTemplate.queryForList("""
                        SELECT actor_id,
                               actor_role,
                               outcome,
                               details->>'promotedStudentId' AS promoted_student_id
                        FROM audit_logs
                        WHERE action = 'WAITLIST_PROMOTED'
                          AND details->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource("eventId", event.getId().toString())
        );
        assertThat(promotedAudits).hasSize(2);
        assertThat(promotedAudits).allSatisfy(row -> {
            assertThat(row.get("actor_id")).isNull();
            assertThat(row.get("actor_role")).isEqualTo("SYSTEM");
            assertThat(row.get("outcome")).isEqualTo("SUCCESS");
        });
        assertThat(promotedAudits)
                .extracting(r -> String.valueOf(r.get("promoted_student_id")))
                .containsExactlyInAnyOrder(waiters.get(0).userId().toString(), waiters.get(1).userId().toString());

        int iterations = 0;
        while (outboxPoller.pollOnce() > 0 && iterations++ < 20) {
            // drain pending batches
        }

        List<Map<String, Object>> outboxRows = queryNotifyWaitlistOutboxRows(event.getId());
        assertThat(outboxRows).hasSize(2);
        assertThat(outboxRows).allSatisfy(row -> assertThat(row.get("status")).isEqualTo("PROCESSED"));
        assertThat(outboxRows)
                .extracting(r -> String.valueOf(r.get("user_id")))
                .containsExactlyInAnyOrder(waiters.get(0).userId().toString(), waiters.get(1).userId().toString());

        List<Map<String, Object>> notifications = jdbcTemplate.queryForList("""
                        SELECT user_id::text AS user_id
                        FROM notifications
                        WHERE type = 'NOTIFY_WAITLIST_PROMOTED'
                          AND payload->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource("eventId", event.getId().toString())
        );
        assertThat(notifications)
                .extracting(r -> String.valueOf(r.get("user_id")))
                .containsExactlyInAnyOrder(waiters.get(0).userId().toString(), waiters.get(1).userId().toString());

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holders.get(0).token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));
    }

    private Event createPublishedEvent(String title, int quotaTotal) {
        Instant now = Instant.now();
        Instant startAt = now.plus(1, ChronoUnit.DAYS);
        Instant endAt = startAt.plus(2, ChronoUnit.HOURS);
        Instant deadline = startAt.minus(2, ChronoUnit.HOURS);

        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title,
                "Mô tả sự kiện kiểm thử biên C3",
                "Hội trường A",
                startAt,
                endAt,
                deadline,
                startAt.minus(15, ChronoUnit.MINUTES),
                endAt.plus(30, ChronoUnit.MINUTES),
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                quotaTotal,
                "WORKSHOP",
                5,
                Set.of(k49Class1Id)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(now);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private UUID insertPool(
            UUID eventId,
            String scopeType,
            String scopeRef,
            int capacity,
            int priority,
            boolean allowOverflow,
            boolean mandatory
    ) {
        UUID poolId = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO event_pools (
                            id, event_id, scope_type, scope_ref, capacity, used,
                            priority, allow_overflow, is_mandatory, reserved_until
                        ) VALUES (
                            :id, :eventId, :scopeType, :scopeRef, :capacity, 0,
                            :priority, :allowOverflow, :mandatory, NULL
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
        );
        return poolId;
    }

    private StudentIdentity createStudentIdentity(String prefix) {
        String shortId = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        UUID userId = UUID.randomUUID();
        String loginId = prefix + "_" + shortId;
        String studentCode = "B_" + shortId;

        AppUser user = appUserRepository.save(new AppUser(
                userId,
                loginId,
                encodedDemoPassword,
                "Student " + loginId,
                studentCode,
                k49Class1Id,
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
                k49Class1Id,
                session.getExpiresAt()
        );
        return new StudentIdentity(userId, token);
    }

    private List<StudentIdentity> createStudents(String prefix, int count) {
        List<StudentIdentity> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(createStudentIdentity(prefix));
        }
        return list;
    }

    private List<CancelAttemptOutcome> runConcurrentCancels(UUID eventId, List<StudentIdentity> students) throws Exception {
        int totalRequests = students.size();
        ExecutorService executor = Executors.newFixedThreadPool(totalRequests);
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

                        MvcResult result = mockMvc.perform(delete("/api/v1/events/" + eventId + "/registrations/me")
                                        .header("Authorization", "Bearer " + student.token())
                                        .header("X-Request-Id", "c3-bnd-" + UUID.randomUUID()))
                                .andReturn();
                        int httpStatus = result.getResponse().getStatus();
                        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());

                        String status = body.hasNonNull("status") ? body.get("status").asText() : null;
                        String errorCode = body.hasNonNull("code") ? body.get("code").asText() : null;
                        outcomes.add(new CancelAttemptOutcome(student, httpStatus, status, errorCode));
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

    private int queryPromotedAuditCount(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM audit_logs
                        WHERE action = 'WAITLIST_PROMOTED'
                          AND details->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId.toString()),
                Integer.class
        );
        return count != null ? count : 0;
    }

    private List<Map<String, Object>> queryNotifyWaitlistOutboxRows(UUID eventId) {
        return jdbcTemplate.queryForList("""
                        SELECT status,
                               payload->>'userId' AS user_id
                        FROM outbox_events
                        WHERE event_type = 'NOTIFY_WAITLIST_PROMOTED'
                          AND payload->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId.toString())
        );
    }
}
