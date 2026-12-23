package vn.edu.qnu.events.registration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.registration.StudentRestrictionStore.RestrictionRecord;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Student No-show restriction query ({@code GET /api/v1/me/restrictions})
 * and manual lifting service for {@code EVENT_OWNER} ({@code QE-14} / {@code POST /api/v1/restrictions/{id}/lift}).
 */
@Service
public class StudentRestrictionService {

    static final int MAX_LIFT_REASON_LENGTH = 500;
    static final String ACTION_RESTRICTION_LIFT = "RESTRICTION_LIFT";
    static final String TARGET_TYPE_RESTRICTION = "STUDENT_RESTRICTION";
    private static final String ACTOR_ROLE = "EVENT_OWNER";
    private static final String STUDENT_ROLE = "STUDENT";
    private static final int MAX_REQUEST_ID_LENGTH = 64;

    private static final Logger log = LoggerFactory.getLogger(StudentRestrictionService.class);

    private final StudentRestrictionStore store;
    private final AuditService auditService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public StudentRestrictionService(
            StudentRestrictionStore store,
            AuditService auditService,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.store = store;
        this.auditService = auditService;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Trả về danh sách chế tài {@code ACTIVE} hoặc {@code PAUSED} hiện hành của sinh viên đang đăng nhập
     * theo đồng hồ server ({@code R9}). Không ghi audit khi đọc.
     */
    @Transactional(readOnly = true)
    public List<StudentRestrictionDto> listMyActiveOrPaused() {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole(STUDENT_ROLE)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        Instant now = Instant.now(clock);
        return store.findActiveOrPausedByStudentId(currentUser.userId(), now).stream()
                .map(record -> toDto(record, now))
                .filter(dto -> "ACTIVE".equals(dto.status()) || "PAUSED".equals(dto.status()))
                .toList();
    }

    public StudentRestrictionDto lift(UUID restrictionId, LiftRestrictionRequest request, String traceId) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole(ACTOR_ROLE)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        String effectiveTraceId = normalizeTraceId(traceId);
        RestrictionRecord initial = store.findRestrictionById(restrictionId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        if (!initial.sourceEventOwnerId().equals(currentUser.userId())) {
            recordAuditSafely(
                    currentUser.userId(),
                    restrictionId,
                    "DENIED",
                    ErrorCode.FORBIDDEN.name(),
                    Map.of(
                            "studentId", initial.studentId().toString(),
                            "sourceEventId", initial.sourceEventId().toString()
                    ),
                    effectiveTraceId
            );
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        String normalizedReason = normalizeAndValidateReason(request != null ? request.reason() : null);

        LiftOutcome outcome = transactionTemplate.execute(status ->
                executeLiftTransaction(restrictionId, initial, currentUser.userId(), normalizedReason)
        );
        if (outcome == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        if (outcome.outcomeType() == OutcomeType.NOT_FOUND) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }

        if (outcome.outcomeType() == OutcomeType.DENIED) {
            recordAuditSafely(
                    currentUser.userId(),
                    restrictionId,
                    "DENIED",
                    ErrorCode.FORBIDDEN.name(),
                    outcome.auditDetails(),
                    effectiveTraceId
            );
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        if (outcome.outcomeType() == OutcomeType.REJECTED) {
            recordAuditSafely(
                    currentUser.userId(),
                    restrictionId,
                    "REJECTED",
                    ErrorCode.VERSION_CONFLICT.name(),
                    outcome.auditDetails(),
                    effectiveTraceId
            );
            throw outcome.error();
        }

        recordAuditSafely(
                currentUser.userId(),
                restrictionId,
                "SUCCESS",
                null,
                outcome.auditDetails(),
                effectiveTraceId
        );
        return outcome.dto();
    }

    private LiftOutcome executeLiftTransaction(
            UUID restrictionId,
            RestrictionRecord initial,
            UUID ownerId,
            String normalizedReason
    ) {
        store.acquireAppealLock(initial.sourceEventId(), initial.studentId());

        RestrictionRecord locked = store.lockRestrictionById(restrictionId).orElse(null);
        if (locked == null) {
            return LiftOutcome.notFound();
        }

        if (!locked.sourceEventOwnerId().equals(ownerId)) {
            return LiftOutcome.denied(Map.of(
                    "studentId", locked.studentId().toString(),
                    "sourceEventId", locked.sourceEventId().toString()
            ));
        }

        Instant now = Instant.now(clock);
        String currentStatus = StudentRestrictionDto.resolveStatus(
                locked.bannedUntil(),
                locked.pausedByAppealId(),
                locked.liftedAt(),
                now
        );

        if ("LIFTED".equals(currentStatus) || "EXPIRED".equals(currentStatus)) {
            Map<String, Object> errorDetails = Map.of("status", currentStatus);
            Map<String, Object> auditDetails = new LinkedHashMap<>();
            auditDetails.put("studentId", locked.studentId().toString());
            auditDetails.put("sourceEventId", locked.sourceEventId().toString());
            auditDetails.put("currentStatus", currentStatus);
            return LiftOutcome.rejected(
                    new ApiException(ErrorCode.VERSION_CONFLICT, "Chế tài này không còn ở trạng thái cho phép gỡ.", errorDetails),
                    auditDetails
            );
        }

        if (store.markRestrictionLifted(restrictionId, ownerId, normalizedReason, now) != 1) {
            Map<String, Object> errorDetails = Map.of("status", "LIFTED");
            Map<String, Object> auditDetails = new LinkedHashMap<>();
            auditDetails.put("studentId", locked.studentId().toString());
            auditDetails.put("sourceEventId", locked.sourceEventId().toString());
            auditDetails.put("currentStatus", "LIFTED");
            return LiftOutcome.rejected(
                    new ApiException(ErrorCode.VERSION_CONFLICT, "Chế tài này đã được gỡ trước đó.", errorDetails),
                    auditDetails
            );
        }

        RestrictionRecord after = new RestrictionRecord(
                locked.id(),
                locked.studentId(),
                locked.sourceEventId(),
                locked.sourceEventTitle(),
                locked.sourceEventOwnerId(),
                locked.bannedUntil(),
                null,
                ownerId,
                normalizedReason,
                now,
                locked.createdAt()
        );

        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("studentId", locked.studentId().toString());
        auditDetails.put("sourceEventId", locked.sourceEventId().toString());
        auditDetails.put("before", snapshotOf(locked, currentStatus));
        auditDetails.put("after", snapshotOf(after, "LIFTED"));
        return LiftOutcome.lifted(toDto(after, now), auditDetails);
    }

    private static StudentRestrictionDto toDto(RestrictionRecord record, Instant now) {
        String status = StudentRestrictionDto.resolveStatus(
                record.bannedUntil(),
                record.pausedByAppealId(),
                record.liftedAt(),
                now
        );
        return new StudentRestrictionDto(
                record.id(),
                record.studentId(),
                record.sourceEventId(),
                record.sourceEventTitle(),
                record.bannedUntil(),
                status,
                record.pausedByAppealId(),
                record.liftedBy(),
                record.liftedReason(),
                record.liftedAt(),
                record.createdAt()
        );
    }

    private static Map<String, Object> snapshotOf(RestrictionRecord record, String status) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("status", status);
        snapshot.put("bannedUntil", record.bannedUntil().toString());
        if (record.pausedByAppealId() != null) {
            snapshot.put("pausedByAppealId", record.pausedByAppealId().toString());
        }
        if (record.liftedAt() != null) {
            snapshot.put("liftedAt", record.liftedAt().toString());
        }
        if (record.liftedBy() != null) {
            snapshot.put("liftedBy", record.liftedBy().toString());
        }
        if (record.liftedReason() != null) {
            snapshot.put("liftedReason", record.liftedReason());
        }
        return snapshot;
    }

    static String normalizeAndValidateReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_LIFT_REASON_LENGTH) {
            String message = "Lý do gỡ hạn chế phải từ 1 đến " + MAX_LIFT_REASON_LENGTH + " ký tự.";
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    message,
                    Map.of("fields", Map.of("reason", message))
            );
        }
        return trimmed;
    }

    private static String normalizeTraceId(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            return UUID.randomUUID().toString();
        }
        String trimmed = traceId.trim();
        if (trimmed.length() > MAX_REQUEST_ID_LENGTH) {
            return trimmed.substring(0, MAX_REQUEST_ID_LENGTH);
        }
        return trimmed;
    }

    private void recordAuditSafely(
            UUID actorId,
            UUID restrictionId,
            String outcome,
            String reasonCode,
            Map<String, Object> details,
            String traceId
    ) {
        try {
            auditService.record(
                    actorId,
                    ACTOR_ROLE,
                    ACTION_RESTRICTION_LIFT,
                    TARGET_TYPE_RESTRICTION,
                    restrictionId.toString(),
                    outcome,
                    reasonCode,
                    details,
                    traceId
            );
        } catch (RuntimeException ex) {
            log.error(
                    "Không thể ghi audit sau khi xử lý gỡ chế tài [restrictionId={}, outcome={}, traceId={}]: {}",
                    restrictionId,
                    outcome,
                    traceId,
                    ex.getMessage()
            );
        }
    }

    private enum OutcomeType {
        LIFTED,
        REJECTED,
        DENIED,
        NOT_FOUND
    }

    private record LiftOutcome(
            OutcomeType outcomeType,
            StudentRestrictionDto dto,
            ApiException error,
            Map<String, Object> auditDetails
    ) {
        static LiftOutcome lifted(StudentRestrictionDto dto, Map<String, Object> auditDetails) {
            return new LiftOutcome(OutcomeType.LIFTED, dto, null, auditDetails);
        }

        static LiftOutcome rejected(ApiException error, Map<String, Object> auditDetails) {
            return new LiftOutcome(OutcomeType.REJECTED, null, error, auditDetails);
        }

        static LiftOutcome denied(Map<String, Object> auditDetails) {
            return new LiftOutcome(OutcomeType.DENIED, null, null, auditDetails);
        }

        static LiftOutcome notFound() {
            return new LiftOutcome(OutcomeType.NOT_FOUND, null, null, Map.of());
        }
    }
}
