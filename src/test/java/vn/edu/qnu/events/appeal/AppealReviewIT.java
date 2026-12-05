package vn.edu.qnu.events.appeal;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import vn.edu.qnu.events.attendance.Attendance;
import vn.edu.qnu.events.attendance.AttendanceRepository;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** QE-158 / QE-160: hàng chờ và ra quyết định khiếu nại của CVHT và EVENT_OWNER (A-REV-13..A-REV-17). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AppealReviewIT {

    private static final String REASON = "Em có tham gia nhưng quét QR bị lỗi mạng.";

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthService authService;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private OrgClassRepository orgClassRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private RegistrationRepository registrationRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private String student1Token;
    private String ownerToken;
    private String cvhtToken;
    private UUID student1Id;
    private UUID student3Id;
    private UUID ownerId;
    private UUID cvhtId;
    private UUID class1Id;
    private UUID class2Id;
    private final List<UUID> createdAssignments = new ArrayList<>();

    @BeforeEach
    void setUp() {
        cleanUp();
        student1Token = login("sv001");
        ownerToken = login("owner01");
        cvhtToken = login("cvht01");
        student1Id = userId("sv001");
        student3Id = userId("sv003");
        ownerId = userId("owner01");
        cvhtId = userId("cvht01");
        class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        class2Id = orgClassRepository.findByCode("K49CNTT2").orElseThrow().getId();
        assignCvht(class1Id, null);
    }

    @AfterEach
    void tearDown() {
        cleanUp();
        for (UUID id : createdAssignments) {
            jdbcTemplate.update("DELETE FROM advisor_class_assignment WHERE id = ?", id);
        }
        createdAssignments.clear();
    }

    private void cleanUp() {
        jdbcTemplate.update("DELETE FROM outbox_events WHERE event_type = 'NOTIFY_APPEAL_DECIDED'");
        jdbcTemplate.update("DELETE FROM notifications WHERE type = 'NOTIFY_APPEAL_DECIDED'");
        jdbcTemplate.update("DELETE FROM student_restrictions");
        jdbcTemplate.update("DELETE FROM appeals WHERE parent_appeal_id IS NOT NULL");
        jdbcTemplate.update("DELETE FROM appeals");
        jdbcTemplate.update("DELETE FROM attendance_evidences");
        attendanceRepository.deleteAll();
        registrationRepository.deleteAll();
    }

    // ------------------------------------------------------------------ fixtures

    private String login(String loginId) {
        return authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
    }

    private UUID userId(String loginId) {
        return appUserRepository.findByLoginId(loginId).orElseThrow().getId();
    }

    /** Phân công cvht01 cho lớp nếu chưa có phân công đang hiệu lực; chỉ xóa các dòng do test tạo. */
    private void assignCvht(UUID classId, Instant revokedAt) {
        Integer active = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM advisor_class_assignment
                WHERE user_id = ? AND class_id = ? AND revoked_at IS NULL
                """, Integer.class, cvhtId, classId);
        if (revokedAt == null && active != null && active > 0) {
            return;
        }
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by, revoked_at)
                VALUES (?, ?, ?, ?, ?)
                """, id, cvhtId, classId, ownerId, revokedAt != null ? Timestamp.from(revokedAt) : null);
        createdAssignments.add(id);
    }

    private Event closedEvent(UUID eventOwnerId, AttendanceMethod method) {
        Instant closeAt = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(UUID.randomUUID(), eventOwnerId, "Sự kiện xét khiếu nại " + UUID.randomUUID(),
                "Mô tả", "Hội trường A", startAt, endAt, startAt.minus(2, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES), closeAt, method,
                10, 3, 100, "Hội thảo khoa học", 10, Set.of(class1Id, class2Id));
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(startAt.minus(3, ChronoUnit.DAYS));
        return eventRepository.saveAndFlush(event);
    }

    private Event closedEvent() {
        return closedEvent(ownerId, AttendanceMethod.DYNAMIC_QR);
    }

    private void register(UUID eventId, UUID studentId, RegistrationStatus status) {
        Instant at = Instant.now().minus(5, ChronoUnit.DAYS);
        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), eventId, studentId, status, at, at));
    }

    private UUID attendance(UUID eventId, UUID studentId, String status) {
        return attendanceRepository.saveAndFlush(new Attendance(UUID.randomUUID(), eventId, studentId, "EVIDENCE",
                status, Instant.now().minus(1, ChronoUnit.DAYS))).getId();
    }

    private UUID appeal(UUID eventId, UUID studentId, int round, String assignedRole, String category,
                        UUID attendanceId, UUID parentId, Instant createdAtRaw) {
        Instant createdAt = createdAtRaw.truncatedTo(ChronoUnit.MICROS);
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO appeals (id, event_id, student_id, attendance_id, round, assigned_role, parent_appeal_id,
                    category, status, reason, t0_anchor_at, deadline_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?)
                """, id, eventId, studentId, attendanceId, round, assignedRole, parentId, category, REASON,
                Timestamp.from(createdAt.minus(1, ChronoUnit.DAYS)),
                Timestamp.from(createdAt.plus(4, ChronoUnit.DAYS)),
                Timestamp.from(createdAt));
        return id;
    }

    private UUID cvhtAppeal(UUID eventId, UUID studentId, String category, UUID attendanceId) {
        return appeal(eventId, studentId, 1, "CVHT", category, attendanceId, null,
                Instant.now().minus(1, ChronoUnit.HOURS));
    }

    private UUID restriction(UUID studentId, UUID eventId, Instant bannedUntilRaw, UUID pausedBy) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until, paused_by_appeal_id)
                VALUES (?, ?, ?, ?, ?)
                """, id, studentId, eventId, Timestamp.from(bannedUntilRaw.truncatedTo(ChronoUnit.MICROS)), pausedBy);
        return id;
    }

    private Map<String, Object> restrictionRow(UUID id) {
        return jdbcTemplate.queryForMap("SELECT * FROM student_restrictions WHERE id = ?", id);
    }

    private Map<String, Object> appealRow(UUID id) {
        return jdbcTemplate.queryForMap("SELECT * FROM appeals WHERE id = ?", id);
    }

    private List<Map<String, Object>> notifications(UUID appealId) {
        return jdbcTemplate.queryForList("""
                SELECT payload->>'userId' AS user_id, payload->>'decision' AS decision
                FROM outbox_events
                WHERE event_type = 'NOTIFY_APPEAL_DECIDED' AND payload->>'appealId' = ?
                ORDER BY created_at, id
                """, appealId.toString());
    }

    private List<Map<String, Object>> audits(String action, String targetId) {
        return jdbcTemplate.queryForList("""
                SELECT actor_id, actor_role, details FROM audit_logs WHERE action = ? AND target_id = ?
                """, action, targetId);
    }

    private ResultActions decide(String path, String token, UUID appealId, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/" + path + "/appeals/" + appealId + "/decide")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions advisorDecide(UUID appealId, String body) throws Exception {
        return decide("advisor", cvhtToken, appealId, body);
    }

    private ResultActions ownerDecide(UUID appealId, String body) throws Exception {
        return decide("owner", ownerToken, appealId, body);
    }

    private static String decision(String decision, String note) {
        return "{\"decision\":\"" + decision + "\"" + (note != null ? ",\"note\":\"" + note + "\"" : "") + "}";
    }

    // ------------------------------------------------------------------ Hàng chờ

    @Test
    @DisplayName("1. CVHT chỉ thấy đơn gán CVHT của lớp đang phụ trách, kèm thông tin SV, theo thứ tự nộp")
    void advisorQueueScopedToAssignedClasses() throws Exception {
        Event event = closedEvent();
        Event event2 = closedEvent();
        UUID older = appeal(event.getId(), student1Id, 1, "CVHT", "ATTENDANCE_MISSING", null, null,
                Instant.now().minus(2, ChronoUnit.HOURS));
        UUID newer = appeal(event2.getId(), student1Id, 1, "CVHT", "OTHER", null, null,
                Instant.now().minus(1, ChronoUnit.HOURS));
        appeal(event.getId(), student3Id, 1, "CVHT", "ATTENDANCE_MISSING", null, null, Instant.now()); // lớp 2
        appeal(event.getId(), userId("sv002"), 1, "EVENT_OWNER", "NO_SHOW_WAIVER", null, null, Instant.now());
        assignCvht(class2Id, Instant.now().minus(1, ChronoUnit.DAYS)); // phân công lớp 2 đã thu hồi

        mockMvc.perform(get("/api/v1/advisor/appeals").header("Authorization", "Bearer " + cvhtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].id").value(older.toString()))
                .andExpect(jsonPath("$.content[0].student.studentCode").value("4901040001"))
                .andExpect(jsonPath("$.content[0].student.fullName").value("Trần Sinh Viên 1"))
                .andExpect(jsonPath("$.content[1].id").value(newer.toString()));

        mockMvc.perform(get("/api/v1/advisor/appeals").param("eventId", event2.getId().toString())
                        .header("Authorization", "Bearer " + cvhtToken))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(newer.toString()));

        mockMvc.perform(get("/api/v1/advisor/appeals").param("status", "ACCEPTED")
                        .header("Authorization", "Bearer " + cvhtToken))
                .andExpect(jsonPath("$.totalElements").value(0));

        mockMvc.perform(get("/api/v1/advisor/appeals").param("status", "WRONG")
                        .header("Authorization", "Bearer " + cvhtToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("2. Owner chỉ thấy đơn gán EVENT_OWNER thuộc sự kiện của mình")
    void ownerQueueScopedToOwnedEvents() throws Exception {
        Event own = closedEvent();
        Event other = closedEvent(cvhtId, AttendanceMethod.DYNAMIC_QR);
        UUID waiver = appeal(own.getId(), student1Id, 1, "EVENT_OWNER", "NO_SHOW_WAIVER", null, null,
                Instant.now().minus(1, ChronoUnit.HOURS));
        appeal(own.getId(), userId("sv002"), 1, "CVHT", "ATTENDANCE_MISSING", null, null, Instant.now());
        appeal(other.getId(), student1Id, 1, "EVENT_OWNER", "NO_SHOW_WAIVER", null, null, Instant.now());

        mockMvc.perform(get("/api/v1/owner/appeals").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(waiver.toString()))
                .andExpect(jsonPath("$.content[0].student.studentCode").value("4901040001"));
    }

    // ------------------------------------------------------------------ CVHT quyết định

    @Test
    @DisplayName("3. CVHT ACCEPTED đơn không có attendance -> tạo attendance ACCEPTED theo phương thức sự kiện, gỡ chế tài, báo SV + Owner, audit")
    void advisorAcceptWithoutAttendanceCreatesAcceptedAttendance() throws Exception {
        Event event = closedEvent(ownerId, AttendanceMethod.GPS);
        register(event.getId(), student1Id, RegistrationStatus.NO_SHOW);
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "ATTENDANCE_MISSING", null);
        UUID restrictionId = restriction(student1Id, event.getId(), Instant.now().plus(7, ChronoUnit.DAYS), appealId);

        advisorDecide(appealId, decision("ACCEPTED", null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.decidedRole").value("CVHT"))
                .andExpect(jsonPath("$.decidedAt").exists())
                .andExpect(jsonPath("$.decisionNote").doesNotExist())
                .andExpect(jsonPath("$.canEscalate").value(false))
                .andExpect(jsonPath("$.student.studentCode").value("4901040001"));

        Map<String, Object> appeal = appealRow(appealId);
        assertThat(appeal.get("decided_by")).isEqualTo(cvhtId);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, method, status, recorded_at FROM attendances WHERE event_id = ? AND student_id = ?",
                event.getId(), student1Id);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("status")).isEqualTo("ACCEPTED");
        assertThat(rows.get(0).get("method")).isEqualTo("GPS");
        assertThat(rows.get(0).get("recorded_at")).isEqualTo(appeal.get("decided_at"));

        Map<String, Object> restriction = restrictionRow(restrictionId);
        assertThat(restriction.get("lifted_at")).isEqualTo(appeal.get("decided_at"));
        assertThat(restriction.get("lifted_by")).isEqualTo(cvhtId);
        assertThat(restriction.get("lifted_reason")).isEqualTo("APPEAL_ACCEPTED:" + appealId);

        List<Map<String, Object>> notes = notifications(appealId);
        assertThat(notes).extracting(n -> n.get("user_id"))
                .containsExactlyInAnyOrder(student1Id.toString(), ownerId.toString());
        assertThat(notes).extracting(n -> n.get("decision")).containsOnly("ACCEPTED");

        assertThat(audits("APPEAL_DECIDED", appealId.toString())).singleElement()
                .satisfies(a -> {
                    assertThat(a.get("actor_id")).isEqualTo(cvhtId);
                    assertThat(a.get("actor_role")).isEqualTo("CVHT");
                    assertThat(a.get("details").toString()).contains("\"restrictionsLifted\": 1");
                });
        UUID attendanceId = (UUID) rows.get(0).get("id");
        assertThat(audits("ATTENDANCE_ACCEPTED_BY_APPEAL", attendanceId.toString())).singleElement()
                .satisfies(a -> assertThat(a.get("details").toString()).contains("\"before\": {}")
                        .contains("\"appealId\": \"" + appealId + "\""));
    }

    @Test
    @DisplayName("4. CVHT ACCEPTED đơn EVIDENCE_REJECTED -> cập nhật đúng attendance của đơn, không tạo dòng mới")
    void advisorAcceptUpdatesLinkedAttendance() throws Exception {
        Event event = closedEvent();
        register(event.getId(), student1Id, RegistrationStatus.REGISTERED);
        UUID attendanceId = attendance(event.getId(), student1Id, "REJECTED");
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "EVIDENCE_REJECTED", attendanceId);

        advisorDecide(appealId, decision("ACCEPTED", "  Minh chứng hợp lệ  "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decisionNote").value("Minh chứng hợp lệ"));

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, method, status FROM attendances WHERE event_id = ? AND student_id = ?",
                event.getId(), student1Id);
        assertThat(rows).singleElement().satisfies(r -> {
            assertThat(r.get("id")).isEqualTo(attendanceId);
            assertThat(r.get("status")).isEqualTo("ACCEPTED");
            assertThat(r.get("method")).isEqualTo("EVIDENCE");
        });
        assertThat(audits("ATTENDANCE_ACCEPTED_BY_APPEAL", attendanceId.toString())).singleElement()
                .satisfies(a -> assertThat(a.get("details").toString()).contains("\"before\": {\"status\": \"REJECTED\"}"));
    }

    @Test
    @DisplayName("5. CVHT REJECTED -> bỏ tạm dừng, cộng khoảng đã tạm dừng vào banned_until, chỉ báo SV; SV escalate thì tạm dừng lại")
    void advisorRejectResumesRestrictionWithFreezeAndAllowsEscalation() throws Exception {
        Event event = closedEvent();
        register(event.getId(), student1Id, RegistrationStatus.NO_SHOW);
        Instant createdAt = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        UUID appealId = appeal(event.getId(), student1Id, 1, "CVHT", "ATTENDANCE_MISSING", null, null, createdAt);
        Instant bannedUntil = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        UUID restrictionId = restriction(student1Id, event.getId(), bannedUntil, appealId);

        advisorDecide(appealId, decision("REJECTED", "Không có tên trong danh sách"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.decisionNote").value("Không có tên trong danh sách"))
                .andExpect(jsonPath("$.canEscalate").value(true));

        Instant decidedAt = ((Timestamp) appealRow(appealId).get("decided_at")).toInstant();
        Map<String, Object> restriction = restrictionRow(restrictionId);
        assertThat(restriction.get("paused_by_appeal_id")).isNull();
        assertThat(restriction.get("lifted_at")).isNull();
        assertThat(((Timestamp) restriction.get("banned_until")).toInstant())
                .isEqualTo(bannedUntil.plus(Duration.between(createdAt, decidedAt)));

        assertThat(notifications(appealId)).extracting(n -> n.get("user_id"))
                .containsExactly(student1Id.toString());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attendances WHERE event_id = ? AND student_id = ?",
                Integer.class, event.getId(), student1Id)).isZero();

        String json = mockMvc.perform(post("/api/v1/appeals/" + appealId + "/escalate")
                        .header("Authorization", "Bearer " + student1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID round2Id = UUID.fromString(JsonPath.read(json, "$.id"));
        assertThat(restrictionRow(restrictionId).get("paused_by_appeal_id")).isEqualTo(round2Id);
    }

    @Test
    @DisplayName("6. Quyết định khác cho đơn đã xử lý -> 409 VERSION_CONFLICT, không đổi dữ liệu (A-REV-17)")
    void decidingTwiceConflicts() throws Exception {
        Event event = closedEvent();
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "OTHER", null);
        advisorDecide(appealId, decision("REJECTED", "Không đủ căn cứ")).andExpect(status().isOk());

        advisorDecide(appealId, decision("ACCEPTED", null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        assertThat(appealRow(appealId).get("status")).isEqualTo("REJECTED");
        assertThat(notifications(appealId)).hasSize(1);
    }

    @Test
    @DisplayName("7. Đơn ngoài phạm vi -> 404: CVHT với lớp không phụ trách/đơn của Owner, Owner với đơn của CVHT/sự kiện khác")
    void outOfScopeAppealsAreNotFound() throws Exception {
        Event own = closedEvent();
        Event other = closedEvent(cvhtId, AttendanceMethod.DYNAMIC_QR);
        UUID otherClass = cvhtAppeal(own.getId(), student3Id, "OTHER", null);
        UUID ownerRouted = appeal(own.getId(), student1Id, 1, "EVENT_OWNER", "NO_SHOW_WAIVER", null, null,
                Instant.now());
        UUID cvhtRouted = cvhtAppeal(own.getId(), userId("sv002"), "OTHER", null);
        UUID otherEvent = appeal(other.getId(), student1Id, 1, "EVENT_OWNER", "NO_SHOW_WAIVER", null, null,
                Instant.now());

        advisorDecide(otherClass, decision("ACCEPTED", null)).andExpect(status().isNotFound());
        advisorDecide(ownerRouted, decision("ACCEPTED", null)).andExpect(status().isNotFound());
        ownerDecide(cvhtRouted, decision("ACCEPTED", null)).andExpect(status().isNotFound());
        ownerDecide(otherEvent, decision("ACCEPTED", null)).andExpect(status().isNotFound());
        ownerDecide(UUID.randomUUID(), decision("ACCEPTED", null)).andExpect(status().isNotFound());

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM appeals WHERE status <> 'PENDING'",
                Integer.class)).isZero();
    }

    @Test
    @DisplayName("8. Validation: decision sai, REJECTED thiếu note, note > 2000 -> 400 VALIDATION_FAILED")
    void decideValidation() throws Exception {
        Event event = closedEvent();
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "OTHER", null);

        advisorDecide(appealId, decision("MAYBE", "x"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.field").value("decision"));
        advisorDecide(appealId, decision("REJECTED", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.field").value("note"));
        advisorDecide(appealId, decision("REJECTED", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.field").value("note"));
        advisorDecide(appealId, decision("ACCEPTED", "a".repeat(2001)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.field").value("note"));

        assertThat(appealRow(appealId).get("status")).isEqualTo("PENDING");
    }

    // ------------------------------------------------------------------ Owner quyết định

    @Test
    @DisplayName("9. Owner ACCEPTED NO_SHOW_WAIVER -> gỡ chế tài, không tạo attendance, chỉ báo SV")
    void ownerAcceptsNoShowWaiver() throws Exception {
        Event event = closedEvent();
        register(event.getId(), student1Id, RegistrationStatus.NO_SHOW);
        UUID appealId = appeal(event.getId(), student1Id, 1, "EVENT_OWNER", "NO_SHOW_WAIVER", null, null,
                Instant.now().minus(1, ChronoUnit.HOURS));
        UUID restrictionId = restriction(student1Id, event.getId(), Instant.now().plus(7, ChronoUnit.DAYS), appealId);

        ownerDecide(appealId, decision("ACCEPTED", null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.decidedRole").value("EVENT_OWNER"));

        assertThat(restrictionRow(restrictionId).get("lifted_by")).isEqualTo(ownerId);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attendances WHERE event_id = ? AND student_id = ?",
                Integer.class, event.getId(), student1Id)).isZero();
        assertThat(notifications(appealId)).extracting(n -> n.get("user_id"))
                .containsExactly(student1Id.toString());
        assertThat(audits("APPEAL_DECIDED", appealId.toString())).singleElement()
                .satisfies(a -> assertThat(a.get("actor_role")).isEqualTo("EVENT_OWNER"));
    }

    @Test
    @DisplayName("10. Owner REJECTED Vòng 2 -> bỏ tạm dừng theo đơn Vòng 2 và cộng thời gian tạm dừng; không escalate tiếp")
    void ownerRejectsRound2() throws Exception {
        Event event = closedEvent();
        UUID round1 = appeal(event.getId(), student1Id, 1, "CVHT", "ATTENDANCE_MISSING", null, null,
                Instant.now().minus(3, ChronoUnit.DAYS));
        jdbcTemplate.update("""
                UPDATE appeals SET status = 'REJECTED', decided_role = 'CVHT', decided_by = ?, decided_at = ?,
                    decision_note = 'Không đủ căn cứ' WHERE id = ?
                """, cvhtId, Timestamp.from(Instant.now().minus(2, ChronoUnit.DAYS)), round1);
        Instant round2CreatedAt = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        UUID round2 = appeal(event.getId(), student1Id, 2, "EVENT_OWNER", "ATTENDANCE_MISSING", null, round1,
                round2CreatedAt);
        Instant bannedUntil = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        UUID restrictionId = restriction(student1Id, event.getId(), bannedUntil, round2);

        ownerDecide(round2, decision("REJECTED", "Giữ nguyên kết quả"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.round").value(2))
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.canEscalate").value(false));

        Instant decidedAt = ((Timestamp) appealRow(round2).get("decided_at")).toInstant();
        Map<String, Object> restriction = restrictionRow(restrictionId);
        assertThat(restriction.get("paused_by_appeal_id")).isNull();
        assertThat(((Timestamp) restriction.get("banned_until")).toInstant())
                .isEqualTo(bannedUntil.plus(Duration.between(round2CreatedAt, decidedAt)));
    }

    @Test
    @DisplayName("11. Owner ACCEPTED Vòng 2 khi SV đã có attendance ACCEPTED -> không tạo/cập nhật attendance, vẫn gỡ chế tài")
    void ownerAcceptRound2WhenAlreadyAccepted() throws Exception {
        Event event = closedEvent();
        UUID accepted = attendance(event.getId(), student1Id, "ACCEPTED");
        UUID round2 = appeal(event.getId(), student1Id, 2, "EVENT_OWNER", "OTHER", null, null,
                Instant.now().minus(1, ChronoUnit.HOURS));
        UUID restrictionId = restriction(student1Id, event.getId(), Instant.now().plus(7, ChronoUnit.DAYS), round2);

        ownerDecide(round2, decision("ACCEPTED", null)).andExpect(status().isOk());

        assertThat(jdbcTemplate.queryForList("SELECT id FROM attendances WHERE event_id = ? AND student_id = ?",
                UUID.class, event.getId(), student1Id)).containsExactly(accepted);
        assertThat(audits("ATTENDANCE_ACCEPTED_BY_APPEAL", accepted.toString())).isEmpty();
        assertThat(restrictionRow(restrictionId).get("lifted_at")).isNotNull();
    }

    // ------------------------------------------------------------------ QE-160: lặp, audit, phân quyền, đồng thời

    private int count(String sql, Object... args) {
        Integer n = jdbcTemplate.queryForObject(sql, Integer.class, args);
        return n != null ? n : 0;
    }

    private int auditCount(String action, UUID targetId) {
        return count("SELECT COUNT(*) FROM audit_logs WHERE action = ? AND target_id = ?", action, targetId.toString());
    }

    @Test
    @DisplayName("12. Gửi lặp đúng quyết định đã có -> 200 kết quả cũ, không ghi thêm audit/thông báo/attendance (A-REV-17)")
    void repeatingSameDecisionReturnsPreviousResult() throws Exception {
        Event event = closedEvent();
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "ATTENDANCE_MISSING", null);
        advisorDecide(appealId, decision("ACCEPTED", "Đúng có tham gia")).andExpect(status().isOk());
        Object decidedAt = appealRow(appealId).get("decided_at");

        advisorDecide(appealId, decision("ACCEPTED", "Ghi chú khác"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.decisionNote").value("Đúng có tham gia"));

        assertThat(appealRow(appealId).get("decided_at")).isEqualTo(decidedAt);
        assertThat(count("SELECT COUNT(*) FROM attendances WHERE event_id = ? AND student_id = ?",
                event.getId(), student1Id)).isEqualTo(1);
        assertThat(auditCount("APPEAL_DECIDED", appealId)).isEqualTo(1);
        assertThat(notifications(appealId)).hasSize(2);
    }

    @Test
    @DisplayName("13. Audit APPEAL_DECIDED ghi before/after trạng thái đơn và số chế tài bị ảnh hưởng")
    void decisionAuditCarriesBeforeAfter() throws Exception {
        Event event = closedEvent();
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "OTHER", null);
        restriction(student1Id, event.getId(), Instant.now().plus(3, ChronoUnit.DAYS), appealId);

        advisorDecide(appealId, decision("REJECTED", "Không đủ căn cứ")).andExpect(status().isOk());

        Map<String, Object> audit = jdbcTemplate.queryForMap("""
                SELECT actor_role, outcome, details->'before'->>'status' AS before_status,
                       details->'after'->>'status' AS after_status, details->>'restrictionsResumed' AS resumed,
                       details->>'eventId' AS event_id, details->>'round' AS round
                FROM audit_logs WHERE action = 'APPEAL_DECIDED' AND target_id = ?
                """, appealId.toString());
        assertThat(audit.get("actor_role")).isEqualTo("CVHT");
        assertThat(audit.get("outcome")).isEqualTo("SUCCESS");
        assertThat(audit.get("before_status")).isEqualTo("PENDING");
        assertThat(audit.get("after_status")).isEqualTo("REJECTED");
        assertThat(audit.get("resumed")).isEqualTo("1");
        assertThat(audit.get("event_id")).isEqualTo(event.getId().toString());
        assertThat(audit.get("round")).isEqualTo("1");
    }

    @Test
    @DisplayName("14. SYSTEM_ADMIN không phải người xử lý đơn -> 403 trên cả 4 endpoint, đơn giữ PENDING")
    void systemAdminIsForbidden() throws Exception {
        String adminToken = login("admin01");
        Event event = closedEvent();
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "OTHER", null);

        for (String path : List.of("advisor", "owner")) {
            mockMvc.perform(get("/api/v1/" + path + "/appeals").header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            decide(path, adminToken, appealId, decision("ACCEPTED", null))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        assertThat(appealRow(appealId).get("status")).isEqualTo("PENDING");
    }

    /** Chạy đồng thời các request, trả HTTP status theo thứ tự truyền vào. */
    private List<Integer> concurrently(List<Callable<Integer>> calls) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(calls.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> call : calls) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futures) {
                statuses.add(f.get(30, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("15. CVHT ACCEPTED và REJECTED đồng thời cùng đơn -> đúng 1 thắng (200), bên kia 409; dữ liệu khớp bên thắng")
    void concurrentOppositeDecisionsOnlyOneWins() throws Exception {
        Event event = closedEvent();
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "ATTENDANCE_MISSING", null);
        UUID restrictionId = restriction(student1Id, event.getId(), Instant.now().plus(3, ChronoUnit.DAYS), appealId);

        List<Integer> statuses = concurrently(List.of(
                () -> advisorDecide(appealId, decision("ACCEPTED", null)).andReturn().getResponse().getStatus(),
                () -> advisorDecide(appealId, decision("REJECTED", "Không đủ căn cứ")).andReturn().getResponse().getStatus()));

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        String winner = statuses.get(0) == 200 ? "ACCEPTED" : "REJECTED";
        assertThat(appealRow(appealId).get("status")).isEqualTo(winner);
        assertThat(auditCount("APPEAL_DECIDED", appealId)).isEqualTo(1);

        int attendances = count("SELECT COUNT(*) FROM attendances WHERE event_id = ? AND student_id = ? AND status = 'ACCEPTED'",
                event.getId(), student1Id);
        Map<String, Object> restriction = restrictionRow(restrictionId);
        if ("ACCEPTED".equals(winner)) {
            assertThat(attendances).isEqualTo(1);
            assertThat(restriction.get("lifted_at")).isNotNull();
            assertThat(notifications(appealId)).hasSize(2);
        } else {
            assertThat(attendances).isZero();
            assertThat(restriction.get("lifted_at")).isNull();
            assertThat(restriction.get("paused_by_appeal_id")).isNull();
            assertThat(notifications(appealId)).hasSize(1);
        }
    }

    @Test
    @DisplayName("16. Cùng ACCEPTED gửi đồng thời 4 lần -> tất cả 200, chỉ 1 attendance, 1 audit, 1 lượt thông báo")
    void concurrentSameDecisionAppliedOnce() throws Exception {
        Event event = closedEvent();
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "ATTENDANCE_MISSING", null);
        UUID restrictionId = restriction(student1Id, event.getId(), Instant.now().plus(3, ChronoUnit.DAYS), appealId);

        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            calls.add(() -> advisorDecide(appealId, decision("ACCEPTED", null)).andReturn().getResponse().getStatus());
        }
        assertThat(concurrently(calls)).containsOnly(200);

        assertThat(count("SELECT COUNT(*) FROM attendances WHERE event_id = ? AND student_id = ?",
                event.getId(), student1Id)).isEqualTo(1);
        assertThat(auditCount("APPEAL_DECIDED", appealId)).isEqualTo(1);
        assertThat(notifications(appealId)).hasSize(2);
        assertThat(restrictionRow(restrictionId).get("lifted_by")).isEqualTo(cvhtId);
    }

    @Test
    @DisplayName("17. CVHT quyết định và SV escalate đồng thời không làm chế tài kẹt ở trạng thái tạm dừng sai")
    void decideAndEscalateDoNotInterleave() throws Exception {
        Event event = closedEvent();
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "ATTENDANCE_MISSING", null);
        UUID restrictionId = restriction(student1Id, event.getId(), Instant.now().plus(3, ChronoUnit.DAYS), appealId);

        List<Integer> statuses = concurrently(List.of(
                () -> advisorDecide(appealId, decision("REJECTED", "Không đủ căn cứ")).andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(post("/api/v1/appeals/" + appealId + "/escalate")
                                .header("Authorization", "Bearer " + student1Token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"" + REASON + "\"}"))
                        .andReturn().getResponse().getStatus()));

        assertThat(statuses.get(0)).isEqualTo(200);
        UUID round2 = jdbcTemplate.query("SELECT id FROM appeals WHERE parent_appeal_id = ?",
                (rs, n) -> rs.getObject("id", UUID.class), appealId).stream().findFirst().orElse(null);
        Object pausedBy = restrictionRow(restrictionId).get("paused_by_appeal_id");
        if (statuses.get(1) == 201) {
            // Escalate chạy sau quyết định: chế tài tạm dừng theo đơn Vòng 2.
            assertThat(round2).isNotNull();
            assertThat(pausedBy).isEqualTo(round2);
        } else {
            // Escalate chạy trước khi có quyết định: bị từ chối, chế tài đã bỏ tạm dừng.
            assertThat(statuses.get(1)).isEqualTo(409);
            assertThat(round2).isNull();
            assertThat(pausedBy).isNull();
        }
    }

    // ------------------------------------------------------------------ evidenceId & tóm tắt Vòng 1 (QE-158 / QE-159)

    private UUID evidenceRow(UUID attendanceId, UUID eventId, UUID studentId, Instant createdAt,
                             String rejectionReason, boolean deleted) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO attendance_evidences (id, attendance_id, event_id, student_id, submitted_by, storage_key,
                    mime_type, file_size_bytes, reviewed_at, rejection_reason, deleted_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'image/png', 1024, ?, ?, ?, ?)
                """, id, attendanceId, eventId, studentId, studentId, id + ".png",
                rejectionReason != null ? Timestamp.from(createdAt.plus(1, ChronoUnit.MINUTES)) : null,
                rejectionReason, deleted ? Timestamp.from(Instant.now()) : null, Timestamp.from(createdAt));
        return id;
    }

    @Test
    @DisplayName("18. evidenceId: đơn có attendanceId -> minh chứng mới nhất của đúng bản ghi đó; bỏ qua bản đã xóa và SUPERSEDED")
    void evidenceIdFollowsAppealAttendance() throws Exception {
        Event event = closedEvent();
        Instant base = Instant.now().minus(1, ChronoUnit.DAYS);
        UUID attA = attendance(event.getId(), student1Id, "REJECTED");
        UUID attB = attendance(event.getId(), student1Id, "REJECTED");
        evidenceRow(attA, event.getId(), student1Id, base, "Ảnh mờ", false);
        UUID expected = evidenceRow(attA, event.getId(), student1Id, base.plus(1, ChronoUnit.HOURS), "Ảnh mờ", false);
        evidenceRow(attA, event.getId(), student1Id, base.plus(2, ChronoUnit.HOURS), "Ảnh mờ", true);
        evidenceRow(attA, event.getId(), student1Id, base.plus(3, ChronoUnit.HOURS), "SUPERSEDED_BY_ACCEPTED", false);
        evidenceRow(attB, event.getId(), student1Id, base.plus(4, ChronoUnit.HOURS), null, false); // bản ghi khác
        UUID appealId = cvhtAppeal(event.getId(), student1Id, "EVIDENCE_REJECTED", attA);

        mockMvc.perform(get("/api/v1/advisor/appeals").header("Authorization", "Bearer " + cvhtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(appealId.toString()))
                .andExpect(jsonPath("$.content[0].evidenceId").value(expected.toString()))
                .andExpect(jsonPath("$.content[0].parentReason").doesNotExist());

        // Kết quả quyết định cũng mang evidenceId
        advisorDecide(appealId, decision("REJECTED", "Không đủ căn cứ"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.evidenceId").value(expected.toString()));
    }

    @Test
    @DisplayName("19. evidenceId: đơn không có attendanceId -> minh chứng mới nhất của SV cho sự kiện; không có minh chứng -> vắng mặt")
    void evidenceIdWithoutAttendanceOrAbsent() throws Exception {
        Event withEvidence = closedEvent();
        Event withoutEvidence = closedEvent();
        Instant base = Instant.now().minus(1, ChronoUnit.DAYS);
        UUID att = attendance(withEvidence.getId(), student1Id, "REJECTED");
        evidenceRow(att, withEvidence.getId(), student1Id, base, "Ảnh mờ", false);
        UUID latest = evidenceRow(att, withEvidence.getId(), student1Id, base.plus(1, ChronoUnit.HOURS), null, false);
        UUID a1 = appeal(withEvidence.getId(), student1Id, 1, "CVHT", "ATTENDANCE_MISSING", null, null,
                Instant.now().minus(2, ChronoUnit.HOURS));
        UUID a2 = appeal(withoutEvidence.getId(), student1Id, 1, "CVHT", "OTHER", null, null,
                Instant.now().minus(1, ChronoUnit.HOURS));

        mockMvc.perform(get("/api/v1/advisor/appeals").header("Authorization", "Bearer " + cvhtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(a1.toString()))
                .andExpect(jsonPath("$.content[0].evidenceId").value(latest.toString()))
                .andExpect(jsonPath("$.content[1].id").value(a2.toString()))
                .andExpect(jsonPath("$.content[1].evidenceId").doesNotExist());
    }

    @Test
    @DisplayName("20. Owner xem đơn Vòng 2 có tóm tắt Vòng 1 (lý do, ghi chú CVHT, thời điểm); NO_SHOW_WAIVER không có")
    void ownerSeesRound1SummaryOnRound2() throws Exception {
        Event event = closedEvent();
        Instant decidedAt = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        UUID round1 = appeal(event.getId(), student1Id, 1, "CVHT", "ATTENDANCE_MISSING", null, null,
                Instant.now().minus(3, ChronoUnit.DAYS));
        jdbcTemplate.update("""
                UPDATE appeals SET status = 'REJECTED', decided_role = 'CVHT', decided_by = ?, decided_at = ?,
                    decision_note = 'Không có tên trong danh sách' WHERE id = ?
                """, cvhtId, Timestamp.from(decidedAt), round1);
        UUID round2 = appeal(event.getId(), student1Id, 2, "EVENT_OWNER", "ATTENDANCE_MISSING", null, round1,
                Instant.now().minus(1, ChronoUnit.DAYS));
        UUID waiver = appeal(event.getId(), userId("sv002"), 1, "EVENT_OWNER", "NO_SHOW_WAIVER", null, null,
                Instant.now().minus(1, ChronoUnit.HOURS));

        mockMvc.perform(get("/api/v1/owner/appeals").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].id").value(round2.toString()))
                .andExpect(jsonPath("$.content[0].parentAppealId").value(round1.toString()))
                .andExpect(jsonPath("$.content[0].parentReason").value(REASON))
                .andExpect(jsonPath("$.content[0].parentDecisionNote").value("Không có tên trong danh sách"))
                .andExpect(jsonPath("$.content[0].parentDecidedAt").value(decidedAt.toString()))
                .andExpect(jsonPath("$.content[1].id").value(waiver.toString()))
                .andExpect(jsonPath("$.content[1].parentReason").doesNotExist())
                .andExpect(jsonPath("$.content[1].parentDecidedAt").doesNotExist());
    }

    @Test
    @DisplayName("21. SV xem đơn của mình -> không có evidenceId, tóm tắt Vòng 1 hay khối student")
    void studentViewHasNoReviewerFields() throws Exception {
        Event event = closedEvent();
        UUID att = attendance(event.getId(), student1Id, "REJECTED");
        evidenceRow(att, event.getId(), student1Id, Instant.now().minus(1, ChronoUnit.DAYS), "Ảnh mờ", false);
        UUID round1 = appeal(event.getId(), student1Id, 1, "CVHT", "EVIDENCE_REJECTED", att, null,
                Instant.now().minus(3, ChronoUnit.DAYS));
        jdbcTemplate.update("""
                UPDATE appeals SET status = 'REJECTED', decided_role = 'CVHT', decided_at = ?, decision_note = 'Ảnh mờ'
                WHERE id = ?
                """, Timestamp.from(Instant.now().minus(2, ChronoUnit.DAYS)), round1);
        appeal(event.getId(), student1Id, 2, "EVENT_OWNER", "EVIDENCE_REJECTED", att, round1,
                Instant.now().minus(1, ChronoUnit.DAYS));

        mockMvc.perform(get("/api/v1/me/appeals").header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[*].evidenceId").isEmpty())
                .andExpect(jsonPath("$.content[*].parentReason").isEmpty())
                .andExpect(jsonPath("$.content[*].parentDecisionNote").isEmpty())
                .andExpect(jsonPath("$.content[*].parentDecidedAt").isEmpty())
                .andExpect(jsonPath("$.content[*].student").isEmpty());
    }
}
