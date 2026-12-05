package vn.edu.qnu.events.appeal;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.edu.qnu.events.appeal.AppealRequests.DecideAppealRequest;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.outbox.OutboxPublisher;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static vn.edu.qnu.events.appeal.AppealRows.ROLE_CVHT;
import static vn.edu.qnu.events.appeal.AppealRows.ROLE_EVENT_OWNER;
import static vn.edu.qnu.events.appeal.AppealRows.STATUS_ACCEPTED;
import static vn.edu.qnu.events.appeal.AppealRows.STATUS_PENDING;
import static vn.edu.qnu.events.appeal.AppealRows.STATUS_REJECTED;

/**
 * Hàng chờ và ra quyết định khiếu nại cho CVHT (Vòng 1) và EVENT_OWNER (Vòng 2, {@code NO_SHOW_WAIVER}) — QE-60 / QE-158.
 *
 * <p>Quy tắc: {@code sprint2-contract.md} §6, {@code decisions.md} A-REV-01, A-REV-02, A-REV-13..A-REV-17.
 * Phạm vi đơn (lớp được phân công / sự kiện sở hữu) do server kiểm tra (R9); đơn ngoài phạm vi trả 404.
 */
@Service
public class AppealReviewService {

    static final int NOTE_MAX = 2000;
    static final String NOTIFY_APPEAL_DECIDED = "NOTIFY_APPEAL_DECIDED";

    private static final Set<String> APPEAL_STATUSES = Set.of("PENDING", "ACCEPTED", "REJECTED", "EXPIRED");

    /** Phạm vi đơn của CVHT: đơn gán CVHT, sinh viên thuộc lớp đang được phân công cho CVHT này. */
    private static final String CVHT_SCOPE = """
             WHERE ap.assigned_role = 'CVHT'
               AND su.class_id IN (SELECT aca.class_id FROM advisor_class_assignment aca
                                   WHERE aca.user_id = ? AND aca.revoked_at IS NULL)
            """;

    /** Phạm vi đơn của Owner: đơn gán EVENT_OWNER thuộc sự kiện do Owner này sở hữu. */
    private static final String OWNER_SCOPE = """
             WHERE ap.assigned_role = 'EVENT_OWNER' AND e.owner_id = ?
            """;

    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;
    private final OutboxPublisher outboxPublisher;
    private final Clock clock;

    public AppealReviewService(JdbcTemplate jdbcTemplate, AuditService auditService,
                               OutboxPublisher outboxPublisher, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
        this.outboxPublisher = outboxPublisher;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ Hàng chờ

    @Transactional(readOnly = true)
    public Page<AppealDto> listForAdvisor(String status, UUID eventId, Pageable pageable) {
        return list(Reviewer.CVHT, status, eventId, pageable);
    }

    @Transactional(readOnly = true)
    public Page<AppealDto> listForOwner(String status, UUID eventId, Pageable pageable) {
        return list(Reviewer.EVENT_OWNER, status, eventId, pageable);
    }

    private Page<AppealDto> list(Reviewer reviewer, String status, UUID eventId, Pageable pageable) {
        CurrentUser user = requireRole(reviewer);
        if (pageable == null) {
            pageable = Pageable.unpaged();
        }

        StringBuilder where = new StringBuilder(reviewer.scope);
        List<Object> params = new ArrayList<>();
        params.add(user.userId());
        if (eventId != null) {
            where.append(" AND ap.event_id = ?");
            params.add(eventId);
        }
        if (status != null && !status.isBlank()) {
            String normalized = status.trim().toUpperCase();
            if (!APPEAL_STATUSES.contains(normalized)) {
                throw validation("status", "Trạng thái khiếu nại không hợp lệ.");
            }
            where.append(" AND ap.status = ?");
            params.add(normalized);
        }

        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*)" + AppealRows.FROM_APPEAL + where,
                Long.class, params.toArray());

        // Hàng chờ xử lý theo thứ tự nộp (cũ trước).
        StringBuilder sql = new StringBuilder(AppealRows.SELECT_APPEAL).append(where)
                .append(" ORDER BY ap.created_at ASC, ap.id ASC");
        List<Object> dataParams = new ArrayList<>(params);
        if (pageable.isPaged()) {
            sql.append(" LIMIT ? OFFSET ?");
            dataParams.add(pageable.getPageSize());
            dataParams.add(pageable.getOffset());
        }
        Instant now = Instant.now(clock);
        List<AppealDto> items = jdbcTemplate.query(sql.toString(), (rs, n) -> AppealRows.map(rs, now, true),
                dataParams.toArray());
        return new PageImpl<>(items, pageable, total != null ? total : 0L);
    }

    // ------------------------------------------------------------------ Ra quyết định

    @Transactional
    public AppealDto decideAsAdvisor(UUID appealId, DecideAppealRequest request) {
        return decide(Reviewer.CVHT, appealId, request);
    }

    @Transactional
    public AppealDto decideAsOwner(UUID appealId, DecideAppealRequest request) {
        return decide(Reviewer.EVENT_OWNER, appealId, request);
    }

    private AppealDto decide(Reviewer reviewer, UUID appealId, DecideAppealRequest request) {
        CurrentUser user = requireRole(reviewer);
        String decision = parseDecision(request == null ? null : request.decision());
        String note = validateNote(decision, request.note());

        AppealTarget target = findInScope(reviewer, user.userId(), appealId);
        lockStudentEvent(target.eventId(), target.studentId());

        // Đọc lại trạng thái sau khi giữ khóa: chỉ đơn PENDING được ra quyết định.
        String currentStatus = jdbcTemplate.queryForObject("SELECT status FROM appeals WHERE id = ? FOR UPDATE",
                String.class, appealId);
        if (decision.equals(currentStatus)) {
            // A-REV-17: gửi lặp đúng quyết định đã có (retry/double-click) -> trả kết quả cũ, không ghi thêm gì.
            return getInScope(reviewer, user.userId(), appealId);
        }
        if (!STATUS_PENDING.equals(currentStatus)) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT, "Đơn khiếu nại đã được xử lý.",
                    Map.of("status", String.valueOf(currentStatus)));
        }

        Instant now = Instant.now(clock);
        jdbcTemplate.update("""
                UPDATE appeals
                SET status = ?, decided_by = ?, decided_role = ?, decision_note = ?, decided_at = ?
                WHERE id = ? AND status = 'PENDING'
                """, decision, user.userId(), reviewer.role, note, Timestamp.from(now), appealId);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", target.eventId().toString());
        details.put("studentId", target.studentId().toString());
        details.put("round", target.round());
        details.put("category", target.category());
        details.put("before", Map.of("status", STATUS_PENDING));
        details.put("after", Map.of("status", decision));

        AttendanceChange attendanceChange = null;
        if (STATUS_ACCEPTED.equals(decision)) {
            if (!AppealCategory.NO_SHOW_WAIVER.name().equals(target.category())) {
                attendanceChange = acceptAttendance(target, now);
            }
            int lifted = liftRestrictions(target, user.userId(), appealId, now);
            details.put("restrictionsLifted", lifted);
        } else {
            int resumed = resumeRestrictions(appealId, now);
            details.put("restrictionsResumed", resumed);
        }

        notifyDecision(reviewer, target, appealId, decision);

        auditAfterCommit(user, reviewer, "APPEAL_DECIDED", "APPEAL", appealId, details);
        if (attendanceChange != null) {
            Map<String, Object> attendanceDetails = new LinkedHashMap<>();
            attendanceDetails.put("appealId", appealId.toString());
            attendanceDetails.put("eventId", target.eventId().toString());
            attendanceDetails.put("studentId", target.studentId().toString());
            attendanceDetails.put("before", attendanceChange.beforeStatus() == null
                    ? Map.of() : Map.of("status", attendanceChange.beforeStatus()));
            attendanceDetails.put("after", Map.of("status", STATUS_ACCEPTED,
                    "method", attendanceChange.method()));
            auditAfterCommit(user, reviewer, "ATTENDANCE_ACCEPTED_BY_APPEAL", "ATTENDANCE",
                    attendanceChange.attendanceId(), attendanceDetails);
        }

        return getInScope(reviewer, user.userId(), appealId);
    }

    /**
     * A-REV-13: cập nhật {@code attendance_id} của đơn thành ACCEPTED, hoặc tạo bản ghi mới theo
     * {@code events.attendance_method} nếu đơn không gắn bản ghi nào. Đã có ACCEPTED thì không đổi gì.
     */
    private AttendanceChange acceptAttendance(AppealTarget target, Instant now) {
        Boolean alreadyAccepted = jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM attendances
                               WHERE event_id = ? AND student_id = ? AND status = 'ACCEPTED')
                """, Boolean.class, target.eventId(), target.studentId());
        if (Boolean.TRUE.equals(alreadyAccepted)) {
            return null;
        }

        if (target.attendanceId() != null) {
            AttendanceChange before = jdbcTemplate.query(
                    "SELECT id, method, status FROM attendances WHERE id = ? FOR UPDATE",
                    (rs, n) -> new AttendanceChange(rs.getObject("id", UUID.class), rs.getString("method"),
                            rs.getString("status")),
                    target.attendanceId()).stream().findFirst().orElse(null);
            if (before != null) {
                jdbcTemplate.update("UPDATE attendances SET status = 'ACCEPTED' WHERE id = ?", target.attendanceId());
                return before;
            }
        }

        UUID attendanceId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at, created_at)
                VALUES (?, ?, ?, ?, 'ACCEPTED', ?, ?)
                """, attendanceId, target.eventId(), target.studentId(), target.eventAttendanceMethod(),
                Timestamp.from(now), Timestamp.from(now));
        return new AttendanceChange(attendanceId, target.eventAttendanceMethod(), null);
    }

    /** A-REV-02/A-REV-14: đơn được chấp nhận thì gỡ hẳn chế tài No-show của sự kiện. */
    private int liftRestrictions(AppealTarget target, UUID deciderId, UUID appealId, Instant now) {
        return jdbcTemplate.update("""
                UPDATE student_restrictions
                SET lifted_at = ?, lifted_by = ?, lifted_reason = ?
                WHERE student_id = ? AND source_event_id = ? AND lifted_at IS NULL
                """, Timestamp.from(now), deciderId, "APPEAL_ACCEPTED:" + appealId,
                target.studentId(), target.eventId());
    }

    /**
     * A-REV-14/A-REV-15: đơn bị từ chối thì bỏ tạm dừng chế tài do chính đơn này tạm dừng và cộng khoảng
     * đã tạm dừng ({@code decided_at − appeals.created_at}) vào {@code banned_until}.
     */
    private int resumeRestrictions(UUID appealId, Instant now) {
        return jdbcTemplate.update("""
                UPDATE student_restrictions sr
                SET banned_until = sr.banned_until
                        + EXTRACT(EPOCH FROM (CAST(? AS timestamptz) - ap.created_at)) * INTERVAL '1 second',
                    paused_by_appeal_id = NULL
                FROM appeals ap
                WHERE ap.id = sr.paused_by_appeal_id AND sr.paused_by_appeal_id = ? AND sr.lifted_at IS NULL
                """, Timestamp.from(now), appealId);
    }

    /**
     * {@code NOTIFY_APPEAL_DECIDED}: luôn gửi sinh viên; khi CVHT chấp nhận thì báo thêm Owner sự kiện (A-REV-02).
     * Ghi vào outbox trong cùng giao dịch.
     */
    private void notifyDecision(Reviewer reviewer, AppealTarget target, UUID appealId, String decision) {
        String verdict = STATUS_ACCEPTED.equals(decision) ? "được chấp nhận" : "bị từ chối";
        Map<String, Object> studentPayload = new LinkedHashMap<>();
        studentPayload.put("userId", target.studentId().toString());
        studentPayload.put("body", "Đơn khiếu nại Vòng " + target.round() + " cho sự kiện \""
                + target.eventTitle() + "\" đã " + verdict + ".");
        studentPayload.put("appealId", appealId.toString());
        studentPayload.put("eventId", target.eventId().toString());
        studentPayload.put("round", target.round());
        studentPayload.put("decision", decision);
        outboxPublisher.publish(NOTIFY_APPEAL_DECIDED, studentPayload);

        if (reviewer == Reviewer.CVHT && STATUS_ACCEPTED.equals(decision)) {
            Map<String, Object> ownerPayload = new LinkedHashMap<>();
            ownerPayload.put("userId", target.eventOwnerId().toString());
            ownerPayload.put("title", "CVHT đã chấp nhận đơn khiếu nại");
            ownerPayload.put("body", "Đơn khiếu nại của sinh viên " + target.studentCode() + " cho sự kiện \""
                    + target.eventTitle() + "\" đã được CVHT chấp nhận; điểm danh và chế tài đã được cập nhật.");
            ownerPayload.put("appealId", appealId.toString());
            ownerPayload.put("eventId", target.eventId().toString());
            ownerPayload.put("round", target.round());
            ownerPayload.put("decision", decision);
            outboxPublisher.publish(NOTIFY_APPEAL_DECIDED, ownerPayload);
        }
    }

    // ------------------------------------------------------------------ Truy vấn hỗ trợ

    private AppealTarget findInScope(Reviewer reviewer, UUID reviewerId, UUID appealId) {
        return jdbcTemplate.query("""
                        SELECT ap.id, ap.event_id, ap.student_id, ap.attendance_id, ap.round, ap.category,
                               e.title AS event_title, e.owner_id, e.attendance_method, su.student_code
                        """ + AppealRows.FROM_APPEAL + reviewer.scope + " AND ap.id = ?",
                (rs, n) -> new AppealTarget(
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("student_id", UUID.class),
                        rs.getObject("attendance_id", UUID.class),
                        rs.getInt("round"),
                        rs.getString("category"),
                        rs.getString("event_title"),
                        rs.getObject("owner_id", UUID.class),
                        rs.getString("attendance_method"),
                        rs.getString("student_code")),
                reviewerId, appealId).stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private AppealDto getInScope(Reviewer reviewer, UUID reviewerId, UUID appealId) {
        Instant now = Instant.now(clock);
        return jdbcTemplate.query(AppealRows.SELECT_APPEAL + reviewer.scope + " AND ap.id = ?",
                        (rs, n) -> AppealRows.map(rs, now, true), reviewerId, appealId)
                .stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /** Cùng khóa với {@link AppealService} để quyết định và escalate/nộp đơn của cùng SV-sự kiện chạy tuần tự. */
    private void lockStudentEvent(UUID eventId, UUID studentId) {
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                (RowMapper<Object>) (rs, n) -> null,
                "appeal:" + eventId + ":" + studentId);
    }

    // ------------------------------------------------------------------ Tiện ích

    private static CurrentUser requireRole(Reviewer reviewer) {
        CurrentUser user = CurrentUserProvider.require();
        if (!user.hasRole(reviewer.role)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return user;
    }

    private static String parseDecision(String raw) {
        String normalized = raw == null ? "" : raw.trim().toUpperCase();
        if (!STATUS_ACCEPTED.equals(normalized) && !STATUS_REJECTED.equals(normalized)) {
            throw validation("decision", "Quyết định phải là ACCEPTED hoặc REJECTED.");
        }
        return normalized;
    }

    /** A-REV-16: bắt buộc khi REJECTED, tùy chọn khi ACCEPTED; tối đa {@value #NOTE_MAX} ký tự sau khi trim. */
    private static String validateNote(String decision, String note) {
        String trimmed = note == null ? "" : note.trim();
        if (STATUS_REJECTED.equals(decision) && trimmed.isEmpty()) {
            throw validation("note", "Cần nhập lý do khi từ chối đơn khiếu nại.");
        }
        if (trimmed.length() > NOTE_MAX) {
            throw validation("note", "Ghi chú tối đa " + NOTE_MAX + " ký tự.");
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static ApiException validation(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, Map.of("field", field));
    }

    /** Ghi audit sau khi commit để không có log "SUCCESS" cho giao dịch bị rollback. */
    private void auditAfterCommit(CurrentUser user, Reviewer reviewer, String action, String targetType,
                                  UUID targetId, Map<String, Object> details) {
        Runnable write = () -> auditService.record(user.userId(), reviewer.role, action, targetType,
                targetId.toString(), "SUCCESS", null, details);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    write.run();
                }
            });
        } else {
            write.run();
        }
    }

    private enum Reviewer {
        CVHT(ROLE_CVHT, CVHT_SCOPE),
        EVENT_OWNER(ROLE_EVENT_OWNER, OWNER_SCOPE);

        final String role;
        final String scope;

        Reviewer(String role, String scope) {
            this.role = role;
            this.scope = scope;
        }
    }

    private record AppealTarget(UUID eventId, UUID studentId, UUID attendanceId, int round, String category,
                                String eventTitle, UUID eventOwnerId, String eventAttendanceMethod,
                                String studentCode) {
    }

    /** {@code beforeStatus = null} nghĩa là bản ghi điểm danh được tạo mới. */
    private record AttendanceChange(UUID attendanceId, String method, String beforeStatus) {
    }
}
