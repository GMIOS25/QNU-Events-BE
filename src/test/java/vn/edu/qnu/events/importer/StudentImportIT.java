package vn.edu.qnu.events.importer;

import com.jayway.jsonpath.JsonPath;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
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
import vn.edu.qnu.events.support.TestAuth;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class StudentImportIT {

    private static final String IMPORT_URL = "/api/v1/admin/imports/students";
    private static final String TEMPLATE_URL = "/api/v1/admin/imports/students/template";

    private static final UUID CLASS_CNTT_46E_ID = UUID.fromString("915d2d89-8562-500a-a0ab-7a4d0bc27601");
    private static final UUID CLASS_SP_TOAN_46_ID = UUID.fromString("d0d65dbf-dd99-5a30-ae58-bf889a83d1d3");
    private static final UUID CLASS_SP_TOAN_48B_ID = UUID.fromString("7818b324-1c31-53da-8f56-faf06d9e0bb4");
    private static final UUID CLASS_SP_TOAN_48A_ID = UUID.fromString("fef4a0f6-b65e-5264-885f-ab3fc056d5e8");
    private static final UUID CLASS_SP_TOAN_49B_ID = UUID.fromString("b1d2765a-7a6b-521f-897a-cafb22da71d5");
    private static final UUID CLASS_SP_TOAN_49A_ID = UUID.fromString("bc65c97d-9695-5f7d-910f-f93e49683889");
    private static final UUID CLASS_CNTT_48A_ID = UUID.fromString("2e5165f3-d6c5-5ffe-993e-53cef30514ea");

    private static final Set<String> SAMPLE_STUDENT_CODES = Set.of(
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

    @Autowired
    private PasswordEncoder passwordEncoder;

    private String adminToken;
    private String studentToken;
    private String ownerToken;
    private UUID adminId;

    private UUID dept105Id;
    private UUID dept201Id;
    private UUID spec105Id;
    private UUID spec101Id;

    private final List<UUID> createdDepartmentIds = new ArrayList<>();
    private final List<UUID> createdSpecializationIds = new ArrayList<>();
    private final List<UUID> createdIntakeProgramIds = new ArrayList<>();
    private final List<UUID> createdClassIds = new ArrayList<>();
    private final Set<String> trackedStudentCodes = new LinkedHashSet<>();

    @BeforeEach
    void setUp() {
        trackedStudentCodes.clear();
        trackedStudentCodes.addAll(SAMPLE_STUDENT_CODES);
        trackedStudentCodes.add("0151050001");
        cleanupTrackedData();

        adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
        studentToken = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();

        dept105Id = ensureDepartment("105", "Khoa Công nghệ thông tin");
        dept201Id = ensureDepartment("201", "Khoa Sư phạm");

        spec105Id = ensureSpecialization("105", "Công nghệ thông tin", dept105Id);
        spec101Id = ensureSpecialization("101", "Sư phạm Toán học", dept201Id);

        // Seed intake_program for (46, 105), (46, 101), (48, 105), (48, 101), leaving (49, 101) absent
        // so row 12 (4951010001) emits WARN_MISSING_INTAKE_PROGRAM as specified in the contract.
        ensureIntakeProgram((short) 46, (short) 2023, dept105Id, spec105Id, "105");
        ensureIntakeProgram((short) 46, (short) 2023, dept201Id, spec101Id, "101");
        ensureIntakeProgram((short) 48, (short) 2025, dept105Id, spec105Id, "105");
        ensureIntakeProgram((short) 48, (short) 2025, dept201Id, spec101Id, "101");

        ensureOrgClass(CLASS_CNTT_46E_ID, "K46_105_E", "Công nghệ thông tin 46E",
                "Khoa Công nghệ thông tin", (short) 2023, dept105Id, spec105Id);
        ensureOrgClass(CLASS_SP_TOAN_46_ID, "K46_101", "Sư phạm Toán học 46",
                "Khoa Sư phạm", (short) 2023, dept201Id, spec101Id);
        ensureOrgClass(CLASS_SP_TOAN_48B_ID, "K48_101_B", "Sư phạm Toán học K48B",
                "Khoa Sư phạm", (short) 2025, dept201Id, spec101Id);
        ensureOrgClass(CLASS_SP_TOAN_48A_ID, "K48_101_A", "Sư phạm Toán học K48A",
                "Khoa Sư phạm", (short) 2025, dept201Id, spec101Id);
        ensureOrgClass(CLASS_SP_TOAN_49B_ID, "K49_101_B", "Sư phạm Toán học K49B",
                "Khoa Sư phạm", (short) 2026, dept201Id, spec101Id);
        ensureOrgClass(CLASS_SP_TOAN_49A_ID, "K49_101_A", "Sư phạm Toán học K49A",
                "Khoa Sư phạm", (short) 2026, dept201Id, spec101Id);
        ensureOrgClass(CLASS_CNTT_48A_ID, "K48_105_A", "Công nghệ thông tin K48A",
                "Khoa Công nghệ thông tin", (short) 2025, dept105Id, spec105Id);
    }

    @AfterEach
    void tearDown() {
        cleanupTrackedData();
        createdClassIds.clear();
        createdIntakeProgramIds.clear();
        createdSpecializationIds.clear();
        createdDepartmentIds.clear();
    }

    @Test
    @DisplayName("UC025: Non-admin roles receive 403 and anonymous receives 401")
    void rbacRejectsUnauthorizedAndNonAdminCallers() throws Exception {
        MockMultipartFile validFile = readSampleCsv("student-valid-sample.csv");

        mockMvc.perform(multipart(IMPORT_URL).file(validFile))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        for (String token : List.of(studentToken, ownerToken)) {
            mockMvc.perform(multipart(IMPORT_URL).file(validFile)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));

            mockMvc.perform(get(TEMPLATE_URL)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    @Test
    @DisplayName("UC025 / QE-62 & QE-26: dryRun=true writes 0 rows/audits, dryRun=false creates 10 students & audits batch")
    void validSampleDryRunAndCommitFlow() throws Exception {
        MockMultipartFile validFile = readSampleCsv("student-valid-sample.csv");
        int userCountBefore = countAppUsers();
        int profileCountBefore = countStudentProfiles();
        int batchAuditCountBefore = auditLogRepository.findByActionOrderByOccurredAtDesc("USER_IMPORT_BATCH").size();

        // 1. Preview with dryRun=true
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .param("dryRun", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", "it-valid-dryrun"))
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
                .andExpect(jsonPath("$.errors", hasSize(0)));

        assertThat(countAppUsers()).isEqualTo(userCountBefore);
        assertThat(countStudentProfiles()).isEqualTo(profileCountBefore);
        assertThat(auditLogRepository.findByActionOrderByOccurredAtDesc("USER_IMPORT_BATCH")).hasSize(batchAuditCountBefore);

        // 2. Commit with dryRun=false
        String commitTraceId = "it-valid-commit-" + UUID.randomUUID();
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .param("dryRun", "false")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", commitTraceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.summary.totalRows").value(10))
                .andExpect(jsonPath("$.summary.validRows").value(10))
                .andExpect(jsonPath("$.summary.createdCount").value(10))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        assertThat(countAppUsers()).isEqualTo(userCountBefore + 10);
        assertThat(countStudentProfiles()).isEqualTo(profileCountBefore + 10);

        // Verify ACTIVE student 4651050001
        Map<String, Object> activeRow = loadUserAndProfile("4651050001");
        assertThat(activeRow.get("login_id")).isEqualTo("4651050001");
        assertThat(activeRow.get("full_name")).isEqualTo("Võ Hoài An");
        assertThat(activeRow.get("class_id")).isEqualTo(CLASS_CNTT_46E_ID);
        assertThat(activeRow.get("status")).isEqualTo("ACTIVE");
        assertThat(activeRow.get("email")).isEqualTo("an4651050001@st.qnu.edu.vn");
        assertThat(activeRow.get("must_change_password")).isEqualTo(true);
        assertThat(activeRow.get("personal_email")).isEqualTo("anhoaivo101@gmail.com");
        assertThat(activeRow.get("id_card")).isEqualTo("052305001122");
        assertThat(activeRow.get("gender")).isEqualTo("Nữ");
        assertThat(((java.sql.Date) activeRow.get("birth_date")).toLocalDate()).isEqualTo(LocalDate.of(2005, 3, 1));
        assertThat(((Number) activeRow.get("study_status_code")).shortValue()).isEqualTo((short) 1);
        assertThat(((Number) activeRow.get("intake_no")).shortValue()).isEqualTo((short) 46);
        assertThat(activeRow.get("specialization_code")).isEqualTo("105");
        assertThat(activeRow.get("department_code")).isEqualTo("105");

        // Verify StudyStatusID=4 maps to LOCKED
        Map<String, Object> lockedRow = loadUserAndProfile("4851050001");
        assertThat(lockedRow.get("status")).isEqualTo("LOCKED");
        assertThat(((Number) lockedRow.get("study_status_code")).shortValue()).isEqualTo((short) 4);

        // Verify distinct unmatchable BCrypt(12) password hashes & STUDENT role
        List<String> hashes = jdbcClient.sql("""
                        SELECT password_hash FROM app_user
                        WHERE student_code IN (:codes)
                        """)
                .param("codes", SAMPLE_STUDENT_CODES)
                .query(String.class)
                .list();
        assertThat(hashes).hasSize(10);
        assertThat(new HashSet<>(hashes)).hasSize(10);
        for (String hash : hashes) {
            assertThat(hash).startsWith("$2a$12$").hasSize(60);
            assertThat(passwordEncoder.matches("Demo@12345", hash)).isFalse();
        }

        Integer studentRoleCount = jdbcClient.sql("""
                        SELECT COUNT(*) FROM user_role ur
                        JOIN app_user u ON u.id = ur.user_id
                        WHERE u.student_code IN (:codes) AND ur.role = 'STUDENT'
                        """)
                .param("codes", SAMPLE_STUDENT_CODES)
                .query(Integer.class)
                .single();
        assertThat(studentRoleCount).isEqualTo(10);

        // Verify USER_IMPORT_BATCH audit log without secrets/PII
        AuditLog batchAudit = auditLogRepository.findByActionOrderByOccurredAtDesc("USER_IMPORT_BATCH").stream()
                .filter(log -> commitTraceId.equals(log.getRequestId()))
                .findFirst()
                .orElseThrow();
        assertThat(batchAudit.getActorId()).isEqualTo(adminId);
        assertThat(batchAudit.getActorRole()).isEqualTo("SYSTEM_ADMIN");
        assertThat(batchAudit.getTargetType()).isEqualTo("STUDENT_IMPORT");
        assertThat(batchAudit.getOutcome()).isEqualTo("SUCCESS");
        assertThat(batchAudit.getDetails())
                .containsEntry("createdCount", 10)
                .containsEntry("errorCount", 0)
                .doesNotContainKeys("password", "passwordHash", "personalEmail", "token");
    }

    @Test
    @DisplayName("UC025: student-invalid-sample.csv commits 3 valid rows, rejects 9 invalid rows, emits WARN_MISSING_INTAKE_PROGRAM on line 12")
    void invalidSamplePartialImportAndExactErrorCodes() throws Exception {
        MockMultipartFile invalidFile = readSampleCsv("student-invalid-sample.csv");

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(invalidFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(12))
                .andExpect(jsonPath("$.summary.validRows").value(3))
                .andExpect(jsonPath("$.summary.createdCount").value(3))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(9))
                .andExpect(jsonPath("$.summary.warningCount").value(1))
                .andExpect(jsonPath("$.errors", hasSize(9)))
                .andExpect(jsonPath("$.errors[0].rowNumber").value(3))
                .andExpect(jsonPath("$.errors[0].errorCode").value("ROW_INVALID_STUDENT_ID_FORMAT"))
                .andExpect(jsonPath("$.errors[1].rowNumber").value(4))
                .andExpect(jsonPath("$.errors[1].errorCode").value("ROW_MISSING_REQUIRED_FIELD"))
                .andExpect(jsonPath("$.errors[2].rowNumber").value(5))
                .andExpect(jsonPath("$.errors[2].errorCode").value("ROW_DUPLICATE_STUDENT_ID_IN_FILE"))
                .andExpect(jsonPath("$.errors[3].rowNumber").value(6))
                .andExpect(jsonPath("$.errors[3].errorCode").value("ROW_MISSING_CLASS_REFERENCE"))
                .andExpect(jsonPath("$.errors[4].rowNumber").value(7))
                .andExpect(jsonPath("$.errors[4].errorCode").value("ROW_CLASS_NOT_FOUND"))
                .andExpect(jsonPath("$.errors[5].rowNumber").value(8))
                .andExpect(jsonPath("$.errors[5].errorCode").value("ROW_DEPARTMENT_CLASS_MISMATCH"))
                .andExpect(jsonPath("$.errors[6].rowNumber").value(9))
                .andExpect(jsonPath("$.errors[6].errorCode").value("ROW_INVALID_EMAIL"))
                .andExpect(jsonPath("$.errors[7].rowNumber").value(10))
                .andExpect(jsonPath("$.errors[7].errorCode").value("ROW_INVALID_BIRTH_DATE"))
                .andExpect(jsonPath("$.errors[8].rowNumber").value(11))
                .andExpect(jsonPath("$.errors[8].errorCode").value("ROW_FORMULA_INJECTION_DETECTED"))
                .andExpect(jsonPath("$.warnings", hasSize(1)))
                .andExpect(jsonPath("$.warnings[0].rowNumber").value(12))
                .andExpect(jsonPath("$.warnings[0].identifier").value("4951010001"))
                .andExpect(jsonPath("$.warnings[0].warningCode").value("WARN_MISSING_INTAKE_PROGRAM"));

        List<String> createdCodes = jdbcClient.sql("""
                        SELECT student_code FROM app_user
                        WHERE student_code IN ('4651050001', '4951010001', '4851010001')
                        ORDER BY student_code
                        """)
                .query(String.class)
                .list();
        assertThat(createdCodes).containsExactlyInAnyOrder("4651050001", "4851010001", "4951010001");
    }

    @Test
    @DisplayName("UC025 / QE-73: Re-import is idempotent and enforces No Silent Overwrite on credentials, google_sub, roles, and LOCKED status")
    void reimportIdempotencyAndNoSilentOverwrite() throws Exception {
        MockMultipartFile validFile = readSampleCsv("student-valid-sample.csv");

        // Initial import
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(10));

        // Second identical import -> 10 unchanged
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(validFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(0))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(10))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        // Set google_sub, extra role CLASS_REPRESENTATIVE, and LOCKED status on 4651050001
        Map<String, Object> before = loadUserAndProfile("4651050001");
        UUID userId = (UUID) before.get("id");
        String originalHash = (String) before.get("password_hash");

        jdbcClient.sql("UPDATE app_user SET google_sub = :sub, status = 'LOCKED' WHERE id = :id")
                .param("sub", "google-sub-4651050001")
                .param("id", userId)
                .update();
        jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:id, 'CLASS_REPRESENTATIVE')")
                .param("id", userId)
                .update();

        // Re-import with StudyStatusID=1 (ACTIVE in CSV) and updated personal email
        String updateCsv = """
                StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,SpecializationCode,IntakeNo,Email,StudyStatusID
                4651050001,Võ Hoài An,915d2d89-8562-500a-a0ab-7a4d0bc27601,Công nghệ thông tin 46E,105,105,46,newpersonal@gmail.com,1
                """;
        MockMultipartFile updateFile = csvMultipart("update.csv", updateCsv);

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(updateFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        Map<String, Object> after = loadUserAndProfile("4651050001");
        assertThat(after.get("password_hash")).isEqualTo(originalHash);
        assertThat(after.get("google_sub")).isEqualTo("google-sub-4651050001");
        assertThat(after.get("status")).isEqualTo("LOCKED");
        assertThat(after.get("personal_email")).isEqualTo("newpersonal@gmail.com");

        List<String> roles = jdbcClient.sql("SELECT role FROM user_role WHERE user_id = :id ORDER BY role")
                .param("id", userId)
                .query(String.class)
                .list();
        assertThat(roles).containsExactlyInAnyOrder("CLASS_REPRESENTATIVE", "STUDENT");

        // Verify CREATE_ONLY rejects existing student
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(updateFile)
                        .param("importMode", "CREATE_ONLY")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].errorCode").value("ROW_STUDENT_ALREADY_EXISTS"));

        // Verify SKIP_EXISTING skips update even when fullName differs
        String skipCsv = """
                StudentID,StudentName,ClassId,ClassStudentName
                4651050001,Võ Hoài An Đổi Tên,915d2d89-8562-500a-a0ab-7a4d0bc27601,Công nghệ thông tin 46E
                """;
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("skip.csv", skipCsv))
                        .param("importMode", "SKIP_EXISTING")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.unchangedCount").value(1))
                .andExpect(jsonPath("$.summary.updatedCount").value(0));
        assertThat(loadUserAndProfile("4651050001").get("full_name")).isEqualTo("Võ Hoài An");
    }

    @Test
    @DisplayName("UC025 / REQ-DATA-010: Class transfer blocked by default, allowed with allowClassTransfer=true, revokes sessions & audits")
    void classTransferRequiresFlagAndRevokesSessions() throws Exception {
        String initialCsv = """
                StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,SpecializationCode,IntakeNo
                4651050001,Võ Hoài An,915d2d89-8562-500a-a0ab-7a4d0bc27601,Công nghệ thông tin 46E,105,105,46
                """;
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(csvMultipart("init.csv", initialCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(1));

        UUID userId = (UUID) loadUserAndProfile("4651050001").get("id");
        UUID sessionId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO auth_session (id, user_id, issued_at, expires_at, refresh_token_hash, remember_me)
                        VALUES (:sid, :uid, now(), now() + interval '1 day', 'refresh-hash-transfer-test', true)
                        """)
                .param("sid", sessionId)
                .param("uid", userId)
                .update();

        String studentJwt = TestAuth.createToken(userId, sessionId, List.of("STUDENT"), CLASS_CNTT_46E_ID);
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentJwt))
                .andExpect(status().isOk());

        String transferCsv = """
                StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,SpecializationCode
                4651050001,Võ Hoài An,2e5165f3-d6c5-5ffe-993e-53cef30514ea,Công nghệ thông tin K48A,105,105
                """;
        MockMultipartFile transferFile = csvMultipart("transfer.csv", transferCsv);

        // 1. Default allowClassTransfer=false -> ROW_CLASS_CHANGE_REQUIRES_CONFIRMATION
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(transferFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].errorCode").value("ROW_CLASS_CHANGE_REQUIRES_CONFIRMATION"));

        assertThat(loadUserAndProfile("4651050001").get("class_id")).isEqualTo(CLASS_CNTT_46E_ID);

        // 2. Explicit allowClassTransfer=true -> updates class, bumps auth_version, revokes sessions, writes audit
        String traceId = "it-transfer-" + UUID.randomUUID();
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(transferFile)
                        .param("allowClassTransfer", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", traceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        Map<String, Object> updated = loadUserAndProfile("4651050001");
        assertThat(updated.get("class_id")).isEqualTo(CLASS_CNTT_48A_ID);
        assertThat(((Number) updated.get("auth_version")).intValue()).isEqualTo(1);

        Map<String, Object> sessionRow = jdbcClient.sql(
                        "SELECT revoked_at, refresh_token_hash FROM auth_session WHERE id = :sid")
                .param("sid", sessionId)
                .query()
                .singleRow();
        assertThat(sessionRow.get("revoked_at")).isNotNull();
        assertThat(sessionRow.get("refresh_token_hash")).isNull();

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentJwt))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        List<AuditLog> transferLogs = auditLogRepository
                .findByTargetTypeAndTargetIdOrderByOccurredAtAsc("USER", userId.toString());
        assertThat(transferLogs).anySatisfy(log -> {
            assertThat(log.getAction()).isEqualTo("STUDENT_CLASS_TRANSFER");
            assertThat(log.getRequestId()).isEqualTo(traceId);
            assertThat(log.getDetails())
                    .containsEntry("studentCode", "4651050001")
                    .containsEntry("fromClassId", CLASS_CNTT_46E_ID.toString())
                    .containsEntry("toClassId", CLASS_CNTT_48A_ID.toString());
        });
    }

    @Test
    @DisplayName("UC025 / NFR-QUAL-012: Profile A 45-column .xlsx preserves leading-zero StudentID and IDCard")
    void profileA45ColXlsxPreservesLeadingZeros() throws Exception {
        byte[] xlsxBytes = buildProfileA45ColXlsx();
        MockMultipartFile xlsxFile = new MockMultipartFile(
                "file",
                "profile-a-students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                xlsxBytes
        );

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(xlsxFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(1))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        Map<String, Object> row = loadUserAndProfile("0151050001");
        assertThat(row.get("student_code")).isEqualTo("0151050001");
        assertThat(row.get("login_id")).isEqualTo("0151050001");
        assertThat(row.get("full_name")).isEqualTo("Nguyễn An");
        assertThat(row.get("email")).isEqualTo("an0151050001@st.qnu.edu.vn");
        assertThat(row.get("id_card")).isEqualTo("052305001122");
    }

    @Test
    @DisplayName("NFR-PERF-005: 3,000-row CSV commit completes with durationMs < 60,000")
    void threeThousandRowCsvCompletesUnder60Seconds() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID perfClassId = UUID.randomUUID();
        ensureOrgClass(perfClassId, "PERF_" + suffix, "Lớp Performance " + suffix,
                "Khoa Công nghệ thông tin", (short) 2023, dept105Id, spec105Id);

        StringBuilder csv = new StringBuilder(220_000);
        csv.append("StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,SpecializationCode,IntakeNo,Email,BirthDay,Genders,IDCard,StudyStatusID\n");
        for (int i = 0; i < 3_000; i++) {
            String studentId = "465105" + String.format("%04d", 1000 + i);
            trackedStudentCodes.add(studentId);
            String nameSuffix = encodeLetters(i);
            csv.append(studentId).append(',')
                    .append("Nguyễn Văn ").append(nameSuffix).append(',')
                    .append(perfClassId).append(',')
                    .append("Lớp Performance ").append(suffix).append(',')
                    .append("105,105,46,")
                    .append("perf").append(i).append("@gmail.com,")
                    .append("15/05/2005,Nam,")
                    .append("052205").append(String.format("%06d", i + 1)).append(",1\n");
        }

        MockMultipartFile perfFile = csvMultipart("perf-3000.csv", csv.toString());

        long wallStart = System.currentTimeMillis();
        MvcResult result = mockMvc.perform(multipart(IMPORT_URL)
                        .file(perfFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(3000))
                .andExpect(jsonPath("$.summary.createdCount").value(3000))
                .andExpect(jsonPath("$.summary.errorCount").value(0))
                .andReturn();
        long wallElapsed = System.currentTimeMillis() - wallStart;

        Number durationMs = JsonPath.read(result.getResponse().getContentAsString(), "$.durationMs");
        assertThat(durationMs.longValue()).isLessThan(60_000L);
        assertThat(wallElapsed).isLessThan(60_000L);

        Integer persistedCount = jdbcClient.sql("SELECT COUNT(*) FROM app_user WHERE class_id = :cid")
                .param("cid", perfClassId)
                .query(Integer.class)
                .single();
        assertThat(persistedCount).isEqualTo(3_000);
    }

    @Test
    @DisplayName("Template download returns valid CSV and XLSX templates that parse and import cleanly")
    void templateDownloadEndpointsWorkEndToEnd() throws Exception {
        byte[] csvTemplate = mockMvc.perform(get(TEMPLATE_URL).param("format", "csv")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"qnu-students-template.csv\""))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(new String(csvTemplate, StandardCharsets.UTF_8)).contains("StudentID", "4651050001");

        byte[] xlsxTemplate = mockMvc.perform(get(TEMPLATE_URL).param("format", "xlsx")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"qnu-students-template.xlsx\""))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();

        MockMultipartFile reupload = new MockMultipartFile(
                "file",
                "qnu-students-template.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                xlsxTemplate
        );
        mockMvc.perform(multipart(IMPORT_URL)
                        .file(reupload)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(1))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));
    }

    private static String encodeLetters(int index) {
        char c1 = (char) ('A' + (index / 676) % 26);
        char c2 = (char) ('A' + (index / 26) % 26);
        char c3 = (char) ('A' + index % 26);
        return "" + c1 + c2 + c3;
    }

    private byte[] buildProfileA45ColXlsx() throws Exception {
        List<String> headers = List.of(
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
        assertThat(headers).hasSize(45);

        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Students");
            DataFormat dataFormat = workbook.createDataFormat();

            CellStyle textStyle = workbook.createCellStyle();
            textStyle.setDataFormat(dataFormat.getFormat("@"));

            CellStyle idCardNumericStyle = workbook.createCellStyle();
            idCardNumericStyle.setDataFormat(dataFormat.getFormat("000000000000"));

            Row headerRow = sheet.createRow(0);
            for (int col = 0; col < headers.size(); col++) {
                headerRow.createCell(col).setCellValue(headers.get(col));
            }

            Row row = sheet.createRow(1);
            for (int col = 0; col < headers.size(); col++) {
                String header = headers.get(col);
                Cell cell = row.createCell(col);
                switch (header) {
                    case "StudentID" -> {
                        cell.setCellStyle(textStyle);
                        cell.setCellValue("0151050001");
                    }
                    case "LastName" -> cell.setCellValue("Nguyễn");
                    case "FirstName" -> cell.setCellValue("An");
                    case "BirthPlace" -> cell.setCellValue("Bình Định");
                    case "Gender" -> cell.setCellValue(false);
                    case "Genders" -> cell.setCellValue("Nữ");
                    case "PermanentResidence" -> cell.setCellValue("Số 08, Quy Nhơn");
                    case "IDCard" -> {
                        cell.setCellStyle(idCardNumericStyle);
                        cell.setCellValue(52305001122L);
                    }
                    case "StudyStatusID" -> cell.setCellValue(1);
                    case "StudyStatusName" -> cell.setCellValue("Còn học");
                    case "DepartmentCode" -> cell.setCellValue("105");
                    case "DepartmentName" -> cell.setCellValue("[105] Khoa Công nghệ thông tin");
                    case "SpecializationCode" -> cell.setCellValue("105");
                    case "SpecializationName" -> cell.setCellValue("Công nghệ thông tin");
                    case "IntakeNo" -> cell.setCellValue(46);
                    case "IntakeProgramId" -> cell.setCellValue("PROG-105-46");
                    case "ClassId" -> cell.setCellValue(CLASS_CNTT_46E_ID.toString());
                    case "ClassStudentName" -> cell.setCellValue("Công nghệ thông tin 46E");
                    case "Email" -> cell.setCellValue("an.nguyen@gmail.com");
                    case "BirthDay" -> cell.setCellValue("01/03/2005");
                    default -> cell.setCellValue("");
                }
            }

            workbook.write(out);
            return out.toByteArray();
        }
    }

    private MockMultipartFile readSampleCsv(String fileName) throws Exception {
        Path path = Path.of("docs", "import-contract", "samples", fileName);
        assertThat(Files.exists(path)).as("Sample file must exist: %s", path).isTrue();
        return new MockMultipartFile("file", fileName, "text/csv", Files.readAllBytes(path));
    }

    private static MockMultipartFile csvMultipart(String fileName, String content) {
        return new MockMultipartFile("file", fileName, "text/csv", content.getBytes(StandardCharsets.UTF_8));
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

    private int countAppUsers() {
        return jdbcClient.sql("SELECT COUNT(*) FROM app_user").query(Integer.class).single();
    }

    private int countStudentProfiles() {
        return jdbcClient.sql("SELECT COUNT(*) FROM student_profile").query(Integer.class).single();
    }

    private UUID ensureDepartment(String code, String name) {
        List<UUID> existing = jdbcClient.sql("SELECT id FROM org_department WHERE code = :code")
                .param("code", code)
                .query(UUID.class)
                .list();
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        UUID id = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO org_department (id, code, name) VALUES (:id, :code, :name)")
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .update();
        createdDepartmentIds.add(id);
        return id;
    }

    private UUID ensureSpecialization(String code, String name, UUID departmentId) {
        List<UUID> existing = jdbcClient.sql("SELECT id FROM org_specialization WHERE code = :code")
                .param("code", code)
                .query(UUID.class)
                .list();
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO org_specialization (id, code, name, department_id)
                        VALUES (:id, :code, :name, :deptId)
                        """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .param("deptId", departmentId)
                .update();
        createdSpecializationIds.add(id);
        return id;
    }

    private void ensureIntakeProgram(short intakeNo, short startYear, UUID deptId, UUID specId, String specCode) {
        Integer existing = jdbcClient.sql("""
                        SELECT COUNT(*) FROM intake_program
                        WHERE intake_no = :intakeNo AND specialization_id = :specId
                        """)
                .param("intakeNo", intakeNo)
                .param("specId", specId)
                .query(Integer.class)
                .single();
        if (existing != null && existing > 0) {
            return;
        }
        UUID id = UUID.randomUUID();
        String uniqueCode = "IT_" + specCode + "_K" + intakeNo + "_" + id.toString().substring(0, 6);
        jdbcClient.sql("""
                        INSERT INTO intake_program (id, code, name, intake_no, start_year, department_id, specialization_id)
                        VALUES (:id, :code, :name, :intakeNo, :startYear, :deptId, :specId)
                        """)
                .param("id", id)
                .param("code", uniqueCode)
                .param("name", "CTĐT " + specCode + " K" + intakeNo)
                .param("intakeNo", intakeNo)
                .param("startYear", startYear)
                .param("deptId", deptId)
                .param("specId", specId)
                .update();
        createdIntakeProgramIds.add(id);
    }

    private void ensureOrgClass(
            UUID id,
            String code,
            String name,
            String facultyName,
            short cohortYear,
            UUID deptId,
            UUID specId
    ) {
        List<UUID> existing = jdbcClient.sql("SELECT id FROM org_class WHERE id = :id OR code = :code")
                .param("id", id)
                .param("code", code)
                .query(UUID.class)
                .list();
        if (!existing.isEmpty()) {
            return;
        }
        jdbcClient.sql("""
                        INSERT INTO org_class (id, code, name, faculty_name, cohort_year, department_id, specialization_id)
                        VALUES (:id, :code, :name, :facultyName, :cohortYear, :deptId, :specId)
                        """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .param("facultyName", facultyName)
                .param("cohortYear", cohortYear)
                .param("deptId", deptId)
                .param("specId", specId)
                .update();
        createdClassIds.add(id);
    }

    private void cleanupTrackedData() {
        List<UUID> userIdsToDelete = new ArrayList<>();
        if (!trackedStudentCodes.isEmpty()) {
            userIdsToDelete.addAll(jdbcClient.sql("""
                            SELECT id FROM app_user
                            WHERE student_code IN (:codes)
                              AND login_id NOT IN ('owner01', 'owner02', 'sv001', 'sv002', 'sv003', 'admin01', 'cvht01')
                            """)
                    .param("codes", trackedStudentCodes)
                    .query(UUID.class)
                    .list());
        }
        if (!createdClassIds.isEmpty()) {
            userIdsToDelete.addAll(jdbcClient.sql("""
                            SELECT id FROM app_user
                            WHERE class_id IN (:classIds)
                              AND login_id NOT IN ('owner01', 'owner02', 'sv001', 'sv002', 'sv003', 'admin01', 'cvht01')
                            """)
                    .param("classIds", createdClassIds)
                    .query(UUID.class)
                    .list());
        }

        List<UUID> distinctUserIds = userIdsToDelete.stream().distinct().toList();
        if (!distinctUserIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM student_profile WHERE user_id IN (:ids)")
                    .param("ids", distinctUserIds).update();
            jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (:ids)")
                    .param("ids", distinctUserIds).update();
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:ids)")
                    .param("ids", distinctUserIds).update();
            jdbcClient.sql("DELETE FROM app_user WHERE id IN (:ids)")
                    .param("ids", distinctUserIds).update();
        }
        if (!createdClassIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM org_class WHERE id IN (:ids)")
                    .param("ids", createdClassIds).update();
        }
        if (!createdIntakeProgramIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM intake_program WHERE id IN (:ids)")
                    .param("ids", createdIntakeProgramIds).update();
        }
        if (!createdSpecializationIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM org_specialization WHERE id IN (:ids)")
                    .param("ids", createdSpecializationIds).update();
        }
        if (!createdDepartmentIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM org_department WHERE id IN (:ids)")
                    .param("ids", createdDepartmentIds).update();
        }
    }
}
