package vn.edu.qnu.events.importer;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Package-private test helper for seeding and cleaning up QNU organization catalogs and student
 * records from {@code docs/import-contract/samples/} on PostgreSQL while preserving demo seed users.
 */
class ImportSamplesDbSeeder {

    private static final Path SAMPLES_DIR = Path.of("docs", "import-contract", "samples");
    private static final Pattern DEPT_PREFIX_PATTERN = Pattern.compile("^\\[[^\\]]+\\]\\s*");
    private static final List<String> PROTECTED_LOGIN_IDS = List.of(
            "owner01", "owner02", "sv001", "sv002", "sv003", "admin01", "cvht01"
    );
    private static final short COHORT_BASE_YEAR = 1977;

    private final JdbcClient jdbcClient;
    private final Set<String> trackedStudentCodes = new LinkedHashSet<>();
    private final Set<UUID> createdDepartmentIds = new LinkedHashSet<>();
    private final Set<UUID> createdSpecializationIds = new LinkedHashSet<>();
    private final Set<UUID> createdIntakeProgramIds = new LinkedHashSet<>();
    private final Set<UUID> createdClassIds = new LinkedHashSet<>();

    ImportSamplesDbSeeder(JdbcClient jdbcClient) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
    }

    Path samplePath(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("fileName must not be blank");
        }
        return SAMPLES_DIR.resolve(fileName);
    }

    MockMultipartFile readSampleCsv(String fileName) {
        Path path = samplePath(fileName);
        if (!Files.exists(path)) {
            throw new IllegalStateException("Sample CSV file does not exist: " + path);
        }
        try {
            byte[] bytes = Files.readAllBytes(path);
            return new MockMultipartFile("file", fileName, "text/csv", bytes);
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to read sample CSV file: " + path, ex);
        }
    }

    void seedDepartmentsFromSample() {
        List<CSVRecord> records = parseSampleCsv("department-valid-sample.csv");
        // Pass 1: root departments without parent references; Pass 2: child departments
        seedDepartmentPass(records, false);
        seedDepartmentPass(records, true);
    }

    void seedSpecializationsFromSample() {
        List<CSVRecord> records = parseSampleCsv("specialization-valid-sample.csv");
        // Pass 1: top-level specializations (ParentSpecializationId blank); Pass 2: child specializations (1051 -> 105)
        seedSpecializationPass(records, false);
        seedSpecializationPass(records, true);
    }

    void seedIntakeProgramsFromSample() {
        List<CSVRecord> records = parseSampleCsv("intake-program-valid-sample.csv");
        for (CSVRecord record : records) {
            UUID rawSpecId = parseOptionalUuid(record.get("SpecializationId"));
            String specCode = trimToNull(record.get("SpecializationCode"));
            UUID resolvedSpecId = findExistingSpecializationId(rawSpecId, specCode);
            if (resolvedSpecId == null) {
                // Row 9 (411DHCQK48) references specialization 411 absent from specialization-valid-sample.csv.
                continue;
            }

            UUID id = parseOptionalUuid(record.get("IntakeProgramId"));
            if (id == null) {
                id = UUID.randomUUID();
            }
            String code = trim(record.get("IntakeProgramCode"));
            if (existsByIdOrCode("intake_program", id, code)) {
                continue;
            }

            String name = trim(record.get("IntakeProgramName"));
            String levelCode = defaultIfBlank(record.get("ProgramLevelCode"), "DH");
            String modeCode = defaultIfBlank(record.get("TrainingModeCode"), "CQ");
            short intakeNo = Short.parseShort(trim(record.get("IntakeNo")));
            short startYear = Short.parseShort(trim(record.get("StartYear")));
            UUID deptId = resolveDepartmentId(
                    parseOptionalUuid(record.get("DepartmentId")),
                    trimToNull(record.get("DepartmentCode"))
            );

            jdbcClient.sql("""
                            INSERT INTO intake_program (
                                id, code, name, intake_no, start_year,
                                program_level_code, training_mode_code, department_id, specialization_id
                            ) VALUES (
                                :id, :code, :name, :intakeNo, :startYear,
                                :levelCode, :modeCode, :deptId, :specId
                            )
                            """)
                    .param("id", id)
                    .param("code", code)
                    .param("name", name)
                    .param("intakeNo", intakeNo)
                    .param("startYear", startYear)
                    .param("levelCode", levelCode)
                    .param("modeCode", modeCode)
                    .param("deptId", deptId, Types.OTHER)
                    .param("specId", resolvedSpecId, Types.OTHER)
                    .update();
            createdIntakeProgramIds.add(id);
        }
    }

    UUID ensureIntakeProgram(
            short intakeNo,
            short startYear,
            UUID departmentId,
            UUID specializationId,
            String code,
            String name
    ) {
        String trimmedCode = trim(code);
        String trimmedName = trim(name);
        List<UUID> existing = findExistingIntakeProgram(intakeNo, specializationId, trimmedCode);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }

        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO intake_program (
                            id, code, name, intake_no, start_year,
                            program_level_code, training_mode_code, department_id, specialization_id
                        ) VALUES (
                            :id, :code, :name, :intakeNo, :startYear,
                            'DH', 'CQ', :deptId, :specId
                        )
                        """)
                .param("id", id)
                .param("code", trimmedCode)
                .param("name", trimmedName)
                .param("intakeNo", intakeNo)
                .param("startYear", startYear)
                .param("deptId", departmentId, Types.OTHER)
                .param("specId", specializationId, Types.OTHER)
                .update();
        createdIntakeProgramIds.add(id);
        return id;
    }

    void seedClassesFromSample() {
        seedClassesInternal(true);
    }

    void seedClassesWithoutOrgLinksFromSample() {
        seedClassesInternal(false);
    }

    void linkClassesToOrgFromSample() {
        List<CSVRecord> records = parseSampleCsv("class-valid-sample.csv");
        for (CSVRecord record : records) {
            UUID id = UUID.fromString(trim(record.get("ClassId")));
            String code = trim(record.get("ClassCode"));
            UUID deptId = resolveDepartmentId(
                    parseOptionalUuid(record.get("DepartmentId")),
                    trimToNull(record.get("DepartmentCode"))
            );
            UUID specId = resolveSpecializationId(
                    parseOptionalUuid(record.get("SpecializationId")),
                    trimToNull(record.get("SpecializationCode"))
            );

            jdbcClient.sql("""
                            UPDATE org_class
                            SET department_id = :deptId,
                                specialization_id = :specId
                            WHERE id = :id OR code = :code
                            """)
                    .param("deptId", deptId, Types.OTHER)
                    .param("specId", specId, Types.OTHER)
                    .param("id", id)
                    .param("code", code)
                    .update();
        }
    }

    void seedAllParentCatalogsFromSamples() {
        seedDepartmentsFromSample();
        seedSpecializationsFromSample();
        seedIntakeProgramsFromSample();
        seedClassesFromSample();
    }

    UUID ensureDepartment(UUID id, String code, String name) {
        String trimmedCode = trim(code);
        String rawName = trim(name);
        String cleanName = stripDepartmentPrefix(rawName);
        String effectiveName = cleanName.isEmpty() ? rawName : cleanName;

        List<UUID> existing = findExistingByIdOrCode("org_department", id, trimmedCode);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }

        UUID effectiveId = id != null ? id : UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO org_department (id, code, name, raw_name, is_academic_faculty)
                        VALUES (:id, :code, :name, :rawName, true)
                        """)
                .param("id", effectiveId)
                .param("code", trimmedCode)
                .param("name", effectiveName)
                .param("rawName", rawName)
                .update();
        createdDepartmentIds.add(effectiveId);
        return effectiveId;
    }

    UUID ensureSpecialization(UUID id, String code, String name, UUID deptId, UUID parentId) {
        String trimmedCode = trim(code);
        String trimmedName = trim(name);

        List<UUID> existing = findExistingByIdOrCode("org_specialization", id, trimmedCode);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }

        UUID effectiveId = id != null ? id : UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO org_specialization (id, code, name, department_id, parent_id, is_active)
                        VALUES (:id, :code, :name, :deptId, :parentId, true)
                        """)
                .param("id", effectiveId)
                .param("code", trimmedCode)
                .param("name", trimmedName)
                .param("deptId", deptId, Types.OTHER)
                .param("parentId", parentId, Types.OTHER)
                .update();
        createdSpecializationIds.add(effectiveId);
        return effectiveId;
    }

    UUID ensureOrgClass(
            UUID id,
            String code,
            String name,
            String facultyName,
            short cohortYear,
            UUID deptId,
            UUID specId
    ) {
        String trimmedCode = trim(code);
        String trimmedName = trim(name);
        String trimmedFaculty = trim(facultyName);

        List<UUID> existing = findExistingByIdOrCode("org_class", id, trimmedCode);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }

        UUID effectiveId = id != null ? id : UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO org_class (
                            id, code, name, faculty_name, cohort_year, department_id, specialization_id
                        ) VALUES (
                            :id, :code, :name, :facultyName, :cohortYear, :deptId, :specId
                        )
                        """)
                .param("id", effectiveId)
                .param("code", trimmedCode)
                .param("name", trimmedName)
                .param("facultyName", trimmedFaculty)
                .param("cohortYear", cohortYear)
                .param("deptId", deptId, Types.OTHER)
                .param("specId", specId, Types.OTHER)
                .update();
        createdClassIds.add(effectiveId);
        return effectiveId;
    }

    void trackStudentCode(String studentCode) {
        if (studentCode != null && !studentCode.isBlank()) {
            trackedStudentCodes.add(studentCode.trim());
        }
    }

    void trackStudentCodes(Collection<String> codes) {
        if (codes == null) {
            return;
        }
        for (String code : codes) {
            trackStudentCode(code);
        }
    }

    void trackClassId(UUID classId) {
        if (classId != null) {
            createdClassIds.add(classId);
        }
    }

    void trackDepartmentId(UUID departmentId) {
        if (departmentId != null) {
            createdDepartmentIds.add(departmentId);
        }
    }

    void trackSpecializationId(UUID specializationId) {
        if (specializationId != null) {
            createdSpecializationIds.add(specializationId);
        }
    }

    void trackIntakeProgramId(UUID intakeProgramId) {
        if (intakeProgramId != null) {
            createdIntakeProgramIds.add(intakeProgramId);
        }
    }

    void deleteClassesBySampleIds() {
        List<CSVRecord> records = parseSampleCsv("class-valid-sample.csv");
        if (records.isEmpty()) {
            return;
        }
        List<UUID> sampleIds = new ArrayList<>();
        List<String> sampleCodes = new ArrayList<>();
        for (CSVRecord record : records) {
            sampleIds.add(UUID.fromString(trim(record.get("ClassId"))));
            sampleCodes.add(trim(record.get("ClassCode")));
        }

        List<UUID> matchingClassIds = jdbcClient.sql("""
                        SELECT id FROM org_class
                        WHERE id IN (:ids) OR code IN (:codes)
                        """)
                .param("ids", sampleIds)
                .param("codes", sampleCodes)
                .query(UUID.class)
                .list();
        if (matchingClassIds.isEmpty()) {
            return;
        }

        List<UUID> userIdsToDelete = findNonSeedUserIdsByClassIds(matchingClassIds);
        deleteNonSeedUsers(userIdsToDelete);

        jdbcClient.sql("DELETE FROM org_class WHERE id IN (:classIds)")
                .param("classIds", matchingClassIds)
                .update();
        matchingClassIds.forEach(createdClassIds::remove);
    }

    void cleanup() {
        Set<UUID> userIdsToDelete = new LinkedHashSet<>();
        if (!trackedStudentCodes.isEmpty()) {
            userIdsToDelete.addAll(jdbcClient.sql("""
                            SELECT id FROM app_user
                            WHERE (student_code IN (:codes) OR login_id IN (:codes))
                              AND login_id NOT IN (:protectedLoginIds)
                            """)
                    .param("codes", trackedStudentCodes)
                    .param("protectedLoginIds", PROTECTED_LOGIN_IDS)
                    .query(UUID.class)
                    .list());
        }
        if (!createdClassIds.isEmpty()) {
            userIdsToDelete.addAll(findNonSeedUserIdsByClassIds(createdClassIds));
        }
        if (!createdDepartmentIds.isEmpty()) {
            userIdsToDelete.addAll(jdbcClient.sql("""
                            SELECT id FROM app_user
                            WHERE unit_id IN (:deptIds)
                              AND login_id NOT IN (:protectedLoginIds)
                            """)
                    .param("deptIds", createdDepartmentIds)
                    .param("protectedLoginIds", PROTECTED_LOGIN_IDS)
                    .query(UUID.class)
                    .list());
        }

        deleteNonSeedUsers(userIdsToDelete);

        if (!createdClassIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM org_class WHERE id IN (:ids)")
                    .param("ids", createdClassIds)
                    .update();
        }
        if (!createdIntakeProgramIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM intake_program WHERE id IN (:ids)")
                    .param("ids", createdIntakeProgramIds)
                    .update();
        }
        if (!createdSpecializationIds.isEmpty()) {
            deleteHierarchyLeavesFirst("org_specialization", createdSpecializationIds);
        }
        if (!createdDepartmentIds.isEmpty()) {
            deleteHierarchyLeavesFirst("org_department", createdDepartmentIds);
        }

        createdClassIds.clear();
        createdIntakeProgramIds.clear();
        createdSpecializationIds.clear();
        createdDepartmentIds.clear();
    }

    private void seedDepartmentPass(List<CSVRecord> records, boolean withParent) {
        for (CSVRecord record : records) {
            String parentCode = trimToNull(record.get("Parent"));
            UUID parentId = parseOptionalUuid(record.get("ParentID"));
            boolean hasParent = parentId != null || parentCode != null;
            if (hasParent != withParent) {
                continue;
            }

            UUID id = parseOptionalUuid(record.get("DepartmentId"));
            if (id == null) {
                id = UUID.randomUUID();
            }
            String code = trim(record.get("DepartmentCode"));
            if (existsByIdOrCode("org_department", id, code)) {
                continue;
            }

            String rawName = trim(record.get("DepartmentName"));
            String cleanName = stripDepartmentPrefix(rawName);
            UUID resolvedParentId = parentId != null ? parentId : findDepartmentIdByCode(parentCode);

            jdbcClient.sql("""
                            INSERT INTO org_department (
                                id, code, name, raw_name, parent_id, is_academic_faculty
                            ) VALUES (
                                :id, :code, :name, :rawName, :parentId, true
                            )
                            """)
                    .param("id", id)
                    .param("code", code)
                    .param("name", cleanName.isEmpty() ? rawName : cleanName)
                    .param("rawName", rawName)
                    .param("parentId", resolvedParentId, Types.OTHER)
                    .update();
            createdDepartmentIds.add(id);
        }
    }

    private void seedSpecializationPass(List<CSVRecord> records, boolean withParent) {
        for (CSVRecord record : records) {
            UUID parentId = parseOptionalUuid(record.get("ParentSpecializationId"));
            if ((parentId != null) != withParent) {
                continue;
            }

            UUID id = parseOptionalUuid(record.get("SpecializationId"));
            if (id == null) {
                id = UUID.randomUUID();
            }
            String code = trim(record.get("SpecializationCode"));
            if (existsByIdOrCode("org_specialization", id, code)) {
                continue;
            }

            String name = trim(record.get("SpecializationName"));
            String abbreviation = trimToNull(record.get("Abbreviation"));
            String englishName = trimToNull(record.get("EnglishName"));
            boolean isActive = parseBooleanOrDefault(record.get("IsActive"), true);
            UUID deptId = resolveDepartmentId(
                    parseOptionalUuid(record.get("DepartmentId")),
                    trimToNull(record.get("DepartmentCode"))
            );

            jdbcClient.sql("""
                            INSERT INTO org_specialization (
                                id, code, name, abbreviation, english_name,
                                department_id, parent_id, is_active
                            ) VALUES (
                                :id, :code, :name, :abbreviation, :englishName,
                                :deptId, :parentId, :isActive
                            )
                            """)
                    .param("id", id)
                    .param("code", code)
                    .param("name", name)
                    .param("abbreviation", abbreviation, Types.VARCHAR)
                    .param("englishName", englishName, Types.VARCHAR)
                    .param("deptId", deptId, Types.OTHER)
                    .param("parentId", parentId, Types.OTHER)
                    .param("isActive", isActive)
                    .update();
            createdSpecializationIds.add(id);
        }
    }

    private void seedClassesInternal(boolean linkOrgCatalogs) {
        List<CSVRecord> records = parseSampleCsv("class-valid-sample.csv");
        for (CSVRecord record : records) {
            UUID id = UUID.fromString(trim(record.get("ClassId")));
            String code = trim(record.get("ClassCode"));
            if (existsByIdOrCode("org_class", id, code)) {
                continue;
            }

            String name = trim(record.get("ClassStudentName"));
            String facultyName = trim(record.get("FacultyName"));
            short cohortYear = (short) (COHORT_BASE_YEAR + Short.parseShort(trim(record.get("IntakeNo"))));
            UUID deptId = linkOrgCatalogs
                    ? resolveDepartmentId(
                            parseOptionalUuid(record.get("DepartmentId")),
                            trimToNull(record.get("DepartmentCode")))
                    : null;
            UUID specId = linkOrgCatalogs
                    ? resolveSpecializationId(
                            parseOptionalUuid(record.get("SpecializationId")),
                            trimToNull(record.get("SpecializationCode")))
                    : null;

            jdbcClient.sql("""
                            INSERT INTO org_class (
                                id, code, name, faculty_name, cohort_year, department_id, specialization_id
                            ) VALUES (
                                :id, :code, :name, :facultyName, :cohortYear, :deptId, :specId
                            )
                            """)
                    .param("id", id)
                    .param("code", code)
                    .param("name", name)
                    .param("facultyName", facultyName)
                    .param("cohortYear", cohortYear)
                    .param("deptId", deptId, Types.OTHER)
                    .param("specId", specId, Types.OTHER)
                    .update();
            createdClassIds.add(id);
        }
    }

    private List<CSVRecord> parseSampleCsv(String fileName) {
        Path path = samplePath(fileName);
        if (!Files.exists(path)) {
            throw new IllegalStateException("Sample CSV file does not exist: " + path);
        }
        try {
            String content = Files.readString(path, StandardCharsets.UTF_8);
            if (!content.isEmpty() && content.charAt(0) == '\uFEFF') {
                content = content.substring(1);
            }
            CSVFormat format = CSVFormat.DEFAULT.builder()
                    .setHeader()
                    .setSkipHeaderRecord(true)
                    .setIgnoreEmptyLines(true)
                    .setTrim(false)
                    .get();
            try (CSVParser parser = format.parse(new StringReader(content))) {
                return parser.getRecords();
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to parse sample CSV file: " + path, ex);
        }
    }

    private List<UUID> findNonSeedUserIdsByClassIds(Collection<UUID> classIds) {
        if (classIds == null || classIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql("""
                        SELECT id FROM app_user
                        WHERE class_id IN (:classIds)
                          AND login_id NOT IN (:protectedLoginIds)
                        """)
                .param("classIds", classIds)
                .param("protectedLoginIds", PROTECTED_LOGIN_IDS)
                .query(UUID.class)
                .list();
    }

    private void deleteNonSeedUsers(Collection<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        List<UUID> distinctUserIds = userIds.stream().distinct().toList();
        jdbcClient.sql("DELETE FROM student_profile WHERE user_id IN (:ids)")
                .param("ids", distinctUserIds)
                .update();
        jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (:ids)")
                .param("ids", distinctUserIds)
                .update();
        jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:ids)")
                .param("ids", distinctUserIds)
                .update();
        jdbcClient.sql("DELETE FROM credential_tokens WHERE user_id IN (:ids)")
                .param("ids", distinctUserIds)
                .update();
        jdbcClient.sql("DELETE FROM app_user WHERE id IN (:ids)")
                .param("ids", distinctUserIds)
                .update();
    }

    private void deleteHierarchyLeavesFirst(String tableName, Collection<UUID> ids) {
        String sql = """
                DELETE FROM %s t
                WHERE t.id IN (:ids)
                  AND NOT EXISTS (
                      SELECT 1 FROM %s c WHERE c.parent_id = t.id
                  )
                """.formatted(tableName, tableName);
        int deleted;
        do {
            deleted = jdbcClient.sql(sql)
                    .param("ids", ids)
                    .update();
        } while (deleted > 0);
    }

    private boolean existsByIdOrCode(String tableName, UUID id, String code) {
        return !findExistingByIdOrCode(tableName, id, code).isEmpty();
    }

    private List<UUID> findExistingByIdOrCode(String tableName, UUID id, String code) {
        if (id != null) {
            return jdbcClient.sql("SELECT id FROM " + tableName + " WHERE id = :id OR code = :code")
                    .param("id", id)
                    .param("code", code)
                    .query(UUID.class)
                    .list();
        }
        return jdbcClient.sql("SELECT id FROM " + tableName + " WHERE code = :code")
                .param("code", code)
                .query(UUID.class)
                .list();
    }

    private List<UUID> findExistingIntakeProgram(short intakeNo, UUID specializationId, String code) {
        if (specializationId != null) {
            return jdbcClient.sql("""
                            SELECT id FROM intake_program
                            WHERE (intake_no = :intakeNo AND specialization_id = :specId)
                               OR code = :code
                            """)
                    .param("intakeNo", intakeNo)
                    .param("specId", specializationId)
                    .param("code", code)
                    .query(UUID.class)
                    .list();
        }
        return jdbcClient.sql("""
                        SELECT id FROM intake_program
                        WHERE (intake_no = :intakeNo AND specialization_id IS NULL)
                           OR code = :code
                        """)
                .param("intakeNo", intakeNo)
                .param("code", code)
                .query(UUID.class)
                .list();
    }

    private UUID resolveDepartmentId(UUID candidateId, String code) {
        if (candidateId != null) {
            List<UUID> byId = jdbcClient.sql("SELECT id FROM org_department WHERE id = :id")
                    .param("id", candidateId)
                    .query(UUID.class)
                    .list();
            if (!byId.isEmpty()) {
                return byId.getFirst();
            }
        }
        UUID byCode = findDepartmentIdByCode(code);
        return byCode != null ? byCode : candidateId;
    }

    private UUID findDepartmentIdByCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        List<UUID> ids = jdbcClient.sql("SELECT id FROM org_department WHERE code = :code")
                .param("code", code.trim())
                .query(UUID.class)
                .list();
        return ids.isEmpty() ? null : ids.getFirst();
    }

    private UUID resolveSpecializationId(UUID candidateId, String code) {
        UUID existing = findExistingSpecializationId(candidateId, code);
        return existing != null ? existing : candidateId;
    }

    private UUID findExistingSpecializationId(UUID candidateId, String code) {
        if (candidateId != null) {
            List<UUID> byId = jdbcClient.sql("SELECT id FROM org_specialization WHERE id = :id")
                    .param("id", candidateId)
                    .query(UUID.class)
                    .list();
            if (!byId.isEmpty()) {
                return byId.getFirst();
            }
        }
        if (code != null && !code.isBlank()) {
            List<UUID> byCode = jdbcClient.sql("SELECT id FROM org_specialization WHERE code = :code")
                    .param("code", code.trim())
                    .query(UUID.class)
                    .list();
            if (!byCode.isEmpty()) {
                return byCode.getFirst();
            }
        }
        return null;
    }

    private static String stripDepartmentPrefix(String value) {
        return DEPT_PREFIX_PATTERN.matcher(value).replaceFirst("").trim();
    }

    private static UUID parseOptionalUuid(String value) {
        String trimmed = trimToNull(value);
        return trimmed != null ? UUID.fromString(trimmed) : null;
    }

    private static boolean parseBooleanOrDefault(String value, boolean defaultValue) {
        String trimmed = trimToNull(value);
        return trimmed != null ? Boolean.parseBoolean(trimmed) : defaultValue;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String trimToNull(String value) {
        String trimmed = trim(value);
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String defaultIfBlank(String value, String defaultValue) {
        String trimmed = trimToNull(value);
        return trimmed != null ? trimmed : defaultValue;
    }
}
