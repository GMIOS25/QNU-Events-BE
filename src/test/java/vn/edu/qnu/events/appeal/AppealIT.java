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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** QE-155 / QE-157: nộp khiếu nại Vòng 1, phúc khảo Vòng 2 và xem đơn của sinh viên. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AppealIT {

    private static final String VALID_REASON = "Em có tham gia nhưng quét QR bị lỗi mạng.";

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthService authService;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private OrgClassRepository orgClassRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private RegistrationRepository registrationRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private String student1Token;
    private String student2Token;
    private String ownerToken;
    private UUID student1Id;
    private UUID student2Id;
    private UUID ownerId;
    private UUID classId;

    @BeforeEach
    void setUp() {
        cleanUp();
        student1Token = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        student2Token = authService.login(new LoginRequest("sv002", "Demo@12345")).accessToken();
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        student1Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
        student2Id = appUserRepository.findByLoginId("sv002").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        classId = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    private void cleanUp() {
        jdbcTemplate.update("DELETE FROM student_restrictions");
        jdbcTemplate.update("DELETE FROM appeals WHERE parent_appeal_id IS NOT NULL");
        jdbcTemplate.update("DELETE FROM appeals");
        jdbcTemplate.update("DELETE FROM attendance_evidences");
        attendanceRepository.deleteAll();
        registrationRepository.deleteAll();
    }

    // ------------------------------------------------------------------ fixtures

    /** Sự kiện PUBLISHED có attendance_close_at = closeAt. */
    private Event eventClosedAt(Instant closeAtRaw) {
        // PostgreSQL lưu timestamptz tới micro giây (làm tròn) -> cắt sẵn để so sánh chính xác với dữ liệu đọc lại
        Instant closeAt = closeAtRaw.truncatedTo(ChronoUnit.MICROS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(UUID.randomUUID(), ownerId, "Sự kiện khiếu nại " + UUID.randomUUID(),
                "Mô tả", "Hội trường A", startAt, endAt, startAt.minus(2, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES), closeAt, AttendanceMethod.DYNAMIC_QR,
                10, 3, 100, "Hội thảo khoa học", 10, Set.of(classId));
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(startAt.minus(3, ChronoUnit.DAYS));
        return eventRepository.saveAndFlush(event);
    }

    private Event closedYesterday() {
        return eventClosedAt(Instant.now().minus(1, ChronoUnit.DAYS));
    }

    private void register(UUID eventId, UUID studentId, RegistrationStatus status) {
        Instant at = Instant.now().minus(5, ChronoUnit.DAYS);
        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), eventId, studentId, status, at, at));
    }

    private UUID attendance(UUID eventId, UUID studentId, String method, String status) {
        return attendanceRepository.saveAndFlush(new Attendance(UUID.randomUUID(), eventId, studentId, method, status,
                Instant.now().minus(1, ChronoUnit.DAYS))).getId();
    }

    private void evidence(UUID attendanceId, UUID eventId, UUID studentId, Instant reviewedAt, String rejectionReason) {
        jdbcTemplate.update("""
                INSERT INTO attendance_evidences (id, attendance_id, event_id, student_id, submitted_by, storage_key,
                    mime_type, file_size_bytes, reviewed_at, rejection_reason, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'image/jpeg', 1024, ?, ?, ?)
                """, UUID.randomUUID(), attendanceId, eventId, studentId, studentId, "evidence/" + UUID.randomUUID(),
                reviewedAt != null ? Timestamp.from(reviewedAt) : null, rejectionReason,
                Timestamp.from(Instant.now().minus(2, ChronoUnit.DAYS)));
    }

    private UUID restriction(UUID studentId, UUID eventId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until)
                VALUES (?, ?, ?, ?)
                """, id, studentId, eventId, Timestamp.from(Instant.now().plus(7, ChronoUnit.DAYS)));
        return id;
    }

    private void markNoShowProcessed(UUID eventId, Instant at) {
        jdbcTemplate.update("UPDATE events SET noshow_processed = true, noshow_processed_at = ? WHERE id = ?",
                Timestamp.from(at), eventId);
    }

    private void decideRound1(UUID appealId, String status, String decidedRole, Instant decidedAt) {
        jdbcTemplate.update("""
                UPDATE appeals SET status = ?, decided_role = ?, decided_at = ?, decision_note = 'Không đủ căn cứ'
                WHERE id = ?
                """, status, decidedRole, Timestamp.from(decidedAt), appealId);
    }

    private ResultActions submit(String token, UUID eventId, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/events/" + eventId + "/appeals")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String body(String category, UUID attendanceId, String reason) {
        return "{\"category\":\"" + category + "\""
                + (attendanceId != null ? ",\"attendanceId\":\"" + attendanceId + "\"" : "")
                + ",\"reason\":\"" + reason + "\"}";
    }

    private ResultActions escalate(String token, UUID appealId, String reason) throws Exception {
        return mockMvc.perform(post("/api/v1/appeals/" + appealId + "/escalate")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"" + reason + "\"}"));
    }

    private UUID submitOk(UUID eventId, String category, UUID attendanceId) throws Exception {
        String json = submit(student1Token, eventId, body(category, attendanceId, VALID_REASON))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(json, "$.id"));
    }

    // ------------------------------------------------------------------ Vòng 1

    @Test
    @DisplayName("1. ATTENDANCE_MISSING hợp lệ -> 201, round 1, gán CVHT, PENDING, T0 = attendance_close_at, ghi audit")
    void submitAttendanceMissingRoutesToCvht() throws Exception {
        Event event = closedYesterday();
        register(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        String json = submit(student1Token, event.getId(), body("ATTENDANCE_MISSING", null, "  " + VALID_REASON + "  "))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.eventId").value(event.getId().toString()))
                .andExpect(jsonPath("$.eventTitle").value(event.getTitle()))
                .andExpect(jsonPath("$.round").value(1))
                .andExpect(jsonPath("$.category").value("ATTENDANCE_MISSING"))
                .andExpect(jsonPath("$.assignedRole").value("CVHT"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.reason").value(VALID_REASON))
                .andExpect(jsonPath("$.canEscalate").value(false))
                .andExpect(jsonPath("$.escalateDeadlineAt").doesNotExist())
                .andExpect(jsonPath("$.decidedBy").doesNotExist())
                .andExpect(jsonPath("$.student").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        Instant t0 = Instant.parse(JsonPath.read(json, "$.t0At"));
        Instant deadline = Instant.parse(JsonPath.read(json, "$.deadlineAt"));
        assertThat(t0).isEqualTo(event.getAttendanceCloseAt());
        assertThat(deadline).isEqualTo(AppealDeadlines.round1Deadline(t0));

        String appealId = JsonPath.read(json, "$.id");
        Integer audits = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'APPEAL_SUBMITTED' AND target_id = ?",
                Integer.class, appealId);
        assertThat(audits).isEqualTo(1);
    }

    @Test
    @DisplayName("2. Đăng ký đã bị job đánh NO_SHOW vẫn nộp được đơn chứng minh có tham gia (A-REV-04)")
    void noShowRegistrationCanSubmitAttendanceMissing() throws Exception {
        Event event = closedYesterday();
        register(event.getId(), student1Id, RegistrationStatus.NO_SHOW);

        submit(student1Token, event.getId(), body("GPS_OR_QR_ERROR", null, VALID_REASON))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assignedRole").value("CVHT"));
    }

    @Test
    @DisplayName("3. NO_SHOW_WAIVER -> gán EVENT_OWNER, T0 = noshow_processed_at, tạm dừng chế tài của sự kiện")
    void noShowWaiverRoutesToOwnerAndPausesRestriction() throws Exception {
        Event event = closedYesterday();
        Instant processedAt = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        markNoShowProcessed(event.getId(), processedAt);
        register(event.getId(), student1Id, RegistrationStatus.NO_SHOW);
        UUID restrictionId = restriction(student1Id, event.getId());

        String json = submit(student1Token, event.getId(), body("NO_SHOW_WAIVER", null, VALID_REASON))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.round").value(1))
                .andExpect(jsonPath("$.assignedRole").value("EVENT_OWNER"))
                .andReturn().getResponse().getContentAsString();

        assertThat(Instant.parse(JsonPath.<String>read(json, "$.t0At"))).isEqualTo(processedAt);
        UUID paused = jdbcTemplate.queryForObject(
                "SELECT paused_by_appeal_id FROM student_restrictions WHERE id = ?", UUID.class, restrictionId);
        assertThat(paused).isEqualTo(UUID.fromString(JsonPath.read(json, "$.id")));
    }

    @Test
    @DisplayName("4. Đơn chứng minh có tham gia Vòng 1 cũng tạm dừng chế tài (A-REV-05)")
    void round1ProofAppealPausesRestriction() throws Exception {
        Event event = closedYesterday();
        register(event.getId(), student1Id, RegistrationStatus.NO_SHOW);
        UUID restrictionId = restriction(student1Id, event.getId());
        UUID otherEvent = closedYesterday().getId();
        UUID otherRestriction = restriction(student1Id, otherEvent);

        UUID appealId = submitOk(event.getId(), "ATTENDANCE_MISSING", null);

        assertThat(jdbcTemplate.queryForObject("SELECT paused_by_appeal_id FROM student_restrictions WHERE id = ?",
                UUID.class, restrictionId)).isEqualTo(appealId);
        assertThat(jdbcTemplate.queryForObject("SELECT paused_by_appeal_id FROM student_restrictions WHERE id = ?",
                UUID.class, otherRestriction)).isNull();
    }

    @Test
    @DisplayName("5. NO_SHOW_WAIVER không đủ điều kiện: đăng ký chưa NO_SHOW hoặc job chưa chốt -> 409 APPEAL_NOT_ELIGIBLE")
    void noShowWaiverNotEligible() throws Exception {
        Event registered = closedYesterday();
        markNoShowProcessed(registered.getId(), Instant.now().minus(1, ChronoUnit.HOURS));
        register(registered.getId(), student1Id, RegistrationStatus.REGISTERED);
        submit(student1Token, registered.getId(), body("NO_SHOW_WAIVER", null, VALID_REASON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPEAL_NOT_ELIGIBLE"))
                .andExpect(jsonPath("$.details.category").value("NO_SHOW_WAIVER"))
                .andExpect(jsonPath("$.details.reason").value("REGISTRATION_NOT_NO_SHOW"));

        Event notProcessed = closedYesterday();
        register(notProcessed.getId(), student1Id, RegistrationStatus.NO_SHOW);
        submit(student1Token, notProcessed.getId(), body("NO_SHOW_WAIVER", null, VALID_REASON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPEAL_NOT_ELIGIBLE"))
                .andExpect(jsonPath("$.details.reason").value("NO_SHOW_NOT_PROCESSED"));
    }

    @Test
    @DisplayName("6. Chưa đóng điểm danh -> 409 APPEAL_NOT_ELIGIBLE ATTENDANCE_NOT_CLOSED")
    void attendanceNotClosedYet() throws Exception {
        Event event = eventClosedAt(Instant.now().plus(1, ChronoUnit.HOURS));
        register(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        submit(student1Token, event.getId(), body("ATTENDANCE_MISSING", null, VALID_REASON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPEAL_NOT_ELIGIBLE"))
                .andExpect(jsonPath("$.details.reason").value("ATTENDANCE_NOT_CLOSED"));
    }

    @Test
    @DisplayName("7. Đã điểm danh ACCEPTED -> 409 ALREADY_CHECKED_IN")
    void alreadyCheckedIn() throws Exception {
        Event event = closedYesterday();
        register(event.getId(), student1Id, RegistrationStatus.REGISTERED);
        attendance(event.getId(), student1Id, "DYNAMIC_QR", "ACCEPTED");

        submit(student1Token, event.getId(), body("OTHER", null, VALID_REASON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_CHECKED_IN"));
    }

    @Test
    @DisplayName("8. Không có đăng ký, hoặc đăng ký CANCELLED/WAITING_LIST -> 403 NOT_REGISTERED")
    void notRegistered() throws Exception {
        Event none = closedYesterday();
        submit(student1Token, none.getId(), body("ATTENDANCE_MISSING", null, VALID_REASON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_REGISTERED"));

        Event cancelled = closedYesterday();
        register(cancelled.getId(), student1Id, RegistrationStatus.CANCELLED);
        submit(student1Token, cancelled.getId(), body("ATTENDANCE_MISSING", null, VALID_REASON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_REGISTERED"));

        Event waiting = closedYesterday();
        register(waiting.getId(), student1Id, RegistrationStatus.WAITING_LIST);
        submit(student1Token, waiting.getId(), body("ATTENDANCE_MISSING", null, VALID_REASON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_REGISTERED"));
    }

    @Test
    @DisplayName("9. Nộp Vòng 1 lần hai cho cùng sự kiện -> 409 APPEAL_ALREADY_SUBMITTED kèm appealId")
    void duplicateRound1() throws Exception {
        Event event = closedYesterday();
        register(event.getId(), student1Id, RegistrationStatus.REGISTERED);
        UUID first = submitOk(event.getId(), "ATTENDANCE_MISSING", null);

        submit(student1Token, event.getId(), body("OTHER", null, VALID_REASON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPEAL_ALREADY_SUBMITTED"))
                .andExpect(jsonPath("$.details.appealId").value(first.toString()))
                .andExpect(jsonPath("$.details.round").value(1));
    }

    @Test
    @DisplayName("10. Quá hạn Vòng 1 (T0 + 5 ngày) -> 409 APPEAL_WINDOW_CLOSED")
    void round1WindowClosed() throws Exception {
        Event event = eventClosedAt(Instant.now().minus(7, ChronoUnit.DAYS));
        register(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        submit(student1Token, event.getId(), body("ATTENDANCE_MISSING", null, VALID_REASON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPEAL_WINDOW_CLOSED"))
                .andExpect(jsonPath("$.details.round").value(1))
                .andExpect(jsonPath("$.details.deadlineAt").exists());
    }

    @Test
    @DisplayName("11. EVIDENCE_REJECTED: T0 = reviewed_at; thiếu attendanceId -> 400; attendance của người khác -> 404; chỉ có bản SUPERSEDED -> 409")
    void evidenceRejectedRules() throws Exception {
        Event event = closedYesterday();
        register(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        submit(student1Token, event.getId(), body("EVIDENCE_REJECTED", null, VALID_REASON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        UUID otherStudentsAttendance = attendance(event.getId(), student2Id, "EVIDENCE", "REJECTED");
        submit(student1Token, event.getId(), body("EVIDENCE_REJECTED", otherStudentsAttendance, VALID_REASON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        UUID superseded = attendance(event.getId(), student1Id, "EVIDENCE", "REJECTED");
        evidence(superseded, event.getId(), student1Id, Instant.now().minus(3, ChronoUnit.HOURS), "SUPERSEDED_BY_ACCEPTED");
        submit(student1Token, event.getId(), body("EVIDENCE_REJECTED", superseded, VALID_REASON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPEAL_NOT_ELIGIBLE"))
                .andExpect(jsonPath("$.details.reason").value("NO_REJECTED_EVIDENCE"));

        UUID rejected = attendance(event.getId(), student1Id, "EVIDENCE", "REJECTED");
        Instant reviewedAt = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        evidence(rejected, event.getId(), student1Id, reviewedAt, "Ảnh không rõ mặt");
        String json = submit(student1Token, event.getId(), body("EVIDENCE_REJECTED", rejected, VALID_REASON))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attendanceId").value(rejected.toString()))
                .andExpect(jsonPath("$.assignedRole").value("CVHT"))
                .andReturn().getResponse().getContentAsString();
        assertThat(Instant.parse(JsonPath.<String>read(json, "$.t0At"))).isEqualTo(reviewedAt);
    }

    @Test
    @DisplayName("12. Dữ liệu sai -> 400 VALIDATION_FAILED; sự kiện không tồn tại hoặc DRAFT -> 404; Owner -> 403")
    void validationVisibilityAndRole() throws Exception {
        Event event = closedYesterday();
        register(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        submit(student1Token, event.getId(), body("WRONG", null, VALID_REASON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.field").value("category"));
        submit(student1Token, event.getId(), body("OTHER", null, "ngắn"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.field").value("reason"));
        submit(student1Token, event.getId(), body("OTHER", null, "x".repeat(2001)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.field").value("reason"));

        submit(student1Token, UUID.randomUUID(), body("OTHER", null, VALID_REASON))
                .andExpect(status().isNotFound());

        Event draft = closedYesterday();
        jdbcTemplate.update("UPDATE events SET status = 'DRAFT' WHERE id = ?", draft.getId());
        register(draft.getId(), student1Id, RegistrationStatus.REGISTERED);
        submit(student1Token, draft.getId(), body("OTHER", null, VALID_REASON))
                .andExpect(status().isNotFound());

        submit(ownerToken, event.getId(), body("OTHER", null, VALID_REASON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // ------------------------------------------------------------------ Vòng 2

    @Test
    @DisplayName("13. Escalate khi Vòng 1 bị CVHT từ chối -> 201 round 2, gán EVENT_OWNER, cùng T0; escalate lần hai -> 409 APPEAL_ALREADY_SUBMITTED")
    void escalateAfterCvhtRejection() throws Exception {
        Event event = closedYesterday();
        register(event.getId(), student1Id, RegistrationStatus.REGISTERED);
        UUID round1 = submitOk(event.getId(), "ATTENDANCE_MISSING", null);
        decideRound1(round1, "REJECTED", "CVHT", Instant.now().minus(1, ChronoUnit.HOURS));

        String json = escalate(student1Token, round1, VALID_REASON)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.round").value(2))
                .andExpect(jsonPath("$.assignedRole").value("EVENT_OWNER"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.parentAppealId").value(round1.toString()))
                .andExpect(jsonPath("$.category").value("ATTENDANCE_MISSING"))
                .andExpect(jsonPath("$.canEscalate").value(false))
                .andReturn().getResponse().getContentAsString();

        String round1T0 = jdbcTemplate.queryForObject("SELECT t0_anchor_at FROM appeals WHERE id = ?",
                Timestamp.class, round1).toInstant().toString();
        assertThat(Instant.parse(JsonPath.<String>read(json, "$.t0At"))).isEqualTo(Instant.parse(round1T0));

        escalate(student1Token, round1, VALID_REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPEAL_ALREADY_SUBMITTED"))
                .andExpect(jsonPath("$.details.round").value(2));
    }

    @Test
    @DisplayName("14. Cấm escalate NO_SHOW_WAIVER, Vòng 1 còn PENDING hoặc đã ACCEPTED -> 409 VERSION_CONFLICT")
    void escalateInvalidTransitions() throws Exception {
        Event waiverEvent = closedYesterday();
        markNoShowProcessed(waiverEvent.getId(), Instant.now().minus(2, ChronoUnit.HOURS));
        register(waiverEvent.getId(), student1Id, RegistrationStatus.NO_SHOW);
        UUID waiver = submitOk(waiverEvent.getId(), "NO_SHOW_WAIVER", null);
        decideRound1(waiver, "REJECTED", "EVENT_OWNER", Instant.now().minus(1, ChronoUnit.HOURS));
        escalate(student1Token, waiver, VALID_REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        Event pendingEvent = closedYesterday();
        register(pendingEvent.getId(), student1Id, RegistrationStatus.REGISTERED);
        UUID pending = submitOk(pendingEvent.getId(), "ATTENDANCE_MISSING", null);
        escalate(student1Token, pending, VALID_REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        decideRound1(pending, "ACCEPTED", "CVHT", Instant.now().minus(1, ChronoUnit.HOURS));
        escalate(student1Token, pending, VALID_REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        Integer round2Count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM appeals WHERE round = 2", Integer.class);
        assertThat(round2Count).isZero();
    }

    @Test
    @DisplayName("15. Escalate đơn của sinh viên khác -> 404; quá hạn Vòng 2 (quyết định + 3 ngày) -> 409 APPEAL_WINDOW_CLOSED")
    void escalateOwnershipAndWindow() throws Exception {
        Event event = closedYesterday();
        register(event.getId(), student1Id, RegistrationStatus.REGISTERED);
        UUID round1 = submitOk(event.getId(), "ATTENDANCE_MISSING", null);
        decideRound1(round1, "REJECTED", "CVHT", Instant.now().minus(5, ChronoUnit.DAYS));

        escalate(student2Token, round1, VALID_REASON)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        escalate(student1Token, UUID.randomUUID(), VALID_REASON)
                .andExpect(status().isNotFound());

        escalate(student1Token, round1, VALID_REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPEAL_WINDOW_CLOSED"))
                .andExpect(jsonPath("$.details.round").value(2));
    }

    // ------------------------------------------------------------------ GET /me/appeals

    @Test
    @DisplayName("16. GET /me/appeals: chỉ đơn của mình, createdAt DESC, canEscalate/escalateDeadlineAt do server tính, lọc status")
    void listMyAppeals() throws Exception {
        Event e1 = closedYesterday();
        Event e2 = closedYesterday();
        register(e1.getId(), student1Id, RegistrationStatus.REGISTERED);
        register(e2.getId(), student1Id, RegistrationStatus.REGISTERED);
        register(e1.getId(), student2Id, RegistrationStatus.REGISTERED);

        UUID rejected = submitOk(e1.getId(), "ATTENDANCE_MISSING", null);
        decideRound1(rejected, "REJECTED", "CVHT", Instant.now().minus(1, ChronoUnit.HOURS));
        UUID pending = submitOk(e2.getId(), "OTHER", null);
        submit(student2Token, e1.getId(), body("OTHER", null, VALID_REASON)).andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/me/appeals").header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].id").value(pending.toString()))
                .andExpect(jsonPath("$.content[0].canEscalate").value(false))
                .andExpect(jsonPath("$.content[1].id").value(rejected.toString()))
                .andExpect(jsonPath("$.content[1].canEscalate").value(true))
                .andExpect(jsonPath("$.content[1].escalateDeadlineAt").exists())
                .andExpect(jsonPath("$.content[1].decisionNote").value("Không đủ căn cứ"));

        mockMvc.perform(get("/api/v1/me/appeals?status=REJECTED&eventId=" + e1.getId())
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value(rejected.toString()));

        mockMvc.perform(get("/api/v1/me/appeals?status=WRONG").header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // Sau khi escalate, đơn Vòng 1 không còn canEscalate
        escalate(student1Token, rejected, VALID_REASON).andExpect(status().isCreated());
        mockMvc.perform(get("/api/v1/me/appeals?eventId=" + e1.getId()).header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].round").value(2))
                .andExpect(jsonPath("$.content[1].canEscalate").value(false));
    }
}
