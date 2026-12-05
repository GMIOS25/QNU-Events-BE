package vn.edu.qnu.events.appeal;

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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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
import vn.edu.qnu.events.outbox.OutboxPublisher;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-160 / REV-019: lỗi ở bước cuối của giao dịch ra quyết định (ghi outbox thông báo) phải rollback toàn bộ:
 * trạng thái đơn, attendance, chế tài; không có audit "SUCCESS" và không có thông báo.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AppealReviewRollbackIT {

    private static final String REASON = "Em có tham gia nhưng quét QR bị lỗi mạng.";

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthService authService;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private OrgClassRepository orgClassRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private RegistrationRepository registrationRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean private OutboxPublisher outboxPublisher;

    private String cvhtToken;
    private String ownerToken;
    private UUID studentId;
    private UUID ownerId;
    private UUID cvhtId;
    private UUID classId;
    private UUID createdAssignment;

    @BeforeEach
    void setUp() {
        cleanUp();
        cvhtToken = authService.login(new LoginRequest("cvht01", "Demo@12345")).accessToken();
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        studentId = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        cvhtId = appUserRepository.findByLoginId("cvht01").orElseThrow().getId();
        classId = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();

        Integer active = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM advisor_class_assignment
                WHERE user_id = ? AND class_id = ? AND revoked_at IS NULL
                """, Integer.class, cvhtId, classId);
        if (active == null || active == 0) {
            createdAssignment = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by) VALUES (?, ?, ?, ?)
                    """, createdAssignment, cvhtId, classId, ownerId);
        }

        doThrow(new IllegalStateException("Simulated outbox failure"))
                .when(outboxPublisher).publish(eq(AppealReviewService.NOTIFY_APPEAL_DECIDED), anyMap());
    }

    @AfterEach
    void tearDown() {
        reset(outboxPublisher);
        cleanUp();
        if (createdAssignment != null) {
            jdbcTemplate.update("DELETE FROM advisor_class_assignment WHERE id = ?", createdAssignment);
            createdAssignment = null;
        }
    }

    private void cleanUp() {
        jdbcTemplate.update("DELETE FROM outbox_events WHERE event_type = 'NOTIFY_APPEAL_DECIDED'");
        jdbcTemplate.update("DELETE FROM student_restrictions");
        jdbcTemplate.update("DELETE FROM appeals WHERE parent_appeal_id IS NOT NULL");
        jdbcTemplate.update("DELETE FROM appeals");
        jdbcTemplate.update("DELETE FROM attendance_evidences");
        attendanceRepository.deleteAll();
        registrationRepository.deleteAll();
    }

    private Event closedEvent() {
        Instant closeAt = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(UUID.randomUUID(), ownerId, "Sự kiện rollback " + UUID.randomUUID(),
                "Mô tả", "Hội trường A", startAt, endAt, startAt.minus(2, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES), closeAt, AttendanceMethod.DYNAMIC_QR,
                10, 3, 100, "Hội thảo khoa học", 10, Set.of(classId));
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(startAt.minus(3, ChronoUnit.DAYS));
        return eventRepository.saveAndFlush(event);
    }

    private UUID appeal(UUID eventId, String assignedRole, String category, UUID attendanceId) {
        Instant createdAt = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO appeals (id, event_id, student_id, attendance_id, round, assigned_role, category, status,
                    reason, t0_anchor_at, deadline_at, created_at)
                VALUES (?, ?, ?, ?, 1, ?, ?, 'PENDING', ?, ?, ?, ?)
                """, id, eventId, studentId, attendanceId, assignedRole, category, REASON,
                Timestamp.from(createdAt.minus(1, ChronoUnit.DAYS)), Timestamp.from(createdAt.plus(4, ChronoUnit.DAYS)),
                Timestamp.from(createdAt));
        return id;
    }

    private UUID restriction(UUID eventId, Instant bannedUntil, UUID pausedBy) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until, paused_by_appeal_id)
                VALUES (?, ?, ?, ?, ?)
                """, id, studentId, eventId, Timestamp.from(bannedUntil), pausedBy);
        return id;
    }

    private ResultActions decide(String path, String token, UUID appealId, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/" + path + "/appeals/" + appealId + "/decide")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void assertAppealUntouched(UUID appealId) {
        Map<String, Object> appeal = jdbcTemplate.queryForMap(
                "SELECT status, decided_by, decided_role, decided_at, decision_note FROM appeals WHERE id = ?", appealId);
        assertThat(appeal.get("status")).isEqualTo("PENDING");
        assertThat(appeal.get("decided_by")).isNull();
        assertThat(appeal.get("decided_role")).isNull();
        assertThat(appeal.get("decided_at")).isNull();
        assertThat(appeal.get("decision_note")).isNull();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'APPEAL_DECIDED' AND target_id = ?",
                Integer.class, appealId.toString())).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appealId' = ?",
                Integer.class, appealId.toString())).isZero();
    }

    @Test
    @DisplayName("1. CVHT ACCEPTED lỗi giữa chừng -> 500, không tạo attendance, không gỡ chế tài, đơn vẫn PENDING")
    void acceptRollsBackAttendanceAndRestriction() throws Exception {
        Event event = closedEvent();
        UUID appealId = appeal(event.getId(), "CVHT", "ATTENDANCE_MISSING", null);
        UUID restrictionId = restriction(event.getId(), Instant.now().plus(3, ChronoUnit.DAYS), appealId);

        decide("advisor", cvhtToken, appealId, "{\"decision\":\"ACCEPTED\"}")
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

        assertAppealUntouched(appealId);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attendances WHERE event_id = ? AND student_id = ?",
                Integer.class, event.getId(), studentId)).isZero();
        Map<String, Object> restriction = jdbcTemplate.queryForMap(
                "SELECT lifted_at, lifted_by, paused_by_appeal_id FROM student_restrictions WHERE id = ?", restrictionId);
        assertThat(restriction.get("lifted_at")).isNull();
        assertThat(restriction.get("lifted_by")).isNull();
        assertThat(restriction.get("paused_by_appeal_id")).isEqualTo(appealId);
    }

    @Test
    @DisplayName("2. CVHT ACCEPTED đơn có attendance REJECTED lỗi giữa chừng -> attendance giữ REJECTED, không audit attendance")
    void acceptRollsBackLinkedAttendanceUpdate() throws Exception {
        Event event = closedEvent();
        UUID attendanceId = attendanceRepository.saveAndFlush(new Attendance(UUID.randomUUID(), event.getId(),
                studentId, "EVIDENCE", "REJECTED", Instant.now().minus(1, ChronoUnit.DAYS))).getId();
        UUID appealId = appeal(event.getId(), "CVHT", "EVIDENCE_REJECTED", attendanceId);

        decide("advisor", cvhtToken, appealId, "{\"decision\":\"ACCEPTED\"}")
                .andExpect(status().isInternalServerError());

        assertAppealUntouched(appealId);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM attendances WHERE id = ?", String.class,
                attendanceId)).isEqualTo("REJECTED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'ATTENDANCE_ACCEPTED_BY_APPEAL' AND target_id = ?",
                Integer.class, attendanceId.toString())).isZero();
    }

    @Test
    @DisplayName("3. Owner REJECTED lỗi giữa chừng -> banned_until và tạm dừng giữ nguyên")
    void rejectRollsBackRestrictionResume() throws Exception {
        Event event = closedEvent();
        UUID appealId = appeal(event.getId(), "EVENT_OWNER", "NO_SHOW_WAIVER", null);
        Instant bannedUntil = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        UUID restrictionId = restriction(event.getId(), bannedUntil, appealId);

        decide("owner", ownerToken, appealId, "{\"decision\":\"REJECTED\",\"note\":\"Không đủ căn cứ\"}")
                .andExpect(status().isInternalServerError());

        assertAppealUntouched(appealId);
        Map<String, Object> restriction = jdbcTemplate.queryForMap(
                "SELECT banned_until, paused_by_appeal_id FROM student_restrictions WHERE id = ?", restrictionId);
        assertThat(((Timestamp) restriction.get("banned_until")).toInstant()).isEqualTo(bannedUntil);
        assertThat(restriction.get("paused_by_appeal_id")).isEqualTo(appealId);
    }

    @Test
    @DisplayName("4. Sau khi lỗi được khắc phục, gửi lại cùng quyết định thành công bình thường")
    void retryAfterFailureSucceeds() throws Exception {
        Event event = closedEvent();
        UUID appealId = appeal(event.getId(), "CVHT", "ATTENDANCE_MISSING", null);

        decide("advisor", cvhtToken, appealId, "{\"decision\":\"ACCEPTED\"}")
                .andExpect(status().isInternalServerError());
        reset(outboxPublisher);

        decide("advisor", cvhtToken, appealId, "{\"decision\":\"ACCEPTED\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attendances WHERE event_id = ? AND student_id = ? AND status = 'ACCEPTED'",
                Integer.class, event.getId(), studentId)).isEqualTo(1);
    }
}
