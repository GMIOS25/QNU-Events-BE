package vn.edu.qnu.events.importer;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.edu.qnu.events.importer.ImportReferenceData.ClassRef;
import vn.edu.qnu.events.importer.ImportReferenceData.ExistingLoginRef;
import vn.edu.qnu.events.importer.ImportReferenceData.ExistingStudentRef;
import vn.edu.qnu.events.importer.ImportReferenceData.IntakeProgramKey;
import vn.edu.qnu.events.importer.ImportReferenceData.SpecRef;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Bulk JDBC repository for loading reference catalogs/existing students and
 * committing validated student import writes without JPA N+1 overhead.
 */
@Repository
public class StudentImportRepository {

    private static final int LOOKUP_CHUNK_SIZE = 1_000;

    private static final String SQL_LOAD_CLASSES = """
            SELECT c.id, c.code, c.name, c.faculty_name, c.cohort_year,
                   c.department_id, d.code AS department_code, d.name AS department_name,
                   c.specialization_id, s.code AS specialization_code, ps.code AS parent_specialization_code
            FROM org_class c
            LEFT JOIN org_department d ON d.id = c.department_id
            LEFT JOIN org_specialization s ON s.id = c.specialization_id
            LEFT JOIN org_specialization ps ON ps.id = s.parent_id
            ORDER BY c.code ASC, c.id ASC
            """;

    private static final String SQL_LOAD_SPECIALIZATIONS = """
            SELECT s.id, s.code, s.parent_id, ps.code AS parent_code
            FROM org_specialization s
            LEFT JOIN org_specialization ps ON ps.id = s.parent_id
            """;

    private static final String SQL_LOAD_INTAKE_PROGRAMS = """
            SELECT DISTINCT intake_no, specialization_id
            FROM intake_program
            WHERE specialization_id IS NOT NULL
            """;

    private static final String SQL_LOAD_EXISTING_BY_CODES = """
            SELECT u.id, u.login_id, u.student_code, u.full_name, u.class_id, u.status, u.email,
                   (u.google_sub IS NOT NULL) AS has_google_sub,
                   (sp.user_id IS NOT NULL) AS has_profile_row,
                   sp.personal_email, sp.birth_date, sp.gender, sp.id_card,
                   sp.study_status_code, sp.intake_no, sp.specialization_code, sp.department_code
            FROM app_user u
            LEFT JOIN student_profile sp ON sp.user_id = u.id
            WHERE u.student_code IN (:codes)
            UNION
            SELECT u.id, u.login_id, u.student_code, u.full_name, u.class_id, u.status, u.email,
                   (u.google_sub IS NOT NULL) AS has_google_sub,
                   (sp.user_id IS NOT NULL) AS has_profile_row,
                   sp.personal_email, sp.birth_date, sp.gender, sp.id_card,
                   sp.study_status_code, sp.intake_no, sp.specialization_code, sp.department_code
            FROM app_user u
            LEFT JOIN student_profile sp ON sp.user_id = u.id
            WHERE u.login_id IN (:codes)
            """;

    private static final String SQL_LOAD_EXISTING_BY_EMAILS = """
            SELECT u.id, LOWER(u.email) AS lower_email
            FROM app_user u
            WHERE u.email IS NOT NULL AND LOWER(u.email) IN (:emails)
            """;

    private static final String SQL_INSERT_APP_USER = """
            INSERT INTO app_user (
                id, login_id, password_hash, full_name, student_code,
                class_id, status, email, must_change_password, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, true, ?, ?)
            """;

    private static final String SQL_INSERT_STUDENT_ROLE = """
            INSERT INTO user_role (user_id, role)
            VALUES (?, 'STUDENT')
            ON CONFLICT (user_id, role) DO NOTHING
            """;

    private static final String SQL_UPSERT_STUDENT_PROFILE = """
            INSERT INTO student_profile (
                user_id, personal_email, birth_date, gender, id_card,
                study_status_code, intake_no, specialization_code, department_code, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (user_id) DO UPDATE SET
                personal_email = EXCLUDED.personal_email,
                birth_date = EXCLUDED.birth_date,
                gender = EXCLUDED.gender,
                id_card = EXCLUDED.id_card,
                study_status_code = EXCLUDED.study_status_code,
                intake_no = EXCLUDED.intake_no,
                specialization_code = EXCLUDED.specialization_code,
                department_code = EXCLUDED.department_code,
                updated_at = EXCLUDED.updated_at
            """;

    private static final String SQL_UPDATE_APP_USER = """
            UPDATE app_user
            SET full_name = ?,
                class_id = ?,
                email = ?,
                status = CASE WHEN ? THEN 'LOCKED' ELSE status END,
                auth_version = CASE WHEN ? THEN auth_version + 1 ELSE auth_version END,
                updated_at = ?
            WHERE id = ?
            """;

    private static final String SQL_REVOKE_USER_SESSIONS = """
            UPDATE auth_session
            SET revoked_at = ?, refresh_token_hash = NULL
            WHERE user_id = ? AND revoked_at IS NULL
            """;

    public record NewStudentInsert(UUID userId, ValidatedStudentRow row, String passwordHash) {}

    private final NamedParameterJdbcTemplate namedJdbc;
    private final JdbcTemplate jdbcTemplate;

    public StudentImportRepository(NamedParameterJdbcTemplate namedJdbc, JdbcTemplate jdbcTemplate) {
        this.namedJdbc = namedJdbc;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Loads organization catalogs and matching existing user/profile records in bulk.
     */
    public ImportReferenceData loadReferenceData(
            Set<String> candidateStudentCodes,
            Set<String> candidateLowerEmails
    ) {
        Map<UUID, ClassRef> classesById = new LinkedHashMap<>();
        Map<String, ClassRef> classesByNormalizedCode = new HashMap<>();
        Map<String, ClassRef> classesByNormalizedName = new HashMap<>();

        jdbcTemplate.query(SQL_LOAD_CLASSES, rs -> {
            ClassRef classRef = new ClassRef(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("faculty_name"),
                    getNullableShort(rs, "cohort_year"),
                    rs.getObject("department_id", UUID.class),
                    rs.getString("department_code"),
                    rs.getString("department_name"),
                    rs.getObject("specialization_id", UUID.class),
                    rs.getString("specialization_code"),
                    rs.getString("parent_specialization_code")
            );
            classesById.put(classRef.id(), classRef);
            String normCode = ImportReferenceData.normalizeLookupKey(classRef.code());
            if (!normCode.isEmpty()) {
                classesByNormalizedCode.putIfAbsent(normCode, classRef);
            }
            String normName = ImportReferenceData.normalizeLookupKey(classRef.name());
            if (!normName.isEmpty()) {
                classesByNormalizedName.putIfAbsent(normName, classRef);
            }
        });

        Map<UUID, SpecRef> specializationsById = new HashMap<>();
        jdbcTemplate.query(SQL_LOAD_SPECIALIZATIONS, rs -> {
            SpecRef specRef = new SpecRef(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    rs.getObject("parent_id", UUID.class),
                    rs.getString("parent_code")
            );
            specializationsById.put(specRef.id(), specRef);
        });

        Set<IntakeProgramKey> intakeProgramKeys = new HashSet<>();
        jdbcTemplate.query(SQL_LOAD_INTAKE_PROGRAMS, rs -> {
            Short intakeNo = getNullableShort(rs, "intake_no");
            UUID specializationId = rs.getObject("specialization_id", UUID.class);
            if (intakeNo != null && specializationId != null) {
                intakeProgramKeys.add(new IntakeProgramKey(intakeNo, specializationId));
            }
        });

        Map<String, ExistingStudentRef> existingByStudentCode = new HashMap<>();
        Map<String, ExistingLoginRef> existingByLoginId = new HashMap<>();
        Map<String, UUID> userIdByLowerEmail = new HashMap<>();

        for (List<String> chunk : chunkNonBlank(candidateStudentCodes, false)) {
            namedJdbc.query(
                    SQL_LOAD_EXISTING_BY_CODES,
                    new MapSqlParameterSource("codes", chunk),
                    rs -> {
                        UUID userId = rs.getObject("id", UUID.class);
                        String loginId = rs.getString("login_id");
                        String studentCode = rs.getString("student_code");
                        String email = rs.getString("email");

                        if (loginId != null) {
                            existingByLoginId.put(loginId, new ExistingLoginRef(userId, loginId, studentCode));
                        }
                        if (studentCode != null) {
                            ExistingStudentRef ref = new ExistingStudentRef(
                                    userId,
                                    loginId,
                                    studentCode,
                                    rs.getString("full_name"),
                                    rs.getObject("class_id", UUID.class),
                                    rs.getString("status"),
                                    email,
                                    rs.getBoolean("has_google_sub"),
                                    rs.getBoolean("has_profile_row"),
                                    rs.getString("personal_email"),
                                    rs.getObject("birth_date", LocalDate.class),
                                    rs.getString("gender"),
                                    rs.getString("id_card"),
                                    getNullableShort(rs, "study_status_code"),
                                    getNullableShort(rs, "intake_no"),
                                    rs.getString("specialization_code"),
                                    rs.getString("department_code")
                            );
                            existingByStudentCode.put(studentCode, ref);
                        }
                        if (email != null && !email.isBlank()) {
                            userIdByLowerEmail.put(email.toLowerCase(Locale.ROOT), userId);
                        }
                    }
            );
        }

        for (List<String> chunk : chunkNonBlank(candidateLowerEmails, true)) {
            namedJdbc.query(
                    SQL_LOAD_EXISTING_BY_EMAILS,
                    new MapSqlParameterSource("emails", chunk),
                    rs -> {
                        UUID userId = rs.getObject("id", UUID.class);
                        String lowerEmail = rs.getString("lower_email");
                        if (lowerEmail != null && userId != null) {
                            userIdByLowerEmail.put(lowerEmail, userId);
                        }
                    }
            );
        }

        return new ImportReferenceData(
                Map.copyOf(classesById),
                Map.copyOf(classesByNormalizedCode),
                Map.copyOf(classesByNormalizedName),
                Map.copyOf(specializationsById),
                Set.copyOf(intakeProgramKeys),
                Map.copyOf(existingByStudentCode),
                Map.copyOf(existingByLoginId),
                Map.copyOf(userIdByLowerEmail)
        );
    }

    /**
     * Inserts a new student account, STUDENT role, and student_profile row.
     */
    public UUID insertNewStudent(ValidatedStudentRow row, String passwordHash, Instant now) {
        UUID userId = UUID.randomUUID();
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(SQL_INSERT_APP_USER, ps -> bindInsertUser(ps, userId, row, passwordHash, ts));
        jdbcTemplate.update(SQL_INSERT_STUDENT_ROLE, ps -> ps.setObject(1, userId));
        jdbcTemplate.update(SQL_UPSERT_STUDENT_PROFILE, ps -> bindUpsertProfile(ps, userId, row, ts));
        return userId;
    }

    /**
     * Batch inserts new students within a single transaction chunk.
     */
    public void insertNewStudentsBatch(List<NewStudentInsert> inserts, Instant now) {
        if (inserts == null || inserts.isEmpty()) {
            return;
        }
        Timestamp ts = Timestamp.from(now);
        int batchSize = inserts.size();

        jdbcTemplate.batchUpdate(SQL_INSERT_APP_USER, inserts, batchSize,
                (ps, item) -> bindInsertUser(ps, item.userId(), item.row(), item.passwordHash(), ts));
        jdbcTemplate.batchUpdate(SQL_INSERT_STUDENT_ROLE, inserts, batchSize,
                (ps, item) -> ps.setObject(1, item.userId()));
        jdbcTemplate.batchUpdate(SQL_UPSERT_STUDENT_PROFILE, inserts, batchSize,
                (ps, item) -> bindUpsertProfile(ps, item.userId(), item.row(), ts));
    }

    /**
     * Updates an existing student while preserving credentials, extra roles, google_sub, and LOCKED status.
     */
    public void updateExistingStudent(ValidatedStudentRow row, Instant now) {
        Timestamp ts = Timestamp.from(now);
        UUID userId = row.existingUserId();
        jdbcTemplate.update(SQL_UPDATE_APP_USER, ps -> bindUpdateUser(ps, row, ts));
        if (row.classTransferred() || row.shouldLockActiveUser()) {
            jdbcTemplate.update(SQL_REVOKE_USER_SESSIONS, ps -> bindRevokeSessions(ps, userId, ts));
        }
        jdbcTemplate.update(SQL_INSERT_STUDENT_ROLE, ps -> ps.setObject(1, userId));
        jdbcTemplate.update(SQL_UPSERT_STUDENT_PROFILE, ps -> bindUpsertProfile(ps, userId, row, ts));
    }

    /**
     * Batch updates existing students within a single transaction chunk.
     */
    public void updateExistingStudentsBatch(List<ValidatedStudentRow> updates, Instant now) {
        if (updates == null || updates.isEmpty()) {
            return;
        }
        Timestamp ts = Timestamp.from(now);
        int batchSize = updates.size();

        jdbcTemplate.batchUpdate(SQL_UPDATE_APP_USER, updates, batchSize,
                (ps, row) -> bindUpdateUser(ps, row, ts));

        List<ValidatedStudentRow> sessionRevokeRows = updates.stream()
                .filter(row -> row.classTransferred() || row.shouldLockActiveUser())
                .toList();
        if (!sessionRevokeRows.isEmpty()) {
            jdbcTemplate.batchUpdate(SQL_REVOKE_USER_SESSIONS, sessionRevokeRows, sessionRevokeRows.size(),
                    (ps, row) -> bindRevokeSessions(ps, row.existingUserId(), ts));
        }

        jdbcTemplate.batchUpdate(SQL_INSERT_STUDENT_ROLE, updates, batchSize,
                (ps, row) -> ps.setObject(1, row.existingUserId()));
        jdbcTemplate.batchUpdate(SQL_UPSERT_STUDENT_PROFILE, updates, batchSize,
                (ps, row) -> bindUpsertProfile(ps, row.existingUserId(), row, ts));
    }

    private static void bindInsertUser(
            PreparedStatement ps,
            UUID userId,
            ValidatedStudentRow row,
            String passwordHash,
            Timestamp ts
    ) throws SQLException {
        ps.setObject(1, userId);
        ps.setString(2, row.studentCode());
        ps.setString(3, passwordHash);
        ps.setString(4, row.fullName());
        ps.setString(5, row.studentCode());
        ps.setObject(6, row.targetClassId());
        ps.setString(7, row.targetUserStatus());
        setNullableString(ps, 8, row.resolvedQnuEmail());
        ps.setTimestamp(9, ts);
        ps.setTimestamp(10, ts);
    }

    private static void bindUpdateUser(PreparedStatement ps, ValidatedStudentRow row, Timestamp ts) throws SQLException {
        ps.setString(1, row.fullName());
        ps.setObject(2, row.targetClassId());
        setNullableString(ps, 3, row.resolvedQnuEmail());
        ps.setBoolean(4, row.shouldLockActiveUser());
        ps.setBoolean(5, row.classTransferred() || row.shouldLockActiveUser());
        ps.setTimestamp(6, ts);
        ps.setObject(7, row.existingUserId());
    }

    private static void bindRevokeSessions(PreparedStatement ps, UUID userId, Timestamp ts) throws SQLException {
        ps.setTimestamp(1, ts);
        ps.setObject(2, userId);
    }

    private static void bindUpsertProfile(
            PreparedStatement ps,
            UUID userId,
            ValidatedStudentRow row,
            Timestamp ts
    ) throws SQLException {
        ps.setObject(1, userId);
        setNullableString(ps, 2, row.personalEmail());
        if (row.birthDate() != null) {
            ps.setObject(3, row.birthDate(), Types.DATE);
        } else {
            ps.setNull(3, Types.DATE);
        }
        setNullableString(ps, 4, row.gender());
        setNullableString(ps, 5, row.idCard());
        setNullableShort(ps, 6, row.studyStatusCode());
        setNullableShort(ps, 7, row.intakeNo());
        setNullableString(ps, 8, row.specializationCode());
        setNullableString(ps, 9, row.departmentCode());
        ps.setTimestamp(10, ts);
    }

    private static List<List<String>> chunkNonBlank(Set<String> values, boolean lowercase) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<String> distinct = values.stream()
                .filter(v -> v != null && !v.isBlank())
                .map(v -> lowercase ? v.trim().toLowerCase(Locale.ROOT) : v.trim())
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return List.of();
        }
        List<List<String>> chunks = new ArrayList<>();
        for (int i = 0; i < distinct.size(); i += LOOKUP_CHUNK_SIZE) {
            chunks.add(distinct.subList(i, Math.min(i + LOOKUP_CHUNK_SIZE, distinct.size())));
        }
        return chunks;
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

    private static void setNullableShort(PreparedStatement ps, int index, Short value) throws SQLException {
        if (value != null) {
            ps.setShort(index, value);
        } else {
            ps.setNull(index, Types.SMALLINT);
        }
    }
}
