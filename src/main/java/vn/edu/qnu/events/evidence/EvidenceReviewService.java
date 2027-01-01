package vn.edu.qnu.events.evidence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Business logic for Ban cán sự lớp ({@code CLASS_REPRESENTATIVE}) reviewing student attendance
 * evidences within their actively assigned classes ({@code QE-43} / {@code UC020}).
 *
 * <p>Uses {@link TransactionTemplate} with per-(event, student) PostgreSQL advisory locks and
 * conditional {@code WHERE status = 'PENDING'} updates so concurrent reviewers never overwrite
 * each other ({@code 409 VERSION_CONFLICT}), while keeping {@link AuditService#record} outside
 * the locked DB transaction ({@code ARCH-A06}).
 */
@Service
public class EvidenceReviewService {

    private static final Logger log = LoggerFactory.getLogger(EvidenceReviewService.class);

    static final String ROLE_BCS = "CLASS_REPRESENTATIVE";
    static final String STATUS_PENDING = "PENDING";
    static final String STATUS_ACCEPTED = "ACCEPTED";
    static final String STATUS_REJECTED = "REJECTED";
    static final String ACTION_APPROVE = "EVIDENCE_APPROVE";
    static final String ACTION_REJECT = "EVIDENCE_REJECT";
    static final String TARGET_TYPE = "ATTENDANCE_EVIDENCE";

    static final int REJECT_REASON_MAX_LENGTH = 255;
    static final int APPROVE_NOTE_MAX_LENGTH = 500;
    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 100;

    private static final Set<String> ALLOWED_STATUS_FILTERS = Set.of(
            STATUS_PENDING,
            STATUS_ACCEPTED,
            STATUS_REJECTED
    );

    private final EvidenceReviewRepository reviewRepository;
    private final TransactionTemplate transactionTemplate;
    private final AuditService auditService;
    private final Clock clock;

    public EvidenceReviewService(
            EvidenceReviewRepository reviewRepository,
            TransactionTemplate transactionTemplate,
            AuditService auditService,
            Clock clock
    ) {
        this.reviewRepository = reviewRepository;
        this.transactionTemplate = transactionTemplate;
        this.auditService = auditService;
        this.clock = clock;
    }

    public Page<EvidenceReviewItem> listForCurrentBcs(UUID eventId, String rawStatus, Pageable pageable) {
        CurrentUser bcs = requireBcsUser();
        String normalizedStatus = normalizeStatusFilter(rawStatus);
        Pageable effectivePageable = sanitizePageable(pageable);
        return reviewRepository.findPageByBcsScope(bcs.userId(), eventId, normalizedStatus, effectivePageable);
    }

    public List<ReviewEventOption> listEventOptionsForCurrentBcs() {
        CurrentUser bcs = requireBcsUser();
        return reviewRepository.findEventOptionsByBcsScope(bcs.userId());
    }

    public EvidenceReviewItem approve(UUID evidenceId, ApproveEvidenceRequest request) {
        CurrentUser bcs = requireBcsUser();
        String note = normalizeOptionalNote(request != null ? request.note() : null);
        return decide(bcs, evidenceId, STATUS_ACCEPTED, ACTION_APPROVE, null, note);
    }

    public EvidenceReviewItem reject(UUID evidenceId, RejectEvidenceRequest request) {
        CurrentUser bcs = requireBcsUser();
        String reason = validateRejectReason(request != null ? request.reason() : null);
        return decide(bcs, evidenceId, STATUS_REJECTED, ACTION_REJECT, reason, null);
    }

    private EvidenceReviewItem decide(
            CurrentUser bcs,
            UUID evidenceId,
            String targetStatus,
            String auditAction,
            String rejectionReason,
            String approveNote
    ) {
        EvidenceReviewItem initial = reviewRepository.findItemById(evidenceId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy hồ sơ minh chứng."));

        ReviewDenial denial = findReviewDenial(bcs.userId(), initial);
        if (denial != null) {
            throw deniedDecision(bcs.userId(), auditAction, initial, denial);
        }

        DecisionOutcome outcome = executeDecisionTransaction(
                bcs.userId(),
                initial,
                targetStatus,
                rejectionReason
        );

        if (outcome.denial() != null) {
            throw deniedDecision(bcs.userId(), auditAction, outcome.before(), outcome.denial());
        }

        recordDecisionAudit(bcs.userId(), auditAction, outcome.before(), outcome.after(), approveNote);
        return outcome.after();
    }

    private DecisionOutcome executeDecisionTransaction(
            UUID bcsUserId,
            EvidenceReviewItem initial,
            String targetStatus,
            String rejectionReason
    ) {
        try {
            DecisionOutcome outcome = transactionTemplate.execute(txStatus -> {
                reviewRepository.acquireStudentEventLock(initial.eventId(), initial.studentId());

                EvidenceReviewItem current = reviewRepository.findItemById(initial.id())
                        .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy hồ sơ minh chứng."));

                ReviewDenial denial = findReviewDenial(bcsUserId, current);
                if (denial != null) {
                    return DecisionOutcome.denied(current, denial);
                }

                if (!STATUS_PENDING.equals(current.status()) || current.reviewedAt() != null) {
                    throw new ApiException(
                            ErrorCode.VERSION_CONFLICT,
                            "Hồ sơ minh chứng này đã được xử lý trước đó."
                    );
                }

                if (STATUS_ACCEPTED.equals(targetStatus)
                        && reviewRepository.existsAcceptedAttendance(current.eventId(), current.studentId())) {
                    throw new ApiException(
                            ErrorCode.ALREADY_CHECKED_IN,
                            "Sinh viên đã có điểm danh hợp lệ cho sự kiện này."
                    );
                }

                int attendanceUpdated = reviewRepository.transitionPendingAttendance(
                        current.attendanceId(),
                        targetStatus
                );
                if (attendanceUpdated != 1) {
                    throw new ApiException(
                            ErrorCode.VERSION_CONFLICT,
                            "Hồ sơ minh chứng này đã được xử lý trước đó."
                    );
                }

                Instant reviewedAt = Instant.now(clock);
                int evidenceUpdated = reviewRepository.markEvidenceReviewed(
                        current.id(),
                        bcsUserId,
                        reviewedAt,
                        rejectionReason
                );
                if (evidenceUpdated != 1) {
                    txStatus.setRollbackOnly();
                    throw new ApiException(
                            ErrorCode.VERSION_CONFLICT,
                            "Hồ sơ minh chứng này đã được xử lý trước đó."
                    );
                }

                EvidenceReviewItem updated = reviewRepository.findItemById(current.id())
                        .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_ERROR));

                return DecisionOutcome.decided(current, updated);
            });

            if (outcome == null) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR);
            }
            return outcome;
        } catch (DataIntegrityViolationException ex) {
            if (isAcceptedUniquenessViolation(ex)) {
                throw new ApiException(
                        ErrorCode.ALREADY_CHECKED_IN,
                        "Sinh viên đã có điểm danh hợp lệ cho sự kiện này."
                );
            }
            throw ex;
        }
    }

    private void recordDecisionAudit(
            UUID bcsUserId,
            String action,
            EvidenceReviewItem before,
            EvidenceReviewItem after,
            String approveNote
    ) {
        Map<String, Object> beforeSnapshot = snapshotOf(before, null);
        Map<String, Object> afterSnapshot = snapshotOf(after, approveNote);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", after.eventId().toString());
        details.put("attendanceId", after.attendanceId().toString());
        details.put("studentId", after.studentId().toString());
        details.put("isProxy", after.isProxy());
        details.put("before", beforeSnapshot);
        details.put("after", afterSnapshot);

        try {
            auditService.record(
                    bcsUserId,
                    ROLE_BCS,
                    action,
                    TARGET_TYPE,
                    after.id().toString(),
                    "SUCCESS",
                    null,
                    details
            );
        } catch (RuntimeException ex) {
            log.error(
                    "Failed to persist audit log for evidence decision action={} evidenceId={} actorId={}",
                    action,
                    after.id(),
                    bcsUserId,
                    ex
            );
        }
    }

    private ReviewDenial findReviewDenial(UUID bcsUserId, EvidenceReviewItem target) {
        if (bcsUserId.equals(target.studentId())) {
            return ReviewDenial.SELF_REVIEW_NOT_ALLOWED;
        }
        return reviewRepository.hasActiveBcsAssignment(bcsUserId, target.classId())
                ? null
                : ReviewDenial.OUTSIDE_CLASS_SCOPE;
    }

    private ApiException deniedDecision(
            UUID bcsUserId, String action, EvidenceReviewItem target, ReviewDenial denial
    ) {
        recordDeniedAudit(bcsUserId, action, target, denial);
        return new ApiException(ErrorCode.FORBIDDEN, denial.message);
    }

    private void recordDeniedAudit(UUID bcsUserId, String action, EvidenceReviewItem target, ReviewDenial denial) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", target.eventId().toString());
        details.put("attendanceId", target.attendanceId().toString());
        details.put("studentId", target.studentId().toString());
        details.put("studentClassId", target.classId() != null ? target.classId().toString() : null);
        details.put("denialReason", denial.name());

        try {
            auditService.record(
                    bcsUserId,
                    ROLE_BCS,
                    action,
                    TARGET_TYPE,
                    target.id().toString(),
                    "DENIED",
                    ErrorCode.FORBIDDEN.name(),
                    details
            );
        } catch (RuntimeException ex) {
            log.error(
                    "Failed to persist denied audit log for action={} evidenceId={} actorId={}",
                    action,
                    target.id(),
                    bcsUserId,
                    ex
            );
        }
    }

    private static Map<String, Object> snapshotOf(EvidenceReviewItem item, String approveNote) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("status", item.status());
        snapshot.put("reviewedBy", item.reviewedById() != null ? item.reviewedById().toString() : null);
        snapshot.put("reviewedAt", item.reviewedAt() != null ? item.reviewedAt().toString() : null);
        snapshot.put("rejectionReason", item.rejectionReason());
        if (approveNote != null) {
            snapshot.put("note", approveNote);
        }
        return snapshot;
    }

    private static CurrentUser requireBcsUser() {
        CurrentUser user = CurrentUserProvider.require();
        if (!user.isClassRepresentative()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return user;
    }

    private static String normalizeStatusFilter(String rawStatus) {
        if (rawStatus == null || rawStatus.isBlank()) {
            return null;
        }
        String normalized = rawStatus.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_STATUS_FILTERS.contains(normalized)) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Trạng thái lọc minh chứng không hợp lệ.",
                    Map.of("fields", Map.of("status", "Trạng thái phải là PENDING, ACCEPTED hoặc REJECTED."))
            );
        }
        return normalized;
    }

    private static Pageable sanitizePageable(Pageable pageable) {
        if (pageable == null || pageable.isUnpaged()) {
            return PageRequest.of(0, DEFAULT_PAGE_SIZE);
        }
        int page = Math.max(0, pageable.getPageNumber());
        int size = pageable.getPageSize();
        if (size <= 0) {
            size = DEFAULT_PAGE_SIZE;
        } else if (size > MAX_PAGE_SIZE) {
            size = MAX_PAGE_SIZE;
        }
        return PageRequest.of(page, size);
    }

    private static String normalizeOptionalNote(String rawNote) {
        if (rawNote == null) {
            return null;
        }
        String trimmed = rawNote.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > APPROVE_NOTE_MAX_LENGTH) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Ghi chú duyệt không hợp lệ.",
                    Map.of("fields", Map.of("note", "Ghi chú không được vượt quá 500 ký tự."))
            );
        }
        return trimmed;
    }

    private static String validateRejectReason(String rawReason) {
        String trimmed = rawReason != null ? rawReason.trim() : "";
        if (trimmed.isEmpty()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Lý do từ chối minh chứng là bắt buộc.",
                    Map.of("fields", Map.of("reason", "Vui lòng nhập lý do từ chối (1–255 ký tự)."))
            );
        }
        if (trimmed.length() > REJECT_REASON_MAX_LENGTH) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Lý do từ chối minh chứng vượt quá độ dài cho phép.",
                    Map.of("fields", Map.of("reason", "Lý do từ chối không được vượt quá 255 ký tự."))
            );
        }
        return trimmed;
    }

    private static boolean isAcceptedUniquenessViolation(DataIntegrityViolationException ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            String message = cursor.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("uq_attendances_valid")) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private enum ReviewDenial {
        SELF_REVIEW_NOT_ALLOWED("Bạn không thể duyệt hoặc từ chối minh chứng điểm danh của chính mình."),
        OUTSIDE_CLASS_SCOPE("Bạn không có quyền duyệt minh chứng của sinh viên ngoài lớp được phân công.");

        private final String message;

        ReviewDenial(String message) {
            this.message = message;
        }
    }

    private record DecisionOutcome(
            ReviewDenial denial,
            EvidenceReviewItem before,
            EvidenceReviewItem after
    ) {
        static DecisionOutcome denied(EvidenceReviewItem current, ReviewDenial denial) {
            return new DecisionOutcome(denial, current, null);
        }

        static DecisionOutcome decided(EvidenceReviewItem before, EvidenceReviewItem after) {
            return new DecisionOutcome(null, before, after);
        }
    }
}
