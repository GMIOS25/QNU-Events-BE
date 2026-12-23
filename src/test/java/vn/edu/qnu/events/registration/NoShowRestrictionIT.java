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
import vn.edu.qnu.events.outbox.OutboxPoller;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.scheduling.enabled=false",
        "spring.datasource.hikari.maximum-pool-size=12"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NoShowRestrictionIT {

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
    private OutboxPoller outboxPoller;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private String owner1Token;
    private String owner2Token;
    private String cvht1Token;
    private String adminToken;
    private UUID owner1Id;
    private UUID cvht1Id;
    private UUID k49Class1Id;

    private final Set<UUID> createdEventIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdUserIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdAdvisorAssignmentIds = ConcurrentHashMap.newKeySet();

    private record StudentIdentity(UUID userId, String token) {
    }

    @BeforeEach
    void setUp() {
        RegistrationItCleanup.isolatePreExistingEvents(jdbcTemplate);
        owner1Token = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        owner2Token = authService.login(new LoginRequest("owner02", "Demo@12345")).accessToken();
        cvht1Token = authService.login(new LoginRequest("cvht01", "Demo@12345")).accessToken();
        adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
        owner1Id = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        cvht1Id = appUserRepository.findByLoginId("cvht01").orElseThrow().getId();
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        for (UUID assignmentId : createdAdvisorAssignmentIds) {
            jdbcTemplate.update(
                    "DELETE FROM advisor_class_assignment WHERE id = :id",
                    new MapSqlParameterSource("id", assignmentId)
            );
        }
        createdAdvisorAssignmentIds.clear();
        RegistrationItCleanup.cleanup(jdbcTemplate, createdEventIds, createdUserIds);
        createdEventIds.clear();
        createdUserIds.clear();
    }

    private StudentIdentity createStudentIdentity(String prefix) {
        String loginId = prefix + "_" + UUID.randomUUID().toString().substring(0, 6);
        UUID userId = UUID.randomUUID();
        String studentCode = "49" + Math.abs(userId.hashCode() % 100000000);
        AppUser user = new AppUser(
                userId,
                loginId,
                passwordEncoder.encode("Demo@12345"),
                "Student " + loginId,
                studentCode,
                k49Class1Id,
                Set.of("STUDENT")
        );
        user.setEmail(loginId + "@st.qnu.edu.vn");
        appUserRepository.saveAndFlush(user);
        createdUserIds.add(userId);
        String token = authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
        return new StudentIdentity(userId, token);
    }

    private Event createEvent(
            EventStatus status,
            Instant attendanceCloseAt,
            Instant evidenceDeadline
    ) {
        Instant closeAt = attendanceCloseAt.truncatedTo(ChronoUnit.MICROS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(
                UUID.randomUUID(),
                owner1Id,
                "QE-14 Event " + UUID.randomUUID().toString().substring(0, 8),
                "Mô tả",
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
        if (status == EventStatus.CANCELLED) {
            event.setCancelReason("Hủy kiểm thử QE-14");
            event.setCancelledAt(startAt.minus(1, ChronoUnit.HOURS));
            event.setCancelledBy(owner1Id);
        }
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private Event createFutureOpenEvent() {
        Instant startAt = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        Event event = new Event(
                UUID.randomUUID(),
                owner1Id,
                "QE-14 Open Event " + UUID.randomUUID().toString().substring(0, 8),
                "Mô tả",
                "Hội trường B",
                startAt,
                startAt.plus(2, ChronoUnit.HOURS),
                startAt.minus(1, ChronoUnit.HOURS),
                startAt.minus(10, ChronoUnit.MINUTES),
                startAt.plus(90, ChronoUnit.MINUTES),
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                50,
                "WORKSHOP",
                5,
                Set.of(k49Class1Id)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(Instant.now().minus(1, ChronoUnit.HOURS));
        event.setPublishedBy(owner1Id);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private UUID insertRegistration(UUID eventId, UUID studentId, RegistrationStatus status, Instant at) {
        UUID id = UUID.randomUUID();
        registrationRepository.saveAndFlush(new Registration(id, eventId, studentId, status, at, at));
        return id;
    }

    private UUID insertAttendance(UUID eventId, UUID studentId, String method, String status) {
        UUID id = UUID.randomUUID();
        attendanceRepository.saveAndFlush(new Attendance(id, eventId, studentId, method, status, Instant.now().minus(1, ChronoUnit.DAYS)));
        return id;
    }

    private void insertEvidence(UUID attendanceId, UUID eventId, UUID studentId, Instant reviewedAt, String rejectionReason) {
        jdbcTemplate.update("""
                INSERT INTO attendance_evidences (
                    id, attendance_id, event_id, student_id, submitted_by, is_proxy,
                    storage_key, mime_type, file_size_bytes, reviewed_at, rejection_reason
                ) VALUES (
                    :id, :attendanceId, :eventId, :studentId, :studentId, false,
                    :storageKey, 'image/png', 1024, :reviewedAt, :rejectionReason
                )
                """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("attendanceId", attendanceId, Types.OTHER)
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("studentId", studentId, Types.OTHER)
                        .addValue("storageKey", "ev_" + UUID.randomUUID() + ".png", Types.VARCHAR)
                        .addValue("reviewedAt", reviewedAt != null ? Timestamp.from(reviewedAt) : null, Types.TIMESTAMP)
                        .addValue("rejectionReason", rejectionReason, Types.VARCHAR)
        );
    }

    private void insertAppeal(UUID eventId, UUID studentId, String status) {
        Instant t0 = Instant.now().minus(1, ChronoUnit.DAYS);
        jdbcTemplate.update("""
                INSERT INTO appeals (
                    id, event_id, student_id, round, assigned_role, category, status,
                    reason, t0_anchor_at, deadline_at
                ) VALUES (
                    :id, :eventId, :studentId, 1, 'CVHT', 'ATTENDANCE_MISSING', :status,
                    'Lý do khiếu nại đủ dài để test QE-14', :t0, :deadline
                )
                """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("studentId", studentId, Types.OTHER)
                        .addValue("status", status, Types.VARCHAR)
                        .addValue("t0", Timestamp.from(t0), Types.TIMESTAMP)
                        .addValue("deadline", Timestamp.from(t0.plus(5, ChronoUnit.DAYS)), Types.TIMESTAMP)
        );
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
        jdbcTemplate.update("""
                INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by)
                VALUES (:id, :cvhtId, :classId, :assignedBy)
                """,
                new MapSqlParameterSource()
                        .addValue("id", id, Types.OTHER)
                        .addValue("cvhtId", cvht1Id, Types.OTHER)
                        .addValue("classId", k49Class1Id, Types.OTHER)
                        .addValue("assignedBy", owner1Id, Types.OTHER)
        );
        createdAdvisorAssignmentIds.add(id);
    }

    @Test
    @DisplayName("1. Chỉ xử lý sau MAX(attendance_close_at + 24h, evidence_deadline); giữ nguyên trước hạn")
    void windowGatingRespects24hAndLongEvidenceDeadline() {
        Instant now = Instant.now();
        Event within24h = createEvent(EventStatus.PUBLISHED, now.minus(23, ChronoUnit.HOURS), null);
        Event withinEvidence = createEvent(
                EventStatus.PUBLISHED,
                now.minus(30, ChronoUnit.HOURS),
                now.plus(6, ChronoUnit.HOURS)
        );
        Event overdueEvent = createEvent(
                EventStatus.PUBLISHED,
                now.minus(400, ChronoUnit.DAYS),
                now.minus(398, ChronoUnit.DAYS)
        );

        StudentIdentity svWithin24h = createStudentIdentity("q14_w24");
        StudentIdentity svWithinEv = createStudentIdentity("q14_wev");
        StudentIdentity svOverdue = createStudentIdentity("q14_ov");
        insertRegistration(within24h.getId(), svWithin24h.userId(), RegistrationStatus.REGISTERED, now.minus(5, ChronoUnit.DAYS));
        insertRegistration(withinEvidence.getId(), svWithinEv.userId(), RegistrationStatus.REGISTERED, now.minus(5, ChronoUnit.DAYS));
        insertRegistration(overdueEvent.getId(), svOverdue.userId(), RegistrationStatus.REGISTERED, now.minus(402, ChronoUnit.DAYS));

        noShowRestrictionService.runOnce();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT noshow_processed FROM events WHERE id = :id",
                new MapSqlParameterSource("id", within24h.getId()),
                Boolean.class
        )).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT noshow_processed FROM events WHERE id = :id",
                new MapSqlParameterSource("id", withinEvidence.getId()),
                Boolean.class
        )).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT noshow_processed FROM events WHERE id = :id",
                new MapSqlParameterSource("id", overdueEvent.getId()),
                Boolean.class
        )).isTrue();
        assertThat(registrationRepository.findLatestByEventAndStudent(overdueEvent.getId(), svOverdue.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.NO_SHOW);
        assertThat(registrationRepository.findLatestByEventAndStudent(within24h.getId(), svWithin24h.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(registrationRepository.findLatestByEventAndStudent(withinEvidence.getId(), svWithinEv.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.REGISTERED);
    }

    @Test
    @DisplayName("2. Ma trận loại trừ: giữ nguyên ACCEPTED, PENDING evidence, PENDING appeal, WAITING_LIST, CANCELLED; phạt vắng mặt & evidence đã bị REJECTED")
    void exclusionMatrixHandlesValidCancelledWaitlistPendingEvidenceAndOpenAppeals() {
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);
        Event event = createEvent(EventStatus.PUBLISHED, closeAt, null);

        StudentIdentity absent = createStudentIdentity("q14_abs");
        StudentIdentity acceptedAtt = createStudentIdentity("q14_acc");
        StudentIdentity pendingEvidence = createStudentIdentity("q14_pev");
        StudentIdentity rejectedEvidence = createStudentIdentity("q14_rev");
        StudentIdentity openAppeal = createStudentIdentity("q14_apl");
        StudentIdentity waitlisted = createStudentIdentity("q14_wl");
        StudentIdentity cancelled = createStudentIdentity("q14_can");
        StudentIdentity cancelledThenReregistered = createStudentIdentity("q14_re");

        Instant t = closeAt.minus(3, ChronoUnit.DAYS);
        insertRegistration(event.getId(), absent.userId(), RegistrationStatus.REGISTERED, t);
        insertRegistration(event.getId(), acceptedAtt.userId(), RegistrationStatus.REGISTERED, t);
        insertRegistration(event.getId(), pendingEvidence.userId(), RegistrationStatus.REGISTERED, t);
        insertRegistration(event.getId(), rejectedEvidence.userId(), RegistrationStatus.REGISTERED, t);
        insertRegistration(event.getId(), openAppeal.userId(), RegistrationStatus.REGISTERED, t);
        insertRegistration(event.getId(), waitlisted.userId(), RegistrationStatus.WAITING_LIST, t);
        insertRegistration(event.getId(), cancelled.userId(), RegistrationStatus.CANCELLED, t);
        UUID oldCancelId = insertRegistration(event.getId(), cancelledThenReregistered.userId(), RegistrationStatus.CANCELLED, t);
        UUID newRegId = insertRegistration(event.getId(), cancelledThenReregistered.userId(), RegistrationStatus.REGISTERED, t.plusSeconds(60));

        insertAttendance(event.getId(), acceptedAtt.userId(), "DYNAMIC_QR", "ACCEPTED");
        UUID pendingAttId = insertAttendance(event.getId(), pendingEvidence.userId(), "EVIDENCE", "PENDING");
        insertEvidence(pendingAttId, event.getId(), pendingEvidence.userId(), null, null);
        UUID rejectedAttId = insertAttendance(event.getId(), rejectedEvidence.userId(), "EVIDENCE", "REJECTED");
        insertEvidence(rejectedAttId, event.getId(), rejectedEvidence.userId(), Instant.now().minus(12, ChronoUnit.HOURS), "Ảnh mờ");
        insertAppeal(event.getId(), openAppeal.userId(), "PENDING");

        EventRunResult result = noShowRestrictionService.processEvent(event.getId());

        assertThat(result).isEqualTo(new EventRunResult(true, 6, 3, 3));
        assertThat(registrationRepository.findLatestByEventAndStudent(event.getId(), absent.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.NO_SHOW);
        assertThat(registrationRepository.findLatestByEventAndStudent(event.getId(), rejectedEvidence.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.NO_SHOW);
        assertThat(registrationRepository.findById(oldCancelId).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.CANCELLED);
        assertThat(registrationRepository.findById(newRegId).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.NO_SHOW);

        assertThat(registrationRepository.findLatestByEventAndStudent(event.getId(), acceptedAtt.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(registrationRepository.findLatestByEventAndStudent(event.getId(), pendingEvidence.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(registrationRepository.findLatestByEventAndStudent(event.getId(), openAppeal.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(registrationRepository.findLatestByEventAndStudent(event.getId(), waitlisted.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.WAITING_LIST);
        assertThat(registrationRepository.findLatestByEventAndStudent(event.getId(), cancelled.userId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.CANCELLED);

        List<UUID> penalizedStudentIds = jdbcTemplate.queryForList(
                "SELECT student_id FROM student_restrictions WHERE source_event_id = :eventId",
                new MapSqlParameterSource("eventId", event.getId()),
                UUID.class
        );
        assertThat(penalizedStudentIds).containsExactlyInAnyOrder(
                absent.userId(),
                rejectedEvidence.userId(),
                cancelledThenReregistered.userId()
        );
    }

    @Test
    @DisplayName("3. Sự kiện CANCELLED và DRAFT quá hạn tuyệt đối không xử lý No-show")
    void cancelledAndDraftEventsAreNeverProcessed() {
        Instant closeAt = Instant.now().minus(400, ChronoUnit.DAYS);
        Event cancelledEvent = createEvent(EventStatus.CANCELLED, closeAt, null);
        Event draftEvent = createEvent(EventStatus.DRAFT, closeAt, null);

        StudentIdentity sv1 = createStudentIdentity("q14_ce");
        StudentIdentity sv2 = createStudentIdentity("q14_de");
        insertRegistration(cancelledEvent.getId(), sv1.userId(), RegistrationStatus.REGISTERED, closeAt.minus(2, ChronoUnit.DAYS));
        insertRegistration(draftEvent.getId(), sv2.userId(), RegistrationStatus.REGISTERED, closeAt.minus(2, ChronoUnit.DAYS));

        noShowRestrictionService.runOnce();
        assertThat(noShowRestrictionService.processEvent(cancelledEvent.getId()).processed()).isFalse();
        assertThat(noShowRestrictionService.processEvent(draftEvent.getId()).processed()).isFalse();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM student_restrictions WHERE source_event_id IN (:ids)",
                new MapSqlParameterSource("ids", List.of(cancelledEvent.getId(), draftEvent.getId())),
                Integer.class
        )).isZero();
    }

    @Test
    @DisplayName("4. Idempotency và đồng thời: 4 luồng chạy song song + chạy lại chỉ sinh đúng 1 restriction, 1 outbox và 1 audit")
    void idempotentAndConcurrentExecutionProducesSingleRestrictionAndOutbox() throws Exception {
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);
        Event event = createEvent(EventStatus.PUBLISHED, closeAt, null);
        StudentIdentity absent = createStudentIdentity("q14_conc");
        insertRegistration(event.getId(), absent.userId(), RegistrationStatus.REGISTERED, closeAt.minus(2, ChronoUnit.DAYS));

        int threads = 4;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<EventRunResult>> futures = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return noShowRestrictionService.processEvent(event.getId());
                }));
            }
            ready.await();
            start.countDown();

            int processedCount = 0;
            for (Future<EventRunResult> f : futures) {
                if (f.get().processed()) {
                    processedCount++;
                }
            }
            assertThat(processedCount).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }

        // Chạy lại lần nữa là no-op hoàn toàn
        assertThat(noShowRestrictionService.processEvent(event.getId()).processed()).isFalse();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM student_restrictions WHERE source_event_id = :eventId AND student_id = :studentId",
                new MapSqlParameterSource()
                        .addValue("eventId", event.getId(), Types.OTHER)
                        .addValue("studentId", absent.userId(), Types.OTHER),
                Integer.class
        )).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = 'NOTIFY_NO_SHOW_RESTRICTED' AND payload->>'eventId' = :eventId",
                new MapSqlParameterSource("eventId", event.getId().toString()),
                Integer.class
        )).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'NO_SHOW_APPLY' AND details->>'eventId' = :eventId",
                new MapSqlParameterSource("eventId", event.getId().toString()),
                Integer.class
        )).isEqualTo(1);
    }

    @Test
    @DisplayName("5. Ban chồng nhau lấy MAX(current_active_banned_until, now + 7d); bỏ qua ban đã gỡ/hết hạn")
    void overlappingBansTakeMaxOfActiveAndSevenDays() {
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);
        Event prevSource = createEvent(EventStatus.PUBLISHED, closeAt.minus(5, ChronoUnit.DAYS), null);
        Event targetEvent = createEvent(EventStatus.PUBLISHED, closeAt, null);

        StudentIdentity svShorter = createStudentIdentity("q14_short");
        StudentIdentity svLonger = createStudentIdentity("q14_long");
        StudentIdentity svLiftedLonger = createStudentIdentity("q14_liftl");

        for (StudentIdentity sv : List.of(svShorter, svLonger, svLiftedLonger)) {
            insertRegistration(targetEvent.getId(), sv.userId(), RegistrationStatus.REGISTERED, closeAt.minus(2, ChronoUnit.DAYS));
        }

        Instant now = Instant.now();
        Instant threeDaysLater = now.plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        Instant tenDaysLater = now.plus(10, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        Instant liftedTwelveDaysLater = now.plus(12, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);

        jdbcTemplate.update("""
                INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until)
                VALUES (:id1, :s1, :ev, :b1), (:id2, :s2, :ev, :b2)
                """,
                new MapSqlParameterSource()
                        .addValue("id1", UUID.randomUUID(), Types.OTHER)
                        .addValue("s1", svShorter.userId(), Types.OTHER)
                        .addValue("b1", Timestamp.from(threeDaysLater), Types.TIMESTAMP)
                        .addValue("id2", UUID.randomUUID(), Types.OTHER)
                        .addValue("s2", svLonger.userId(), Types.OTHER)
                        .addValue("b2", Timestamp.from(tenDaysLater), Types.TIMESTAMP)
                        .addValue("ev", prevSource.getId(), Types.OTHER)
        );
        jdbcTemplate.update("""
                INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until, lifted_by, lifted_reason, lifted_at)
                VALUES (:id, :s, :ev, :b, :owner, 'Đã gỡ trước đó', :liftedAt)
                """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID(), Types.OTHER)
                        .addValue("s", svLiftedLonger.userId(), Types.OTHER)
                        .addValue("ev", prevSource.getId(), Types.OTHER)
                        .addValue("b", Timestamp.from(liftedTwelveDaysLater), Types.TIMESTAMP)
                        .addValue("owner", owner1Id, Types.OTHER)
                        .addValue("liftedAt", Timestamp.from(now.minus(1, ChronoUnit.HOURS)), Types.TIMESTAMP)
        );

        noShowRestrictionService.processEvent(targetEvent.getId());

        Instant newBanShort = jdbcTemplate.queryForObject(
                "SELECT banned_until FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", targetEvent.getId()).addValue("s", svShorter.userId()),
                Timestamp.class
        ).toInstant();
        Instant newBanLong = jdbcTemplate.queryForObject(
                "SELECT banned_until FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", targetEvent.getId()).addValue("s", svLonger.userId()),
                Timestamp.class
        ).toInstant();
        Instant newBanLiftedPrev = jdbcTemplate.queryForObject(
                "SELECT banned_until FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", targetEvent.getId()).addValue("s", svLiftedLonger.userId()),
                Timestamp.class
        ).toInstant();

        assertThat(newBanShort).isAfter(now.plus(6, ChronoUnit.DAYS).plus(23, ChronoUnit.HOURS));
        assertThat(newBanLong).isEqualTo(tenDaysLater);
        assertThat(newBanLiftedPrev).isBefore(now.plus(8, ChronoUnit.DAYS));
    }

    @Test
    @DisplayName("6. End-to-end 403 STUDENT_PENALIZED, OutboxPoller -> NOTIFY_NO_SHOW_RESTRICTED & POST /restrictions/{id}/lift")
    void penalizedBlocksRegistrationDeliversNotificationAndOwnerCanLift() throws Exception {
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);
        Event sourceEvent = createEvent(EventStatus.PUBLISHED, closeAt, null);
        Event openEvent = createFutureOpenEvent();
        StudentIdentity student = createStudentIdentity("q14_e2e");
        insertRegistration(sourceEvent.getId(), student.userId(), RegistrationStatus.REGISTERED, closeAt.minus(2, ChronoUnit.DAYS));

        noShowRestrictionService.processEvent(sourceEvent.getId());

        UUID restrictionId = jdbcTemplate.queryForObject(
                "SELECT id FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", sourceEvent.getId()).addValue("s", student.userId()),
                UUID.class
        );

        // Chặn đăng ký mới bằng 403 STUDENT_PENALIZED kèm details
        mockMvc.perform(post("/api/v1/events/" + openEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"))
                .andExpect(jsonPath("$.details.restrictionId").value(restrictionId.toString()))
                .andExpect(jsonPath("$.details.sourceEventId").value(sourceEvent.getId().toString()))
                .andExpect(jsonPath("$.details.bannedUntil").isNotEmpty());

        // OutboxPoller gửi thông báo in-app NOTIFY_NO_SHOW_RESTRICTED
        outboxPoller.pollOnce();
        MvcResult notifRes = mockMvc.perform(get("/api/v1/me/notifications")
                        .header("Authorization", "Bearer " + student.token()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode notifRoot = objectMapper.readTree(notifRes.getResponse().getContentAsString());
        JsonNode noShowNotif = notifRoot.path("content").get(0);
        assertThat(noShowNotif.path("type").asText()).isEqualTo("NOTIFY_NO_SHOW_RESTRICTED");
        assertThat(noShowNotif.path("payload").path("eventId").asText()).isEqualTo(sourceEvent.getId().toString());
        assertThat(noShowNotif.path("payload").path("restrictionId").asText()).isEqualTo(restrictionId.toString());
        assertThat(noShowNotif.path("payload").path("restrictionDays").asInt()).isEqualTo(7);

        // Kiểm tra phân quyền & validation trên POST /api/v1/restrictions/{id}/lift
        String validBody = objectMapper.writeValueAsString(Map.of("reason", "Sinh viên đã nộp bổ sung minh chứng hợp lệ"));
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isUnauthorized());
        for (String nonOwnerToken : List.of(student.token(), cvht1Token, adminToken)) {
            mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                            .header("Authorization", "Bearer " + nonOwnerToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validBody))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        // EVENT_OWNER khác sở hữu -> 403 FORBIDDEN (kiểm trước validation lý do)
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner2Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", ""))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Unknown ID -> 404 NOT_FOUND
        mockMvc.perform(post("/api/v1/restrictions/" + UUID.randomUUID() + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        // Lý do trống -> 400 VALIDATION_FAILED
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "   "))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());

        // Chính chủ EVENT_OWNER gỡ -> 200 LIFTED -> SV đăng ký được ngay
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(restrictionId.toString()))
                .andExpect(jsonPath("$.status").value("LIFTED"))
                .andExpect(jsonPath("$.liftedBy").value(owner1Id.toString()))
                .andExpect(jsonPath("$.liftedReason").value("Sinh viên đã nộp bổ sung minh chứng hợp lệ"))
                .andExpect(jsonPath("$.liftedAt").isNotEmpty());

        // Gỡ lặp lại -> 409 VERSION_CONFLICT
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.details.status").value("LIFTED"));

        // Sinh viên đăng ký lại thành công 201 Created
        mockMvc.perform(post("/api/v1/events/" + openEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + student.token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        // Chế tài đã hết hạn -> 409 VERSION_CONFLICT status=EXPIRED
        UUID expiredRestrictionId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until)
                VALUES (:id, :s, :ev, :bannedUntil)
                """,
                new MapSqlParameterSource()
                        .addValue("id", expiredRestrictionId, Types.OTHER)
                        .addValue("s", student.userId(), Types.OTHER)
                        .addValue("ev", sourceEvent.getId(), Types.OTHER)
                        .addValue("bannedUntil", Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES)), Types.TIMESTAMP)
        );
        mockMvc.perform(post("/api/v1/restrictions/" + expiredRestrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.details.status").value("EXPIRED"));
    }

    @Test
    @DisplayName("7. Liên thông QE-59/QE-60: job mở khóa NO_SHOW_WAIVER, tạm dừng khi nộp và CVHT duyệt R1 tự gỡ chế tài")
    void interopsWithNoShowWaiverAndCvhtRound1Approval() throws Exception {
        ensureCvhtAssignmentForClass1();
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS);
        Event sourceEvent = createEvent(EventStatus.PUBLISHED, closeAt, null);
        Event futureEvent = createFutureOpenEvent();

        StudentIdentity svWaiver = createStudentIdentity("q14_waiv");
        StudentIdentity svCvht = createStudentIdentity("q14_cvht");
        insertRegistration(sourceEvent.getId(), svWaiver.userId(), RegistrationStatus.REGISTERED, closeAt.minus(2, ChronoUnit.DAYS));
        insertRegistration(sourceEvent.getId(), svCvht.userId(), RegistrationStatus.REGISTERED, closeAt.minus(2, ChronoUnit.DAYS));

        noShowRestrictionService.processEvent(sourceEvent.getId());

        // 1. SV nộp NO_SHOW_WAIVER thành công (nhờ events.noshow_processed_at đã được gán) -> chế tài tạm dừng -> SV đăng ký được
        mockMvc.perform(post("/api/v1/events/" + sourceEvent.getId() + "/appeals")
                        .header("Authorization", "Bearer " + svWaiver.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "NO_SHOW_WAIVER",
                                "reason", "Em bị ốm đột xuất có giấy khám bệnh xin miễn phạt."
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assignedRole").value("EVENT_OWNER"));

        mockMvc.perform(post("/api/v1/events/" + futureEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svWaiver.token()))
                .andExpect(status().isCreated());

        // 2. SV nộp ATTENDANCE_MISSING Vòng 1 -> CVHT duyệt ACCEPTED -> tự động gỡ restriction; Owner gọi /lift sau đó trả 409
        MvcResult appealRes = mockMvc.perform(post("/api/v1/events/" + sourceEvent.getId() + "/appeals")
                        .header("Authorization", "Bearer " + svCvht.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "ATTENDANCE_MISSING",
                                "reason", "Em có tham gia đầy đủ nhưng quét QR bị lỗi mạng."
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String appealId = objectMapper.readTree(appealRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/api/v1/advisor/appeals/" + appealId + "/decide")
                        .header("Authorization", "Bearer " + cvht1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "ACCEPTED",
                                "note", "Đã đối chiếu danh sách lớp xác nhận có mặt."
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        UUID cvhtRestrictionId = jdbcTemplate.queryForObject(
                "SELECT id FROM student_restrictions WHERE source_event_id = :ev AND student_id = :s",
                new MapSqlParameterSource().addValue("ev", sourceEvent.getId()).addValue("s", svCvht.userId()),
                UUID.class
        );
        mockMvc.perform(post("/api/v1/restrictions/" + cvhtRestrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Thử gỡ sau khi CVHT đã duyệt"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.details.status").value("LIFTED"));

        mockMvc.perform(post("/api/v1/events/" + futureEvent.getId() + "/registrations")
                        .header("Authorization", "Bearer " + svCvht.token()))
                .andExpect(status().isCreated());
    }
}
