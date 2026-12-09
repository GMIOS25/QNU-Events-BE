package vn.edu.qnu.events.importer;

import com.jayway.jsonpath.JsonPath;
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

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AcademicCatalogImportHierarchyAndSecurityIT {

    private static final String DEPT_URL = "/api/v1/admin/imports/departments";
    private static final String SPEC_URL = "/api/v1/admin/imports/specializations";
    private static final String INTAKE_URL = "/api/v1/admin/imports/intake-programs";
    private static final String CLASS_URL = "/api/v1/admin/imports/classes";

    private static final List<String> ALL_IMPORT_URLS = List.of(DEPT_URL, SPEC_URL, INTAKE_URL, CLASS_URL);
    private static final List<String> ALL_TEMPLATE_URLS = List.of(
            DEPT_URL + "/template",
            SPEC_URL + "/template",
            INTAKE_URL + "/template",
            CLASS_URL + "/template"
    );

    private static final List<String> PROTECTED_LOGIN_IDS = List.of(
            "owner01", "owner02", "sv001", "sv002", "sv003", "admin01", "cvht01"
    );

    private static final List<String> TEST_DEPT_CODES = List.of(
            "000", "001", "005", "105", "105A", "116", "201", "701", "702", "703"
    );
    private static final List<String> TEST_SPEC_CODES = List.of(
            "010", "105", "1051", "121", "701", "702", "703", "710", "720", "730", "740"
    );
    private static final List<String> TEST_CLASS_CODES = List.of(
            "K48_121", "K49_121_A", "K46_LOCK_U", "K46_LOCK_E", "K49_XLSX_1", "K49_INFER"
    );
    private static final String TEST_EVENT_LOCATION = "QE104 Hierarchy Test Hall";
    private static final String DUMMY_BCRYPT_HASH =
            "$2a$12$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ01234";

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

    private String adminToken;
    private String studentToken;
    private String ownerToken;
    private String cvhtToken;
    private UUID adminId;
    private UUID ownerId;
    private final List<UUID> tempUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        tempUserIds.clear();
        cleanupTestFixtures();
        adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
        studentToken = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        cvhtToken = authService.login(new LoginRequest("cvht01", "Demo@12345")).accessToken();
        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        cleanupTestFixtures();
    }

    @Test
    @DisplayName("REQ-003 & REQ-004: 2-pass parent-before-child and child-before-parent, UUID v5, external group, and cycles")
    void twoPassParentBeforeAndAfterChildUuidV5ExternalGroupAndCycleDetection() throws Exception {
        // 1a. org_department: child-before-parent (105A -> 105 -> 000 + leading zero 001), blank DepartmentId -> UUID v5
        String deptChildFirstCsv = """
                DepartmentCode,DepartmentId,DepartmentName,Parent,ParentID
                105A,,[105A] Bộ môn Kỹ thuật phần mềm,105,
                105,,[105] Khoa Công nghệ thông tin,000,
                001,,[001] Phòng Đào tạo Đại học,000,
                000,,[000] Trường Đại học Quy Nhơn,,
                """;
        mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("dept-child-first.csv", deptChildFirstCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(4))
                .andExpect(jsonPath("$.summary.createdCount").value(4))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        UUID expected000Id = DeterministicUuidV5.fromName("qnu:department:000");
        UUID expected001Id = DeterministicUuidV5.fromName("qnu:department:001");
        UUID expected105Id = DeterministicUuidV5.fromName("qnu:department:105");
        UUID expected105AId = DeterministicUuidV5.fromName("qnu:department:105A");

        Map<String, Object> row001 = loadDepartment("001");
        assertThat(row001.get("id")).isEqualTo(expected001Id);
        assertThat(row001.get("code")).isEqualTo("001");
        assertThat(row001.get("name")).isEqualTo("Phòng Đào tạo Đại học");
        assertThat(row001.get("raw_name")).isEqualTo("[001] Phòng Đào tạo Đại học");
        assertThat(row001.get("parent_id")).isEqualTo(expected000Id);

        assertThat(loadDepartment("105").get("parent_id")).isEqualTo(expected000Id);
        assertThat(loadDepartment("105A").get("parent_id")).isEqualTo(expected105Id);
        assertThat(loadDepartment("105A").get("id")).isEqualTo(expected105AId);

        // 1b. org_department: parent-before-child on clean hierarchy
        cleanupTestFixtures();
        String deptParentFirstCsv = """
                DepartmentCode,DepartmentId,DepartmentName,Parent,ParentID
                000,,[000] Trường Đại học Quy Nhơn,,
                001,,[001] Phòng Đào tạo Đại học,000,
                105,,[105] Khoa Công nghệ thông tin,000,
                105A,,[105A] Bộ môn Kỹ thuật phần mềm,105,
                """;
        mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("dept-parent-first.csv", deptParentFirstCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(4))
                .andExpect(jsonPath("$.summary.errorCount").value(0));
        assertThat(loadDepartment("105A").get("parent_id")).isEqualTo(expected105Id);

        // 1c. org_department: intra-file multi-hop cycle (701 -> 702 -> 701 + cascade 703 -> 702) & cross-DB cycle (000 -> 105A)
        String deptCycleCsv = """
                DepartmentCode,DepartmentName,Parent
                701,Khoa Vòng 1,702
                702,Khoa Vòng 2,701
                703,Bộ môn Phụ Thuộc Vòng,702
                000,[000] Trường Đại học Quy Nhơn,105A
                201,[201] Khoa Sư phạm,
                """;
        MvcResult deptCycleResult = mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("dept-cycles.csv", deptCycleCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(5))
                .andExpect(jsonPath("$.summary.validRows").value(1))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(4))
                .andExpect(jsonPath("$.errors", hasSize(4)))
                .andReturn();

        List<Map<String, Object>> deptCycleErrors = JsonPath.read(deptCycleResult.getResponse().getContentAsString(), "$.errors");
        assertThat(deptCycleErrors)
                .extracting(
                        e -> ((Number) e.get("rowNumber")).intValue(),
                        e -> (String) e.get("identifier"),
                        e -> (String) e.get("errorCode")
                )
                .containsExactly(
                        Tuple.tuple(2, "701", ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                        Tuple.tuple(3, "702", ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                        Tuple.tuple(4, "703", ImportErrorCode.ROW_PARENT_NOT_FOUND),
                        Tuple.tuple(5, "000", ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE)
                );
        assertThat(loadDepartment("000").get("parent_id")).isNull();

        // 2a. org_specialization: child-before-parent (1051 before 105) + external group UUID warning
        UUID externalGroupId = UUID.fromString("3a55eaf5-24a2-4940-ad32-2f86f766cb60");
        String specChildFirstCsv = """
                SpecializationCode,SpecializationName,DepartmentCode,ParentSpecializationId
                1051,KHOA HỌC MÁY TÍNH,105,105
                105,Công nghệ thông tin,105,%s
                """.formatted(externalGroupId);
        mockMvc.perform(multipart(SPEC_URL)
                        .file(csvMultipart("spec-child-first.csv", specChildFirstCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(2))
                .andExpect(jsonPath("$.summary.createdCount").value(2))
                .andExpect(jsonPath("$.summary.errorCount").value(0))
                .andExpect(jsonPath("$.summary.warningCount").value(1))
                .andExpect(jsonPath("$.warnings[0].rowNumber").value(3))
                .andExpect(jsonPath("$.warnings[0].identifier").value("105"))
                .andExpect(jsonPath("$.warnings[0].warningCode").value(ImportErrorCode.WARN_EXTERNAL_PARENT_GROUP))
                .andExpect(jsonPath("$.warnings[0].value").value(externalGroupId.toString()));

        Map<String, Object> spec105 = loadSpecialization("105");
        Map<String, Object> spec1051 = loadSpecialization("1051");
        assertThat(spec105.get("parent_id")).isNull();
        assertThat(spec105.get("external_group_id")).isEqualTo(externalGroupId);
        assertThat(spec1051.get("parent_id")).isEqualTo(spec105.get("id"));

        // 2b. org_specialization: parent-before-child + intra-file & cross-DB cycles
        String specParentFirstAndCyclesCsv = """
                SpecializationCode,SpecializationName,DepartmentCode,ParentSpecializationId
                710,Ngành Cha Mới,105,
                720,Chuyên Ngành Con Mới,105,710
                730,Ngành Vòng 1,105,740
                740,Ngành Vòng 2,105,730
                105,Công nghệ thông tin,105,1051
                """;
        MvcResult specCycleResult = mockMvc.perform(multipart(SPEC_URL)
                        .file(csvMultipart("spec-parent-first-cycles.csv", specParentFirstAndCyclesCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(5))
                .andExpect(jsonPath("$.summary.createdCount").value(2))
                .andExpect(jsonPath("$.summary.errorCount").value(3))
                .andReturn();

        List<Map<String, Object>> specCycleErrors = JsonPath.read(specCycleResult.getResponse().getContentAsString(), "$.errors");
        assertThat(specCycleErrors)
                .extracting(
                        e -> ((Number) e.get("rowNumber")).intValue(),
                        e -> (String) e.get("identifier"),
                        e -> (String) e.get("errorCode")
                )
                .containsExactly(
                        Tuple.tuple(4, "730", ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                        Tuple.tuple(5, "740", ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                        Tuple.tuple(6, "105", ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE)
                );
        assertThat(loadSpecialization("720").get("parent_id")).isEqualTo(loadSpecialization("710").get("id"));
        assertThat(loadSpecialization("105").get("parent_id")).isNull();
    }

    @Test
    @DisplayName("REQ-004 & REQ-006: Auto ClassCode, spelling diff warning, and allowHierarchyChange lock + audit")
    void autoClassCodeSpellingDiffWarningAndHierarchyChangeLocksWithAudit() throws Exception {
        // Seed departments 105 & 116 and specializations 105 (dept 105) & 121 (dept 116)
        String seedDeptsCsv = """
                DepartmentCode,DepartmentName
                105,[105] Khoa Công nghệ thông tin
                116,[116] Khoa Kỹ thuật và Công nghệ
                """;
        mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("seed-depts.csv", seedDeptsCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(2));

        String seedSpecsCsv = """
                SpecializationCode,SpecializationName,DepartmentCode
                105,Công nghệ thông tin,105
                121,Kỹ thuật cơ khí động lực,116
                """;
        mockMvc.perform(multipart(SPEC_URL)
                        .file(csvMultipart("seed-specs.csv", seedSpecsCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.createdCount").value(2));

        // 1. Class auto ClassCode + WARN_CLASS_NAME_SPELLING_DIFF + InferredSpecializationCode fallback (NeedsReview=false)
        String autoClassCsv = """
                ClassStudentName,ClassCode,DepartmentCode,SpecializationCode,IntakeNo,ClassSection,InferredSpecializationCode,MatchMethod,NeedsReview
                Kỹ thuật cơ khi động lực K48,,116,121,48,,121,unaccented_name_department_student_code,false
                Kỹ thuật cơ khí động lực K49A,,116,,49,A,121,exact_name_department_student_code,false
                Lớp Khóa Sinh Viên 46,K46_LOCK_U,105,105,46,,,exact_name_department_student_code,false
                Lớp Khóa Sự Kiện 46,K46_LOCK_E,105,105,46,,,exact_name_department_student_code,false
                """;

        mockMvc.perform(multipart(CLASS_URL)
                        .file(csvMultipart("classes-auto-code.csv", autoClassCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(4))
                .andExpect(jsonPath("$.summary.createdCount").value(4))
                .andExpect(jsonPath("$.summary.errorCount").value(0))
                .andExpect(jsonPath("$.summary.warningCount").value(1))
                .andExpect(jsonPath("$.warnings[0].rowNumber").value(2))
                .andExpect(jsonPath("$.warnings[0].identifier").value("K48_121"))
                .andExpect(jsonPath("$.warnings[0].warningCode").value(ImportErrorCode.WARN_CLASS_NAME_SPELLING_DIFF));

        Map<String, Object> classK48 = loadClassByCode("K48_121");
        assertThat(classK48.get("id")).isEqualTo(DeterministicUuidV5.fromName("qnu:class:K48_121"));
        assertThat(((Number) classK48.get("cohort_year")).shortValue()).isEqualTo((short) 2025);
        assertThat(loadClassByCode("K49_121_A").get("id"))
                .isEqualTo(DeterministicUuidV5.fromName("qnu:class:K49_121_A"));

        UUID dept105Id = (UUID) loadDepartment("105").get("id");
        UUID dept116Id = (UUID) loadDepartment("116").get("id");
        UUID spec105Id = (UUID) loadSpecialization("105").get("id");
        UUID spec121Id = (UUID) loadSpecialization("121").get("id");
        UUID classLockUId = (UUID) loadClassByCode("K46_LOCK_U").get("id");
        UUID classLockEId = (UUID) loadClassByCode("K46_LOCK_E").get("id");

        // 2. Specialization hierarchy lock (spec 105 has dependent org_class K46_LOCK_U & K46_LOCK_E)
        String moveSpec105Csv = """
                SpecializationCode,SpecializationName,DepartmentCode
                105,Công nghệ thông tin,116
                """;
        mockMvc.perform(multipart(SPEC_URL)
                        .file(csvMultipart("move-spec-105.csv", moveSpec105Csv))
                        .param("allowHierarchyChange", "false")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("DepartmentCode"))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_ORG_HIERARCHY_CHANGE_BLOCKED));
        assertThat(loadSpecialization("105").get("department_id")).isEqualTo(dept105Id);

        // dryRun=true with allowHierarchyChange=true must not mutate DB or write ORG_HIERARCHY_CHANGE audit
        int hierarchyAuditsBefore = auditLogRepository.findByActionOrderByOccurredAtDesc("ORG_HIERARCHY_CHANGE").size();
        mockMvc.perform(multipart(SPEC_URL)
                        .file(csvMultipart("move-spec-105.csv", moveSpec105Csv))
                        .param("allowHierarchyChange", "true")
                        .param("dryRun", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.summary.updatedCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));
        assertThat(loadSpecialization("105").get("department_id")).isEqualTo(dept105Id);
        assertThat(auditLogRepository.findByActionOrderByOccurredAtDesc("ORG_HIERARCHY_CHANGE")).hasSize(hierarchyAuditsBefore);

        // dryRun=false with allowHierarchyChange=true commits & writes ORG_HIERARCHY_CHANGE audit
        String specMoveTraceId = "spec-move-" + UUID.randomUUID();
        mockMvc.perform(multipart(SPEC_URL)
                        .file(csvMultipart("move-spec-105.csv", moveSpec105Csv))
                        .param("allowHierarchyChange", "true")
                        .param("dryRun", "false")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", specMoveTraceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(0));
        assertThat(loadSpecialization("105").get("department_id")).isEqualTo(dept116Id);

        List<AuditLog> specMoveAudits = auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc(
                "SPECIALIZATION", spec105Id.toString());
        assertThat(specMoveAudits).anySatisfy(log -> {
            assertThat(log.getAction()).isEqualTo("ORG_HIERARCHY_CHANGE");
            assertThat(log.getActorId()).isEqualTo(adminId);
            assertThat(log.getRequestId()).isEqualTo(specMoveTraceId);
            assertThat(log.getDetails())
                    .containsEntry("entityType", "SPECIALIZATION")
                    .containsEntry("code", "105")
                    .containsEntry("previousDepartmentId", dept105Id.toString())
                    .containsEntry("newDepartmentId", dept116Id.toString());
        });

        // 3. Class hierarchy lock: K46_LOCK_U referenced by app_user, K46_LOCK_E referenced by event_audience
        UUID lockedStudentId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, class_id, status)
                        VALUES (:id, '4651059001', :hash, 'Sinh Viên Khóa Lớp', '4651059001', :classId, 'ACTIVE')
                        """)
                .param("id", lockedStudentId)
                .param("hash", DUMMY_BCRYPT_HASH)
                .param("classId", classLockUId)
                .update();
        tempUserIds.add(lockedStudentId);

        UUID eventId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO events (
                            id, owner_id, title, location,
                            start_at, end_at, registration_deadline,
                            attendance_open_at, attendance_close_at,
                            quota_total, activity_type
                        ) VALUES (
                            :id, :ownerId, 'Hierarchy Lock Event', :location,
                            now() + interval '1 day', now() + interval '2 days', now() + interval '1 day',
                            now() + interval '1 day', now() + interval '2 days',
                            50, 'WORKSHOP'
                        )
                        """)
                .param("id", eventId)
                .param("ownerId", ownerId)
                .param("location", TEST_EVENT_LOCATION)
                .update();
        jdbcClient.sql("INSERT INTO event_audience (event_id, class_id) VALUES (:eventId, :classId)")
                .param("eventId", eventId)
                .param("classId", classLockEId)
                .update();

        // Move both classes to dept 116 / spec 121 (now that spec 121 is under dept 116)
        String moveClassesCsv = """
                ClassStudentName,ClassCode,DepartmentCode,SpecializationCode,IntakeNo
                Lớp Khóa Sinh Viên 46,K46_LOCK_U,116,121,46
                Lớp Khóa Sự Kiện 46,K46_LOCK_E,116,121,46
                """;
        mockMvc.perform(multipart(CLASS_URL)
                        .file(csvMultipart("move-classes-locked.csv", moveClassesCsv))
                        .param("allowHierarchyChange", "false")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(2))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_CLASS_HIERARCHY_LOCKED))
                .andExpect(jsonPath("$.errors[1].errorCode").value(ImportErrorCode.ROW_CLASS_HIERARCHY_LOCKED));

        String classMoveTraceId = "class-move-" + UUID.randomUUID();
        mockMvc.perform(multipart(CLASS_URL)
                        .file(csvMultipart("move-classes-locked.csv", moveClassesCsv))
                        .param("allowHierarchyChange", "true")
                        .param("dryRun", "false")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Request-Id", classMoveTraceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.updatedCount").value(2))
                .andExpect(jsonPath("$.summary.errorCount").value(0));

        assertThat(loadClassByCode("K46_LOCK_U").get("department_id")).isEqualTo(dept116Id);
        assertThat(loadClassByCode("K46_LOCK_U").get("specialization_id")).isEqualTo(spec121Id);
        assertThat(loadClassByCode("K46_LOCK_U").get("faculty_name")).isEqualTo("Khoa Kỹ thuật và Công nghệ");

        for (UUID targetClassId : List.of(classLockUId, classLockEId)) {
            List<AuditLog> classAudits = auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc(
                    "CLASS", targetClassId.toString());
            assertThat(classAudits).anySatisfy(log -> {
                assertThat(log.getAction()).isEqualTo("ORG_HIERARCHY_CHANGE");
                assertThat(log.getRequestId()).isEqualTo(classMoveTraceId);
                assertThat(log.getDetails())
                        .containsEntry("entityType", "CLASS")
                        .containsEntry("previousDepartmentId", dept105Id.toString())
                        .containsEntry("newDepartmentId", dept116Id.toString())
                        .containsEntry("previousSpecializationId", spec105Id.toString())
                        .containsEntry("newSpecializationId", spec121Id.toString());
            });
        }
    }

    @Test
    @DisplayName("REQ-002: XLSX leading zeros & CellType.FORMULA and CSV 6-trigger Formula Injection")
    void xlsxLeadingZerosAndFormulaCellAndCsvSixTriggerFormulaInjection() throws Exception {
        // 1. XLSX Departments on preferred sheet "Departments" (with decoy index 0):
        // custom numeric "005", text '@' "001", and CellType.FORMULA row rejected
        byte[] deptXlsx = buildWorkbookBytes(wb -> {
            Sheet decoy = wb.createSheet("DecoySheet");
            createRow(decoy, 0, "WrongHeader");
            createRow(decoy, 1, "WrongValue");

            Sheet sheet = wb.createSheet("Departments");
            createRow(sheet, 0, "DepartmentCode", "DepartmentId", "DepartmentName", "Parent", "ParentID");

            DataFormat fmt = wb.createDataFormat();
            CellStyle textStyle = wb.createCellStyle();
            textStyle.setDataFormat(fmt.getFormat("@"));
            CellStyle threeDigitStyle = wb.createCellStyle();
            threeDigitStyle.setDataFormat(fmt.getFormat("000"));

            Row r1 = sheet.createRow(1);
            Cell c1Code = r1.createCell(0);
            c1Code.setCellStyle(textStyle);
            c1Code.setCellValue("001");
            r1.createCell(1).setCellValue("");
            r1.createCell(2).setCellValue("[001] Phòng Hành chính");
            r1.createCell(3).setCellValue("");
            r1.createCell(4).setCellValue("");

            Row r2 = sheet.createRow(2);
            Cell c2Code = r2.createCell(0);
            c2Code.setCellStyle(threeDigitStyle);
            c2Code.setCellValue(5);
            r2.createCell(1).setCellValue("");
            r2.createCell(2).setCellValue("[005] Khoa Số Không Đầu");
            Cell c2Parent = r2.createCell(3);
            c2Parent.setCellStyle(threeDigitStyle);
            c2Parent.setCellValue(1);
            r2.createCell(4).setCellValue("");

            Row r3 = sheet.createRow(3);
            Cell c3Code = r3.createCell(0);
            c3Code.setCellStyle(textStyle);
            c3Code.setCellValue("010");
            r3.createCell(1).setCellValue("");
            Cell formulaCell = r3.createCell(2, CellType.FORMULA);
            formulaCell.setCellFormula("SUM(1,1)");
        });

        mockMvc.perform(multipart(DEPT_URL)
                        .file(xlsxMultipart("departments-leading-zero-formula.xlsx", deptXlsx))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(3))
                .andExpect(jsonPath("$.summary.validRows").value(2))
                .andExpect(jsonPath("$.summary.createdCount").value(2))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].rowNumber").value(4))
                .andExpect(jsonPath("$.errors[0].field").value("DepartmentName"))
                .andExpect(jsonPath("$.errors[0].errorCode").value(ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value("=SUM(1,1)"));

        Map<String, Object> dept001 = loadDepartment("001");
        Map<String, Object> dept005 = loadDepartment("005");
        assertThat(dept005.get("code")).isEqualTo("005");
        assertThat(dept005.get("parent_id")).isEqualTo(dept001.get("id"));

        // 2. CSV 6-trigger Formula Injection (=, +, -, @, \t, \r) across primary & auxiliary columns + valid sibling
        String sixTriggerCsv = "SpecializationCode,SpecializationName,DepartmentCode,Abbreviation,EnglishName\n"
                + "701,=CMD(),005,A1,Eng1\n"
                + "702,+1+1,005,A2,Eng2\n"
                + "703,-1+1,005,A3,Eng3\n"
                + "710,Valid Name,005,@SUM(1;1),Eng4\n"
                + "720,Valid Name,005,A5,\"\t=1+1\"\n"
                + "730,Valid Name,005,\"\r+CMD\",Eng6\n"
                + "010,Ngành Số Không Đầu,005,SKD,Leading Zero Spec\n";

        MvcResult csvFormulaResult = mockMvc.perform(multipart(SPEC_URL)
                        .file(csvMultipart("spec-six-triggers.csv", sixTriggerCsv))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalRows").value(7))
                .andExpect(jsonPath("$.summary.createdCount").value(1))
                .andExpect(jsonPath("$.summary.errorCount").value(6))
                .andExpect(jsonPath("$.errors", hasSize(6)))
                .andReturn();

        List<Map<String, Object>> formulaErrors = JsonPath.read(csvFormulaResult.getResponse().getContentAsString(), "$.errors");
        assertThat(formulaErrors)
                .extracting(
                        e -> ((Number) e.get("rowNumber")).intValue(),
                        e -> (String) e.get("identifier"),
                        e -> (String) e.get("field"),
                        e -> (String) e.get("errorCode")
                )
                .containsExactly(
                        Tuple.tuple(2, "701", "SpecializationName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(3, "702", "SpecializationName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(4, "703", "SpecializationName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(5, "710", "Abbreviation", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(6, "720", "EnglishName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        Tuple.tuple(7, "730", "Abbreviation", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED)
                );

        assertThat(loadSpecialization("010").get("code")).isEqualTo("010");
    }

    @Test
    @DisplayName("REQ-001 & REQ-007: All file-level 4xx, Template CSV/XLSX downloads, and 5-role RBAC across all 8 endpoints")
    void fileLevel4xxTemplateDownloadsAndFiveRoleRbacAcrossAllEightEndpoints() throws Exception {
        int deptsBefore = countTable("org_department");
        int specsBefore = countTable("org_specialization");
        int intakesBefore = countTable("intake_program");
        int classesBefore = countTable("org_class");
        int batchAuditsBefore = auditLogRepository.findByActionOrderByOccurredAtDesc("CATALOG_IMPORT_BATCH").size();

        // 1. 400 FILE_EMPTY (0-byte, header-only, missing 'file' part)
        mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("empty.csv", new byte[0]))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_EMPTY"));

        mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("header-only.csv", "\uFEFFDepartmentCode,DepartmentName\n\n"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_EMPTY"));

        mockMvc.perform(multipart(DEPT_URL)
                        .param("dryRun", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_EMPTY"));

        // 2. 400 FILE_INVALID_ENCODING (invalid UTF-8 + NUL byte)
        byte[] invalidUtf8 = new byte[]{
                'D', 'e', 'p', 'a', 'r', 't', 'm', 'e', 'n', 't', 'C', 'o', 'd', 'e', ',',
                'D', 'e', 'p', 'a', 'r', 't', 'm', 'e', 'n', 't', 'N', 'a', 'm', 'e', '\n',
                '1', '0', '5', ',', (byte) 0xFF, (byte) 0xFE, '\n'
        };
        mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("bad-utf8.csv", invalidUtf8))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_INVALID_ENCODING"));

        byte[] nulBytes = "DepartmentCode,DepartmentName\n105,Khoa\0CNTT\n".getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("nul-byte.csv", nulBytes))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_INVALID_ENCODING"));

        // 3. 400 FILE_MALFORMED_CSV
        mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("malformed.csv", "DepartmentCode,DepartmentName\n105,\"Khoa CNTT\n"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_MALFORMED_CSV"));

        // 4. 400 FILE_CORRUPTED
        byte[] corruptXlsx = new byte[]{0x50, 0x4B, 0x03, 0x04, 'b', 'a', 'd', 'x', 'l', 's', 'x'};
        mockMvc.perform(multipart(SPEC_URL)
                        .file(xlsxMultipart("corrupt.xlsx", corruptXlsx))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_CORRUPTED"));

        // 5. 400 FILE_MISSING_REQUIRED_COLUMNS with details.missingColumns
        mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("missing-cols.csv", "DepartmentId,Parent\n,000\n"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_MISSING_REQUIRED_COLUMNS"))
                .andExpect(jsonPath("$.details.missingColumns", containsInAnyOrder("DepartmentCode", "DepartmentName")));

        // 6. 415 FILE_UNSUPPORTED_MEDIA_TYPE (.pdf, .txt, OLE2 .xls, non-multipart POST on all 4 endpoints)
        byte[] pdfBytes = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.US_ASCII);
        mockMvc.perform(multipart(DEPT_URL)
                        .file(new MockMultipartFile("file", "catalog.pdf", "application/pdf", pdfBytes))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("FILE_UNSUPPORTED_MEDIA_TYPE"));

        mockMvc.perform(multipart(DEPT_URL)
                        .file(new MockMultipartFile("file", "catalog.txt", "text/plain",
                                "DepartmentCode,DepartmentName\n105,CNTT\n".getBytes(StandardCharsets.UTF_8)))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("FILE_UNSUPPORTED_MEDIA_TYPE"));

        byte[] ole2Magic = new byte[]{
                (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
        };
        mockMvc.perform(multipart(CLASS_URL)
                        .file(xlsxMultipart("legacy.xlsx", ole2Magic))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("FILE_UNSUPPORTED_MEDIA_TYPE"));

        for (String importUrl : ALL_IMPORT_URLS) {
            mockMvc.perform(post(importUrl)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isUnsupportedMediaType())
                    .andExpect(jsonPath("$.code").value("FILE_UNSUPPORTED_MEDIA_TYPE"));
        }

        // 7. 422 FILE_ROW_LIMIT_EXCEEDED (10,001 rows)
        StringBuilder overLimit = new StringBuilder(300_000);
        overLimit.append("DepartmentCode,DepartmentName\n");
        for (int i = 0; i < 10_001; i++) {
            overLimit.append(String.format("%05d", i)).append(",Khoa ").append(i).append('\n');
        }
        mockMvc.perform(multipart(DEPT_URL)
                        .file(csvMultipart("over-10k.csv", overLimit.toString()))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("FILE_ROW_LIMIT_EXCEEDED"));

        // 8. 400 VALIDATION_FAILED (invalid importMode & invalid template format)
        MockMultipartFile minimalDeptCsv = csvMultipart("minimal.csv", "DepartmentCode,DepartmentName\n105,CNTT\n");
        mockMvc.perform(multipart(DEPT_URL)
                        .file(minimalDeptCsv)
                        .param("importMode", "BOGUS")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mockMvc.perform(get(DEPT_URL + "/template")
                        .param("format", "pdf")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 9. Template CSV & XLSX downloads for all 4 entities
        List<String> expectedSheetNames = List.of("Departments", "Specializations", "IntakePrograms", "Classes");
        List<Integer> expectedTextCodeColumns = List.of(0, 0, 0, 1);
        for (int i = 0; i < ALL_TEMPLATE_URLS.size(); i++) {
            String templateUrl = ALL_TEMPLATE_URLS.get(i);
            String expectedSheet = expectedSheetNames.get(i);
            int codeCol = expectedTextCodeColumns.get(i);

            MvcResult csvRes = mockMvc.perform(get(templateUrl)
                            .param("format", "csv")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE, containsString("text/csv")))
                    .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString(".csv")))
                    .andReturn();
            byte[] csvBytes = csvRes.getResponse().getContentAsByteArray();
            assertThat(csvBytes.length).isGreaterThan(10);
            assertThat(csvBytes[0]).isEqualTo((byte) 0xEF);
            assertThat(csvBytes[1]).isEqualTo((byte) 0xBB);
            assertThat(csvBytes[2]).isEqualTo((byte) 0xBF);

            MvcResult xlsxRes = mockMvc.perform(get(templateUrl)
                            .param("format", "xlsx")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE,
                            containsString("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")))
                    .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString(".xlsx")))
                    .andReturn();
            try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxRes.getResponse().getContentAsByteArray()))) {
                assertThat(wb.getSheetName(0)).isEqualTo(expectedSheet);
                Sheet sheet = wb.getSheetAt(0);
                assertThat(sheet.getPhysicalNumberOfRows()).isGreaterThanOrEqualTo(2);
                assertThat(sheet.getRow(0).getCell(codeCol).getCellStyle().getDataFormatString()).isEqualTo("@");
                assertThat(sheet.getRow(1).getCell(codeCol).getCellStyle().getDataFormatString()).isEqualTo("@");
            }
        }

        // 10. Full 5-role RBAC across all 8 endpoints (401 anonymous, 403 STUDENT/CLASS_REPRESENTATIVE/EVENT_OWNER/CVHT)
        for (String importUrl : ALL_IMPORT_URLS) {
            mockMvc.perform(multipart(importUrl).file(minimalDeptCsv))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        for (String templateUrl : ALL_TEMPLATE_URLS) {
            mockMvc.perform(get(templateUrl))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }

        String bcsToken = createTemporaryUserToken("CLASS_REPRESENTATIVE");
        for (String forbiddenToken : List.of(studentToken, bcsToken, ownerToken, cvhtToken)) {
            for (String importUrl : ALL_IMPORT_URLS) {
                mockMvc.perform(multipart(importUrl)
                                .file(minimalDeptCsv)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + forbiddenToken))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            }
            for (String templateUrl : ALL_TEMPLATE_URLS) {
                mockMvc.perform(get(templateUrl)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + forbiddenToken))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            }
        }

        // Verify 0 DB/audit writes across all 4xx/RBAC checks
        assertThat(countTable("org_department")).isEqualTo(deptsBefore);
        assertThat(countTable("org_specialization")).isEqualTo(specsBefore);
        assertThat(countTable("intake_program")).isEqualTo(intakesBefore);
        assertThat(countTable("org_class")).isEqualTo(classesBefore);
        assertThat(auditLogRepository.findByActionOrderByOccurredAtDesc("CATALOG_IMPORT_BATCH"))
                .hasSize(batchAuditsBefore);
    }

    private String createTemporaryUserToken(String role) {
        UUID userId = UUID.randomUUID();
        String suffix = userId.toString().substring(0, 8);
        String loginId = "qe104_rbac_" + suffix;
        jdbcClient.sql("""
                        INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, status)
                        VALUES (:id, :loginId, :hash, 'Temp RBAC User', NULL, 'ACTIVE')
                        """)
                .param("id", userId)
                .param("loginId", loginId)
                .param("hash", DUMMY_BCRYPT_HASH)
                .update();
        jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:id, :role)")
                .param("id", userId)
                .param("role", role)
                .update();

        UUID sessionId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO auth_session (id, user_id, issued_at, expires_at, refresh_token_hash, remember_me)
                        VALUES (:sid, :uid, now(), now() + interval '1 day', :refreshHash, true)
                        """)
                .param("sid", sessionId)
                .param("uid", userId)
                .param("refreshHash", "qe104-rbac-hash-" + suffix)
                .update();

        tempUserIds.add(userId);
        return TestAuth.createToken(userId, sessionId, List.of(role), null);
    }

    private Map<String, Object> loadDepartment(String code) {
        return jdbcClient.sql("SELECT * FROM org_department WHERE code = :code")
                .param("code", code)
                .query()
                .singleRow();
    }

    private Map<String, Object> loadSpecialization(String code) {
        return jdbcClient.sql("SELECT * FROM org_specialization WHERE code = :code")
                .param("code", code)
                .query()
                .singleRow();
    }

    private Map<String, Object> loadClassByCode(String code) {
        return jdbcClient.sql("SELECT * FROM org_class WHERE code = :code")
                .param("code", code)
                .query()
                .singleRow();
    }

    private int countTable(String tableName) {
        Integer count = jdbcClient.sql("SELECT COUNT(*) FROM " + tableName).query(Integer.class).single();
        return count != null ? count : 0;
    }

    private void cleanupTestFixtures() {
        List<UUID> testEventIds = jdbcClient.sql("SELECT id FROM events WHERE location = :location")
                .param("location", TEST_EVENT_LOCATION)
                .query(UUID.class)
                .list();
        if (!testEventIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM event_audience WHERE event_id IN (:eventIds)")
                    .param("eventIds", testEventIds)
                    .update();
            jdbcClient.sql("DELETE FROM events WHERE id IN (:eventIds)")
                    .param("eventIds", testEventIds)
                    .update();
        }

        List<UUID> classIds = jdbcClient.sql("""
                        SELECT id FROM org_class
                        WHERE code IN (:codes)
                           OR department_id IN (SELECT id FROM org_department WHERE code IN (:deptCodes))
                           OR specialization_id IN (SELECT id FROM org_specialization WHERE code IN (:specCodes))
                        """)
                .param("codes", TEST_CLASS_CODES)
                .param("deptCodes", TEST_DEPT_CODES)
                .param("specCodes", TEST_SPEC_CODES)
                .query(UUID.class)
                .list();

        Set<UUID> userIdsToDelete = new LinkedHashSet<>(tempUserIds);
        userIdsToDelete.addAll(jdbcClient.sql("""
                        SELECT id FROM app_user
                        WHERE (login_id LIKE 'qe104_rbac_%' OR login_id = '4651059001')
                          AND login_id NOT IN (:protectedLoginIds)
                        """)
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
        tempUserIds.clear();

        if (!classIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM event_audience WHERE class_id IN (:ids)").param("ids", classIds).update();
            jdbcClient.sql("DELETE FROM org_class WHERE id IN (:ids)").param("ids", classIds).update();
        }

        jdbcClient.sql("""
                        DELETE FROM intake_program
                        WHERE department_id IN (SELECT id FROM org_department WHERE code IN (:deptCodes))
                           OR specialization_id IN (SELECT id FROM org_specialization WHERE code IN (:specCodes))
                        """)
                .param("deptCodes", TEST_DEPT_CODES)
                .param("specCodes", TEST_SPEC_CODES)
                .update();

        List<UUID> specIds = jdbcClient.sql("""
                        SELECT id FROM org_specialization
                        WHERE code IN (:codes)
                           OR department_id IN (SELECT id FROM org_department WHERE code IN (:deptCodes))
                        """)
                .param("codes", TEST_SPEC_CODES)
                .param("deptCodes", TEST_DEPT_CODES)
                .query(UUID.class)
                .list();
        deleteHierarchyLeavesFirst("org_specialization", specIds);

        List<UUID> deptIds = jdbcClient.sql("SELECT id FROM org_department WHERE code IN (:codes)")
                .param("codes", TEST_DEPT_CODES)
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

    private static byte[] buildWorkbookBytes(WorkbookConfigurer configurer) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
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
