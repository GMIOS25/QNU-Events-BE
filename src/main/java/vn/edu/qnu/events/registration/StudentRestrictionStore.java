package vn.edu.qnu.events.registration;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC persistence store for No-show restriction evaluation ({@code QE-14}),
 * student active/paused lookup ({@code GET /api/v1/me/restrictions}),
 * and manual restriction lifting ({@code POST /api/v1/restrictions/{id}/lift}).
 */
@Repository
class StudentRestrictionStore {

    private static final String SELECT_RESTRICTION_COLUMNS = """
            SELECT sr.id,
                   sr.student_id,
                   sr.source_event_id,
                   e.title AS source_event_title,
                   e.owner_id AS source_event_owner_id,
                   sr.banned_until,
                   sr.paused_by_appeal_id,
                   sr.lifted_by,
                   sr.lifted_reason,
                   sr.lifted_at,
                   sr.created_at
            FROM student_restrictions sr
            JOIN events e ON e.id = sr.source_event_id
            """;

    private final NamedParameterJdbcTemplate jdbcTemplate;

    StudentRestrictionStore(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    record EligibleEventSnapshot(
            UUID id,
            UUID ownerId,
            String title,
            Instant attendanceCloseAt,
            Instant evidenceDeadline
    ) {
    }

    record RegisteredCandidate(
            UUID registrationId,
            UUID studentId
    ) {
    }

    record RestrictionRecord(
            UUID id,
            UUID studentId,
            UUID sourceEventId,
            String sourceEventTitle,
            UUID sourceEventOwnerId,
            Instant bannedUntil,
            UUID pausedByAppealId,
            UUID liftedBy,
            String liftedReason,
            Instant liftedAt,
            Instant createdAt
    ) {
    }

    List<UUID> findDueEventIds(Instant now, Duration offlineWindow, int batchSize) {
        Instant closeCutoff = now.minus(offlineWindow);
        String sql = """
                SELECT id
                FROM events
                WHERE status = 'PUBLISHED'
                  AND noshow_processed = false
                  AND attendance_close_at < :closeCutoff
                  AND (evidence_deadline IS NULL OR evidence_deadline < :now)
                ORDER BY attendance_close_at ASC, id ASC
                LIMIT :batchSize
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("closeCutoff", Timestamp.from(closeCutoff), Types.TIMESTAMP)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP)
                .addValue("batchSize", batchSize, Types.INTEGER);
        return jdbcTemplate.query(sql, params, (rs, rowNum) -> rs.getObject("id", UUID.class));
    }

    Optional<EligibleEventSnapshot> lockEligibleEventSkipLocked(UUID eventId) {
        String sql = """
                SELECT id, owner_id, title, attendance_close_at, evidence_deadline
                FROM events
                WHERE id = :eventId
                  AND status = 'PUBLISHED'
                  AND noshow_processed = false
                FOR UPDATE SKIP LOCKED
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER);
        List<EligibleEventSnapshot> rows = jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> new EligibleEventSnapshot(
                        rs.getObject("id", UUID.class),
                        rs.getObject("owner_id", UUID.class),
                        rs.getString("title"),
                        toInstant(rs.getTimestamp("attendance_close_at")),
                        toInstant(rs.getTimestamp("evidence_deadline"))
                )
        );
        return rows.stream().findFirst();
    }

    List<RegisteredCandidate> findRegisteredCandidates(UUID eventId) {
        String sql = """
                SELECT id, student_id
                FROM registrations
                WHERE event_id = :eventId
                  AND status = 'REGISTERED'
                ORDER BY student_id ASC, id ASC
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER);
        return jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> new RegisteredCandidate(
                        rs.getObject("id", UUID.class),
                        rs.getObject("student_id", UUID.class)
                )
        );
    }

    /**
     * Canonical per-(event, student) attendance lock shared with {@code AttendanceService}
     * and {@code EvidenceReviewRepository}.
     */
    void acquireAttendanceLock(UUID eventId, UUID studentId) {
        String sql = """
                SELECT pg_advisory_xact_lock(
                    hashtextextended(CAST(:eventId AS text) || ':' || CAST(:studentId AS text), 0)
                )
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId.toString(), Types.VARCHAR)
                .addValue("studentId", studentId.toString(), Types.VARCHAR);
        jdbcTemplate.query(sql, params, rs -> null);
    }

    /**
     * Canonical per-(event, student) appeal lock shared with {@code AppealService},
     * {@code AppealReviewService}, and {@code EvidenceRetentionService}.
     */
    void acquireAppealLock(UUID eventId, UUID studentId) {
        String sql = "SELECT pg_advisory_xact_lock(hashtextextended(:lockKey, 0))";
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("lockKey", "appeal:" + eventId + ":" + studentId, Types.VARCHAR);
        jdbcTemplate.query(sql, params, rs -> null);
    }

    Optional<String> lockRegistrationStatus(UUID registrationId) {
        String sql = """
                SELECT status
                FROM registrations
                WHERE id = :id
                FOR UPDATE
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", registrationId, Types.OTHER);
        List<String> rows = jdbcTemplate.query(sql, params, (rs, rowNum) -> rs.getString("status"));
        return rows.stream().findFirst();
    }

    boolean hasAcceptedOrPendingAttendance(UUID eventId, UUID studentId) {
        String sql = """
                SELECT EXISTS (
                    SELECT 1
                    FROM attendances
                    WHERE event_id = :eventId
                      AND student_id = :studentId
                      AND status IN ('ACCEPTED', 'PENDING')
                )
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER);
        Boolean exists = jdbcTemplate.queryForObject(sql, params, Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    boolean hasUnreviewedEvidence(UUID eventId, UUID studentId) {
        String sql = """
                SELECT EXISTS (
                    SELECT 1
                    FROM attendance_evidences
                    WHERE event_id = :eventId
                      AND student_id = :studentId
                      AND reviewed_at IS NULL
                )
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER);
        Boolean exists = jdbcTemplate.queryForObject(sql, params, Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    boolean hasOpenOrAcceptedAppeal(UUID eventId, UUID studentId) {
        String sql = """
                SELECT EXISTS (
                    SELECT 1
                    FROM appeals
                    WHERE event_id = :eventId
                      AND student_id = :studentId
                      AND status IN ('PENDING', 'ACCEPTED')
                )
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER);
        Boolean exists = jdbcTemplate.queryForObject(sql, params, Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    int markRegistrationNoShow(UUID registrationId, Instant now) {
        String sql = """
                UPDATE registrations
                SET status = 'NO_SHOW',
                    updated_at = :now
                WHERE id = :id
                  AND status = 'REGISTERED'
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", registrationId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        return jdbcTemplate.update(sql, params);
    }

    Optional<Instant> findMaxActiveBannedUntil(UUID studentId, Instant now) {
        String sql = """
                SELECT MAX(banned_until) AS max_banned_until
                FROM student_restrictions
                WHERE student_id = :studentId
                  AND lifted_at IS NULL
                  AND paused_by_appeal_id IS NULL
                  AND banned_until > :now
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        List<Instant> rows = jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> toInstant(rs.getTimestamp("max_banned_until"))
        );
        return rows.stream().filter(Objects::nonNull).findFirst();
    }

    boolean existsRestrictionForEventAndStudent(UUID sourceEventId, UUID studentId) {
        String sql = """
                SELECT EXISTS (
                    SELECT 1
                    FROM student_restrictions
                    WHERE source_event_id = :sourceEventId
                      AND student_id = :studentId
                )
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("sourceEventId", sourceEventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER);
        Boolean exists = jdbcTemplate.queryForObject(sql, params, Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    int insertRestriction(UUID id, UUID studentId, UUID sourceEventId, Instant bannedUntil, Instant now) {
        String sql = """
                INSERT INTO student_restrictions (
                    id, student_id, source_event_id, banned_until, created_at
                )
                VALUES (
                    :id, :studentId, :sourceEventId, :bannedUntil, :now
                )
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", id, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("sourceEventId", sourceEventId, Types.OTHER)
                .addValue("bannedUntil", Timestamp.from(bannedUntil), Types.TIMESTAMP)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        return jdbcTemplate.update(sql, params);
    }

    int markEventNoShowProcessed(UUID eventId, Instant now) {
        String sql = """
                UPDATE events
                SET noshow_processed = true,
                    noshow_processed_at = :now,
                    updated_at = :now
                WHERE id = :eventId
                  AND noshow_processed = false
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        return jdbcTemplate.update(sql, params);
    }

    List<RestrictionRecord> findActiveOrPausedByStudentId(UUID studentId, Instant now) {
        String sql = SELECT_RESTRICTION_COLUMNS + """
                WHERE sr.student_id = :studentId
                  AND sr.lifted_at IS NULL
                  AND (sr.paused_by_appeal_id IS NOT NULL OR sr.banned_until > :now)
                ORDER BY CASE WHEN sr.paused_by_appeal_id IS NULL THEN 0 ELSE 1 END ASC,
                         sr.banned_until DESC,
                         sr.created_at DESC,
                         sr.id ASC
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        return jdbcTemplate.query(sql, params, this::mapRestrictionRecord);
    }

    Optional<RestrictionRecord> findRestrictionById(UUID restrictionId) {
        return queryRestriction(restrictionId, false);
    }

    Optional<RestrictionRecord> lockRestrictionById(UUID restrictionId) {
        return queryRestriction(restrictionId, true);
    }

    int markRestrictionLifted(UUID restrictionId, UUID liftedBy, String liftedReason, Instant liftedAt) {
        String sql = """
                UPDATE student_restrictions
                SET lifted_by = :liftedBy,
                    lifted_reason = :liftedReason,
                    lifted_at = :liftedAt,
                    paused_by_appeal_id = NULL
                WHERE id = :id
                  AND lifted_at IS NULL
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", restrictionId, Types.OTHER)
                .addValue("liftedBy", liftedBy, Types.OTHER)
                .addValue("liftedReason", liftedReason, Types.VARCHAR)
                .addValue("liftedAt", Timestamp.from(liftedAt), Types.TIMESTAMP);
        return jdbcTemplate.update(sql, params);
    }

    private Optional<RestrictionRecord> queryRestriction(UUID restrictionId, boolean forUpdate) {
        String sql = SELECT_RESTRICTION_COLUMNS + """
                WHERE sr.id = :id
                """ + (forUpdate ? "\nFOR UPDATE OF sr" : "");
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", restrictionId, Types.OTHER);
        List<RestrictionRecord> rows = jdbcTemplate.query(sql, params, this::mapRestrictionRecord);
        return rows.stream().findFirst();
    }

    private RestrictionRecord mapRestrictionRecord(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new RestrictionRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("student_id", UUID.class),
                rs.getObject("source_event_id", UUID.class),
                rs.getString("source_event_title"),
                rs.getObject("source_event_owner_id", UUID.class),
                toInstant(rs.getTimestamp("banned_until")),
                rs.getObject("paused_by_appeal_id", UUID.class),
                rs.getObject("lifted_by", UUID.class),
                rs.getString("lifted_reason"),
                toInstant(rs.getTimestamp("lifted_at")),
                toInstant(rs.getTimestamp("created_at"))
        );
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp != null ? timestamp.toInstant() : null;
    }
}
