package vn.edu.qnu.events.importer;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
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

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AcademicCatalogImportSamplesIT {

    private static final String DEPT_IMPORT_URL = "/api/v1/admin/imports/departments";
    private static final String SPEC_IMPORT_URL = "/api/v1/admin/imports/specializations";
    private static final String INTAKE_IMPORT_URL = "/api/v1/admin/imports/intake-programs";
    private static final String CLASS_IMPORT_URL = "/api/v1/admin/imports/classes";
    private static final String STUDENT_IMPORT_URL = "/api/v1/admin/imports/students";
    private static final String AUDIT_ACTION_CATALOG_BATCH = "CATALOG_IMPORT_BATCH";

    private static final List<String> PROTECTED_LOGIN_IDS = List.of(
            "owner01", "owner02", "sv001", "sv002", "sv003", "admin01", "cvht01"
    );

    private static final List<String> SAMPLE_DEPT_CODES = List.of(
            "101", "105", "108", "109", "110", "111", "112", "113", "114", "115", "116", "201", "202", "203"
    );
    private static final List<String> SAMPLE_SPEC_CODES = List.of(
            "101", "105", "1051", "119", "120", "130", "409", "410", "411", "412", "502", "503", "752"
    );
    private static final List<String> SAMPLE_INTAKE_CODES = List.of(
            "101DHCQK46", "101DHCQK47", "101DHCQK48", "105DHCQK48", "105DHCQK49",
            "119DHCQK48", "119DHCQK49", "409DHCQK49", "410DHCQK48", "411DHCQK48",
            "752DHCQK49", "999DHCQK49", "101DHCQK49"
    );
    private static final List<String> SAMPLE_CLASS_CODES = List.of(
            "K46_105_E", "K48_105_A", "K49_105_A", "K46_101", "K48_101_A",
            "K48_101_B", "K49_101_A", "K49_101_B", "K49_119", "K49_410",
            "K49_105_ERR", "K49_999"
    );
    private static final List<String> SAMPLE_STUDENT_CODES = List.of(
            "4651050001", "4651050002", "4651050005",
            "4651010001", "4651010002",
            "4851010001", "4851010003",
            "4951010001", "4951010002",
            "4851050001"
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
    private UUID adminId;

    @BeforeEach
    void setUp() {
        seeder = new ImportSamplesDbSeeder(jdbcClient);
        cleanupCatalogAndStudentFixtures();
        adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        cleanupCatalogAndStudentFixtures();
    }

    @Test
    @DisplayName("REQ-003..007 & REQ-009: Sequential valid samples, dryRun, idempotency, modes, rename cascade & QE-62 handoff")
    void sequentialValidSamplesDryRunIdempotencyModesRenameCascadeAndStudentHandoff() throws Exception {
        int batchAuditsBefore = countCatalogBatchAudits();
        assertThat(countTableRows("org_department", SAMPLE_DEPT_CODES)).isZero();

        // 1a. Department dryRun=true -> 12/12 planned, 0 DB/audit writes
        MockMultipartFile deptValidFile = seeder.readSampleCsv("department-valid-sample.csv");
        mockMvc.perform(multipart(DEPT_IMPORT_URL)
                        .file(deptValidFile)
                        .param("dryRun", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("DEPARTMENT"))
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.importMode").value("UPSERT"))
                .andExpect(jsonPath("$.summary.totalRows").value(12))
                .andExpect(jsonPath("$.summary.validRows").value(12))
                .andExpect(jsonPath("$.summary.createdCount").value(12))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        assertThat(countTableRows("org_department", SAMPLE_DEPT_CODES)).isZero();
        assertThat(countCatalogBatchAudits()).isEqualTo(batchAuditsBefore);

        // 1b. Department commit (dryRun=false) -> 12/12 created, [code] stripped in name, raw_name preserved
        String deptTraceId = "dept-valid-" + UUID.randomUUID();
        mockMvc.perform(multipart(DEPT_IMPORT_URL)
                        .file(deptValidFile)
                        .param("dryRun", "false")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", deptTraceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.summary.totalRows").value(12))
                .andExpect(jsonPath("$.summary.validRows").value(12))
                .andExpect(jsonPath("$.summary.createdCount").value(12))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        assertThat(countTableRows("org_department", SAMPLE_DEPT_CODES)).isEqualTo(12);
        Map<String, Object> dept105 = jdbcClient.sql("SELECT id, name, raw_name FROM org_department WHERE code = '105'")
                .query()
                .singleRow();
        assertThat(dept105.get("id")).isEqualTo(UUID.fromString("24d2865f-ad8b-4c86-8a70-745045a98fbc"));
        assertThat(dept105.get("name")).isEqualTo("Khoa Công nghệ thông tin");
        assertThat(dept105.get("raw_name")).isEqualTo("[105] Khoa Công nghệ thông tin");

        AuditLog deptAudit = findCatalogBatchAuditByRequestId(deptTraceId);
        assertThat(deptAudit.getActorId()).isEqualTo(adminId);
        assertThat(deptAudit.getDetails())
                .containsEntry("entityType", "DEPARTMENT")
                .containsEntry("createdCount", 12);

        // 1c. Department idempotent 2nd run, CREATE_ONLY, SKIP_EXISTING
        assertIdempotentAndModeVariants(DEPT_IMPORT_URL, deptValidFile, 12, "ROW_ALREADY_EXISTS");

        // 2. Specialization valid sample (10/10, 1051 -> parent 105) + modes
        MockMultipartFile specValidFile = seeder.readSampleCsv("specialization-valid-sample.csv");
        mockMvc.perform(multipart(SPEC_IMPORT_URL)
                        .file(specValidFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("SPECIALIZATION"))
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(10))
                .andExpect(jsonPath("$.summary.createdCount").value(10))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        UUID spec105Id = UUID.fromString("0d03377f-f79f-4f20-840e-ef1390b4dd40");
        UUID spec1051ParentId = jdbcClient.sql("SELECT parent_id FROM org_specialization WHERE code = '1051'")
                .query(UUID.class)
                .single();
        assertThat(spec1051ParentId).isEqualTo(spec105Id);
        assertIdempotentAndModeVariants(SPEC_IMPORT_URL, specValidFile, 10, "ROW_ALREADY_EXISTS");

        // 3a. IntakeProgram valid sample BEFORE spec 411 -> 7 created + 1 error on row 9 (411)
        MockMultipartFile intakeValidFile = seeder.readSampleCsv("intake-program-valid-sample.csv");
        mockMvc.perform(multipart(INTAKE_IMPORT_URL)
                        .file(intakeValidFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("INTAKE_PROGRAM"))
                .andExpect(jsonPath("$.summary.totalRows").value(8))
                .andExpect(jsonPath("$.summary.validRows").value(7))
                .andExpect(jsonPath("$.summary.createdCount").value(7))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].rowNumber").value(9))
                .andExpect(jsonPath("$.errors[0].identifier").value("411DHCQK48"))
                .andExpect(jsonPath("$.errors[0].field").value("SpecializationCode"))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_SPECIALIZATION_NOT_FOUND))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value("411"));

        // 3b. Import specialization 411, then re-run intake-program-valid-sample.csv -> 8/8 valid (1 created + 7 unchanged)
        String addSpec411Csv = """
                SpecializationId,DepartmentId,SpecializationCode,SpecializationName,ParentSpecializationId,IsActive,Abbreviation,EnglishName,DepartmentCode
                ce55c627-2ff7-495d-896d-5fe8c4cb4e14,1e05a8fb-7c1c-4c29-9adc-39113d3f70c0,411,Khoa học dữ liệu,,true,KHDL,Data Science,101
                """;
        mockMvc.perform(multipart(SPEC_IMPORT_URL)
                        .file(csvMultipart("spec-411.csv", addSpec411Csv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        mockMvc.perform(multipart(INTAKE_IMPORT_URL)
                        .file(intakeValidFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(8))
                .andExpect(jsonPath("$.summary.validRows").value(8))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.unchangedCount").value(7))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        assertIdempotentAndModeVariants(INTAKE_IMPORT_URL, intakeValidFile, 8, "ROW_ALREADY_EXISTS");

        // 4. Class valid sample (10/10) + modes
        MockMultipartFile classValidFile = seeder.readSampleCsv("class-valid-sample.csv");
        mockMvc.perform(multipart(CLASS_IMPORT_URL)
                        .file(classValidFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("CLASS"))
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(10))
                .andExpect(jsonPath("$.summary.createdCount").value(10))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        assertThat(countTableRows("org_class", SAMPLE_CLASS_CODES)).isEqualTo(10);
        assertIdempotentAndModeVariants(CLASS_IMPORT_URL, classValidFile, 10, "ROW_ALREADY_EXISTS");

        // 5. Handoff to QE-62 student-valid-sample.csv -> 10/10 created, 2nd run 10/10 unchanged
        MockMultipartFile studentValidFile = seeder.readSampleCsv("student-valid-sample.csv");
        mockMvc.perform(multipart(STUDENT_IMPORT_URL)
                        .file(studentValidFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("STUDENT"))
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(10))
                .andExpect(jsonPath("$.summary.createdCount").value(10))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        mockMvc.perform(multipart(STUDENT_IMPORT_URL)
                        .file(studentValidFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(10))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        // 6. Department rename cascade to org_class.faculty_name in the same transaction
        String renamedDeptCsv = """
                DepartmentCode,DepartmentId,DepartmentName,Parent,ParentID
                105,24d2865f-ad8b-4c86-8a70-745045a98fbc,[105] Khoa Công nghệ thông tin và Truyền thông,,
                """;
        mockMvc.perform(multipart(DEPT_IMPORT_URL)
                        .file(csvMultipart("rename-dept-105.csv", renamedDeptCsv))
                        .param("importMode", "UPSERT")
                        .param("dryRun", "false")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        Map<String, Object> renamedDept = jdbcClient.sql("SELECT name, raw_name FROM org_department WHERE code = '105'")
                .query()
                .singleRow();
        assertThat(renamedDept.get("name")).isEqualTo("Khoa Công nghệ thông tin và Truyền thông");
        assertThat(renamedDept.get("raw_name")).isEqualTo("[105] Khoa Công nghệ thông tin và Truyền thông");

        List<String> dept105ClassFaculties = jdbcClient.sql("""
                        SELECT DISTINCT faculty_name
                        FROM org_class
                        WHERE department_id = '24d2865f-ad8b-4c86-8a70-745045a98fbc'::uuid
                        """)
                .query(String.class)
                .list();
        assertThat(dept105ClassFaculties).containsExactly("Khoa Công nghệ thông tin và Truyền thông");

        List<String> dept201ClassFaculties = jdbcClient.sql("""
                        SELECT DISTINCT faculty_name
                        FROM org_class
                        WHERE department_id = 'd0f597d3-f893-4967-b2da-70be84945ea7'::uuid
                        """)
                .query(String.class)
                .list();
        assertThat(dept201ClassFaculties).containsExactly("Khoa Sư phạm");
    }

    @Test
    @DisplayName("REQ-003..007 & REQ-009: Invalid sample fixtures return exact rowNumber, field, errorCode & partial commit")
    void invalidSampleFixturesReturnExactRowErrorsAndPartialCommits() throws Exception {
        // 1. department-invalid-sample.csv: 2 valid (105, 201), 7 errors
        MockMultipartFile deptInvalidFile = seeder.readSampleCsv("department-invalid-sample.csv");
        mockMvc.perform(multipart(DEPT_IMPORT_URL)
                        .file(deptInvalidFile)
                        .param("dryRun", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.summary.totalRows").value(9))
                .andExpect(jsonPath("$.summary.validRows").value(2))
                .andExpect(jsonPath("$.summary.errorCount").value(7));
        assertThat(countTableRows("org_department", SAMPLE_DEPT_CODES)).isZero();

        MvcResult deptInvalidResult = mockMvc.perform(multipart(DEPT_IMPORT_URL)
                        .file(deptInvalidFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(9))
                .andExpect(jsonPath("$.summary.validRows").value(2))
                .andExpect(jsonPath("$.summary.createdCount").value(2))
                .andExpect(jsonPath("$.summary.errorCount").value(7))
                .andExpect(jsonPath("$.errors", hasSize(7)))
                .andReturn();

        assertErrorTuples(deptInvalidResult, List.of(
                Tuple.tuple(3, "DepartmentCode", ImportErrorCode.ROW_MISSING_REQUIRED_FIELD),
                Tuple.tuple(4, "DepartmentCode", ImportErrorCode.ROW_DUPLICATE_CODE_IN_FILE),
                Tuple.tuple(5, "DepartmentId", ImportErrorCode.ROW_INVALID_UUID_FORMAT),
                Tuple.tuple(6, "DepartmentName", ImportErrorCode.ROW_MISSING_REQUIRED_FIELD),
                Tuple.tuple(7, "Parent", ImportErrorCode.ROW_PARENT_NOT_FOUND),
                Tuple.tuple(8, "Parent", ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                Tuple.tuple(9, "DepartmentName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED)
        ));
        assertThat(findCodesInTable("org_department", SAMPLE_DEPT_CODES)).containsExactlyInAnyOrder("105", "201");

        // 2. Seed valid departments, then run specialization-invalid-sample.csv: 1 valid (105), 7 errors
        mockMvc.perform(multipart(DEPT_IMPORT_URL)
                        .file(seeder.readSampleCsv("department-valid-sample.csv"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.validRows").value(12));

        MvcResult specInvalidResult = mockMvc.perform(multipart(SPEC_IMPORT_URL)
                        .file(seeder.readSampleCsv("specialization-invalid-sample.csv"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(8))
                .andExpect(jsonPath("$.summary.validRows").value(1))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(7))
                .andExpect(jsonPath("$.errors", hasSize(7)))
                .andReturn();

        assertErrorTuples(specInvalidResult, List.of(
                Tuple.tuple(3, "SpecializationCode", ImportErrorCode.ROW_INVALID_SPEC_CODE_FORMAT),
                Tuple.tuple(4, "SpecializationCode", ImportErrorCode.ROW_DUPLICATE_CODE_IN_FILE),
                Tuple.tuple(5, "SpecializationName", ImportErrorCode.ROW_MISSING_REQUIRED_FIELD),
                Tuple.tuple(6, "DepartmentCode", ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND),
                Tuple.tuple(7, "DepartmentId", ImportErrorCode.ROW_DEPARTMENT_ID_CODE_MISMATCH),
                Tuple.tuple(8, "ParentSpecializationId", ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                Tuple.tuple(9, "SpecializationName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED)
        ));
        assertThat(findCodesInTable("org_specialization", SAMPLE_SPEC_CODES)).containsExactly("105");

        // 3. Seed valid specializations, then run intake-program-invalid-sample.csv: 1 valid (105DHCQK48), 7 errors
        mockMvc.perform(multipart(SPEC_IMPORT_URL)
                        .file(seeder.readSampleCsv("specialization-valid-sample.csv"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.validRows").value(10));

        MvcResult intakeInvalidResult = mockMvc.perform(multipart(INTAKE_IMPORT_URL)
                        .file(seeder.readSampleCsv("intake-program-invalid-sample.csv"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(8))
                .andExpect(jsonPath("$.summary.validRows").value(1))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(7))
                .andExpect(jsonPath("$.errors", hasSize(7)))
                .andReturn();

        assertErrorTuples(intakeInvalidResult, List.of(
                Tuple.tuple(3, "IntakeProgramCode", ImportErrorCode.ROW_INVALID_PROGRAM_CODE_FORMAT),
                Tuple.tuple(4, "IntakeProgramCode", ImportErrorCode.ROW_DUPLICATE_CODE_IN_FILE),
                Tuple.tuple(5, "IntakeProgramCode", ImportErrorCode.ROW_PROGRAM_CODE_SPEC_MISMATCH),
                Tuple.tuple(6, "IntakeProgramCode", ImportErrorCode.ROW_PROGRAM_CODE_INTAKE_MISMATCH),
                Tuple.tuple(7, "StartYear", ImportErrorCode.ROW_INVALID_START_YEAR),
                Tuple.tuple(8, "SpecializationCode", ImportErrorCode.ROW_SPECIALIZATION_NOT_FOUND),
                Tuple.tuple(9, "DepartmentCode", ImportErrorCode.ROW_DEPARTMENT_SPEC_MISMATCH)
        ));
        assertThat(findCodesInTable("intake_program", SAMPLE_INTAKE_CODES)).containsExactly("105DHCQK48");

        // 4. Run class-invalid-sample.csv: 1 valid (K46_105_E), 7 errors
        MvcResult classInvalidResult = mockMvc.perform(multipart(CLASS_IMPORT_URL)
                        .file(seeder.readSampleCsv("class-invalid-sample.csv"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(8))
                .andExpect(jsonPath("$.summary.validRows").value(1))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(7))
                .andExpect(jsonPath("$.errors", hasSize(7)))
                .andReturn();

        assertErrorTuples(classInvalidResult, List.of(
                Tuple.tuple(3, "SpecializationCode", ImportErrorCode.ROW_UNRESOLVED_SPECIALIZATION),
                Tuple.tuple(4, "SpecializationCode", ImportErrorCode.ROW_UNRESOLVED_SPECIALIZATION),
                Tuple.tuple(5, "SpecializationCode", ImportErrorCode.ROW_UNRESOLVED_SPECIALIZATION),
                Tuple.tuple(6, "ClassCode", ImportErrorCode.ROW_DUPLICATE_CLASS_IN_FILE),
                Tuple.tuple(7, "ClassCode", ImportErrorCode.ROW_CLASS_CODE_TOO_LONG),
                Tuple.tuple(8, "SpecializationCode", ImportErrorCode.ROW_DEPARTMENT_SPEC_MISMATCH),
                Tuple.tuple(9, "DepartmentCode", ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND)
        ));
        assertThat(findCodesInTable("org_class", SAMPLE_CLASS_CODES)).containsExactly("K46_105_E");
    }

    private void assertIdempotentAndModeVariants(
            String url,
            MockMultipartFile file,
            int expectedRows,
            String expectedAlreadyExistsCode
    ) throws Exception {
        // 2nd UPSERT run -> all unchanged
        mockMvc.perform(multipart(url)
                        .file(file)
                        .param("importMode", "UPSERT")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(expectedRows))
                .andExpect(jsonPath("$.summary.validRows").value(expectedRows))
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(expectedRows))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        // CREATE_ONLY -> all rejected with ROW_ALREADY_EXISTS
        MvcResult createOnlyResult = mockMvc.perform(multipart(url)
                        .file(file)
                        .param("importMode", "CREATE_ONLY")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(expectedRows))
                .andExpect(jsonPath("$.summary.validRows").value(0))
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(expectedRows))
                .andExpect(jsonPath("$.errors", hasSize(expectedRows)))
                .andReturn();
        List<String> createOnlyCodes = JsonPath.read(createOnlyResult.getResponse().getContentAsString(), "$.errors[*].errorCode");
        assertThat(createOnlyCodes).containsOnly(expectedAlreadyExistsCode);

        // SKIP_EXISTING -> all counted as unchanged
        mockMvc.perform(multipart(url)
                        .file(file)
                        .param("importMode", "SKIP_EXISTING")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(expectedRows))
                .andExpect(jsonPath("$.summary.validRows").value(expectedRows))
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(expectedRows))
                .andExpect(jsonPath("$.summary.errorCount").value(0));
    }

    private static void assertErrorTuples(MvcResult result, List<Tuple> expectedTuples) throws Exception {
        List<Map<String, Object>> errors = JsonPath.read(result.getResponse().getContentAsString(), "$.errors");
        assertThat(errors)
                .extracting(
                        e -> ((Number) e.get("rowNumber")).intValue(),
                        e -> (String) e.get("field"),
                        e -> (String) e.get("errorCode")
                )
                .containsExactlyElementsOf(expectedTuples);
    }

    private static MockMultipartFile csvMultipart(String fileName, String content) {
        return new MockMultipartFile("file", fileName, "text/csv", content.getBytes(StandardCharsets.UTF_8));
    }

    private int countCatalogBatchAudits() {
        return auditLogRepository.findByActionOrderByOccurredAtDesc(AUDIT_ACTION_CATALOG_BATCH).size();
    }

    private AuditLog findCatalogBatchAuditByRequestId(String requestId) {
        return auditLogRepository.findByActionOrderByOccurredAtDesc(AUDIT_ACTION_CATALOG_BATCH).stream()
                .filter(log -> requestId.equals(log.getRequestId()))
                .findFirst()
                .orElseThrow();
    }

    private int countTableRows(String tableName, List<String> codes) {
        Integer count = jdbcClient.sql("SELECT COUNT(*) FROM " + tableName + " WHERE code IN (:codes)")
                .param("codes", codes)
                .query(Integer.class)
                .single();
        return count != null ? count : 0;
    }

    private List<String> findCodesInTable(String tableName, List<String> codes) {
        return jdbcClient.sql("SELECT code FROM " + tableName + " WHERE code IN (:codes) ORDER BY code")
                .param("codes", codes)
                .query(String.class)
                .list();
    }

    private void cleanupCatalogAndStudentFixtures() {
        List<UUID> classIds = jdbcClient.sql("""
                        SELECT id FROM org_class
                        WHERE code IN (:codes)
                           OR department_id IN (SELECT id FROM org_department WHERE code IN (:deptCodes))
                           OR specialization_id IN (SELECT id FROM org_specialization WHERE code IN (:specCodes))
                        """)
                .param("codes", SAMPLE_CLASS_CODES)
                .param("deptCodes", SAMPLE_DEPT_CODES)
                .param("specCodes", SAMPLE_SPEC_CODES)
                .query(UUID.class)
                .list();

        Set<UUID> userIdsToDelete = new LinkedHashSet<>(jdbcClient.sql("""
                        SELECT id FROM app_user
                        WHERE (student_code IN (:codes) OR login_id IN (:codes))
                          AND login_id NOT IN (:protectedLoginIds)
                        """)
                .param("codes", SAMPLE_STUDENT_CODES)
                .param("protectedLoginIds", PROTECTED_LOGIN_IDS)
                .query(UUID.class)
                .list());

        if (!classIds.isEmpty()) {
            userIdsToDelete.addAll(jdbcClient.sql("""
                            SELECT id FROM app_user
                            WHERE class_id IN (:classIds)
                              AND login_id NOT IN (:protectedLoginIds)
                            """)
                    .param("classIds", classIds)
                    .param("protectedLoginIds", PROTECTED_LOGIN_IDS)
                    .query(UUID.class)
                    .list());
        }

        if (!userIdsToDelete.isEmpty()) {
            List<UUID> ids = List.copyOf(userIdsToDelete);
            jdbcClient.sql("DELETE FROM student_profile WHERE user_id IN (:ids)").param("ids", ids).update();
            jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (:ids)").param("ids", ids).update();
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:ids)").param("ids", ids).update();
            jdbcClient.sql("DELETE FROM credential_tokens WHERE user_id IN (:ids)").param("ids", ids).update();
            jdbcClient.sql("DELETE FROM app_user WHERE id IN (:ids)").param("ids", ids).update();
        }

        if (!classIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM org_class WHERE id IN (:ids)").param("ids", classIds).update();
        }

        jdbcClient.sql("""
                        DELETE FROM intake_program
                        WHERE code IN (:codes)
                           OR department_id IN (SELECT id FROM org_department WHERE code IN (:deptCodes))
                           OR specialization_id IN (SELECT id FROM org_specialization WHERE code IN (:specCodes))
                        """)
                .param("codes", SAMPLE_INTAKE_CODES)
                .param("deptCodes", SAMPLE_DEPT_CODES)
                .param("specCodes", SAMPLE_SPEC_CODES)
                .update();

        List<UUID> specIds = jdbcClient.sql("""
                        SELECT id FROM org_specialization
                        WHERE code IN (:codes)
                           OR department_id IN (SELECT id FROM org_department WHERE code IN (:deptCodes))
                        """)
                .param("codes", SAMPLE_SPEC_CODES)
                .param("deptCodes", SAMPLE_DEPT_CODES)
                .query(UUID.class)
                .list();
        deleteHierarchyLeavesFirst("org_specialization", specIds);

        List<UUID> deptIds = jdbcClient.sql("SELECT id FROM org_department WHERE code IN (:codes)")
                .param("codes", SAMPLE_DEPT_CODES)
                .query(UUID.class)
                .list();
        deleteHierarchyLeavesFirst("org_department", deptIds);
    }

    private void deleteHierarchyLeavesFirst(String tableName, List<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        String sql = """
                DELETE FROM %s t
                WHERE t.id IN (:ids)
                  AND NOT EXISTS (
                      SELECT 1 FROM %s c WHERE c.parent_id = t.id
                  )
                """.formatted(tableName, tableName);
        int deleted;
        do {
            deleted = jdbcClient.sql(sql).param("ids", ids).update();
        } while (deleted > 0);
    }
}
