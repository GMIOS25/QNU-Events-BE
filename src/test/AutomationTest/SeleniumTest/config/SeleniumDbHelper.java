package SeleniumTest.config;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Lightweight PostgreSQL JDBC helper for Selenium test fixture creation & V2-safe teardown.
 * Respects trg_audit_logs_immutable, audit_logs.actor_id FK, and never mutates DemoDataSeeder or qa_* seed accounts.
 */
public final class SeleniumDbHelper {

    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder(12);
    private static final Pattern SAFE_STORAGE_KEY = Pattern.compile("^[a-zA-Z0-9._-]+$");
    private static final Set<String> PROTECTED_LOGIN_IDS = Set.of(
            SeleniumConfig.OWNER_01,
            SeleniumConfig.OWNER_02,
            SeleniumConfig.STUDENT_01,
            SeleniumConfig.STUDENT_02,
            SeleniumConfig.STUDENT_03,
            SeleniumConfig.ADMIN_01,
            SeleniumConfig.CVHT_01,
            "bcs01"
    );

    private static volatile Boolean cachedAvailability;

    public record EvidenceFixture(UUID attendanceId, UUID evidenceId, String storageKey) {
    }

    public boolean isAvailable() {
        if (!SeleniumConfig.isDbEnabled()) {
            return false;
        }
        if (cachedAvailability != null) {
            return cachedAvailability;
        }
        try {
            DriverManager.setLoginTimeout(3);
            try (Connection ignored = openConnection()) {
                cachedAvailability = true;
            }
        } catch (SQLException ex) {
            cachedAvailability = false;
        }
        return cachedAvailability;
    }

    private Connection openConnection() throws SQLException {
        return DriverManager.getConnection(
                SeleniumConfig.dbUrl(),
                SeleniumConfig.dbUsername(),
                SeleniumConfig.dbPassword()
        );
    }

    public UUID createTemporaryUser(
            String loginId,
            String rawPassword,
            String fullName,
            String studentCode,
            UUID classId,
            String role,
            String status
    ) throws SQLException {
        List<String> roles = (role != null && !role.isBlank()) ? List.of(role) : List.of();
        return createTemporaryUser(loginId, rawPassword, fullName, studentCode, classId, roles, status);
    }

    public UUID createTemporaryUser(
            String loginId,
            String rawPassword,
            String fullName,
            String studentCode,
            UUID classId,
            List<String> roles,
            String status
    ) throws SQLException {
        UUID userId = UUID.randomUUID();
        String hash = BCRYPT.encode(rawPassword);
        try (Connection conn = openConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, class_id, status)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """)) {
                    ps.setObject(1, userId);
                    ps.setString(2, loginId);
                    ps.setString(3, hash);
                    ps.setString(4, fullName);
                    if (studentCode != null) {
                        ps.setString(5, studentCode);
                    } else {
                        ps.setNull(5, Types.VARCHAR);
                    }
                    if (classId != null) {
                        ps.setObject(6, classId);
                    } else {
                        ps.setNull(6, Types.OTHER);
                    }
                    ps.setString(7, status != null ? status : "ACTIVE");
                    ps.executeUpdate();
                }

                if (roles != null) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO user_role (user_id, role) VALUES (?, ?) ON CONFLICT DO NOTHING")) {
                        for (String role : roles) {
                            if (role != null && !role.isBlank()) {
                                ps.setObject(1, userId);
                                ps.setString(2, role);
                                ps.executeUpdate();
                            }
                        }
                    }
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        }
        return userId;
    }

    public Optional<UUID> findUserIdByLoginId(String loginId) throws SQLException {
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT id FROM app_user WHERE login_id = ?")) {
            ps.setString(1, loginId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of((UUID) rs.getObject(1));
                }
                return Optional.empty();
            }
        }
    }

    public Optional<UUID> findUserIdByStudentCode(String studentCode) throws SQLException {
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT id FROM app_user WHERE student_code = ?")) {
            ps.setString(1, studentCode);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of((UUID) rs.getObject(1));
                }
                return Optional.empty();
            }
        }
    }

    public UUID assignBcsClass(UUID userId, UUID classId, UUID assignedBy) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by)
                     VALUES (?, ?, ?, ?)
                     """)) {
            ps.setObject(1, id);
            ps.setObject(2, userId);
            ps.setObject(3, classId);
            ps.setObject(4, assignedBy);
            ps.executeUpdate();
        }
        return id;
    }

    public UUID assignAdvisorClass(UUID userId, UUID classId, UUID assignedBy) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by)
                     VALUES (?, ?, ?, ?)
                     """)) {
            ps.setObject(1, id);
            ps.setObject(2, userId);
            ps.setObject(3, classId);
            ps.setObject(4, assignedBy);
            ps.executeUpdate();
        }
        return id;
    }

    public void deleteClassAssignment(String type, UUID assignmentId) {
        if (assignmentId == null || !isAvailable()) {
            return;
        }
        String table = "ADVISOR".equalsIgnoreCase(type) ? "advisor_class_assignment" : "bcs_class_assignment";
        try (Connection conn = openConnection()) {
            execUpdate(conn, "DELETE FROM " + table + " WHERE id = ?", assignmentId);
        } catch (SQLException ignored) {
        }
    }

    public UUID insertRegistration(UUID eventId, UUID studentId, String status) throws SQLException {
        UUID regId = UUID.randomUUID();
        try (Connection conn = openConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO registrations (id, event_id, student_id, status)
                        VALUES (?, ?, ?, ?)
                        """)) {
                    ps.setObject(1, regId);
                    ps.setObject(2, eventId);
                    ps.setObject(3, studentId);
                    ps.setString(4, status);
                    ps.executeUpdate();
                }
                if ("REGISTERED".equals(status)) {
                    execUpdate(conn, "UPDATE events SET registered_count = registered_count + 1 WHERE id = ?", eventId);
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        }
        return regId;
    }

    public EvidenceFixture insertAttendanceAndEvidence(
            UUID eventId,
            UUID studentId,
            UUID submittedBy,
            boolean isProxy,
            String attendanceMethod,
            String attendanceStatus,
            UUID reviewedBy,
            String rejectionReason,
            String storageKey,
            String mimeType,
            int fileSizeBytes
    ) throws SQLException {
        UUID attendanceId = UUID.randomUUID();
        UUID evidenceId = UUID.randomUUID();
        Instant now = Instant.now();
        try (Connection conn = openConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """)) {
                    ps.setObject(1, attendanceId);
                    ps.setObject(2, eventId);
                    ps.setObject(3, studentId);
                    ps.setString(4, attendanceMethod);
                    ps.setString(5, attendanceStatus);
                    ps.setTimestamp(6, Timestamp.from(now));
                    ps.executeUpdate();
                }

                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO attendance_evidences (
                            id, attendance_id, event_id, student_id, submitted_by, is_proxy,
                            storage_key, mime_type, file_size_bytes, reviewed_by, reviewed_at, rejection_reason
                        )
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)) {
                    ps.setObject(1, evidenceId);
                    ps.setObject(2, attendanceId);
                    ps.setObject(3, eventId);
                    ps.setObject(4, studentId);
                    ps.setObject(5, submittedBy);
                    ps.setBoolean(6, isProxy);
                    ps.setString(7, storageKey);
                    ps.setString(8, mimeType);
                    ps.setInt(9, fileSizeBytes);
                    if (reviewedBy != null) {
                        ps.setObject(10, reviewedBy);
                        ps.setTimestamp(11, Timestamp.from(now));
                    } else {
                        ps.setNull(10, Types.OTHER);
                        ps.setNull(11, Types.TIMESTAMP_WITH_TIMEZONE);
                    }
                    if (rejectionReason != null) {
                        ps.setString(12, rejectionReason);
                    } else {
                        ps.setNull(12, Types.VARCHAR);
                    }
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        }
        return new EvidenceFixture(attendanceId, evidenceId, storageKey);
    }

    public String getRegistrationStatus(UUID eventId, UUID studentId) throws SQLException {
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT status FROM registrations
                     WHERE event_id = ? AND student_id = ?
                     ORDER BY created_at DESC LIMIT 1
                     """)) {
            ps.setObject(1, eventId);
            ps.setObject(2, studentId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public void updateEventRegistrationDeadline(UUID eventId, Instant deadline) throws SQLException {
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE events SET registration_deadline = ? WHERE id = ?")) {
            ps.setTimestamp(1, Timestamp.from(deadline));
            ps.setObject(2, eventId);
            ps.executeUpdate();
        }
    }

    public void setMustChangePassword(UUID userId, boolean mustChangePassword) throws SQLException {
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE app_user SET must_change_password = ? WHERE id = ?")) {
            ps.setBoolean(1, mustChangePassword);
            ps.setObject(2, userId);
            ps.executeUpdate();
        }
    }

    public void markEventNoShowProcessed(UUID eventId, Instant processedAt) throws SQLException {
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE events SET noshow_processed_at = ? WHERE id = ?")) {
            ps.setTimestamp(1, Timestamp.from(processedAt));
            ps.setObject(2, eventId);
            ps.executeUpdate();
        }
    }

    public UUID insertStudentRestriction(UUID studentId, UUID sourceEventId, Instant bannedUntil) throws SQLException {
        UUID restrictionId = UUID.randomUUID();
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until)
                     VALUES (?, ?, ?, ?)
                     """)) {
            ps.setObject(1, restrictionId);
            ps.setObject(2, studentId);
            ps.setObject(3, sourceEventId);
            ps.setTimestamp(4, Timestamp.from(bannedUntil));
            ps.executeUpdate();
        }
        return restrictionId;
    }

    public String getRestrictionStatus(UUID restrictionId) throws SQLException {
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT banned_until, paused_by_appeal_id, lifted_at
                     FROM student_restrictions
                     WHERE id = ?
                     """)) {
            ps.setObject(1, restrictionId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                if (rs.getTimestamp("lifted_at") != null) {
                    return "LIFTED";
                }
                if (rs.getObject("paused_by_appeal_id") != null) {
                    return "PAUSED";
                }
                Timestamp bannedUntil = rs.getTimestamp("banned_until");
                return bannedUntil != null && bannedUntil.toInstant().isAfter(Instant.now()) ? "ACTIVE" : "EXPIRED";
            }
        }
    }

    public void updateEventTimes(
            UUID eventId,
            Instant startAt,
            Instant endAt,
            Instant registrationDeadline,
            Instant attendanceOpenAt,
            Instant attendanceCloseAt
    ) throws SQLException {
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     UPDATE events
                     SET start_at = ?, end_at = ?, registration_deadline = ?,
                         attendance_open_at = ?, attendance_close_at = ?, evidence_deadline = NULL
                     WHERE id = ?
                     """)) {
            ps.setTimestamp(1, Timestamp.from(startAt));
            ps.setTimestamp(2, Timestamp.from(endAt));
            ps.setTimestamp(3, Timestamp.from(registrationDeadline));
            ps.setTimestamp(4, Timestamp.from(attendanceOpenAt));
            ps.setTimestamp(5, Timestamp.from(attendanceCloseAt));
            ps.setObject(6, eventId);
            ps.executeUpdate();
        }
    }

    public void deleteImportedDepartmentByCode(String deptCode) {
        if (deptCode == null || deptCode.isBlank() || !isAvailable()) {
            return;
        }
        try (Connection conn = openConnection()) {
            execUpdate(conn, "DELETE FROM org_department WHERE code = ?", deptCode);
        } catch (SQLException ignored) {
        }
    }

    public void deleteImportedStudentByStudentCode(String studentCode) {
        if (studentCode == null || studentCode.isBlank() || !isAvailable()) {
            return;
        }
        try {
            findUserIdByStudentCode(studentCode).ifPresent(this::deleteTemporaryUser);
        } catch (SQLException ignored) {
        }
    }

    public void deleteTemporaryUser(UUID userId) {
        if (userId == null || !isAvailable()) {
            return;
        }
        List<String> storageKeys = new ArrayList<>();
        try (Connection conn = openConnection()) {
            String loginId = querySingleString(conn, "SELECT login_id FROM app_user WHERE id = ?", userId);
            if (loginId == null || PROTECTED_LOGIN_IDS.contains(loginId) || loginId.startsWith("qa_")) {
                return;
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT storage_key FROM attendance_evidences WHERE student_id = ? OR submitted_by = ?")) {
                ps.setObject(1, userId);
                ps.setObject(2, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        storageKeys.add(rs.getString(1));
                    }
                }
            }

            conn.setAutoCommit(false);
            try {
                execUpdateTwo(conn, "DELETE FROM student_restrictions WHERE student_id = ? OR lifted_by = ?", userId, userId);
                execUpdateTwo(conn, "UPDATE appeals SET parent_appeal_id = NULL WHERE student_id = ? OR decided_by = ?", userId, userId);
                execUpdateTwo(conn, "DELETE FROM appeals WHERE student_id = ? OR decided_by = ?", userId, userId);
                execUpdateThree(conn, "DELETE FROM attendance_evidences WHERE student_id = ? OR submitted_by = ? OR reviewed_by = ?", userId, userId, userId);
                execUpdate(conn, "DELETE FROM attendance_attempts WHERE student_id = ?", userId);
                execUpdate(conn, "DELETE FROM attendances WHERE student_id = ?", userId);
                execUpdate(conn, "DELETE FROM registrations WHERE student_id = ?", userId);
                execUpdateTwo(conn, "DELETE FROM bcs_class_assignment WHERE user_id = ? OR assigned_by = ?", userId, userId);
                execUpdateTwo(conn, "DELETE FROM advisor_class_assignment WHERE user_id = ? OR assigned_by = ?", userId, userId);
                execUpdate(conn, "DELETE FROM notifications WHERE user_id = ?", userId);
                execUpdate(conn, "DELETE FROM credential_tokens WHERE user_id = ?", userId);
                execUpdate(conn, "DELETE FROM student_profile WHERE user_id = ?", userId);
                execUpdate(conn, "DELETE FROM auth_session WHERE user_id = ?", userId);
                execUpdate(conn, "DELETE FROM user_role WHERE user_id = ?", userId);

                int deleted = execUpdateCount(conn, """
                        DELETE FROM app_user
                        WHERE id = ?
                          AND id NOT IN (SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL)
                        """, userId);
                if (deleted == 0) {
                    execUpdate(conn, "UPDATE app_user SET status = 'LOCKED' WHERE id = ?", userId);
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
            }
        } catch (SQLException ignored) {
        }
        deleteEvidenceFilesQuietly(storageKeys);
    }

    public void cleanupEvent(UUID eventId) {
        if (eventId == null || !isAvailable()) {
            return;
        }
        List<String> storageKeys = new ArrayList<>();
        try (Connection conn = openConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT storage_key FROM attendance_evidences WHERE event_id = ?")) {
                ps.setObject(1, eventId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        storageKeys.add(rs.getString(1));
                    }
                }
            }

            conn.setAutoCommit(false);
            try {
                execUpdate(conn, "DELETE FROM student_restrictions WHERE source_event_id = ?", eventId);
                execUpdate(conn, "UPDATE appeals SET parent_appeal_id = NULL WHERE event_id = ?", eventId);
                execUpdate(conn, "DELETE FROM appeals WHERE event_id = ?", eventId);
                execUpdate(conn, "DELETE FROM attendance_evidences WHERE event_id = ?", eventId);
                execUpdate(conn, "DELETE FROM attendance_attempts WHERE event_id = ?", eventId);
                execUpdate(conn, "DELETE FROM attendances WHERE event_id = ?", eventId);
                execUpdate(conn, "DELETE FROM registrations WHERE event_id = ?", eventId);
                execUpdate(conn, "DELETE FROM event_pools WHERE event_id = ?", eventId);
                execUpdate(conn, "DELETE FROM event_audience WHERE event_id = ?", eventId);
                execUpdate(conn, "DELETE FROM notifications WHERE payload->>'eventId' = ?", eventId.toString());
                execUpdate(conn, "DELETE FROM events WHERE id = ?", eventId);
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
            }
        } catch (SQLException ignored) {
        }
        deleteEvidenceFilesQuietly(storageKeys);
    }

    private void deleteEvidenceFilesQuietly(List<String> storageKeys) {
        Path baseDir = SeleniumConfig.evidenceDir();
        for (String key : storageKeys) {
            if (key != null && SAFE_STORAGE_KEY.matcher(key).matches()) {
                try {
                    Files.deleteIfExists(baseDir.resolve(key));
                } catch (Exception ignored) {
                }
            }
        }
    }

    private String querySingleString(Connection conn, String sql, Object param) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private void execUpdate(Connection conn, String sql, Object param) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, param);
            ps.executeUpdate();
        }
    }

    private int execUpdateCount(Connection conn, String sql, Object param) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, param);
            return ps.executeUpdate();
        }
    }

    private void execUpdateTwo(Connection conn, String sql, Object p1, Object p2) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, p1);
            ps.setObject(2, p2);
            ps.executeUpdate();
        }
    }

    private void execUpdateThree(Connection conn, String sql, Object p1, Object p2, Object p3) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, p1);
            ps.setObject(2, p2);
            ps.setObject(3, p3);
            ps.executeUpdate();
        }
    }
}
