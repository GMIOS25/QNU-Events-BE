package vn.edu.qnu.events.importer;

import com.jayway.jsonpath.JsonPath;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.audit.AuditLog;
import vn.edu.qnu.events.audit.AuditLogRepository;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.support.TestAuth;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class StudentImportContractEdgeCasesIT {

    private static final String IMPORT_URL = "/api/v1/admin/imports/students";
    private static final String TEMPLATE_URL = "/api/v1/admin/imports/students/template";
    private static final String AUTH_ME_URL = "/api/v1/auth/me";

    private static final UUID CLASS_CNTT_46E_ID = UUID.fromString("915d2d89-8562-500a-a0ab-7a4d0bc27601");
    private static final UUID CLASS_CNTT_48A_ID = UUID.fromString("2e5165f3-d6c5-5ffe-993e-53cef30514ea");
    private static final String CLASS_CNTT_46E_CODE = "K46_105_E";
    private static final String CLASS_CNTT_46E_NAME = "Công nghệ thông tin 46E";
    private static final String CLASS_CNTT_48A_NAME = "Công nghệ thông tin K48A";

    private static final String CUSTOM_DEPT_005_CODE = "005";
    private static final String CUSTOM_CLASS_005_CODE = "K46_005_A";
    private static final String CUSTOM_CLASS_005_NAME = "Lớp Test Leading Zero 46A";
    private static final String DUMMY_BCRYPT_HASH =
            "$2a$12$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ01234";

    private static final List<String> PROFILE_A_HEADERS = List.of(
            "StudentID", "StudentName", "LastName", "FirstName", "BirthPlace",
            "Gender", "Genders", "EthnicName", "ReligionName", "PermanentResidence",
            "StudentNameWithID", "IDCard", "GraduateLevelName", "GraduateLevelID", "StudyTypeID",
            "StudentTypeName", "StudyStatusID", "StudyStatusName", "CourseID", "CourseName",
            "CourseTime", "DepartmentId", "DepartmentCode", "DepartmentName", "SpecializationId",
            "SpecializationCode", "SpecializationName", "IntakeId", "IntakeNo", "IntakeProgramId",
            "IntakeProgramCode", "ProgramId", "ProgramLevelCode", "TrainingModeCode", "ClassId",
            "ClassStudentName", "Email", "BirthDay", "InferredSpecializationCode", "IntakeMatchMethod",
            "SpecializationMatchMethod", "NeedsReview", "DataIssues", "SourceFile", "SourceFiles"
    );

    private static final List<String> PROFILE_B_12_HEADERS = List.of(
            "StudentID", "StudentName", "ClassId", "ClassStudentName",
            "DepartmentCode", "DepartmentName", "SpecializationCode", "IntakeNo",
            "Email", "BirthDay", "Genders", "StudyStatusID"
    );

    private static final List<String> PROTECTED_LOGIN_IDS = List.of(
            "owner01", "owner02", "sv001", "sv002", "sv003", "admin01", "cvht01"
    );

    private static final Set<String> KNOWN_TEST_STUDENT_CODES = Set.of(
            "0151050001", "0151050002", "0251050001", "0251050002", "0251050003",
            "4651050201", "4651050202", "4651050203", "4651050204", "4651050205", "4651050206", "4651050207",
            "4651050211", "4651050212",
            "4651050221", "4651050222", "4651050223", "4651050224", "4651050225", "4651050226", "4651050227",
            "4651050034", "0151050099", "4651050301", "4651050302", "4651050303", "4651050304",
            "4651050305", "4651050306", "4651050307", "4651050308", "4651050309", "4651050310",
            "4651050401",
            "4651050701", "4651050702", "4651050703", "4651050704", "4651050705",
            "4651050706", "4651050707", "4651050708", "4651059999",
            "4651050801", "4651190001", "4651050802", "4651050803", "4651050804",
            "4651050810", "4651050811"
    );

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcClient jdbcClient;

    private ImportSamplesDbSeeder seeder;
    private String adminToken;
    private String studentToken;
    private String ownerToken;
    private UUID adminId;

    private final List<UUID> temporaryUserIds = new ArrayList<>();
    private final Set<String> temporaryLoginIds = new LinkedHashSet<>();

    @BeforeEach
    void setUp() {
        temporaryUserIds.clear();
        temporaryLoginIds.clear();
        temporaryLoginIds.add("4651059999");

        cleanupLeftoverCustomFixtures();

        seeder = new ImportSamplesDbSeeder(jdbcClient);
        seeder.seedAllParentCatalogsFromSamples();
        seeder.trackStudentCodes(KNOWN_TEST_STUDENT_CODES);

        adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
        studentToken = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        deleteTemporaryUsers();
        if (seeder != null) {
            seeder.cleanup();
        }
        cleanupLeftoverCustomFixtures();
    }

    @Test
    @DisplayName("REQ-004: Profile A 45-col & Profile B 12-col CSV/XLSX preserve leading zeros, NFC, and reject scientific notation")
    void profileA45ColAndProfileB12ColCsvAndXlsxPreserveLeadingZerosAndRejectScientificNotation() throws Exception {
        UUID dept005Id = seeder.ensureDepartment(null, CUSTOM_DEPT_005_CODE, "[005] Khoa Test Leading Zero");
        UUID class005Id = seeder.ensureOrgClass(
                null,
                CUSTOM_CLASS_005_CODE,
                CUSTOM_CLASS_005_NAME,
                "Khoa Test Leading Zero",
                (short) 2023,
                dept005Id,
                null
        );

        // 1. Profile A 45-col CSV with UTF-8 BOM, NFD Vietnamese, blank StudentName fallback, [105] prefix,
        // blank Genders -> Gender=false, quoted PermanentResidence with commas, and leading-zero codes
        byte[] profileACsvBytes = buildProfileA45ColCsv(dept005Id, class005Id);
        MockMultipartFile profileACsv = csvMultipart("profile-a-45col.csv", profileACsvBytes);

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(profileACsv)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(2))
                .andExpect(jsonPath("$.summary.validRows").value(2))
                .andExpect(jsonPath("$.summary.createdCount").value(2))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        Map<String, Object> hoaRow = loadUserAndProfile("0151050001");
        String hoaFullName = (String) hoaRow.get("full_name");
        assertThat(hoaFullName).isEqualTo("Nguyễn Thị Hoa");
        assertThat(Normalizer.isNormalized(hoaFullName, Normalizer.Form.NFC)).isTrue();
        assertThat(hoaRow.get("student_code")).isEqualTo("0151050001");
        assertThat(hoaRow.get("login_id")).isEqualTo("0151050001");
        assertThat(hoaRow.get("email")).isEqualTo("hoa0151050001@st.qnu.edu.vn");
        assertThat(hoaRow.get("id_card")).isEqualTo("052305001122");
        assertThat(hoaRow.get("gender")).isEqualTo("Nữ");
        assertThat(hoaRow.get("department_code")).isEqualTo("105");
        assertThat(hoaRow.get("personal_email")).isEqualTo("hoa.nguyen@gmail.com");

        Map<String, Object> tuanRow = loadUserAndProfile("0151050002");
        assertThat(tuanRow.get("full_name")).isEqualTo("Lê Minh Tuấn");
        assertThat(Normalizer.isNormalized((String) tuanRow.get("full_name"), Normalizer.Form.NFC)).isTrue();
        assertThat(tuanRow.get("department_code")).isEqualTo("005");
        assertThat(tuanRow.get("id_card")).isEqualTo("001205000001");
        assertThat(tuanRow.get("gender")).isEqualTo("Nam");

        // 2. Profile B 12-col CSV using class code K46_105_E without ClassId + scientific notation rejection
        String profileBCsvContent = String.join(",", PROFILE_B_12_HEADERS) + "\n"
                + "0251050001,Trần Quang Minh,," + CLASS_CNTT_46E_CODE
                + ",105,[105] Khoa Công nghệ thông tin,105,46,minh.tq@gmail.com,2005-04-12,Nam,1\n"
                + "4.65105E+09,Nguyễn Khoa Học,," + CLASS_CNTT_46E_CODE
                + ",105,Khoa Công nghệ thông tin,105,46,sci@gmail.com,01/05/2005,Nam,1\n";

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("profile-b-12col.csv", profileBCsvContent))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(2))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].rowNumber").value(3))
                .andExpect(jsonPath("$.errors[0].field").value("StudentID"))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_INVALID_STUDENT_ID_FORMAT))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value("4.65105E+09"));

        Map<String, Object> minhRow = loadUserAndProfile("0251050001");
        assertThat(minhRow.get("student_code")).isEqualTo("0251050001");
        assertThat(minhRow.get("login_id")).isEqualTo("0251050001");
        assertThat(minhRow.get("class_id")).isEqualTo(CLASS_CNTT_46E_ID);
        assertThat(minhRow.get("email")).isEqualTo("minh0251050001@st.qnu.edu.vn");

        // 3. Profile B .xlsx with sheet "SinhVien" (decoy sheet at index 0): text '@' StudentID + custom numeric IDCard
        byte[] sinhVienXlsx = buildWorkbookBytes(wb -> {
            Sheet decoy = wb.createSheet("DecoyIndexZero");
            createRow(decoy, 0, "WrongHeader");
            createRow(decoy, 1, "WrongValue");

            Sheet sheet = wb.createSheet("SinhVien");
            createRow(sheet, 0,
                    "StudentID", "StudentName", "ClassId", "ClassStudentName",
                    "DepartmentCode", "DepartmentName", "SpecializationCode", "IntakeNo",
                    "Email", "BirthDay", "Genders", "IDCard");

            DataFormat fmt = wb.createDataFormat();
            CellStyle textStyle = wb.createCellStyle();
            textStyle.setDataFormat(fmt.getFormat("@"));
            CellStyle idCardStyle = wb.createCellStyle();
            idCardStyle.setDataFormat(fmt.getFormat("000000000000"));

            Row row = sheet.createRow(1);
            Cell idCell = row.createCell(0);
            idCell.setCellStyle(textStyle);
            idCell.setCellValue("0251050002");
            row.createCell(1).setCellValue("Phạm Bảo Ngọc");
            row.createCell(2).setCellValue("");
            row.createCell(3).setCellValue(CUSTOM_CLASS_005_CODE);
            Cell deptCell = row.createCell(4);
            deptCell.setCellStyle(textStyle);
            deptCell.setCellValue("005");
            row.createCell(5).setCellValue("[005] Khoa Test Leading Zero");
            row.createCell(6).setCellValue("");
            row.createCell(7).setCellValue(46);
            row.createCell(8).setCellValue("ngoc.pb@gmail.com");
            row.createCell(9).setCellValue("10/06/2005");
            row.createCell(10).setCellValue("Nữ");
            Cell cardCell = row.createCell(11);
            cardCell.setCellStyle(idCardStyle);
            cardCell.setCellValue(1205000123L);
        });

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(xlsxMultipart("profile-b-sinhvien.xlsx", sinhVienXlsx))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(1))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        Map<String, Object> ngocRow = loadUserAndProfile("0251050002");
        assertThat(ngocRow.get("student_code")).isEqualTo("0251050002");
        assertThat(ngocRow.get("login_id")).isEqualTo("0251050002");
        assertThat(ngocRow.get("email")).isEqualTo("ngoc0251050002@st.qnu.edu.vn");
        assertThat(ngocRow.get("id_card")).isEqualTo("001205000123");
        assertThat(ngocRow.get("department_code")).isEqualTo("005");

        // 4. Profile B .xlsx with index-0 sheet "Sheet1": custom numeric 0000000000 StudentID, text '@' IDCard,
        // custom numeric 000 DepartmentCode, and scientific notation row rejected
        byte[] sheet1Xlsx = buildWorkbookBytes(wb -> {
            Sheet sheet = wb.createSheet("Sheet1");
            createRow(sheet, 0,
                    "StudentID", "StudentName", "ClassId", "ClassStudentName",
                    "DepartmentCode", "DepartmentName", "SpecializationCode", "IntakeNo",
                    "Email", "BirthDay", "Genders", "IDCard");

            DataFormat fmt = wb.createDataFormat();
            CellStyle textStyle = wb.createCellStyle();
            textStyle.setDataFormat(fmt.getFormat("@"));
            CellStyle tenDigitsStyle = wb.createCellStyle();
            tenDigitsStyle.setDataFormat(fmt.getFormat("0000000000"));
            CellStyle threeDigitsStyle = wb.createCellStyle();
            threeDigitsStyle.setDataFormat(fmt.getFormat("000"));

            Row validRow = sheet.createRow(1);
            Cell idCell = validRow.createCell(0);
            idCell.setCellStyle(tenDigitsStyle);
            idCell.setCellValue(251050003L);
            validRow.createCell(1).setCellValue("Võ Minh Trí");
            validRow.createCell(2).setCellValue(class005Id.toString());
            validRow.createCell(3).setCellValue(CUSTOM_CLASS_005_NAME);
            Cell deptCell = validRow.createCell(4);
            deptCell.setCellStyle(threeDigitsStyle);
            deptCell.setCellValue(5);
            validRow.createCell(5).setCellValue("Khoa Test Leading Zero");
            validRow.createCell(6).setCellValue("");
            validRow.createCell(7).setCellValue(46);
            validRow.createCell(8).setCellValue("tri.vm@gmail.com");
            validRow.createCell(9).setCellValue("15/08/2005");
            validRow.createCell(10).setCellValue("Nam");
            Cell cardCell = validRow.createCell(11);
            cardCell.setCellStyle(textStyle);
            cardCell.setCellValue("001205000456");

            Row sciRow = sheet.createRow(2);
            sciRow.createCell(0).setCellValue("4.65105E+09");
            sciRow.createCell(1).setCellValue("Lỗi Khoa Học");
            sciRow.createCell(2).setCellValue(class005Id.toString());
            sciRow.createCell(3).setCellValue(CUSTOM_CLASS_005_NAME);
        });

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(xlsxMultipart("profile-b-sheet1.xlsx", sheet1Xlsx))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(2))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].rowNumber").value(3))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_INVALID_STUDENT_ID_FORMAT));

        Map<String, Object> triRow = loadUserAndProfile("0251050003");
        assertThat(triRow.get("student_code")).isEqualTo("0251050003");
        assertThat(triRow.get("login_id")).isEqualTo("0251050003");
        assertThat(triRow.get("email")).isEqualTo("tri0251050003@st.qnu.edu.vn");
        assertThat(triRow.get("id_card")).isEqualTo("001205000456");
        assertThat(triRow.get("department_code")).isEqualTo("005");
    }

    @Test
    @DisplayName("REQ-005: Formula injection blocked across all 6 CSV triggers (=,+,-,@,\\t,\\r) and native XLSX FORMULA cell")
    void formulaInjectionBlockedForAllSixCsvTriggersAndNativeXlsxFormulaCell() throws Exception {
        String csvContent = "StudentID,StudentName,ClassId,ClassStudentName,Email,BirthPlace,PermanentResidence\n"
                + "4651050201,=CMD|' /C calc'!A0," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",f1@gmail.com,Bình Định,Quy Nhơn\n"
                + "4651050202,Nguyễn Văn Hai," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",+1+1@gmail.com,Bình Định,Quy Nhơn\n"
                + "4651050203,Nguyễn Văn Ba,,-CNTT46E,f3@gmail.com,Bình Định,Quy Nhơn\n"
                + "4651050204,Nguyễn Văn Bốn," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",f4@gmail.com,@SUM(1;1),Quy Nhơn\n"
                + "4651050205,Nguyễn Văn Năm," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",f5@gmail.com,Bình Định,\"\t=1+1\"\n"
                + "4651050206,Nguyễn Văn Sáu," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",f6@gmail.com,\"\r+CMD\",Quy Nhơn\n"
                + "4651050207,Nguyễn Văn Bảy," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",f7@gmail.com,Bình Định,Quy Nhơn\n";

        MvcResult csvResult = mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("formula-six-triggers.csv", csvContent))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(7))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(6))
                .andExpect(jsonPath("$.errors", hasSize(6)))
                .andReturn();

        String csvJson = csvResult.getResponse().getContentAsString();
        List<Map<String, Object>> csvErrors = JsonPath.read(csvJson, "$.errors");
        assertThat(csvErrors)
                .extracting(
                        e -> ((Number) e.get("rowNumber")).intValue(),
                        e -> (String) e.get("identifier"),
                        e -> (String) e.get("field"),
                        e -> (String) e.get("errorCode")
                )
                .containsExactly(
                        Tuple.tuple(2, "4651050201", "StudentName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(3, "4651050202", "Email", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(4, "4651050203", "ClassStudentName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(5, "4651050204", "BirthPlace", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(6, "4651050205", "PermanentResidence", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(7, "4651050206", "BirthPlace", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED)
                );

        List<String> persistedCsvCodes = findExistingStudentCodes(List.of(
                "4651050201", "4651050202", "4651050203", "4651050204", "4651050205", "4651050206", "4651050207"
        ));
        assertThat(persistedCsvCodes).containsExactly("4651050207");

        // Native Excel CellType.FORMULA in BirthPlace + valid sibling
        byte[] formulaXlsx = buildWorkbookBytes(wb -> {
            Sheet sheet = wb.createSheet("Students");
            createRow(sheet, 0, "StudentID", "StudentName", "ClassId", "ClassStudentName", "BirthPlace");

            Row tainted = sheet.createRow(1);
            tainted.createCell(0).setCellValue("4651050211");
            tainted.createCell(1).setCellValue("Nguyễn Công Thức");
            tainted.createCell(2).setCellValue(CLASS_CNTT_46E_ID.toString());
            tainted.createCell(3).setCellValue(CLASS_CNTT_46E_NAME);
            Cell formulaCell = tainted.createCell(4, CellType.FORMULA);
            formulaCell.setCellFormula("SUM(1,1)");

            Row valid = sheet.createRow(2);
            valid.createCell(0).setCellValue("4651050212");
            valid.createCell(1).setCellValue("Nguyễn Hợp Lệ");
            valid.createCell(2).setCellValue(CLASS_CNTT_46E_ID.toString());
            valid.createCell(3).setCellValue(CLASS_CNTT_46E_NAME);
            valid.createCell(4).setCellValue("Bình Định");
        });

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(xlsxMultipart("formula-native.xlsx", formulaXlsx))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(2))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].rowNumber").value(2))
                .andExpect(jsonPath("$.errors[0].identifier").value("4651050211"))
                .andExpect(jsonPath("$.errors[0].field").value("BirthPlace"))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value("=SUM(1,1)"));

        List<String> persistedXlsxCodes = findExistingStudentCodes(List.of("4651050211", "4651050212"));
        assertThat(persistedXlsxCodes).containsExactly("4651050212");
    }

    @Test
    @DisplayName("REQ-005 Regression: Leading-whitespace formula injection payloads blocked before trim and never persisted")
    void leadingWhitespaceFormulaInjectionPayloadsBlockedBeforeTrim() throws Exception {
        String csvContent = "StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,Email,QnuEmail,BirthPlace\n"
                + "4651050221,Nguyễn Văn Một," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,m1@gmail.com, =1+1@st.qnu.edu.vn,Bình Định\n"
                + "4651050222,Nguyễn Văn Hai," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105, +1+1@gmail.com,,Bình Định\n"
                + "4651050223,\" =CMD|' /C calc'!A0\"," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,m3@gmail.com,,Bình Định\n"
                + "4651050224, -An," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,m4@gmail.com,,Bình Định\n"
                + "4651050225,Nguyễn Văn Năm," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,m5@gmail.com,,  @SUM(1;1)\n"
                + "4651050226,Nguyễn Văn Sáu," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",  =105,m6@gmail.com,,Bình Định\n"
                + "4651050227,  Võ Hoài An  ," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ", 105 , m7@gmail.com ,,Bình Định\n";

        MvcResult result = mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("formula-leading-whitespace.csv", csvContent))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(7))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(6))
                .andExpect(jsonPath("$.errors", hasSize(6)))
                .andReturn();

        List<Map<String, Object>> errors = JsonPath.read(result.getResponse().getContentAsString(), "$.errors");
        assertThat(errors)
                .extracting(
                        e -> ((Number) e.get("rowNumber")).intValue(),
                        e -> (String) e.get("identifier"),
                        e -> (String) e.get("field"),
                        e -> (String) e.get("errorCode")
                )
                .containsExactly(
                        Tuple.tuple(2, "4651050221", "QnuEmail", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(3, "4651050222", "Email", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(4, "4651050223", "StudentName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(5, "4651050224", "StudentName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(6, "4651050225", "BirthPlace", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(7, "4651050226", "DepartmentCode", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED)
                );

        List<String> persistedCodes = findExistingStudentCodes(List.of(
                "4651050221", "4651050222", "4651050223", "4651050224", "4651050225", "4651050226", "4651050227"
        ));
        assertThat(persistedCodes).containsExactly("4651050227");
        assertThat(loadUserAndProfile("4651050227").get("full_name")).isEqualTo("Võ Hoài An");
    }

    @Test
    @DisplayName("REQ-006: QnuEmail auto-gen, explicit priority, domain allowlist, collisions, shared personal_email, and google_sub preservation")
    void qnuEmailAutoGenerationExplicitPriorityAllowlistCollisionsNonUniquePersonalEmailAndGoogleSubPreservation() throws Exception {
        String batch1Csv = "StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,SpecializationCode,IntakeNo,Email,QnuEmail,StudyStatusID\n"
                // Row 2: blank QnuEmail auto-generates cuong4651050034@st.qnu.edu.vn
                + "4651050034,Trần Thanh Cường," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,cuong.personal@gmail.com,,1\n"
                // Row 3: blank QnuEmail handles đ/Đ -> d and leading zero 0151050099
                + "0151050099,Đặng Đức Đạt," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,dat.personal@gmail.com,,1\n"
                // Row 4: explicit QnuEmail on st.qnu.edu.vn takes priority
                + "4651050301,Lê Minh An," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,an301@gmail.com,custom.student@st.qnu.edu.vn,1\n"
                // Row 5: explicit QnuEmail on qnu.edu.vn lowercased and takes priority
                + "4651050302,Phạm Gia Bảo," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,bao302@gmail.com,Custom.Name@QNU.EDU.VN,1\n"
                // Rows 6-8: disallowed / spoofed domains -> ROW_INVALID_EMAIL
                + "4651050303,Nguyễn Văn C," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,,attacker@evil-st.qnu.edu.vn,1\n"
                + "4651050304,Nguyễn Văn D," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,,student@gmail.com,1\n"
                + "4651050305,Nguyễn Văn E," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,,sv@fake.st.qnu.edu.vn,1\n"
                // Row 9: intra-file case-insensitive duplicate QnuEmail with row 2 -> ROW_DUPLICATE_QNU_EMAIL
                + "4651050306,Nguyễn Văn F," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,,CUONG4651050034@ST.QNU.EDU.VN,1\n"
                // Row 10: intra-file case-insensitive duplicate QnuEmail with row 5 -> ROW_DUPLICATE_QNU_EMAIL
                + "4651050310,Nguyễn Văn G," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,,custom.name@qnu.edu.vn,1\n"
                // Rows 11-12: two distinct students sharing shared.personal@gmail.com -> both succeed
                + "4651050308,Hoàng Thị Mai," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,shared.personal@gmail.com,,1\n"
                + "4651050309,Hoàng Thị Lan," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,shared.personal@gmail.com,,1\n";

        MvcResult batch1Result = mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("qnu-email-batch1.csv", batch1Csv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(11))
                .andExpect(jsonPath("$.summary.createdCount").value(6))
                .andExpect(jsonPath("$.summary.errorCount").value(5))
                .andExpect(jsonPath("$.errors", hasSize(5)))
                .andReturn();

        List<Map<String, Object>> batch1Errors = JsonPath.read(batch1Result.getResponse().getContentAsString(), "$.errors");
        assertThat(batch1Errors)
                .extracting(
                        e -> ((Number) e.get("rowNumber")).intValue(),
                        e -> (String) e.get("identifier"),
                        e -> (String) e.get("errorCode")
                )
                .containsExactly(
                        Tuple.tuple(6, "4651050303", ImportErrorCode.ROW_INVALID_EMAIL),
                        Tuple.tuple(7, "4651050304", ImportErrorCode.ROW_INVALID_EMAIL),
                        Tuple.tuple(8, "4651050305", ImportErrorCode.ROW_INVALID_EMAIL),
                        Tuple.tuple(9, "4651050306", ImportErrorCode.ROW_DUPLICATE_QNU_EMAIL),
                        Tuple.tuple(10, "4651050310", ImportErrorCode.ROW_DUPLICATE_QNU_EMAIL)
                );

        assertThat(loadUserAndProfile("4651050034").get("email")).isEqualTo("cuong4651050034@st.qnu.edu.vn");
        assertThat(loadUserAndProfile("0151050099").get("email")).isEqualTo("dat0151050099@st.qnu.edu.vn");
        assertThat(loadUserAndProfile("4651050301").get("email")).isEqualTo("custom.student@st.qnu.edu.vn");
        assertThat(loadUserAndProfile("4651050302").get("email")).isEqualTo("custom.name@qnu.edu.vn");

        Map<String, Object> maiRow = loadUserAndProfile("4651050308");
        Map<String, Object> lanRow = loadUserAndProfile("4651050309");
        assertThat(maiRow.get("personal_email")).isEqualTo("shared.personal@gmail.com");
        assertThat(lanRow.get("personal_email")).isEqualTo("shared.personal@gmail.com");
        assertThat(maiRow.get("email")).isEqualTo("mai4651050308@st.qnu.edu.vn");
        assertThat(lanRow.get("email")).isEqualTo("lan4651050309@st.qnu.edu.vn");

        // DB uq_app_user_email_lower collision against already-persisted custom.name@qnu.edu.vn
        String dbCollisionCsv = "StudentID,StudentName,ClassId,ClassStudentName,QnuEmail\n"
                + "4651050307,Trần Trùng DB," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",CUSTOM.NAME@QNU.EDU.VN\n";
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("qnu-email-db-collision.csv", dbCollisionCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].identifier").value("4651050307"))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_DUPLICATE_QNU_EMAIL));

        // Existing student linked to google_sub, status='LOCKED', and extra role CLASS_REPRESENTATIVE
        Map<String, Object> cuongBefore = loadUserAndProfile("4651050034");
        UUID cuongUserId = (UUID) cuongBefore.get("id");
        String originalHash = (String) cuongBefore.get("password_hash");

        jdbcClient.sql("UPDATE app_user SET google_sub = :sub, status = 'LOCKED' WHERE id = :id")
                .param("sub", "google-sub-4651050034")
                .param("id", cuongUserId)
                .update();
        jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:id, 'CLASS_REPRESENTATIVE')")
                .param("id", cuongUserId)
                .update();

        String overrideCsv = "StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,SpecializationCode,IntakeNo,QnuEmail,StudyStatusID\n"
                + "4651050034,Trần Thanh Cường," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,override4651050034@qnu.edu.vn,1\n";

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("qnu-email-override.csv", overrideCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        Map<String, Object> cuongAfter = loadUserAndProfile("4651050034");
        assertThat(cuongAfter.get("email")).isEqualTo("override4651050034@qnu.edu.vn");
        assertThat(cuongAfter.get("google_sub")).isEqualTo("google-sub-4651050034");
        assertThat(cuongAfter.get("password_hash")).isEqualTo(originalHash);
        assertThat(cuongAfter.get("status")).isEqualTo("LOCKED");

        List<String> roles = jdbcClient.sql("SELECT role FROM user_role WHERE user_id = :id ORDER BY role")
                .param("id", cuongUserId)
                .query(String.class)
                .list();
        assertThat(roles).containsExactlyInAnyOrder("CLASS_REPRESENTATIVE", "STUDENT");
    }

    @Test
    @DisplayName("REQ-007: File-level 4xx errors make zero DB/audit mutations and RBAC rejects all non-admin callers")
    void fileLevelErrorsReturnExact4xxWithZeroMutationsAndRbacRejectsAllNonAdminRoles() throws Exception {
        int usersBefore = countAppUsers();
        int profilesBefore = countStudentProfiles();
        int batchAuditsBefore = countBatchAudits();

        // 1. 400 FILE_EMPTY: 0-byte .csv, header-only .csv, missing 'file' multipart part
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("zero.csv", new byte[0]))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_EMPTY"));

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("header-only.csv", "\uFEFFStudentID,StudentName,ClassStudentName\n\n"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_EMPTY"));

        mockMvc.perform(multipart(IMPORT_URL)
                        .param("dryRun", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_EMPTY"));

        // 2. 400 FILE_INVALID_ENCODING: invalid UTF-8 bytes & NUL byte
        byte[] invalidUtf8 = new byte[]{
                'S', 't', 'u', 'd', 'e', 'n', 't', 'I', 'D', ',', 'S', 't', 'u', 'd', 'e', 'n', 't', 'N', 'a', 'm', 'e',
                '\n', '4', '6', '5', '1', '0', '5', '0', '4', '0', '1', ',', (byte) 0xFF, (byte) 0xFE, '\n'
        };
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("bad-utf8.csv", invalidUtf8))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_INVALID_ENCODING"));

        byte[] nulBytes = ("StudentID,StudentName,ClassStudentName\n4651050401,Nguyen\0,K46_105_E\n")
                .getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("nul-byte.csv", nulBytes))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_INVALID_ENCODING"));

        // 3. 400 FILE_MALFORMED_CSV: unclosed quote & ragged column count
        String unclosedQuoteCsv = "StudentID,StudentName,ClassStudentName\n4651050401,\"Võ Hoài An,K46_105_E\n";
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("unclosed-quote.csv", unclosedQuoteCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_MALFORMED_CSV"));

        String mismatchedColsCsv = "StudentID,StudentName,ClassStudentName\n4651050401,Võ Hoài An\n";
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("mismatched-cols.csv", mismatchedColsCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_MALFORMED_CSV"));

        // 4. 400 FILE_CORRUPTED: corrupt .xlsx bytes
        byte[] corruptXlsx = new byte[]{0x50, 0x4B, 0x03, 0x04, 'g', 'a', 'r', 'b', 'a', 'g', 'e'};
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(xlsxMultipart("corrupt.xlsx", corruptXlsx))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_CORRUPTED"));

        // 5. 400 FILE_MISSING_REQUIRED_COLUMNS: missing StudentID and ClassId/ClassStudentName
        String missingColsCsv = "StudentName,Email\nVõ Hoài An,an@gmail.com\n";
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("missing-cols.csv", missingColsCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_MISSING_REQUIRED_COLUMNS"))
                .andExpect(jsonPath("$.details.missingColumns", containsInAnyOrder("StudentID", "ClassId/ClassStudentName")));

        // 6. 415 FILE_UNSUPPORTED_MEDIA_TYPE: .pdf, .txt, OLE2 .xls disguised as .xlsx, non-multipart request
        byte[] pdfBytes = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.US_ASCII);
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(new MockMultipartFile("file", "students.pdf", "application/pdf", pdfBytes))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("FILE_UNSUPPORTED_MEDIA_TYPE"));

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(new MockMultipartFile("file", "students.txt", "text/plain",
                                "StudentID,StudentName,ClassStudentName\n4651050401,An,K46_105_E\n".getBytes(StandardCharsets.UTF_8)))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("FILE_UNSUPPORTED_MEDIA_TYPE"));

        byte[] ole2Magic = new byte[]{
                (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
        };
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(xlsxMultipart("legacy-xls-disguised.xlsx", ole2Magic))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("FILE_UNSUPPORTED_MEDIA_TYPE"));

        mockMvc.perform(post(IMPORT_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("FILE_UNSUPPORTED_MEDIA_TYPE"));

        // 7. 422 FILE_ROW_LIMIT_EXCEEDED: 10,001 data rows
        StringBuilder overLimitCsv = new StringBuilder(480_000);
        overLimitCsv.append("StudentID,StudentName,ClassStudentName\n");
        for (int i = 0; i < 10_001; i++) {
            overLimitCsv.append("46510").append(String.format("%05d", i))
                    .append(",Sinh Vien ").append(i)
                    .append(",K46_105_E\n");
        }
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("over-10k.csv", overLimitCsv.toString()))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("FILE_ROW_LIMIT_EXCEEDED"));

        // 8. 400 VALIDATION_FAILED: invalid importMode and invalid template format
        MockMultipartFile minimalValidCsv = csvMultipart("minimal.csv",
                "StudentID,StudentName,ClassId,ClassStudentName\n4651050401,Nguyễn Văn An,"
                        + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + "\n");

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(minimalValidCsv)
                        .param("importMode", "INVALID")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mockMvc.perform(get(TEMPLATE_URL)
                        .param("format", "pdf")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 9. RBAC: anonymous (401) and STUDENT, CLASS_REPRESENTATIVE, EVENT_OWNER, CVHT (403)
        mockMvc.perform(multipart(IMPORT_URL).file(minimalValidCsv))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(get(TEMPLATE_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        String bcsToken = createTemporaryUserWithSession("CLASS_REPRESENTATIVE");
        String cvhtToken = createTemporaryUserWithSession("CVHT");

        // Re-check counts before RBAC non-admin probes (temporary RBAC users added 2 rows, measure delta from here)
        int usersAfterTempSeed = countAppUsers();
        int profilesAfterTempSeed = countStudentProfiles();
        assertThat(usersAfterTempSeed).isEqualTo(usersBefore + 2);
        assertThat(profilesAfterTempSeed).isEqualTo(profilesBefore);
        assertThat(countBatchAudits()).isEqualTo(batchAuditsBefore);

        for (String forbiddenToken : List.of(studentToken, bcsToken, ownerToken, cvhtToken)) {
            mockMvc.perform(multipart(IMPORT_URL)
                            .file(minimalValidCsv)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + forbiddenToken))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));

            mockMvc.perform(get(TEMPLATE_URL)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + forbiddenToken))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        assertThat(countAppUsers()).isEqualTo(usersAfterTempSeed);
        assertThat(countStudentProfiles()).isEqualTo(profilesAfterTempSeed);
        assertThat(countBatchAudits()).isEqualTo(batchAuditsBefore);
    }

    @Test
    @DisplayName("REQ-008: Cross-field errors, warnings, StudyStatusID session revocation, allowClassTransfer & audit security")
    void crossFieldErrorsWarningsStudyStatusSessionRevocationClassTransferAndAuditSecurity() throws Exception {
        // Insert non-student app_user with login_id="4651059999" and student_code=NULL for ROW_DUPLICATE_LOGIN_ID
        UUID nonStudentId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, status)
                        VALUES (:id, '4651059999', :hash, 'Cán bộ Quản trị', NULL, 'ACTIVE')
                        """)
                .param("id", nonStudentId)
                .param("hash", DUMMY_BCRYPT_HASH)
                .update();
        temporaryUserIds.add(nonStudentId);

        String overlongName = "A".repeat(151);
        String overlongEmail = "a".repeat(141) + "@gmail.com";
        String crossFieldCsv = "StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,DepartmentName,SpecializationCode,IntakeNo,Email,StudyStatusID\n"
                // Row 2: ROW_INVALID_UUID_FORMAT
                + "4651050701,Nguyễn Văn A,bad-uuid-format," + CLASS_CNTT_46E_NAME + ",105,,105,46,,1\n"
                // Row 3: ROW_CLASS_ID_NAME_MISMATCH
                + "4651050702,Nguyễn Văn B," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_48A_NAME + ",105,,105,46,,1\n"
                // Row 4: ROW_DEPARTMENT_CLASS_MISMATCH
                + "4651050703,Nguyễn Văn C," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",201,[201] Khoa Sư phạm,105,46,,1\n"
                // Row 5: ROW_SPECIALIZATION_CLASS_MISMATCH
                + "4651050704,Nguyễn Văn D," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,,119,46,,1\n"
                // Row 6: ROW_INVALID_STUDY_STATUS
                + "4651050705,Nguyễn Văn E," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,,105,46,,5\n"
                // Row 7: ROW_DUPLICATE_LOGIN_ID
                + "4651059999,Nguyễn Văn F," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,,105,46,,1\n"
                // Row 8: ROW_FIELD_TOO_LONG (StudentName > 150)
                + "4651050706," + overlongName + "," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,,105,46,,1\n"
                // Row 9: ROW_FIELD_TOO_LONG (Email > 150)
                + "4651050708,Nguyễn Văn H," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,,105,46," + overlongEmail + ",1\n"
                // Row 10: ROW_INVALID_STUDENT_NAME
                + "4651050707,Nguyen Van 123," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,,105,46,,1\n"
                // Row 11: WARN_COHORT_CLASS_DIFF (K46 student in K48_105_A -> succeeds)
                + "4651050801,Nguyễn Học Ghép," + CLASS_CNTT_48A_ID + "," + CLASS_CNTT_48A_NAME + ",105,,105,46,hocghep@gmail.com,1\n"
                // Row 12: WARN_STUDENT_ID_SPEC_DIFF (4651190001 in spec 105 class K46_105_E -> succeeds)
                + "4651190001,Nguyễn Chuyển Ngành," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,,105,46,chuyennganh@gmail.com,1\n";

        String crossFieldTraceId = "edge-cross-" + UUID.randomUUID();
        MvcResult crossResult = mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("cross-field.csv", crossFieldCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", crossFieldTraceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(11))
                .andExpect(jsonPath("$.summary.createdCount").value(2))
                .andExpect(jsonPath("$.summary.errorCount").value(9))
                .andReturn();

        String crossJson = crossResult.getResponse().getContentAsString();
        assertResponseHasNoSecretsOrPii(crossJson, "hocghep@gmail.com", "chuyennganh@gmail.com");

        List<Map<String, Object>> crossErrors = JsonPath.read(crossJson, "$.errors");
        assertThat(crossErrors)
                .extracting(
                        e -> ((Number) e.get("rowNumber")).intValue(),
                        e -> (String) e.get("field"),
                        e -> (String) e.get("errorCode")
                )
                .containsExactly(
                        Tuple.tuple(2, "ClassId", ImportErrorCode.ROW_INVALID_UUID_FORMAT),
                        Tuple.tuple(3, "ClassStudentName", ImportErrorCode.ROW_CLASS_ID_NAME_MISMATCH),
                        Tuple.tuple(4, "DepartmentCode", ImportErrorCode.ROW_DEPARTMENT_CLASS_MISMATCH),
                        Tuple.tuple(5, "SpecializationCode", ImportErrorCode.ROW_SPECIALIZATION_CLASS_MISMATCH),
                        Tuple.tuple(6, "StudyStatusID", ImportErrorCode.ROW_INVALID_STUDY_STATUS),
                        Tuple.tuple(7, "StudentID", ImportErrorCode.ROW_DUPLICATE_LOGIN_ID),
                        Tuple.tuple(8, "StudentName", ImportErrorCode.ROW_FIELD_TOO_LONG),
                        Tuple.tuple(9, "Email", ImportErrorCode.ROW_FIELD_TOO_LONG),
                        Tuple.tuple(10, "StudentName", ImportErrorCode.ROW_INVALID_STUDENT_NAME)
                );

        List<Map<String, Object>> crossWarnings = JsonPath.read(crossJson, "$.warnings");
        assertThat(crossWarnings)
                .extracting(
                        w -> (String) w.get("identifier"),
                        w -> (String) w.get("warningCode")
                )
                .contains(
                        Tuple.tuple("4651050801", ImportErrorCode.WARN_COHORT_CLASS_DIFF),
                        Tuple.tuple("4651190001", ImportErrorCode.WARN_STUDENT_ID_SPEC_DIFF)
                );

        assertThat(findExistingStudentCodes(List.of("4651050801", "4651190001")))
                .containsExactlyInAnyOrder("4651050801", "4651190001");

        // StudyStatusID lifecycle: 2, 3, 7 -> LOCKED; ACTIVE (1) -> LOCKED (3) revokes session; LOCKED + 1 stays LOCKED
        String statusCreateCsv = "StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,SpecializationCode,IntakeNo,Email,StudyStatusID\n"
                + "4651050802,Nguyễn Nghỉ Tạm," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,,2\n"
                + "4651050803,Nguyễn Buộc Thôi," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,,3\n"
                + "4651050804,Nguyễn Chuyển Trường," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,,7\n"
                + "4651050810,Nguyễn Đang Học," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,pii.leak.check@gmail.com,1\n"
                + "4651050811,Nguyễn Chuyển Lớp," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,transfer.pii@gmail.com,1\n";

        String statusBatchTraceId = "edge-status-create-" + UUID.randomUUID();
        MvcResult statusCreateResult = mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("status-create.csv", statusCreateCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", statusBatchTraceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(5))
                .andExpect(jsonPath("$.summary.errorCount").value(0))
                .andReturn();

        assertResponseHasNoSecretsOrPii(
                statusCreateResult.getResponse().getContentAsString(),
                "pii.leak.check@gmail.com",
                "transfer.pii@gmail.com"
        );

        assertThat(loadUserAndProfile("4651050802").get("status")).isEqualTo("LOCKED");
        assertThat(((Number) loadUserAndProfile("4651050802").get("study_status_code")).shortValue()).isEqualTo((short) 2);
        assertThat(loadUserAndProfile("4651050803").get("status")).isEqualTo("LOCKED");
        assertThat(((Number) loadUserAndProfile("4651050803").get("study_status_code")).shortValue()).isEqualTo((short) 3);
        assertThat(loadUserAndProfile("4651050804").get("status")).isEqualTo("LOCKED");
        assertThat(((Number) loadUserAndProfile("4651050804").get("study_status_code")).shortValue()).isEqualTo((short) 7);

        Map<String, Object> activeStudent = loadUserAndProfile("4651050810");
        assertThat(activeStudent.get("status")).isEqualTo("ACTIVE");
        UUID activeStudentId = (UUID) activeStudent.get("id");
        UUID activeSessionId = insertActiveSession(activeStudentId, "refresh-hash-status-810");
        String activeStudentJwt = TestAuth.createToken(activeStudentId, activeSessionId, List.of("STUDENT"), CLASS_CNTT_46E_ID);

        mockMvc.perform(get(AUTH_ME_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + activeStudentJwt))
                .andExpect(status().isOk());

        // Re-import ACTIVE student with StudyStatusID=3 -> LOCKED, auth_version++, session revoked -> 401 SESSION_REVOKED
        String lockReimportCsv = "StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,SpecializationCode,IntakeNo,StudyStatusID\n"
                + "4651050810,Nguyễn Đang Học," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,3\n";
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("status-lock.csv", lockReimportCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        Map<String, Object> lockedAfter = loadUserAndProfile("4651050810");
        assertThat(lockedAfter.get("status")).isEqualTo("LOCKED");
        assertThat(((Number) lockedAfter.get("study_status_code")).shortValue()).isEqualTo((short) 3);
        assertThat(((Number) lockedAfter.get("auth_version")).intValue()).isEqualTo(1);
        assertSessionRevoked(activeSessionId);

        mockMvc.perform(get(AUTH_ME_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + activeStudentJwt))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        // Re-import LOCKED student with StudyStatusID=1 -> stays LOCKED (no auto-unlock)
        String unlockAttemptCsv = "StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,SpecializationCode,IntakeNo,StudyStatusID\n"
                + "4651050810,Nguyễn Đang Học," + CLASS_CNTT_46E_ID + "," + CLASS_CNTT_46E_NAME + ",105,105,46,1\n";
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("status-unlock-attempt.csv", unlockAttemptCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));
        assertThat(loadUserAndProfile("4651050810").get("status")).isEqualTo("LOCKED");

        // allowClassTransfer=false (default) vs allowClassTransfer=true
        UUID transferStudentId = (UUID) loadUserAndProfile("4651050811").get("id");
        UUID transferSessionId = insertActiveSession(transferStudentId, "refresh-hash-transfer-811");
        String transferJwt = TestAuth.createToken(transferStudentId, transferSessionId, List.of("STUDENT"), CLASS_CNTT_46E_ID);

        mockMvc.perform(get(AUTH_ME_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + transferJwt))
                .andExpect(status().isOk());

        String transferCsv = "StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,SpecializationCode\n"
                + "4651050811,Nguyễn Chuyển Lớp," + CLASS_CNTT_48A_ID + "," + CLASS_CNTT_48A_NAME + ",105,105\n";

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("class-transfer.csv", transferCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_CLASS_CHANGE_REQUIRES_CONFIRMATION));

        assertThat(loadUserAndProfile("4651050811").get("class_id")).isEqualTo(CLASS_CNTT_46E_ID);

        String transferTraceId = "edge-transfer-" + UUID.randomUUID();
        MvcResult transferResult = mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("class-transfer.csv", transferCsv))
                        .param("allowClassTransfer", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", transferTraceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0))
                .andReturn();

        assertResponseHasNoSecretsOrPii(
                transferResult.getResponse().getContentAsString(),
                "transfer.pii@gmail.com"
        );

        Map<String, Object> transferredAfter = loadUserAndProfile("4651050811");
        assertThat(transferredAfter.get("class_id")).isEqualTo(CLASS_CNTT_48A_ID);
        assertThat(((Number) transferredAfter.get("auth_version")).intValue()).isEqualTo(1);
        assertSessionRevoked(transferSessionId);

        mockMvc.perform(get(AUTH_ME_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + transferJwt))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        // R7: Verify USER_IMPORT_BATCH & STUDENT_CLASS_TRANSFER audit logs contain no secrets or personalEmail
        AuditLog batchAudit = auditLogRepository.findByActionOrderByOccurredAtDesc("USER_IMPORT_BATCH").stream()
                .filter(log -> statusBatchTraceId.equals(log.getRequestId()))
                .findFirst()
                .orElseThrow();
        assertThat(batchAudit.getActorId()).isEqualTo(adminId);
        assertAuditDetailsSafe(batchAudit, "pii.leak.check@gmail.com", "transfer.pii@gmail.com");

        List<AuditLog> transferAudits = auditLogRepository
                .findByTargetTypeAndTargetIdOrderByOccurredAtAsc("USER", transferStudentId.toString());
        assertThat(transferAudits).anySatisfy(log -> {
            assertThat(log.getAction()).isEqualTo("STUDENT_CLASS_TRANSFER");
            assertThat(log.getRequestId()).isEqualTo(transferTraceId);
            assertThat(log.getDetails())
                    .containsEntry("studentCode", "4651050811")
                    .containsEntry("fromClassId", CLASS_CNTT_46E_ID.toString())
                    .containsEntry("toClassId", CLASS_CNTT_48A_ID.toString());
            assertAuditDetailsSafe(log, "transfer.pii@gmail.com");
        });
    }

    private byte[] buildProfileA45ColCsv(UUID dept005Id, UUID class005Id) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
             CSVPrinter printer = new CSVPrinter(writer, CSVFormat.DEFAULT)) {
            writer.write('\uFEFF');
            printer.printRecord(PROFILE_A_HEADERS);

            String[] row1 = new String[45];
            Arrays.fill(row1, "");
            row1[0] = "0151050001";
            row1[1] = ""; // Blank StudentName -> falls back to LastName + FirstName
            row1[2] = Normalizer.normalize("Nguyễn Thị", Normalizer.Form.NFD);
            row1[3] = Normalizer.normalize("Hoa", Normalizer.Form.NFD);
            row1[4] = "Bình Định";
            row1[5] = "false"; // Blank Genders -> falls back to Gender=false (Nữ)
            row1[6] = "";
            row1[9] = "Số 08, Huỳnh Thúc Kháng, Quy Nhơn";
            row1[11] = "052305001122";
            row1[16] = "1";
            row1[17] = "Còn học";
            row1[22] = "105";
            row1[23] = "[105] Khoa Công nghệ thông tin";
            row1[25] = "105";
            row1[26] = "Công nghệ thông tin";
            row1[28] = "46";
            row1[29] = "PROG-105-46";
            row1[34] = CLASS_CNTT_46E_ID.toString();
            row1[35] = CLASS_CNTT_46E_NAME;
            row1[36] = "hoa.nguyen@gmail.com";
            row1[37] = "01/03/2005";
            printer.printRecord((Object[]) row1);

            String[] row2 = new String[45];
            Arrays.fill(row2, "");
            row2[0] = "0151050002";
            row2[1] = Normalizer.normalize("Lê Minh Tuấn", Normalizer.Form.NFD);
            row2[4] = "Gia Lai";
            row2[5] = "true";
            row2[6] = "";
            row2[9] = "Số 12, Trần Phú, Quy Nhơn";
            row2[11] = "001205000001";
            row2[16] = "1";
            row2[17] = "Còn học";
            row2[21] = dept005Id.toString();
            row2[22] = CUSTOM_DEPT_005_CODE;
            row2[23] = "[005] Khoa Test Leading Zero";
            row2[28] = "46";
            row2[29] = "PROG-005-46";
            row2[34] = class005Id.toString();
            row2[35] = CUSTOM_CLASS_005_NAME;
            row2[36] = "tuan.le@gmail.com";
            row2[37] = "02/04/2005";
            printer.printRecord((Object[]) row2);

            printer.flush();
            return out.toByteArray();
        }
    }

    private String createTemporaryUserWithSession(String role) {
        UUID userId = UUID.randomUUID();
        String suffix = userId.toString().substring(0, 8);
        String loginId = "edge_" + role.toLowerCase() + "_" + suffix;

        jdbcClient.sql("""
                        INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, status)
                        VALUES (:id, :loginId, :hash, :fullName, NULL, 'ACTIVE')
                        """)
                .param("id", userId)
                .param("loginId", loginId)
                .param("hash", DUMMY_BCRYPT_HASH)
                .param("fullName", "Temp " + role)
                .update();

        jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:userId, :role)")
                .param("userId", userId)
                .param("role", role)
                .update();

        UUID sessionId = insertActiveSession(userId, "refresh-hash-" + suffix);
        temporaryUserIds.add(userId);
        temporaryLoginIds.add(loginId);

        return TestAuth.createToken(userId, sessionId, List.of(role), null);
    }

    private UUID insertActiveSession(UUID userId, String refreshHash) {
        UUID sessionId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO auth_session (id, user_id, issued_at, expires_at, refresh_token_hash, remember_me)
                        VALUES (:sid, :uid, now(), now() + interval '1 day', :refreshHash, true)
                        """)
                .param("sid", sessionId)
                .param("uid", userId)
                .param("refreshHash", refreshHash)
                .update();
        return sessionId;
    }

    private void assertSessionRevoked(UUID sessionId) {
        Map<String, Object> sessionRow = jdbcClient.sql(
                        "SELECT revoked_at, refresh_token_hash FROM auth_session WHERE id = :sid")
                .param("sid", sessionId)
                .query()
                .singleRow();
        assertThat(sessionRow.get("revoked_at")).isNotNull();
        assertThat(sessionRow.get("refresh_token_hash")).isNull();
    }

    private static void assertResponseHasNoSecretsOrPii(String responseJson, String... forbiddenEmails) {
        String lower = responseJson.toLowerCase();
        assertThat(responseJson).doesNotContain("$2a$");
        assertThat(lower)
                .doesNotContain("passwordhash")
                .doesNotContain("password")
                .doesNotContain("token");
        for (String email : forbiddenEmails) {
            assertThat(lower).doesNotContain(email.toLowerCase());
        }
    }

    private static void assertAuditDetailsSafe(AuditLog audit, String... forbiddenEmails) {
        Map<String, Object> details = audit.getDetails();
        assertThat(details).doesNotContainKeys("password", "passwordHash", "token", "personalEmail");
        String serialized = details.toString().toLowerCase();
        assertThat(details.toString()).doesNotContain("$2a$");
        assertThat(serialized)
                .doesNotContain("passwordhash")
                .doesNotContain("password")
                .doesNotContain("token")
                .doesNotContain("personalemail");
        for (String email : forbiddenEmails) {
            assertThat(serialized).doesNotContain(email.toLowerCase());
        }
    }

    private Map<String, Object> loadUserAndProfile(String studentCode) {
        return jdbcClient.sql("""
                        SELECT u.*, sp.personal_email, sp.birth_date, sp.gender, sp.id_card,
                               sp.study_status_code, sp.intake_no, sp.specialization_code, sp.department_code
                        FROM app_user u
                        LEFT JOIN student_profile sp ON sp.user_id = u.id
                        WHERE u.student_code = :code
                        """)
                .param("code", studentCode)
                .query()
                .singleRow();
    }

    private List<String> findExistingStudentCodes(List<String> candidateCodes) {
        return jdbcClient.sql("""
                        SELECT student_code FROM app_user
                        WHERE student_code IN (:codes)
                        ORDER BY student_code
                        """)
                .param("codes", candidateCodes)
                .query(String.class)
                .list();
    }

    private int countAppUsers() {
        return jdbcClient.sql("SELECT COUNT(*) FROM app_user").query(Integer.class).single();
    }

    private int countStudentProfiles() {
        return jdbcClient.sql("SELECT COUNT(*) FROM student_profile").query(Integer.class).single();
    }

    private int countBatchAudits() {
        return auditLogRepository.findByActionOrderByOccurredAtDesc("USER_IMPORT_BATCH").size();
    }

    private void deleteTemporaryUsers() {
        Set<UUID> ids = new LinkedHashSet<>(temporaryUserIds);
        if (!temporaryLoginIds.isEmpty()) {
            ids.addAll(jdbcClient.sql("""
                            SELECT id FROM app_user
                            WHERE login_id IN (:loginIds)
                              AND login_id NOT IN (:protectedLoginIds)
                            """)
                    .param("loginIds", temporaryLoginIds)
                    .param("protectedLoginIds", PROTECTED_LOGIN_IDS)
                    .query(UUID.class)
                    .list());
        }
        deleteUsersByIds(ids);
        temporaryUserIds.clear();
    }

    private void cleanupLeftoverCustomFixtures() {
        Set<UUID> userIds = new LinkedHashSet<>();
        userIds.addAll(jdbcClient.sql("""
                        SELECT id FROM app_user
                        WHERE (student_code IN (:codes) OR login_id IN (:codes) OR login_id LIKE 'edge_%')
                          AND login_id NOT IN (:protectedLoginIds)
                        """)
                .param("codes", KNOWN_TEST_STUDENT_CODES)
                .param("protectedLoginIds", PROTECTED_LOGIN_IDS)
                .query(UUID.class)
                .list());

        List<UUID> customClassIds = jdbcClient.sql("SELECT id FROM org_class WHERE code = :code")
                .param("code", CUSTOM_CLASS_005_CODE)
                .query(UUID.class)
                .list();
        if (!customClassIds.isEmpty()) {
            userIds.addAll(jdbcClient.sql("""
                            SELECT id FROM app_user
                            WHERE class_id IN (:classIds)
                              AND login_id NOT IN (:protectedLoginIds)
                            """)
                    .param("classIds", customClassIds)
                    .param("protectedLoginIds", PROTECTED_LOGIN_IDS)
                    .query(UUID.class)
                    .list());
        }

        List<UUID> customDeptIds = jdbcClient.sql("SELECT id FROM org_department WHERE code = :code")
                .param("code", CUSTOM_DEPT_005_CODE)
                .query(UUID.class)
                .list();
        if (!customDeptIds.isEmpty()) {
            userIds.addAll(jdbcClient.sql("""
                            SELECT id FROM app_user
                            WHERE unit_id IN (:deptIds)
                              AND login_id NOT IN (:protectedLoginIds)
                            """)
                    .param("deptIds", customDeptIds)
                    .param("protectedLoginIds", PROTECTED_LOGIN_IDS)
                    .query(UUID.class)
                    .list());
        }

        deleteUsersByIds(userIds);

        if (!customClassIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM org_class WHERE id IN (:ids)")
                    .param("ids", customClassIds)
                    .update();
        }
        if (!customDeptIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM org_department WHERE id IN (:ids)")
                    .param("ids", customDeptIds)
                    .update();
        }
    }

    private void deleteUsersByIds(Set<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        List<UUID> distinctIds = userIds.stream().distinct().toList();
        jdbcClient.sql("DELETE FROM student_profile WHERE user_id IN (:ids)")
                .param("ids", distinctIds)
                .update();
        jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (:ids)")
                .param("ids", distinctIds)
                .update();
        jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:ids)")
                .param("ids", distinctIds)
                .update();
        jdbcClient.sql("DELETE FROM credential_tokens WHERE user_id IN (:ids)")
                .param("ids", distinctIds)
                .update();
        jdbcClient.sql("DELETE FROM app_user WHERE id IN (:ids)")
                .param("ids", distinctIds)
                .update();
    }

    private static MockMultipartFile csvMultipart(String fileName, String content) {
        return csvMultipart(fileName, content.getBytes(StandardCharsets.UTF_8));
    }

    private static MockMultipartFile csvMultipart(String fileName, byte[] bytes) {
        return new MockMultipartFile("file", fileName, "text/csv", bytes);
    }

    private static MockMultipartFile xlsxMultipart(String fileName, byte[] bytes) {
        return new MockMultipartFile(
                "file",
                fileName,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                bytes
        );
    }

    private static byte[] buildWorkbookBytes(WorkbookConfigurer configurer) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            configurer.configure(workbook);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private static void createRow(Sheet sheet, int rowIndex, String... values) {
        Row row = sheet.createRow(rowIndex);
        for (int i = 0; i < values.length; i++) {
            row.createCell(i).setCellValue(values[i]);
        }
    }

    @FunctionalInterface
    private interface WorkbookConfigurer {
        void configure(XSSFWorkbook workbook);
    }
}
