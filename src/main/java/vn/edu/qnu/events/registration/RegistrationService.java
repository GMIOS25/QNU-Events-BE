package vn.edu.qnu.events.registration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.UserStatus;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.EventPoolRow;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.EventPreconditionSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.LockedEventSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.RegistrationRow;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class RegistrationService {

    private static final Logger log = LoggerFactory.getLogger(RegistrationService.class);
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 100;
    private static final int MAX_REQUEST_ID_LENGTH = 64;

    private final RegistrationRepository registrationRepository;
    private final RegistrationAllocationStore allocationStore;
    private final RegistrationIdempotencyCache idempotencyCache;
    private final AppUserRepository appUserRepository;
    private final AuditService auditService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public RegistrationService(
            RegistrationRepository registrationRepository,
            RegistrationAllocationStore allocationStore,
            RegistrationIdempotencyCache idempotencyCache,
            AppUserRepository appUserRepository,
            AuditService auditService,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.registrationRepository = registrationRepository;
        this.allocationStore = allocationStore;
        this.idempotencyCache = idempotencyCache;
        this.appUserRepository = appUserRepository;
        this.auditService = auditService;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public RegistrationResponse register(UUID eventId) {
        return register(eventId, null, null);
    }

    public RegistrationResponse register(UUID eventId, String idempotencyKey, String traceId) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("STUDENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        String normalizedKey = normalizeAndValidateIdempotencyKey(idempotencyKey);
        String effectiveTraceId = normalizeTraceId(traceId);
        UUID studentId = currentUser.userId();

        // Kiểm tra tiền điều kiện và các nhánh replay chỉ đọc TRƯỚC khi khóa events FOR UPDATE,
        // đảm bảo warm cache và cold path thống nhất điều kiện và tránh giữ lock vô ích.
        AppUser student = appUserRepository.findById(studentId)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
        if (student.getStatus() != UserStatus.ACTIVE) {
            throw rejectAndAudit(eventId, studentId, ErrorCode.FORBIDDEN, normalizedKey, effectiveTraceId);
        }

        EventPreconditionSnapshot eventSnapshot = allocationStore.findEventPreconditionSnapshot(eventId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (eventSnapshot.status() != EventStatus.PUBLISHED) {
            throw rejectAndAudit(eventId, studentId, ErrorCode.EVENT_NOT_PUBLISHED, normalizedKey, effectiveTraceId);
        }
        Instant preCheckNow = Instant.now(clock);
        if (eventSnapshot.registrationClosedEarly() || preCheckNow.isAfter(eventSnapshot.registrationDeadline())) {
            throw rejectAndAudit(eventId, studentId, ErrorCode.REGISTRATION_CLOSED, normalizedKey, effectiveTraceId);
        }

        if (normalizedKey != null) {
            Optional<UUID> cachedRegistrationId = idempotencyCache.get(eventId, studentId, normalizedKey);
            if (cachedRegistrationId.isPresent()) {
                Optional<RegistrationRow> currentRow = allocationStore.findRegistrationById(cachedRegistrationId.get());
                if (currentRow.isPresent()) {
                    return toReplayResponse(currentRow.get());
                }
                idempotencyCache.remove(eventId, studentId, normalizedKey);
            }
            Optional<UUID> existingId = allocationStore.findRegistrationIdByIdempotencyKey(eventId, studentId, normalizedKey);
            if (existingId.isPresent()) {
                Optional<RegistrationRow> existingRow = allocationStore.findRegistrationById(existingId.get());
                if (existingRow.isPresent()) {
                    idempotencyCache.put(eventId, studentId, normalizedKey, existingRow.get().id());
                    return toReplayResponse(existingRow.get());
                }
            }
        }

        Optional<RegistrationRow> activeRow = allocationStore.findActiveRegistration(eventId, studentId);
        if (activeRow.isPresent()) {
            if (normalizedKey != null) {
                idempotencyCache.put(eventId, studentId, normalizedKey, activeRow.get().id());
            }
            return toReplayResponse(activeRow.get());
        }

        // Chạy toàn bộ thao tác DB ghi trong TransactionTemplate riêng để giải phóng connection #1
        // TRƯỚC khi gọi auditService.record (REQUIRES_NEW), tránh nghẽn HikariCP pool (A-QE8-01).
        RegisterOutcome outcome = transactionTemplate.execute(status ->
                executeRegisterTransaction(eventId, student, normalizedKey)
        );

        if (outcome == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        if (normalizedKey != null && outcome.response() != null && outcome.cacheable()) {
            idempotencyCache.put(eventId, studentId, normalizedKey, outcome.response().id());
        }

        if (outcome.audit() != null) {
            recordAudit(studentId, outcome.audit(), effectiveTraceId);
        }

        if (outcome.error() != null) {
            throw outcome.error();
        }

        return outcome.response();
    }

    private RegisterOutcome executeRegisterTransaction(UUID eventId, AppUser student, String normalizedKey) {
        UUID studentId = student.getId();
        LockedEventSnapshot event = allocationStore.lockEventForRegistration(eventId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        if (event.status() != EventStatus.PUBLISHED) {
            return rejected(eventId, ErrorCode.EVENT_NOT_PUBLISHED, normalizedKey);
        }

        Instant now = Instant.now(clock);
        if (event.registrationClosedEarly() || now.isAfter(event.registrationDeadline())) {
            return rejected(eventId, ErrorCode.REGISTRATION_CLOSED, normalizedKey);
        }

        if (normalizedKey != null) {
            Optional<UUID> cacheHit = idempotencyCache.get(eventId, studentId, normalizedKey);
            if (cacheHit.isPresent()) {
                Optional<RegistrationRow> currentRow = allocationStore.findRegistrationById(cacheHit.get());
                if (currentRow.isPresent()) {
                    return RegisterOutcome.replay(toReplayResponse(currentRow.get()));
                }
                idempotencyCache.remove(eventId, studentId, normalizedKey);
            }
        }

        Optional<RegistrationRow> active = allocationStore.lockActiveRegistration(eventId, studentId);
        if (active.isPresent()) {
            return RegisterOutcome.replay(toReplayResponse(active.get()));
        }

        if (allocationStore.hasActiveRestriction(studentId, now)) {
            return rejected(eventId, ErrorCode.STUDENT_PENALIZED, normalizedKey);
        }

        if (student.getClassId() == null || !allocationStore.isClassInEventAudience(eventId, student.getClassId())) {
            return rejected(eventId, ErrorCode.NOT_IN_AUDIENCE, normalizedKey);
        }

        List<EventPoolRow> pools = allocationStore.lockEventPools(eventId);
        if (pools.isEmpty()) {
            return allocateWithoutPools(event, studentId, now, normalizedKey);
        }
        return allocateWithPools(event, studentId, student.getClassId(), pools, now, normalizedKey);
    }

    private RegisterOutcome allocateWithoutPools(
            LockedEventSnapshot event,
            UUID studentId,
            Instant now,
            String normalizedKey
    ) {
        UUID eventId = event.id();
        UUID newRegistrationId = UUID.randomUUID();

        if (event.registeredCount() < event.quotaTotal()
                && allocationStore.incrementEventRegisteredCount(eventId) == 1) {
            allocationStore.insertRegistration(
                    newRegistrationId,
                    eventId,
                    studentId,
                    RegistrationStatus.REGISTERED,
                    null,
                    null,
                    null,
                    now
            );
            RegistrationResponse response = new RegistrationResponse(
                    newRegistrationId,
                    RegistrationStatus.REGISTERED.name(),
                    null,
                    null,
                    null,
                    false
            );
            return RegisterOutcome.created(response, successAudit(newRegistrationId, eventId, RegistrationStatus.REGISTERED, null, null, normalizedKey));
        }

        long waitOrder = allocationStore.allocateNextWaitOrder(eventId);
        allocationStore.insertRegistration(
                newRegistrationId,
                eventId,
                studentId,
                RegistrationStatus.WAITING_LIST,
                null,
                now,
                waitOrder,
                now
        );
        int waitPosition = allocationStore.computeWaitPosition(eventId, null, waitOrder);
        RegistrationResponse response = new RegistrationResponse(
                newRegistrationId,
                RegistrationStatus.WAITING_LIST.name(),
                null,
                waitOrder,
                waitPosition,
                false
        );
        return RegisterOutcome.created(response, successAudit(newRegistrationId, eventId, RegistrationStatus.WAITING_LIST, null, waitOrder, normalizedKey));
    }

    private RegisterOutcome allocateWithPools(
            LockedEventSnapshot event,
            UUID studentId,
            UUID classId,
            List<EventPoolRow> pools,
            Instant now,
            String normalizedKey
    ) {
        UUID eventId = event.id();
        Optional<EventPoolMatcher.StudentScopeProfile> profileOpt = allocationStore.findStudentScopeProfile(studentId, classId);
        if (profileOpt.isEmpty()) {
            return rejected(eventId, ErrorCode.NOT_IN_AUDIENCE, normalizedKey);
        }

        EventPoolMatcher.StudentScopeProfile profile = profileOpt.get();
        List<EventPoolRow> matchingPools = pools.stream()
                .filter(pool -> EventPoolMatcher.matches(pool, profile))
                .toList();

        if (matchingPools.isEmpty()) {
            return rejected(eventId, ErrorCode.NOT_IN_AUDIENCE, normalizedKey);
        }

        EventPoolRow firstMatching = matchingPools.get(0);
        EventPoolRow targetWaitlistPool = firstMatching;

        for (EventPoolRow pool : matchingPools) {
            if (event.registeredCount() >= event.quotaTotal()) {
                // Rule A5: quota_total đã đầy -> xếp vào WAITING_LIST
                break;
            }

            boolean reserved = pool.reservedUntil() != null && now.isBefore(pool.reservedUntil());
            boolean available = !reserved && pool.used() < pool.capacity();

            if (available) {
                if (allocationStore.incrementPoolUsed(pool.id()) == 1) {
                    if (allocationStore.incrementEventRegisteredCount(eventId) == 1) {
                        UUID newRegistrationId = UUID.randomUUID();
                        allocationStore.insertRegistration(
                                newRegistrationId,
                                eventId,
                                studentId,
                                RegistrationStatus.REGISTERED,
                                pool.id(),
                                null,
                                null,
                                now
                        );
                        RegistrationResponse response = new RegistrationResponse(
                                newRegistrationId,
                                RegistrationStatus.REGISTERED.name(),
                                pool.id(),
                                null,
                                null,
                                false
                        );
                        return RegisterOutcome.created(
                                response,
                                successAudit(newRegistrationId, eventId, RegistrationStatus.REGISTERED, pool.id(), null, normalizedKey)
                        );
                    }
                    // Rule A5 / C4 defensive guard: release claimed pool seat if event quota_total increment fails
                    allocationStore.decrementPoolUsed(pool.id());
                    break;
                }
            }

            if (!pool.allowOverflow() || pool.mandatory()) {
                // Rule A3: không cho mượn chỗ -> dừng tại đúng pool này và vào WAITING_LIST của pool đó
                targetWaitlistPool = pool;
                break;
            }
        }

        UUID newRegistrationId = UUID.randomUUID();
        long waitOrder = allocationStore.allocateNextWaitOrder(eventId);
        allocationStore.insertRegistration(
                newRegistrationId,
                eventId,
                studentId,
                RegistrationStatus.WAITING_LIST,
                targetWaitlistPool.id(),
                now,
                waitOrder,
                now
        );
        int waitPosition = allocationStore.computeWaitPosition(eventId, targetWaitlistPool.id(), waitOrder);
        RegistrationResponse response = new RegistrationResponse(
                newRegistrationId,
                RegistrationStatus.WAITING_LIST.name(),
                targetWaitlistPool.id(),
                waitOrder,
                waitPosition,
                false
        );
        return RegisterOutcome.created(
                response,
                successAudit(newRegistrationId, eventId, RegistrationStatus.WAITING_LIST, targetWaitlistPool.id(), waitOrder, normalizedKey)
        );
    }

    @Transactional(readOnly = true)
    public MyRegistrationResponse getMyRegistration(UUID eventId) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("STUDENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        Registration reg = registrationRepository.findActiveByEventAndStudent(eventId, currentUser.userId())
                .or(() -> registrationRepository.findLatestByEventAndStudent(eventId, currentUser.userId()))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        Integer waitPosition = null;
        if (reg.getStatus() == RegistrationStatus.WAITING_LIST && reg.getWaitOrder() != null) {
            waitPosition = allocationStore.computeWaitPosition(eventId, reg.getPoolId(), reg.getWaitOrder());
        }

        return new MyRegistrationResponse(
                reg.getId(),
                reg.getStatus().name(),
                reg.getPoolId(),
                reg.getWaitOrder(),
                waitPosition,
                reg.getWaitingAt(),
                reg.getCreatedAt()
        );
    }

    private ApiException rejectAndAudit(
            UUID eventId,
            UUID studentId,
            ErrorCode errorCode,
            String normalizedKey,
            String effectiveTraceId
    ) {
        RegisterOutcome outcome = rejected(eventId, errorCode, normalizedKey);
        recordAudit(studentId, outcome.audit(), effectiveTraceId);
        return outcome.error();
    }

    private void recordAudit(UUID studentId, AuditPayload audit, String effectiveTraceId) {
        try {
            auditService.record(
                    studentId,
                    "STUDENT",
                    audit.action(),
                    audit.targetType(),
                    audit.targetId(),
                    audit.outcome(),
                    audit.reasonCode(),
                    audit.details(),
                    effectiveTraceId
            );
        } catch (RuntimeException ex) {
            log.error(
                    "Không thể ghi audit sau khi xử lý đăng ký [action={}, targetType={}, targetId={}, traceId={}]: {}",
                    audit.action(),
                    audit.targetType(),
                    audit.targetId(),
                    effectiveTraceId,
                    ex.getMessage()
            );
        }
    }

    private RegistrationResponse toReplayResponse(RegistrationRow row) {
        Integer waitPosition = null;
        if (row.status() == RegistrationStatus.WAITING_LIST && row.waitOrder() != null) {
            waitPosition = allocationStore.computeWaitPosition(row.eventId(), row.poolId(), row.waitOrder());
        }
        return new RegistrationResponse(
                row.id(),
                row.status().name(),
                row.poolId(),
                row.waitOrder(),
                waitPosition,
                true
        );
    }

    private static RegisterOutcome rejected(UUID eventId, ErrorCode errorCode, String normalizedKey) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", eventId.toString());
        if (normalizedKey != null) {
            details.put("idempotencyKey", normalizedKey);
        }
        return RegisterOutcome.rejected(
                new ApiException(errorCode),
                new AuditPayload(
                        "REGISTRATION_REJECTED",
                        "EVENT",
                        eventId.toString(),
                        "REJECTED",
                        errorCode.name(),
                        details
                )
        );
    }

    private static AuditPayload successAudit(
            UUID registrationId,
            UUID eventId,
            RegistrationStatus status,
            UUID poolId,
            Long waitOrder,
            String normalizedKey
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", eventId.toString());
        details.put("status", status.name());
        if (poolId != null) {
            details.put("poolId", poolId.toString());
        }
        if (waitOrder != null) {
            details.put("waitOrder", waitOrder);
        }
        if (normalizedKey != null) {
            details.put("idempotencyKey", normalizedKey);
        }
        return new AuditPayload(
                "REGISTRATION_CREATE",
                "REGISTRATION",
                registrationId.toString(),
                "SUCCESS",
                null,
                details
        );
    }

    private static String normalizeAndValidateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null) {
            return null;
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Header Idempotency-Key phải có độ dài từ 1 đến 100 ký tự."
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

    private record AuditPayload(
            String action,
            String targetType,
            String targetId,
            String outcome,
            String reasonCode,
            Map<String, Object> details
    ) {
    }

    private record RegisterOutcome(
            RegistrationResponse response,
            ApiException error,
            AuditPayload audit,
            boolean cacheable
    ) {
        static RegisterOutcome created(RegistrationResponse response, AuditPayload audit) {
            return new RegisterOutcome(response, null, audit, true);
        }

        static RegisterOutcome replay(RegistrationResponse response) {
            return new RegisterOutcome(response, null, null, true);
        }

        static RegisterOutcome rejected(ApiException error, AuditPayload audit) {
            return new RegisterOutcome(null, error, audit, false);
        }
    }
}
