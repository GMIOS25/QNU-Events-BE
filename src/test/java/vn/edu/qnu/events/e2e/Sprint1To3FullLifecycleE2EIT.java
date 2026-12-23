package vn.edu.qnu.events.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.attendance.OfflineSyncService;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.importer.export.EventAttendanceExportWriter;
import vn.edu.qnu.events.registration.NoShowRestrictionService;
import vn.edu.qnu.events.registration.NoShowRestrictionService.EventRunResult;
import vn.edu.qnu.events.student.OrgClassRepository;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-51 [QA-E2E] (NFR-QUAL-009):
 * Kiểm thử tích hợp End-to-End toàn luồng Sprint 1–3 trên PostgreSQL 17 thật với JWT thật từ {@link AuthService}:
 * Tạo sự kiện → Chỉnh sửa → Xem trước &amp; Công bố → Đăng ký / Hàng chờ / Hủy tự đôn →
 * Điểm danh (Dynamic QR, GPS, Evidence JPEG/PNG, Proxy, Offline QR/GPS/Evidence Sync) →
 * Duyệt minh chứng BCS → Khiếu nại 2 vòng (CVHT → Owner) &amp; NO_SHOW_WAIVER →
 * Xử lý No-show &amp; Chế tài 7 ngày / Tạm dừng / Gỡ chế tài →
 * Xuất báo cáo CSV/XLSX (BOM, 15 cột chuẩn, lọc, đối soát, 0 rò rỉ PII) →
 * Quản trị tài khoản, Credential Link, Import Danh mục/SV &amp; Nhật ký kiểm toán.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class Sprint1To3FullLifecycleE2EIT {

    private static final String DEMO_PASSWORD = "Demo@12345";
    private static final double QNU_LAT = 13.758900;
    private static final double QNU_LNG = 109.218300;
    private static final int DEFAULT_GPS_RADIUS = 60;

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthService authService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private OrgClassRepository orgClassRepository;
    @Autowired private EvidenceStoragePort evidenceStoragePort;
    @Autowired private NoShowRestrictionService noShowRestrictionService;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private UUID k49Class1Id;
    private UUID admin01Id;
    private String owner01Token;
    private String admin01Token;

    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdBcsAssignmentIds = new ArrayList<>();
    private final List<UUID> createdAdvisorAssignmentIds = new ArrayList<>();
    private final List<UUID> createdClassIds = new ArrayList<>();
    private final List<UUID> createdIntakeProgramIds = new ArrayList<>();
    private final List<UUID> createdSpecializationIds = new ArrayList<>();
    private final List<UUID> createdDepartmentIds = new ArrayList<>();
    private final List<String> createdStorageKeys = new ArrayList<>();

    @BeforeEach
    void setUp() {
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        admin01Id = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE login_id = 'admin01'", UUID.class);
        // Đăng nhập mỗi tài khoản demo tối đa 1 lần / test để không chạm giới hạn MAX_ACTIVE_SESSIONS = 5
        owner01Token = loginToken("owner01", DEMO_PASSWORD);
        admin01Token = loginToken("admin01", DEMO_PASSWORD);
    }

    @AfterEach
    void tearDown() {
        for (UUID eventId : createdEventIds) {
            List<String> keys = jdbcTemplate.queryForList(
                    "SELECT storage_key FROM attendance_evidences WHERE event_id = ?", String.class, eventId);
            createdStorageKeys.addAll(keys);
            jdbcTemplate.update("DELETE FROM student_restrictions WHERE source_event_id = ?", eventId);
            jdbcTemplate.update("UPDATE appeals SET parent_appeal_id = NULL WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM appeals WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM attendance_evidences WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM attendance_attempts WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM attendances WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM registrations WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM event_pools WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM event_audience WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM notifications WHERE payload->>'eventId' = ?", eventId.toString());
            jdbcTemplate.update("DELETE FROM outbox_events WHERE payload->>'eventId' = ?", eventId.toString());
            jdbcTemplate.update("DELETE FROM events WHERE id = ?", eventId);
        }
        createdEventIds.clear();

        for (String key : createdStorageKeys) {
            if (key != null && !key.isBlank()) {
                try {
                    evidenceStoragePort.delete(key);
                } catch (RuntimeException ignored) {
                }
            }
        }
        createdStorageKeys.clear();

        for (UUID id : createdBcsAssignmentIds) {
            jdbcTemplate.update("DELETE FROM bcs_class_assignment WHERE id = ?", id);
        }
        createdBcsAssignmentIds.clear();

        for (UUID id : createdAdvisorAssignmentIds) {
            jdbcTemplate.update("DELETE FROM advisor_class_assignment WHERE id = ?", id);
        }
        createdAdvisorAssignmentIds.clear();

        for (UUID uid : createdUserIds) {
            jdbcTemplate.update("DELETE FROM student_restrictions WHERE student_id = ? OR lifted_by = ?", uid, uid);
            jdbcTemplate.update("DELETE FROM student_profile WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM credential_tokens WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM auth_session WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM notifications WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM bcs_class_assignment WHERE user_id = ? OR assigned_by = ?", uid, uid);
            jdbcTemplate.update("DELETE FROM advisor_class_assignment WHERE user_id = ? OR assigned_by = ?", uid, uid);
            jdbcTemplate.update("DELETE FROM user_role WHERE user_id = ?", uid);
            // Bảo toàn audit_logs (trigger bất biến): user bị ghim sẽ khóa và gỡ FK lớp/đơn vị để không chặn xóa org_class/org_department
            int deleted = jdbcTemplate.update(
                    "DELETE FROM app_user WHERE id = ? AND NOT EXISTS (SELECT 1 FROM audit_logs WHERE actor_id = ?)",
                    uid, uid
            );
            if (deleted == 0) {
                jdbcTemplate.update(
                        "UPDATE app_user SET class_id = NULL, unit_id = NULL, status = 'LOCKED' WHERE id = ?",
                        uid
                );
            }
        }
        createdUserIds.clear();

        for (UUID classId : createdClassIds) {
            jdbcTemplate.update("DELETE FROM event_audience WHERE class_id = ?", classId);
            jdbcTemplate.update("DELETE FROM org_class WHERE id = ? AND NOT EXISTS (SELECT 1 FROM app_user WHERE class_id = ?)",
                    classId, classId);
        }
        createdClassIds.clear();

        for (UUID intakeId : createdIntakeProgramIds) {
            jdbcTemplate.update("DELETE FROM intake_program WHERE id = ?", intakeId);
        }
        createdIntakeProgramIds.clear();

        for (UUID specId : createdSpecializationIds) {
            jdbcTemplate.update("DELETE FROM org_specialization WHERE id = ?", specId);
        }
        createdSpecializationIds.clear();

        for (UUID deptId : createdDepartmentIds) {
            jdbcTemplate.update(
                    "DELETE FROM org_department WHERE id = ? AND NOT EXISTS (SELECT 1 FROM app_user WHERE unit_id = ?)",
                    deptId, deptId
            );
        }
        createdDepartmentIds.clear();
    }

    // =========================================================================
    // E2E-01: Master Full Lifecycle Journey (Sprint 1 -> Sprint 3)
    // =========================================================================
    @Test
    @DisplayName("E2E-01: Toàn luồng Tạo → Sửa → Công bố → Đăng ký/Waitlist/Hủy → QR/Evidence/Offline → Duyệt BCS → Khiếu nại 2 vòng → No-show/Phạt/Waiver/Gỡ → Export CSV/XLSX & Audit")
    void e2e01_masterFullJourney_createRegisterWaitlistAttendEvidenceAppealNoShowLiftExportAndAudit() throws Exception {
        String tag = shortTag();

        // 0. Tạo và phân công BCS (dual-role) + CVHT + 6 sinh viên tạm (svA..svF) trên K49CNTT1
        AppUser bcs = createTempUser("e2e_bcs_" + tag, Set.of("STUDENT", "CLASS_REPRESENTATIVE"), k49Class1Id, null);
        AppUser cvht = createTempUser("e2e_cvht_" + tag, Set.of("CVHT"), null, null);
        assignBcs(bcs.getId(), k49Class1Id);
        assignAdvisor(cvht.getId(), k49Class1Id);
        String bcsToken = loginToken(bcs.getLoginId(), DEMO_PASSWORD);
        String cvhtToken = loginToken(cvht.getLoginId(), DEMO_PASSWORD);

        AppUser svA = createTempUser("e2e_sva_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        AppUser svB = createTempUser("e2e_svb_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        AppUser svC = createTempUser("e2e_svc_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        AppUser svD = createTempUser("e2e_svd_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        AppUser svE = createTempUser("e2e_sve_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        AppUser svF = createTempUser("e2e_svf_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        String tA = loginToken(svA.getLoginId(), DEMO_PASSWORD);
        String tB = loginToken(svB.getLoginId(), DEMO_PASSWORD);
        String tC = loginToken(svC.getLoginId(), DEMO_PASSWORD);
        String tD = loginToken(svD.getLoginId(), DEMO_PASSWORD);
        String tE = loginToken(svE.getLoginId(), DEMO_PASSWORD);
        String tF = loginToken(svF.getLoginId(), DEMO_PASSWORD);

        // 1. Owner tạo DRAFT, chỉnh sửa optimistic lock, xem trước & công bố
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant startAt = now.plus(36, ChronoUnit.HOURS);
        Instant endAt = startAt.plus(3, ChronoUnit.HOURS);
        String initialTitle = "[QE51-E2E] Master Journey Draft " + tag;
        Map<String, Object> createPayload = eventPayload(
                initialTitle, "Hội trường A - QNU", startAt, endAt,
                startAt.minus(2, ChronoUnit.HOURS), startAt.minus(15, ChronoUnit.MINUTES), endAt.plus(30, ChronoUnit.MINUTES),
                "DYNAMIC_QR", 5, 10, true, List.of(poolAll(5))
        );

        UUID eventId = createDraftEvent(owner01Token, createPayload);

        String finalTitle = "[QE51-E2E] Master Journey " + tag;
        Map<String, Object> editPayload = new LinkedHashMap<>(createPayload);
        editPayload.put("title", finalTitle);
        editPayload.put("description", "Cập nhật mô tả E2E trước khi công bố");
        editPayload.put("version", 0);

        mockMvc.perform(put("/api/v1/events/" + eventId)
                        .header("Authorization", bearer(owner01Token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editPayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.title").value(finalTitle));

        previewAndPublish(owner01Token, eventId, 1);

        // Xác nhận hiển thị trên /api/v1/events/calendar cho Owner, CVHT và Student
        String calFrom = now.minus(1, ChronoUnit.HOURS).toString();
        String calTo = now.plus(5, ChronoUnit.DAYS).toString();
        for (String roleToken : List.of(owner01Token, cvhtToken, tA)) {
            MvcResult calRes = mockMvc.perform(get("/api/v1/events/calendar")
                            .param("view", "WEEK")
                            .param("from", calFrom)
                            .param("to", calTo)
                            .header("Authorization", bearer(roleToken)))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(calRes.getResponse().getContentAsString()).contains(eventId.toString());
        }

        // 2. Đăng ký quota=5, waitlist FIFO, hủy >12h tự đôn suất
        for (String token : List.of(tA, tB, tC, tD, tE)) {
            registerStudent(token, eventId, "REGISTERED");
        }
        JsonNode regF = registerStudent(tF, eventId, "WAITING_LIST");
        assertThat(regF.path("waitOrder").asInt()).isEqualTo(1);

        mockMvc.perform(delete("/api/v1/events/" + eventId + "/registrations/me")
                        .header("Authorization", bearer(tE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(get("/api/v1/events/" + eventId + "/registrations/me")
                        .header("Authorization", bearer(tF)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        mockMvc.perform(get("/api/v1/events/" + eventId + "/participants")
                        .header("Authorization", bearer(owner01Token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counters.registered").value(5))
                .andExpect(jsonPath("$.counters.waitingList").value(0));

        // 3. Chuyển cửa sổ điểm danh đang mở (để evidence_deadline = NULL phục vụ test No-show 24h sau)
        shiftEventTimes(eventId,
                now.minus(30, ChronoUnit.MINUTES),
                now.plus(2, ChronoUnit.HOURS),
                now.minus(40, ChronoUnit.MINUTES),
                now.minus(30, ChronoUnit.MINUTES),
                now.plus(2, ChronoUnit.HOURS),
                null);

        // 3a. svA: Dynamic QR -> ACCEPTED
        String qrToken = fetchQrToken(owner01Token, eventId);
        mockMvc.perform(post("/api/v1/events/" + eventId + "/attendance/qr")
                        .header("Authorization", bearer(tA))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", qrToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // 3b. svB: Evidence JPEG -> PENDING -> BCS xem file proxy (no-store) & duyệt -> ACCEPTED
        JsonNode evB = uploadEvidence(tB, eventId, "svb.jpg", "image/jpeg", createValidImageBytes("jpg", 48, 48));
        String evBId = evB.path("evidenceId").asText();
        assertThat(evB.path("status").asText()).isEqualTo("PENDING");

        mockMvc.perform(get("/api/v1/review/evidences/" + evBId + "/file")
                        .header("Authorization", bearer(bcsToken)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Type", containsString("image/jpeg")));

        mockMvc.perform(post("/api/v1/review/evidences/" + evBId + "/approve")
                        .header("Authorization", bearer(bcsToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("note", "Ảnh rõ nét"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // 3c. svC: Evidence PNG -> PENDING -> BCS từ chối -> REJECTED
        JsonNode evC = uploadEvidence(tC, eventId, "svc.png", "image/png", createValidImageBytes("png", 48, 48));
        String evCId = evC.path("evidenceId").asText();
        String evCAttId = evC.path("attendanceId").asText();
        mockMvc.perform(post("/api/v1/review/evidences/" + evCId + "/reject")
                        .header("Authorization", bearer(bcsToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Ảnh bị mờ không rõ khuôn mặt"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        // 3d. svF: Offline Sync OFFLINE_QR + kiểm chứng replay idempotent
        String qrTokenF = fetchQrToken(owner01Token, eventId);
        String clientAttemptF = "off-qr-" + UUID.randomUUID();
        String qrShaF = OfflineSyncService.computeQrPayloadSha256(eventId, qrTokenF);
        Map<String, Object> offlineQrBatch = Map.of("items", List.of(Map.of(
                "clientAttemptId", clientAttemptF,
                "payloadSha256", qrShaF,
                "method", "OFFLINE_QR",
                "capturedAt", Instant.now().minus(2, ChronoUnit.SECONDS).toString(),
                "token", qrTokenF
        )));
        String batchKeyF = "batch-" + UUID.randomUUID();

        mockMvc.perform(post("/api/v1/events/" + eventId + "/attendance/offline-sync")
                        .header("Authorization", bearer(tF))
                        .header("Idempotency-Key", batchKeyF)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(offlineQrBatch)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("ACCEPTED"))
                .andExpect(jsonPath("$.results[0].replayed").value(false));

        // Replay cùng clientAttemptId -> replayed=true, không nhân đôi bản ghi attendances
        mockMvc.perform(post("/api/v1/events/" + eventId + "/attendance/offline-sync")
                        .header("Authorization", bearer(tF))
                        .header("Idempotency-Key", "batch-replay-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(offlineQrBatch)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("ACCEPTED"))
                .andExpect(jsonPath("$.results[0].replayed").value(true));

        Integer svFAttCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attendances WHERE event_id = ? AND student_id = ? AND status = 'ACCEPTED'",
                Integer.class, eventId, svF.getId());
        assertThat(svFAttCount).isEqualTo(1);

        // 4. Đóng cửa sổ điểm danh (2h trước) -> svC khiếu nại 2 vòng: CVHT bác Vòng 1 -> Owner duyệt Vòng 2
        shiftEventTimes(eventId,
                now.minus(4, ChronoUnit.HOURS),
                now.minus(2, ChronoUnit.HOURS),
                now.minus(5, ChronoUnit.HOURS),
                now.minus(4, ChronoUnit.HOURS),
                now.minus(2, ChronoUnit.HOURS),
                null);

        JsonNode r1 = jsonOf(mockMvc.perform(post("/api/v1/events/" + eventId + "/appeals")
                        .header("Authorization", bearer(tC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "EVIDENCE_REJECTED",
                                "reason", "Em xin bổ sung bằng chứng đã tham dự buổi hội thảo đầy đủ.",
                                "attendanceId", evCAttId))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.round").value(1))
                .andExpect(jsonPath("$.assignedRole").value("CVHT"))
                .andReturn());
        String r1Id = r1.path("id").asText();

        mockMvc.perform(post("/api/v1/advisor/appeals/" + r1Id + "/decide")
                        .header("Authorization", bearer(cvhtToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "REJECTED",
                                "note", "Chưa đủ căn cứ, cần Ban tổ chức đối chiếu danh sách ký tay."))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        JsonNode r2 = jsonOf(mockMvc.perform(post("/api/v1/appeals/" + r1Id + "/escalate")
                        .header("Authorization", bearer(tC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "reason", "Em xin phúc khảo lên Ban tổ chức để kiểm tra danh sách ký tên giấy."))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.round").value(2))
                .andExpect(jsonPath("$.assignedRole").value("EVENT_OWNER"))
                .andReturn());
        String r2Id = r2.path("id").asText();

        mockMvc.perform(post("/api/v1/owner/appeals/" + r2Id + "/decide")
                        .header("Authorization", bearer(owner01Token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "ACCEPTED",
                                "note", "Đã xác nhận sinh viên có ký tên trong danh sách giấy."))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // Kiểm tra lịch sử svC đã chuyển ACCEPTED với khiếu nại vòng 2
        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", bearer(tC)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.content[0].appealRound").value(2))
                .andExpect(jsonPath("$.content[0].appealStatus").value("ACCEPTED"));

        // 5. Lùi attendance_close_at > 24h -> chạy job NoShowRestrictionService thật -> phạt svD (svA/B/C/F miễn)
        shiftEventTimes(eventId,
                now.minus(28, ChronoUnit.HOURS),
                now.minus(25, ChronoUnit.HOURS),
                now.minus(29, ChronoUnit.HOURS),
                now.minus(28, ChronoUnit.HOURS),
                now.minus(26, ChronoUnit.HOURS),
                null);

        EventRunResult noShowResult = noShowRestrictionService.processEvent(eventId);
        assertThat(noShowResult.processed()).isTrue();
        assertThat(noShowResult.penalizedCount()).isEqualTo(1);
        assertThat(noShowResult.excludedCount()).isEqualTo(4);

        JsonNode svDRestrictions = jsonOf(mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", bearer(tD)))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(svDRestrictions).hasSize(1);
        String restrictionId = svDRestrictions.get(0).path("id").asText();
        assertThat(svDRestrictions.get(0).path("status").asText()).isEqualTo("ACTIVE");
        assertThat(svDRestrictions.get(0).path("sourceEventId").asText()).isEqualTo(eventId.toString());

        // Tạo sự kiện mới event2 -> svD bị chặn 403 STUDENT_PENALIZED
        UUID event2Id = createAndPublishEvent(owner01Token, eventPayload(
                "[QE51-E2E] Target Blocked " + tag, "Hội trường B",
                now.plus(48, ChronoUnit.HOURS), now.plus(50, ChronoUnit.HOURS),
                now.plus(46, ChronoUnit.HOURS), now.plus(47, ChronoUnit.HOURS), now.plus(51, ChronoUnit.HOURS),
                "DYNAMIC_QR", 20, 5, true, List.of()
        ));

        mockMvc.perform(post("/api/v1/events/" + event2Id + "/registrations")
                        .header("Authorization", bearer(tD))
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STUDENT_PENALIZED"))
                .andExpect(jsonPath("$.details.restrictionId").value(restrictionId))
                .andExpect(jsonPath("$.details.sourceEventId").value(eventId.toString()))
                .andExpect(jsonPath("$.details.bannedUntil").isNotEmpty());

        // svD nộp NO_SHOW_WAIVER -> chế tài PAUSED -> đăng ký event2 thành công
        JsonNode waiver = jsonOf(mockMvc.perform(post("/api/v1/events/" + eventId + "/appeals")
                        .header("Authorization", bearer(tD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "NO_SHOW_WAIVER",
                                "reason", "Em bị bệnh đột xuất nên không thể tham dự, xin Ban tổ chức xem xét."))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assignedRole").value("EVENT_OWNER"))
                .andReturn());
        String waiverId = waiver.path("id").asText();

        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", bearer(tD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("PAUSED"));

        registerStudent(tD, event2Id, "REGISTERED");

        // Owner bác NO_SHOW_WAIVER -> chế tài tiếp tục ACTIVE -> Owner gỡ thủ công -> LIFTED
        mockMvc.perform(post("/api/v1/owner/appeals/" + waiverId + "/decide")
                        .header("Authorization", bearer(owner01Token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "REJECTED",
                                "note", "Chưa kèm giấy xác nhận y tế."))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", bearer(tD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("ACTIVE"));

        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", bearer(owner01Token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Đã bổ sung giấy tờ xác nhận hợp lệ."))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LIFTED"));

        mockMvc.perform(get("/api/v1/me/restrictions")
                        .header("Authorization", bearer(tD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        // 6. Export CSV (Owner) & XLSX (Admin) + đối soát 15 cột chuẩn & 0 rò rỉ PII/GPS/storageKey
        MvcResult csvFullRes = mockMvc.perform(get("/api/v1/events/" + eventId + "/export")
                        .param("format", "csv")
                        .header("Authorization", bearer(owner01Token)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Export-Row-Count", "6"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn();

        byte[] csvBytes = csvFullRes.getResponse().getContentAsByteArray();
        assertThat(csvBytes).hasSizeGreaterThan(3);
        assertThat(csvBytes[0]).isEqualTo((byte) 0xEF);
        assertThat(csvBytes[1]).isEqualTo((byte) 0xBB);
        assertThat(csvBytes[2]).isEqualTo((byte) 0xBF);

        String csvText = new String(csvBytes, 3, csvBytes.length - 3, StandardCharsets.UTF_8);
        assertThat(csvText).doesNotContain("storage_key", "passwordHash", "gpsLat", "gpsLng", "idCard");
        try (CSVParser parser = CSVFormat.RFC4180.builder().setHeader().setSkipHeaderRecord(true).build()
                .parse(new StringReader(csvText))) {
            assertThat(parser.getHeaderNames()).isEqualTo(EventAttendanceExportWriter.HEADERS);
            List<CSVRecord> records = parser.getRecords();
            assertThat(records).hasSize(6);
            long acceptedRows = records.stream().filter(r -> "ACCEPTED".equals(r.get("Trạng thái điểm danh"))).count();
            long noShowRows = records.stream().filter(r -> "NO_SHOW".equals(r.get("Trạng thái đăng ký"))).count();
            long cancelledRows = records.stream().filter(r -> "CANCELLED".equals(r.get("Trạng thái đăng ký"))).count();
            assertThat(acceptedRows).isEqualTo(4);
            assertThat(noShowRows).isEqualTo(1);
            assertThat(cancelledRows).isEqualTo(1);
        }

        mockMvc.perform(get("/api/v1/events/" + eventId + "/export")
                        .param("format", "csv")
                        .param("status", "REGISTERED")
                        .param("attendance", "ACCEPTED")
                        .header("Authorization", bearer(owner01Token)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Export-Row-Count", "4"));

        // Admin chọn sự kiện & xuất XLSX
        mockMvc.perform(get("/api/v1/admin/exports/events")
                        .param("q", finalTitle)
                        .header("Authorization", bearer(admin01Token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(eventId.toString()));

        MvcResult xlsxRes = mockMvc.perform(get("/api/v1/events/" + eventId + "/export")
                        .param("format", "xlsx")
                        .header("Authorization", bearer(admin01Token)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Export-Row-Count", "6"))
                .andReturn();

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxRes.getResponse().getContentAsByteArray()))) {
            Sheet sheet = wb.getSheetAt(0);
            assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(7); // 1 header + 6 rows
            Row headerRow = sheet.getRow(0);
            for (int i = 0; i < EventAttendanceExportWriter.HEADERS.size(); i++) {
                assertThat(headerRow.getCell(i).getStringCellValue()).isEqualTo(EventAttendanceExportWriter.HEADERS.get(i));
            }
        }

        // 7. Admin tra cứu Audit Logs xác nhận đầy đủ hành động vòng đời
        JsonNode auditActions = jsonOf(mockMvc.perform(get("/api/v1/admin/audit-logs/actions")
                        .header("Authorization", bearer(admin01Token)))
                .andExpect(status().isOk())
                .andReturn());
        List<String> recordedActions = new ArrayList<>();
        auditActions.forEach(node -> recordedActions.add(node.asText()));
        assertThat(recordedActions).contains(
                "EVENT_PUBLISH",
                "EVIDENCE_APPROVE",
                "EVIDENCE_REJECT",
                "APPEAL_SUBMITTED",
                "APPEAL_ESCALATED",
                "APPEAL_DECIDED",
                "NO_SHOW_APPLY",
                "RESTRICTION_LIFT",
                "EVENT_EXPORT"
        );
    }

    // =========================================================================
    // E2E-02: GPS Online + Offline GPS + Offline Evidence Late Sync -> Review -> Export
    // =========================================================================
    @Test
    @DisplayName("E2E-02: Sự kiện GPS — GPS ngoài/trong bán kính + Offline GPS & Offline Evidence late sync (<=24h) → BCS duyệt → Export")
    void e2e02_gpsOnlineAndOfflineGpsAndOfflineEvidenceSyncToBcsReviewAndExport() throws Exception {
        String tag = shortTag();
        AppUser bcs = createTempUser("e2e_gbcs_" + tag, Set.of("CLASS_REPRESENTATIVE"), k49Class1Id, null);
        assignBcs(bcs.getId(), k49Class1Id);
        String bcsToken = loginToken(bcs.getLoginId(), DEMO_PASSWORD);

        AppUser sv1 = createTempUser("e2e_g1_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        AppUser sv2 = createTempUser("e2e_g2_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        AppUser sv3 = createTempUser("e2e_g3_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        String t1 = loginToken(sv1.getLoginId(), DEMO_PASSWORD);
        String t2 = loginToken(sv2.getLoginId(), DEMO_PASSWORD);
        String t3 = loginToken(sv3.getLoginId(), DEMO_PASSWORD);

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Map<String, Object> payload = eventPayload(
                "[QE51-E2E] GPS & Offline " + tag, "Sân trường QNU",
                now.minus(10, ChronoUnit.MINUTES), now.plus(2, ChronoUnit.HOURS),
                now.plus(30, ChronoUnit.MINUTES), now.minus(10, ChronoUnit.MINUTES), now.plus(2, ChronoUnit.HOURS),
                "GPS", 10, 5, true, List.of()
        );
        payload.put("gpsLat", QNU_LAT);
        payload.put("gpsLng", QNU_LNG);
        payload.put("allowedRadiusMeters", DEFAULT_GPS_RADIUS);

        UUID eventId = createAndPublishEvent(owner01Token, payload);
        registerStudent(t1, eventId, "REGISTERED");
        registerStudent(t2, eventId, "REGISTERED");
        registerStudent(t3, eventId, "REGISTERED");

        // sv1: GPS ngoài bán kính -> 422 GPS_OUT_OF_RANGE (không lộ suspiciousFlag), trong bán kính -> 200 ACCEPTED
        MvcResult outRes = mockMvc.perform(post("/api/v1/events/" + eventId + "/attendance/gps")
                        .header("Authorization", bearer(t1))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "latitude", 13.770000, "longitude", 109.230000, "accuracyMeters", 12.0))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("GPS_OUT_OF_RANGE"))
                .andExpect(jsonPath("$.details.attemptCount").value(1))
                .andReturn();
        assertThat(outRes.getResponse().getContentAsString()).doesNotContain("suspiciousFlag");

        mockMvc.perform(post("/api/v1/events/" + eventId + "/attendance/gps")
                        .header("Authorization", bearer(t1))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "latitude", QNU_LAT + 0.00004, "longitude", QNU_LNG + 0.00002, "accuracyMeters", 8.0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // Lùi attendance_close_at về 1h trước (vẫn trong cửa sổ đồng bộ muộn 24h)
        Instant capturedInside = now.minus(2, ChronoUnit.HOURS);
        shiftEventTimes(eventId,
                now.minus(3, ChronoUnit.HOURS),
                now.minus(1, ChronoUnit.HOURS),
                now.minus(4, ChronoUnit.HOURS),
                now.minus(3, ChronoUnit.HOURS),
                now.minus(1, ChronoUnit.HOURS),
                null);

        // sv2: OFFLINE_GPS đồng bộ muộn -> ACCEPTED (isOfflineLateSync=true)
        double lat = QNU_LAT + 0.000040;
        double lng = QNU_LNG + 0.000020;
        double acc = 8.00;
        String gpsSha = OfflineSyncService.computeGpsPayloadSha256(eventId, lat, lng, acc, capturedInside);
        Map<String, Object> gpsBatch = Map.of("items", List.of(Map.of(
                "clientAttemptId", "off-gps-" + UUID.randomUUID(),
                "payloadSha256", gpsSha,
                "method", "OFFLINE_GPS",
                "capturedAt", capturedInside.toString(),
                "latitude", lat,
                "longitude", lng,
                "accuracyMeters", acc
        )));

        mockMvc.perform(post("/api/v1/events/" + eventId + "/attendance/offline-sync")
                        .header("Authorization", bearer(t2))
                        .header("Idempotency-Key", "gps-batch-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(gpsBatch)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("ACCEPTED"))
                .andExpect(jsonPath("$.results[0].isOfflineLateSync").value(true));

        // sv3: Multipart EVIDENCE đồng bộ muộn -> PENDING (isOfflineLateSync=true) -> BCS duyệt ACCEPTED
        byte[] jpegBytes = createValidImageBytes("jpg", 48, 48);
        String evSha = OfflineSyncService.computeEvidencePayloadSha256(jpegBytes);
        String evAttemptId = "off-ev-" + UUID.randomUUID().toString().substring(0, 12);
        String partName = "file_" + evAttemptId;
        String payloadJson = objectMapper.writeValueAsString(Map.of("items", List.of(Map.of(
                "clientAttemptId", evAttemptId,
                "payloadSha256", evSha,
                "method", "EVIDENCE",
                "capturedAt", capturedInside.toString(),
                "fileRef", partName
        ))));
        MockMultipartFile payloadPart = new MockMultipartFile(
                "payload", "payload.json", MediaType.APPLICATION_JSON_VALUE, payloadJson.getBytes(StandardCharsets.UTF_8));
        MockMultipartFile filePart = new MockMultipartFile(partName, "offline.jpg", MediaType.IMAGE_JPEG_VALUE, jpegBytes);

        JsonNode offEvRes = jsonOf(mockMvc.perform(multipart("/api/v1/events/" + eventId + "/attendance/offline-sync")
                        .file(payloadPart)
                        .file(filePart)
                        .header("Authorization", bearer(t3))
                        .header("Idempotency-Key", "ev-batch-" + UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("PENDING"))
                .andExpect(jsonPath("$.results[0].isOfflineLateSync").value(true))
                .andReturn());
        String ev3Id = offEvRes.path("results").get(0).path("evidenceId").asText();

        mockMvc.perform(post("/api/v1/review/evidences/" + ev3Id + "/approve")
                        .header("Authorization", bearer(bcsToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("note", "Duyệt ảnh đồng bộ muộn"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // Export CSV lọc method=OFFLINE_GPS (1 dòng) và toàn bộ (3 dòng ACCEPTED)
        mockMvc.perform(get("/api/v1/events/" + eventId + "/export")
                        .param("format", "csv")
                        .param("method", "OFFLINE_GPS")
                        .header("Authorization", bearer(owner01Token)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Export-Row-Count", "1"));

        mockMvc.perform(get("/api/v1/events/" + eventId + "/export")
                        .param("format", "csv")
                        .param("attendance", "ACCEPTED")
                        .header("Authorization", bearer(owner01Token)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Export-Row-Count", "3"));
    }

    // =========================================================================
    // E2E-03: Proxy Evidence Rejected -> Round 1 Appeal Accepted by CVHT
    // =========================================================================
    @Test
    @DisplayName("E2E-03: Điểm danh hộ (Proxy) bị BCS từ chối → SV khiếu nại Vòng 1 → CVHT chấp nhận → ACCEPTED & xuất báo cáo")
    void e2e03_proxyEvidenceRejectedThenRound1AppealAcceptedByCvht() throws Exception {
        String tag = shortTag();
        AppUser bcs = createTempUser("e2e_pbcs_" + tag, Set.of("CLASS_REPRESENTATIVE"), k49Class1Id, null);
        AppUser cvht = createTempUser("e2e_pcv_" + tag, Set.of("CVHT"), null, null);
        assignBcs(bcs.getId(), k49Class1Id);
        assignAdvisor(cvht.getId(), k49Class1Id);
        String bcsToken = loginToken(bcs.getLoginId(), DEMO_PASSWORD);
        String cvhtToken = loginToken(cvht.getLoginId(), DEMO_PASSWORD);

        AppUser svSub = createTempUser("e2e_psub_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        AppUser svTarget = createTempUser("e2e_ptgt_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        String tSub = loginToken(svSub.getLoginId(), DEMO_PASSWORD);
        String tTarget = loginToken(svTarget.getLoginId(), DEMO_PASSWORD);

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        UUID eventId = createAndPublishEvent(owner01Token, eventPayload(
                "[QE51-E2E] Proxy Appeal " + tag, "Hội trường C",
                now.minus(10, ChronoUnit.MINUTES), now.plus(2, ChronoUnit.HOURS),
                now.plus(30, ChronoUnit.MINUTES), now.minus(10, ChronoUnit.MINUTES), now.plus(2, ChronoUnit.HOURS),
                "DYNAMIC_QR", 10, 10, true, List.of()
        ));
        registerStudent(tSub, eventId, "REGISTERED");
        registerStudent(tTarget, eventId, "REGISTERED");

        MockMultipartFile file = new MockMultipartFile("file", "proxy.png", MediaType.IMAGE_PNG_VALUE,
                createValidImageBytes("png", 48, 48));
        JsonNode proxyRes = jsonOf(mockMvc.perform(multipart("/api/v1/events/" + eventId + "/attendance/proxy")
                        .file(file)
                        .param("studentCode", svTarget.getStudentCode())
                        .header("Authorization", bearer(tSub))
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.isProxy").value(true))
                .andReturn());
        String evidenceId = proxyRes.path("evidenceId").asText();
        String attendanceId = proxyRes.path("attendanceId").asText();

        mockMvc.perform(post("/api/v1/review/evidences/" + evidenceId + "/reject")
                        .header("Authorization", bearer(bcsToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Không thấy rõ thẻ sinh viên"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        shiftEventTimes(eventId,
                now.minus(4, ChronoUnit.HOURS), now.minus(2, ChronoUnit.HOURS),
                now.minus(5, ChronoUnit.HOURS), now.minus(4, ChronoUnit.HOURS), now.minus(2, ChronoUnit.HOURS), null);

        JsonNode appeal = jsonOf(mockMvc.perform(post("/api/v1/events/" + eventId + "/appeals")
                        .header("Authorization", bearer(tTarget))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "EVIDENCE_REJECTED",
                                "reason", "Em đã gửi kèm ảnh đối chiếu với lớp trưởng, kính mong thầy cô duyệt.",
                                "attendanceId", attendanceId))))
                .andExpect(status().isCreated())
                .andReturn());

        mockMvc.perform(post("/api/v1/advisor/appeals/" + appeal.path("id").asText() + "/decide")
                        .header("Authorization", bearer(cvhtToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "ACCEPTED", "note", "Đã xác nhận đúng người."))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mockMvc.perform(get("/api/v1/me/history").header("Authorization", bearer(tTarget)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.content[0].activityPoints").value(10));
    }

    // =========================================================================
    // E2E-04: NO_SHOW_WAIVER Accepted -> Lifts Restriction Without Granting Attendance
    // =========================================================================
    @Test
    @DisplayName("E2E-04: Chấp nhận NO_SHOW_WAIVER chỉ gỡ chế tài 7 ngày, KHÔNG ghi nhận điểm danh/điểm")
    void e2e04_noShowWaiverAcceptedLiftsRestrictionWithoutGrantingAttendance() throws Exception {
        String tag = shortTag();
        AppUser sv = createTempUser("e2e_nsw_" + tag, Set.of("STUDENT"), k49Class1Id, null);
        String tSv = loginToken(sv.getLoginId(), DEMO_PASSWORD);

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        UUID event1Id = createAndPublishEvent(owner01Token, eventPayload(
                "[QE51-E2E] Waiver Source " + tag, "Hội trường D",
                now.plus(24, ChronoUnit.HOURS), now.plus(26, ChronoUnit.HOURS),
                now.plus(23, ChronoUnit.HOURS), now.plus(24, ChronoUnit.HOURS), now.plus(26, ChronoUnit.HOURS),
                "DYNAMIC_QR", 10, 8, true, List.of()
        ));
        registerStudent(tSv, event1Id, "REGISTERED");

        shiftEventTimes(event1Id,
                now.minus(28, ChronoUnit.HOURS), now.minus(25, ChronoUnit.HOURS),
                now.minus(29, ChronoUnit.HOURS), now.minus(28, ChronoUnit.HOURS), now.minus(26, ChronoUnit.HOURS), null);

        EventRunResult run = noShowRestrictionService.processEvent(event1Id);
        assertThat(run.penalizedCount()).isEqualTo(1);

        JsonNode waiver = jsonOf(mockMvc.perform(post("/api/v1/events/" + event1Id + "/appeals")
                        .header("Authorization", bearer(tSv))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "NO_SHOW_WAIVER",
                                "reason", "Em nhập viện cấp cứu có giấy xác nhận, xin miễn chế tài cấm đăng ký."))))
                .andExpect(status().isCreated())
                .andReturn());

        mockMvc.perform(post("/api/v1/owner/appeals/" + waiver.path("id").asText() + "/decide")
                        .header("Authorization", bearer(owner01Token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "ACCEPTED", "note", "Chấp nhận miễn phạt."))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mockMvc.perform(get("/api/v1/me/restrictions").header("Authorization", bearer(tSv)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        mockMvc.perform(get("/api/v1/me/history").header("Authorization", bearer(tSv)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].eventId").value(event1Id.toString()))
                .andExpect(jsonPath("$.content[0].registrationStatus").value("NO_SHOW"))
                .andExpect(jsonPath("$.content[0].attendanceStatus").value("NOT_CHECKED_IN"));

        UUID event2Id = createAndPublishEvent(owner01Token, eventPayload(
                "[QE51-E2E] Waiver Allowed " + tag, "Hội trường E",
                now.plus(48, ChronoUnit.HOURS), now.plus(50, ChronoUnit.HOURS),
                now.plus(46, ChronoUnit.HOURS), now.plus(47, ChronoUnit.HOURS), now.plus(51, ChronoUnit.HOURS),
                "DYNAMIC_QR", 10, 5, true, List.of()
        ));
        registerStudent(tSv, event2Id, "REGISTERED");
    }

    // =========================================================================
    // E2E-05: Admin Users, Role Grant, Credential Link, Password Lifecycle & Audit
    // =========================================================================
    @Test
    @DisplayName("E2E-05: Quản trị tài khoản — cấp EVENT_OWNER, phát reset-link, đặt lại MK, đổi MK, khóa/mở khóa & audit")
    void e2e05_adminUsersRoleGrantCredentialLinksPasswordLifecycleAndAudit() throws Exception {
        String tag = shortTag();
        AppUser target = createTempUser("e2e_adm_" + tag, Set.of("STUDENT"), k49Class1Id, null);

        String admDeptCode = String.valueOf(ThreadLocalRandom.current().nextInt(600, 699));
        UUID admDeptId = UUID.randomUUID();
        createdDepartmentIds.add(admDeptId);
        String admDeptCsv = "DepartmentCode,DepartmentId,DepartmentName,Parent,ParentID\n"
                + admDeptCode + "," + admDeptId + ",[" + admDeptCode + "] Khoa E2E Admin,,\n";
        postCsvImport("/api/v1/admin/imports/departments", "dept-adm.csv", admDeptCsv, false);

        JsonNode depts = jsonOf(mockMvc.perform(get("/api/v1/admin/departments")
                        .header("Authorization", bearer(admin01Token)))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(depts.isArray()).isTrue();
        assertThat(depts.size()).isGreaterThan(0);
        boolean foundAdmDept = false;
        for (JsonNode d : depts) {
            if (admDeptId.toString().equals(d.path("id").asText())) {
                foundAdmDept = true;
                break;
            }
        }
        assertThat(foundAdmDept).isTrue();
        String unitId = admDeptId.toString();

        mockMvc.perform(get("/api/v1/admin/users")
                        .param("q", target.getLoginId())
                        .header("Authorization", bearer(admin01Token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(target.getId().toString()));

        mockMvc.perform(post("/api/v1/admin/users/" + target.getId() + "/grant-role")
                        .header("Authorization", bearer(admin01Token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "role", "EVENT_OWNER", "unitId", unitId, "reason", "Bổ nhiệm BTC kiểm thử E2E"))))
                .andExpect(status().isOk());

        JsonNode resetLinkRes = jsonOf(mockMvc.perform(post("/api/v1/admin/users/" + target.getId() + "/reset-link")
                        .header("Authorization", bearer(admin01Token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value("PASSWORD_RESET"))
                .andReturn());
        String link = resetLinkRes.path("link").asText();
        String rawToken = link.substring(link.indexOf("token=") + "token=".length());
        int amp = rawToken.indexOf('&');
        if (amp >= 0) {
            rawToken = rawToken.substring(0, amp);
        }

        String resetPw = "Reset@12345";
        mockMvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", rawToken, "newPassword", resetPw))))
                .andExpect(status().isNoContent());

        String userToken = loginToken(target.getLoginId(), resetPw);
        String changedPw = "Changed@12345";
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header("Authorization", bearer(userToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("currentPassword", resetPw, "newPassword", changedPw))))
                .andExpect(status().isNoContent());

        // Token cũ bị thu hồi sau khi đổi mật khẩu
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", bearer(userToken)))
                .andExpect(status().isUnauthorized());
        String newToken = loginToken(target.getLoginId(), changedPw);
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", bearer(newToken)))
                .andExpect(status().isOk());

        // Khóa & mở khóa
        mockMvc.perform(post("/api/v1/admin/users/" + target.getId() + "/lock")
                        .header("Authorization", bearer(admin01Token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Kiểm thử khóa tài khoản"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.status").value("LOCKED"));

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", bearer(newToken)))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/admin/users/" + target.getId() + "/unlock")
                        .header("Authorization", bearer(admin01Token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Hoàn tất kiểm thử"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.status").value("ACTIVE"));

        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("targetId", target.getId().toString())
                        .header("Authorization", bearer(admin01Token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(org.hamcrest.Matchers.greaterThanOrEqualTo(4)));
    }

    // =========================================================================
    // E2E-06: CSV Import Hierarchy + Synthetic Student -> Publish/Edit/Cancel -> Export
    // =========================================================================
    @Test
    @DisplayName("E2E-06: Import danh mục học vụ 4 bước & SV tổng hợp (0 PII) → Tạo/Sửa/Hủy sự kiện → Export CSV")
    void e2e06_csvImportCatalogAndStudentThenPublishEditCancelAndExport() throws Exception {
        String codeNum = String.valueOf(ThreadLocalRandom.current().nextInt(700, 999));
        String deptCode = codeNum;
        UUID deptId = UUID.randomUUID();
        UUID specId = UUID.randomUUID();
        String specCode = codeNum + "1";
        UUID intakeId = UUID.randomUUID();
        String intakeCode = specCode + "DHCQK49";
        UUID classId = UUID.randomUUID();
        String classCode = "K49_" + specCode + "_E2E";
        String studentCode = "49" + codeNum + "90001";

        createdDepartmentIds.add(deptId);
        createdSpecializationIds.add(specId);
        createdIntakeProgramIds.add(intakeId);
        createdClassIds.add(classId);

        String deptCsv = "DepartmentCode,DepartmentId,DepartmentName,Parent,ParentID\n"
                + deptCode + "," + deptId + ",[" + deptCode + "] Khoa E2E Synthetic,,\n";
        String specCsv = "SpecializationId,DepartmentId,SpecializationCode,SpecializationName,ParentSpecializationId,IsActive,Abbreviation,EnglishName,DepartmentCode\n"
                + specId + "," + deptId + "," + specCode + ",Ngành E2E Synthetic,,true,E2E,Synthetic E2E," + deptCode + "\n";
        String intakeCsv = "IntakeProgramId,IntakeProgramCode,IntakeProgramName,ProgramLevelCode,ProgramLevelName,TrainingModeCode,TrainingModeName,IntakeName,IntakeNo,StartYear,SpecializationId,SpecializationCode,SpecializationName,DepartmentId,DepartmentCode,DepartmentName\n"
                + intakeId + "," + intakeCode + ",Ngành E2E Synthetic,DH,Đại học,CQ,Chính quy,Đại học chính quy K49,49,2026,"
                + specId + "," + specCode + ",Ngành E2E Synthetic," + deptId + "," + deptCode + ",Khoa E2E Synthetic\n";
        String classCsv = "ClassId,ClassCode,ClassStudentName,SpecializationId,SpecializationCode,SpecializationName,DepartmentCode,DepartmentId,FacultyName,IntakeNo,ClassSection,GraduateLevelCode,TrainingModeCode,CourseCode,ObservedStudentCount,InferredSpecializationCode,MatchMethod,NeedsReview\n"
                + classId + "," + classCode + ",Ngành E2E Synthetic K49," + specId + "," + specCode + ",Ngành E2E Synthetic,"
                + deptCode + "," + deptId + ",Khoa E2E Synthetic,49,A,DH,CQ,DHCQK49,1," + specCode + ",exact,false\n";
        String studentCsv = "StudentID,StudentName,LastName,FirstName,Genders,BirthDay,DepartmentCode,DepartmentName,SpecializationCode,SpecializationName,IntakeNo,ClassId,ClassStudentName,Email,IDCard,StudyStatusID,StudyStatusName\n"
                + studentCode + ",Nguyễn Kiểm Thử Mẫu,Nguyễn Kiểm Thử,Mẫu,Nam,01/01/2008," + deptCode + ",Khoa E2E Synthetic,"
                + specCode + ",Ngành E2E Synthetic,49," + classId + ",Ngành E2E Synthetic K49,e2e.syn." + codeNum + "@example.invalid,000000000000,1,Còn học\n";

        // Dry-run + commit theo thứ tự cha -> con
        postCsvImport("/api/v1/admin/imports/departments", "dept.csv", deptCsv, true);
        postCsvImport("/api/v1/admin/imports/departments", "dept.csv", deptCsv, false);
        postCsvImport("/api/v1/admin/imports/specializations", "spec.csv", specCsv, false);
        postCsvImport("/api/v1/admin/imports/intake-programs", "intake.csv", intakeCsv, false);
        postCsvImport("/api/v1/admin/imports/classes", "class.csv", classCsv, false);
        postCsvImport("/api/v1/admin/imports/students", "student.csv", studentCsv, true);
        postCsvImport("/api/v1/admin/imports/students", "student.csv", studentCsv, false);

        UUID importedUserId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE student_code = ?", UUID.class, studentCode);
        assertThat(importedUserId).isNotNull();
        createdUserIds.add(importedUserId);

        // Owner tạo & công bố sự kiện cho lớp mới import, sau đó hủy sự kiện và xác nhận Export vẫn trả 200
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Map<String, Object> payload = eventPayload(
                "[QE51-E2E] Imported Class Event " + codeNum, "Phòng E2E-101",
                now.plus(30, ChronoUnit.HOURS), now.plus(32, ChronoUnit.HOURS),
                now.plus(28, ChronoUnit.HOURS), now.plus(29, ChronoUnit.HOURS), now.plus(33, ChronoUnit.HOURS),
                "DYNAMIC_QR", 20, 5, true, List.of()
        );
        payload.put("audienceClassIds", List.of(classId.toString()));
        UUID eventId = createAndPublishEvent(owner01Token, payload);

        mockMvc.perform(post("/api/v1/events/" + eventId + "/cancel")
                        .header("Authorization", bearer(owner01Token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Hủy sự kiện kiểm thử E2E sau import"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(get("/api/v1/events/" + eventId + "/export")
                        .param("format", "csv")
                        .header("Authorization", bearer(owner01Token)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Export-Row-Count", "0"));
    }

    // =========================================================================
    // Helpers
    // =========================================================================
    private void postCsvImport(String url, String fileName, String csv, boolean dryRun) throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", fileName, "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart(url)
                        .file(file)
                        .param("importMode", "UPSERT")
                        .param("dryRun", String.valueOf(dryRun))
                        .header("Authorization", bearer(admin01Token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(dryRun))
                .andExpect(jsonPath("$.summary.errorCount").value(0));
    }

    private UUID createDraftEvent(String ownerToken, Map<String, Object> payload) throws Exception {
        JsonNode created = jsonOf(mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", bearer(ownerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isCreated())
                .andReturn());
        UUID id = UUID.fromString(created.path("id").asText());
        createdEventIds.add(id);
        return id;
    }

    private UUID createAndPublishEvent(String ownerToken, Map<String, Object> payload) throws Exception {
        UUID id = createDraftEvent(ownerToken, payload);
        previewAndPublish(ownerToken, id, 0);
        return id;
    }

    private void previewAndPublish(String ownerToken, UUID eventId, int expectedVersion) throws Exception {
        JsonNode preview = jsonOf(mockMvc.perform(get("/api/v1/events/" + eventId + "/preview")
                        .header("Authorization", bearer(ownerToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previewVersion").value(expectedVersion))
                .andReturn());
        mockMvc.perform(post("/api/v1/events/" + eventId + "/publish")
                        .header("Authorization", bearer(ownerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "confirm", true,
                                "previewVersion", preview.path("previewVersion").asInt()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    private JsonNode registerStudent(String token, UUID eventId, String expectedStatus) throws Exception {
        return jsonOf(mockMvc.perform(post("/api/v1/events/" + eventId + "/registrations")
                        .header("Authorization", bearer(token))
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value(expectedStatus))
                .andReturn());
    }

    private String fetchQrToken(String ownerToken, UUID eventId) throws Exception {
        JsonNode node = jsonOf(mockMvc.perform(get("/api/v1/events/" + eventId + "/qr")
                        .header("Authorization", bearer(ownerToken)))
                .andExpect(status().isOk())
                .andReturn());
        return node.path("token").asText();
    }

    private JsonNode uploadEvidence(String token, UUID eventId, String name, String mime, byte[] bytes) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", name, mime, bytes);
        return jsonOf(mockMvc.perform(multipart("/api/v1/events/" + eventId + "/attendance/evidence")
                        .file(file)
                        .header("Authorization", bearer(token))
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private void shiftEventTimes(UUID eventId, Instant startAt, Instant endAt, Instant regDeadline,
                                 Instant attOpen, Instant attClose, Instant evidenceDeadline) {
        jdbcTemplate.update("""
                        UPDATE events
                        SET start_at = ?, end_at = ?, registration_deadline = ?,
                            attendance_open_at = ?, attendance_close_at = ?, evidence_deadline = ?
                        WHERE id = ?
                        """,
                Timestamp.from(startAt),
                Timestamp.from(endAt),
                Timestamp.from(regDeadline),
                Timestamp.from(attOpen),
                Timestamp.from(attClose),
                evidenceDeadline != null ? Timestamp.from(evidenceDeadline) : null,
                eventId);
    }

    private Map<String, Object> eventPayload(
            String title, String location, Instant startAt, Instant endAt,
            Instant regDeadline, Instant attOpen, Instant attClose,
            String method, int quota, int points, boolean allowOfflineSync,
            List<Map<String, Object>> pools
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("title", title);
        map.put("description", "Mô tả kiểm thử E2E QE-51");
        map.put("location", location);
        map.put("startAt", startAt.toString());
        map.put("endAt", endAt.toString());
        map.put("registrationDeadline", regDeadline.toString());
        map.put("attendanceOpenAt", attOpen.toString());
        map.put("attendanceCloseAt", attClose.toString());
        map.put("attendanceMethod", method);
        map.put("quotaTotal", quota);
        map.put("audienceClassIds", List.of(k49Class1Id.toString()));
        map.put("activityType", "Hội thảo khoa học");
        map.put("activityPoints", points);
        map.put("allowOfflineSync", allowOfflineSync);
        if (pools != null && !pools.isEmpty()) {
            map.put("pools", pools);
        }
        return map;
    }

    private static Map<String, Object> poolAll(int capacity) {
        Map<String, Object> pool = new LinkedHashMap<>();
        pool.put("scopeType", "ALL");
        pool.put("scopeRef", "ALL");
        pool.put("capacity", capacity);
        pool.put("priority", 1);
        pool.put("allowOverflow", false);
        pool.put("isMandatory", false);
        return pool;
    }

    private AppUser createTempUser(String loginId, Set<String> roles, UUID classId, UUID unitId) {
        UUID id = UUID.randomUUID();
        String studentCode = roles.contains("STUDENT")
                ? "4997" + String.format("%06d", ThreadLocalRandom.current().nextInt(100_000, 999_999))
                : null;
        AppUser user = new AppUser(id, loginId, passwordEncoder.encode(DEMO_PASSWORD),
                "QA E2E " + loginId, studentCode, classId, roles);
        user.setEmail(loginId + "@example.test");
        appUserRepository.saveAndFlush(user);
        if (unitId != null) {
            jdbcTemplate.update("UPDATE app_user SET unit_id = ? WHERE id = ?", unitId, id);
        }
        createdUserIds.add(id);
        return user;
    }

    private void assignBcs(UUID userId, UUID classId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by) VALUES (?, ?, ?, ?)",
                id, userId, classId, admin01Id);
        createdBcsAssignmentIds.add(id);
    }

    private void assignAdvisor(UUID userId, UUID classId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by) VALUES (?, ?, ?, ?)",
                id, userId, classId, admin01Id);
        createdAdvisorAssignmentIds.add(id);
    }

    private String loginToken(String loginId, String password) {
        return authService.login(new LoginRequest(loginId, password)).accessToken();
    }

    private JsonNode jsonOf(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private static String shortTag() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static byte[] createValidImageBytes(String format, int width, int height) {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(new Color(7, 137, 183));
            g.fillRect(0, 0, width, height);
            g.setColor(Color.WHITE);
            g.fillRect(6, 6, Math.max(4, width - 12), Math.max(4, height - 12));
        } finally {
            g.dispose();
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (!ImageIO.write(img, format, out)) {
                throw new IllegalStateException("No ImageIO writer for " + format);
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw new RuntimeException(ex);
        }
    }
}
