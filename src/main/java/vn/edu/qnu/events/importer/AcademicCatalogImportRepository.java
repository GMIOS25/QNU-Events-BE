package vn.edu.qnu.events.importer;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.ClassRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.DeptRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.IntakeProgramRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.SpecRef;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Bulk JDBC repository for loading academic catalog reference snapshots and committing
 * validated {@code org_department}, {@code org_specialization}, {@code intake_program}, and {@code org_class} writes.
 */
@Repository
public class AcademicCatalogImportRepository {

    private static final int BATCH_SIZE = 200;

    private static final String SQL_LOAD_DEPARTMENTS = """
            SELECT id, code, name, raw_name, parent_id, is_academic_faculty
            FROM org_department
            ORDER BY code ASC, id ASC
            """;

    private static final String SQL_LOAD_SPECIALIZATIONS = """
            SELECT id, code, name, abbreviation, english_name, department_id, parent_id, external_group_id, is_active
            FROM org_specialization
            ORDER BY code ASC, id ASC
            """;

    private static final String SQL_LOAD_INTAKE_PROGRAMS = """
            SELECT id, code, name, intake_no, start_year, program_level_code, training_mode_code,
                   department_id, specialization_id
            FROM intake_program
            ORDER BY code ASC, id ASC
            """;

    private static final String SQL_LOAD_CLASSES = """
            SELECT id, code, name, faculty_name, cohort_year, department_id, specialization_id
            FROM org_class
            ORDER BY code ASC, id ASC
            """;

    private static final String SQL_LOAD_SPECIALIZATION_IDS_IN_USE = """
            SELECT DISTINCT s.id
            FROM org_specialization s
            WHERE EXISTS (SELECT 1 FROM org_class c WHERE c.specialization_id = s.id)
               OR EXISTS (SELECT 1 FROM student_profile sp WHERE sp.specialization_code = s.code)
            """;

    private static final String SQL_LOAD_CLASS_IDS_IN_USE = """
            SELECT DISTINCT c.id
            FROM org_class c
            WHERE EXISTS (SELECT 1 FROM app_user u WHERE u.class_id = c.id)
               OR EXISTS (SELECT 1 FROM event_audience ea WHERE ea.class_id = c.id)
            """;

    private static final String SQL_INSERT_DEPARTMENT = """
            INSERT INTO org_department (id, code, name, raw_name, parent_id, is_academic_faculty, created_at)
            VALUES (?, ?, ?, ?, NULL, ?, ?)
            """;

    private static final String SQL_UPDATE_DEPARTMENT_PARENT = """
            UPDATE org_department
            SET parent_id = ?
            WHERE id = ?
            """;

    private static final String SQL_UPDATE_DEPARTMENT = """
            UPDATE org_department
            SET name = ?, raw_name = ?, parent_id = ?, is_academic_faculty = ?
            WHERE id = ?
            """;

    private static final String SQL_CASCADE_DEPARTMENT_FACULTY_NAME = """
            UPDATE org_class
            SET faculty_name = ?
            WHERE department_id = ?
            """;

    private static final String SQL_INSERT_SPECIALIZATION = """
            INSERT INTO org_specialization (
                id, code, name, abbreviation, english_name, department_id, parent_id, external_group_id, is_active, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, NULL, ?, ?, ?)
            """;

    private static final String SQL_UPDATE_SPECIALIZATION_PARENT = """
            UPDATE org_specialization
            SET parent_id = ?
            WHERE id = ?
            """;

    private static final String SQL_UPDATE_SPECIALIZATION = """
            UPDATE org_specialization
            SET name = ?, abbreviation = ?, english_name = ?, department_id = ?, parent_id = ?,
                external_group_id = ?, is_active = ?
            WHERE id = ?
            """;

    private static final String SQL_INSERT_INTAKE_PROGRAM = """
            INSERT INTO intake_program (
                id, code, name, intake_no, start_year, program_level_code, training_mode_code,
                department_id, specialization_id, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String SQL_UPDATE_INTAKE_PROGRAM = """
            UPDATE intake_program
            SET name = ?, intake_no = ?, start_year = ?, program_level_code = ?, training_mode_code = ?,
                department_id = ?, specialization_id = ?
            WHERE id = ?
            """;

    private static final String SQL_INSERT_CLASS = """
            INSERT INTO org_class (
                id, code, name, faculty_name, cohort_year, department_id, specialization_id, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String SQL_UPDATE_CLASS = """
            UPDATE org_class
            SET code = ?, name = ?, faculty_name = ?, cohort_year = ?, department_id = ?, specialization_id = ?
            WHERE id = ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public AcademicCatalogImportRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public AcademicCatalogReferenceData loadReferenceData() {
        Map<UUID, DeptRef> departmentsById = new LinkedHashMap<>();
        Map<String, DeptRef> departmentsByCode = new HashMap<>();
        Map<String, DeptRef> departmentsByNormalizedName = new HashMap<>();

        jdbcTemplate.query(SQL_LOAD_DEPARTMENTS, rs -> {
            DeptRef dept = new DeptRef(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("raw_name"),
                    rs.getObject("parent_id", UUID.class),
                    rs.getBoolean("is_academic_faculty")
            );
            departmentsById.put(dept.id(), dept);
            if (dept.code() != null) {
                departmentsByCode.put(dept.code(), dept);
            }
            String normName = CatalogImportSupport.normalizeLookupKey(
                    CatalogImportSupport.stripDepartmentPrefix(dept.name()));
            if (!normName.isEmpty()) {
                departmentsByNormalizedName.putIfAbsent(normName, dept);
            }
        });

        Map<UUID, SpecRef> specializationsById = new LinkedHashMap<>();
        Map<String, SpecRef> specializationsByCode = new HashMap<>();

        jdbcTemplate.query(SQL_LOAD_SPECIALIZATIONS, rs -> {
            SpecRef spec = new SpecRef(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("abbreviation"),
                    rs.getString("english_name"),
                    rs.getObject("department_id", UUID.class),
                    rs.getObject("parent_id", UUID.class),
                    rs.getObject("external_group_id", UUID.class),
                    rs.getBoolean("is_active")
            );
            specializationsById.put(spec.id(), spec);
            if (spec.code() != null) {
                specializationsByCode.put(spec.code(), spec);
            }
        });

        Map<UUID, IntakeProgramRef> intakeProgramsById = new LinkedHashMap<>();
        Map<String, IntakeProgramRef> intakeProgramsByCode = new HashMap<>();

        jdbcTemplate.query(SQL_LOAD_INTAKE_PROGRAMS, rs -> {
            IntakeProgramRef program = new IntakeProgramRef(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getShort("intake_no"),
                    rs.getShort("start_year"),
                    rs.getString("program_level_code"),
                    rs.getString("training_mode_code"),
                    rs.getObject("department_id", UUID.class),
                    rs.getObject("specialization_id", UUID.class)
            );
            intakeProgramsById.put(program.id(), program);
            if (program.code() != null) {
                intakeProgramsByCode.put(program.code(), program);
            }
        });

        Map<UUID, ClassRef> classesById = new LinkedHashMap<>();
        Map<String, ClassRef> classesByNormalizedCode = new HashMap<>();
        Map<String, ClassRef> classesByNormalizedName = new HashMap<>();

        jdbcTemplate.query(SQL_LOAD_CLASSES, rs -> {
            ClassRef orgClass = new ClassRef(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("faculty_name"),
                    getNullableShort(rs, "cohort_year"),
                    rs.getObject("department_id", UUID.class),
                    rs.getObject("specialization_id", UUID.class)
            );
            classesById.put(orgClass.id(), orgClass);
            String normCode = CatalogImportSupport.normalizeLookupKey(orgClass.code());
            if (!normCode.isEmpty()) {
                classesByNormalizedCode.putIfAbsent(normCode, orgClass);
            }
            String normName = CatalogImportSupport.normalizeLookupKey(orgClass.name());
            if (!normName.isEmpty()) {
                classesByNormalizedName.putIfAbsent(normName, orgClass);
            }
        });

        Set<UUID> specializationIdsInUse = new HashSet<>(
                jdbcTemplate.query(SQL_LOAD_SPECIALIZATION_IDS_IN_USE, (rs, rowNum) -> rs.getObject(1, UUID.class))
        );
        Set<UUID> classIdsInUse = new HashSet<>(
                jdbcTemplate.query(SQL_LOAD_CLASS_IDS_IN_USE, (rs, rowNum) -> rs.getObject(1, UUID.class))
        );

        return new AcademicCatalogReferenceData(
                departmentsById,
                departmentsByCode,
                departmentsByNormalizedName,
                specializationsById,
                specializationsByCode,
                intakeProgramsById,
                intakeProgramsByCode,
                classesById,
                classesByNormalizedCode,
                classesByNormalizedName,
                specializationIdsInUse,
                classIdsInUse
        );
    }

    /**
     * 2-phase write for {@code org_department}: inserts new rows with {@code parent_id = NULL} first,
     * then links {@code parent_id}, updates existing rows, and cascades renamed department names to {@code org_class.faculty_name}.
     */
    public void persistDepartments(List<ValidatedDepartmentRow> rows, Instant now) {
        List<ValidatedDepartmentRow> creates = rows.stream()
                .filter(r -> r.action() == ValidatedDepartmentRow.RowAction.CREATE)
                .toList();
        List<ValidatedDepartmentRow> updates = rows.stream()
                .filter(r -> r.action() == ValidatedDepartmentRow.RowAction.UPDATE)
                .toList();

        Timestamp ts = Timestamp.from(now);
        if (!creates.isEmpty()) {
            jdbcTemplate.batchUpdate(SQL_INSERT_DEPARTMENT, creates, BATCH_SIZE, (ps, row) -> {
                ps.setObject(1, row.id());
                ps.setString(2, row.code());
                ps.setString(3, row.name());
                setNullableString(ps, 4, row.rawName());
                ps.setBoolean(5, row.isAcademicFaculty());
                ps.setTimestamp(6, ts);
            });
            List<ValidatedDepartmentRow> createsWithParent = creates.stream()
                    .filter(r -> r.parentId() != null)
                    .toList();
            if (!createsWithParent.isEmpty()) {
                jdbcTemplate.batchUpdate(SQL_UPDATE_DEPARTMENT_PARENT, createsWithParent, BATCH_SIZE, (ps, row) -> {
                    ps.setObject(1, row.parentId());
                    ps.setObject(2, row.id());
                });
            }
        }

        if (!updates.isEmpty()) {
            jdbcTemplate.batchUpdate(SQL_UPDATE_DEPARTMENT, updates, BATCH_SIZE, (ps, row) -> {
                ps.setString(1, row.name());
                setNullableString(ps, 2, row.rawName());
                setNullableUuid(ps, 3, row.parentId());
                ps.setBoolean(4, row.isAcademicFaculty());
                ps.setObject(5, row.id());
            });
            List<ValidatedDepartmentRow> renames = updates.stream()
                    .filter(ValidatedDepartmentRow::nameChanged)
                    .toList();
            if (!renames.isEmpty()) {
                jdbcTemplate.batchUpdate(SQL_CASCADE_DEPARTMENT_FACULTY_NAME, renames, BATCH_SIZE, (ps, row) -> {
                    ps.setString(1, row.name());
                    ps.setObject(2, row.id());
                });
            }
        }
    }

    /**
     * 2-phase write for {@code org_specialization}: inserts new rows with {@code parent_id = NULL} first,
     * then links {@code parent_id} and applies updates.
     */
    public void persistSpecializations(List<ValidatedSpecializationRow> rows, Instant now) {
        List<ValidatedSpecializationRow> creates = rows.stream()
                .filter(r -> r.action() == ValidatedSpecializationRow.RowAction.CREATE)
                .toList();
        List<ValidatedSpecializationRow> updates = rows.stream()
                .filter(r -> r.action() == ValidatedSpecializationRow.RowAction.UPDATE)
                .toList();

        Timestamp ts = Timestamp.from(now);
        if (!creates.isEmpty()) {
            jdbcTemplate.batchUpdate(SQL_INSERT_SPECIALIZATION, creates, BATCH_SIZE, (ps, row) -> {
                ps.setObject(1, row.id());
                ps.setString(2, row.code());
                ps.setString(3, row.name());
                setNullableString(ps, 4, row.abbreviation());
                setNullableString(ps, 5, row.englishName());
                setNullableUuid(ps, 6, row.departmentId());
                setNullableUuid(ps, 7, row.externalGroupId());
                ps.setBoolean(8, row.isActive());
                ps.setTimestamp(9, ts);
            });
            List<ValidatedSpecializationRow> createsWithParent = creates.stream()
                    .filter(r -> r.parentId() != null)
                    .toList();
            if (!createsWithParent.isEmpty()) {
                jdbcTemplate.batchUpdate(SQL_UPDATE_SPECIALIZATION_PARENT, createsWithParent, BATCH_SIZE, (ps, row) -> {
                    ps.setObject(1, row.parentId());
                    ps.setObject(2, row.id());
                });
            }
        }

        if (!updates.isEmpty()) {
            jdbcTemplate.batchUpdate(SQL_UPDATE_SPECIALIZATION, updates, BATCH_SIZE, (ps, row) -> {
                ps.setString(1, row.name());
                setNullableString(ps, 2, row.abbreviation());
                setNullableString(ps, 3, row.englishName());
                setNullableUuid(ps, 4, row.departmentId());
                setNullableUuid(ps, 5, row.parentId());
                setNullableUuid(ps, 6, row.externalGroupId());
                ps.setBoolean(7, row.isActive());
                ps.setObject(8, row.id());
            });
        }
    }

    public void persistIntakePrograms(List<ValidatedIntakeProgramRow> rows, Instant now) {
        List<ValidatedIntakeProgramRow> creates = rows.stream()
                .filter(r -> r.action() == ValidatedIntakeProgramRow.RowAction.CREATE)
                .toList();
        List<ValidatedIntakeProgramRow> updates = rows.stream()
                .filter(r -> r.action() == ValidatedIntakeProgramRow.RowAction.UPDATE)
                .toList();

        Timestamp ts = Timestamp.from(now);
        if (!creates.isEmpty()) {
            jdbcTemplate.batchUpdate(SQL_INSERT_INTAKE_PROGRAM, creates, BATCH_SIZE, (ps, row) -> {
                ps.setObject(1, row.id());
                ps.setString(2, row.code());
                ps.setString(3, row.name());
                ps.setShort(4, row.intakeNo());
                ps.setShort(5, row.startYear());
                ps.setString(6, row.programLevelCode());
                ps.setString(7, row.trainingModeCode());
                setNullableUuid(ps, 8, row.departmentId());
                setNullableUuid(ps, 9, row.specializationId());
                ps.setTimestamp(10, ts);
            });
        }

        if (!updates.isEmpty()) {
            jdbcTemplate.batchUpdate(SQL_UPDATE_INTAKE_PROGRAM, updates, BATCH_SIZE, (ps, row) -> {
                ps.setString(1, row.name());
                ps.setShort(2, row.intakeNo());
                ps.setShort(3, row.startYear());
                ps.setString(4, row.programLevelCode());
                ps.setString(5, row.trainingModeCode());
                setNullableUuid(ps, 6, row.departmentId());
                setNullableUuid(ps, 7, row.specializationId());
                ps.setObject(8, row.id());
            });
        }
    }

    public void persistClasses(List<ValidatedClassRow> rows, Instant now) {
        List<ValidatedClassRow> creates = rows.stream()
                .filter(r -> r.action() == ValidatedClassRow.RowAction.CREATE)
                .toList();
        List<ValidatedClassRow> updates = rows.stream()
                .filter(r -> r.action() == ValidatedClassRow.RowAction.UPDATE)
                .toList();

        Timestamp ts = Timestamp.from(now);
        if (!creates.isEmpty()) {
            jdbcTemplate.batchUpdate(SQL_INSERT_CLASS, creates, BATCH_SIZE, (ps, row) -> {
                ps.setObject(1, row.id());
                ps.setString(2, row.code());
                ps.setString(3, row.name());
                ps.setString(4, row.facultyName());
                ps.setShort(5, row.cohortYear());
                setNullableUuid(ps, 6, row.departmentId());
                setNullableUuid(ps, 7, row.specializationId());
                ps.setTimestamp(8, ts);
            });
        }

        if (!updates.isEmpty()) {
            jdbcTemplate.batchUpdate(SQL_UPDATE_CLASS, updates, BATCH_SIZE, (ps, row) -> {
                ps.setString(1, row.code());
                ps.setString(2, row.name());
                ps.setString(3, row.facultyName());
                ps.setShort(4, row.cohortYear());
                setNullableUuid(ps, 5, row.departmentId());
                setNullableUuid(ps, 6, row.specializationId());
                ps.setObject(7, row.id());
            });
        }
    }

    private static Short getNullableShort(ResultSet rs, String column) throws SQLException {
        Number value = (Number) rs.getObject(column);
        return value != null ? value.shortValue() : null;
    }

    private static void setNullableString(PreparedStatement ps, int index, String value) throws SQLException {
        if (value != null) {
            ps.setString(index, value);
        } else {
            ps.setNull(index, Types.VARCHAR);
        }
    }

    private static void setNullableUuid(PreparedStatement ps, int index, UUID value) throws SQLException {
        if (value != null) {
            ps.setObject(index, value);
        } else {
            ps.setNull(index, Types.OTHER);
        }
    }
}
