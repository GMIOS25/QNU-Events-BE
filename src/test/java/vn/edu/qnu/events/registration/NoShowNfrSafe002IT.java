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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.attendance.Attendance;
import vn.edu.qnu.events.attendance.AttendanceRepository;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.registration.NoShowRestrictionService.EventRunResult;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Comprehensive QA integration tests for QE-14 {@code NFR-SAFE-002}:
 * full exclusion matrix (QR/GPS/Evidence/Proxy/Offline/Appeals/Cancelled/Waitlist/Pools),
 * QE-40/QE-59/QE-60 interoperability, overlapping multi-event bans, 5-role RBAC,
 * validation boundaries, audit snapshots, and R7 PII protection.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.scheduling.enabled=false",
        "spring.datasource.hikari.maximum-pool-size=12"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NoShowNfrSafe002IT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private OrgClassRepository orgClassRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    @Autowired
    private AttendanceRepository attendanceRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private NamedParameterJdbcTemplate jdbcTemplate;

    @Autowired
    private NoShowRestrictionService noShowRestrictionService;

    @Autowired
    private RegistrationIdempotencyCache idempotencyCache;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private String owner1Token;
    private String owner2Token;
    private String cvht1Token;
    private String adminToken;
    private UUID owner1Id;
    private UUID owner2Id;
    private UUID cvht1Id;
    private UUID k49Class1Id;
    private String encodedDemoPassword;

    private final Set<UUID> createdEventIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdUserIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdAdvisorAssignmentIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdBcsAssignmentIds = ConcurrentHashMap.newKeySet();

    private record UserIdentity(UUID userId, String token) {
    }

    @BeforeEach
    void setUp() {
        RegistrationItCleanup.isolatePreExistingEvents(jdbcTemplate);
        idempotencyCache.clear();
        owner1Token = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        owner2Token = authService.login(new LoginRequest("owner02", "Demo@12345")).accessToken();
        cvht1Token = authService.login(new LoginRequest("cvht01", "Demo@12345")).accessToken();
        adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
        owner1Id = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        owner2Id = appUserRepository.findByLoginId("owner02").orElseThrow().getId();
        cvht1Id = appUserRepository.findByLoginId("cvht01").orElseThrow().getId();
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        encodedDemoPassword = passwordEncoder.encode("Demo@12345");
    }

    @AfterEach
    void tearDown() {
        idempotencyCache.clear();
        for (UUID assignmentId : createdBcsAssignmentIds) {
            jdbcTemplate.update(
                    "DELETE FROM bcs_class_assignment WHERE id = :id",
                    new MapSqlParameterSource("id", assignmentId)
            );
        }
        createdBcsAssignmentIds.clear();
        for (UUID assignmentId : createdAdvisorAssignmentIds) {
            jdbcTemplate.update(
                    "DELETE FROM advisor_class_assignment WHERE id = :id",
                    new MapSqlParameterSource("id", assignmentId)
            );
        }
        createdAdvisorAssignmentIds.clear();
        if (!createdUserIds.isEmpty()) {
            jdbcTemplate.update(
                    "DELETE FROM student_profile WHERE user_id IN (:userIds)",
                    new MapSqlParameterSource("userIds", createdUserIds)
            );
        }
        RegistrationItCleanup.cleanup(jdbcTemplate, createdEventIds, createdUserIds);
        createdEventIds.clear();
        createdUserIds.clear();
    }

    @Test
    @DisplayName("REQ-001: NFR-SAFE-002 miễn mọi ACCEPTED/PENDING (QR/GPS/Evidence/Proxy/Offline) và unreviewed evidence; chỉ phạt REJECTED")
    void fullAttendanceEvidenceAndOfflineExclusionMatrix() {
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);
        Event event = createPastEvent(EventStatus.PUBLISHED, closeAt, null);

        UserIdentity accQr = createStudentIdentity("safe_aqr");
        UserIdentity accGps = createStudentIdentity("safe_agps");
        UserIdentity accEv = createStudentIdentity("safe_aev");
        UserIdentity accProxy = createStudentIdentity("safe_apr");
        UserIdentity accOfflineQr = createStudentIdentity("safe_aoqr");
        UserIdentity accOfflineGps = createStudentIdentity("safe_aogps");

        UserIdentity pendEv = createStudentIdentity("safe_pev");
        UserIdentity pendProxy = createStudentIdentity("safe_ppr");
        UserIdentity pendOfflineQr = createStudentIdentity("safe_poqr");
        UserIdentity pendOfflineGps = createStudentIdentity("safe_pogps");
        UserIdentity unreviewedEvDefense = createStudentIdentity("safe_unrev");

        UserIdentity rejEv = createStudentIdentity("safe_rev");
        UserIdentity rejProxy = createStudentIdentity("safe_rpr");
        UserIdentity rejQrOnly = createStudentIdentity("safe_rqr");

        List<UserIdentity> excludedStudents = List.of(
                accQr, accGps, accEv, accProxy, accOfflineQr, accOfflineGps,
                pendEv, pendProxy, pendOfflineQr, pendOfflineGps, unreviewedEvDefense
        );
        List<UserIdentity> penalizedStudents = List.of(rejEv, rejProxy, rejQrOnly);

        Instant regAt = closeAt.minus(3, ChronoUnit.DAYS);
        for (UserIdentity student : excludedStudents) {
            insertRegistration(event.getId(), student.userId(), RegistrationStatus.REGISTERED, regAt);
        }
        for (UserIdentity student : penalizedStudents) {
            insertRegistration(event.getId(), student.userId(), RegistrationStatus.REGISTERED, regAt);
        }

        insertAttendance(event.getId(), accQr.userId(), "DYNAMIC_QR", "ACCEPTED", false);
        insertAttendance(event.getId(), accGps.userId(), "GPS", "ACCEPTED", false);
        insertAttendance(event.getId(), accEv.userId(), "EVIDENCE", "ACCEPTED", false);
        insertAttendance(event.getId(), accProxy.userId(), "PROXY_EVIDENCE", "ACCEPTED", false);
        insertAttendance(event.getId(), accOfflineQr.userId(), "OFFLINE_QR", "ACCEPTED", true);
        insertAttendance(event.getId(), accOfflineGps.userId(), "OFFLINE_GPS", "ACCEPTED", true);

        UUID pendEvAttId = insertAttendance(event.getId(), pendEv.userId(), "EVIDENCE", "PENDING", false);
        insertEvidence(pendEvAttId, event.getId(), pendEv.userId(), pendEv.userId(), false, null, null);

        UUID pendProxyAttId = insertAttendance(event.getId(), pendProxy.userId(), "PROXY_EVIDENCE", "PENDING", false);
        insertEvidence(pendProxyAttId, event.getId(), pendProxy.userId(), accQr.userId(), true, null, null);

        insertAttendance(event.getId(), pendOfflineQr.userId(), "OFFLINE_QR", "PENDING", true);
        insertAttendance(event.getId(), pendOfflineGps.userId(), "OFFLINE_GPS", "PENDING", true);

        UUID defenseAttId = insertAttendance(event.getId(), unreviewedEvDefense.userId(), "EVIDENCE", "REJECTED", false);
        insertEvidence(defenseAttId, event.getId(), unreviewedEvDefense.userId(), unreviewedEvDefense.userId(), false, null, null);

        Instant reviewedAt = closeAt.plus(10, ChronoUnit.HOURS);
        UUID rejEvAttId = insertAttendance(event.getId(), rejEv.userId(), "EVIDENCE", "REJECTED", false);
        insertEvidence(rejEvAttId, event.getId(), rejEv.userId(), rejEv.userId(), false, reviewedAt, "Ảnh mờ không rõ mặt");

        UUID rejProxyAttId = insertAttendance(event.getId(), rejProxy.userId(), "PROXY_EVIDENCE", "REJECTED", false);
        insertEvidence(rejProxyAttId, event.getId(), rejProxy.userId(), accQr.userId(), true, reviewedAt, "Không đúng người đăng ký");

        insertAttendance(event.getId(), rejQrOnly.userId(), "DYNAMIC_QR", "REJECTED", false);

        EventRunResult result = noShowRestrictionService.processEvent(event.getId());

        assertThat(result).isEqualTo(new EventRunResult(true, 14, 3, 11));

        for (UserIdentity excluded : excludedStudents) {
            assertThat(latestRegStatus(event.getId(), excluded.userId())).isEqualTo(RegistrationStatus.REGISTERED);
        }
        for (UserIdentity penalized : penalizedStudents) {
            assertThat(latestRegStatus(event.getId(), penalized.userId())).isEqualTo(RegistrationStatus.NO_SHOW);
        }

        List<UUID> restrictedIds = jdbcTemplate.queryForList(
                "SELECT student_id FROM student_restrictions WHERE source_event_id = :eventId",
                new MapSqlParameterSource("eventId", event.getId()),
                UUID.class
        );
        assertThat(restrictedIds).containsExactlyInAnyOrder(rejEv.userId(), rejProxy.userId(), rejQrOnly.userId());

        List<UUID> outboxUserIds = jdbcTemplate.queryForList(
                """
                SELECT (payload->>'userId')::uuid
                FROM outbox_events
                WHERE event_type = 'NOTIFY_NO_SHOW_RESTRICTED'
                  AND payload->>'eventId' = :eventId
                """,
                new MapSqlParameterSource("eventId", event.getId().toString()),
                UUID.class
        );
        assertThat(outboxUserIds).containsExactlyInAnyOrder(rejEv.userId(), rejProxy.userId(), rejQrOnly.userId());

        List<UUID> auditStudentIds = jdbcTemplate.queryForList(
                """
                SELECT (details->>'studentId')::uuid
                FROM audit_logs
                WHERE action = 'NO_SHOW_APPLY'
                  AND details->>'eventId' = :eventId
                """,
                new MapSqlParameterSource("eventId", event.getId().toString()),
                UUID.class
        );
        assertThat(auditStudentIds).containsExactlyInAnyOrder(rejEv.userId(), rejProxy.userId(), rejQrOnly.userId());

        assertThat(countEventProcessedAudits(event.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("REQ-002: NFR-SAFE-002 miễn Appeal R1/R2 PENDING & ACCEPTED, sự kiện hủy qua API thật, WL/CANCELLED; phạt WL đã đôn rồi vắng")
    void appealStatusesRealEventCancelApiAndPoolsWaitlistProtection() throws Exception {
        Instant now = Instant.now();
        Instant closeAt = now.minus(48, ChronoUnit.HOURS);

        // Part A: Appeal R1 PENDING (EVIDENCE_REJECTED), R2 PENDING, ACCEPTED vs REJECTED (no R2) & EXPIRED
        Event appealEvent = createPastEvent(EventStatus.PUBLISHED, closeAt, null);
        UserIdentity svR1EvPending = createStudentIdentity("apl_r1ev");
        UserIdentity svR2Pending = createStudentIdentity("apl_r2p");
        UserIdentity svAppealAccepted = createStudentIdentity("apl_acc");
        UserIdentity svR1RejectedOnly = createStudentIdentity("apl_rej");
        UserIdentity svAppealExpired = createStudentIdentity("apl_exp");

        Instant regAt = closeAt.minus(3, ChronoUnit.DAYS);
        for (UserIdentity s : List.of(svR1EvPending, svR2Pending, svAppealAccepted, svR1RejectedOnly, svAppealExpired)) {
            insertRegistration(appealEvent.getId(), s.userId(), RegistrationStatus.REGISTERED, regAt);
        }

        UUID rejAttId = insertAttendance(appealEvent.getId(), svR1EvPending.userId(), "EVIDENCE", "REJECTED", false);
        insertEvidence(rejAttId, appealEvent.getId(), svR1EvPending.userId(), svR1EvPending.userId(), false,
                closeAt.plus(2, ChronoUnit.HOURS), "Thiếu góc chụp");
        insertAppeal(appealEvent.getId(), svR1EvPending.userId(), 1, "CVHT", "EVIDENCE_REJECTED",
                "PENDING", null, rejAttId, null, null);

        UUID r1RejForR2 = insertAppeal(appealEvent.getId(), svR2Pending.userId(), 1, "CVHT", "ATTENDANCE_MISSING",
                "REJECTED", null, null, "CVHT", closeAt.plus(10, ChronoUnit.HOURS));
        insertAppeal(appealEvent.getId(), svR2Pending.userId(), 2, "EVENT_OWNER", "ATTENDANCE_MISSING",
                "PENDING", r1RejForR2, null, null, null);

        insertAppeal(appealEvent.getId(), svAppealAccepted.userId(), 1, "CVHT", "ATTENDANCE_MISSING",
                "ACCEPTED", null, null, "CVHT", closeAt.plus(10, ChronoUnit.HOURS));

        insertAppeal(appealEvent.getId(), svR1RejectedOnly.userId(), 1, "CVHT", "ATTENDANCE_MISSING",
                "REJECTED", null, null, "CVHT", closeAt.plus(10, ChronoUnit.HOURS));

        insertAppeal(appealEvent.getId(), svAppealExpired.userId(), 1, "CVHT", "ATTENDANCE_MISSING",
                "EXPIRED", null, null, null, null);

        EventRunResult appealResult = noShowRestrictionService.processEvent(appealEvent.getId());
        assertThat(appealResult).isEqualTo(new EventRunResult(true, 5, 2, 3));

        assertThat(latestRegStatus(appealEvent.getId(), svR1EvPending.userId())).isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(latestRegStatus(appealEvent.getId(), svR2Pending.userId())).isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(latestRegStatus(appealEvent.getId(), svAppealAccepted.userId())).isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(latestRegStatus(appealEvent.getId(), svR1RejectedOnly.userId())).isEqualTo(RegistrationStatus.NO_SHOW);
        assertThat(latestRegStatus(appealEvent.getId(), svAppealExpired.userId())).isEqualTo(RegistrationStatus.NO_SHOW);
        assertThat(restrictionStudentIdsForEvent(appealEvent.getId()))
                .containsExactlyInAnyOrder(svR1RejectedOnly.userId(), svAppealExpired.userId());

        // Part B: Real POST /api/v1/events/{id}/cancel protects REGISTERED and WAITING_LIST
        Event toCancelEvent = createPastEvent(EventStatus.PUBLISHED, now.minus(400, ChronoUnit.DAYS), null);
        UserIdentity svCancelEventReg = createStudentIdentity("ce_reg");
        UserIdentity svCancelEventWl = createStudentIdentity("ce_wl");
        insertRegistration(toCancelEvent.getId(), svCancelEventReg.userId(), RegistrationStatus.REGISTERED, now.minus(402, ChronoUnit.DAYS));
        insertRegistration(toCancelEvent.getId(), svCancelEventWl.userId(), RegistrationStatus.WAITING_LIST, now.minus(402, ChronoUnit.DAYS));

        mockMvc.perform(post("/api/v1/events/" + toCancelEvent.getId() + "/cancel")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Hủy sự kiện do thời tiết xấu"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        noShowRestrictionService.runOnce();
        assertThat(noShowRestrictionService.processEvent(toCancelEvent.getId()).processed()).isFalse();
        assertThat(isNoShowProcessed(toCancelEvent.getId())).isFalse();
        assertThat(latestRegStatus(toCancelEvent.getId(), svCancelEventReg.userId())).isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(latestRegStatus(toCancelEvent.getId(), svCancelEventWl.userId())).isEqualTo(RegistrationStatus.WAITING_LIST);
        assertThat(restrictionStudentIdsForEvent(toCancelEvent.getId())).isEmpty();
        assertThat(countNoShowOutbox(toCancelEvent.getId())).isZero();
        assertThat(countNoShowApplyAudits(toCancelEvent.getId())).isZero();
        assertThat(countEventProcessedAudits(toCancelEvent.getId())).isZero();

        // Part C: event_pools + real DELETE /registrations/me + promoted WAITING_LIST -> NO_SHOW
        Event poolEvent = createOpenFutureEvent(1);
        UUID poolId = insertPool(poolEvent.getId(), "LOP", "K49CNTT1", 1, 1, false, true);

        UserIdentity svCancel = createStudentIdentity("pool_can");
        UserIdentity svPromoted = createStudentIdentity("pool_pro");
        UserIdentity svStillWl = createStudentIdentity("pool_wl");

        mockMvc.perform(post("/api/v1/events/" + poolEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svCancel.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        mockMvc.perform(post("/api/v1/events/" + poolEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPromoted.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitOrder").value(1));
        mockMvc.perform(post("/api/v1/events/" + poolEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svStillWl.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitOrder").value(2));

        mockMvc.perform(delete("/api/v1/events/" + poolEvent.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + svCancel.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        shiftEventTimesIntoPast(poolEvent.getId(), closeAt);

        EventRunResult poolResult = noShowRestrictionService.processEvent(poolEvent.getId());
        assertThat(poolResult).isEqualTo(new EventRunResult(true, 1, 1, 0));

        assertThat(latestRegStatus(poolEvent.getId(), svCancel.userId())).isEqualTo(RegistrationStatus.CANCELLED);
        Registration stillWlRow = registrationRepository.findLatestByEventAndStudent(poolEvent.getId(), svStillWl.userId()).orElseThrow();
        assertThat(stillWlRow.getStatus()).isEqualTo(RegistrationStatus.WAITING_LIST);
        assertThat(stillWlRow.getWaitOrder()).isEqualTo(2L);
        assertThat(stillWlRow.getPoolId()).isEqualTo(poolId);

        assertThat(latestRegStatus(poolEvent.getId(), svPromoted.userId())).isEqualTo(RegistrationStatus.NO_SHOW);
        assertThat(restrictionStudentIdsForEvent(poolEvent.getId())).containsExactly(svPromoted.userId());
        assertThat(queryPoolUsed(poolId)).isEqualTo(1);
        assertThat(queryEventRegisteredCount(poolEvent.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("REQ-003: 403 STUDENT_PENALIZED chặn mới/WL/tái ĐK, replay 200 khi đã ĐK, 409 hủy NO_SHOW & QE-40 bỏ qua/khôi phục đôn WL")
    void penalizedBlockingAndWaitlistAutoPromotionInterop() throws Exception {
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);
        Event sourceEvent = createPastEvent(EventStatus.PUBLISHED, closeAt, null);
        Event openSeatsEvent = createOpenFutureEvent(5);
        Event fullQuotaEvent = createOpenFutureEvent(1);
        Event prevCancelledEvent = createOpenFutureEvent(5);
        Event alreadyActiveEvent = createOpenFutureEvent(5);
        Event wlEvent = createOpenFutureEvent(2);
        UUID wlPoolId = insertPool(wlEvent.getId(), "LOP", "K49CNTT1", 2, 1, false, true);

        UserIdentity svPenalized = createStudentIdentity("blk_pen");
        UserIdentity svFullHolder = createStudentIdentity("blk_fh");
        UserIdentity svH1 = createStudentIdentity("blk_h1");
        UserIdentity svH2 = createStudentIdentity("blk_h2");
        UserIdentity svW2 = createStudentIdentity("blk_w2");

        // Pre-ban registrations
        insertRegistration(sourceEvent.getId(), svPenalized.userId(), RegistrationStatus.REGISTERED, closeAt.minus(3, ChronoUnit.DAYS));

        mockMvc.perform(post("/api/v1/events/" + fullQuotaEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svFullHolder.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        mockMvc.perform(post("/api/v1/events/" + prevCancelledEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPenalized.token()))
                .andExpect(status().isCreated());
        mockMvc.perform(delete("/api/v1/events/" + prevCancelledEvent.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + svPenalized.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(post("/api/v1/events/" + alreadyActiveEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPenalized.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        // wlEvent: [svH1, svH2] REGISTERED; waitlist FIFO: [svPenalized (#1), svW2 (#2)]
        mockMvc.perform(post("/api/v1/events/" + wlEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svH1.token()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/events/" + wlEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svH2.token()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/events/" + wlEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPenalized.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitOrder").value(1));
        mockMvc.perform(post("/api/v1/events/" + wlEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svW2.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"))
                .andExpect(jsonPath("$.waitOrder").value(2));

        // Trigger NO_SHOW restriction for svPenalized
        noShowRestrictionService.processEvent(sourceEvent.getId());
        UUID r1 = findSingleRestrictionId(sourceEvent.getId(), svPenalized.userId());

        // Cannot cancel NO_SHOW registration -> 409 VERSION_CONFLICT
        mockMvc.perform(delete("/api/v1/events/" + sourceEvent.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + svPenalized.token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        assertThat(latestRegStatus(sourceEvent.getId(), svPenalized.userId())).isEqualTo(RegistrationStatus.NO_SHOW);

        // Blocked on open seats (with Idempotency-Key that must NOT be cached), full quota (WL), and re-registration after CANCELLED
        mockMvc.perform(post("/api/v1/events/" + openSeatsEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPenalized.token())
                        .header("Idempotency-Key", "k-pen-1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"))
                .andExpect(jsonPath("$.details.restrictionId").value(r1.toString()))
                .andExpect(jsonPath("$.details.sourceEventId").value(sourceEvent.getId().toString()))
                .andExpect(jsonPath("$.details.bannedUntil").isNotEmpty());
        assertThat(queryEventRegisteredCount(openSeatsEvent.getId())).isZero();

        Integer regRejectedAuditCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM audit_logs
                WHERE actor_id = :studentId
                  AND action = 'REGISTRATION_REJECTED'
                  AND outcome = 'REJECTED'
                  AND reason_code = 'STUDENT_PENALIZED'
                  AND details->>'eventId' = :eventId
                """,
                new MapSqlParameterSource()
                        .addValue("studentId", svPenalized.userId(), Types.OTHER)
                        .addValue("eventId", openSeatsEvent.getId().toString(), Types.VARCHAR),
                Integer.class
        );
        assertThat(regRejectedAuditCount).isEqualTo(1);

        mockMvc.perform(post("/api/v1/events/" + fullQuotaEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPenalized.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"));
        assertThat(registrationRepository.findLatestByEventAndStudent(fullQuotaEvent.getId(), svPenalized.userId())).isEmpty();

        mockMvc.perform(post("/api/v1/events/" + prevCancelledEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPenalized.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"));

        // Replay pre-existing active registration -> 200 OK (alreadyRegistered = true)
        mockMvc.perform(post("/api/v1/events/" + alreadyActiveEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPenalized.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.alreadyRegistered").value(true));

        // QE-40 auto-promotion skips penalized #1 -> promotes #2 (svW2)
        mockMvc.perform(delete("/api/v1/events/" + wlEvent.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + svH1.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(latestRegStatus(wlEvent.getId(), svPenalized.userId())).isEqualTo(RegistrationStatus.WAITING_LIST);
        assertThat(latestRegStatus(wlEvent.getId(), svW2.userId())).isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(queryPoolUsed(wlPoolId)).isEqualTo(2);

        Integer skipCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM audit_logs
                WHERE action = 'WAITLIST_PROMOTE_SKIPPED'
                  AND outcome = 'REJECTED'
                  AND reason_code = 'STUDENT_PENALIZED'
                  AND details->>'eventId' = :eventId
                  AND details->>'candidateStudentId' = :studentId
                """,
                new MapSqlParameterSource()
                        .addValue("eventId", wlEvent.getId().toString(), Types.VARCHAR)
                        .addValue("studentId", svPenalized.userId().toString(), Types.VARCHAR),
                Integer.class
        );
        assertThat(skipCount).isEqualTo(1);

        // Lift restriction -> same Idempotency-Key succeeds 201 Created, and next cancel promotes svPenalized
        mockMvc.perform(post("/api/v1/restrictions/" + r1 + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Đã bổ sung xác nhận từ khoa"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LIFTED"));

        mockMvc.perform(post("/api/v1/events/" + openSeatsEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svPenalized.token())
                        .header("Idempotency-Key", "k-pen-1"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.alreadyRegistered").value(false));

        mockMvc.perform(delete("/api/v1/events/" + wlEvent.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + svH2.token()))
                .andExpect(status().isOk());
        assertThat(latestRegStatus(wlEvent.getId(), svPenalized.userId())).isEqualTo(RegistrationStatus.REGISTERED);
    }

    @Test
    @DisplayName("REQ-004: Đa ban chồng nhau (bỏ qua PAUSED khi tính MAX), NO_SHOW_WAIVER & Owner gỡ tay PAUSED trước quyết định CVHT")
    void overlappingMultiEventBansAndAppealLifecycleInterop() throws Exception {
        ensureCvhtAssignmentForClass1();
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);

        Event eventA = createPastEvent(EventStatus.PUBLISHED, closeAt.minus(2, ChronoUnit.DAYS), null);
        Event eventB = createPastEvent(EventStatus.PUBLISHED, closeAt, null);
        Event eventC = createPastEvent(EventStatus.PUBLISHED, closeAt, null);
        Event eventD = createPastEvent(EventStatus.PUBLISHED, closeAt, null);
        Event open1 = createOpenFutureEvent(10);
        Event open2 = createOpenFutureEvent(10);

        UserIdentity svMulti = createStudentIdentity("ovl_multi");
        UserIdentity svPausedPrev = createStudentIdentity("ovl_pprev");
        UserIdentity svWaiverAcc = createStudentIdentity("waiv_acc");
        UserIdentity svWaiverRej = createStudentIdentity("waiv_rej");
        UserIdentity svOwnerLiftBeforeReject = createStudentIdentity("olift_rej");
        UserIdentity svOwnerLiftBeforeAccept = createStudentIdentity("olift_acc");

        Instant regAt = closeAt.minus(5, ChronoUnit.DAYS);
        insertRegistration(eventA.getId(), svMulti.userId(), RegistrationStatus.REGISTERED, regAt);
        insertRegistration(eventB.getId(), svMulti.userId(), RegistrationStatus.REGISTERED, regAt);
        insertRegistration(eventB.getId(), svPausedPrev.userId(), RegistrationStatus.REGISTERED, regAt);
        insertRegistration(eventC.getId(), svWaiverAcc.userId(), RegistrationStatus.REGISTERED, regAt);
        insertRegistration(eventC.getId(), svWaiverRej.userId(), RegistrationStatus.REGISTERED, regAt);
        insertRegistration(eventD.getId(), svOwnerLiftBeforeReject.userId(), RegistrationStatus.REGISTERED, regAt);
        insertRegistration(eventD.getId(), svOwnerLiftBeforeAccept.userId(), RegistrationStatus.REGISTERED, regAt);

        // Part A: Multi-event active bans + PAUSED ban ignored by MAX(active, now + 7d)
        noShowRestrictionService.processEvent(eventA.getId());
        UUID rA = findSingleRestrictionId(eventA.getId(), svMulti.userId());
        Instant tA = Instant.now().plus(5, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        jdbcTemplate.update(
                "UPDATE student_restrictions SET banned_until = :tA WHERE id = :id",
                new MapSqlParameterSource().addValue("tA", Timestamp.from(tA), Types.TIMESTAMP).addValue("id", rA, Types.OTHER)
        );

        UUID pauseAppealId = insertAppeal(eventA.getId(), svPausedPrev.userId(), 1, "CVHT", "ATTENDANCE_MISSING",
                "PENDING", null, null, null, null);
        Instant pausedLongUntil = Instant.now().plus(20, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        jdbcTemplate.update("""
                INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until, paused_by_appeal_id)
                VALUES (:id, :s, :ev, :b, :ap)
                """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("s", svPausedPrev.userId(), Types.OTHER)
                        .addValue("ev", eventA.getId(), Types.OTHER)
                        .addValue("b", Timestamp.from(pausedLongUntil), Types.TIMESTAMP)
                        .addValue("ap", pauseAppealId, Types.OTHER)
        );

        noShowRestrictionService.processEvent(eventB.getId());
        UUID rB = findSingleRestrictionId(eventB.getId(), svMulti.userId());
        Instant rPausedNewBan = jdbcTemplate.queryForObject(
                "SELECT banned_until FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", eventB.getId()).addValue("s", svPausedPrev.userId()),
                Timestamp.class
        ).toInstant();
        assertThat(rPausedNewBan).isBefore(Instant.now().plus(8, ChronoUnit.DAYS));

        // svMulti blocked pointing to latest R_B; lifting R_B leaves R_A blocking; lifting R_A unblocks
        mockMvc.perform(post("/api/v1/events/" + open1.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svMulti.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"))
                .andExpect(jsonPath("$.details.restrictionId").value(rB.toString()))
                .andExpect(jsonPath("$.details.sourceEventId").value(eventB.getId().toString()));

        mockMvc.perform(post("/api/v1/restrictions/" + rB + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Gỡ chế tài sự kiện B"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/events/" + open1.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svMulti.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"))
                .andExpect(jsonPath("$.details.restrictionId").value(rA.toString()))
                .andExpect(jsonPath("$.details.sourceEventId").value(eventA.getId().toString()));

        mockMvc.perform(post("/api/v1/restrictions/" + rA + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Gỡ chế tài sự kiện A"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/events/" + open1.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svMulti.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        // Part B: NO_SHOW_WAIVER ACCEPTED & REJECTED
        noShowRestrictionService.processEvent(eventC.getId());
        UUID rWaivAcc = findSingleRestrictionId(eventC.getId(), svWaiverAcc.userId());

        String waivAccId = submitAppealAndExtractId(eventC.getId(), svWaiverAcc.token(), "NO_SHOW_WAIVER",
                "Em nhập viện cấp cứu có giấy ra viện đính kèm.");
        String waivRejId = submitAppealAndExtractId(eventC.getId(), svWaiverRej.token(), "NO_SHOW_WAIVER",
                "Em bận việc cá nhân nên không tham gia được.");

        mockMvc.perform(post("/api/v1/events/" + open1.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svWaiverAcc.token()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/events/" + open1.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svWaiverRej.token()))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/owner/appeals/" + waivAccId + "/decide")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "ACCEPTED", "note", "Chấp nhận lý do bất khả kháng"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mockMvc.perform(post("/api/v1/restrictions/" + rWaivAcc + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Thử gỡ sau khi đã duyệt waiver"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.details.status").value("LIFTED"));

        mockMvc.perform(post("/api/v1/events/" + open2.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svWaiverAcc.token()))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/owner/appeals/" + waivRejId + "/decide")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "REJECTED", "note", "Lý do không thuộc diện miễn"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        mockMvc.perform(post("/api/v1/events/" + open2.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svWaiverRej.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"));

        // Part C: EVENT_OWNER manually lifts PAUSED restriction BEFORE CVHT decides REJECTED / ACCEPTED
        noShowRestrictionService.processEvent(eventD.getId());
        UUID rLiftBeforeRej = findSingleRestrictionId(eventD.getId(), svOwnerLiftBeforeReject.userId());
        UUID rLiftBeforeAcc = findSingleRestrictionId(eventD.getId(), svOwnerLiftBeforeAccept.userId());

        String aplBeforeRejId = submitAppealAndExtractId(eventD.getId(), svOwnerLiftBeforeReject.token(), "ATTENDANCE_MISSING",
                "Em có tham gia sự kiện nhưng quét QR không nhận.");
        String aplBeforeAccId = submitAppealAndExtractId(eventD.getId(), svOwnerLiftBeforeAccept.token(), "ATTENDANCE_MISSING",
                "Em có điểm danh cuối giờ nhưng hệ thống chưa ghi nhận.");

        String manualLiftReason = "BTC xác nhận miễn phạt trực tiếp";
        for (UUID rId : List.of(rLiftBeforeRej, rLiftBeforeAcc)) {
            mockMvc.perform(post("/api/v1/restrictions/" + rId + "/lift")
                            .header("Authorization", "Bearer " + owner1Token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("reason", manualLiftReason))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("LIFTED"))
                    .andExpect(jsonPath("$.pausedByAppealId").isEmpty())
                    .andExpect(jsonPath("$.liftedBy").value(owner1Id.toString()))
                    .andExpect(jsonPath("$.liftedReason").value(manualLiftReason));
        }

        // CVHT decides REJECTED after Owner already lifted -> manual lift must stay intact
        mockMvc.perform(post("/api/v1/advisor/appeals/" + aplBeforeRejId + "/decide")
                        .header("Authorization", "Bearer " + cvht1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "REJECTED", "note", "Không đủ bằng chứng lớp"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        Map<String, Object> rowAfterRej = jdbcTemplate.queryForMap(
                "SELECT lifted_by, lifted_reason, lifted_at, paused_by_appeal_id FROM student_restrictions WHERE id = :id",
                new MapSqlParameterSource("id", rLiftBeforeRej)
        );
        assertThat(rowAfterRej.get("lifted_at")).isNotNull();
        assertThat(rowAfterRej.get("lifted_by")).isEqualTo(owner1Id);
        assertThat(rowAfterRej.get("lifted_reason")).isEqualTo(manualLiftReason);
        assertThat(rowAfterRej.get("paused_by_appeal_id")).isNull();
        mockMvc.perform(post("/api/v1/events/" + open2.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svOwnerLiftBeforeReject.token()))
                .andExpect(status().isCreated());

        // CVHT decides ACCEPTED after Owner already lifted -> attendance becomes ACCEPTED, Owner lift history preserved
        mockMvc.perform(post("/api/v1/advisor/appeals/" + aplBeforeAccId + "/decide")
                        .header("Authorization", "Bearer " + cvht1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "ACCEPTED", "note", "Xác nhận có mặt"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        Integer acceptedAttCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attendances WHERE event_id = :ev AND student_id = :s AND status = 'ACCEPTED'",
                new MapSqlParameterSource().addValue("ev", eventD.getId()).addValue("s", svOwnerLiftBeforeAccept.userId()),
                Integer.class
        );
        assertThat(acceptedAttCount).isEqualTo(1);
        Map<String, Object> rowAfterAcc = jdbcTemplate.queryForMap(
                "SELECT lifted_by, lifted_reason, lifted_at, paused_by_appeal_id FROM student_restrictions WHERE id = :id",
                new MapSqlParameterSource("id", rLiftBeforeAcc)
        );
        assertThat(rowAfterAcc.get("lifted_at")).isNotNull();
        assertThat(rowAfterAcc.get("lifted_by")).isEqualTo(owner1Id);
        assertThat(rowAfterAcc.get("lifted_reason")).isEqualTo(manualLiftReason);
        assertThat(rowAfterAcc.get("paused_by_appeal_id")).isNull();
        mockMvc.perform(post("/api/v1/events/" + open2.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svOwnerLiftBeforeAccept.token()))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("REQ-005: Đủ 5 vai trò RBAC trên /lift (gồm CLASS_REPRESENTATIVE), biên reason 500/501/null, audit before/after & an toàn PII R7")
    void fiveRoleRbacReasonBoundariesAuditSnapshotsAndPiiSafety() throws Exception {
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);
        Event sourceEvent = createPastEvent(EventStatus.PUBLISHED, closeAt, null);
        Event openEvent = createOpenFutureEvent(5);

        UserIdentity svTarget = createStudentIdentity("rbac_sv");
        UserIdentity bcsUser = createUserWithRoles("rbac_bcs", null, Set.of("CLASS_REPRESENTATIVE"));

        String secretEmail = "secret_pii@gmail.com";
        String secretIdCard = "052305009999";
        jdbcTemplate.update(
                "INSERT INTO student_profile (user_id, personal_email, id_card) VALUES (:uid, :email, :idCard)",
                new MapSqlParameterSource()
                        .addValue("uid", svTarget.userId(), Types.OTHER)
                        .addValue("email", secretEmail, Types.VARCHAR)
                        .addValue("idCard", secretIdCard, Types.VARCHAR)
        );

        insertRegistration(sourceEvent.getId(), svTarget.userId(), RegistrationStatus.REGISTERED, closeAt.minus(3, ChronoUnit.DAYS));
        noShowRestrictionService.processEvent(sourceEvent.getId());
        UUID restrictionId = findSingleRestrictionId(sourceEvent.getId(), svTarget.userId());

        String validBody = objectMapper.writeValueAsString(Map.of("reason", "Xác nhận miễn phạt hợp lệ"));

        // 401 anonymous
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isUnauthorized());

        // 403 for STUDENT, CLASS_REPRESENTATIVE, CVHT, SYSTEM_ADMIN
        for (String roleToken : List.of(svTarget.token(), bcsUser.token(), cvht1Token, adminToken)) {
            mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                            .header("Authorization", "Bearer " + roleToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validBody))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        // Wrong EVENT_OWNER checked before reason validation + DENIED audit with request_id
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner2Token)
                        .header("X-Request-Id", "trace-wrong-owner")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", ""))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        Map<String, Object> deniedAudit = jdbcTemplate.queryForMap(
                """
                SELECT actor_id, actor_role, target_type, target_id, outcome, reason_code, request_id
                FROM audit_logs
                WHERE action = 'RESTRICTION_LIFT' AND outcome = 'DENIED' AND target_id = :targetId
                ORDER BY occurred_at DESC LIMIT 1
                """,
                new MapSqlParameterSource("targetId", restrictionId.toString())
        );
        assertThat(deniedAudit.get("actor_id")).isEqualTo(owner2Id);
        assertThat(deniedAudit.get("actor_role")).isEqualTo("EVENT_OWNER");
        assertThat(deniedAudit.get("target_type")).isEqualTo("STUDENT_RESTRICTION");
        assertThat(deniedAudit.get("reason_code")).isEqualTo("FORBIDDEN");
        assertThat(deniedAudit.get("request_id")).isEqualTo("trace-wrong-owner");

        // Capture 403 STUDENT_PENALIZED body to verify R7 PII safety
        MvcResult penalizedRes = mockMvc.perform(post("/api/v1/events/" + openEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svTarget.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"))
                .andReturn();
        String penalizedJson = penalizedRes.getResponse().getContentAsString();

        // Validation boundaries on reason: null body, "", "   ", 501 chars -> 400 VALIDATION_FAILED
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());

        for (String badReason : List.of("", "   ", "x".repeat(501))) {
            mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                            .header("Authorization", "Bearer " + owner1Token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("reason", badReason))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());
        }

        // Exact 500 chars after trim -> 200 OK
        String max500 = "a".repeat(500);
        MvcResult liftSuccessRes = mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .header("X-Request-Id", "trace-lift-500")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "  " + max500 + "  "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LIFTED"))
                .andExpect(jsonPath("$.liftedReason").value(max500))
                .andReturn();
        String liftSuccessJson = liftSuccessRes.getResponse().getContentAsString();

        // Verify NO_SHOW_APPLY, NO_SHOW_EVENT_PROCESSED, RESTRICTION_LIFT (before/after + request_id) audits
        Map<String, Object> applyAudit = jdbcTemplate.queryForMap(
                "SELECT actor_id, actor_role, target_type, outcome, reason_code, details::text AS details_text FROM audit_logs WHERE action = 'NO_SHOW_APPLY' AND target_id = :tid",
                new MapSqlParameterSource("tid", restrictionId.toString())
        );
        assertThat(applyAudit.get("actor_id")).isNull();
        assertThat(applyAudit.get("actor_role")).isEqualTo("SYSTEM");
        assertThat(applyAudit.get("target_type")).isEqualTo("STUDENT_RESTRICTION");
        assertThat(applyAudit.get("outcome")).isEqualTo("SUCCESS");
        assertThat(applyAudit.get("reason_code")).isNull();

        Map<String, Object> eventProcessedAudit = jdbcTemplate.queryForMap(
                "SELECT actor_id, actor_role, target_type, outcome, details::text AS details_text FROM audit_logs WHERE action = 'NO_SHOW_EVENT_PROCESSED' AND target_id = :tid",
                new MapSqlParameterSource("tid", sourceEvent.getId().toString())
        );
        assertThat(eventProcessedAudit.get("actor_id")).isNull();
        assertThat(eventProcessedAudit.get("actor_role")).isEqualTo("SYSTEM");
        assertThat(eventProcessedAudit.get("target_type")).isEqualTo("EVENT");
        assertThat(eventProcessedAudit.get("outcome")).isEqualTo("SUCCESS");

        Map<String, Object> liftAudit = jdbcTemplate.queryForMap(
                """
                SELECT actor_id, actor_role, target_type, outcome, request_id, details::text AS details_text
                FROM audit_logs
                WHERE action = 'RESTRICTION_LIFT' AND outcome = 'SUCCESS' AND target_id = :tid
                """,
                new MapSqlParameterSource("tid", restrictionId.toString())
        );
        assertThat(liftAudit.get("actor_id")).isEqualTo(owner1Id);
        assertThat(liftAudit.get("actor_role")).isEqualTo("EVENT_OWNER");
        assertThat(liftAudit.get("target_type")).isEqualTo("STUDENT_RESTRICTION");
        assertThat(liftAudit.get("request_id")).isEqualTo("trace-lift-500");

        JsonNode liftDetails = objectMapper.readTree(String.valueOf(liftAudit.get("details_text")));
        assertThat(liftDetails.path("before").path("status").asText()).isEqualTo("ACTIVE");
        assertThat(liftDetails.path("after").path("status").asText()).isEqualTo("LIFTED");
        assertThat(liftDetails.path("after").path("liftedReason").asText()).isEqualTo(max500);

        // R7 PII & secret non-leakage check across API responses and audit_logs.details
        List<String> textsToCheck = List.of(
                penalizedJson,
                liftSuccessJson,
                String.valueOf(applyAudit.get("details_text")),
                String.valueOf(eventProcessedAudit.get("details_text")),
                String.valueOf(liftAudit.get("details_text"))
        );
        for (String payload : textsToCheck) {
            assertThat(payload)
                    .doesNotContain(secretEmail)
                    .doesNotContain(secretIdCard)
                    .doesNotContain("passwordHash")
                    .doesNotContain("password")
                    .doesNotContain("googleSub")
                    .doesNotContain("personalEmail")
                    .doesNotContain("idCard");
        }
    }

    // ------------------------------------------------------------------ Helpers

    private UserIdentity createStudentIdentity(String prefix) {
        return createUserWithRoles(prefix, k49Class1Id, Set.of("STUDENT"));
    }

    private UserIdentity createUserWithRoles(String prefix, UUID classId, Set<String> roles) {
        String shortHex = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String loginId = prefix + "_" + shortHex;
        UUID userId = UUID.randomUUID();
        String studentCode = roles.contains("STUDENT") ? "Q14" + shortHex : null;
        AppUser user = new AppUser(
                userId,
                loginId,
                encodedDemoPassword,
                "User " + loginId,
                studentCode,
                classId,
                roles
        );
        user.setEmail(loginId + "@st.qnu.edu.vn");
        appUserRepository.saveAndFlush(user);
        createdUserIds.add(userId);
        String token = authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
        return new UserIdentity(userId, token);
    }

    private Event createPastEvent(EventStatus status, Instant attendanceCloseAt, Instant evidenceDeadline) {
        Instant closeAt = attendanceCloseAt.truncatedTo(ChronoUnit.MICROS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(
                UUID.randomUUID(),
                owner1Id,
                "QE14-SAFE " + UUID.randomUUID().toString().substring(0, 8),
                "Mô tả kiểm thử NFR-SAFE-002",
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
        event.setEvidenceDeadline(evidenceDeadline != null ? evidenceDeadline.truncatedTo(ChronoUnit.MICROS) : null);
        event.setStatus(status);
        if (status == EventStatus.PUBLISHED || status == EventStatus.CANCELLED) {
            event.setPublishedAt(startAt.minus(2, ChronoUnit.DAYS));
            event.setPublishedBy(owner1Id);
        }
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private Event createOpenFutureEvent(int quotaTotal) {
        Instant now = Instant.now();
        Instant startAt = now.plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        Event event = new Event(
                UUID.randomUUID(),
                owner1Id,
                "QE14-OPEN " + UUID.randomUUID().toString().substring(0, 8),
                "Mô tả sự kiện mở",
                "Hội trường B",
                startAt,
                startAt.plus(2, ChronoUnit.HOURS),
                startAt.minus(2, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES),
                startAt.plus(90, ChronoUnit.MINUTES),
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                quotaTotal,
                "WORKSHOP",
                5,
                Set.of(k49Class1Id)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(now.minus(1, ChronoUnit.HOURS));
        event.setPublishedBy(owner1Id);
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

    private void shiftEventTimesIntoPast(UUID eventId, Instant attendanceCloseAt) {
        Instant closeAt = attendanceCloseAt.truncatedTo(ChronoUnit.MICROS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        jdbcTemplate.update("""
                UPDATE events
                SET start_at = :startAt,
                    end_at = :endAt,
                    registration_deadline = :regDeadline,
                    attendance_open_at = :attOpen,
                    attendance_close_at = :attClose
                WHERE id = :id
                """,
                new MapSqlParameterSource()
                        .addValue("id", eventId, Types.OTHER)
                        .addValue("startAt", Timestamp.from(startAt), Types.TIMESTAMP)
                        .addValue("endAt", Timestamp.from(endAt), Types.TIMESTAMP)
                        .addValue("regDeadline", Timestamp.from(startAt.minus(1, ChronoUnit.HOURS)), Types.TIMESTAMP)
                        .addValue("attOpen", Timestamp.from(startAt.minus(10, ChronoUnit.MINUTES)), Types.TIMESTAMP)
                        .addValue("attClose", Timestamp.from(closeAt), Types.TIMESTAMP)
        );
    }

    private UUID insertRegistration(UUID eventId, UUID studentId, RegistrationStatus status, Instant at) {
        UUID id = UUID.randomUUID();
        registrationRepository.saveAndFlush(new Registration(id, eventId, studentId, status, at, at));
        return id;
    }

    private UUID insertAttendance(UUID eventId, UUID studentId, String method, String status, boolean isOfflineLateSync) {
        UUID id = UUID.randomUUID();
        if (!isOfflineLateSync) {
            attendanceRepository.saveAndFlush(
                    new Attendance(id, eventId, studentId, method, status, Instant.now().minus(1, ChronoUnit.DAYS))
            );
            return id;
        }
        Instant now = Instant.now().minus(1, ChronoUnit.DAYS);
        jdbcTemplate.update("""
                INSERT INTO attendances (
                    id, event_id, student_id, method, status, recorded_at, is_offline_late_sync, created_at
                ) VALUES (
                    :id, :eventId, :studentId, :method, :status, :recordedAt, true, :createdAt
                )
                """,
                new MapSqlParameterSource()
                        .addValue("id", id, Types.OTHER)
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("studentId", studentId, Types.OTHER)
                        .addValue("method", method, Types.VARCHAR)
                        .addValue("status", status, Types.VARCHAR)
                        .addValue("recordedAt", Timestamp.from(now), Types.TIMESTAMP)
                        .addValue("createdAt", Timestamp.from(now), Types.TIMESTAMP)
        );
        return id;
    }

    private void insertEvidence(
            UUID attendanceId,
            UUID eventId,
            UUID studentId,
            UUID submittedBy,
            boolean isProxy,
            Instant reviewedAt,
            String rejectionReason
    ) {
        jdbcTemplate.update("""
                INSERT INTO attendance_evidences (
                    id, attendance_id, event_id, student_id, submitted_by, is_proxy,
                    storage_key, mime_type, file_size_bytes, reviewed_at, rejection_reason
                ) VALUES (
                    :id, :attendanceId, :eventId, :studentId, :submittedBy, :isProxy,
                    :storageKey, 'image/png', 1024, :reviewedAt, :rejectionReason
                )
                """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("attendanceId", attendanceId, Types.OTHER)
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("studentId", studentId, Types.OTHER)
                        .addValue("submittedBy", submittedBy, Types.OTHER)
                        .addValue("isProxy", isProxy, Types.BOOLEAN)
                        .addValue("storageKey", "ev_" + UUID.randomUUID() + ".png", Types.VARCHAR)
                        .addValue("reviewedAt", reviewedAt != null ? Timestamp.from(reviewedAt) : null, Types.TIMESTAMP)
                        .addValue("rejectionReason", rejectionReason, Types.VARCHAR)
        );
    }

    private UUID insertAppeal(
            UUID eventId,
            UUID studentId,
            int round,
            String assignedRole,
            String category,
            String status,
            UUID parentAppealId,
            UUID attendanceId,
            String decidedRole,
            Instant decidedAt
    ) {
        UUID id = UUID.randomUUID();
        Instant t0 = Instant.now().minus(1, ChronoUnit.DAYS);
        jdbcTemplate.update("""
                INSERT INTO appeals (
                    id, event_id, student_id, attendance_id, round, assigned_role, parent_appeal_id,
                    category, status, reason, t0_anchor_at, deadline_at, decided_role, decided_at
                ) VALUES (
                    :id, :eventId, :studentId, :attendanceId, :round, :assignedRole, :parentAppealId,
                    :category, :status, 'Lý do khiếu nại đủ dài để test NFR-SAFE-002', :t0, :deadline,
                    :decidedRole, :decidedAt
                )
                """,
                new MapSqlParameterSource()
                        .addValue("id", id, Types.OTHER)
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("studentId", studentId, Types.OTHER)
                        .addValue("attendanceId", attendanceId, Types.OTHER)
                        .addValue("round", round, Types.SMALLINT)
                        .addValue("assignedRole", assignedRole, Types.VARCHAR)
                        .addValue("parentAppealId", parentAppealId, Types.OTHER)
                        .addValue("category", category, Types.VARCHAR)
                        .addValue("status", status, Types.VARCHAR)
                        .addValue("t0", Timestamp.from(t0), Types.TIMESTAMP)
                        .addValue("deadline", Timestamp.from(t0.plus(5, ChronoUnit.DAYS)), Types.TIMESTAMP)
                        .addValue("decidedRole", decidedRole, Types.VARCHAR)
                        .addValue("decidedAt", decidedAt != null ? Timestamp.from(decidedAt) : null, Types.TIMESTAMP)
        );
        return id;
    }

    private String submitAppealAndExtractId(UUID eventId, String token, String category, String reason) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/events/" + eventId + "/appeals")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", category,
                                "reason", reason
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText();
    }

    private void ensureCvhtAssignmentForClass1() {
        Integer active = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM advisor_class_assignment WHERE user_id = :cvhtId AND class_id = :classId AND revoked_at IS NULL",
                new MapSqlParameterSource()
                        .addValue("cvhtId", cvht1Id, Types.OTHER)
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
                        .addValue("cvhtId", cvht1Id, Types.OTHER)
                        .addValue("classId", k49Class1Id, Types.OTHER)
                        .addValue("assignedBy", owner1Id, Types.OTHER)
        );
        createdAdvisorAssignmentIds.add(id);
    }

    private RegistrationStatus latestRegStatus(UUID eventId, UUID studentId) {
        return registrationRepository.findLatestByEventAndStudent(eventId, studentId).orElseThrow().getStatus();
    }

    private UUID findSingleRestrictionId(UUID eventId, UUID studentId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", eventId, Types.OTHER).addValue("s", studentId, Types.OTHER),
                UUID.class
        );
    }

    private List<UUID> restrictionStudentIdsForEvent(UUID eventId) {
        return jdbcTemplate.queryForList(
                "SELECT student_id FROM student_restrictions WHERE source_event_id = :eventId",
                new MapSqlParameterSource("eventId", eventId),
                UUID.class
        );
    }

    private boolean isNoShowProcessed(UUID eventId) {
        Boolean processed = jdbcTemplate.queryForObject(
                "SELECT noshow_processed FROM events WHERE id = :id",
                new MapSqlParameterSource("id", eventId),
                Boolean.class
        );
        return Boolean.TRUE.equals(processed);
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

    private int countNoShowOutbox(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = 'NOTIFY_NO_SHOW_RESTRICTED' AND payload->>'eventId' = :eventId",
                new MapSqlParameterSource("eventId", eventId.toString()),
                Integer.class
        );
        return count != null ? count : 0;
    }

    private int countNoShowApplyAudits(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'NO_SHOW_APPLY' AND details->>'eventId' = :eventId",
                new MapSqlParameterSource("eventId", eventId.toString()),
                Integer.class
        );
        return count != null ? count : 0;
    }

    private int countEventProcessedAudits(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'NO_SHOW_EVENT_PROCESSED' AND target_id = :eventId",
                new MapSqlParameterSource("eventId", eventId.toString()),
                Integer.class
        );
        return count != null ? count : 0;
    }
}
