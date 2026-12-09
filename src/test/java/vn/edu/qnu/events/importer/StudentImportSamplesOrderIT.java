package vn.edu.qnu.events.importer;

import com.jayway.jsonpath.JsonPath;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.audit.AuditLog;
import vn.edu.qnu.events.audit.AuditLogRepository;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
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
class StudentImportSamplesOrderIT {

    private static final String IMPORT_URL = "/api/v1/admin/imports/students";
    private static final String AUDIT_ACTION_BATCH = "USER_IMPORT_BATCH";

    private static final UUID CLASS_CNTT_46E_ID = UUID.fromString("915d2d89-8562-500a-a0ab-7a4d0bc27601");

    private static final List<String> VALID_SAMPLE_CODES = List.of(
            "4651050001", "4651050002", "4651050005",
            "4651010001", "4651010002",
            "4851010001", "4851010003",
            "4951010001", "4951010002",
            "4851050001"
    );

    private static final List<String> INVALID_SAMPLE_CANDIDATE_CODES = List.of(
            "4651050001", "465105009A", "4651050347", "4651050160",
            "4651050099", "4651050100", "4651160033", "4651050177",
            "4651050188", "4951010001", "4851010001"
    );

    private static final List<String> INVALID_SAMPLE_REJECTED_CODES = List.of(
            "465105009A", "4651050347", "4651050160", "4651050099",
            "4651050100", "4651160033", "4651050177", "4651050188"
    );

    private static final List<String> CUSTOM_TEST_STUDENT_CODES = List.of(
            "4651050201", "4651050202", "4651050203", "4651050204"
    );

    private static final Map<String, String> EXPECTED_VALID_SAMPLE_EMAILS = Map.of(
            "4651050001", "an4651050001@st.qnu.edu.vn",
            "4651050002", "anh4651050002@st.qnu.edu.vn",
            "4651050005", "anh4651050005@st.qnu.edu.vn",
            "4651010001", "an4651010001@st.qnu.edu.vn",
            "4651010002", "bao4651010002@st.qnu.edu.vn",
            "4851010001", "anh4851010001@st.qnu.edu.vn",
            "4851010003", "binh4851010003@st.qnu.edu.vn",
            "4951010001", "anh4951010001@st.qnu.edu.vn",
            "4951010002", "anh4951010002@st.qnu.edu.vn",
            "4851050001", "khoa4851050001@st.qnu.edu.vn"
    );

    private static final Map<String, String> EXPECTED_VALID_SAMPLE_ID_CARDS = Map.of(
            "4651050001", "052305001122",
            "4651050002", "052305002233",
            "4651050005", "052205003344",
            "4651010001", "064205001302",
            "4651010002", "052205002025",
            "4851010001", "066207007578",
            "4851010003", "056207005977",
            "4951010001", "054208006095",
            "4951010002", "067308006582",
            "4851050001", "052207009988"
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

    @Autowired
    private PasswordEncoder passwordEncoder;

    private ImportSamplesDbSeeder seeder;
    private String adminToken;
    private UUID adminId;

    @BeforeEach
    void setUp() {
        seeder = new ImportSamplesDbSeeder(jdbcClient);
        seeder.trackStudentCodes(VALID_SAMPLE_CODES);
        seeder.trackStudentCodes(INVALID_SAMPLE_CANDIDATE_CODES);
        seeder.trackStudentCodes(CUSTOM_TEST_STUDENT_CODES);
        seeder.cleanup();
        seeder.deleteClassesBySampleIds();

        adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        if (seeder != null) {
            seeder.cleanup();
        }
    }

    @Test
    @DisplayName("Parent-before-child (REQ-002): student-valid-sample dryRun, commit, 2nd UPSERT, CREATE_ONLY, and SKIP_EXISTING")
    void parentBeforeChild_validSampleDryRunUpsertIdempotentCreateOnlySkipExisting() throws Exception {
        seeder.seedAllParentCatalogsFromSamples();

        // Sanity-check parent catalog seeding from sample CSVs (prefix strip + 1051 -> 105 hierarchy)
        Map<String, Object> dept105 = jdbcClient.sql("SELECT name, raw_name FROM org_department WHERE code = '105'")
                .query()
                .singleRow();
        assertThat(dept105.get("name")).isEqualTo("Khoa Công nghệ thông tin");
        assertThat(dept105.get("raw_name")).isEqualTo("[105] Khoa Công nghệ thông tin");

        MockMultipartFile validFile = seeder.readSampleCsv("student-valid-sample.csv");
        int usersBefore = countAppUsers();
        int profilesBefore = countStudentProfiles();
        int rolesBefore = countStudentRoles();
        int batchAuditsBefore = countBatchAudits();

        // 1. Preview (dryRun=true)
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .param("dryRun", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", "it-samples-valid-dryrun"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("STUDENT"))
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.importMode").value("UPSERT"))
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(10))
                .andExpect(jsonPath("$.summary.createdCount").value(10))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(0))
                .andExpect(jsonPath("$.summary.warningCount").value(5))
                .andExpect(jsonPath("$.errors", hasSize(0)))
                .andExpect(jsonPath("$.warnings", hasSize(5)));

        assertThat(countAppUsers()).isEqualTo(usersBefore);
        assertThat(countStudentProfiles()).isEqualTo(profilesBefore);
        assertThat(countStudentRoles()).isEqualTo(rolesBefore);
        assertThat(countBatchAudits()).isEqualTo(batchAuditsBefore);

        // 2. Commit (dryRun=false, UPSERT)
        String commitTraceId = "it-samples-valid-commit-" + UUID.randomUUID();
        MvcResult commitResult = mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .param("dryRun", "false")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", commitTraceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("STUDENT"))
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.importMode").value("UPSERT"))
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(10))
                .andExpect(jsonPath("$.summary.createdCount").value(10))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(0))
                .andExpect(jsonPath("$.summary.warningCount").value(5))
                .andExpect(jsonPath("$.errors", hasSize(0)))
                .andExpect(jsonPath("$.warnings", hasSize(5)))
                .andReturn();

        String commitBody = commitResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(commitBody)
                .doesNotContain("$2a$")
                .doesNotContain("$2b$")
                .doesNotContain("passwordHash")
                .doesNotContain("activationToken")
                .doesNotContain("Demo@12345");

        assertThat(countAppUsers()).isEqualTo(usersBefore + 10);
        assertThat(countStudentProfiles()).isEqualTo(profilesBefore + 10);
        assertThat(countStudentRoles()).isEqualTo(rolesBefore + 10);
        assertThat(countBatchAudits()).isEqualTo(batchAuditsBefore + 1);

        List<Map<String, Object>> persistedRows = jdbcClient.sql("""
                        SELECT u.id, u.login_id, u.student_code, u.full_name, u.password_hash, u.email, u.status,
                               u.must_change_password, sp.personal_email, sp.id_card, sp.study_status_code,
                               (SELECT COUNT(*) FROM user_role ur WHERE ur.user_id = u.id AND ur.role = 'STUDENT') AS student_role_cnt
                        FROM app_user u
                        JOIN student_profile sp ON sp.user_id = u.id
                        WHERE u.student_code IN (:codes)
                        """)
                .param("codes", VALID_SAMPLE_CODES)
                .query()
                .listOfRows();
        assertThat(persistedRows).hasSize(10);

        Set<String> distinctHashes = new HashSet<>();
        Map<String, String> hashesByCode = new HashMap<>();
        for (Map<String, Object> row : persistedRows) {
            String code = (String) row.get("student_code");
            String hash = (String) row.get("password_hash");
            String email = (String) row.get("email");
            String status = (String) row.get("status");
            String idCard = (String) row.get("id_card");
            short studyStatusCode = ((Number) row.get("study_status_code")).shortValue();
            int studentRoleCnt = ((Number) row.get("student_role_cnt")).intValue();

            assertThat(row.get("login_id")).isEqualTo(code);
            assertThat(row.get("must_change_password")).isEqualTo(true);
            assertThat(studentRoleCnt).isEqualTo(1);
            assertThat(hash).startsWith("$2a$12$").hasSize(60);
            assertThat(passwordEncoder.matches("Demo@12345", hash)).isFalse();
            distinctHashes.add(hash);
            hashesByCode.put(code, hash);

            assertThat(email).isEqualTo(EXPECTED_VALID_SAMPLE_EMAILS.get(code));
            assertThat(idCard).isEqualTo(EXPECTED_VALID_SAMPLE_ID_CARDS.get(code));
            assertThat(idCard).startsWith("0");

            if ("4651050001".equals(code)) {
                assertThat(row.get("full_name")).isEqualTo("Võ Hoài An");
                assertThat(row.get("personal_email")).isEqualTo("anhoaivo101@gmail.com");
            }
            if ("4651050002".equals(code) || "4651010002".equals(code)) {
                assertThat(row.get("personal_email")).isNull();
            }
            if ("4851050001".equals(code)) {
                assertThat(row.get("full_name")).isEqualTo("Trần Minh Khoa");
                assertThat(status).isEqualTo("LOCKED");
                assertThat(studyStatusCode).isEqualTo((short) 4);
            } else {
                assertThat(status).isEqualTo("ACTIVE");
                assertThat(studyStatusCode).isEqualTo((short) 1);
            }
        }
        assertThat(distinctHashes).hasSize(10);

        AuditLog batchAudit = findBatchAuditByRequestId(commitTraceId);
        assertThat(batchAudit.getActorId()).isEqualTo(adminId);
        assertThat(batchAudit.getActorRole()).isEqualTo("SYSTEM_ADMIN");
        assertThat(batchAudit.getTargetType()).isEqualTo("STUDENT_IMPORT");
        assertThat(batchAudit.getOutcome()).isEqualTo("SUCCESS");
        assertThat(batchAudit.getDetails())
                .containsEntry("importMode", "UPSERT")
                .containsEntry("totalRows", 10)
                .containsEntry("createdCount", 10)
                .containsEntry("updatedCount", 0)
                .containsEntry("unchangedCount", 0)
                .containsEntry("errorCount", 0)
                .containsEntry("warningCount", 5)
                .doesNotContainKeys("password", "passwordHash", "personalEmail", "token", "activationToken");
        assertThat(batchAudit.getDetails().toString())
                .doesNotContain("$2a$")
                .doesNotContain("@gmail.com");

        // 3. Re-import 2nd time (UPSERT) -> idempotent unchangedCount=10
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .param("dryRun", "false")
                        .param("importMode", "UPSERT")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(10))
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(10))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        assertThat(countAppUsers()).isEqualTo(usersBefore + 10);
        assertThat(countStudentProfiles()).isEqualTo(profilesBefore + 10);
        for (Map.Entry<String, String> entry : hashesByCode.entrySet()) {
            String currentHash = jdbcClient.sql("SELECT password_hash FROM app_user WHERE student_code = :code")
                    .param("code", entry.getKey())
                    .query(String.class)
                    .single();
            assertThat(currentHash).isEqualTo(entry.getValue());
        }

        // 4. Re-import with importMode=CREATE_ONLY -> all 10 rejected with ROW_STUDENT_ALREADY_EXISTS
        MvcResult createOnlyResult = mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .param("importMode", "CREATE_ONLY")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importMode").value("CREATE_ONLY"))
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(0))
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(10))
                .andExpect(jsonPath("$.errors", hasSize(10)))
                .andReturn();

        List<String> createOnlyErrorCodes = JsonPath.read(
                createOnlyResult.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.errors[*].errorCode"
        );
        assertThat(createOnlyErrorCodes).hasSize(10).containsOnly(ImportErrorCode.ROW_STUDENT_ALREADY_EXISTS);

        // 5. Re-import with importMode=SKIP_EXISTING -> unchangedCount=10, errorCount=0
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .param("importMode", "SKIP_EXISTING")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importMode").value("SKIP_EXISTING"))
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(10))
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(10))
                .andExpect(jsonPath("$.summary.errorCount").value(0));
    }

    @Test
    @DisplayName("Parent-before-child (REQ-002): student-invalid-sample dryRun & commit match exact 12-row contract")
    void parentBeforeChild_invalidSampleDryRunAndCommitMatchExactContract() throws Exception {
        seeder.seedAllParentCatalogsFromSamples();
        UUID dept105Id = findDepartmentIdByCode("105");
        UUID spec105Id = findSpecializationIdByCode("105");
        seeder.ensureIntakeProgram((short) 46, (short) 2023, dept105Id, spec105Id, "105DHCQK46", "Công nghệ thông tin");

        MockMultipartFile invalidFile = seeder.readSampleCsv("student-invalid-sample.csv");
        int usersBefore = countAppUsers();
        int profilesBefore = countStudentProfiles();
        int rolesBefore = countStudentRoles();
        int batchAuditsBefore = countBatchAudits();

        // 1. Preview (dryRun=true) -> 3 valid / 9 error / 1 warning, 0 DB writes
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(invalidFile)
                        .param("dryRun", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.summary.totalRows").value(12))
                .andExpect(jsonPath("$.summary.validRows").value(3))
                .andExpect(jsonPath("$.summary.createdCount").value(3))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(9))
                .andExpect(jsonPath("$.summary.warningCount").value(1))
                .andExpect(jsonPath("$.errors", hasSize(9)))
                .andExpect(jsonPath("$.warnings", hasSize(1)));

        assertThat(countAppUsers()).isEqualTo(usersBefore);
        assertThat(countStudentProfiles()).isEqualTo(profilesBefore);
        assertThat(countStudentRoles()).isEqualTo(rolesBefore);
        assertThat(countBatchAudits()).isEqualTo(batchAuditsBefore);

        // 2. Commit (dryRun=false) -> exact 9 errors + 1 warning + only 3 valid students persisted
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(invalidFile)
                        .param("dryRun", "false")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.summary.totalRows").value(12))
                .andExpect(jsonPath("$.summary.validRows").value(3))
                .andExpect(jsonPath("$.summary.createdCount").value(3))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(9))
                .andExpect(jsonPath("$.summary.warningCount").value(1))
                .andExpect(jsonPath("$.errors", hasSize(9)))
                .andExpect(jsonPath("$.errors[0].rowNumber").value(3))
                .andExpect(jsonPath("$.errors[0].identifier").value("465105009A"))
                .andExpect(jsonPath("$.errors[0].field").value("StudentID"))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_INVALID_STUDENT_ID_FORMAT))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value("465105009A"))
                .andExpect(jsonPath("$.errors[1].rowNumber").value(4))
                .andExpect(jsonPath("$.errors[1].identifier").value("4651050347"))
                .andExpect(jsonPath("$.errors[1].field").value("StudentName"))
                .andExpect(jsonPath("$.errors[1].errorCode").value(ImportErrorCode.ROW_MISSING_REQUIRED_FIELD))
                .andExpect(jsonPath("$.errors[2].rowNumber").value(5))
                .andExpect(jsonPath("$.errors[2].identifier").value("4651050001"))
                .andExpect(jsonPath("$.errors[2].field").value("StudentID"))
                .andExpect(jsonPath("$.errors[2].errorCode").value(ImportErrorCode.ROW_DUPLICATE_STUDENT_ID_IN_FILE))
                .andExpect(jsonPath("$.errors[3].rowNumber").value(6))
                .andExpect(jsonPath("$.errors[3].identifier").value("4651050160"))
                .andExpect(jsonPath("$.errors[3].field").value("ClassStudentName"))
                .andExpect(jsonPath("$.errors[3].errorCode").value(ImportErrorCode.ROW_MISSING_CLASS_REFERENCE))
                .andExpect(jsonPath("$.errors[4].rowNumber").value(7))
                .andExpect(jsonPath("$.errors[4].identifier").value("4651050099"))
                .andExpect(jsonPath("$.errors[4].field").value("ClassStudentName"))
                .andExpect(jsonPath("$.errors[4].errorCode").value(ImportErrorCode.ROW_CLASS_NOT_FOUND))
                .andExpect(jsonPath("$.errors[4].rejectedValue").value("Công nghệ thông tin 46Z"))
                .andExpect(jsonPath("$.errors[5].rowNumber").value(8))
                .andExpect(jsonPath("$.errors[5].identifier").value("4651050100"))
                .andExpect(jsonPath("$.errors[5].field").value("DepartmentCode"))
                .andExpect(jsonPath("$.errors[5].errorCode").value(ImportErrorCode.ROW_DEPARTMENT_CLASS_MISMATCH))
                .andExpect(jsonPath("$.errors[5].rejectedValue").value("201"))
                .andExpect(jsonPath("$.errors[6].rowNumber").value(9))
                .andExpect(jsonPath("$.errors[6].identifier").value("4651160033"))
                .andExpect(jsonPath("$.errors[6].field").value("Email"))
                .andExpect(jsonPath("$.errors[6].errorCode").value(ImportErrorCode.ROW_INVALID_EMAIL))
                .andExpect(jsonPath("$.errors[6].rejectedValue").value("0"))
                .andExpect(jsonPath("$.errors[7].rowNumber").value(10))
                .andExpect(jsonPath("$.errors[7].identifier").value("4651050177"))
                .andExpect(jsonPath("$.errors[7].field").value("BirthDay"))
                .andExpect(jsonPath("$.errors[7].errorCode").value(ImportErrorCode.ROW_INVALID_BIRTH_DATE))
                .andExpect(jsonPath("$.errors[7].rejectedValue").value("31/02/2005"))
                .andExpect(jsonPath("$.errors[8].rowNumber").value(11))
                .andExpect(jsonPath("$.errors[8].identifier").value("4651050188"))
                .andExpect(jsonPath("$.errors[8].field").value("StudentName"))
                .andExpect(jsonPath("$.errors[8].errorCode").value(ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED))
                .andExpect(jsonPath("$.errors[8].rejectedValue").value("=CMD|' /C calc'!A0"))
                .andExpect(jsonPath("$.warnings", hasSize(1)))
                .andExpect(jsonPath("$.warnings[0].rowNumber").value(12))
                .andExpect(jsonPath("$.warnings[0].identifier").value("4951010001"))
                .andExpect(jsonPath("$.warnings[0].field").value("IntakeProgramId"))
                .andExpect(jsonPath("$.warnings[0].warningCode").value(ImportErrorCode.WARN_MISSING_INTAKE_PROGRAM));

        assertThat(countAppUsers()).isEqualTo(usersBefore + 3);
        assertThat(countStudentProfiles()).isEqualTo(profilesBefore + 3);
        assertThat(countStudentRoles()).isEqualTo(rolesBefore + 3);

        List<String> persistedUserCodes = jdbcClient.sql("""
                        SELECT student_code FROM app_user
                        WHERE student_code IN (:codes)
                        ORDER BY student_code
                        """)
                .param("codes", INVALID_SAMPLE_CANDIDATE_CODES)
                .query(String.class)
                .list();
        assertThat(persistedUserCodes).containsExactlyInAnyOrder("4651050001", "4851010001", "4951010001");

        List<String> persistedProfileCodes = jdbcClient.sql("""
                        SELECT u.student_code FROM student_profile sp
                        JOIN app_user u ON u.id = sp.user_id
                        WHERE u.student_code IN (:codes)
                        ORDER BY u.student_code
                        """)
                .param("codes", INVALID_SAMPLE_CANDIDATE_CODES)
                .query(String.class)
                .list();
        assertThat(persistedProfileCodes).containsExactlyInAnyOrder("4651050001", "4851010001", "4951010001");

        for (String rejectedCode : INVALID_SAMPLE_REJECTED_CODES) {
            assertThat(persistedUserCodes).doesNotContain(rejectedCode);
        }
    }

    @Test
    @DisplayName("Child-before-parent (REQ-003): missing classes reject with 0 orphans, then re-import succeeds after seeding parents")
    void childBeforeParent_validAndInvalidSamplesRejectMissingClassesWithZeroOrphansThenSucceedAfterSeedingParents()
            throws Exception {
        seeder.deleteClassesBySampleIds();
        assertThat(countSampleClassesInDb()).isZero();

        int usersBefore = countAppUsers();
        int profilesBefore = countStudentProfiles();
        int rolesBefore = countStudentRoles();

        MockMultipartFile validFile = seeder.readSampleCsv("student-valid-sample.csv");
        String childFirstTraceId = "it-child-before-parent-" + UUID.randomUUID();

        // 1. Valid sample before classes exist -> 10/10 ROW_CLASS_NOT_FOUND, 0 orphans, audit recorded
        MvcResult validMissingClassesResult = mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", childFirstTraceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(0))
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(10))
                .andExpect(jsonPath("$.errors", hasSize(10)))
                .andReturn();

        List<String> validSampleErrorCodes = JsonPath.read(
                validMissingClassesResult.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.errors[*].errorCode"
        );
        assertThat(validSampleErrorCodes).hasSize(10).containsOnly(ImportErrorCode.ROW_CLASS_NOT_FOUND);
        assertThat(countAppUsers()).isEqualTo(usersBefore);
        assertThat(countStudentProfiles()).isEqualTo(profilesBefore);
        assertThat(countStudentRoles()).isEqualTo(rolesBefore);

        AuditLog batchAudit = findBatchAuditByRequestId(childFirstTraceId);
        assertThat(batchAudit.getOutcome()).isEqualTo("SUCCESS");
        assertThat(batchAudit.getDetails())
                .containsEntry("createdCount", 0)
                .containsEntry("errorCount", 10);

        // 2. Invalid sample before classes exist -> earlier-stage errors preserve codes, remaining rows fail at ROW_CLASS_NOT_FOUND
        MockMultipartFile invalidFile = seeder.readSampleCsv("student-invalid-sample.csv");
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(invalidFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(12))
                .andExpect(jsonPath("$.summary.validRows").value(0))
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(12))
                .andExpect(jsonPath("$.errors", hasSize(12)))
                .andExpect(jsonPath("$.errors[0].rowNumber").value(2))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_CLASS_NOT_FOUND))
                .andExpect(jsonPath("$.errors[1].rowNumber").value(3))
                .andExpect(jsonPath("$.errors[1].errorCode").value(ImportErrorCode.ROW_INVALID_STUDENT_ID_FORMAT))
                .andExpect(jsonPath("$.errors[2].rowNumber").value(4))
                .andExpect(jsonPath("$.errors[2].errorCode").value(ImportErrorCode.ROW_MISSING_REQUIRED_FIELD))
                .andExpect(jsonPath("$.errors[3].rowNumber").value(5))
                .andExpect(jsonPath("$.errors[3].errorCode").value(ImportErrorCode.ROW_DUPLICATE_STUDENT_ID_IN_FILE))
                .andExpect(jsonPath("$.errors[4].rowNumber").value(6))
                .andExpect(jsonPath("$.errors[4].errorCode").value(ImportErrorCode.ROW_MISSING_CLASS_REFERENCE))
                .andExpect(jsonPath("$.errors[5].rowNumber").value(7))
                .andExpect(jsonPath("$.errors[5].errorCode").value(ImportErrorCode.ROW_CLASS_NOT_FOUND))
                .andExpect(jsonPath("$.errors[6].rowNumber").value(8))
                .andExpect(jsonPath("$.errors[6].errorCode").value(ImportErrorCode.ROW_CLASS_NOT_FOUND))
                .andExpect(jsonPath("$.errors[7].rowNumber").value(9))
                .andExpect(jsonPath("$.errors[7].errorCode").value(ImportErrorCode.ROW_CLASS_NOT_FOUND))
                .andExpect(jsonPath("$.errors[8].rowNumber").value(10))
                .andExpect(jsonPath("$.errors[8].errorCode").value(ImportErrorCode.ROW_CLASS_NOT_FOUND))
                .andExpect(jsonPath("$.errors[9].rowNumber").value(11))
                .andExpect(jsonPath("$.errors[9].errorCode").value(ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED))
                .andExpect(jsonPath("$.errors[10].rowNumber").value(12))
                .andExpect(jsonPath("$.errors[10].errorCode").value(ImportErrorCode.ROW_CLASS_NOT_FOUND))
                .andExpect(jsonPath("$.errors[11].rowNumber").value(13))
                .andExpect(jsonPath("$.errors[11].errorCode").value(ImportErrorCode.ROW_CLASS_NOT_FOUND));

        assertThat(countAppUsers()).isEqualTo(usersBefore);
        assertThat(countStudentProfiles()).isEqualTo(profilesBefore);
        assertThat(countStudentRoles()).isEqualTo(rolesBefore);

        // 3. Seed parents, then re-import exact same student-valid-sample.csv -> 10 created cleanly
        seeder.seedAllParentCatalogsFromSamples();

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(10))
                .andExpect(jsonPath("$.summary.createdCount").value(10))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        assertThat(countAppUsers()).isEqualTo(usersBefore + 10);
        assertThat(countStudentProfiles()).isEqualTo(profilesBefore + 10);
        assertThat(countStudentRoles()).isEqualTo(rolesBefore + 10);
    }

    @Test
    @DisplayName("Partial parent (REQ-003): class before intake_program emits WARN_MISSING_INTAKE_PROGRAM, clears after seeding intake_program")
    void partialParent_classBeforeIntakeProgramEmitsWarningThenClearsAfterSeedingIntakePrograms() throws Exception {
        seeder.seedDepartmentsFromSample();
        seeder.seedSpecializationsFromSample();
        seeder.seedClassesFromSample();

        UUID dept201Id = findDepartmentIdByCode("201");
        UUID spec101Id = findSpecializationIdByCode("101");
        UUID spec105Id = findSpecializationIdByCode("105");
        seeder.ensureIntakeProgram((short) 46, (short) 2023, dept201Id, spec101Id, "101DHCQK46", "Sư phạm Toán học");

        Integer k48Spec105ProgramsBefore = jdbcClient.sql("""
                        SELECT COUNT(*) FROM intake_program
                        WHERE intake_no = 48 AND specialization_id = :specId
                        """)
                .param("specId", spec105Id)
                .query(Integer.class)
                .single();
        assertThat(k48Spec105ProgramsBefore).isZero();

        // Omit IntakeProgramId/DataIssues columns so warning strictly reflects catalog state
        String csv = """
                StudentID,StudentName,ClassStudentName,DepartmentCode,SpecializationCode,IntakeNo
                4851050001,Trần Minh Khoa,K48_105_A,105,105,48
                """;
        MockMultipartFile file = csvMultipart("k48-105-partial-parent.csv", csv);

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(file)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(1))
                .andExpect(jsonPath("$.summary.validRows").value(1))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0))
                .andExpect(jsonPath("$.summary.warningCount").value(1))
                .andExpect(jsonPath("$.warnings", hasSize(1)))
                .andExpect(jsonPath("$.warnings[0].rowNumber").value(2))
                .andExpect(jsonPath("$.warnings[0].identifier").value("4851050001"))
                .andExpect(jsonPath("$.warnings[0].warningCode").value(ImportErrorCode.WARN_MISSING_INTAKE_PROGRAM));

        // Seed intake-program-valid-sample.csv (adds 105DHCQK48 for (48, 105)), re-import -> unchangedCount=1, warningCount=0
        seeder.seedIntakeProgramsFromSample();

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(file)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(1))
                .andExpect(jsonPath("$.summary.validRows").value(1))
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0))
                .andExpect(jsonPath("$.summary.warningCount").value(0))
                .andExpect(jsonPath("$.warnings", hasSize(0)));
    }

    @Test
    @DisplayName("Partial parent (REQ-003): V1 unlinked class works by faculty_name, then linked org enforces 105 <-> 1051 hierarchy and rejects mismatches")
    void partialParent_v1ClassBeforeLinkingOrgThenAfterLinkingParentChildSpecialization105And1051()
            throws Exception {
        seeder.seedClassesWithoutOrgLinksFromSample();

        Map<String, Object> v1ClassRow = jdbcClient.sql("""
                        SELECT department_id, specialization_id, faculty_name
                        FROM org_class
                        WHERE id = :id
                        """)
                .param("id", CLASS_CNTT_46E_ID)
                .query()
                .singleRow();
        assertThat(v1ClassRow.get("department_id")).isNull();
        assertThat(v1ClassRow.get("specialization_id")).isNull();
        assertThat(v1ClassRow.get("faculty_name")).isEqualTo("Khoa Công nghệ thông tin");

        // 1. Import against V1-style unlinked class using ClassId + DepartmentName
        String v1Csv = """
                StudentID,StudentName,ClassId,DepartmentName
                4651050001,Võ Hoài An,915d2d89-8562-500a-a0ab-7a4d0bc27601,Khoa Công nghệ thông tin
                """;
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("v1-unlinked-class.csv", v1Csv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        // 2. Seed departments + specializations (105 parent, 1051 child), link sample classes, create class for child 1051
        seeder.seedDepartmentsFromSample();
        seeder.seedSpecializationsFromSample();
        seeder.linkClassesToOrgFromSample();

        UUID dept105Id = findDepartmentIdByCode("105");
        UUID spec105Id = findSpecializationIdByCode("105");
        UUID spec1051Id = findSpecializationIdByCode("1051");

        UUID spec1051ParentId = jdbcClient.sql("SELECT parent_id FROM org_specialization WHERE id = :id")
                .param("id", spec1051Id)
                .query(UUID.class)
                .single();
        assertThat(spec1051ParentId).isEqualTo(spec105Id);

        UUID class1051Id = seeder.ensureOrgClass(
                null,
                "K46_1051_A",
                "Khoa học máy tính 46A",
                "Khoa Công nghệ thông tin",
                (short) 2023,
                dept105Id,
                spec1051Id
        );

        // 3a. Child SpecializationCode=1051 in class of parent spec 105 -> ACCEPTED
        String childSpecOnParentClassCsv = """
                StudentID,StudentName,ClassId,DepartmentCode,SpecializationCode
                4651050201,Trần Minh Hiếu,915d2d89-8562-500a-a0ab-7a4d0bc27601,105,1051
                """;
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("child-spec-1051.csv", childSpecOnParentClassCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        String savedChildSpec = jdbcClient.sql("""
                        SELECT sp.specialization_code
                        FROM student_profile sp
                        JOIN app_user u ON u.id = sp.user_id
                        WHERE u.student_code = '4651050201'
                        """)
                .query(String.class)
                .single();
        assertThat(savedChildSpec).isEqualTo("1051");

        // 3b. Parent SpecializationCode=105 in class of child spec 1051 -> ACCEPTED
        String parentSpecOnChildClassCsv = """
                StudentID,StudentName,ClassId,DepartmentCode,SpecializationCode
                4651050202,Lê Thảo Vy,%s,105,105
                """.formatted(class1051Id);
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("parent-spec-105.csv", parentSpecOnChildClassCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        String savedParentSpec = jdbcClient.sql("""
                        SELECT sp.specialization_code
                        FROM student_profile sp
                        JOIN app_user u ON u.id = sp.user_id
                        WHERE u.student_code = '4651050202'
                        """)
                .query(String.class)
                .single();
        assertThat(savedParentSpec).isEqualTo("105");

        // 3c. Mismatched DepartmentCode=201 on class of dept 105 -> ROW_DEPARTMENT_CLASS_MISMATCH
        String mismatchDeptCsv = """
                StudentID,StudentName,ClassId,DepartmentCode,SpecializationCode
                4651050203,Nguyễn Quốc Bảo,915d2d89-8562-500a-a0ab-7a4d0bc27601,201,105
                """;
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("mismatch-dept.csv", mismatchDeptCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].identifier").value("4651050203"))
                .andExpect(jsonPath("$.errors[0].field").value("DepartmentCode"))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_DEPARTMENT_CLASS_MISMATCH));
        assertThat(studentExists("4651050203")).isFalse();

        // 3d. Mismatched SpecializationCode=101 on class of spec 105 -> ROW_SPECIALIZATION_CLASS_MISMATCH
        String mismatchSpecCsv = """
                StudentID,StudentName,ClassId,DepartmentCode,SpecializationCode
                4651050204,Phạm Gia Huy,915d2d89-8562-500a-a0ab-7a4d0bc27601,105,101
                """;
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("mismatch-spec.csv", mismatchSpecCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].identifier").value("4651050204"))
                .andExpect(jsonPath("$.errors[0].field").value("SpecializationCode"))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_SPECIALIZATION_CLASS_MISMATCH));
        assertThat(studentExists("4651050204")).isFalse();
    }

    private static MockMultipartFile csvMultipart(String fileName, String content) {
        return new MockMultipartFile("file", fileName, "text/csv", content.getBytes(StandardCharsets.UTF_8));
    }

    private UUID findDepartmentIdByCode(String code) {
        return jdbcClient.sql("SELECT id FROM org_department WHERE code = :code")
                .param("code", code)
                .query(UUID.class)
                .single();
    }

    private UUID findSpecializationIdByCode(String code) {
        return jdbcClient.sql("SELECT id FROM org_specialization WHERE code = :code")
                .param("code", code)
                .query(UUID.class)
                .single();
    }

    private boolean studentExists(String studentCode) {
        Integer count = jdbcClient.sql("SELECT COUNT(*) FROM app_user WHERE student_code = :code")
                .param("code", studentCode)
                .query(Integer.class)
                .single();
        return count != null && count > 0;
    }

    private int countAppUsers() {
        return jdbcClient.sql("SELECT COUNT(*) FROM app_user").query(Integer.class).single();
    }

    private int countStudentProfiles() {
        return jdbcClient.sql("SELECT COUNT(*) FROM student_profile").query(Integer.class).single();
    }

    private int countStudentRoles() {
        return jdbcClient.sql("SELECT COUNT(*) FROM user_role WHERE role = 'STUDENT'").query(Integer.class).single();
    }

    private int countBatchAudits() {
        return auditLogRepository.findByActionOrderByOccurredAtDesc(AUDIT_ACTION_BATCH).size();
    }

    private int countSampleClassesInDb() {
        Integer count = jdbcClient.sql("""
                        SELECT COUNT(*) FROM org_class
                        WHERE id IN (
                            '915d2d89-8562-500a-a0ab-7a4d0bc27601'::uuid,
                            '2e5165f3-d6c5-5ffe-993e-53cef30514ea'::uuid,
                            'b146351f-740d-5a6d-b409-376ba3117dfb'::uuid,
                            'd0d65dbf-dd99-5a30-ae58-bf889a83d1d3'::uuid,
                            'fef4a0f6-b65e-5264-885f-ab3fc056d5e8'::uuid,
                            '7818b324-1c31-53da-8f56-faf06d9e0bb4'::uuid,
                            'bc65c97d-9695-5f7d-910f-f93e49683889'::uuid,
                            'b1d2765a-7a6b-521f-897a-cafb22da71d5'::uuid,
                            '2fecde02-f032-555a-8684-7433e752cc84'::uuid,
                            '562253c1-1c13-5b18-835e-7f71105c7723'::uuid
                        )
                        """)
                .query(Integer.class)
                .single();
        return count != null ? count : 0;
    }

    private AuditLog findBatchAuditByRequestId(String requestId) {
        return auditLogRepository.findByActionOrderByOccurredAtDesc(AUDIT_ACTION_BATCH).stream()
                .filter(log -> requestId.equals(log.getRequestId()))
                .findFirst()
                .orElseThrow();
    }
}
