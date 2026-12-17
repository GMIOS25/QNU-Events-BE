package vn.edu.qnu.events.registration;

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
import java.time.Duration;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Deterministic exact-second boundary integration tests for QE-14 on real PostgreSQL 17
 * using a thread-safe {@link MutableTestClock}:
 * <ul>
 *   <li>REQ-006: {@code MAX(attendance_close_at + 24h, COALESCE(evidence_deadline, attendance_close_at))}</li>
 *   <li>REQ-007: exact restriction expiry ({@code now == banned_until}) &amp; deterministic CVHT R1 rejection pause extension</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.scheduling.enabled=false",
        "app.noshow.batch-size=500",
        "spring.datasource.hikari.maximum-pool-size=12"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(NoShowBoundaryAndExpiryIT.TestClockConfig.class)
class NoShowBoundaryAndExpiryIT {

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

    @Autowired
    private StudentRestrictionStore studentRestrictionStore;

    @Autowired
    private RegistrationIdempotencyCache idempotencyCache;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private AppUser owner1User;
    private AppUser cvht1User;
    private String owner1Token;
    private String cvht1Token;
    private UUID k49Class1Id;
    private String encodedDemoPassword;

    private final Set<UUID> createdEventIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdUserIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdSessionIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdAdvisorAssignmentIds = ConcurrentHashMap.newKeySet();

    private record StudentIdentity(UUID userId, String token) {
    }

    @BeforeEach
    void setUp() {
        RegistrationItCleanup.isolatePreExistingEvents(jdbcTemplate);
        testClock.reset();
        idempotencyCache.clear();
        owner1User = appUserRepository.findByLoginId("owner01").orElseThrow();
        cvht1User = appUserRepository.findByLoginId("cvht01").orElseThrow();
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        encodedDemoPassword = passwordEncoder.encode("Demo@12345");
        owner1Token = issueLongLivedToken(owner1User);
        cvht1Token = issueLongLivedToken(cvht1User);
    }

    @AfterEach
    void tearDown() {
        testClock.reset();
        idempotencyCache.clear();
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
    @DisplayName("REQ-006: Biên từng giây cho 24h offline window, evidence_deadline dài (>24h) và ngắn (<24h)")
    void exactWindowBoundariesRespect24hOfflineAndEvidenceDeadline() {
        Instant t = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        Event eventNullEv = createPastEvent(t.minus(24, ChronoUnit.HOURS), null);
        Event eventLongEv = createPastEvent(t.minus(48, ChronoUnit.HOURS), t);
        Event eventShortEv = createPastEvent(t.minus(12, ChronoUnit.HOURS), t.minus(6, ChronoUnit.HOURS));

        StudentIdentity svA = createStudentIdentity("bnd_null");
        StudentIdentity svB = createStudentIdentity("bnd_long");
        StudentIdentity svC = createStudentIdentity("bnd_short");

        insertRegistration(eventNullEv.getId(), svA.userId(), t.minus(5, ChronoUnit.DAYS));
        insertRegistration(eventLongEv.getId(), svB.userId(), t.minus(5, ChronoUnit.DAYS));
        insertRegistration(eventShortEv.getId(), svC.userId(), t.minus(5, ChronoUnit.DAYS));

        // 1. Tại đúng T (== close+24h cho eventNullEv, == evidence_deadline cho eventLongEv, < close+24h cho eventShortEv) -> TẤT CẢ BỎ QUA
        testClock.freeze(t);
        List<UUID> dueAtT = studentRestrictionStore.findDueEventIds(t, Duration.ofHours(24), 500);
        assertThat(dueAtT).doesNotContain(eventNullEv.getId(), eventLongEv.getId(), eventShortEv.getId());
        assertThat(noShowRestrictionService.processEvent(eventNullEv.getId()).processed()).isFalse();
        assertThat(noShowRestrictionService.processEvent(eventLongEv.getId()).processed()).isFalse();
        assertThat(noShowRestrictionService.processEvent(eventShortEv.getId()).processed()).isFalse();

        noShowRestrictionService.runOnce();
        assertThat(isNoShowProcessed(eventNullEv.getId())).isFalse();
        assertThat(isNoShowProcessed(eventLongEv.getId())).isFalse();
        assertThat(isNoShowProcessed(eventShortEv.getId())).isFalse();
        assertThat(latestRegStatus(eventNullEv.getId(), svA.userId())).isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(latestRegStatus(eventLongEv.getId(), svB.userId())).isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(latestRegStatus(eventShortEv.getId(), svC.userId())).isEqualTo(RegistrationStatus.REGISTERED);

        // 2. Tiến thêm +1 giây (T + 1s) -> eventNullEv & eventLongEv ĐƯỢC XỬ LÝ; eventShortEv VẪN BỊ GIỮ BỞI CỬA SỔ 24H
        Instant tPlus1s = t.plusSeconds(1);
        testClock.freeze(tPlus1s);
        List<UUID> dueAtTPlus1s = studentRestrictionStore.findDueEventIds(tPlus1s, Duration.ofHours(24), 500);
        assertThat(dueAtTPlus1s).contains(eventNullEv.getId(), eventLongEv.getId());
        assertThat(dueAtTPlus1s).doesNotContain(eventShortEv.getId());

        noShowRestrictionService.runOnce();

        assertThat(isNoShowProcessed(eventNullEv.getId())).isTrue();
        assertThat(queryNoShowProcessedAt(eventNullEv.getId())).isEqualTo(tPlus1s);
        assertThat(latestRegStatus(eventNullEv.getId(), svA.userId())).isEqualTo(RegistrationStatus.NO_SHOW);
        assertThat(queryRestrictionBannedUntil(eventNullEv.getId(), svA.userId()))
                .isEqualTo(tPlus1s.plus(7, ChronoUnit.DAYS));

        assertThat(isNoShowProcessed(eventLongEv.getId())).isTrue();
        assertThat(queryNoShowProcessedAt(eventLongEv.getId())).isEqualTo(tPlus1s);
        assertThat(latestRegStatus(eventLongEv.getId(), svB.userId())).isEqualTo(RegistrationStatus.NO_SHOW);
        assertThat(queryRestrictionBannedUntil(eventLongEv.getId(), svB.userId()))
                .isEqualTo(tPlus1s.plus(7, ChronoUnit.DAYS));

        assertThat(isNoShowProcessed(eventShortEv.getId())).isFalse();
        assertThat(latestRegStatus(eventShortEv.getId(), svC.userId())).isEqualTo(RegistrationStatus.REGISTERED);

        // 3. eventShortEv sau evidence_deadline (T + 6h) và đúng mốc close+24h (T + 12h) vẫn giữ nguyên; qua T + 12h + 1s mới xử lý
        testClock.freeze(t.plus(6, ChronoUnit.HOURS));
        noShowRestrictionService.runOnce();
        assertThat(isNoShowProcessed(eventShortEv.getId())).isFalse();

        Instant exactShortOfflineCutoff = t.plus(12, ChronoUnit.HOURS);
        testClock.freeze(exactShortOfflineCutoff);
        assertThat(studentRestrictionStore.findDueEventIds(exactShortOfflineCutoff, Duration.ofHours(24), 500))
                .doesNotContain(eventShortEv.getId());
        assertThat(noShowRestrictionService.processEvent(eventShortEv.getId()).processed()).isFalse();
        noShowRestrictionService.runOnce();
        assertThat(isNoShowProcessed(eventShortEv.getId())).isFalse();

        Instant afterShortOfflineCutoff = exactShortOfflineCutoff.plusSeconds(1);
        testClock.freeze(afterShortOfflineCutoff);
        assertThat(studentRestrictionStore.findDueEventIds(afterShortOfflineCutoff, Duration.ofHours(24), 500))
                .contains(eventShortEv.getId());
        noShowRestrictionService.runOnce();

        assertThat(isNoShowProcessed(eventShortEv.getId())).isTrue();
        assertThat(queryNoShowProcessedAt(eventShortEv.getId())).isEqualTo(afterShortOfflineCutoff);
        assertThat(latestRegStatus(eventShortEv.getId(), svC.userId())).isEqualTo(RegistrationStatus.NO_SHOW);
        assertThat(queryRestrictionBannedUntil(eventShortEv.getId(), svC.userId()))
                .isEqualTo(afterShortOfflineCutoff.plus(7, ChronoUnit.DAYS));
    }

    @Test
    @DisplayName("REQ-007a: Biên hết hạn chế tài (banned_until - 1s -> 403 STUDENT_PENALIZED; đúng banned_until -> 201 OK & /lift 409 EXPIRED)")
    void exactRestrictionExpiryBoundaryAtBannedUntil() throws Exception {
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Event sourceEvent = createPastEvent(t0.minus(48, ChronoUnit.HOURS), null);
        Event openEvent = createFutureOpenEvent(t0.plus(20, ChronoUnit.DAYS), 5);
        StudentIdentity svExp = createStudentIdentity("bnd_exp");
        insertRegistration(sourceEvent.getId(), svExp.userId(), t0.minus(4, ChronoUnit.DAYS));

        testClock.freeze(t0);
        noShowRestrictionService.processEvent(sourceEvent.getId());

        UUID restrictionId = findSingleRestrictionId(sourceEvent.getId(), svExp.userId());
        Instant bannedUntil = t0.plus(7, ChronoUnit.DAYS);
        assertThat(queryRestrictionBannedUntil(sourceEvent.getId(), svExp.userId())).isEqualTo(bannedUntil);

        // banned_until - 1s -> still penalized
        testClock.freeze(bannedUntil.minusSeconds(1));
        mockMvc.perform(post("/api/v1/events/" + openEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svExp.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"))
                .andExpect(jsonPath("$.details.restrictionId").value(restrictionId.toString()))
                .andExpect(jsonPath("$.details.bannedUntil").value(bannedUntil.toString()));

        // Exact now == banned_until -> EXPIRED: /lift returns 409 EXPIRED, registration succeeds 201 Created
        testClock.freeze(bannedUntil);
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Thử gỡ đúng giây hết hạn"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.details.status").value("EXPIRED"));

        mockMvc.perform(post("/api/v1/events/" + openEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svExp.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
    }

    @Test
    @DisplayName("REQ-007b: CVHT bác Appeal R1 sau đúng 2 giờ tạm dừng -> cộng bù chính xác +2h vào banned_until & chặn đăng ký lại ngay")
    void cvhtRound1RejectionExtendsBannedUntilByExactPauseDurationAndReblocks() throws Exception {
        ensureCvhtAssignmentForClass1();
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        Event sourceEvent = createPastEvent(t0.minus(30, ChronoUnit.HOURS), null);
        Event openEvent1 = createFutureOpenEvent(t0.plus(20, ChronoUnit.DAYS), 5);
        Event openEvent2 = createFutureOpenEvent(t0.plus(21, ChronoUnit.DAYS), 5);

        StudentIdentity svPause = createStudentIdentity("bnd_pext");
        insertRegistration(sourceEvent.getId(), svPause.userId(), t0.minus(3, ChronoUnit.DAYS));

        testClock.freeze(t0);
        noShowRestrictionService.processEvent(sourceEvent.getId());
        UUID restrictionId = findSingleRestrictionId(sourceEvent.getId(), svPause.userId());
        Instant baseBannedUntil = t0.plus(7, ChronoUnit.DAYS);
        assertThat(queryRestrictionBannedUntil(sourceEvent.getId(), svPause.userId())).isEqualTo(baseBannedUntil);

        // T1 = T0 + 1h: Submit R1 appeal -> PAUSED -> registration unblocked
        Instant t1 = t0.plus(1, ChronoUnit.HOURS);
        testClock.freeze(t1);
        MvcResult appealRes = mockMvc.perform(post("/api/v1/events/" + sourceEvent.getId() + "/appeals")
                        .header("Authorization", "Bearer " + svPause.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "ATTENDANCE_MISSING",
                                "reason", "Em có tham gia đầy đủ nhưng quên quét mã QR lúc cuối giờ."
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String appealId = objectMapper.readTree(appealRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/api/v1/events/" + openEvent1.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPause.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        // T2 = T1 + 2h: CVHT decides REJECTED -> paused_by_appeal_id=NULL, banned_until = T0 + 7d + 2h, blocked again
        Instant t2 = t1.plus(2, ChronoUnit.HOURS);
        testClock.freeze(t2);
        mockMvc.perform(post("/api/v1/advisor/appeals/" + appealId + "/decide")
                        .header("Authorization", "Bearer " + cvht1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "REJECTED",
                                "note", "Không có xác nhận tham gia từ ban tổ chức."
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        Instant expectedExtendedUntil = baseBannedUntil.plus(2, ChronoUnit.HOURS);
        Map<String, Object> restrictionRow = jdbcTemplate.queryForMap(
                "SELECT paused_by_appeal_id, lifted_at, banned_until FROM student_restrictions WHERE id = :id",
                new MapSqlParameterSource("id", restrictionId)
        );
        assertThat(restrictionRow.get("paused_by_appeal_id")).isNull();
        assertThat(restrictionRow.get("lifted_at")).isNull();
        assertThat(((Timestamp) restrictionRow.get("banned_until")).toInstant()).isEqualTo(expectedExtendedUntil);

        mockMvc.perform(post("/api/v1/events/" + openEvent2.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPause.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"))
                .andExpect(jsonPath("$.details.restrictionId").value(restrictionId.toString()))
                .andExpect(jsonPath("$.details.bannedUntil").value(expectedExtendedUntil.toString()));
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

    private StudentIdentity createStudentIdentity(String prefix) {
        String shortHex = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String loginId = prefix + "_" + shortHex;
        UUID userId = UUID.randomUUID();
        AppUser user = new AppUser(
                userId,
                loginId,
                encodedDemoPassword,
                "Student " + loginId,
                "Q14" + shortHex,
                k49Class1Id,
                Set.of("STUDENT")
        );
        user.setEmail(loginId + "@st.qnu.edu.vn");
        appUserRepository.saveAndFlush(user);
        createdUserIds.add(userId);
        String token = issueLongLivedToken(user);
        return new StudentIdentity(userId, token);
    }

    private Event createPastEvent(Instant attendanceCloseAt, Instant evidenceDeadline) {
        Instant closeAt = attendanceCloseAt.truncatedTo(ChronoUnit.SECONDS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(
                UUID.randomUUID(),
                owner1User.getId(),
                "QE14-BND " + UUID.randomUUID().toString().substring(0, 8),
                "Mô tả kiểm thử biên",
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
        event.setEvidenceDeadline(evidenceDeadline != null ? evidenceDeadline.truncatedTo(ChronoUnit.SECONDS) : null);
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(startAt.minus(2, ChronoUnit.DAYS));
        event.setPublishedBy(owner1User.getId());
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private Event createFutureOpenEvent(Instant startAt, int quotaTotal) {
        Instant cleanStart = startAt.truncatedTo(ChronoUnit.SECONDS);
        Event event = new Event(
                UUID.randomUUID(),
                owner1User.getId(),
                "QE14-BND-OPEN " + UUID.randomUUID().toString().substring(0, 8),
                "Mô tả sự kiện mở",
                "Hội trường B",
                cleanStart,
                cleanStart.plus(2, ChronoUnit.HOURS),
                cleanStart.minus(1, ChronoUnit.DAYS),
                cleanStart.minus(15, ChronoUnit.MINUTES),
                cleanStart.plus(90, ChronoUnit.MINUTES),
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                quotaTotal,
                "WORKSHOP",
                5,
                Set.of(k49Class1Id)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(cleanStart.minus(10, ChronoUnit.DAYS));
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

    private boolean isNoShowProcessed(UUID eventId) {
        Boolean processed = jdbcTemplate.queryForObject(
                "SELECT noshow_processed FROM events WHERE id = :id",
                new MapSqlParameterSource("id", eventId),
                Boolean.class
        );
        return Boolean.TRUE.equals(processed);
    }

    private Instant queryNoShowProcessedAt(UUID eventId) {
        Timestamp ts = jdbcTemplate.queryForObject(
                "SELECT noshow_processed_at FROM events WHERE id = :id",
                new MapSqlParameterSource("id", eventId),
                Timestamp.class
        );
        return ts != null ? ts.toInstant() : null;
    }

    private UUID findSingleRestrictionId(UUID eventId, UUID studentId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", eventId, Types.OTHER).addValue("s", studentId, Types.OTHER),
                UUID.class
        );
    }

    private Instant queryRestrictionBannedUntil(UUID eventId, UUID studentId) {
        Timestamp ts = jdbcTemplate.queryForObject(
                "SELECT banned_until FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", eventId, Types.OTHER).addValue("s", studentId, Types.OTHER),
                Timestamp.class
        );
        return ts != null ? ts.toInstant() : null;
    }

    private RegistrationStatus latestRegStatus(UUID eventId, UUID studentId) {
        return registrationRepository.findLatestByEventAndStudent(eventId, studentId).orElseThrow().getStatus();
    }
}
