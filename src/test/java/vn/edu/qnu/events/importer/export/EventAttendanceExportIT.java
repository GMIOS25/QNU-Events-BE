package vn.edu.qnu.events.importer.export;

import com.jayway.jsonpath.JsonPath;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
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
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.auth.AuthSession;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.JwtService;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventAttendanceExportIT {

    private static final String EXPORT_PATH = "/api/v1/events/{id}/export";
    private static final String PARTICIPANTS_PATH = "/api/v1/events/{id}/participants";
    private static final String AUTHORIZATION = "Authorization";
    private static final Instant START_AT = Instant.parse("2040-01-02T09:00:00Z");
    private static final Instant BASE_TIME = START_AT.minus(3, ChronoUnit.HOURS);
    private static final String DUMMY_BCRYPT = "$2a$12$e8rG72M38K/f8l1h5VqEee3WvXQ69kK2mH8L2H.8B8x9o2K6i3zG";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    @Autowired
    private AuthSessionRepository authSessionRepository;

    @Autowired
    private JwtService jwtService;

    private UUID owner01Id;
    private UUID owner02Id;
    private UUID admin01Id;
    private UUID sv001Id;
    private UUID cvht01Id;
    private UUID k49Cntt1Id;

    private String owner01Token;
    private String owner02Token;
    private String admin01Token;

    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<String> createdBulkLoginPrefixes = new ArrayList<>();
    private final List<UUID> createdSessionIds = new ArrayList<>();
    private final List<UUID> createdClassIds = new ArrayList<>();
    private final List<UUID> createdDepartmentIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        owner01Id = userId("owner01");
        owner02Id = userId("owner02");
        admin01Id = userId("admin01");
        sv001Id = userId("sv001");
        cvht01Id = userId("cvht01");
        k49Cntt1Id = UUID.fromString("00000000-0000-0000-0000-000000000001");

        owner01Token = mintToken(owner01Id, List.of("EVENT_OWNER"), null);
        owner02Token = mintToken(owner02Id, List.of("EVENT_OWNER"), null);
        admin01Token = mintToken(admin01Id, List.of("SYSTEM_ADMIN"), null);
    }

    @AfterEach
    void tearDown() {
        for (UUID eventId : createdEventIds) {
            for (String table : List.of(
                    "attendance_evidences",
                    "attendance_attempts",
                    "attendances",
                    "registrations",
                    "event_pools",
                    "event_audience"
            )) {
                jdbcClient.sql("DELETE FROM " + table + " WHERE event_id = :eventId")
                        .param("eventId", eventId)
                        .update();
            }
            jdbcClient.sql("DELETE FROM events WHERE id = :eventId")
                    .param("eventId", eventId)
                    .update();
        }
        if (!createdUserIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM student_profile WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds)
                    .update();
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds)
                    .update();
            jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds)
                    .update();
            jdbcClient.sql("DELETE FROM app_user WHERE id IN (:ids)")
                    .param("ids", createdUserIds)
                    .update();
        }
        for (String prefix : createdBulkLoginPrefixes) {
            jdbcClient.sql("DELETE FROM app_user WHERE login_id LIKE :pattern")
                    .param("pattern", prefix + "%")
                    .update();
        }
        if (!createdSessionIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM auth_session WHERE id IN (:ids)")
                    .param("ids", createdSessionIds)
                    .update();
        }
        for (UUID classId : createdClassIds) {
            jdbcClient.sql("DELETE FROM org_class WHERE id = :id")
                    .param("id", classId)
                    .update();
        }
        for (UUID deptId : createdDepartmentIds) {
            jdbcClient.sql("DELETE FROM org_department WHERE id = :id")
                    .param("id", deptId)
                    .update();
        }
    }

    @Test
    @DisplayName("QE-63: kiểm tra 401/403/404 và phân quyền phạm vi EVENT_OWNER vs SYSTEM_ADMIN kèm audit log")
    void enforcesRoleAndScopeAccessControlWithAuditTrail() throws Exception {
        Event owner01Event = createEvent(owner01Id, "Sự kiện phân quyền QE-63", EventStatus.PUBLISHED, 5, Set.of(k49Cntt1Id));
        Event owner02Event = createEvent(owner02Id, "Sự kiện của Owner 2", EventStatus.PUBLISHED, 5, Set.of(k49Cntt1Id));

        mockMvc.perform(get(EXPORT_PATH, owner01Event.getId()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        String svToken = mintToken(sv001Id, List.of("STUDENT"), k49Cntt1Id);
        String cvhtToken = mintToken(cvht01Id, List.of("CVHT"), k49Cntt1Id);
        UUID bcsUserId = createUser("qe63_bcs_" + shortTag(), "CLASS_REPRESENTATIVE", "Ban Cán Sự Test", null, k49Cntt1Id);
        String bcsToken = mintToken(bcsUserId, List.of("CLASS_REPRESENTATIVE"), k49Cntt1Id);

        for (String deniedToken : List.of(svToken, bcsToken, cvhtToken)) {
            mockMvc.perform(get(EXPORT_PATH, owner01Event.getId())
                            .header(AUTHORIZATION, "Bearer " + deniedToken))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        // EVENT_OWNER truy cập sự kiện của owner khác -> 404 NOT_FOUND + EVENT_EXPORT_DENIED
        String deniedReqId = "qe63-denied-" + UUID.randomUUID();
        mockMvc.perform(get(EXPORT_PATH, owner02Event.getId())
                        .param("format", "invalid-should-not-leak")
                        .header("X-Request-Id", deniedReqId)
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        Map<String, Object> deniedAudit = latestAudit(owner02Event.getId(), "EVENT_EXPORT_DENIED");
        assertThat(deniedAudit.get("actor_id")).isEqualTo(owner01Id);
        assertThat(deniedAudit.get("actor_role")).isEqualTo("EVENT_OWNER");
        assertThat(deniedAudit.get("outcome")).isEqualTo("DENIED");
        assertThat(deniedAudit.get("reason_code")).isEqualTo("OUT_OF_SCOPE");
        assertThat(deniedAudit.get("request_id")).isEqualTo(deniedReqId);

        // Sự kiện không tồn tại -> 404 NOT_FOUND
        mockMvc.perform(get(EXPORT_PATH, UUID.randomUUID())
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        // SYSTEM_ADMIN xuất được sự kiện của owner khác
        String adminReqId = "qe63-admin-" + UUID.randomUUID();
        mockMvc.perform(get(EXPORT_PATH, owner02Event.getId())
                        .param("format", "xlsx")
                        .header("X-Request-Id", adminReqId)
                        .header(AUTHORIZATION, "Bearer " + admin01Token))
                .andExpect(status().isOk())
                .andExpect(header().string(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT, "0"));

        Map<String, Object> adminAudit = latestAudit(owner02Event.getId(), "EVENT_EXPORT");
        assertThat(adminAudit.get("actor_id")).isEqualTo(admin01Id);
        assertThat(adminAudit.get("actor_role")).isEqualTo("SYSTEM_ADMIN");
        assertThat(adminAudit.get("outcome")).isEqualTo("SUCCESS");
        assertThat(adminAudit.get("request_id")).isEqualTo(adminReqId);
        String adminDetailsJson = (String) adminAudit.get("details_json");
        assertThat(JsonPath.<String>read(adminDetailsJson, "$.format")).isEqualTo("XLSX");
        assertThat(JsonPath.<Number>read(adminDetailsJson, "$.rowCount").longValue()).isZero();
    }

    @Test
    @DisplayName("QE-63: lọc đa tiêu chí, khử trùng lặp, đối chiếu với /participants, trạng thái CANCELLED/DRAFT và lỗi 400")
    void filtersDeduplicatesAndReconcilesWithParticipantsEndpoint() throws Exception {
        UUID deptCntt = createDepartment("KCNTT_" + shortTag(), "Khoa Công nghệ thông tin");
        UUID deptToan = createDepartment("KTOAN_" + shortTag(), "Khoa Toán - Thống kê");
        UUID classCntt = createClass("CNTT_" + shortTag(), "CNTT 49A", "Khoa CNTT", deptCntt);
        UUID classToan = createClass("TOAN_" + shortTag(), "Toán 49A", "Khoa Toán", deptToan);

        Event event = createEvent(owner01Id, "Hội thảo đối soát QE-63", EventStatus.PUBLISHED, 5, Set.of(classCntt, classToan));

        String tag = shortTag();
        UUID svAcceptedQr = createStudent("qe63_s1_" + tag, "0046510101", "Nguyễn Văn An", classCntt);
        UUID svAcceptedGps = createStudent("qe63_s2_" + tag, "0046510102", "Trần Thị Bình", classToan);
        UUID svPending = createStudent("qe63_s3_" + tag, "0046510103", "Lê Hoàng Chi", classCntt);
        UUID svNotCheckedIn = createStudent("qe63_s4_" + tag, "0046510104", "Phạm Minh Dũng", classCntt);
        UUID svWaiting = createStudent("qe63_s5_" + tag, "0046510105", "Võ Thị Em", classCntt);
        UUID svNoShow = createStudent("qe63_s6_" + tag, "0046510106", "Đặng Hữu Phúc 100%", classToan);

        // Hủy rồi đăng ký lại -> chỉ giữ dòng mới nhất (REGISTERED)
        insertRegistration(event.getId(), svAcceptedQr, RegistrationStatus.CANCELLED, at(1), null);
        insertRegistration(event.getId(), svAcceptedQr, RegistrationStatus.REGISTERED, at(2), null);
        insertRegistration(event.getId(), svAcceptedGps, RegistrationStatus.REGISTERED, at(3), null);
        insertRegistration(event.getId(), svPending, RegistrationStatus.REGISTERED, at(4), null);
        insertRegistration(event.getId(), svNotCheckedIn, RegistrationStatus.REGISTERED, at(5), null);
        insertRegistration(event.getId(), svWaiting, RegistrationStatus.WAITING_LIST, at(6), 1L);
        insertRegistration(event.getId(), svNoShow, RegistrationStatus.NO_SHOW, at(7), null);

        // ACCEPTED ưu tiên cao hơn REJECTED/PENDING cũ
        insertAttendance(event.getId(), svAcceptedQr, "EVIDENCE", "REJECTED", at(10), null, null, null);
        insertAttendance(event.getId(), svAcceptedQr, "DYNAMIC_QR", "ACCEPTED", at(12), null, null, null);
        insertAttendance(event.getId(), svAcceptedGps, "GPS", "ACCEPTED", at(13), 13.77, 109.22, null);
        insertAttendance(event.getId(), svPending, "EVIDENCE", "PENDING", at(14), null, null, null);

        // 1. Đối chiếu trực tiếp với /participants cho status=REGISTERED & attendance=ACCEPTED
        String participantsJson = mockMvc.perform(get(PARTICIPANTS_PATH, event.getId())
                        .param("status", "REGISTERED")
                        .param("attendance", "ACCEPTED")
                        .param("size", "100")
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        int participantsTotal = JsonPath.read(participantsJson, "$.totalElements");
        List<String> participantCodes = JsonPath.read(participantsJson, "$.content[*].studentCode");
        assertThat(participantsTotal).isEqualTo(2);

        MockHttpServletResponse reconciledCsvResp = export(event.getId(), owner01Token, Map.of(
                "format", "csv",
                "status", "REGISTERED",
                "attendance", "ACCEPTED"
        ));
        List<CSVRecord> reconciledCsv = parseCsv(reconciledCsvResp.getContentAsByteArray());
        assertThat(reconciledCsvResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT))
                .isEqualTo(String.valueOf(participantsTotal));
        assertThat(reconciledCsv).hasSize(participantsTotal + 1);
        assertThat(reconciledCsv.subList(1, reconciledCsv.size()).stream().map(r -> r.get(4)).toList())
                .containsExactlyInAnyOrderElementsOf(participantCodes);

        MockHttpServletResponse reconciledXlsxResp = export(event.getId(), owner01Token, Map.of(
                "format", "xlsx",
                "status", "REGISTERED",
                "attendance", "ACCEPTED"
        ));
        assertThat(reconciledXlsxResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT))
                .isEqualTo(String.valueOf(participantsTotal));
        try (XSSFWorkbook wb = parseXlsx(reconciledXlsxResp.getContentAsByteArray())) {
            Sheet sheet = wb.getSheet("Attendance");
            assertThat(sheet.getLastRowNum()).isEqualTo(participantsTotal);
            Set<String> xlsxCodes = new HashSet<>();
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                xlsxCodes.add(sheet.getRow(r).getCell(4).getStringCellValue());
                assertThat(sheet.getRow(r).getCell(14).getNumericCellValue()).isEqualTo(5.0);
            }
            assertThat(xlsxCodes).containsExactlyInAnyOrderElementsOf(participantCodes);
        }

        // 2. Lọc theo method, classId, departmentId, q (bao gồm ký tự % literal) và không filter (bao gồm NO_SHOW)
        List<CSVRecord> allCsv = parseCsv(export(event.getId(), owner01Token, Map.of("format", "csv")).getContentAsByteArray());
        assertThat(allCsv).hasSize(7); // header + 6 sinh viên duy nhất

        List<CSVRecord> pendingCsv = parseCsv(export(event.getId(), owner01Token, Map.of("attendance", "PENDING")).getContentAsByteArray());
        assertThat(pendingCsv).hasSize(2);
        assertThat(pendingCsv.get(1).get(4)).isEqualTo("0046510103");
        assertThat(pendingCsv.get(1).get(11)).isEqualTo("PENDING");
        assertThat(pendingCsv.get(1).get(14)).isEqualTo("0");

        List<CSVRecord> gpsDeptCsv = parseCsv(export(event.getId(), owner01Token, Map.of(
                "method", "GPS",
                "departmentId", deptToan.toString(),
                "classId", classToan.toString()
        )).getContentAsByteArray());
        assertThat(gpsDeptCsv).hasSize(2);
        assertThat(gpsDeptCsv.get(1).get(4)).isEqualTo("0046510102");
        assertThat(gpsDeptCsv.get(1).get(8)).isEqualTo("Khoa Toán - Thống kê");

        List<CSVRecord> literalPercentCsv = parseCsv(export(event.getId(), owner01Token, Map.of("q", "100%")).getContentAsByteArray());
        assertThat(literalPercentCsv).hasSize(2);
        assertThat(literalPercentCsv.get(1).get(4)).isEqualTo("0046510106");

        List<CSVRecord> unmatchedUnderScoreCsv = parseCsv(export(event.getId(), owner01Token, Map.of("q", "004651010_")).getContentAsByteArray());
        assertThat(unmatchedUnderScoreCsv).hasSize(1); // Chỉ có header

        // 3. Sự kiện CANCELLED tính 0 điểm hoạt động
        event.setStatus(EventStatus.CANCELLED);
        event.setCancelReason("Thay đổi lịch nhà trường");
        event.setCancelledAt(Instant.now());
        eventRepository.saveAndFlush(event);
        List<CSVRecord> cancelledCsv = parseCsv(export(event.getId(), owner01Token, Map.of("attendance", "ACCEPTED")).getContentAsByteArray());
        assertThat(cancelledCsv).hasSize(3);
        assertThat(cancelledCsv.get(1).get(14)).isEqualTo("0");
        assertThat(cancelledCsv.get(2).get(14)).isEqualTo("0");

        // 4. Lỗi 400 VALIDATION_FAILED khi bộ lọc không hợp lệ
        mockMvc.perform(get(EXPORT_PATH, event.getId())
                        .param("format", "pdf")
                        .param("status", "BAD_STATUS")
                        .param("attendance", "BAD_ATT")
                        .param("method", "BAD_METHOD")
                        .param("classId", "not-uuid")
                        .param("departmentId", "bad-uuid")
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.format").exists())
                .andExpect(jsonPath("$.details.fields.status").exists())
                .andExpect(jsonPath("$.details.fields.attendance").exists())
                .andExpect(jsonPath("$.details.fields.method").exists())
                .andExpect(jsonPath("$.details.fields.classId").exists())
                .andExpect(jsonPath("$.details.fields.departmentId").exists());
    }

    @Test
    @DisplayName("QE-63: tập dữ liệu rỗng (DRAFT và filter không khớp) trả 200 header-only cho cả CSV và XLSX")
    void exportsEmptyDatasetAsValidHeaderOnlyCsvAndXlsx() throws Exception {
        Event draft = createEvent(owner01Id, "Sự kiện nháp chưa có đăng ký", EventStatus.DRAFT, 5, Set.of(k49Cntt1Id));

        MockHttpServletResponse csvResp = export(draft.getId(), owner01Token, Map.of("format", "csv"));
        assertThat(csvResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("0");
        List<CSVRecord> csvRecords = parseCsv(csvResp.getContentAsByteArray());
        assertThat(csvRecords).hasSize(1);
        assertThat(csvRecords.get(0).toList()).containsExactlyElementsOf(EventAttendanceExportWriter.HEADERS);

        MockHttpServletResponse xlsxResp = export(draft.getId(), owner01Token, Map.of("format", "xlsx"));
        assertThat(xlsxResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("0");
        try (XSSFWorkbook wb = parseXlsx(xlsxResp.getContentAsByteArray())) {
            Sheet sheet = wb.getSheet("Attendance");
            assertThat(sheet.getLastRowNum()).isZero();
            assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(1);
        }

        Map<String, Object> audit = latestAudit(draft.getId(), "EVENT_EXPORT");
        String draftDetailsJson = (String) audit.get("details_json");
        assertThat(JsonPath.<String>read(draftDetailsJson, "$.format")).isEqualTo("XLSX");
        assertThat(JsonPath.<Number>read(draftDetailsJson, "$.rowCount").longValue()).isZero();
    }

    @Test
    @DisplayName("QE-63: bảo toàn UTF-8 tiếng Việt, số 0 đầu, chống Formula Injection và tuyệt đối không rò PII/Evidence/GPS")
    void preservesVietnameseLeadingZerosNeutralizesFormulasAndExcludesSensitiveFields() throws Exception {
        UUID deptId = createDepartment("K_" + shortTag(), "@Khoa Công nghệ thông tin");
        UUID classId = createClass("=CL_" + shortTag(), "+Lớp CNTT K49", "Khoa CNTT", deptId);
        Event event = createEvent(owner01Id, "=Hội thảo Đổi mới sáng tạo QNU", EventStatus.PUBLISHED, 5, Set.of(classId));

        String tag = shortTag();
        UUID sv1 = createStudent("qe63_sec1_" + tag, "0046510501", "Nguyễn Thị Minh Ánh", classId);
        UUID sv2 = createStudent("qe63_sec2_" + tag, "4651050888", "=CMD|' /C calc'!A0", classId);
        UUID sv3 = createStudent("qe63_sec3_" + tag, "4651050999", "  +SUM(1,2)", classId);

        // Nạp dữ liệu nhạy cảm vào DB để kiểm chứng export không bao giờ làm rò rỉ
        jdbcClient.sql("UPDATE app_user SET email = :email WHERE id = :id")
                .param("email", "secret_login_email@st.qnu.edu.vn")
                .param("id", sv1)
                .update();
        jdbcClient.sql("""
                INSERT INTO student_profile (user_id, personal_email, id_card, gender)
                VALUES (:id, 'secret_pii_canary@gmail.com', '079199001234', 'Nữ')
                """)
                .param("id", sv1)
                .update();

        insertRegistration(event.getId(), sv1, RegistrationStatus.REGISTERED, at(1), null);
        insertRegistration(event.getId(), sv2, RegistrationStatus.REGISTERED, at(2), null);
        insertRegistration(event.getId(), sv3, RegistrationStatus.REGISTERED, at(3), null);

        UUID attId = insertAttendance(event.getId(), sv1, "EVIDENCE", "ACCEPTED", at(5),
                13.776655, 109.224433, "SECRET_SUSPICIOUS_REASON");
        jdbcClient.sql("""
                INSERT INTO attendance_evidences (id, attendance_id, event_id, student_id, submitted_by, is_proxy, storage_key, mime_type, file_size_bytes)
                VALUES (:id, :attId, :eventId, :studentId, :studentId, false, 'secret-storage-key-uuid-999', 'image/jpeg', 1024)
                """)
                .param("id", UUID.randomUUID())
                .param("attId", attId)
                .param("eventId", event.getId())
                .param("studentId", sv1)
                .update();
        jdbcClient.sql("""
                INSERT INTO attendance_attempts (id, event_id, student_id, method, idempotency_key, outcome, counted, http_status, response_body)
                VALUES (:id, :eventId, :studentId, 'GPS', :key, 'ACCEPTED', true, 200, CAST(:body AS jsonb))
                """)
                .param("id", UUID.randomUUID())
                .param("eventId", event.getId())
                .param("studentId", sv1)
                .param("key", "idem-" + UUID.randomUUID())
                .param("body", "{\"secretAttemptBody\":\"SECRET_ATTEMPT_PAYLOAD\"}")
                .update();

        MockHttpServletResponse csvResp = export(event.getId(), owner01Token, Map.of("format", "csv"));
        assertStandardDownloadHeaders(csvResp);
        byte[] csvBytes = csvResp.getContentAsByteArray();
        assertThat(csvBytes[0]).isEqualTo((byte) 0xEF);
        assertThat(csvBytes[1]).isEqualTo((byte) 0xBB);
        assertThat(csvBytes[2]).isEqualTo((byte) 0xBF);
        String csvRaw = new String(csvBytes, 3, csvBytes.length - 3, StandardCharsets.UTF_8);

        assertNoSensitiveStrings(csvRaw);
        List<CSVRecord> csvRecords = parseCsv(csvBytes);
        assertThat(csvRecords).hasSize(4);
        assertThat(csvRecords.get(1).get(2)).isEqualTo("'=Hội thảo Đổi mới sáng tạo QNU");
        assertThat(csvRecords.get(1).get(4)).isEqualTo("0046510501");
        assertThat(csvRecords.get(1).get(5)).isEqualTo("Nguyễn Thị Minh Ánh");
        assertThat(csvRecords.get(1).get(6)).startsWith("'=");
        assertThat(csvRecords.get(1).get(7)).isEqualTo("'+Lớp CNTT K49");
        assertThat(csvRecords.get(1).get(8)).isEqualTo("'@Khoa Công nghệ thông tin");
        assertThat(csvRecords.get(2).get(5)).isEqualTo("'=CMD|' /C calc'!A0");
        assertThat(csvRecords.get(3).get(5)).isEqualTo("'  +SUM(1,2)");

        MockHttpServletResponse xlsxResp = export(event.getId(), owner01Token, Map.of("format", "xlsx"));
        assertStandardDownloadHeaders(xlsxResp);
        try (XSSFWorkbook wb = parseXlsx(xlsxResp.getContentAsByteArray())) {
            Sheet sheet = wb.getSheet("Attendance");
            assertThat(sheet.getLastRowNum()).isEqualTo(3);

            StringBuilder allText = new StringBuilder();
            for (Row row : sheet) {
                for (Cell cell : row) {
                    assertThat(cell.getCellType()).isNotEqualTo(CellType.FORMULA);
                    if (cell.getCellType() == CellType.STRING) {
                        allText.append(cell.getStringCellValue()).append('\n');
                    }
                }
            }
            assertNoSensitiveStrings(allText.toString());
            assertThat(sheet.getRow(1).getCell(4).getCellType()).isEqualTo(CellType.STRING);
            assertThat(sheet.getRow(1).getCell(4).getStringCellValue()).isEqualTo("0046510501");
            assertThat(sheet.getRow(2).getCell(5).getStringCellValue()).isEqualTo("'=CMD|' /C calc'!A0");
            assertThat(sheet.getRow(3).getCell(5).getStringCellValue()).isEqualTo("'  +SUM(1,2)");
        }
    }

    @Test
    @DisplayName("QE-63: xuất tập dữ liệu lớn 3.000 sinh viên (CSV và XLSX) khớp số dòng nguồn và dưới 30s")
    void exportsThreeThousandRowsInCsvAndXlsxAccurately() throws Exception {
        UUID deptId = createDepartment("KBULK_" + shortTag(), "Khoa Công nghệ thông tin");
        UUID classId = createClass("CBULK_" + shortTag(), "K49 CNTT Đại trà", "Khoa CNTT", deptId);
        Event event = createEvent(owner01Id, "Sự kiện tải lớn 3.000 SV", EventStatus.PUBLISHED, 5, Set.of(classId));
        event.setQuotaTotal(3500);
        eventRepository.saveAndFlush(event);

        String runTag = shortTag();
        String bulkPrefix = "qe63_bulk_" + runTag + "_";
        createdBulkLoginPrefixes.add(bulkPrefix);

        jdbcClient.sql("""
                INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, class_id, status)
                SELECT gen_random_uuid(),
                       :bulkPrefix || LPAD(gs::text, 4, '0'),
                       :pwHash,
                       'Nguyễn Văn Thí Sinh ' || LPAD(gs::text, 4, '0'),
                       '00' || :runTag || LPAD(gs::text, 4, '0'),
                       :classId,
                       'ACTIVE'
                FROM generate_series(1, 3000) AS gs
                """)
                .param("bulkPrefix", bulkPrefix)
                .param("pwHash", DUMMY_BCRYPT)
                .param("runTag", runTag)
                .param("classId", classId)
                .update();

        jdbcClient.sql("""
                INSERT INTO registrations (id, event_id, student_id, status, created_at, updated_at)
                SELECT gen_random_uuid(), :eventId, u.id, 'REGISTERED', :ts, :ts
                FROM app_user u
                WHERE u.login_id LIKE :prefixPattern
                """)
                .param("eventId", event.getId())
                .param("ts", Timestamp.from(at(1)))
                .param("prefixPattern", bulkPrefix + "%")
                .update();

        jdbcClient.sql("""
                INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at, created_at)
                SELECT gen_random_uuid(), :eventId, u.id, 'DYNAMIC_QR', 'ACCEPTED', :ts, :ts
                FROM app_user u
                WHERE u.login_id LIKE :prefixPattern
                  AND RIGHT(u.login_id, 4)::int <= 1500
                """)
                .param("eventId", event.getId())
                .param("ts", Timestamp.from(at(5)))
                .param("prefixPattern", bulkPrefix + "%")
                .update();

        long csvStart = System.nanoTime();
        MockHttpServletResponse csvResp = export(event.getId(), owner01Token, Map.of("format", "csv"));
        long csvElapsedMs = (System.nanoTime() - csvStart) / 1_000_000L;
        assertThat(csvElapsedMs).isLessThan(30_000L);
        assertThat(csvResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("3000");

        List<CSVRecord> csvRecords = parseCsv(csvResp.getContentAsByteArray());
        assertThat(csvRecords).hasSize(3001);
        assertThat(csvRecords.get(1).get(4)).isEqualTo("00" + runTag + "0001");
        assertThat(csvRecords.get(1).get(5)).isEqualTo("Nguyễn Văn Thí Sinh 0001");
        assertThat(csvRecords.get(3000).get(4)).isEqualTo("00" + runTag + "3000");

        long xlsxStart = System.nanoTime();
        MockHttpServletResponse xlsxResp = export(event.getId(), owner01Token, Map.of("format", "xlsx"));
        long xlsxElapsedMs = (System.nanoTime() - xlsxStart) / 1_000_000L;
        assertThat(xlsxElapsedMs).isLessThan(30_000L);
        assertThat(xlsxResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("3000");

        try (XSSFWorkbook wb = parseXlsx(xlsxResp.getContentAsByteArray())) {
            Sheet sheet = wb.getSheet("Attendance");
            assertThat(sheet.getLastRowNum()).isEqualTo(3000);
            assertThat(sheet.getRow(1).getCell(4).getStringCellValue()).isEqualTo("00" + runTag + "0001");
            assertThat(sheet.getRow(3000).getCell(4).getStringCellValue()).isEqualTo("00" + runTag + "3000");
        }

        MockHttpServletResponse filteredResp = export(event.getId(), owner01Token, Map.of(
                "format", "csv",
                "attendance", "ACCEPTED"
        ));
        assertThat(filteredResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("1500");
        assertThat(parseCsv(filteredResp.getContentAsByteArray())).hasSize(1501);
    }

    @Test
    @DisplayName("QE-63: SYSTEM_ADMIN tra cứu mọi sự kiện tại /admin/exports/events và Owner/Admin tra cứu khoa tại /exports/departments")
    void listsAllEventsForAdminAndDepartmentsForAuthorizedRolesOnPostgres() throws Exception {
        String tag = shortTag();
        UUID deptA = createDepartment("KA_" + tag, "A_Khoa_" + tag);
        UUID deptZ = createDepartment("KZ_" + tag, "Z_Khoa_" + tag);
        UUID classA = createClass("CA_" + tag, "Lớp A " + tag, "Khoa A", deptA);
        UUID classZ = createClass("CZ_" + tag, "Lớp Z " + tag, "Khoa Z", deptZ);

        Event owner1Pub = createEvent(owner01Id, "QE63 Pick " + tag + " Pub 100%", EventStatus.PUBLISHED, 5, Set.of(classA));
        Event owner2Draft = createEvent(owner02Id, "QE63 Pick " + tag + " Draft", EventStatus.DRAFT, 5, Set.of(classZ));
        Event owner1Cancel = createEvent(owner01Id, "QE63 Pick " + tag + " Cancel", EventStatus.CANCELLED, 5, Set.of(classA, classZ));

        UUID svDeptA = createStudent("qe63_da_" + tag, "0046519001", "Nguyễn Văn Khoa A", classA);
        UUID svDeptZ = createStudent("qe63_dz_" + tag, "0046519002", "Trần Thị Khoa Z", classZ);
        insertRegistration(owner1Cancel.getId(), svDeptA, RegistrationStatus.REGISTERED, at(1), null);
        insertRegistration(owner1Cancel.getId(), svDeptZ, RegistrationStatus.REGISTERED, at(2), null);

        String adminEventsPath = "/api/v1/admin/exports/events";
        String departmentsPath = "/api/v1/exports/departments";

        // 1. RBAC cho cả 2 endpoint lookup
        mockMvc.perform(get(adminEventsPath)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(departmentsPath)).andExpect(status().isUnauthorized());

        String svToken = mintToken(sv001Id, List.of("STUDENT"), k49Cntt1Id);
        String cvhtToken = mintToken(cvht01Id, List.of("CVHT"), k49Cntt1Id);
        UUID bcsUserId = createUser("qe63_bcs_lk_" + tag, "CLASS_REPRESENTATIVE", "Ban Cán Sự Lookup", null, k49Cntt1Id);
        String bcsToken = mintToken(bcsUserId, List.of("CLASS_REPRESENTATIVE"), k49Cntt1Id);

        for (String deniedToken : List.of(svToken, bcsToken, cvhtToken)) {
            mockMvc.perform(get(adminEventsPath).header(AUTHORIZATION, "Bearer " + deniedToken))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(departmentsPath).header(AUTHORIZATION, "Bearer " + deniedToken))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get(adminEventsPath).header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isForbidden());

        // 2. SYSTEM_ADMIN liệt kê được sự kiện của mọi owner & trạng thái, escape %/_ và export thành công
        String allTaggedJson = mockMvc.perform(get(adminEventsPath)
                        .param("q", tag)
                        .param("size", "20")
                        .header(AUTHORIZATION, "Bearer " + admin01Token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        List<String> allTaggedIds = JsonPath.read(allTaggedJson, "$.content[*].id");
        assertThat(allTaggedIds).containsExactlyInAnyOrder(
                owner1Pub.getId().toString(),
                owner2Draft.getId().toString(),
                owner1Cancel.getId().toString()
        );

        String draftJson = mockMvc.perform(get(adminEventsPath)
                        .param("q", tag)
                        .param("status", "DRAFT")
                        .header(AUTHORIZATION, "Bearer " + admin01Token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> draftIds = JsonPath.read(draftJson, "$.content[*].id");
        assertThat(draftIds).containsExactly(owner2Draft.getId().toString());

        String percentJson = mockMvc.perform(get(adminEventsPath)
                        .param("q", tag + " Pub 100%")
                        .header(AUTHORIZATION, "Bearer " + admin01Token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> percentIds = JsonPath.read(percentJson, "$.content[*].id");
        assertThat(percentIds).containsExactly(owner1Pub.getId().toString());

        String underscoreJson = mockMvc.perform(get(adminEventsPath)
                        .param("q", tag + " Pub 100_")
                        .header(AUTHORIZATION, "Bearer " + admin01Token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<Number>read(underscoreJson, "$.totalElements").longValue()).isZero();

        mockMvc.perform(get(adminEventsPath)
                        .param("status", "UNKNOWN")
                        .param("q", "a".repeat(201))
                        .header(AUTHORIZATION, "Bearer " + admin01Token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.status").exists())
                .andExpect(jsonPath("$.details.fields.q").exists());

        // SYSTEM_ADMIN dùng ID lấy từ /admin/exports/events để xuất trực tiếp sự kiện của owner02
        String pickedDraftId = draftIds.get(0);
        MockHttpServletResponse adminPickedExport = export(UUID.fromString(pickedDraftId), admin01Token, Map.of("format", "csv"));
        assertThat(adminPickedExport.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("0");

        // 3. EVENT_OWNER và SYSTEM_ADMIN lấy danh sách khoa sắp xếp theo tên, dùng ID lọc export
        for (String allowedToken : List.of(owner01Token, admin01Token)) {
            String deptsJson = mockMvc.perform(get(departmentsPath)
                            .header(AUTHORIZATION, "Bearer " + allowedToken))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            List<String> deptNames = JsonPath.read(deptsJson, "$[*].name");
            assertThat(deptNames).contains("A_Khoa_" + tag, "Z_Khoa_" + tag);
            assertThat(deptNames.indexOf("A_Khoa_" + tag)).isLessThan(deptNames.indexOf("Z_Khoa_" + tag));
        }

        List<CSVRecord> deptFilteredCsv = parseCsv(
                export(owner1Cancel.getId(), admin01Token, Map.of("format", "csv", "departmentId", deptA.toString()))
                        .getContentAsByteArray()
        );
        assertThat(deptFilteredCsv).hasSize(2);
        assertThat(deptFilteredCsv.get(1).get(4)).isEqualTo("0046519001");
        assertThat(deptFilteredCsv.get(1).get(8)).isEqualTo("A_Khoa_" + tag);
    }

    private MockHttpServletResponse export(UUID eventId, String token, Map<String, String> params) throws Exception {
        var req = get(EXPORT_PATH, eventId).header(AUTHORIZATION, "Bearer " + token);
        for (Map.Entry<String, String> entry : params.entrySet()) {
            req.param(entry.getKey(), entry.getValue());
        }
        return mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andReturn()
                .getResponse();
    }

    private static void assertStandardDownloadHeaders(MockHttpServletResponse response) {
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store").contains("private");
        assertThat(response.getHeader(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(response.getHeader("Content-Security-Policy"))
                .isEqualTo("default-src 'none'; frame-ancestors 'none'");
    }

    private static void assertNoSensitiveStrings(String content) {
        assertThat(content)
                .doesNotContain("secret_pii_canary@gmail.com")
                .doesNotContain("secret_login_email@st.qnu.edu.vn")
                .doesNotContain("079199001234")
                .doesNotContain("secret-storage-key-uuid-999")
                .doesNotContain("/review/evidences/")
                .doesNotContain("SECRET_SUSPICIOUS_REASON")
                .doesNotContain("SECRET_ATTEMPT_PAYLOAD")
                .doesNotContain("13.776655")
                .doesNotContain("109.224433")
                .doesNotContain(DUMMY_BCRYPT);
    }

    private static List<CSVRecord> parseCsv(byte[] csvBytes) throws Exception {
        int offset = (csvBytes.length >= 3
                && csvBytes[0] == (byte) 0xEF
                && csvBytes[1] == (byte) 0xBB
                && csvBytes[2] == (byte) 0xBF) ? 3 : 0;
        String text = new String(csvBytes, offset, csvBytes.length - offset, StandardCharsets.UTF_8);
        try (CSVParser parser = CSVFormat.RFC4180.parse(new StringReader(text))) {
            return parser.getRecords();
        }
    }

    private static XSSFWorkbook parseXlsx(byte[] xlsxBytes) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes));
    }

    private Event createEvent(UUID ownerId, String title, EventStatus status, int points, Set<UUID> audienceClassIds) {
        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title,
                "Mô tả sự kiện QE-63",
                "Hội trường A",
                START_AT,
                START_AT.plus(2, ChronoUnit.HOURS),
                START_AT.minus(2, ChronoUnit.HOURS),
                START_AT.minus(15, ChronoUnit.MINUTES),
                START_AT,
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                100,
                "Hội thảo khoa học",
                points,
                audienceClassIds
        );
        event.setStatus(status);
        if (status == EventStatus.PUBLISHED) {
            event.setPublishedAt(Instant.now());
        }
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private UUID createDepartment(String code, String name) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO org_department (id, code, name, is_academic_faculty)
                VALUES (:id, :code, :name, true)
                """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .update();
        createdDepartmentIds.add(id);
        return id;
    }

    private UUID createClass(String code, String name, String facultyName, UUID departmentId) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO org_class (id, code, name, faculty_name, cohort_year, department_id)
                VALUES (:id, :code, :name, :facultyName, 49, :departmentId)
                """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .param("facultyName", facultyName)
                .param("departmentId", departmentId)
                .update();
        createdClassIds.add(id);
        return id;
    }

    private UUID createStudent(String loginId, String studentCode, String fullName, UUID classId) {
        return createUser(loginId, null, fullName, studentCode, classId);
    }

    private UUID createUser(String loginId, String role, String fullName, String studentCode, UUID classId) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, class_id, status)
                VALUES (:id, :loginId, :pwHash, :fullName, :studentCode, :classId, 'ACTIVE')
                """)
                .param("id", id)
                .param("loginId", loginId)
                .param("pwHash", DUMMY_BCRYPT)
                .param("fullName", fullName)
                .param("studentCode", studentCode)
                .param("classId", classId)
                .update();
        if (role != null) {
            jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:id, :role)")
                    .param("id", id)
                    .param("role", role)
                    .update();
        }
        createdUserIds.add(id);
        return id;
    }

    private void insertRegistration(UUID eventId, UUID studentId, RegistrationStatus status, Instant createdAt, Long waitOrder) {
        Registration reg = new Registration(UUID.randomUUID(), eventId, studentId, status, createdAt, createdAt);
        reg.setWaitOrder(waitOrder);
        if (status == RegistrationStatus.WAITING_LIST) {
            reg.setWaitingAt(createdAt);
        }
        registrationRepository.saveAndFlush(reg);
    }

    private UUID insertAttendance(
            UUID eventId,
            UUID studentId,
            String method,
            String status,
            Instant recordedAt,
            Double gpsLat,
            Double gpsLng,
            String suspiciousReason
    ) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at, created_at, gps_lat, gps_lng, suspicious_flag, suspicious_reason)
                VALUES (:id, :eventId, :studentId, :method, :status, :recordedAt, :recordedAt, :gpsLat, :gpsLng, :suspiciousFlag, :suspiciousReason)
                """)
                .param("id", id)
                .param("eventId", eventId)
                .param("studentId", studentId)
                .param("method", method)
                .param("status", status)
                .param("recordedAt", Timestamp.from(recordedAt))
                .param("gpsLat", gpsLat)
                .param("gpsLng", gpsLng)
                .param("suspiciousFlag", suspiciousReason != null)
                .param("suspiciousReason", suspiciousReason)
                .update();
        return id;
    }

    private String mintToken(UUID userId, List<String> roles, UUID classId) {
        int authVersion = jdbcClient.sql("SELECT auth_version FROM app_user WHERE id = :id")
                .param("id", userId)
                .query(Integer.class)
                .single();
        Instant now = Instant.now();
        Instant expiresAt = now.plus(1, ChronoUnit.DAYS);
        AuthSession session = authSessionRepository.saveAndFlush(new AuthSession(null, userId, now, expiresAt));
        createdSessionIds.add(session.getId());
        return jwtService.createToken(userId, session.getId(), roles, classId, expiresAt, authVersion);
    }

    private UUID userId(String loginId) {
        return jdbcClient.sql("SELECT id FROM app_user WHERE login_id = :login")
                .param("login", loginId)
                .query(UUID.class)
                .single();
    }

    private Map<String, Object> latestAudit(UUID eventId, String action) {
        return jdbcClient.sql("""
                SELECT actor_id, actor_role, action, target_type, target_id, outcome, reason_code, request_id, details::text AS details_json
                FROM audit_logs
                WHERE target_type = 'EVENT' AND target_id = :eventId AND action = :action
                ORDER BY occurred_at DESC, id DESC
                LIMIT 1
                """)
                .param("eventId", eventId.toString())
                .param("action", action)
                .query((rs, rowNum) -> Map.<String, Object>ofEntries(
                        Map.entry("actor_id", rs.getObject("actor_id", UUID.class)),
                        Map.entry("actor_role", rs.getString("actor_role")),
                        Map.entry("action", rs.getString("action")),
                        Map.entry("target_type", rs.getString("target_type")),
                        Map.entry("target_id", rs.getString("target_id")),
                        Map.entry("outcome", rs.getString("outcome")),
                        Map.entry("reason_code", rs.getString("reason_code") != null ? rs.getString("reason_code") : ""),
                        Map.entry("request_id", rs.getString("request_id") != null ? rs.getString("request_id") : ""),
                        Map.entry("details_json", rs.getString("details_json"))
                ))
                .single();
    }

    private static Instant at(int minute) {
        return BASE_TIME.plus(minute, ChronoUnit.MINUTES);
    }

    private static String shortTag() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
