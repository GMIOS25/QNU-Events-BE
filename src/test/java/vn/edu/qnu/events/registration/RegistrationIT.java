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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.audit.AuditLog;
import vn.edu.qnu.events.audit.AuditLogRepository;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.AuthSession;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.JwtService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.outbox.OutboxPoller;
import vn.edu.qnu.events.student.OrgClass;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.*;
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
class RegistrationIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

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
    private AuditLogRepository auditLogRepository;

    @Autowired
    private NamedParameterJdbcTemplate jdbcTemplate;

    @Autowired
    private RegistrationIdempotencyCache idempotencyCache;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private OutboxPoller outboxPoller;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private String ownerToken;
    private String student1Token;
    private String student2Token;
    private String student3Token; // in K49CNTT2
    private UUID k49Class1Id;
    private UUID k49Class2Id;
    private UUID ownerId;
    private UUID student1Id;

    private final Set<UUID> createdEventIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdUserIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdClassIds = ConcurrentHashMap.newKeySet();

    @BeforeEach
    void setUp() {
        idempotencyCache.clear();

        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        student1Token = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        student2Token = authService.login(new LoginRequest("sv002", "Demo@12345")).accessToken();
        student3Token = authService.login(new LoginRequest("sv003", "Demo@12345")).accessToken();

        OrgClass class1 = orgClassRepository.findByCode("K49CNTT1").orElseThrow();
        OrgClass class2 = orgClassRepository.findByCode("K49CNTT2").orElseThrow();
        k49Class1Id = class1.getId();
        k49Class2Id = class2.getId();

        AppUser owner = appUserRepository.findByLoginId("owner01").orElseThrow();
        ownerId = owner.getId();
        student1Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        RegistrationItCleanup.cleanup(jdbcTemplate, createdEventIds, createdUserIds, createdClassIds);
        createdEventIds.clear();
        createdUserIds.clear();
        createdClassIds.clear();
        idempotencyCache.clear();
    }

    private Event createPublishedEvent(String title, int quota, Instant regDeadline, Set<UUID> audienceClassIds) {
        Instant now = Instant.now();
        Instant startAt = now.plus(1, ChronoUnit.DAYS);
        Instant endAt = startAt.plus(2, ChronoUnit.HOURS);
        Instant deadline = regDeadline != null ? regDeadline : startAt.minus(2, ChronoUnit.HOURS);
        Instant attOpen = startAt.minus(15, ChronoUnit.MINUTES);
        Instant attClose = endAt.plus(30, ChronoUnit.MINUTES);

        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title,
                "Mô tả sự kiện",
                "Hội trường B",
                startAt,
                endAt,
                deadline,
                attOpen,
                attClose,
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                quota,
                "Workshop",
                5,
                audienceClassIds
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(now);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private record StudentIdentity(UUID userId, String token) {
    }

    private StudentIdentity createStudentIdentity(String loginId, UUID classId) {
        UUID userId = UUID.randomUUID();
        AppUser user = appUserRepository.save(new AppUser(
                userId,
                loginId,
                passwordEncoder.encode("Demo@12345"),
                "Student " + loginId,
                "SV_" + UUID.randomUUID().toString().substring(0, 8),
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
        String token = jwtService.createToken(user.getId(), session.getId(), List.of("STUDENT"), classId, session.getExpiresAt());
        return new StudentIdentity(userId, token);
    }

    private String createStudentToken(String loginId, UUID classId) {
        return createStudentIdentity(loginId, classId).token();
    }

    private OrgClass getOrCreateClass(String code, String name, String facultyName, short cohortYear) {
        return orgClassRepository.findByCode(code)
                .orElseGet(() -> {
                    OrgClass saved = orgClassRepository.save(new OrgClass(
                            UUID.randomUUID(), code, name, facultyName, cohortYear
                    ));
                    createdClassIds.add(saved.getId());
                    return saved;
                });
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

    @Test
    @DisplayName("1. Sinh viên đăng ký lần đầu thành công -> 201 Created và registered_count tăng")
    void singleStudentRegistrationSuccess() throws Exception {
        Event event = createPublishedEvent("Sự kiện Đăng ký thành công", 10, null, Set.of(k49Class1Id));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id", not(emptyOrNullString())))
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.alreadyRegistered").value(false));

        Event updated = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(updated.getRegisteredCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("2. Sinh viên đăng ký lại lần 2 -> 200 OK idempotent, alreadyRegistered=true, không tăng registered_count")
    void duplicateRegistrationReturns200AlreadyRegistered() throws Exception {
        Event event = createPublishedEvent("Sự kiện Đăng ký lặp lại", 10, null, Set.of(k49Class1Id));

        MvcResult res1 = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.alreadyRegistered").value(false))
                .andReturn();

        String regId1 = objectMapper.readTree(res1.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(regId1))
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.alreadyRegistered").value(true));

        Event updated = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(updated.getRegisteredCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("3. GET /events/{id}/registrations/me: 404 khi chưa đăng ký, 200 sau khi đăng ký")
    void getMyRegistrationSuccessAndNotFound() throws Exception {
        Event event = createPublishedEvent("Sự kiện Kiểm tra my registration", 10, null, Set.of(k49Class1Id));

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", not(emptyOrNullString())))
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.registeredAt", not(emptyOrNullString())));
    }

    @Test
    @DisplayName("4. Sinh viên sai lớp đăng ký -> 403 NOT_IN_AUDIENCE")
    void wrongClassStudentCannotRegister() throws Exception {
        Event event = createPublishedEvent("Sự kiện dành riêng lớp CNTT1", 10, null, Set.of(k49Class1Id));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student3Token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_IN_AUDIENCE"));
    }

    @Test
    @DisplayName("5. Sự kiện ở trạng thái DRAFT không thể đăng ký -> 409 EVENT_NOT_PUBLISHED")
    void draftEventCannotBeRegistered() throws Exception {
        Instant now = Instant.now();
        Event draftEvent = new Event(
                UUID.randomUUID(),
                ownerId,
                "Sự kiện bản nháp",
                "Mô tả",
                "Hội trường B",
                now.plus(1, ChronoUnit.DAYS),
                now.plus(1, ChronoUnit.DAYS).plus(2, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.DAYS).minus(2, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.DAYS).minus(15, ChronoUnit.MINUTES),
                now.plus(1, ChronoUnit.DAYS).plus(2, ChronoUnit.HOURS),
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                10,
                "Workshop",
                5,
                Set.of(k49Class1Id)
        );
        eventRepository.saveAndFlush(draftEvent);
        createdEventIds.add(draftEvent.getId());

        mockMvc.perform(post("/api/v1/events/" + draftEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_PUBLISHED"));
    }

    @Test
    @DisplayName("6. Hết hạn đăng ký -> 409 REGISTRATION_CLOSED")
    void pastDeadlineCannotBeRegistered() throws Exception {
        Instant pastDeadline = Instant.now().minus(1, ChronoUnit.HOURS);
        Event event = createPublishedEvent("Sự kiện đã hết hạn đăng ký", 10, pastDeadline, Set.of(k49Class1Id));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));
    }

    @Test
    @DisplayName("7. Chưa đăng nhập không thể đăng ký -> 401 UNAUTHENTICATED")
    void unauthenticatedCannotRegister() throws Exception {
        Event event = createPublishedEvent("Sự kiện không đăng nhập", 10, null, Set.of(k49Class1Id));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("8. Chủ sự kiện (EVENT_OWNER) gọi đăng ký -> 403 FORBIDDEN")
    void eventOwnerCannotRegister() throws Exception {
        Event event = createPublishedEvent("Sự kiện owner cố đăng ký", 10, null, Set.of(k49Class1Id));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("9. Hết quota (0-pool) -> chuyển sang WAITING_LIST FIFO (không 409 CAPACITY_FULL)")
    void quotaFullTransitionsToWaitingListFifo() throws Exception {
        Event event = createPublishedEvent("Sự kiện 1 chỗ duy nhất", 1, null, Set.of(k49Class1Id));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student2Token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitOrder").value(1))
                .andExpect(jsonPath("$.waitPosition").value(1))
                .andExpect(jsonPath("$.alreadyRegistered").value(false));

        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(2L);

        Event updated = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(updated.getRegisteredCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("10. Concurrency: quota=1, 2 sinh viên tranh suất đồng thời -> 1 REGISTERED, 1 WAITING_LIST")
    void concurrencyRaceConditionQuota1() throws Exception {
        Event event = createPublishedEvent("Sự kiện Concurrency Quota 1", 1, null, Set.of(k49Class1Id));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(2);

        AtomicInteger registeredCount = new AtomicInteger(0);
        AtomicInteger waitlistCount = new AtomicInteger(0);

        String[] tokens = {student1Token, student2Token};

        for (String token : tokens) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    MvcResult result = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                                    .header("Authorization", "Bearer " + token))
                            .andReturn();
                    if (result.getResponse().getStatus() == 201) {
                        String st = objectMapper.readTree(result.getResponse().getContentAsString()).get("status").asText();
                        if ("REGISTERED".equals(st)) {
                            registeredCount.incrementAndGet();
                        } else if ("WAITING_LIST".equals(st)) {
                            waitlistCount.incrementAndGet();
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await();
        executor.shutdown();

        assertThat(registeredCount.get()).isEqualTo(1);
        assertThat(waitlistCount.get()).isEqualTo(1);

        Event updated = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(updated.getRegisteredCount()).isEqualTo(1);
        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(2L);
    }

    @Test
    @DisplayName("11. Concurrency: quota=5, 30 sinh viên tranh suất đồng thời -> 5 REGISTERED, 25 WAITING_LIST waitOrder 1..25")
    void concurrencyRaceConditionQuota5With30Students() throws Exception {
        Event event = createPublishedEvent("Sự kiện Concurrency Quota 5 với 30 sinh viên", 5, null, Set.of(k49Class1Id));

        int totalStudents = 30;
        List<String> tokens = new ArrayList<>(totalStudents);
        for (int i = 0; i < totalStudents; i++) {
            tokens.add(createStudentToken("sim_sv_" + UUID.randomUUID().toString().substring(0, 8), k49Class1Id));
        }

        ExecutorService executor = Executors.newFixedThreadPool(10);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(totalStudents);

        AtomicInteger registeredCount = new AtomicInteger(0);
        AtomicInteger waitlistCount = new AtomicInteger(0);
        Set<Long> waitOrders = ConcurrentHashMap.newKeySet();

        for (String token : tokens) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    MvcResult result = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                                    .header("Authorization", "Bearer " + token))
                            .andReturn();
                    if (result.getResponse().getStatus() == 201) {
                        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
                        String st = body.get("status").asText();
                        if ("REGISTERED".equals(st)) {
                            registeredCount.incrementAndGet();
                        } else if ("WAITING_LIST".equals(st)) {
                            waitlistCount.incrementAndGet();
                            waitOrders.add(body.get("waitOrder").asLong());
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await();
        executor.shutdown();

        assertThat(registeredCount.get()).isEqualTo(5);
        assertThat(waitlistCount.get()).isEqualTo(25);
        assertThat(waitOrders).containsExactlyInAnyOrderElementsOf(
                LongStream.rangeClosed(1, 25).boxed().toList()
        );

        Event updated = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(updated.getRegisteredCount()).isEqualTo(5);
        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(30L);
    }

    @Test
    @DisplayName("12. Cùng 1 sinh viên gửi 10 request song song -> đúng 1 dòng được tạo, 9 request trả alreadyRegistered=true")
    void sameStudentParallel10Requests() throws Exception {
        Event event = createPublishedEvent("Sự kiện 10 request trùng", 10, null, Set.of(k49Class1Id));

        int parallelRequests = 10;
        ExecutorService executor = Executors.newFixedThreadPool(parallelRequests);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(parallelRequests);

        AtomicInteger createdCount = new AtomicInteger(0);
        AtomicInteger alreadyRegisteredCount = new AtomicInteger(0);

        for (int i = 0; i < parallelRequests; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    MvcResult result = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                                    .header("Authorization", "Bearer " + student1Token))
                            .andReturn();
                    int statusCode = result.getResponse().getStatus();
                    JsonNode node = objectMapper.readTree(result.getResponse().getContentAsString());
                    if (statusCode == 201 && !node.get("alreadyRegistered").asBoolean()) {
                        createdCount.incrementAndGet();
                    } else if (statusCode == 200 && node.get("alreadyRegistered").asBoolean()) {
                        alreadyRegisteredCount.incrementAndGet();
                    }
                } catch (Exception ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await();
        executor.shutdown();

        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(alreadyRegisteredCount.get()).isEqualTo(9);

        Event updated = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(updated.getRegisteredCount()).isEqualTo(1);
        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(1L);
    }

    @Test
    @DisplayName("13. Multi-tier event_pools (quota-rules §4): P1 mandatory, P2 no-overflow, P3 KHOA overflow->P4, P4 ALL & GET /me")
    void multiTierEventPoolsScenarioFromQuotaRules() throws Exception {
        OrgClass cntt3 = getOrCreateClass("K49CNTT3", "K49 Công nghệ thông tin 3", "Khoa Công nghệ Thông tin", (short) 2024);
        OrgClass sp1 = getOrCreateClass("K49SP1", "K49 Sư phạm 1", "Khoa Sư phạm", (short) 2024);

        Event event = createPublishedEvent(
                "Sự kiện Multi-tier Pools", 5, null, Set.of(k49Class1Id, k49Class2Id, cntt3.getId(), sp1.getId())
        );

        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);
        UUID p2 = insertPool(event.getId(), "LOP", "K49CNTT2", 1, 2, false, false, null);
        UUID p3 = insertPool(event.getId(), "KHOA", "Khoa Công nghệ Thông tin", 1, 3, true, false, null);
        UUID p4 = insertPool(event.getId(), "ALL", "ALL", 2, 4, true, false, null);

        String cntt3a = createStudentToken("sv_cntt3a_" + UUID.randomUUID().toString().substring(0, 6), cntt3.getId());
        String cntt3b = createStudentToken("sv_cntt3b_" + UUID.randomUUID().toString().substring(0, 6), cntt3.getId());
        String sp1a = createStudentToken("sv_sp1a_" + UUID.randomUUID().toString().substring(0, 6), sp1.getId());
        String sp1b = createStudentToken("sv_sp1b_" + UUID.randomUUID().toString().substring(0, 6), sp1.getId());
        String cntt2b = createStudentToken("sv_cntt2b_" + UUID.randomUUID().toString().substring(0, 6), k49Class2Id);

        // 1. sv001 (K49CNTT1) -> vào P1 (REGISTERED)
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()));

        // 2. sv002 (K49CNTT1) khi P1 đầy -> mandatory dừng tại P1, vào WAITING_LIST của P1 (không mượn P3/P4!)
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student2Token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()))
                .andExpect(jsonPath("$.waitOrder").value(1))
                .andExpect(jsonPath("$.waitPosition").value(1));

        // 3. sv003 (K49CNTT2) -> vào P2 (REGISTERED), sau đó cntt2b -> WAITING_LIST của P2 (allowOverflow=false)
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student3Token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.poolId").value(p2.toString()));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + cntt2b))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(p2.toString()))
                .andExpect(jsonPath("$.waitOrder").value(2))
                .andExpect(jsonPath("$.waitPosition").value(1));

        // 4. cntt3a -> vào P3 (KHOA CNTT), sau đó cntt3b -> P3 đầy nhưng allowOverflow=true -> mượn P4!
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + cntt3a))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.poolId").value(p3.toString()));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + cntt3b))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p4.toString()));

        // 5. sp1a -> vào suất cuối của P4 (REGISTERED), sp1b -> P4 đầy -> WAITING_LIST của P4
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + sp1a))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.poolId").value(p4.toString()));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + sp1b))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(p4.toString()))
                .andExpect(jsonPath("$.waitOrder").value(3))
                .andExpect(jsonPath("$.waitPosition").value(1));

        // 6. GET /registrations/me của sv002 trả đầy đủ waitOrder, waitPosition, waitingAt, poolId
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + student2Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()))
                .andExpect(jsonPath("$.waitOrder").value(1))
                .andExpect(jsonPath("$.waitPosition").value(1))
                .andExpect(jsonPath("$.waitingAt", not(emptyOrNullString())));
    }

    @Test
    @DisplayName("14. reserved_until: trước mốc giữ riêng không cấp suất; đến/sau mốc cấp bình thường")
    void reservedUntilBlocksBeforeAndAllowsAfter() throws Exception {
        Event event = createPublishedEvent("Sự kiện Reserved Pool", 5, null, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, false, Instant.now().plus(1, ChronoUnit.HOURS));

        // Trước reserved_until + allowOverflow=false -> WAITING_LIST ở P1
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()));

        // Cập nhật reserved_until về quá khứ -> SV2 đăng ký cấp suất REGISTERED
        jdbcTemplate.update(
                "UPDATE event_pools SET reserved_until = :past WHERE id = :id",
                new MapSqlParameterSource()
                        .addValue("past", Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES)), Types.TIMESTAMP)
                        .addValue("id", p1, Types.OTHER)
        );

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student2Token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(p1.toString()));
    }

    @Test
    @DisplayName("15. Concurrency với event_pools: 20 SV tranh pool capacity=3 (overflow sang P2=2) -> used <= capacity, không oversell")
    void concurrencyWithMultiTierEventPools() throws Exception {
        Event event = createPublishedEvent("Sự kiện Pool Concurrency", 5, null, Set.of(k49Class1Id));
        UUID p1 = insertPool(event.getId(), "LOP", "K49CNTT1", 3, 1, true, false, null);
        UUID p2 = insertPool(event.getId(), "ALL", "ALL", 2, 2, true, false, null);

        int totalStudents = 20;
        List<String> tokens = new ArrayList<>(totalStudents);
        for (int i = 0; i < totalStudents; i++) {
            tokens.add(createStudentToken("pool_sv_" + UUID.randomUUID().toString().substring(0, 8), k49Class1Id));
        }

        ExecutorService executor = Executors.newFixedThreadPool(10);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(totalStudents);
        AtomicInteger registeredCount = new AtomicInteger(0);
        AtomicInteger waitlistCount = new AtomicInteger(0);
        Set<Long> waitOrders = ConcurrentHashMap.newKeySet();

        for (String token : tokens) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    MvcResult result = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                                    .header("Authorization", "Bearer " + token))
                            .andReturn();
                    if (result.getResponse().getStatus() == 201) {
                        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
                        if ("REGISTERED".equals(body.get("status").asText())) {
                            registeredCount.incrementAndGet();
                        } else if ("WAITING_LIST".equals(body.get("status").asText())) {
                            waitlistCount.incrementAndGet();
                            waitOrders.add(body.get("waitOrder").asLong());
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await();
        executor.shutdown();

        assertThat(registeredCount.get()).isEqualTo(5);
        assertThat(waitlistCount.get()).isEqualTo(15);
        assertThat(waitOrders).containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, 15).boxed().toList());

        Integer p1Used = jdbcTemplate.queryForObject(
                "SELECT used FROM event_pools WHERE id = :id",
                new MapSqlParameterSource("id", p1), Integer.class);
        Integer p2Used = jdbcTemplate.queryForObject(
                "SELECT used FROM event_pools WHERE id = :id",
                new MapSqlParameterSource("id", p2), Integer.class);
        assertThat(p1Used).isEqualTo(3);
        assertThat(p2Used).isEqualTo(2);
    }

    @Test
    @DisplayName("16. Idempotency-Key: validate 400, replay 200, chống tái đăng ký sau CANCELLED nhưng key mới cho đăng ký lại (Rule A9)")
    void idempotencyKeyValidationReplayAndCancelBehavior() throws Exception {
        Event event = createPublishedEvent("Sự kiện Idempotency", 5, null, Set.of(k49Class1Id));

        // 1. Header rỗng hoặc > 100 ký tự -> 400 VALIDATION_FAILED
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "k".repeat(101)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 2. Đăng ký thành công với K1
        String key1 = "idem-k1-" + UUID.randomUUID();
        MvcResult first = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", key1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.alreadyRegistered").value(false))
                .andReturn();
        String regId1 = objectMapper.readTree(first.getResponse().getContentAsString()).get("id").asText();

        // 3. Replay K1 -> 200 OK alreadyRegistered=true
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", key1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(regId1))
                .andExpect(jsonPath("$.alreadyRegistered").value(true));

        // 4. Giả lập đã hủy (CANCELLED) khi cache còn NÓNG -> warm cache phải trả CANCELLED (không trả REGISTERED cũ)
        jdbcTemplate.update(
                "UPDATE registrations SET status = 'CANCELLED' WHERE id = :id",
                new MapSqlParameterSource().addValue("id", UUID.fromString(regId1), Types.OTHER)
        );
        jdbcTemplate.update(
                "UPDATE events SET registered_count = 0 WHERE id = :id",
                new MapSqlParameterSource().addValue("id", event.getId(), Types.OTHER)
        );

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", key1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(regId1))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.alreadyRegistered").value(true));

        // Xóa cache để test fallback audit_logs
        idempotencyCache.clear();

        // Retry gói tin cũ với K1 -> vẫn replay 200 alreadyRegistered=true, không tạo dòng mới!
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", key1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(regId1))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.alreadyRegistered").value(true));
        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(1L);

        // 5. Rule A9: Đăng ký lại bằng key mới K2 -> 201 Created thành công
        String key2 = "idem-k2-" + UUID.randomUUID();
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", key2))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.alreadyRegistered").value(false));
        assertThat(registrationRepository.countByEventId(event.getId())).isEqualTo(2L);
    }

    @Test
    @DisplayName("17. Tiền kiểm V2: registration_closed_early -> 409 REGISTRATION_CLOSED; student_restrictions -> 403 STUDENT_PENALIZED")
    void v2PreconditionsClosedEarlyAndStudentPenalized() throws Exception {
        Event closedEarlyEvent = createPublishedEvent("Sự kiện Đóng Sớm", 5, null, Set.of(k49Class1Id));
        jdbcTemplate.update(
                "UPDATE events SET registration_closed_early = true WHERE id = :id",
                new MapSqlParameterSource().addValue("id", closedEarlyEvent.getId(), Types.OTHER)
        );

        mockMvc.perform(post("/api/v1/events/" + closedEarlyEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));

        // Sinh viên bị phạt No-show đang hiệu lực -> 403 STUDENT_PENALIZED
        StudentIdentity penalized = createStudentIdentity("pen_sv_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        Event openEvent = createPublishedEvent("Sự kiện Kiểm tra Phạt", 5, null, Set.of(k49Class1Id));
        UUID restrictionId = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until)
                        VALUES (:id, :studentId, :sourceEventId, :bannedUntil)
                        """,
                new MapSqlParameterSource()
                        .addValue("id", restrictionId, Types.OTHER)
                        .addValue("studentId", penalized.userId(), Types.OTHER)
                        .addValue("sourceEventId", closedEarlyEvent.getId(), Types.OTHER)
                        .addValue("bannedUntil", Timestamp.from(Instant.now().plus(5, ChronoUnit.DAYS)), Types.TIMESTAMP)
        );

        mockMvc.perform(post("/api/v1/events/" + openEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + penalized.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"));

        // Sau khi được gỡ phạt (lifted_at != null) -> đăng ký thành công
        jdbcTemplate.update(
                "UPDATE student_restrictions SET lifted_at = now(), lifted_reason = 'Appeal OK' WHERE id = :id",
                new MapSqlParameterSource().addValue("id", restrictionId, Types.OTHER)
        );

        mockMvc.perform(post("/api/v1/events/" + openEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + penalized.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
    }

    @Test
    @DisplayName("18. BUG-02 Audit: từ chối ghi REGISTRATION_REJECTED + outcome=REJECTED + requestId=X-Request-Id; không ghi trùng khi replay")
    void bug02AuditLogsVerifiedInDatabase() throws Exception {
        Event event = createPublishedEvent("Sự kiện BUG-02 Audit", 1, null, Set.of(k49Class1Id));

        // 1. SV1 đăng ký thành công với X-Request-Id -> action=REGISTRATION_CREATE, outcome=SUCCESS, requestId khớp
        String traceSuccess = "req-reg-ok-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token)
                        .header("X-Request-Id", traceSuccess))
                .andExpect(status().isCreated());

        // 2. SV1 replay lại với X-Request-Id khác -> không tạo thêm audit log mới
        String traceReplay = "req-reg-replay-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student1Token)
                        .header("X-Request-Id", traceReplay))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyRegistered").value(true));

        // 3. SV3 (sai lớp) bị từ chối với X-Request-Id -> action=REGISTRATION_REJECTED, outcome=REJECTED, reasonCode=NOT_IN_AUDIENCE
        String traceRejected = "req-reg-deny-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student3Token)
                        .header("X-Request-Id", traceRejected))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_IN_AUDIENCE"));

        List<AuditLog> allLogs = auditLogRepository.findAll();

        List<AuditLog> successLogs = allLogs.stream()
                .filter(l -> traceSuccess.equals(l.getRequestId()))
                .toList();
        assertThat(successLogs).hasSize(1);
        assertThat(successLogs.get(0).getAction()).isEqualTo("REGISTRATION_CREATE");
        assertThat(successLogs.get(0).getOutcome()).isEqualTo("SUCCESS");
        assertThat(successLogs.get(0).getActorId()).isEqualTo(student1Id);

        assertThat(allLogs.stream().filter(l -> traceReplay.equals(l.getRequestId())).toList()).isEmpty();

        List<AuditLog> rejectedLogs = allLogs.stream()
                .filter(l -> traceRejected.equals(l.getRequestId()))
                .toList();
        assertThat(rejectedLogs).hasSize(1);
        assertThat(rejectedLogs.get(0).getAction()).isEqualTo("REGISTRATION_REJECTED");
        assertThat(rejectedLogs.get(0).getOutcome()).isEqualTo("REJECTED");
        assertThat(rejectedLogs.get(0).getReasonCode()).isEqualTo("NOT_IN_AUDIENCE");
        assertThat(rejectedLogs.get(0).getTargetId()).isEqualTo(event.getId().toString());
    }

    @Test
    @DisplayName("19. Warm cache replay: làm mới NO_SHOW từ DB và giữ nguyên kiểm tra precondition (closedEarly, CANCELLED, LOCKED)")
    void warmCacheReplayRefreshesNoShowAndEnforcesPreconditions() throws Exception {
        StudentIdentity student = createStudentIdentity("warm_pre_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        Event event = createPublishedEvent("Sự kiện Warm Cache Preconditions", 5, null, Set.of(k49Class1Id));
        String key = "idem-warm-" + UUID.randomUUID();

        MvcResult created = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student.token())
                        .header("Idempotency-Key", key))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andReturn();
        UUID regId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText());

        // Chuyển sang NO_SHOW khi cache còn nóng -> warm replay phải trả NO_SHOW
        jdbcTemplate.update(
                "UPDATE registrations SET status = 'NO_SHOW' WHERE id = :id",
                new MapSqlParameterSource().addValue("id", regId, Types.OTHER)
        );
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student.token())
                        .header("Idempotency-Key", key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(regId.toString()))
                .andExpect(jsonPath("$.status").value("NO_SHOW"))
                .andExpect(jsonPath("$.alreadyRegistered").value(true));

        // Đóng đăng ký sớm khi cache còn nóng -> 409 REGISTRATION_CLOSED
        jdbcTemplate.update(
                "UPDATE events SET registration_closed_early = true WHERE id = :id",
                new MapSqlParameterSource().addValue("id", event.getId(), Types.OTHER)
        );
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student.token())
                        .header("Idempotency-Key", key))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));

        // Sự kiện bị hủy khi cache còn nóng -> 409 EVENT_NOT_PUBLISHED
        jdbcTemplate.update(
                "UPDATE events SET registration_closed_early = false, status = 'CANCELLED' WHERE id = :id",
                new MapSqlParameterSource().addValue("id", event.getId(), Types.OTHER)
        );
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student.token())
                        .header("Idempotency-Key", key))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_PUBLISHED"));

        // Khôi phục PUBLISHED nhưng khóa tài khoản SV khi cache còn nóng:
        // - HTTP Bearer bị SessionJwtValidator chặn sớm -> 401 SESSION_REVOKED
        // - Gọi trực tiếp RegistrationService (bỏ qua JWT filter) -> 403 FORBIDDEN + REGISTRATION_REJECTED audit
        jdbcTemplate.update(
                "UPDATE events SET status = 'PUBLISHED' WHERE id = :id",
                new MapSqlParameterSource().addValue("id", event.getId(), Types.OTHER)
        );
        jdbcTemplate.update(
                "UPDATE app_user SET status = 'LOCKED' WHERE id = :id",
                new MapSqlParameterSource().addValue("id", student.userId(), Types.OTHER)
        );
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student.token())
                        .header("Idempotency-Key", key))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        String traceLocked = "req-warm-locked-" + UUID.randomUUID().toString().substring(0, 8);
        Jwt lockedJwt = Jwt.withTokenValue("locked-test-tok")
                .header("alg", "HS256")
                .subject(student.userId().toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("STUDENT"))
                .claim("classId", k49Class1Id.toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        lockedJwt,
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))
                )
        );
        try {
            assertThatThrownBy(() -> registrationService.register(event.getId(), key, traceLocked))
                    .isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).getErrorCode())
                    .isEqualTo(ErrorCode.FORBIDDEN);
        } finally {
            SecurityContextHolder.clearContext();
        }

        List<AuditLog> lockedAuditLogs = auditLogRepository.findAll().stream()
                .filter(l -> traceLocked.equals(l.getRequestId()))
                .toList();
        assertThat(lockedAuditLogs).hasSize(1);
        assertThat(lockedAuditLogs.get(0).getAction()).isEqualTo("REGISTRATION_REJECTED");
        assertThat(lockedAuditLogs.get(0).getOutcome()).isEqualTo("REJECTED");
        assertThat(lockedAuditLogs.get(0).getReasonCode()).isEqualTo("FORBIDDEN");
    }

    @Test
    @DisplayName("20. QE-40: Hủy REGISTERED trước mốc 12h hoàn đúng pool_id, đôn FIFO cùng pool, đẩy Outbox -> Notification")
    void cancelRegisteredBeforeCutoffRefundsExactPoolPromotesSamePoolFifoAndDeliversOutboxNotification() throws Exception {
        Event event = createPublishedEvent("QE-40 Pool Refund & Promote", 2, null, Set.of(k49Class1Id, k49Class2Id));
        UUID pool1 = insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);
        UUID pool2 = insertPool(event.getId(), "LOP", "K49CNTT2", 1, 2, false, true, null);

        StudentIdentity p1Holder = createStudentIdentity("q40_p1h_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity p1Waiter1 = createStudentIdentity("q40_p1w1_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity p1Waiter2 = createStudentIdentity("q40_p1w2_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity p2Holder = createStudentIdentity("q40_p2h_" + UUID.randomUUID().toString().substring(0, 6), k49Class2Id);
        StudentIdentity p2Waiter = createStudentIdentity("q40_p2w_" + UUID.randomUUID().toString().substring(0, 6), k49Class2Id);

        MvcResult regP1Holder = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + p1Holder.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(pool1.toString()))
                .andReturn();
        String p1HolderRegId = objectMapper.readTree(regP1Holder.getResponse().getContentAsString()).get("id").asText();

        MvcResult regP1Waiter1 = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + p1Waiter1.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(pool1.toString()))
                .andReturn();
        String p1Waiter1RegId = objectMapper.readTree(regP1Waiter1.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + p1Waiter2.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(pool1.toString()));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + p2Holder.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(pool2.toString()));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + p2Waiter.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(pool2.toString()));

        String traceCancel = "req-q40-ok-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + p1Holder.token())
                        .header("X-Request-Id", traceCancel))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(p1HolderRegId))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // P1 waiter1 promoted to REGISTERED; P1 waiter2 advances to waitPosition=1; P2 waiter untouched
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + p1Waiter1.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(pool1.toString()))
                .andExpect(jsonPath("$.waitOrder").doesNotExist());

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + p1Waiter2.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitPosition").value(1));

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + p2Waiter.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(pool2.toString()))
                .andExpect(jsonPath("$.waitPosition").value(1));

        Integer pool1Used = jdbcTemplate.queryForObject(
                "SELECT used FROM event_pools WHERE id = :id",
                new MapSqlParameterSource("id", pool1),
                Integer.class
        );
        assertThat(pool1Used).isEqualTo(1);
        assertThat(eventRepository.findById(event.getId()).orElseThrow().getRegisteredCount()).isEqualTo(2);

        // Outbox -> Notification delivery
        outboxPoller.pollOnce();
        List<Map<String, Object>> outboxRows = jdbcTemplate.queryForList("""
                        SELECT status, payload->>'userId' AS user_id, payload->>'registrationId' AS reg_id
                        FROM outbox_events
                        WHERE event_type = 'NOTIFY_WAITLIST_PROMOTED'
                          AND payload->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource("eventId", event.getId().toString())
        );
        assertThat(outboxRows).hasSize(1);
        assertThat(outboxRows.get(0).get("status")).isEqualTo("PROCESSED");
        assertThat(outboxRows.get(0).get("user_id")).isEqualTo(p1Waiter1.userId().toString());
        assertThat(outboxRows.get(0).get("reg_id")).isEqualTo(p1Waiter1RegId);

        Integer notificationCount = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM notifications
                        WHERE user_id = :userId
                          AND type = 'NOTIFY_WAITLIST_PROMOTED'
                          AND payload->>'eventId' = :eventId
                        """,
                new MapSqlParameterSource()
                        .addValue("userId", p1Waiter1.userId(), Types.OTHER)
                        .addValue("eventId", event.getId().toString(), Types.VARCHAR),
                Integer.class
        );
        assertThat(notificationCount).isEqualTo(1);

        List<AuditLog> traceLogs = auditLogRepository.findAll().stream()
                .filter(l -> traceCancel.equals(l.getRequestId()))
                .toList();
        assertThat(traceLogs)
                .extracting(AuditLog::getAction)
                .containsExactlyInAnyOrder("REGISTRATION_CANCEL", "WAITLIST_PROMOTED");
    }

    @Test
    @DisplayName("21. QE-40 C3: REGISTERED bị chặn 409 CANCELLATION_CUTOFF_PASSED trong 12h cuối; WAITING_LIST miễn mốc 12h")
    void cancelCutoffBlocksRegisteredInside12hWindowAndAllowsWaitingList() throws Exception {
        Event event = createPublishedEvent("QE-40 Cutoff 12h", 1, null, Set.of(k49Class1Id));
        UUID pool1 = insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);

        StudentIdentity holder = createStudentIdentity("q40_c3h_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity waiter = createStudentIdentity("q40_c3w_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holder.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + waiter.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"));

        // Move start_at to now + 12h (so server_time >= start_at - 12h)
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

        String traceRejected = "req-q40-c3-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + holder.token())
                        .header("X-Request-Id", traceRejected))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CANCELLATION_CUTOFF_PASSED"));

        // Holder remains REGISTERED and pool.used remains 1
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + holder.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        // Waiter is exempt from 12h cutoff and can cancel anytime without changing quota
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + waiter.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        Integer poolUsed = jdbcTemplate.queryForObject(
                "SELECT used FROM event_pools WHERE id = :id",
                new MapSqlParameterSource("id", pool1),
                Integer.class
        );
        assertThat(poolUsed).isEqualTo(1);
        assertThat(eventRepository.findById(event.getId()).orElseThrow().getRegisteredCount()).isEqualTo(1);

        List<AuditLog> rejectedLogs = auditLogRepository.findAll().stream()
                .filter(l -> traceRejected.equals(l.getRequestId()))
                .toList();
        assertThat(rejectedLogs).hasSize(1);
        assertThat(rejectedLogs.get(0).getAction()).isEqualTo("REGISTRATION_CANCEL");
        assertThat(rejectedLogs.get(0).getOutcome()).isEqualTo("REJECTED");
        assertThat(rejectedLogs.get(0).getReasonCode()).isEqualTo("CANCELLATION_CUTOFF_PASSED");
    }

    @Test
    @DisplayName("22. QE-40: Tiếp tục auto-promote sau registration_deadline và registration_closed_early miễn trước startAt - 12h")
    void cancelPromotesAfterRegistrationDeadlineAndEarlyCloseBefore12hCutoff() throws Exception {
        Event event = createPublishedEvent("QE-40 Post-Deadline Promote", 1, null, Set.of(k49Class1Id));
        insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);

        StudentIdentity holder = createStudentIdentity("q40_pdh_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity waiter = createStudentIdentity("q40_pdw_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holder.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + waiter.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"));

        // Close registration both via past deadline and registration_closed_early, while startAt is still > 12h away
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

        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + holder.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + waiter.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        Integer outboxCount = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM outbox_events
                        WHERE event_type = 'NOTIFY_WAITLIST_PROMOTED'
                          AND payload->>'eventId' = :eventId
                          AND payload->>'userId' = :userId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", event.getId().toString(), Types.VARCHAR)
                        .addValue("userId", waiter.userId().toString(), Types.VARCHAR),
                Integer.class
        );
        assertThat(outboxCount).isEqualTo(1);
    }

    @Test
    @DisplayName("23. QE-40: Bỏ qua ứng viên không đủ điều kiện (STUDENT_PENALIZED, USER_NOT_ACTIVE, NOT_IN_AUDIENCE) và đôn người kế tiếp")
    void cancelSkipsIneligibleWaitlistCandidatesAndPromotesNextValid() throws Exception {
        Event event = createPublishedEvent("QE-40 Skip Ineligible", 1, null, Set.of(k49Class1Id));
        UUID pool1 = insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);

        StudentIdentity holder = createStudentIdentity("q40_skh_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity w1Penalized = createStudentIdentity("q40_sk1_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity w2Locked = createStudentIdentity("q40_sk2_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity w3MovedClass = createStudentIdentity("q40_sk3_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity w4Valid = createStudentIdentity("q40_sk4_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holder.token()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w1Penalized.token()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w2Locked.token()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w3MovedClass.token()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w4Valid.token()))
                .andExpect(status().isCreated());

        // Make w1 penalized, w2 locked, w3 transferred to another class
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
                        .addValue("id", w3MovedClass.userId(), Types.OTHER)
        );

        String traceSkip = "req-q40-skip-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + holder.token())
                        .header("X-Request-Id", traceSkip))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // w4 is promoted; w1 & w3 stay WAITING_LIST
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w4Valid.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(pool1.toString()));

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w1Penalized.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"));

        List<AuditLog> skipAndPromoteLogs = auditLogRepository.findAll().stream()
                .filter(l -> traceSkip.equals(l.getRequestId()))
                .toList();
        assertThat(skipAndPromoteLogs.stream().filter(l -> "WAITLIST_PROMOTE_SKIPPED".equals(l.getAction())).toList())
                .extracting(AuditLog::getReasonCode)
                .containsExactlyInAnyOrder("STUDENT_PENALIZED", "USER_NOT_ACTIVE", "NOT_IN_AUDIENCE");
        assertThat(skipAndPromoteLogs.stream().filter(l -> "WAITLIST_PROMOTED".equals(l.getAction())).toList())
                .hasSize(1);
    }

    @Test
    @DisplayName("24. QE-40: Đăng ký lại sau CANCELLED thành công; replay Idempotency-Key hủy cũ không hủy bản ghi mới")
    void reRegisterAfterCancelledSucceedsAndOldCancelIdempotencyKeyDoesNotCancelNewRegistration() throws Exception {
        Event event = createPublishedEvent("QE-40 ReRegister & Idem Cancel", 2, null, Set.of(k49Class1Id));
        UUID pool1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, true, null);
        StudentIdentity student = createStudentIdentity("q40_re_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);

        MvcResult reg1 = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student.token()))
                .andExpect(status().isCreated())
                .andReturn();
        String reg1Id = objectMapper.readTree(reg1.getResponse().getContentAsString()).get("id").asText();

        String cancelKey1 = "idem-del-1-" + UUID.randomUUID();
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + student.token())
                        .header("Idempotency-Key", cancelKey1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(reg1Id))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // Repeat DELETE without key is idempotent (doesn't touch quota)
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + student.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(reg1Id))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // Re-register after CANCELLED -> 201 Created with new registration id
        MvcResult reg2 = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(pool1.toString()))
                .andReturn();
        String reg2Id = objectMapper.readTree(reg2.getResponse().getContentAsString()).get("id").asText();
        assertThat(reg2Id).isNotEqualTo(reg1Id);

        // Replay old cancelKey1 (both warm and cold cache) -> returns old reg1Id CANCELLED without cancelling reg2!
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + student.token())
                        .header("Idempotency-Key", cancelKey1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(reg1Id))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        idempotencyCache.clear();
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + student.token())
                        .header("Idempotency-Key", cancelKey1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(reg1Id))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + student.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(reg2Id))
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        assertThat(eventRepository.findById(event.getId()).orElseThrow().getRegisteredCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("25. QE-40: Skip OUT_OF_POOL_SCOPE trên PostgreSQL thật khi ứng viên còn trong audience nhưng lệch scope pool")
    void cancelSkipsOutOfPoolScopeCandidateOnRealPostgresAndPromotesNextValid() throws Exception {
        Event event = createPublishedEvent("QE-40 Out Of Pool Scope PG", 1, null, Set.of(k49Class1Id, k49Class2Id));
        UUID pool1 = insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);

        StudentIdentity holder = createStudentIdentity("q40_ops_h_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity w1OutOfPool = createStudentIdentity("q40_ops_1_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity w2Valid = createStudentIdentity("q40_ops_2_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holder.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w1OutOfPool.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(pool1.toString()));
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + w2Valid.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.poolId").value(pool1.toString()));

        // Chuyển w1 sang K49CNTT2 (vẫn thuộc event_audience nhưng không còn khớp pool LOP=K49CNTT1)
        jdbcTemplate.update(
                "UPDATE app_user SET class_id = :newClassId WHERE id = :id",
                new MapSqlParameterSource()
                        .addValue("newClassId", k49Class2Id, Types.OTHER)
                        .addValue("id", w1OutOfPool.userId(), Types.OTHER)
        );

        String traceId = "req-q40-ops-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + holder.token())
                        .header("X-Request-Id", traceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + w2Valid.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.poolId").value(pool1.toString()));

        List<AuditLog> logs = auditLogRepository.findAll().stream()
                .filter(l -> traceId.equals(l.getRequestId()))
                .toList();
        assertThat(logs.stream().filter(l -> "WAITLIST_PROMOTE_SKIPPED".equals(l.getAction())).toList())
                .extracting(AuditLog::getReasonCode)
                .containsExactly("OUT_OF_POOL_SCOPE");
        assertThat(logs.stream().filter(l -> "WAITLIST_PROMOTED".equals(l.getAction())).toList())
                .hasSize(1);
    }

    @Test
    @DisplayName("26. QE-40: Chế tài đang tạm dừng bởi khiếu nại (paused_by_appeal_id), hết hạn hoặc đã gỡ vẫn được đôn hợp lệ")
    void cancelPromotesWaitlistCandidatesWhoseRestrictionsArePausedExpiredOrLifted() throws Exception {
        Event event = createPublishedEvent("QE-40 Inactive Restrictions", 3, null, Set.of(k49Class1Id));
        UUID pool1 = insertPool(event.getId(), "LOP", "K49CNTT1", 3, 1, false, true, null);
        Event unrelatedEvent = createPublishedEvent("QE-40 Appeal Source", 1, null, Set.of(k49Class1Id));

        StudentIdentity h1 = createStudentIdentity("q40_ir_h1_" + UUID.randomUUID().toString().substring(0, 5), k49Class1Id);
        StudentIdentity h2 = createStudentIdentity("q40_ir_h2_" + UUID.randomUUID().toString().substring(0, 5), k49Class1Id);
        StudentIdentity h3 = createStudentIdentity("q40_ir_h3_" + UUID.randomUUID().toString().substring(0, 5), k49Class1Id);
        StudentIdentity w1Paused = createStudentIdentity("q40_ir_w1_" + UUID.randomUUID().toString().substring(0, 5), k49Class1Id);
        StudentIdentity w2Expired = createStudentIdentity("q40_ir_w2_" + UUID.randomUUID().toString().substring(0, 5), k49Class1Id);
        StudentIdentity w3Lifted = createStudentIdentity("q40_ir_w3_" + UUID.randomUUID().toString().substring(0, 5), k49Class1Id);

        for (StudentIdentity s : List.of(h1, h2, h3, w1Paused, w2Expired, w3Lifted)) {
            mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                            .header("Authorization", "Bearer " + s.token()))
                    .andExpect(status().isCreated());
        }

        UUID appealId = UUID.randomUUID();
        Instant now = Instant.now();
        jdbcTemplate.update("""
                        INSERT INTO appeals (
                            id, event_id, student_id, round, assigned_role, category, status, reason, t0_anchor_at, deadline_at
                        ) VALUES (
                            :id, :eventId, :studentId, 1, 'CVHT', 'NO_SHOW_WAIVER', 'PENDING', 'Khiếu nại test', :t0, :deadline
                        )
                        """,
                new MapSqlParameterSource()
                        .addValue("id", appealId, Types.OTHER)
                        .addValue("eventId", unrelatedEvent.getId(), Types.OTHER)
                        .addValue("studentId", w1Paused.userId(), Types.OTHER)
                        .addValue("t0", Timestamp.from(now.minus(1, ChronoUnit.HOURS)), Types.TIMESTAMP)
                        .addValue("deadline", Timestamp.from(now.plus(48, ChronoUnit.HOURS)), Types.TIMESTAMP)
        );
        jdbcTemplate.update("""
                        INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until, paused_by_appeal_id)
                        VALUES (:id, :studentId, :eventId, :bannedUntil, :appealId)
                        """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("studentId", w1Paused.userId(), Types.OTHER)
                        .addValue("eventId", unrelatedEvent.getId(), Types.OTHER)
                        .addValue("bannedUntil", Timestamp.from(now.plus(5, ChronoUnit.DAYS)), Types.TIMESTAMP)
                        .addValue("appealId", appealId, Types.OTHER)
        );
        jdbcTemplate.update("""
                        INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until)
                        VALUES (:id, :studentId, :eventId, :bannedUntil)
                        """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("studentId", w2Expired.userId(), Types.OTHER)
                        .addValue("eventId", unrelatedEvent.getId(), Types.OTHER)
                        .addValue("bannedUntil", Timestamp.from(now.minus(1, ChronoUnit.MINUTES)), Types.TIMESTAMP)
        );
        jdbcTemplate.update("""
                        INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until, lifted_by, lifted_reason, lifted_at)
                        VALUES (:id, :studentId, :eventId, :bannedUntil, :liftedBy, 'Admin gỡ ban', :liftedAt)
                        """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("studentId", w3Lifted.userId(), Types.OTHER)
                        .addValue("eventId", unrelatedEvent.getId(), Types.OTHER)
                        .addValue("bannedUntil", Timestamp.from(now.plus(5, ChronoUnit.DAYS)), Types.TIMESTAMP)
                        .addValue("liftedBy", ownerId, Types.OTHER)
                        .addValue("liftedAt", Timestamp.from(now.minus(1, ChronoUnit.MINUTES)), Types.TIMESTAMP)
        );

        for (StudentIdentity h : List.of(h1, h2, h3)) {
            mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", "Bearer " + h.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
        }

        for (StudentIdentity promoted : List.of(w1Paused, w2Expired, w3Lifted)) {
            mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", "Bearer " + promoted.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REGISTERED"))
                    .andExpect(jsonPath("$.poolId").value(pool1.toString()));
        }
    }

    @Test
    @DisplayName("27. QE-40: reserved_until > now hoặc toàn bộ waitlist không hợp lệ -> giữ nguyên suất đã hoàn và 0 Outbox")
    void cancelWithReservedUntilOrAllIneligibleWaitlistKeepsRefundedSlotAndNoOutbox() throws Exception {
        // Case A: reserved_until > now -> chặn đôn dù có waitlist
        Event reservedEvent = createPublishedEvent("QE-40 Reserved Pool", 1, null, Set.of(k49Class1Id));
        UUID reservedPoolId = insertPool(reservedEvent.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);
        StudentIdentity holderA = createStudentIdentity("q40_rsv_h_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity waiterA = createStudentIdentity("q40_rsv_w_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);

        mockMvc.perform(post("/api/v1/events/" + reservedEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holderA.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        mockMvc.perform(post("/api/v1/events/" + reservedEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + waiterA.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"));

        jdbcTemplate.update(
                "UPDATE event_pools SET reserved_until = :reservedUntil WHERE id = :poolId",
                new MapSqlParameterSource()
                        .addValue("poolId", reservedPoolId, Types.OTHER)
                        .addValue("reservedUntil", Timestamp.from(Instant.now().plus(2, ChronoUnit.HOURS)), Types.TIMESTAMP)
        );

        mockMvc.perform(delete("/api/v1/events/" + reservedEvent.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + holderA.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        Integer reservedUsed = jdbcTemplate.queryForObject(
                "SELECT used FROM event_pools WHERE id = :id",
                new MapSqlParameterSource("id", reservedPoolId),
                Integer.class
        );
        assertThat(reservedUsed).isEqualTo(0);
        assertThat(eventRepository.findById(reservedEvent.getId()).orElseThrow().getRegisteredCount()).isEqualTo(0);
        mockMvc.perform(get("/api/v1/events/" + reservedEvent.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + waiterA.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"));

        // Case B: Toàn bộ waitlist không hợp lệ -> suất thực sự được hoàn và 0 Outbox
        Event allSkipEvent = createPublishedEvent("QE-40 All Waitlist Ineligible", 1, null, Set.of(k49Class1Id));
        UUID allSkipPoolId = insertPool(allSkipEvent.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);
        StudentIdentity holderB = createStudentIdentity("q40_ask_h_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity waiterB = createStudentIdentity("q40_ask_w_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);

        mockMvc.perform(post("/api/v1/events/" + allSkipEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holderB.token()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/events/" + allSkipEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + waiterB.token()))
                .andExpect(status().isCreated());

        jdbcTemplate.update(
                "UPDATE app_user SET status = 'LOCKED' WHERE id = :id",
                new MapSqlParameterSource("id", waiterB.userId())
        );

        mockMvc.perform(delete("/api/v1/events/" + allSkipEvent.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + holderB.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        Integer allSkipUsed = jdbcTemplate.queryForObject(
                "SELECT used FROM event_pools WHERE id = :id",
                new MapSqlParameterSource("id", allSkipPoolId),
                Integer.class
        );
        assertThat(allSkipUsed).isEqualTo(0);
        assertThat(eventRepository.findById(allSkipEvent.getId()).orElseThrow().getRegisteredCount()).isEqualTo(0);
        Integer outboxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = 'NOTIFY_WAITLIST_PROMOTED' AND payload->>'eventId' IN (:e1, :e2)",
                new MapSqlParameterSource()
                        .addValue("e1", reservedEvent.getId().toString(), Types.VARCHAR)
                        .addValue("e2", allSkipEvent.getId().toString(), Types.VARCHAR),
                Integer.class
        );
        assertThat(outboxCount).isEqualTo(0);
    }

    @Test
    @DisplayName("28. QE-40: Hủy + đăng ký lại đồng bộ EventDetail, hủy WAITING_LIST rồi đăng ký lại, và chặn quá hạn/bị ban/vào cuối waitlist")
    void reRegisterEdgesAndEventDetailConsistency() throws Exception {
        Event event = createPublishedEvent("QE-40 ReRegister Edges", 1, null, Set.of(k49Class1Id));
        insertPool(event.getId(), "LOP", "K49CNTT1", 1, 1, false, true, null);

        StudentIdentity s1 = createStudentIdentity("q40_re_1_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity s2 = createStudentIdentity("q40_re_2_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);

        // s1 đăng ký REGISTERED -> hủy -> đăng ký lại -> GET /events/{id} trả myRegistrationStatus = REGISTERED
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + s1.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + s1.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + s1.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        mockMvc.perform(get("/api/v1/events/" + event.getId())
                        .header("Authorization", "Bearer " + s1.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.myRegistrationStatus").value("REGISTERED"));

        // s2 vào WAITING_LIST (waitOrder = 1) -> hủy WAITING_LIST -> đăng ký lại khi đầy nhận waitOrder mới (> 1)
        MvcResult wl1 = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + s2.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andReturn();
        long firstWaitOrder = objectMapper.readTree(wl1.getResponse().getContentAsString()).get("waitOrder").asLong();

        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + s2.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        MvcResult wl2 = mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + s2.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andReturn();
        long secondWaitOrder = objectMapper.readTree(wl2.getResponse().getContentAsString()).get("waitOrder").asLong();
        assertThat(secondWaitOrder).isGreaterThan(firstWaitOrder);

        // s2 hủy lại, bị ban -> đăng ký lại bị chặn 403 STUDENT_PENALIZED
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + s2.token()))
                .andExpect(status().isOk());
        jdbcTemplate.update("""
                        INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until)
                        VALUES (:id, :studentId, :eventId, :bannedUntil)
                        """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("studentId", s2.userId(), Types.OTHER)
                        .addValue("eventId", event.getId(), Types.OTHER)
                        .addValue("bannedUntil", Timestamp.from(Instant.now().plus(2, ChronoUnit.DAYS)), Types.TIMESTAMP)
        );
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + s2.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"));

        // s1 hủy khi đã quá registration_deadline -> đăng ký lại bị chặn 409 REGISTRATION_CLOSED
        jdbcTemplate.update(
                "UPDATE events SET registration_deadline = :past WHERE id = :id",
                new MapSqlParameterSource()
                        .addValue("id", event.getId(), Types.OTHER)
                        .addValue("past", Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES)), Types.TIMESTAMP)
        );
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + s1.token()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + s1.token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));
    }

    @Test
    @DisplayName("29. QE-40: Đã có attendance ACCEPTED bị chặn hủy (409 ALREADY_CHECKED_IN); sinh viên đã hủy bị chặn điểm danh (403 NOT_REGISTERED)")
    void crossFeatureAttendanceGuardBlocksCancelAndCancelledStudentCannotCheckIn() throws Exception {
        Event event = createPublishedEvent("QE-40 Attendance Cross-Feature", 2, null, Set.of(k49Class1Id));
        UUID pool1 = insertPool(event.getId(), "LOP", "K49CNTT1", 2, 1, false, true, null);
        // Mở cửa sổ điểm danh trong quá khứ (giả lập sự kiện mở điểm danh sớm)
        jdbcTemplate.update(
                "UPDATE events SET attendance_open_at = :attOpen WHERE id = :id",
                new MapSqlParameterSource()
                        .addValue("id", event.getId(), Types.OTHER)
                        .addValue("attOpen", Timestamp.from(Instant.now().minus(10, ChronoUnit.MINUTES)), Types.TIMESTAMP)
        );

        StudentIdentity checkedInStudent = createStudentIdentity("q40_att_1_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);
        StudentIdentity cancelledStudent = createStudentIdentity("q40_att_2_" + UUID.randomUUID().toString().substring(0, 6), k49Class1Id);

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + checkedInStudent.token()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + cancelledStudent.token()))
                .andExpect(status().isCreated());

        // Ghi nhận attendance ACCEPTED cho checkedInStudent
        jdbcTemplate.update("""
                        INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at)
                        VALUES (:id, :eventId, :studentId, 'DYNAMIC_QR', 'ACCEPTED', :recordedAt)
                        """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("eventId", event.getId(), Types.OTHER)
                        .addValue("studentId", checkedInStudent.userId(), Types.OTHER)
                        .addValue("recordedAt", Timestamp.from(Instant.now()), Types.TIMESTAMP)
        );

        // Chặn hủy với 409 ALREADY_CHECKED_IN, giữ nguyên pool.used = 2
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + checkedInStudent.token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_CHECKED_IN"));

        Integer poolUsed = jdbcTemplate.queryForObject(
                "SELECT used FROM event_pools WHERE id = :id",
                new MapSqlParameterSource("id", pool1),
                Integer.class
        );
        assertThat(poolUsed).isEqualTo(2);

        // cancelledStudent hủy thành công -> sau đó điểm danh QR bị chặn 403 NOT_REGISTERED
        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + cancelledStudent.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/attendance/qr")
                        .header("Authorization", "Bearer " + cancelledStudent.token())
                        .header("Idempotency-Key", "qr-after-cancel-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"qrToken\":\"dummy-token\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_REGISTERED"));
    }
}
