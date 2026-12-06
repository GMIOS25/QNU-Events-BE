package vn.edu.qnu.events.appeal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/** Câu SELECT và ánh xạ {@link AppealDto} dùng chung cho phía sinh viên và người xử lý đơn. */
final class AppealRows {

    static final String ROLE_CVHT = "CVHT";
    static final String ROLE_EVENT_OWNER = "EVENT_OWNER";
    static final String STATUS_PENDING = "PENDING";
    static final String STATUS_ACCEPTED = "ACCEPTED";
    static final String STATUS_REJECTED = "REJECTED";

    /** Alias: {@code ap} = appeals, {@code e} = events, {@code su} = sinh viên nộp đơn. */
    static final String SELECT_APPEAL = """
            SELECT ap.id, ap.event_id, e.title AS event_title, ap.attendance_id, ap.round, ap.parent_appeal_id,
                   ap.category, ap.assigned_role, ap.status, ap.reason, ap.t0_anchor_at, ap.deadline_at,
                   ap.created_at, ap.decided_at, ap.decided_role, ap.decision_note,
                   su.student_code, su.full_name,
                   EXISTS (SELECT 1 FROM appeals child WHERE child.parent_appeal_id = ap.id) AS has_child,
                   aev.id AS evidence_id,
                   parent.reason AS parent_reason, parent.decision_note AS parent_decision_note,
                   parent.decided_at AS parent_decided_at
            FROM appeals ap
            JOIN events e ON e.id = ap.event_id
            JOIN app_user su ON su.id = ap.student_id
            LEFT JOIN LATERAL (
                -- Minh chứng mới nhất còn bản online của SV cho sự kiện; nếu đơn gắn attendance thì lấy theo bản ghi đó.
                -- Bỏ qua bản bị hệ thống ghi đè khi QR/GPS hợp lệ (giống lịch sử QE-58).
                SELECT ev.id
                FROM attendance_evidences ev
                WHERE ev.event_id = ap.event_id AND ev.student_id = ap.student_id
                  AND ev.deleted_at IS NULL
                  AND (ev.rejection_reason IS NULL OR ev.rejection_reason <> 'SUPERSEDED_BY_ACCEPTED')
                  AND (ap.attendance_id IS NULL OR ev.attendance_id = ap.attendance_id)
                ORDER BY ev.created_at DESC, ev.id DESC
                LIMIT 1
            ) aev ON true
            LEFT JOIN appeals parent ON parent.id = ap.parent_appeal_id
            """;

    static final String FROM_APPEAL = """
             FROM appeals ap
            JOIN events e ON e.id = ap.event_id
            JOIN app_user su ON su.id = ap.student_id
            """;

    private AppealRows() {
    }

    /**
     * @param includeStudent {@code true} chỉ cho người xử lý đơn (CVHT/Owner): trả khối {@code student},
     *                       {@code evidenceId} và tóm tắt Vòng 1; sinh viên không nhận các trường này.
     */
    static AppealDto map(ResultSet rs, Instant now, boolean includeStudent) throws SQLException {
        int round = rs.getInt("round");
        String category = rs.getString("category");
        String status = rs.getString("status");
        String decidedRole = rs.getString("decided_role");
        Instant t0 = toInstant(rs.getTimestamp("t0_anchor_at"));
        Instant decidedAt = toInstant(rs.getTimestamp("decided_at"));

        Instant escalateDeadline = null;
        boolean canEscalate = false;
        if (round == 1
                && !AppealCategory.NO_SHOW_WAIVER.name().equals(category)
                && STATUS_REJECTED.equals(status)
                && ROLE_CVHT.equals(decidedRole)
                && decidedAt != null) {
            escalateDeadline = AppealDeadlines.round2Deadline(t0, decidedAt);
            canEscalate = !rs.getBoolean("has_child") && AppealDeadlines.isOpen(now, escalateDeadline);
        }

        AppealDto.AppealStudent student = null;
        UUID evidenceId = null;
        String parentReason = null;
        String parentDecisionNote = null;
        Instant parentDecidedAt = null;
        if (includeStudent) {
            student = new AppealDto.AppealStudent(rs.getString("student_code"), rs.getString("full_name"));
            evidenceId = rs.getObject("evidence_id", UUID.class);
            parentReason = rs.getString("parent_reason");
            parentDecisionNote = rs.getString("parent_decision_note");
            parentDecidedAt = toInstant(rs.getTimestamp("parent_decided_at"));
        }

        return new AppealDto(
                rs.getObject("id", UUID.class),
                rs.getObject("event_id", UUID.class),
                rs.getString("event_title"),
                rs.getObject("attendance_id", UUID.class),
                round,
                rs.getObject("parent_appeal_id", UUID.class),
                category,
                rs.getString("assigned_role"),
                status,
                rs.getString("reason"),
                t0,
                toInstant(rs.getTimestamp("deadline_at")),
                toInstant(rs.getTimestamp("created_at")),
                decidedAt,
                decidedRole,
                rs.getString("decision_note"),
                canEscalate,
                escalateDeadline,
                student,
                evidenceId,
                parentReason,
                parentDecisionNote,
                parentDecidedAt
        );
    }

    static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }
}
