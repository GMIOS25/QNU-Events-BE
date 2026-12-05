package vn.edu.qnu.events.evidence;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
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
import vn.edu.qnu.events.student.OrgClassRepository;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-161 / QE-163: tệp minh chứng chỉ phục vụ qua BE, kiểm quyền mỗi lần truy xuất, {@code Cache-Control: private, no-store}.
 * Ngoài phạm vi / không tồn tại / đã xóa → cùng 404 (A-EVD-02); sai vai trò → 403; chưa đăng nhập → 401.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EvidenceFileIT {

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthService authService;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private OrgClassRepository orgClassRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private EvidenceStoragePort evidenceStoragePort;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Value("${app.storage.evidence-dir}") private String storageDir;

    private UUID student1Id;
    private UUID student2Id;
    private UUID ownerId;
    private UUID owner2Id;
    private UUID cvhtId;
    private UUID class1Id;
    private UUID class2Id;

    // Chỉ xóa đúng bản ghi do test tạo (không xóa toàn bảng) để không ảnh hưởng IT khác.
    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdAttendanceIds = new ArrayList<>();
    private final List<UUID> createdEvidenceIds = new ArrayList<>();
    private final List<UUID> createdAppealIds = new ArrayList<>();
    private final List<String> storedKeys = new ArrayList<>();
    private final List<UUID> createdBcsAssignments = new ArrayList<>();
    private final List<UUID> createdAdvisorAssignments = new ArrayList<>();
    private boolean grantedBcsRole;

    @BeforeEach
    void setUp() {
        student1Id = userId("sv001");
        student2Id = userId("sv002");
        ownerId = userId("owner01");
        owner2Id = userId("owner02");
        cvhtId = userId("cvht01");
        class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        class2Id = orgClassRepository.findByCode("K49CNTT2").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        for (UUID id : createdAppealIds) {
            jdbcTemplate.update("DELETE FROM appeals WHERE id = ?", id);
        }
        createdAppealIds.clear();
        for (UUID id : createdEvidenceIds) {
            jdbcTemplate.update("DELETE FROM attendance_evidences WHERE id = ?", id);
        }
        createdEvidenceIds.clear();
        for (UUID id : createdAttendanceIds) {
            jdbcTemplate.update("DELETE FROM attendances WHERE id = ?", id);
        }
        createdAttendanceIds.clear();
        for (UUID id : createdEventIds) {
            jdbcTemplate.update("DELETE FROM event_audience WHERE event_id = ?", id);
            jdbcTemplate.update("DELETE FROM events WHERE id = ?", id);
        }
        createdEventIds.clear();
        for (String key : storedKeys) {
            evidenceStoragePort.delete(key);
        }
        storedKeys.clear();
        for (UUID id : createdBcsAssignments) {
            jdbcTemplate.update("DELETE FROM bcs_class_assignment WHERE id = ?", id);
        }
        createdBcsAssignments.clear();
        for (UUID id : createdAdvisorAssignments) {
            jdbcTemplate.update("DELETE FROM advisor_class_assignment WHERE id = ?", id);
        }
        createdAdvisorAssignments.clear();
        if (grantedBcsRole) {
            jdbcTemplate.update("DELETE FROM user_role WHERE user_id = ? AND role = 'CLASS_REPRESENTATIVE'", student2Id);
            grantedBcsRole = false;
        }
    }

    // ------------------------------------------------------------------ fixtures

    private UUID userId(String loginId) {
        return appUserRepository.findByLoginId(loginId).orElseThrow().getId();
    }

    private String token(String loginId) {
        return authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
    }

    /** sv002 (lớp K49CNTT1) kiêm BCS; role phải có trước khi đăng nhập để vào JWT. */
    private String bcsToken(UUID assignedClassId, Instant revokedAt) {
        Integer has = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_role WHERE user_id = ? AND role = 'CLASS_REPRESENTATIVE'",
                Integer.class, student2Id);
        if (has == null || has == 0) {
            jdbcTemplate.update("INSERT INTO user_role (user_id, role) VALUES (?, 'CLASS_REPRESENTATIVE')", student2Id);
            grantedBcsRole = true;
        }
        if (assignedClassId != null) {
            UUID id = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by, revoked_at)
                    VALUES (?, ?, ?, ?, ?)
                    """, id, student2Id, assignedClassId, ownerId, revokedAt != null ? Timestamp.from(revokedAt) : null);
            createdBcsAssignments.add(id);
        }
        return token("sv002");
    }

    private void assignCvht(UUID classId) {
        assignCvht(classId, null);
    }

    /** {@code revokedAt != null}: tạo phân công đã thu hồi (không ảnh hưởng phân công đang hiệu lực nếu có). */
    private void assignCvht(UUID classId, Instant revokedAt) {
        if (revokedAt != null) {
            UUID id = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by, revoked_at)
                    VALUES (?, ?, ?, ?, ?)
                    """, id, cvhtId, classId, ownerId, Timestamp.from(revokedAt));
            createdAdvisorAssignments.add(id);
            return;
        }
        Integer active = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM advisor_class_assignment WHERE user_id = ? AND class_id = ? AND revoked_at IS NULL
                """, Integer.class, cvhtId, classId);
        if (active != null && active > 0) {
            return;
        }
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by) VALUES (?, ?, ?, ?)
                """, id, cvhtId, classId, ownerId);
        createdAdvisorAssignments.add(id);
    }

    private Event event(UUID eventOwnerId) {
        Instant closeAt = Instant.now().minus(1, ChronoUnit.DAYS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(UUID.randomUUID(), eventOwnerId, "Sự kiện minh chứng " + UUID.randomUUID(),
                "Mô tả", "Hội trường A", startAt, endAt, startAt.minus(2, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES), closeAt, AttendanceMethod.EVIDENCE,
                10, 3, 100, "Hội thảo khoa học", 10, Set.of(class1Id, class2Id));
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(startAt.minus(3, ChronoUnit.DAYS));
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private record StoredEvidence(UUID id, byte[] content, String storageKey) {
    }

    private StoredEvidence evidence(UUID eventId, UUID studentId, UUID submittedBy, String format) throws Exception {
        return evidence(eventId, studentId, submittedBy, format, "png".equals(format) ? "image/png" : "image/jpeg");
    }

    private StoredEvidence evidence(UUID eventId, UUID studentId, UUID submittedBy, String format, String mimeType)
            throws Exception {
        byte[] content = EvidenceFileValidatorTest.createValidImage(format, 12, 12);
        UUID attendanceId = attendanceRepository.saveAndFlush(new Attendance(UUID.randomUUID(), eventId, studentId,
                "EVIDENCE", "PENDING", Instant.now().minus(1, ChronoUnit.HOURS))).getId();
        createdAttendanceIds.add(attendanceId);
        UUID id = UUID.randomUUID();
        String key = id + ("png".equals(format) ? ".png" : ".jpg");
        evidenceStoragePort.put(key, content);
        storedKeys.add(key);
        jdbcTemplate.update("""
                INSERT INTO attendance_evidences (id, attendance_id, event_id, student_id, submitted_by, is_proxy,
                    storage_key, mime_type, file_size_bytes)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, attendanceId, eventId, studentId, submittedBy, !studentId.equals(submittedBy), key,
                mimeType, content.length);
        createdEvidenceIds.add(id);
        return new StoredEvidence(id, content, key);
    }

    private StoredEvidence evidence(UUID eventId, UUID studentId) throws Exception {
        return evidence(eventId, studentId, studentId, "png");
    }

    private void appeal(UUID eventId, UUID studentId, String assignedRole) {
        Instant now = Instant.now();
        UUID id = UUID.randomUUID();
        createdAppealIds.add(id);
        jdbcTemplate.update("""
                INSERT INTO appeals (id, event_id, student_id, round, assigned_role, category, status, reason,
                    t0_anchor_at, deadline_at, created_at)
                VALUES (?, ?, ?, 1, ?, ?, 'PENDING', 'Lý do khiếu nại đủ dài', ?, ?, ?)
                """, id, eventId, studentId, assignedRole,
                "CVHT".equals(assignedRole) ? "EVIDENCE_REJECTED" : "NO_SHOW_WAIVER",
                Timestamp.from(now.minus(1, ChronoUnit.DAYS)), Timestamp.from(now.plus(4, ChronoUnit.DAYS)),
                Timestamp.from(now));
    }

    private ResultActions fetch(String token, UUID evidenceId) throws Exception {
        return mockMvc.perform(get("/api/v1/review/evidences/" + evidenceId + "/file")
                .header("Authorization", "Bearer " + token));
    }

    private void expectNotFound(String token, UUID evidenceId) throws Exception {
        fetch(token, evidenceId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(header().string("Content-Type", startsWith("application/json")));
    }

    private int viewAudits(UUID evidenceId) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'EVIDENCE_FILE_VIEWED' AND target_id = ?",
                Integer.class, evidenceId.toString());
        return n != null ? n : 0;
    }

    // ------------------------------------------------------------------ được xem

    @Test
    @DisplayName("1. SV chính chủ xem ảnh -> 200 đúng byte, đúng Content-Type, Cache-Control private no-store, không lộ đường dẫn; không audit")
    void ownerStudentGetsFileWithSecureHeaders() throws Exception {
        Event event = event(ownerId);
        StoredEvidence ev = evidence(event.getId(), student1Id);

        MvcResult result = fetch(token("sv001"), ev.id())
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Pragma", "no-cache"))
                .andExpect(header().string("Content-Disposition",
                        "inline; filename=\"evidence-" + ev.id() + ".png\""))
                .andReturn();

        String cacheControl = result.getResponse().getHeader("Cache-Control");
        assertThat(cacheControl).contains("private").contains("no-store").doesNotContain("public");
        assertThat(result.getResponse().getContentAsByteArray()).isEqualTo(ev.content());
        // Không lộ thư mục lưu trữ vật lý trong header (tên tệp chỉ là evidence-<id>.<ext>).
        String storageRoot = Path.of(storageDir).toAbsolutePath().normalize().toString();
        for (String name : result.getResponse().getHeaderNames()) {
            assertThat(result.getResponse().getHeader(name))
                    .doesNotContain(storageRoot).doesNotContain("\\");
        }
        assertThat(viewAudits(ev.id())).isZero();
    }

    @Test
    @DisplayName("2. JPEG trả image/jpeg và tên tệp .jpg")
    void jpegEvidenceServedAsJpeg() throws Exception {
        Event event = event(ownerId);
        StoredEvidence ev = evidence(event.getId(), student1Id, student1Id, "jpg");

        fetch(token("sv001"), ev.id())
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("Content-Disposition", "inline; filename=\"evidence-" + ev.id() + ".jpg\""));
    }

    @Test
    @DisplayName("3. EVENT_OWNER chủ sự kiện xem -> 200, ghi audit EVIDENCE_FILE_VIEWED với vai trò EVENT_OWNER")
    void eventOwnerCanViewAndIsAudited() throws Exception {
        Event event = event(ownerId);
        StoredEvidence ev = evidence(event.getId(), student1Id);

        fetch(token("owner01"), ev.id()).andExpect(status().isOk());

        assertThat(jdbcTemplate.queryForMap("""
                SELECT actor_id, actor_role, outcome, target_type, details->>'studentId' AS student_id
                FROM audit_logs WHERE action = 'EVIDENCE_FILE_VIEWED' AND target_id = ?
                """, ev.id().toString()))
                .containsEntry("actor_id", ownerId)
                .containsEntry("actor_role", "EVENT_OWNER")
                .containsEntry("outcome", "SUCCESS")
                .containsEntry("target_type", "ATTENDANCE_EVIDENCE")
                .containsEntry("student_id", student1Id.toString());
    }

    @Test
    @DisplayName("4. BCS được phân công đúng lớp xem -> 200, audit vai trò CLASS_REPRESENTATIVE")
    void assignedClassRepresentativeCanView() throws Exception {
        Event event = event(ownerId);
        StoredEvidence ev = evidence(event.getId(), student1Id);

        fetch(bcsToken(class1Id, null), ev.id()).andExpect(status().isOk());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT actor_role FROM audit_logs WHERE action = 'EVIDENCE_FILE_VIEWED' AND target_id = ?",
                String.class, ev.id().toString())).isEqualTo("CLASS_REPRESENTATIVE");
    }

    @Test
    @DisplayName("5. CVHT đúng lớp và SV có đơn gán CVHT cho sự kiện -> 200")
    void cvhtWithAppealCanView() throws Exception {
        Event event = event(ownerId);
        StoredEvidence ev = evidence(event.getId(), student1Id);
        assignCvht(class1Id);
        appeal(event.getId(), student1Id, "CVHT");

        fetch(token("cvht01"), ev.id()).andExpect(status().isOk());
        assertThat(viewAudits(ev.id())).isEqualTo(1);
    }

    // ------------------------------------------------------------------ QE-163: phủ định

    @Test
    @DisplayName("6. Chưa đăng nhập -> 401; SYSTEM_ADMIN -> 403")
    void anonymousAndAdminRejected() throws Exception {
        Event event = event(ownerId);
        StoredEvidence ev = evidence(event.getId(), student1Id);

        mockMvc.perform(get("/api/v1/review/evidences/" + ev.id() + "/file"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        fetch(token("admin01"), ev.id())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(viewAudits(ev.id())).isZero();
    }

    @Test
    @DisplayName("7. SV khác (cùng lớp/khác lớp) và người nộp hộ -> 404 như id không tồn tại")
    void otherStudentsAndProxySubmitterGetNotFound() throws Exception {
        Event event = event(ownerId);
        StoredEvidence own = evidence(event.getId(), student1Id);
        StoredEvidence proxied = evidence(event(ownerId).getId(), student1Id, student2Id, "png");

        expectNotFound(token("sv002"), own.id());
        expectNotFound(token("sv003"), own.id());
        expectNotFound(token("sv002"), proxied.id());
        expectNotFound(token("sv001"), UUID.randomUUID());
    }

    @Test
    @DisplayName("8. EVENT_OWNER không sở hữu sự kiện -> 404")
    void otherOwnerGetsNotFound() throws Exception {
        Event event = event(owner2Id);
        StoredEvidence ev = evidence(event.getId(), student1Id);

        expectNotFound(token("owner01"), ev.id());
        fetch(token("owner02"), ev.id()).andExpect(status().isOk());
    }

    @Test
    @DisplayName("9. BCS sai lớp, phân công đã thu hồi, hoặc chưa được phân công -> 404")
    void classRepresentativeOutOfScopeGetsNotFound() throws Exception {
        Event event = event(ownerId);
        StoredEvidence ev = evidence(event.getId(), student1Id);

        expectNotFound(bcsToken(null, null), ev.id());
        expectNotFound(bcsToken(class2Id, null), ev.id());
        expectNotFound(bcsToken(class1Id, Instant.now().minus(1, ChronoUnit.DAYS)), ev.id());
        assertThat(viewAudits(ev.id())).isZero();
    }

    @Test
    @DisplayName("10. CVHT: đúng lớp nhưng không có đơn, có đơn gán EVENT_OWNER, hoặc sai lớp -> 404")
    void cvhtOutOfScopeGetsNotFound() throws Exception {
        Event event = event(ownerId);
        StoredEvidence ev = evidence(event.getId(), student1Id);
        String cvhtToken = token("cvht01");

        assignCvht(class1Id);
        expectNotFound(cvhtToken, ev.id());

        appeal(event.getId(), student1Id, "EVENT_OWNER");
        expectNotFound(cvhtToken, ev.id());

        Event event2 = event(ownerId);
        StoredEvidence otherClass = evidence(event2.getId(), userId("sv003"));
        appeal(event2.getId(), userId("sv003"), "CVHT");
        expectNotFound(cvhtToken, otherClass.id());
    }

    @Test
    @DisplayName("11. Minh chứng đã xóa bản online (deleted_at) hoặc mất tệp trong kho -> 404 cho cả chính chủ")
    void deletedOrMissingFileGetsNotFound() throws Exception {
        Event event = event(ownerId);
        StoredEvidence deleted = evidence(event.getId(), student1Id);
        jdbcTemplate.update("UPDATE attendance_evidences SET deleted_at = now() WHERE id = ?", deleted.id());
        StoredEvidence missing = evidence(event(ownerId).getId(), student1Id);
        evidenceStoragePort.delete(missing.storageKey());

        expectNotFound(token("sv001"), deleted.id());
        expectNotFound(token("owner01"), deleted.id());
        expectNotFound(token("sv001"), missing.id());
    }

    @Test
    @DisplayName("12. id sai định dạng -> 400, không lộ thông tin tệp")
    void malformedIdIsBadRequest() throws Exception {
        mockMvc.perform(get("/api/v1/review/evidences/not-a-uuid/file")
                        .header("Authorization", "Bearer " + token("sv001")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("13. CVHT có đơn gán CVHT nhưng phân công lớp đã thu hồi -> 404")
    void cvhtWithRevokedAssignmentGetsNotFound() throws Exception {
        Event event = event(ownerId);
        StoredEvidence ev = evidence(event.getId(), userId("sv003"));
        appeal(event.getId(), userId("sv003"), "CVHT");
        assignCvht(class2Id, Instant.now().minus(1, ChronoUnit.DAYS));

        expectNotFound(token("cvht01"), ev.id());
        assertThat(viewAudits(ev.id())).isZero();
    }

    @Test
    @DisplayName("14. mime_type ngoài JPEG/PNG -> application/octet-stream, Content-Disposition attachment .bin")
    void unknownMimeTypeIsServedAsBinaryAttachment() throws Exception {
        Event event = event(ownerId);
        StoredEvidence ev = evidence(event.getId(), student1Id, student1Id, "png", "image/gif");

        fetch(token("sv001"), ev.id())
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/octet-stream"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"evidence-" + ev.id() + ".bin\""))
                .andExpect(header().string("Cache-Control", containsString("no-store")));
    }
}
