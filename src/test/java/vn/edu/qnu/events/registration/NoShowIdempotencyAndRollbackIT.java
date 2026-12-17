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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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
import vn.edu.qnu.events.outbox.OutboxPublisher;
import vn.edu.qnu.events.registration.NoShowRestrictionService.EventRunResult;
import vn.edu.qnu.events.registration.NoShowRestrictionService.RunResult;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Concurrency, idempotency, batch pagination, advisory-lock race, and transactional Outbox rollback
 * integration tests for QE-14 on real PostgreSQL 17 (REQ-008, REQ-009).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.scheduling.enabled=false",
        "app.noshow.batch-size=2",
        "spring.datasource.hikari.maximum-pool-size=12"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NoShowIdempotencyAndRollbackIT {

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

    @MockitoSpyBean
    private OutboxPublisher outboxPublisher;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private String owner1Token;
    private UUID owner1Id;
    private UUID k49Class1Id;
    private String encodedDemoPassword;

    private final Set<UUID> createdEventIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdUserIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdBcsAssignmentIds = ConcurrentHashMap.newKeySet();

    private record UserIdentity(UUID userId, String token) {
    }

    private record LiftOutcome(int httpStatus, String status, String code, String detailsStatus) {
    }

    @BeforeEach
    void setUp() {
        RegistrationItCleanup.isolatePreExistingEvents(jdbcTemplate);
        reset(outboxPublisher);
        owner1Token = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        owner1Id = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        encodedDemoPassword = passwordEncoder.encode("Demo@12345");
    }

    @AfterEach
    void tearDown() {
        reset(outboxPublisher);
        for (UUID assignmentId : createdBcsAssignmentIds) {
            jdbcTemplate.update(
                    "DELETE FROM bcs_class_assignment WHERE id = :id",
                    new MapSqlParameterSource("id", assignmentId)
            );
        }
        createdBcsAssignmentIds.clear();
        RegistrationItCleanup.cleanup(jdbcTemplate, createdEventIds, createdUserIds);
        createdEventIds.clear();
        createdUserIds.clear();
    }

    @Test
    @DisplayName("REQ-008a: Sự kiện 100% sinh viên được miễn vẫn chốt noshow_processed=true bất biến và lần chạy lại là no-op")
    void allExcludedEventSetsNoShowProcessedImmutablyAndSecondRunIsNoOp() throws Exception {
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);
        Event event = createPastEvent(closeAt);

        UserIdentity svAcc = createStudentIdentity("all_ex_acc");
        UserIdentity svPendEv = createStudentIdentity("all_ex_pev");
        UserIdentity svPendApl = createStudentIdentity("all_ex_apl");
        UserIdentity svWl = createStudentIdentity("all_ex_wl");
        UserIdentity svCan = createStudentIdentity("all_ex_can");

        Instant regAt = closeAt.minus(3, ChronoUnit.DAYS);
        insertRegistration(event.getId(), svAcc.userId(), RegistrationStatus.REGISTERED, regAt);
        insertRegistration(event.getId(), svPendEv.userId(), RegistrationStatus.REGISTERED, regAt);
        insertRegistration(event.getId(), svPendApl.userId(), RegistrationStatus.REGISTERED, regAt);
        insertRegistration(event.getId(), svWl.userId(), RegistrationStatus.WAITING_LIST, regAt);
        insertRegistration(event.getId(), svCan.userId(), RegistrationStatus.CANCELLED, regAt);

        attendanceRepository.saveAndFlush(new Attendance(
                UUID.randomUUID(), event.getId(), svAcc.userId(), "DYNAMIC_QR", "ACCEPTED", regAt.plus(1, ChronoUnit.DAYS)
        ));
        UUID pendingAttId = attendanceRepository.saveAndFlush(new Attendance(
                UUID.randomUUID(), event.getId(), svPendEv.userId(), "EVIDENCE", "PENDING", regAt.plus(1, ChronoUnit.DAYS)
        )).getId();
        insertUnreviewedEvidence(pendingAttId, event.getId(), svPendEv.userId());
        insertPendingAppeal(event.getId(), svPendApl.userId());

        EventRunResult first = noShowRestrictionService.processEvent(event.getId());
        assertThat(first).isEqualTo(new EventRunResult(true, 3, 0, 3));

        Map<String, Object> eventState1 = queryEventNoShowState(event.getId());
        assertThat(eventState1.get("noshow_processed")).isEqualTo(true);
        Timestamp processedAt1 = (Timestamp) eventState1.get("noshow_processed_at");
        assertThat(processedAt1).isNotNull();

        assertThat(countRestrictionsForEvent(event.getId())).isZero();
        assertThat(countNoShowOutbox(event.getId())).isZero();
        assertThat(countEventProcessedAudits(event.getId())).isEqualTo(1);

        String auditDetailsText = jdbcTemplate.queryForObject(
                "SELECT details::text FROM audit_logs WHERE action = 'NO_SHOW_EVENT_PROCESSED' AND target_id = :id",
                new MapSqlParameterSource("id", event.getId().toString()),
                String.class
        );
        JsonNode auditDetails = objectMapper.readTree(auditDetailsText);
        assertThat(auditDetails.path("penalizedCount").asInt()).isZero();
        assertThat(auditDetails.path("excludedCount").asInt()).isEqualTo(3);

        // Run 2: completely idempotent no-op
        assertThat(noShowRestrictionService.processEvent(event.getId()).processed()).isFalse();
        noShowRestrictionService.runOnce();

        Map<String, Object> eventState2 = queryEventNoShowState(event.getId());
        assertThat(eventState2.get("noshow_processed_at")).isEqualTo(processedAt1);
        assertThat(countEventProcessedAudits(event.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("REQ-008b: Phân trang batchSize=2 tuần tự & đa luồng runOnce() song song xử lý mỗi sự kiện đúng 1 lần")
    void batchPaginationAndMultiThreadConcurrentRunOnceProcessEveryEventStrictlyOnce() throws Exception {
        // Part A: Sequential batchSize=2 pagination across 5 oldest overdue events
        Instant baseOldest = Instant.parse("2018-01-01T01:00:00Z");
        List<Event> seqEvents = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Event ev = createPastEvent(baseOldest.plus(i, ChronoUnit.HOURS));
            UserIdentity sv = createStudentIdentity("seq_b_" + i);
            insertRegistration(ev.getId(), sv.userId(), RegistrationStatus.REGISTERED, baseOldest.minus(2, ChronoUnit.DAYS));
            seqEvents.add(ev);
        }

        RunResult batch1 = noShowRestrictionService.runOnce();
        assertThat(batch1.eventsScanned()).isEqualTo(2);
        assertThat(batch1.eventsProcessed()).isEqualTo(2);
        assertThat(batch1.studentsPenalized()).isEqualTo(2);
        assertThat(isNoShowProcessed(seqEvents.get(0).getId())).isTrue();
        assertThat(isNoShowProcessed(seqEvents.get(1).getId())).isTrue();
        assertThat(isNoShowProcessed(seqEvents.get(2).getId())).isFalse();

        RunResult batch2 = noShowRestrictionService.runOnce();
        assertThat(batch2.eventsScanned()).isEqualTo(2);
        assertThat(batch2.eventsProcessed()).isEqualTo(2);
        assertThat(batch2.studentsPenalized()).isEqualTo(2);
        assertThat(isNoShowProcessed(seqEvents.get(2).getId())).isTrue();
        assertThat(isNoShowProcessed(seqEvents.get(3).getId())).isTrue();
        assertThat(isNoShowProcessed(seqEvents.get(4).getId())).isFalse();

        RunResult batch3 = noShowRestrictionService.runOnce();
        assertThat(batch3.eventsProcessed()).isGreaterThanOrEqualTo(1);
        assertThat(isNoShowProcessed(seqEvents.get(4).getId())).isTrue();

        for (Event ev : seqEvents) {
            assertStrictlyProcessedOnce(ev.getId());
        }

        // Part B: 4 concurrent threads running runOnce() across 4 new oldest overdue events
        List<Event> concEvents = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Event ev = createPastEvent(baseOldest.plus(10 + i, ChronoUnit.HOURS));
            UserIdentity sv = createStudentIdentity("conc_b_" + i);
            insertRegistration(ev.getId(), sv.userId(), RegistrationStatus.REGISTERED, baseOldest.minus(2, ChronoUnit.DAYS));
            concEvents.add(ev);
        }

        int threads = 4;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();

        try {
            for (int t = 0; t < threads; t++) {
                executor.submit(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();
                        for (int round = 0; round < 4; round++) {
                            noShowRestrictionService.runOnce();
                        }
                    } catch (Throwable ex) {
                        errors.add(ex);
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
        for (Event ev : concEvents) {
            assertStrictlyProcessedOnce(ev.getId());
        }
    }

    @Test
    @DisplayName("REQ-008c: 6 luồng gọi đồng thời POST /restrictions/{id}/lift -> đúng 1 lần 200 OK và 5 lần 409 VERSION_CONFLICT")
    void concurrentLiftDoubleClickAllowsExactlyOneSuccessAndFiveVersionConflicts() throws Exception {
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);
        Event event = createPastEvent(closeAt);
        UserIdentity absent = createStudentIdentity("lift_race");
        insertRegistration(event.getId(), absent.userId(), RegistrationStatus.REGISTERED, closeAt.minus(2, ChronoUnit.DAYS));

        noShowRestrictionService.processEvent(event.getId());
        UUID restrictionId = jdbcTemplate.queryForObject(
                "SELECT id FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", event.getId()).addValue("s", absent.userId()),
                UUID.class
        );

        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);
        ConcurrentLinkedQueue<LiftOutcome> outcomes = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();
        String body = objectMapper.writeValueAsString(Map.of("reason", "Gỡ chế tài kiểm thử đồng thời"));

        try {
            for (int i = 0; i < threads; i++) {
                executor.submit(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();
                        MvcResult res = mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                                        .header("Authorization", "Bearer " + owner1Token)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                                .andReturn();
                        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
                        outcomes.add(new LiftOutcome(
                                res.getResponse().getStatus(),
                                json.hasNonNull("status") ? json.get("status").asText() : null,
                                json.hasNonNull("code") ? json.get("code").asText() : null,
                                json.path("details").hasNonNull("status") ? json.path("details").get("status").asText() : null
                        ));
                    } catch (Throwable ex) {
                        errors.add(ex);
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
        assertThat(outcomes).hasSize(6);

        List<LiftOutcome> successes = outcomes.stream().filter(o -> o.httpStatus() == 200).toList();
        List<LiftOutcome> conflicts = outcomes.stream().filter(o -> o.httpStatus() == 409).toList();
        assertThat(successes).hasSize(1);
        assertThat(successes.get(0).status()).isEqualTo("LIFTED");
        assertThat(conflicts).hasSize(5);
        assertThat(conflicts).allSatisfy(o -> {
            assertThat(o.code()).isEqualTo("VERSION_CONFLICT");
            assertThat(o.detailsStatus()).isEqualTo("LIFTED");
        });

        Integer successAudit = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'RESTRICTION_LIFT' AND outcome = 'SUCCESS' AND target_id = :tid",
                new MapSqlParameterSource("tid", restrictionId.toString()),
                Integer.class
        );
        Integer conflictAudit = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'RESTRICTION_LIFT' AND outcome = 'REJECTED' AND reason_code = 'VERSION_CONFLICT' AND target_id = :tid",
                new MapSqlParameterSource("tid", restrictionId.toString()),
                Integer.class
        );
        assertThat(successAudit).isEqualTo(1);
        assertThat(conflictAudit).isEqualTo(5);
    }

    @Test
    @DisplayName("REQ-008d: Đua khóa tư vấn (pg_advisory_xact_lock) giữa job No-show và Appeal / Evidence approve -> không deadlock, nhất quán")
    void concurrentAdvisoryLockRaceBetweenNoShowJobAndAppealOrEvidenceReview() throws Exception {
        Event openEvent = createOpenFutureEvent(10);

        // Race 1: No-show job vs AppealService.submit on same (eventId, studentId)
        Instant closeAppealRace = Instant.now().minus(30, ChronoUnit.HOURS);
        Event appealRaceEvent = createPastEvent(closeAppealRace);
        UserIdentity svRaceAppeal = createStudentIdentity("race_apl");
        insertRegistration(appealRaceEvent.getId(), svRaceAppeal.userId(), RegistrationStatus.REGISTERED,
                closeAppealRace.minus(3, ChronoUnit.DAYS));

        AtomicReference<EventRunResult> jobAppealOutcome = new AtomicReference<>();
        AtomicReference<MvcResult> submitAppealOutcome = new AtomicReference<>();
        runTwoWayRace(
                () -> jobAppealOutcome.set(noShowRestrictionService.processEvent(appealRaceEvent.getId())),
                () -> submitAppealOutcome.set(mockMvc.perform(post("/api/v1/events/" + appealRaceEvent.getId() + "/appeals")
                                .header("Authorization", "Bearer " + svRaceAppeal.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "category", "ATTENDANCE_MISSING",
                                        "reason", "Em có mặt tại hội trường nhưng lỗi mạng khi điểm danh."
                                ))))
                        .andReturn())
        );

        assertThat(jobAppealOutcome.get().processed()).isTrue();
        assertThat(submitAppealOutcome.get().getResponse().getStatus()).isEqualTo(201);
        UUID appealId = UUID.fromString(objectMapper.readTree(
                submitAppealOutcome.get().getResponse().getContentAsString()).get("id").asText());

        RegistrationStatus regAfterAppealRace = registrationRepository
                .findLatestByEventAndStudent(appealRaceEvent.getId(), svRaceAppeal.userId())
                .orElseThrow()
                .getStatus();
        List<Map<String, Object>> restrictionsAfterAppealRace = jdbcTemplate.queryForList(
                "SELECT paused_by_appeal_id FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", appealRaceEvent.getId()).addValue("s", svRaceAppeal.userId())
        );
        if (regAfterAppealRace == RegistrationStatus.REGISTERED) {
            assertThat(restrictionsAfterAppealRace).isEmpty();
        } else {
            assertThat(regAfterAppealRace).isEqualTo(RegistrationStatus.NO_SHOW);
            assertThat(restrictionsAfterAppealRace).hasSize(1);
            assertThat(restrictionsAfterAppealRace.get(0).get("paused_by_appeal_id")).isEqualTo(appealId);
        }

        // Student must not be blocked in either serialized order
        mockMvc.perform(post("/api/v1/events/" + openEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svRaceAppeal.token()))
                .andExpect(status().isCreated());

        // Race 2: No-show job vs EvidenceReviewService.approve on same (eventId, studentId)
        UserIdentity bcsUser = createBcsWithClass1Assignment();
        Instant closeEvRace = Instant.now().minus(48, ChronoUnit.HOURS);
        Event evRaceEvent = createPastEvent(closeEvRace);
        UserIdentity svRaceEv = createStudentIdentity("race_ev");
        insertRegistration(evRaceEvent.getId(), svRaceEv.userId(), RegistrationStatus.REGISTERED,
                closeEvRace.minus(3, ChronoUnit.DAYS));
        UUID pendingAttId = attendanceRepository.saveAndFlush(new Attendance(
                UUID.randomUUID(), evRaceEvent.getId(), svRaceEv.userId(), "EVIDENCE", "PENDING", closeEvRace.minus(1, ChronoUnit.HOURS)
        )).getId();
        UUID evidenceId = insertUnreviewedEvidence(pendingAttId, evRaceEvent.getId(), svRaceEv.userId());

        AtomicReference<EventRunResult> jobEvOutcome = new AtomicReference<>();
        AtomicReference<MvcResult> approveEvOutcome = new AtomicReference<>();
        runTwoWayRace(
                () -> jobEvOutcome.set(noShowRestrictionService.processEvent(evRaceEvent.getId())),
                () -> approveEvOutcome.set(mockMvc.perform(post("/api/v1/review/evidences/" + evidenceId + "/approve")
                                .header("Authorization", "Bearer " + bcsUser.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("note", "Ảnh hợp lệ"))))
                        .andReturn())
        );

        assertThat(jobEvOutcome.get().processed()).isTrue();
        assertThat(approveEvOutcome.get().getResponse().getStatus()).isEqualTo(200);
        assertThat(objectMapper.readTree(approveEvOutcome.get().getResponse().getContentAsString()).get("status").asText())
                .isEqualTo("ACCEPTED");
        assertThat(registrationRepository.findLatestByEventAndStudent(evRaceEvent.getId(), svRaceEv.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(countRestrictionsForEvent(evRaceEvent.getId())).isZero();
    }

    @Test
    @DisplayName("REQ-009: Lỗi OutboxPublisher rollback toàn bộ sự kiện lỗi, cô lập sự kiện anh em và retry sạch sau khi phục hồi")
    void outboxFailureRollsBackEventAtomicallyIsolatesSiblingAndRetriesCleanly() {
        Instant oldestAnchor = Instant.parse("2018-01-01T00:10:00Z");
        Event eFail = createPastEvent(oldestAnchor);
        Event eOk = createPastEvent(oldestAnchor.plus(10, ChronoUnit.MINUTES));

        UserIdentity svFail = createStudentIdentity("rb_fail");
        UserIdentity svOk = createStudentIdentity("rb_ok");
        insertRegistration(eFail.getId(), svFail.userId(), RegistrationStatus.REGISTERED, oldestAnchor.minus(2, ChronoUnit.DAYS));
        insertRegistration(eOk.getId(), svOk.userId(), RegistrationStatus.REGISTERED, oldestAnchor.minus(2, ChronoUnit.DAYS));

        doThrow(new IllegalStateException("Simulated outbox failure"))
                .when(outboxPublisher)
                .publish(eq("NOTIFY_NO_SHOW_RESTRICTED"), argThat(payload ->
                        payload != null && eFail.getId().toString().equals(payload.get("eventId"))));

        RunResult firstRun = noShowRestrictionService.runOnce();
        assertThat(firstRun.eventsScanned()).isEqualTo(2);
        assertThat(firstRun.eventsFailed()).isEqualTo(1);
        assertThat(firstRun.eventsProcessed()).isEqualTo(1);
        assertThat(firstRun.studentsPenalized()).isEqualTo(1);

        // Verify eFail completely rolled back
        Map<String, Object> failState = queryEventNoShowState(eFail.getId());
        assertThat(failState.get("noshow_processed")).isEqualTo(false);
        assertThat(failState.get("noshow_processed_at")).isNull();
        assertThat(registrationRepository.findLatestByEventAndStudent(eFail.getId(), svFail.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(countRestrictionsForEvent(eFail.getId())).isZero();
        assertThat(countNoShowOutbox(eFail.getId())).isZero();
        assertThat(countNoShowApplyAudits(eFail.getId())).isZero();
        assertThat(countEventProcessedAudits(eFail.getId())).isZero();

        // Verify eOk committed cleanly in the same runOnce() batch
        Map<String, Object> okState = queryEventNoShowState(eOk.getId());
        assertThat(okState.get("noshow_processed")).isEqualTo(true);
        assertThat(okState.get("noshow_processed_at")).isNotNull();
        assertThat(registrationRepository.findLatestByEventAndStudent(eOk.getId(), svOk.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.NO_SHOW);
        assertStrictlyProcessedOnce(eOk.getId());

        // Reset fault and retry -> eFail succeeds cleanly once, eOk remains untouched
        reset(outboxPublisher);
        RunResult retryRun = noShowRestrictionService.runOnce();
        assertThat(retryRun.eventsScanned()).isEqualTo(1);
        assertThat(retryRun.eventsProcessed()).isEqualTo(1);
        assertThat(retryRun.eventsFailed()).isZero();
        assertThat(retryRun.studentsPenalized()).isEqualTo(1);

        assertThat(registrationRepository.findLatestByEventAndStudent(eFail.getId(), svFail.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.NO_SHOW);
        assertStrictlyProcessedOnce(eFail.getId());
        assertStrictlyProcessedOnce(eOk.getId());
    }

    // ------------------------------------------------------------------ Helpers

    @FunctionalInterface
    private interface ThrowingTask {
        void run() throws Exception;
    }

    private void runTwoWayRace(ThrowingTask taskA, ThrowingTask taskB) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(2);
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();

        try {
            for (ThrowingTask task : List.of(taskA, taskB)) {
                executor.submit(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();
                        task.run();
                    } catch (Throwable ex) {
                        errors.add(ex);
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
    }

    private UserIdentity createStudentIdentity(String prefix) {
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
        String token = authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
        return new UserIdentity(userId, token);
    }

    private UserIdentity createBcsWithClass1Assignment() {
        String shortHex = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String loginId = "race_bcs_" + shortHex;
        UUID userId = UUID.randomUUID();
        AppUser user = new AppUser(
                userId,
                loginId,
                encodedDemoPassword,
                "BCS " + loginId,
                null,
                k49Class1Id,
                Set.of("CLASS_REPRESENTATIVE")
        );
        user.setEmail(loginId + "@st.qnu.edu.vn");
        appUserRepository.saveAndFlush(user);
        createdUserIds.add(userId);

        UUID assignmentId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by) VALUES (:id, :uid, :cid, :by)",
                new MapSqlParameterSource()
                        .addValue("id", assignmentId, Types.OTHER)
                        .addValue("uid", userId, Types.OTHER)
                        .addValue("cid", k49Class1Id, Types.OTHER)
                        .addValue("by", owner1Id, Types.OTHER)
        );
        createdBcsAssignmentIds.add(assignmentId);

        String token = authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
        return new UserIdentity(userId, token);
    }

    private Event createPastEvent(Instant attendanceCloseAt) {
        Instant closeAt = attendanceCloseAt.truncatedTo(ChronoUnit.MICROS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(
                UUID.randomUUID(),
                owner1Id,
                "QE14-IDEMP " + UUID.randomUUID().toString().substring(0, 8),
                "Mô tả kiểm thử idempotency và rollback",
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
        event.setPublishedBy(owner1Id);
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
                "QE14-OPEN-RACE " + UUID.randomUUID().toString().substring(0, 8),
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

    private void insertRegistration(UUID eventId, UUID studentId, RegistrationStatus status, Instant at) {
        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), eventId, studentId, status, at, at));
    }

    private UUID insertUnreviewedEvidence(UUID attendanceId, UUID eventId, UUID studentId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO attendance_evidences (
                    id, attendance_id, event_id, student_id, submitted_by, is_proxy,
                    storage_key, mime_type, file_size_bytes, reviewed_at, rejection_reason
                ) VALUES (
                    :id, :attendanceId, :eventId, :studentId, :studentId, false,
                    :storageKey, 'image/png', 1024, NULL, NULL
                )
                """,
                new MapSqlParameterSource()
                        .addValue("id", id, Types.OTHER)
                        .addValue("attendanceId", attendanceId, Types.OTHER)
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("studentId", studentId, Types.OTHER)
                        .addValue("storageKey", "ev_" + UUID.randomUUID() + ".png", Types.VARCHAR)
        );
        return id;
    }

    private void insertPendingAppeal(UUID eventId, UUID studentId) {
        Instant t0 = Instant.now().minus(1, ChronoUnit.DAYS);
        jdbcTemplate.update("""
                INSERT INTO appeals (
                    id, event_id, student_id, round, assigned_role, category, status,
                    reason, t0_anchor_at, deadline_at
                ) VALUES (
                    :id, :eventId, :studentId, 1, 'CVHT', 'ATTENDANCE_MISSING', 'PENDING',
                    'Lý do khiếu nại đủ dài để test idempotency', :t0, :deadline
                )
                """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("studentId", studentId, Types.OTHER)
                        .addValue("t0", Timestamp.from(t0), Types.TIMESTAMP)
                        .addValue("deadline", Timestamp.from(t0.plus(5, ChronoUnit.DAYS)), Types.TIMESTAMP)
        );
    }

    private void assertStrictlyProcessedOnce(UUID eventId) {
        assertThat(isNoShowProcessed(eventId)).isTrue();
        assertThat(countRestrictionsForEvent(eventId)).isEqualTo(1);
        assertThat(countNoShowOutbox(eventId)).isEqualTo(1);
        assertThat(countNoShowApplyAudits(eventId)).isEqualTo(1);
        assertThat(countEventProcessedAudits(eventId)).isEqualTo(1);
    }

    private Map<String, Object> queryEventNoShowState(UUID eventId) {
        return jdbcTemplate.queryForMap(
                "SELECT noshow_processed, noshow_processed_at FROM events WHERE id = :id",
                new MapSqlParameterSource("id", eventId)
        );
    }

    private boolean isNoShowProcessed(UUID eventId) {
        return Boolean.TRUE.equals(queryEventNoShowState(eventId).get("noshow_processed"));
    }

    private int countRestrictionsForEvent(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM student_restrictions WHERE source_event_id = :eventId",
                new MapSqlParameterSource("eventId", eventId),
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
