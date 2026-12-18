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
import org.springframework.http.MediaType;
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
import vn.edu.qnu.events.student.OrgClassRepository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests on real PostgreSQL 17 for {@code GET /api/v1/me/restrictions} ({@code QE-14} / R9):
 * RBAC across 5 roles, cross-student isolation, manual lift removal, appeal PAUSED/REJECTED/ACCEPTED,
 * exact expiry exclusion, and deterministic ACTIVE-first ordering.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.scheduling.enabled=false",
        "spring.datasource.hikari.maximum-pool-size=12"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(StudentMyRestrictionsIT.TestClockConfig.class)
class StudentMyRestrictionsIT {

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
    private AppUserRepository appUserRepository;

    @Autowired
    private AuthSessionRepository authSessionRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private OrgClassRepository orgClassRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private NamedParameterJdbcTemplate jdbcTemplate;

    @Autowired
    private NoShowRestrictionService noShowRestrictionService;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private AppUser owner1User;
    private AppUser cvht1User;
    private AppUser adminUser;
    private String owner1Token;
    private String cvht1Token;
    private String adminToken;
    private UUID k49Class1Id;
    private String encodedDemoPassword;

    private final Set<UUID> createdEventIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdUserIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdSessionIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdAdvisorAssignmentIds = ConcurrentHashMap.newKeySet();

    private record UserIdentity(UUID userId, String token) {
    }

    @BeforeEach
    void setUp() {
        RegistrationItCleanup.isolatePreExistingEvents(jdbcTemplate);
        testClock.reset();
        owner1User = appUserRepository.findByLoginId("owner01").orElseThrow();
        cvht1User = appUserRepository.findByLoginId("cvht01").orElseThrow();
        adminUser = appUserRepository.findByLoginId("admin01").orElseThrow();
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        encodedDemoPassword = passwordEncoder.encode("Demo@12345");
        owner1Token = issueLongLivedToken(owner1User);
        cvht1Token = issueLongLivedToken(cvht1User);
        adminToken = issueLongLivedToken(adminUser);
    }

    @AfterEach
    void tearDown() {
        testClock.reset();
        for (UUID assignmentId : createdAdvisorAssignmentIds) {
            jdbcTemplate.update(
                    "DELETE FROM advisor_class_assignment WHERE id = :id",
                    new MapSqlParameterSource("id", assignmentId)
            );
        }
        createdAdvisorAssignmentIds.clear();
        if (!createdSessionIds.isEmpty()) {
            jdbcTemplate.update(
                    "DELETE FROM auth_session WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", createdSessionIds)
            );
            createdSessionIds.clear();
        }
        RegistrationItCleanup.cleanup(jdbcTemplate, createdEventIds, createdUserIds);
        createdEventIds.clear();
        createdUserIds.clear();
    }

    @Test
    @DisplayName("1. RBAC 5 vai trò, danh sách rỗng [], cô lập giữa các SV và không ghi audit khi đọc")
    void rbacEmptyListCrossStudentIsolationAndNoReadAudit() throws Exception {
        UserIdentity studentA = createUserIdentity("mr_a", Set.of("STUDENT"));
        UserIdentity studentB = createUserIdentity("mr_b", Set.of("STUDENT"));
        UserIdentity bcsOnly = createUserIdentity("mr_bcs", Set.of("CLASS_REPRESENTATIVE"));

        mockMvc.perform(get("/api/v1/me/restrictions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        for (String nonStudentToken : List.of(owner1Token, cvht1Token, adminToken, bcsOnly.token())) {
            mockMvc.perform(get("/api/v1/me/restrictions")
                            .header("Authorization", "Bearer " + nonStudentToken))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        mockMvc.perform(post("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + studentA.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(delete("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + studentA.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        Integer auditsBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE actor_id = :id",
                new MapSqlParameterSource("id", studentA.userId()),
                Integer.class
        );

        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + studentA.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        Event sourceEvent = createPastEvent(Instant.now().minus(48, ChronoUnit.HOURS));
        insertRegistration(sourceEvent.getId(), studentA.userId(), Instant.now().minus(5, ChronoUnit.DAYS));
        noShowRestrictionService.processEvent(sourceEvent.getId());

        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + studentA.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].studentId").value(studentA.userId().toString()))
                .andExpect(jsonPath("$[0].sourceEventId").value(sourceEvent.getId().toString()))
                .andExpect(jsonPath("$[0].sourceEventTitle").value(sourceEvent.getTitle()))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"));

        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + studentB.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        Integer auditsAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE actor_id = :id",
                new MapSqlParameterSource("id", studentA.userId()),
                Integer.class
        );
        assertThat(auditsAfter).isEqualTo(auditsBefore);
    }

    @Test
    @DisplayName("2. Vòng đời chuẩn R9: ACTIVE -> Lift [], PAUSED (kể cả quá bannedUntil gốc), REJECTED gia hạn, ACCEPTED [], hết hạn & thứ tự")
    void fullLifecycleTransitionsAndDeterministicOrdering() throws Exception {
        ensureCvhtAssignmentForClass1();
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        testClock.freeze(t0);

        UserIdentity sv = createUserIdentity("mr_life", Set.of("STUDENT"));
        Event evLift = createPastEvent(t0.minus(48, ChronoUnit.HOURS));
        Event evAppealReject = createPastEvent(t0.minus(48, ChronoUnit.HOURS));
        Event evAppealAccept = createPastEvent(t0.minus(48, ChronoUnit.HOURS));

        insertRegistration(evLift.getId(), sv.userId(), t0.minus(5, ChronoUnit.DAYS));
        noShowRestrictionService.processEvent(evLift.getId());

        UUID liftRestrictionId = findRestrictionId(evLift.getId(), sv.userId());
        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + sv.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(liftRestrictionId.toString()))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"));

        // Owner gỡ phạt thủ công -> GET /api/v1/me/restrictions lập tức trả []
        mockMvc.perform(post("/api/v1/restrictions/" + liftRestrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Đã xác nhận bổ sung minh chứng"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LIFTED"));

        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + sv.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Tạo phạt mới ở T0 (banned_until = T0 + 7d) -> nộp khiếu nại ở T1 (PAUSED) -> CVHT bác ở T2 (+2h) -> gia hạn T0 + 7d + 2h
        insertRegistration(evAppealReject.getId(), sv.userId(), t0.minus(5, ChronoUnit.DAYS));
        noShowRestrictionService.processEvent(evAppealReject.getId());
        UUID rejectRestrictionId = findRestrictionId(evAppealReject.getId(), sv.userId());
        Instant baseBannedUntil = t0.plus(7, ChronoUnit.DAYS);

        Instant t1 = t0.plus(1, ChronoUnit.HOURS);
        testClock.freeze(t1);
        MvcResult r1AppealRes = mockMvc.perform(post("/api/v1/events/" + evAppealReject.getId() + "/appeals")
                        .header("Authorization", "Bearer " + sv.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "ATTENDANCE_MISSING",
                                "reason", "Em có tham gia sự kiện nhưng chưa quét được QR lúc ra về."
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String r1AppealId = objectMapper.readTree(r1AppealRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + sv.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(rejectRestrictionId.toString()))
                .andExpect(jsonPath("$[0].status").value("PAUSED"))
                .andExpect(jsonPath("$[0].pausedByAppealId").value(r1AppealId));

        // Đồng hồ vượt qua mốc banned_until gốc nhưng đơn vẫn PENDING -> vẫn phải trả PAUSED
        testClock.freeze(baseBannedUntil.plus(1, ChronoUnit.HOURS));
        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + sv.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("PAUSED"));

        // Quay lại T2 = T1 + 2h để CVHT bác đơn -> banned_until = T0 + 7d + 2h -> trả ACTIVE với mốc mới
        Instant t2 = t1.plus(2, ChronoUnit.HOURS);
        testClock.freeze(t2);
        mockMvc.perform(post("/api/v1/advisor/appeals/" + r1AppealId + "/decide")
                        .header("Authorization", "Bearer " + cvht1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "REJECTED",
                                "note", "Không tìm thấy xác nhận điểm danh."
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        Instant expectedExtendedUntil = baseBannedUntil.plus(2, ChronoUnit.HOURS);
        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + sv.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(rejectRestrictionId.toString()))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].pausedByAppealId").isEmpty())
                .andExpect(jsonPath("$[0].bannedUntil").value(expectedExtendedUntil.toString()));

        // Kiểm tra thứ tự nhiều bản ghi: thêm 1 chế tài PAUSED có bannedUntil xa hơn -> ACTIVE vẫn đứng trước PAUSED
        insertRegistration(evAppealAccept.getId(), sv.userId(), t0.minus(5, ChronoUnit.DAYS));
        noShowRestrictionService.processEvent(evAppealAccept.getId());
        UUID acceptRestrictionId = findRestrictionId(evAppealAccept.getId(), sv.userId());

        MvcResult waiverRes = mockMvc.perform(post("/api/v1/events/" + evAppealAccept.getId() + "/appeals")
                        .header("Authorization", "Bearer " + sv.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "NO_SHOW_WAIVER",
                                "reason", "Em bị sốt xuất huyết có giấy nhập viện xin miễn phạt."
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String waiverAppealId = objectMapper.readTree(waiverRes.getResponse().getContentAsString()).get("id").asText();

        MvcResult orderedRes = mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + sv.token()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode orderedArray = objectMapper.readTree(orderedRes.getResponse().getContentAsString());
        assertThat(orderedArray).hasSize(2);
        assertThat(orderedArray.get(0).get("id").asText()).isEqualTo(rejectRestrictionId.toString());
        assertThat(orderedArray.get(0).get("status").asText()).isEqualTo("ACTIVE");
        assertThat(orderedArray.get(1).get("id").asText()).isEqualTo(acceptRestrictionId.toString());
        assertThat(orderedArray.get(1).get("status").asText()).isEqualTo("PAUSED");

        // Owner duyệt ACCEPTED cho waiver -> chỉ còn rejectRestrictionId
        mockMvc.perform(post("/api/v1/owner/appeals/" + waiverAppealId + "/decide")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "ACCEPTED",
                                "note", "Chấp nhận giấy nhập viện hợp lệ."
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + sv.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(rejectRestrictionId.toString()));

        // Biên hết hạn đúng từng giây: -1s còn ACTIVE, đúng mốc expectedExtendedUntil lập tức biến mất
        testClock.freeze(expectedExtendedUntil.minusSeconds(1));
        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + sv.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"));

        testClock.freeze(expectedExtendedUntil);
        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", "Bearer " + sv.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    // ------------------------------------------------------------------ Helpers

    private String issueLongLivedToken(AppUser user) {
        Instant realNow = Instant.now();
        Instant expiresAt = realNow.plus(30, ChronoUnit.DAYS);
        AuthSession session = authSessionRepository.saveAndFlush(new AuthSession(
                null,
                user.getId(),
                realNow,
                expiresAt
        ));
        createdSessionIds.add(session.getId());
        return jwtService.createToken(
                user.getId(),
                session.getId(),
                List.copyOf(user.getRoles()),
                user.getClassId(),
                expiresAt,
                user.getAuthVersion()
        );
    }

    private UserIdentity createUserIdentity(String prefix, Set<String> roles) {
        String shortHex = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String loginId = prefix + "_" + shortHex;
        UUID userId = UUID.randomUUID();
        String studentCode = roles.contains("STUDENT") ? "MR" + shortHex : null;
        AppUser user = new AppUser(
                userId,
                loginId,
                encodedDemoPassword,
                "User " + loginId,
                studentCode,
                k49Class1Id,
                roles
        );
        user.setEmail(loginId + "@st.qnu.edu.vn");
        appUserRepository.saveAndFlush(user);
        createdUserIds.add(userId);
        return new UserIdentity(userId, issueLongLivedToken(user));
    }

    private Event createPastEvent(Instant attendanceCloseAt) {
        Instant closeAt = attendanceCloseAt.truncatedTo(ChronoUnit.SECONDS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(
                UUID.randomUUID(),
                owner1User.getId(),
                "QE14-ME " + UUID.randomUUID().toString().substring(0, 8),
                "Mô tả sự kiện kiểm thử GET /me/restrictions",
                "Hội trường A",
                startAt,
                endAt,
                startAt.minus(1, ChronoUnit.HOURS),
                startAt.minus(10, ChronoUnit.MINUTES),
                closeAt,
                AttendanceMethod.EVIDENCE,
                10,
                3,
                50,
                "WORKSHOP",
                5,
                Set.of(k49Class1Id)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(startAt.minus(2, ChronoUnit.DAYS));
        event.setPublishedBy(owner1User.getId());
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private void insertRegistration(UUID eventId, UUID studentId, Instant at) {
        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(),
                eventId,
                studentId,
                RegistrationStatus.REGISTERED,
                at,
                at
        ));
    }

    private UUID findRestrictionId(UUID sourceEventId, UUID studentId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", sourceEventId).addValue("s", studentId),
                UUID.class
        );
    }

    private void ensureCvhtAssignmentForClass1() {
        Integer active = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM advisor_class_assignment WHERE user_id = :cvhtId AND class_id = :classId AND revoked_at IS NULL",
                new MapSqlParameterSource()
                        .addValue("cvhtId", cvht1User.getId(), Types.OTHER)
                        .addValue("classId", k49Class1Id, Types.OTHER),
                Integer.class
        );
        if (active != null && active > 0) {
            return;
        }
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by) VALUES (:id, :cvhtId, :classId, :assignedBy)",
                new MapSqlParameterSource()
                        .addValue("id", id, Types.OTHER)
                        .addValue("cvhtId", cvht1User.getId(), Types.OTHER)
                        .addValue("classId", k49Class1Id, Types.OTHER)
                        .addValue("assignedBy", owner1User.getId(), Types.OTHER)
        );
        createdAdvisorAssignmentIds.add(id);
    }
}
