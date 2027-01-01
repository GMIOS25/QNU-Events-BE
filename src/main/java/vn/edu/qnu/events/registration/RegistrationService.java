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
import vn.edu.qnu.events.outbox.OutboxPublisher;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.ActiveRestrictionSummary;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.EventPoolRow;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.EventPreconditionSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.InLockContext;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.LockedEventForCancelSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.LockedEventSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.PreconditionContext;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.RegistrationRow;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.WaitlistInsertResult;
import vn.edu.qnu.events.registration.RegistrationIdempotencyCache.Operation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class RegistrationService {

    private static final Logger log = LoggerFactory.getLogger(RegistrationService.class);
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 100;
    private static final int MAX_REQUEST_ID_LENGTH = 64;
    private static final Duration CANCELLATION_CUTOFF = Duration.ofHours(12);
    private static final String NOTIFY_WAITLIST_PROMOTED = "NOTIFY_WAITLIST_PROMOTED";

    private final RegistrationRepository registrationRepository;
    private final RegistrationAllocationStore allocationStore;
    private final RegistrationIdempotencyCache idempotencyCache;
    private final AppUserRepository appUserRepository;
    private final AuditService auditService;
    private final OutboxPublisher outboxPublisher;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public RegistrationService(
            RegistrationRepository registrationRepository,
            RegistrationAllocationStore allocationStore,
            RegistrationIdempotencyCache idempotencyCache,
            AppUserRepository appUserRepository,
            AuditService auditService,
            OutboxPublisher outboxPublisher,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.registrationRepository = registrationRepository;
        this.allocationStore = allocationStore;
        this.idempotencyCache = idempotencyCache;
        this.appUserRepository = appUserRepository;
        this.auditService = auditService;
        this.outboxPublisher = outboxPublisher;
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

        Instant preCheckNow = Instant.now(clock);
        PreconditionContext precondition = allocationStore
                .findPreconditionContext(eventId, studentId, student.getClassId(), preCheckNow)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (precondition.status() != EventStatus.PUBLISHED) {
            throw rejectAndAudit(eventId, studentId, ErrorCode.EVENT_NOT_PUBLISHED, normalizedKey, effectiveTraceId);
        }
        if (precondition.registrationClosedEarly() || preCheckNow.isAfter(precondition.registrationDeadline())) {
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

        if (precondition.activeRestriction() != null) {
            throw rejectAndAudit(
                    eventId,
                    studentId,
                    ErrorCode.STUDENT_PENALIZED,
                    normalizedKey,
                    effectiveTraceId,
                    restrictionDetails(precondition.activeRestriction())
            );
        }
        if (student.getClassId() == null || !precondition.inAudience()) {
            throw rejectAndAudit(eventId, studentId, ErrorCode.NOT_IN_AUDIENCE, normalizedKey, effectiveTraceId);
        }

        EventPoolMatcher.StudentScopeProfile preloadedProfile = null;
        if (precondition.hasPools()) {
            preloadedProfile = allocationStore.findStudentScopeProfile(studentId, student.getClassId()).orElse(null);
        }
        EventPoolMatcher.StudentScopeProfile scopeProfileForTx = preloadedProfile;

        // Chạy toàn bộ thao tác DB ghi trong TransactionTemplate riêng để giải phóng connection #1
        // TRƯỚC khi gọi auditService.record (REQUIRES_NEW), tránh nghẽn HikariCP pool (A-QE8-01).
        RegisterOutcome outcome = transactionTemplate.execute(status ->
                executeRegisterTransaction(eventId, student, normalizedKey, scopeProfileForTx)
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

    private RegisterOutcome executeRegisterTransaction(
            UUID eventId,
            AppUser student,
            String normalizedKey,
            EventPoolMatcher.StudentScopeProfile preloadedProfile
    ) {
        UUID studentId = student.getId();
        // Acquire exclusive row lock on events first (single lock path), then read auxiliary tables
        // in a separate statement so PostgreSQL Read Committed takes a fresh post-lock snapshot (no EPQ stale reads).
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

        InLockContext context = allocationStore.findInLockContext(eventId, studentId, student.getClassId(), now);

        if (context.activeRegistration() != null) {
            return RegisterOutcome.replay(toReplayResponse(context.activeRegistration()));
        }

        if (context.activeRestriction() != null) {
            return rejected(
                    eventId,
                    ErrorCode.STUDENT_PENALIZED,
                    normalizedKey,
                    restrictionDetails(context.activeRestriction())
            );
        }

        if (student.getClassId() == null || !context.inAudience()) {
            return rejected(eventId, ErrorCode.NOT_IN_AUDIENCE, normalizedKey);
        }

        if (!context.hasPools()) {
            return allocateWithoutPools(event, studentId, now, normalizedKey);
        }

        List<EventPoolRow> pools = allocationStore.lockEventPools(eventId);
        if (pools.isEmpty()) {
            return allocateWithoutPools(event, studentId, now, normalizedKey);
        }
        return allocateWithPools(event, studentId, student.getClassId(), pools, preloadedProfile, now, normalizedKey);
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
                && allocationStore.claimSeatWithoutPoolAtomic(eventId, newRegistrationId, studentId, now)) {
            RegistrationResponse response = new RegistrationResponse(
                    newRegistrationId,
                    RegistrationStatus.REGISTERED.name(),
                    null,
                    null,
                    null,
                    false
            );
            return RegisterOutcome.created(
                    response,
                    successAudit(newRegistrationId, eventId, RegistrationStatus.REGISTERED, null, null, normalizedKey)
            );
        }

        WaitlistInsertResult waitlist = allocationStore.enqueueWaitlistWithoutPoolAtomic(
                eventId, newRegistrationId, studentId, now
        );
        RegistrationResponse response = new RegistrationResponse(
                newRegistrationId,
                RegistrationStatus.WAITING_LIST.name(),
                null,
                waitlist.waitOrder(),
                waitlist.waitPosition(),
                false
        );
        return RegisterOutcome.created(
                response,
                successAudit(newRegistrationId, eventId, RegistrationStatus.WAITING_LIST, null, waitlist.waitOrder(), normalizedKey)
        );
    }

    private RegisterOutcome allocateWithPools(
            LockedEventSnapshot event,
            UUID studentId,
            UUID classId,
            List<EventPoolRow> pools,
            EventPoolMatcher.StudentScopeProfile preloadedProfile,
            Instant now,
            String normalizedKey
    ) {
        UUID eventId = event.id();
        EventPoolMatcher.StudentScopeProfile profile = preloadedProfile;
        if (profile == null) {
            Optional<EventPoolMatcher.StudentScopeProfile> profileOpt = allocationStore.findStudentScopeProfile(studentId, classId);
            if (profileOpt.isEmpty()) {
                return rejected(eventId, ErrorCode.NOT_IN_AUDIENCE, normalizedKey);
            }
            profile = profileOpt.get();
        }

        EventPoolMatcher.StudentScopeProfile resolvedProfile = profile;
        List<EventPoolRow> matchingPools = pools.stream()
                .filter(pool -> EventPoolMatcher.matches(pool, resolvedProfile))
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
                UUID newRegistrationId = UUID.randomUUID();
                if (allocationStore.claimSeatWithPoolAtomic(eventId, pool.id(), newRegistrationId, studentId, now)) {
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
            }

            if (!pool.allowOverflow() || pool.mandatory()) {
                // Rule A3: không cho mượn chỗ -> dừng tại đúng pool này và vào WAITING_LIST của pool đó
                targetWaitlistPool = pool;
                break;
            }
        }

        UUID newRegistrationId = UUID.randomUUID();
        WaitlistInsertResult waitlist = allocationStore.enqueueWaitlistWithPoolAtomic(
                eventId, targetWaitlistPool.id(), newRegistrationId, studentId, now
        );
        RegistrationResponse response = new RegistrationResponse(
                newRegistrationId,
                RegistrationStatus.WAITING_LIST.name(),
                targetWaitlistPool.id(),
                waitlist.waitOrder(),
                waitlist.waitPosition(),
                false
        );
        return RegisterOutcome.created(
                response,
                successAudit(
                        newRegistrationId,
                        eventId,
                        RegistrationStatus.WAITING_LIST,
                        targetWaitlistPool.id(),
                        waitlist.waitOrder(),
                        normalizedKey
                )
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

    public CancelRegistrationResponse cancelMyRegistration(UUID eventId) {
        return cancelMyRegistration(eventId, null, null);
    }

    public CancelRegistrationResponse cancelMyRegistration(UUID eventId, String idempotencyKey, String traceId) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("STUDENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        String normalizedKey = normalizeAndValidateIdempotencyKey(idempotencyKey);
        String effectiveTraceId = normalizeTraceId(traceId);
        UUID studentId = currentUser.userId();

        AppUser student = appUserRepository.findById(studentId)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
        if (student.getStatus() != UserStatus.ACTIVE) {
            recordAuditEntry(
                    new AuditEntry(
                            studentId,
                            "STUDENT",
                            cancelRejectedAudit("EVENT", eventId.toString(), eventId, ErrorCode.FORBIDDEN.name(), null, normalizedKey, Map.of())
                    ),
                    effectiveTraceId
            );
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        EventPreconditionSnapshot eventSnapshot = allocationStore.findEventPreconditionSnapshot(eventId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (eventSnapshot.status() != EventStatus.PUBLISHED) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }

        if (normalizedKey != null) {
            Optional<UUID> cachedCancelId = idempotencyCache.get(Operation.CANCEL, eventId, studentId, normalizedKey);
            if (cachedCancelId.isPresent()) {
                return new CancelRegistrationResponse(cachedCancelId.get(), RegistrationStatus.CANCELLED.name());
            }
            Optional<UUID> existingCancelledId = allocationStore.findCancelledRegistrationIdByIdempotencyKey(
                    eventId, studentId, normalizedKey
            );
            if (existingCancelledId.isPresent()) {
                idempotencyCache.put(Operation.CANCEL, eventId, studentId, normalizedKey, existingCancelledId.get());
                return new CancelRegistrationResponse(existingCancelledId.get(), RegistrationStatus.CANCELLED.name());
            }
        }

        // Chạy toàn bộ thao tác hủy, hoàn pool, đôn waitlist SKIP LOCKED và ghi Outbox trong 1 TX;
        // ghi audit_logs REQUIRES_NEW sau khi TX đóng để không giữ 2 connection HikariCP (A-QE8-01).
        CancelOutcome outcome = transactionTemplate.execute(status ->
                executeCancelTransaction(eventId, student, normalizedKey)
        );

        if (outcome == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        if (normalizedKey != null && outcome.response() != null && outcome.cacheable()) {
            idempotencyCache.put(Operation.CANCEL, eventId, studentId, normalizedKey, outcome.response().id());
        }

        for (AuditEntry auditEntry : outcome.audits()) {
            recordAuditEntry(auditEntry, effectiveTraceId);
        }

        if (outcome.error() != null) {
            throw outcome.error();
        }

        return outcome.response();
    }

    private CancelOutcome executeCancelTransaction(UUID eventId, AppUser student, String normalizedKey) {
        UUID studentId = student.getId();
        List<AuditEntry> audits = new ArrayList<>();

        LockedEventForCancelSnapshot event = allocationStore.lockEventForCancel(eventId).orElse(null);
        if (event == null || event.status() != EventStatus.PUBLISHED) {
            return CancelOutcome.errorOnly(new ApiException(ErrorCode.NOT_FOUND));
        }

        if (normalizedKey != null) {
            Optional<UUID> cacheHit = idempotencyCache.get(Operation.CANCEL, eventId, studentId, normalizedKey);
            if (cacheHit.isPresent()) {
                return CancelOutcome.replay(new CancelRegistrationResponse(cacheHit.get(), RegistrationStatus.CANCELLED.name()));
            }
        }

        Optional<RegistrationRow> activeOpt = allocationStore.lockActiveRegistration(eventId, studentId);
        if (activeOpt.isEmpty()) {
            Optional<RegistrationRow> latestOpt = allocationStore.findLatestRegistration(eventId, studentId);
            if (latestOpt.isEmpty()) {
                return CancelOutcome.errorOnly(new ApiException(ErrorCode.NOT_FOUND));
            }
            RegistrationRow latest = latestOpt.get();
            if (latest.status() == RegistrationStatus.CANCELLED) {
                return CancelOutcome.replay(new CancelRegistrationResponse(latest.id(), RegistrationStatus.CANCELLED.name()));
            }
            audits.add(new AuditEntry(
                    studentId,
                    "STUDENT",
                    cancelRejectedAudit(
                            "REGISTRATION",
                            latest.id().toString(),
                            eventId,
                            ErrorCode.VERSION_CONFLICT.name(),
                            latest.poolId(),
                            normalizedKey,
                            Map.of("currentStatus", latest.status().name())
                    )
            ));
            return CancelOutcome.rejected(new ApiException(ErrorCode.VERSION_CONFLICT), audits);
        }

        RegistrationRow active = activeOpt.get();
        Instant now = Instant.now(clock);

        if (active.status() == RegistrationStatus.WAITING_LIST) {
            if (allocationStore.markRegistrationCancelled(active.id(), RegistrationStatus.WAITING_LIST, now) != 1) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR);
            }
            audits.add(new AuditEntry(
                    studentId,
                    "STUDENT",
                    cancelSuccessAudit(active.id(), eventId, RegistrationStatus.WAITING_LIST, active.poolId(), normalizedKey)
            ));
            return CancelOutcome.cancelled(
                    new CancelRegistrationResponse(active.id(), RegistrationStatus.CANCELLED.name()),
                    audits
            );
        }

        Instant cutoff = event.startAt().minus(CANCELLATION_CUTOFF);
        if (!now.isBefore(cutoff)) {
            audits.add(new AuditEntry(
                    studentId,
                    "STUDENT",
                    cancelRejectedAudit(
                            "REGISTRATION",
                            active.id().toString(),
                            eventId,
                            ErrorCode.CANCELLATION_CUTOFF_PASSED.name(),
                            active.poolId(),
                            normalizedKey,
                            Map.of("startAt", event.startAt().toString(), "cutoffAt", cutoff.toString())
                    )
            ));
            return CancelOutcome.rejected(new ApiException(ErrorCode.CANCELLATION_CUTOFF_PASSED), audits);
        }

        Optional<String> blockingAttendance = allocationStore.findBlockingAttendanceStatus(eventId, studentId);
        if (blockingAttendance.isPresent()) {
            String attendanceStatus = blockingAttendance.get();
            ErrorCode errorCode = "ACCEPTED".equals(attendanceStatus)
                    ? ErrorCode.ALREADY_CHECKED_IN
                    : ErrorCode.VERSION_CONFLICT;
            audits.add(new AuditEntry(
                    studentId,
                    "STUDENT",
                    cancelRejectedAudit(
                            "REGISTRATION",
                            active.id().toString(),
                            eventId,
                            errorCode.name(),
                            active.poolId(),
                            normalizedKey,
                            Map.of("attendanceStatus", attendanceStatus)
                    )
            ));
            return CancelOutcome.rejected(new ApiException(errorCode), audits);
        }

        if (allocationStore.markRegistrationCancelled(active.id(), RegistrationStatus.REGISTERED, now) != 1) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        EventPoolRow lockedPool = null;
        if (active.poolId() != null) {
            lockedPool = allocationStore.lockEventPoolById(eventId, active.poolId())
                    .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_ERROR));
            if (allocationStore.decrementPoolUsed(lockedPool.id()) != 1) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR);
            }
        }

        if (allocationStore.decrementEventRegisteredCount(eventId) != 1) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        audits.add(new AuditEntry(
                studentId,
                "STUDENT",
                cancelSuccessAudit(active.id(), eventId, RegistrationStatus.REGISTERED, active.poolId(), normalizedKey)
        ));

        promoteWaitlistForPool(event, lockedPool, cutoff, active.id(), studentId, now, audits);

        return CancelOutcome.cancelled(
                new CancelRegistrationResponse(active.id(), RegistrationStatus.CANCELLED.name()),
                audits
        );
    }

    private void promoteWaitlistForPool(
            LockedEventForCancelSnapshot event,
            EventPoolRow lockedPool,
            Instant cutoff,
            UUID cancellingRegistrationId,
            UUID cancellingStudentId,
            Instant now,
            List<AuditEntry> audits
    ) {
        if (event.status() != EventStatus.PUBLISHED || !now.isBefore(cutoff)) {
            return;
        }
        if (lockedPool != null && lockedPool.reservedUntil() != null && now.isBefore(lockedPool.reservedUntil())) {
            return;
        }

        UUID eventId = event.id();
        UUID poolId = lockedPool != null ? lockedPool.id() : null;
        Set<UUID> excludedIds = new LinkedHashSet<>();

        while (true) {
            Optional<RegistrationRow> candidateOpt = allocationStore.lockNextWaitlistCandidateSkipLocked(
                    eventId, poolId, excludedIds
            );
            if (candidateOpt.isEmpty()) {
                break;
            }

            RegistrationRow candidate = candidateOpt.get();
            String skipReason = evaluatePromotionIneligibilityReason(eventId, lockedPool, candidate, now);
            if (skipReason != null) {
                excludedIds.add(candidate.id());
                audits.add(new AuditEntry(
                        null,
                        "SYSTEM",
                        waitlistSkippedAudit(
                                candidate,
                                eventId,
                                poolId,
                                skipReason,
                                cancellingStudentId,
                                cancellingRegistrationId
                        )
                ));
                continue;
            }

            if (lockedPool != null && allocationStore.incrementPoolUsed(lockedPool.id()) != 1) {
                break;
            }
            if (allocationStore.incrementEventRegisteredCount(eventId) != 1) {
                if (lockedPool != null) {
                    allocationStore.decrementPoolUsed(lockedPool.id());
                }
                break;
            }
            if (allocationStore.promoteRegistrationToRegistered(candidate.id(), now) != 1) {
                allocationStore.decrementEventRegisteredCount(eventId);
                if (lockedPool != null) {
                    allocationStore.decrementPoolUsed(lockedPool.id());
                }
                break;
            }

            Map<String, Object> outboxPayload = new LinkedHashMap<>();
            outboxPayload.put("userId", candidate.studentId().toString());
            outboxPayload.put("eventId", eventId.toString());
            outboxPayload.put("registrationId", candidate.id().toString());
            if (poolId != null) {
                outboxPayload.put("poolId", poolId.toString());
            }
            outboxPayload.put("eventTitle", event.title());
            outboxPayload.put("title", "Bạn đã được đôn lên danh sách tham gia");
            outboxPayload.put(
                    "body",
                    "Bạn đã được tự động chuyển từ hàng chờ sang trạng thái REGISTERED cho sự kiện \"" + event.title() + "\"."
            );
            outboxPublisher.publish(NOTIFY_WAITLIST_PROMOTED, outboxPayload);

            audits.add(new AuditEntry(
                    null,
                    "SYSTEM",
                    waitlistPromotedAudit(
                            candidate,
                            eventId,
                            poolId,
                            cancellingStudentId,
                            cancellingRegistrationId
                    )
            ));
            break;
        }
    }

    public String evaluatePromotionIneligibilityReason(
            UUID eventId,
            EventPoolRow lockedPool,
            RegistrationRow candidate,
            Instant now
    ) {
        AppUser candidateUser = appUserRepository.findById(candidate.studentId()).orElse(null);
        if (candidateUser == null || candidateUser.getStatus() != UserStatus.ACTIVE) {
            return "USER_NOT_ACTIVE";
        }
        if (candidateUser.getRoles() == null || !candidateUser.getRoles().contains("STUDENT")) {
            return "ROLE_NOT_STUDENT";
        }
        if (allocationStore.hasActiveRestriction(candidate.studentId(), now)) {
            return "STUDENT_PENALIZED";
        }
        if (candidateUser.getClassId() == null
                || !allocationStore.isClassInEventAudience(eventId, candidateUser.getClassId())) {
            return "NOT_IN_AUDIENCE";
        }
        if (lockedPool != null) {
            Optional<EventPoolMatcher.StudentScopeProfile> profileOpt = allocationStore.findStudentScopeProfile(
                    candidate.studentId(), candidateUser.getClassId()
            );
            if (profileOpt.isEmpty() || !EventPoolMatcher.matches(lockedPool, profileOpt.get())) {
                return "OUT_OF_POOL_SCOPE";
            }
        }
        return null;
    }

    private ApiException rejectAndAudit(
            UUID eventId,
            UUID studentId,
            ErrorCode errorCode,
            String normalizedKey,
            String effectiveTraceId
    ) {
        return rejectAndAudit(eventId, studentId, errorCode, normalizedKey, effectiveTraceId, Map.of());
    }

    private ApiException rejectAndAudit(
            UUID eventId,
            UUID studentId,
            ErrorCode errorCode,
            String normalizedKey,
            String effectiveTraceId,
            Map<String, Object> errorDetails
    ) {
        RegisterOutcome outcome = rejected(eventId, errorCode, normalizedKey, errorDetails);
        recordAudit(studentId, outcome.audit(), effectiveTraceId);
        return outcome.error();
    }

    private static Map<String, Object> restrictionDetails(ActiveRestrictionSummary restriction) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("restrictionId", restriction.restrictionId().toString());
        details.put("sourceEventId", restriction.sourceEventId().toString());
        details.put("bannedUntil", restriction.bannedUntil().toString());
        return details;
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

    private void recordAuditEntry(AuditEntry entry, String effectiveTraceId) {
        AuditPayload audit = entry.payload();
        try {
            auditService.record(
                    entry.actorId(),
                    entry.actorRole(),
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
                    "Không thể ghi audit sau khi giao dịch hủy đăng ký đã commit [action={}, targetType={}, targetId={}, traceId={}]: {}",
                    audit.action(),
                    audit.targetType(),
                    audit.targetId(),
                    effectiveTraceId,
                    ex.getMessage()
            );
        }
    }

    private static AuditPayload cancelSuccessAudit(
            UUID registrationId,
            UUID eventId,
            RegistrationStatus previousStatus,
            UUID poolId,
            String normalizedKey
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", eventId.toString());
        details.put("previousStatus", previousStatus.name());
        details.put("status", RegistrationStatus.CANCELLED.name());
        if (poolId != null) {
            details.put("poolId", poolId.toString());
        }
        if (normalizedKey != null) {
            details.put("idempotencyKey", normalizedKey);
        }
        return new AuditPayload(
                "REGISTRATION_CANCEL",
                "REGISTRATION",
                registrationId.toString(),
                "SUCCESS",
                null,
                details
        );
    }

    private static AuditPayload cancelRejectedAudit(
            String targetType,
            String targetId,
            UUID eventId,
            String reasonCode,
            UUID poolId,
            String normalizedKey,
            Map<String, Object> extraDetails
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", eventId.toString());
        if (poolId != null) {
            details.put("poolId", poolId.toString());
        }
        if (normalizedKey != null) {
            details.put("idempotencyKey", normalizedKey);
        }
        if (extraDetails != null && !extraDetails.isEmpty()) {
            details.putAll(extraDetails);
        }
        return new AuditPayload(
                "REGISTRATION_CANCEL",
                targetType,
                targetId,
                "REJECTED",
                reasonCode,
                details
        );
    }

    private static AuditPayload waitlistSkippedAudit(
            RegistrationRow candidate,
            UUID eventId,
            UUID poolId,
            String reasonCode,
            UUID triggeredByStudentId,
            UUID triggeredByRegistrationId
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", eventId.toString());
        if (poolId != null) {
            details.put("poolId", poolId.toString());
        }
        details.put("candidateStudentId", candidate.studentId().toString());
        if (candidate.waitOrder() != null) {
            details.put("waitOrder", candidate.waitOrder());
        }
        details.put("triggeredByStudentId", triggeredByStudentId.toString());
        details.put("triggeredByRegistrationId", triggeredByRegistrationId.toString());
        return new AuditPayload(
                "WAITLIST_PROMOTE_SKIPPED",
                "REGISTRATION",
                candidate.id().toString(),
                "REJECTED",
                reasonCode,
                details
        );
    }

    private static AuditPayload waitlistPromotedAudit(
            RegistrationRow candidate,
            UUID eventId,
            UUID poolId,
            UUID triggeredByStudentId,
            UUID triggeredByRegistrationId
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", eventId.toString());
        if (poolId != null) {
            details.put("poolId", poolId.toString());
        }
        details.put("promotedStudentId", candidate.studentId().toString());
        if (candidate.waitOrder() != null) {
            details.put("previousWaitOrder", candidate.waitOrder());
        }
        details.put("triggeredByStudentId", triggeredByStudentId.toString());
        details.put("triggeredByRegistrationId", triggeredByRegistrationId.toString());
        return new AuditPayload(
                "WAITLIST_PROMOTED",
                "REGISTRATION",
                candidate.id().toString(),
                "SUCCESS",
                null,
                details
        );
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
        return rejected(eventId, errorCode, normalizedKey, Map.of());
    }

    private static RegisterOutcome rejected(
            UUID eventId,
            ErrorCode errorCode,
            String normalizedKey,
            Map<String, Object> errorDetails
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", eventId.toString());
        if (normalizedKey != null) {
            details.put("idempotencyKey", normalizedKey);
        }
        if (errorDetails != null && !errorDetails.isEmpty()) {
            details.putAll(errorDetails);
        }
        ApiException exception = (errorDetails == null || errorDetails.isEmpty())
                ? new ApiException(errorCode)
                : new ApiException(errorCode, errorCode.getDefaultMessage(), Map.copyOf(errorDetails));
        return RegisterOutcome.rejected(
                exception,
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

    private record AuditEntry(
            UUID actorId,
            String actorRole,
            AuditPayload payload
    ) {
    }

    private record CancelOutcome(
            CancelRegistrationResponse response,
            ApiException error,
            List<AuditEntry> audits,
            boolean cacheable
    ) {
        static CancelOutcome cancelled(CancelRegistrationResponse response, List<AuditEntry> audits) {
            return new CancelOutcome(response, null, List.copyOf(audits), true);
        }

        static CancelOutcome replay(CancelRegistrationResponse response) {
            return new CancelOutcome(response, null, List.of(), true);
        }

        static CancelOutcome rejected(ApiException error, List<AuditEntry> audits) {
            return new CancelOutcome(null, error, List.copyOf(audits), false);
        }

        static CancelOutcome errorOnly(ApiException error) {
            return new CancelOutcome(null, error, List.of(), false);
        }
    }
}
