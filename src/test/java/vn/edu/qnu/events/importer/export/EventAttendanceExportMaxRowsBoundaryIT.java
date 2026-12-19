package vn.edu.qnu.events.importer.export;

import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.JwtService;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.EXPORT_PATH;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.assertStandardSecurityHeaders;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.parseCsvRecords;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.parseXlsx;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.shortTag;

@SpringBootTest(properties = "app.export.max-rows=5")
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EventAttendanceExportMaxRowsBoundaryIT {

    private static final String AUTHORIZATION = "Authorization";
    private static final Instant FUTURE_START = Instant.parse("2040-02-01T09:00:00Z");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcClient jdbcClient;
    @Autowired private EventRepository eventRepository;
    @Autowired private RegistrationRepository registrationRepository;
    @Autowired private AuthSessionRepository authSessionRepository;
    @Autowired private JwtService jwtService;
    @Autowired private EvidenceStoragePort evidenceStoragePort;

    private AttendanceExportQaTestSupport support;
    private UUID owner01Id;
    private String owner01Token;

    @BeforeEach
    void setUp() {
        support = new AttendanceExportQaTestSupport(
                jdbcClient, eventRepository, registrationRepository, authSessionRepository, jwtService, evidenceStoragePort
        );
        owner01Id = support.userId("owner01");
        owner01Token = support.mintToken(owner01Id, List.of("EVENT_OWNER"), null).token();
    }

    @AfterEach
    void tearDown() {
        support.cleanup();
    }

    @Test
    @DisplayName("QE-63 QA IT Boundary: app.export.max-rows=5 cho phép đúng 5 dòng (200 + audit) và chặn 6 dòng (400 VALIDATION_FAILED + 0 audit)")
    void enforcesExactMaxRowsBoundaryAcrossCsvAndXlsxOnPostgres() throws Exception {
        String tag = shortTag();
        UUID deptId = support.createDepartment("MX_" + tag, "Khoa Biên MaxRows");
        UUID classA = support.createClass("MA_" + tag, "Lớp A (5 SV)", "Khoa Biên", deptId);
        UUID classB = support.createClass("MB_" + tag, "Lớp B (1 SV)", "Khoa Biên", deptId);

        Event event = support.createEvent(
                owner01Id,
                "Sự kiện Biên MaxRows " + tag,
                "Hội thảo khoa học",
                EventStatus.PUBLISHED,
                AttendanceMethod.DYNAMIC_QR,
                FUTURE_START,
                FUTURE_START.minus(15, ChronoUnit.MINUTES),
                FUTURE_START,
                null,
                50,
                5,
                Set.of(classA, classB),
                null,
                null,
                null
        );

        Instant regBase = FUTURE_START.minus(2, ChronoUnit.HOURS);
        for (int i = 1; i <= 5; i++) {
            UUID stuId = support.createStudent("qa_mx_a_" + tag + "_" + i, "004660" + tag + i, "Sinh Viên A" + i, classA);
            support.insertRegistration(event.getId(), stuId, RegistrationStatus.REGISTERED, regBase.plusSeconds(i), null);
            support.insertAttendance(event.getId(), stuId, "DYNAMIC_QR", "ACCEPTED",
                    FUTURE_START.plusSeconds(i), null, null, null, null, null);
        }
        UUID stuB = support.createStudent("qa_mx_b_" + tag, "004660" + tag + "6", "Sinh Viên B6", classB);
        support.insertRegistration(event.getId(), stuB, RegistrationStatus.REGISTERED, regBase.plusSeconds(6), null);
        support.insertAttendance(event.getId(), stuB, "DYNAMIC_QR", "ACCEPTED",
                FUTURE_START.plusSeconds(6), null, null, null, null, null);

        // 1. Đúng ngưỡng 5/5 (lọc classId = classA) -> 200 OK cho CSV & XLSX kèm audit
        String csvOkReqId = "qa-maxrows-csv-ok-" + UUID.randomUUID();
        MockHttpServletResponse csvOkResp = mockMvc.perform(get(EXPORT_PATH, event.getId())
                        .param("format", "csv")
                        .param("classId", classA.toString())
                        .header("X-Request-Id", csvOkReqId)
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        assertStandardSecurityHeaders(csvOkResp);
        assertThat(csvOkResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("5");
        List<CSVRecord> csvOkRows = parseCsvRecords(csvOkResp.getContentAsByteArray());
        assertThat(csvOkRows).hasSize(6);
        assertExportSuccessAudit(event.getId(), csvOkReqId, "CSV", 5L);

        String xlsxOkReqId = "qa-maxrows-xlsx-ok-" + UUID.randomUUID();
        MockHttpServletResponse xlsxOkResp = mockMvc.perform(get(EXPORT_PATH, event.getId())
                        .param("format", "xlsx")
                        .param("classId", classA.toString())
                        .header("X-Request-Id", xlsxOkReqId)
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        assertStandardSecurityHeaders(xlsxOkResp);
        assertThat(xlsxOkResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("5");
        try (XSSFWorkbook wb = parseXlsx(xlsxOkResp.getContentAsByteArray())) {
            Sheet sheet = wb.getSheet("Attendance");
            assertThat(sheet.getLastRowNum()).isEqualTo(5);
        }
        assertExportSuccessAudit(event.getId(), xlsxOkReqId, "XLSX", 5L);

        // 2. Vượt ngưỡng 6/5 (không lọc classId) -> 400 VALIDATION_FAILED (details.maxRows = 5), 0 audit
        String csvFailReqId = "qa-maxrows-csv-fail-" + UUID.randomUUID();
        mockMvc.perform(get(EXPORT_PATH, event.getId())
                        .param("format", "csv")
                        .header("X-Request-Id", csvFailReqId)
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.maxRows").value(5));
        assertThat(countExportAudits(csvFailReqId)).isZero();

        String xlsxFailReqId = "qa-maxrows-xlsx-fail-" + UUID.randomUUID();
        mockMvc.perform(get(EXPORT_PATH, event.getId())
                        .param("format", "xlsx")
                        .header("X-Request-Id", xlsxFailReqId)
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.maxRows").value(5));
        assertThat(countExportAudits(xlsxFailReqId)).isZero();

        // 3. Xuất lại bản ghi hợp lệ 5 dòng sau lỗi vượt ngưỡng để chắc chắn ExportSession đã dọn sạch
        MockHttpServletResponse retryResp = mockMvc.perform(get(EXPORT_PATH, event.getId())
                        .param("format", "xlsx")
                        .param("classId", classA.toString())
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        assertThat(retryResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("5");
        try (XSSFWorkbook wb = parseXlsx(retryResp.getContentAsByteArray())) {
            assertThat(wb.getSheet("Attendance").getLastRowNum()).isEqualTo(5);
        }
    }

    private void assertExportSuccessAudit(UUID eventId, String requestId, String expectedFormat, long expectedRowCount) {
        Long count = jdbcClient.sql("""
                SELECT COUNT(*)
                FROM audit_logs
                WHERE target_type = 'EVENT'
                  AND target_id = :eventId
                  AND action = 'EVENT_EXPORT'
                  AND outcome = 'SUCCESS'
                  AND request_id = :requestId
                  AND details->>'format' = :format
                  AND (details->>'rowCount')::bigint = :rowCount
                """)
                .param("eventId", eventId.toString())
                .param("requestId", requestId)
                .param("format", expectedFormat)
                .param("rowCount", expectedRowCount)
                .query(Long.class)
                .single();
        assertThat(count).isEqualTo(1L);
    }

    private long countExportAudits(String requestId) {
        return jdbcClient.sql("""
                SELECT COUNT(*)
                FROM audit_logs
                WHERE action IN ('EVENT_EXPORT', 'EVENT_EXPORT_DENIED')
                  AND request_id = :requestId
                """)
                .param("requestId", requestId)
                .query(Long.class)
                .single();
    }
}
