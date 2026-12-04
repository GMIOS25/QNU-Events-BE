package vn.edu.qnu.events.appeal;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.edu.qnu.events.appeal.AppealRequests.EscalateAppealRequest;
import vn.edu.qnu.events.appeal.AppealRequests.SubmitAppealRequest;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Sinh viên nộp khiếu nại Vòng 1, phúc khảo Vòng 2 và xem đơn của mình (QE-59 / QE-155).
 *
 * <p>Quy tắc: {@code sprint2-contract.md} §6, {@code decisions.md} A-REV-01..A-REV-12.
 * Mọi điều kiện (quyền, thời hạn, trạng thái) do server kiểm tra (R9).
 */
@Service
public class AppealService {

    static final int REASON_MIN = 10;
    static final int REASON_MAX = 2000;

    private static final String ROLE_CVHT = "CVHT";
    private static final String ROLE_EVENT_OWNER = "EVENT_OWNER";
    private static final String STATUS_REJECTED = "REJECTED";
    private static final Set<String> APPEAL_STATUSES = Set.of("PENDING", "ACCEPTED", "REJECTED", "EXPIRED");
    private static final String SUPERSEDED = "SUPERSEDED_BY_ACCEPTED";

    private static final String SELECT_APPEAL = """
            SELECT ap.id, ap.event_id, e.title AS event_title, ap.attendance_id, ap.round, ap.parent_appeal_id,
                   ap.category, ap.assigned_role, ap.status, ap.reason, ap.t0_anchor_at, ap.deadline_at,
                   ap.created_at, ap.decided_at, ap.decided_role, ap.decision_note,
                   EXISTS (SELECT 1 FROM appeals child WHERE child.parent_appeal_id = ap.id) AS has_child
            FROM appeals ap
            JOIN events e ON e.id = ap.event_id
            """;

    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;
    private final Clock clock;

    public AppealService(JdbcTemplate jdbcTemplate, AuditService auditService, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ Vòng 1

    @Transactional
    public AppealDto submit(UUID eventId, SubmitAppealRequest request) {
        CurrentUser user = requireStudent();
        UUID studentId = user.userId();

        AppealCategory category = request == null ? null : AppealCategory.parse(request.category());
        if (category == null) {
            throw validation("category", "Loại khiếu nại không hợp lệ.");
        }
        String reason = validateReason(request.reason());
        if (category == AppealCategory.EVIDENCE_REJECTED && request.attendanceId() == null) {
            throw validation("attendanceId", "Khiếu nại minh chứng bị từ chối cần attendanceId.");
        }

        EventRow event = findVisibleEvent(eventId);
        lockStudentEvent(eventId, studentId);

        String registrationStatus = latestRegistrationStatus(eventId, studentId);
        if (!"REGISTERED".equals(registrationStatus) && !"NO_SHOW".equals(registrationStatus)) {
            throw new ApiException(ErrorCode.NOT_REGISTERED);
        }

        UUID existingRound1 = findAppealId(eventId, studentId, 1);
        if (existingRound1 != null) {
            throw alreadySubmitted(existingRound1, 1);
        }

        if (request.attendanceId() != null && !attendanceBelongsTo(request.attendanceId(), eventId, studentId)) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }

        Instant now = Instant.now(clock);
        Instant t0 = resolveT0AndCheckEligibility(category, event, registrationStatus, request.attendanceId(),
                eventId, studentId, now);

        Instant deadline = AppealDeadlines.round1Deadline(t0);
        if (!AppealDeadlines.isOpen(now, deadline)) {
            throw windowClosed(1, deadline);
        }

        String assignedRole = category.isNoShowWaiver() ? ROLE_EVENT_OWNER : ROLE_CVHT;
        UUID appealId = UUID.randomUUID();
        try {
            jdbcTemplate.update("""
                    INSERT INTO appeals (id, event_id, student_id, attendance_id, round, assigned_role, parent_appeal_id,
                        category, status, reason, t0_anchor_at, deadline_at, created_at)
                    VALUES (?, ?, ?, ?, 1, ?, NULL, ?, 'PENDING', ?, ?, ?, ?)
                    """,
                    appealId, eventId, studentId, request.attendanceId(), assignedRole, category.name(), reason,
                    Timestamp.from(t0), Timestamp.from(deadline), Timestamp.from(now));
        } catch (DuplicateKeyException e) {
            throw alreadySubmitted(null, 1);
        }

        // A-REV-01/A-REV-05: Vòng 1 hợp lệ tạm dừng chế tài No-show của sự kiện (mọi category).
        pauseRestriction(studentId, eventId, appealId);

        auditAfterCommit(user, "APPEAL_SUBMITTED", appealId, Map.of(
                "eventId", eventId.toString(),
                "round", 1,
                "category", category.name(),
                "assignedRole", assignedRole));

        return getOwnAppeal(appealId, studentId);
    }

    private Instant resolveT0AndCheckEligibility(AppealCategory category, EventRow event, String registrationStatus,
                                                 UUID attendanceId, UUID eventId, UUID studentId, Instant now) {
        switch (category) {
            case NO_SHOW_WAIVER -> {
                if (!"NO_SHOW".equals(registrationStatus)) {
                    throw notEligible(category, "REGISTRATION_NOT_NO_SHOW");
                }
                // A-REV-03: T0 = thời điểm job chốt NO_SHOW cho sự kiện.
                if (event.noshowProcessedAt() == null) {
                    throw notEligible(category, "NO_SHOW_NOT_PROCESSED");
                }
                return event.noshowProcessedAt();
            }
            case EVIDENCE_REJECTED -> {
                if (hasAcceptedAttendance(eventId, studentId)) {
                    throw new ApiException(ErrorCode.ALREADY_CHECKED_IN);
                }
                Instant reviewedAt = latestRejectedEvidenceReviewedAt(attendanceId, studentId);
                if (reviewedAt == null) {
                    throw notEligible(category, "NO_REJECTED_EVIDENCE");
                }
                return reviewedAt;
            }
            default -> {
                // ATTENDANCE_MISSING, GPS_OR_QR_ERROR, OTHER
                if (hasAcceptedAttendance(eventId, studentId)) {
                    throw new ApiException(ErrorCode.ALREADY_CHECKED_IN);
                }
                if (!now.isAfter(event.attendanceCloseAt())) {
                    throw notEligible(category, "ATTENDANCE_NOT_CLOSED");
                }
                return event.attendanceCloseAt();
            }
        }
    }

    // ------------------------------------------------------------------ Vòng 2

    @Transactional
    public AppealDto escalate(UUID appealId, EscalateAppealRequest request) {
        CurrentUser user = requireStudent();
        UUID studentId = user.userId();
        String reason = validateReason(request == null ? null : request.reason());

        Round1Row round1 = jdbcTemplate.query("""
                        SELECT id, event_id, student_id, attendance_id, round, category, status, decided_role,
                               decided_at, t0_anchor_at
                        FROM appeals WHERE id = ?
                        """,
                (rs, n) -> new Round1Row(
                        rs.getObject("id", UUID.class),
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("student_id", UUID.class),
                        rs.getObject("attendance_id", UUID.class),
                        rs.getInt("round"),
                        rs.getString("category"),
                        rs.getString("status"),
                        rs.getString("decided_role"),
                        toInstant(rs.getTimestamp("decided_at")),
                        toInstant(rs.getTimestamp("t0_anchor_at"))),
                appealId).stream().findFirst().orElse(null);
        if (round1 == null || !round1.studentId().equals(studentId)) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        lockStudentEvent(round1.eventId(), studentId);

        // Sai trạng thái chuyển tiếp -> VERSION_CONFLICT (sprint2-contract §6, error-codes.md).
        if (round1.round() != 1
                || AppealCategory.NO_SHOW_WAIVER.name().equals(round1.category())
                || !STATUS_REJECTED.equals(round1.status())
                || !ROLE_CVHT.equals(round1.decidedRole())
                || round1.decidedAt() == null) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT,
                    "Đơn khiếu nại không ở trạng thái cho phép phúc khảo Vòng 2.");
        }

        UUID existingRound2 = findAppealId(round1.eventId(), studentId, 2);
        if (existingRound2 != null) {
            throw alreadySubmitted(existingRound2, 2);
        }

        Instant now = Instant.now(clock);
        Instant deadline = AppealDeadlines.round2Deadline(round1.t0At(), round1.decidedAt());
        if (!AppealDeadlines.isOpen(now, deadline)) {
            throw windowClosed(2, deadline);
        }

        UUID round2Id = UUID.randomUUID();
        try {
            jdbcTemplate.update("""
                    INSERT INTO appeals (id, event_id, student_id, attendance_id, round, assigned_role, parent_appeal_id,
                        category, status, reason, t0_anchor_at, deadline_at, created_at)
                    VALUES (?, ?, ?, ?, 2, 'EVENT_OWNER', ?, ?, 'PENDING', ?, ?, ?, ?)
                    """,
                    round2Id, round1.eventId(), studentId, round1.attendanceId(), round1.id(), round1.category(),
                    reason, Timestamp.from(round1.t0At()), Timestamp.from(deadline), Timestamp.from(now));
        } catch (DuplicateKeyException e) {
            throw alreadySubmitted(null, 2);
        }

        // Giữ tạm dừng tới quyết định cuối: nếu chế tài chưa bị tạm dừng (vd. đã được bỏ tạm dừng sau Vòng 1) thì tạm dừng theo Vòng 2.
        pauseRestriction(studentId, round1.eventId(), round2Id);

        auditAfterCommit(user, "APPEAL_ESCALATED", round2Id, Map.of(
                "eventId", round1.eventId().toString(),
                "round", 2,
                "parentAppealId", round1.id().toString(),
                "category", round1.category()));

        return getOwnAppeal(round2Id, studentId);
    }

    // ------------------------------------------------------------------ Đọc

    @Transactional(readOnly = true)
    public Page<AppealDto> listMine(UUID eventId, String status, Pageable pageable) {
        CurrentUser user = requireStudent();
        if (pageable == null) {
            pageable = Pageable.unpaged();
        }

        StringBuilder where = new StringBuilder(" WHERE ap.student_id = ?");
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

        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM appeals ap" + where, Long.class, params.toArray());

        StringBuilder sql = new StringBuilder(SELECT_APPEAL).append(where)
                .append(" ORDER BY ap.created_at DESC, ap.id DESC");
        List<Object> dataParams = new ArrayList<>(params);
        if (pageable.isPaged()) {
            sql.append(" LIMIT ? OFFSET ?");
            dataParams.add(pageable.getPageSize());
            dataParams.add(pageable.getOffset());
        }
        Instant now = Instant.now(clock);
        List<AppealDto> items = jdbcTemplate.query(sql.toString(), (rs, n) -> mapAppeal(rs, now), dataParams.toArray());
        return new PageImpl<>(items, pageable, total != null ? total : 0L);
    }

    private AppealDto getOwnAppeal(UUID appealId, UUID studentId) {
        Instant now = Instant.now(clock);
        return jdbcTemplate.query(SELECT_APPEAL + " WHERE ap.id = ? AND ap.student_id = ?",
                        (rs, n) -> mapAppeal(rs, now), appealId, studentId)
                .stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private AppealDto mapAppeal(ResultSet rs, Instant now) throws SQLException {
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
                null
        );
    }

    // ------------------------------------------------------------------ Truy vấn hỗ trợ

    private EventRow findVisibleEvent(UUID eventId) {
        // Sinh viên chỉ thấy sự kiện PUBLISHED; DRAFT/CANCELLED trả 404 (A-EVT-02).
        return jdbcTemplate.query("""
                        SELECT id, title, attendance_close_at, noshow_processed_at
                        FROM events WHERE id = ? AND status = 'PUBLISHED'
                        """,
                (rs, n) -> new EventRow(
                        rs.getObject("id", UUID.class),
                        toInstant(rs.getTimestamp("attendance_close_at")),
                        toInstant(rs.getTimestamp("noshow_processed_at"))),
                eventId).stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private String latestRegistrationStatus(UUID eventId, UUID studentId) {
        return jdbcTemplate.query("""
                        SELECT status FROM registrations
                        WHERE event_id = ? AND student_id = ?
                        ORDER BY created_at DESC, id DESC
                        LIMIT 1
                        """,
                (rs, n) -> rs.getString("status"), eventId, studentId).stream().findFirst().orElse(null);
    }

    private UUID findAppealId(UUID eventId, UUID studentId, int round) {
        return jdbcTemplate.query("SELECT id FROM appeals WHERE event_id = ? AND student_id = ? AND round = ?",
                (rs, n) -> rs.getObject("id", UUID.class), eventId, studentId, round).stream().findFirst().orElse(null);
    }

    private boolean attendanceBelongsTo(UUID attendanceId, UUID eventId, UUID studentId) {
        Boolean exists = jdbcTemplate.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM attendances WHERE id = ? AND event_id = ? AND student_id = ?)
                        """, Boolean.class, attendanceId, eventId, studentId);
        return Boolean.TRUE.equals(exists);
    }

    private boolean hasAcceptedAttendance(UUID eventId, UUID studentId) {
        Boolean exists = jdbcTemplate.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM attendances
                                       WHERE event_id = ? AND student_id = ? AND status = 'ACCEPTED')
                        """, Boolean.class, eventId, studentId);
        return Boolean.TRUE.equals(exists);
    }

    private Instant latestRejectedEvidenceReviewedAt(UUID attendanceId, UUID studentId) {
        return jdbcTemplate.query("""
                        SELECT reviewed_at FROM attendance_evidences
                        WHERE attendance_id = ? AND student_id = ?
                          AND reviewed_at IS NOT NULL
                          AND rejection_reason IS NOT NULL
                          AND rejection_reason <> ?
                        ORDER BY reviewed_at DESC, id DESC
                        LIMIT 1
                        """,
                (rs, n) -> toInstant(rs.getTimestamp("reviewed_at")),
                attendanceId, studentId, SUPERSEDED).stream().findFirst().orElse(null);
    }

    private void pauseRestriction(UUID studentId, UUID eventId, UUID appealId) {
        jdbcTemplate.update("""
                UPDATE student_restrictions SET paused_by_appeal_id = ?
                WHERE student_id = ? AND source_event_id = ? AND lifted_at IS NULL AND paused_by_appeal_id IS NULL
                """, appealId, studentId, eventId);
    }

    /** Tuần tự hóa các thao tác khiếu nại của cùng (sự kiện, sinh viên) để kiểm tra trùng chính xác. */
    private void lockStudentEvent(UUID eventId, UUID studentId) {
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                (RowMapper<Object>) (rs, n) -> null,
                "appeal:" + eventId + ":" + studentId);
    }

    // ------------------------------------------------------------------ Tiện ích

    private CurrentUser requireStudent() {
        CurrentUser user = CurrentUserProvider.require();
        if (!user.isStudent()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return user;
    }

    private static String validateReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < REASON_MIN || trimmed.length() > REASON_MAX) {
            throw validation("reason", "Lý do khiếu nại cần từ " + REASON_MIN + " đến " + REASON_MAX + " ký tự.");
        }
        return trimmed;
    }

    private static ApiException validation(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, Map.of("field", field));
    }

    private static ApiException notEligible(AppealCategory category, String reason) {
        return new ApiException(ErrorCode.APPEAL_NOT_ELIGIBLE, ErrorCode.APPEAL_NOT_ELIGIBLE.getDefaultMessage(),
                Map.of("category", category.name(), "reason", reason));
    }

    private static ApiException windowClosed(int round, Instant deadline) {
        return new ApiException(ErrorCode.APPEAL_WINDOW_CLOSED, ErrorCode.APPEAL_WINDOW_CLOSED.getDefaultMessage(),
                Map.of("round", round, "deadlineAt", deadline.toString()));
    }

    private static ApiException alreadySubmitted(UUID appealId, int round) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (appealId != null) {
            details.put("appealId", appealId.toString());
        }
        details.put("round", round);
        return new ApiException(ErrorCode.APPEAL_ALREADY_SUBMITTED,
                ErrorCode.APPEAL_ALREADY_SUBMITTED.getDefaultMessage(), details);
    }

    /** Ghi audit sau khi commit để không có log "SUCCESS" cho giao dịch bị rollback. */
    private void auditAfterCommit(CurrentUser user, String action, UUID appealId, Map<String, Object> details) {
        Runnable write = () -> auditService.record(user.userId(), "STUDENT", action, "APPEAL",
                appealId.toString(), "SUCCESS", null, details);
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

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }

    private record EventRow(UUID id, Instant attendanceCloseAt, Instant noshowProcessedAt) {
    }

    private record Round1Row(UUID id, UUID eventId, UUID studentId, UUID attendanceId, int round, String category,
                             String status, String decidedRole, Instant decidedAt, Instant t0At) {
    }
}
