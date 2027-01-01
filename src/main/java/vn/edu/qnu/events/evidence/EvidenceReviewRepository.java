package vn.edu.qnu.events.evidence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Parameterized JDBC data access for BCS evidence review ({@code QE-43} / {@code UC020}).
 *
 * <p>Reads {@code bcs_class_assignment} directly via SQL instead of declaring a duplicate
 * JPA entity in the {@code evidence} module, avoiding entity-name collisions with {@code QE-103}
 * ({@code admin} module) while keeping scope enforcement strictly server-side ({@code R8}, {@code R9}).
 */
@Repository
public class EvidenceReviewRepository {

    private static final String BASE_SELECT = """
            SELECT
                ae.id                   AS id,
                ae.attendance_id        AS attendance_id,
                ae.event_id             AS event_id,
                e.title                 AS event_title,
                ae.student_id           AS student_id,
                st.student_code         AS student_code,
                st.full_name            AS student_full_name,
                st.class_id             AS class_id,
                oc.code                 AS class_code,
                oc.name                 AS class_name,
                ae.submitted_by         AS submitted_by_id,
                sub.student_code        AS submitted_by_student_code,
                sub.full_name           AS submitted_by_full_name,
                ae.is_proxy             AS is_proxy,
                a.method                AS method,
                a.status                AS status,
                ae.mime_type            AS mime_type,
                ae.file_size_bytes      AS file_size_bytes,
                ae.created_at           AS submitted_at,
                ae.reviewed_by          AS reviewed_by_id,
                rev.full_name           AS reviewed_by_full_name,
                ae.reviewed_at          AS reviewed_at,
                ae.rejection_reason     AS rejection_reason
            FROM attendance_evidences ae
            JOIN attendances a          ON a.id = ae.attendance_id
            JOIN events e               ON e.id = ae.event_id
            JOIN app_user st            ON st.id = ae.student_id
            LEFT JOIN org_class oc      ON oc.id = st.class_id
            JOIN app_user sub           ON sub.id = ae.submitted_by
            LEFT JOIN app_user rev      ON rev.id = ae.reviewed_by
            """;

    private static final String BCS_SCOPE_PREDICATE = """
            WHERE st.class_id IN (
                SELECT bca.class_id
                FROM bcs_class_assignment bca
                WHERE bca.user_id = ?
                  AND bca.revoked_at IS NULL
            )
            """;

    private static final RowMapper<EvidenceReviewItem> ITEM_ROW_MAPPER = (rs, rowNum) -> new EvidenceReviewItem(
            rs.getObject("id", UUID.class),
            rs.getObject("attendance_id", UUID.class),
            rs.getObject("event_id", UUID.class),
            rs.getString("event_title"),
            rs.getObject("student_id", UUID.class),
            rs.getString("student_code"),
            rs.getString("student_full_name"),
            rs.getObject("class_id", UUID.class),
            rs.getString("class_code"),
            rs.getString("class_name"),
            rs.getObject("submitted_by_id", UUID.class),
            rs.getString("submitted_by_student_code"),
            rs.getString("submitted_by_full_name"),
            rs.getBoolean("is_proxy"),
            rs.getString("method"),
            rs.getString("status"),
            rs.getString("mime_type"),
            rs.getInt("file_size_bytes"),
            toInstant(rs.getTimestamp("submitted_at")),
            rs.getObject("reviewed_by_id", UUID.class),
            rs.getString("reviewed_by_full_name"),
            toInstant(rs.getTimestamp("reviewed_at")),
            rs.getString("rejection_reason")
    );

    private final JdbcTemplate jdbcTemplate;

    public EvidenceReviewRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Page<EvidenceReviewItem> findPageByBcsScope(
            UUID bcsUserId,
            UUID eventId,
            String status,
            Pageable pageable
    ) {
        StringBuilder filterClause = new StringBuilder(BCS_SCOPE_PREDICATE);
        List<Object> filterParams = new ArrayList<>();
        filterParams.add(bcsUserId);

        if (eventId != null) {
            filterClause.append(" AND ae.event_id = ?");
            filterParams.add(eventId);
        }
        if (status != null) {
            filterClause.append(" AND a.status = ?");
            filterParams.add(status);
        }

        String countSql = """
                SELECT COUNT(*)
                FROM attendance_evidences ae
                JOIN attendances a ON a.id = ae.attendance_id
                JOIN app_user st   ON st.id = ae.student_id
                """ + filterClause;

        Long totalResult = jdbcTemplate.queryForObject(countSql, Long.class, filterParams.toArray());
        long total = totalResult != null ? totalResult : 0L;
        if (total == 0L) {
            return new PageImpl<>(List.of(), pageable, 0L);
        }

        List<Object> dataParams = new ArrayList<>(filterParams);
        dataParams.add(pageable.getPageSize());
        dataParams.add(pageable.getOffset());

        String dataSql = BASE_SELECT
                + filterClause
                + " ORDER BY ae.created_at DESC, ae.id DESC LIMIT ? OFFSET ?";

        List<EvidenceReviewItem> items = jdbcTemplate.query(dataSql, ITEM_ROW_MAPPER, dataParams.toArray());
        return new PageImpl<>(items, pageable, total);
    }

    public Optional<EvidenceReviewItem> findItemById(UUID evidenceId) {
        String sql = BASE_SELECT + " WHERE ae.id = ?";
        List<EvidenceReviewItem> rows = jdbcTemplate.query(sql, ITEM_ROW_MAPPER, evidenceId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public List<ReviewEventOption> findEventOptionsByBcsScope(UUID bcsUserId) {
        String sql = """
                SELECT DISTINCT e.id, e.title, e.start_at
                FROM attendance_evidences ae
                JOIN events e    ON e.id = ae.event_id
                JOIN app_user st ON st.id = ae.student_id
                WHERE st.class_id IN (
                    SELECT bca.class_id
                    FROM bcs_class_assignment bca
                    WHERE bca.user_id = ?
                      AND bca.revoked_at IS NULL
                )
                ORDER BY e.start_at DESC, e.title ASC
                """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new ReviewEventOption(
                        rs.getObject("id", UUID.class),
                        rs.getString("title")
                ),
                bcsUserId
        );
    }

    public boolean hasActiveBcsAssignment(UUID bcsUserId, UUID classId) {
        if (bcsUserId == null || classId == null) {
            return false;
        }
        Boolean exists = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM bcs_class_assignment
                    WHERE user_id = ?
                      AND class_id = ?
                      AND revoked_at IS NULL
                )
                """,
                Boolean.class,
                bcsUserId,
                classId
        );
        return Boolean.TRUE.equals(exists);
    }

    /**
     * Acquires the same canonical per-(event, student) transaction advisory lock used by
     * {@code AttendanceService}, serializing concurrent BCS decisions and simultaneous
     * QR/GPS check-ins without deadlocks.
     */
    public void acquireStudentEventLock(UUID eventId, UUID studentId) {
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(CAST(? AS text) || ':' || CAST(? AS text), 0))",
                rs -> null,
                eventId.toString(),
                studentId.toString()
        );
    }

    public boolean existsAcceptedAttendance(UUID eventId, UUID studentId) {
        Boolean exists = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM attendances
                    WHERE event_id = ?
                      AND student_id = ?
                      AND status = 'ACCEPTED'
                )
                """,
                Boolean.class,
                eventId,
                studentId
        );
        return Boolean.TRUE.equals(exists);
    }

    public int transitionPendingAttendance(UUID attendanceId, String newStatus) {
        return jdbcTemplate.update(
                "UPDATE attendances SET status = ? WHERE id = ? AND status = 'PENDING'",
                newStatus,
                attendanceId
        );
    }

    public int markEvidenceReviewed(UUID evidenceId, UUID reviewerId, Instant reviewedAt, String rejectionReason) {
        return jdbcTemplate.update(
                """
                UPDATE attendance_evidences
                SET reviewed_by = ?,
                    reviewed_at = ?,
                    rejection_reason = ?
                WHERE id = ?
                  AND reviewed_at IS NULL
                """,
                reviewerId,
                Timestamp.from(reviewedAt),
                rejectionReason,
                evidenceId
        );
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp != null ? timestamp.toInstant() : null;
    }
}
