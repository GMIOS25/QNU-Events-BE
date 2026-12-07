package vn.edu.qnu.events.registration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.outbox.OutboxPublisher;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.EventPoolRow;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.LockedEventForCancelSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.RegistrationRow;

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

/**
 * Đôn hàng chờ khi sự kiện vừa có thêm chỗ trống do chủ sự kiện tăng sức chứa (A-EVT-01, quota-rules W2–W4).
 * Quy ước audit và thông báo đi theo QE-40 (A-QE40-01), khác ở cách ghi nguồn kích hoạt.
 */
@Service
public class WaitingListPromotionService {

    static final String TRIGGER_EVENT_CAPACITY_INCREASE = "EVENT_CAPACITY_INCREASE";

    private static final String ACTOR_ROLE_SYSTEM = "SYSTEM";
    private static final String NOTIFY_WAITLIST_PROMOTED = "NOTIFY_WAITLIST_PROMOTED";
    private static final String TARGET_TYPE = "REGISTRATION";
    // W2: vẫn đôn cho người đã nằm sẵn trong hàng chờ miễn trước mốc startAt - 12h (D-5)
    private static final Duration PROMOTION_CUTOFF = Duration.ofHours(12);
    private static final Logger log = LoggerFactory.getLogger(WaitingListPromotionService.class);

    private final RegistrationAllocationStore allocationStore;
    private final RegistrationService registrationService;
    private final OutboxPublisher outboxPublisher;
    private final AuditService auditService;
    private final Clock clock;

    public WaitingListPromotionService(
            RegistrationAllocationStore allocationStore,
            RegistrationService registrationService,
            OutboxPublisher outboxPublisher,
            AuditService auditService,
            Clock clock
    ) {
        this.allocationStore = allocationStore;
        this.registrationService = registrationService;
        this.outboxPublisher = outboxPublisher;
        this.auditService = auditService;
        this.clock = clock;
    }

    /**
     * Đôn lần lượt người đứng đầu hàng chờ của từng pool còn chỗ trống (hàng chờ chung nếu sự kiện không có pool)
     * cho tới khi hết chỗ. Phải chạy trong giao dịch của người gọi; người gọi giữ khóa dòng events suốt lượt gọi.
     *
     * @return số người được đôn lên REGISTERED
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int promoteAfterCapacityIncrease(UUID eventId, UUID triggeredByUserId) {
        Instant now = Instant.now(clock);
        LockedEventForCancelSnapshot event = allocationStore.lockEventForCancel(eventId).orElse(null);
        if (event == null || event.status() != EventStatus.PUBLISHED
                || !now.isBefore(event.startAt().minus(PROMOTION_CUTOFF))) {
            return 0;
        }

        List<AuditEntry> audits = new ArrayList<>();
        List<EventPoolRow> pools = allocationStore.lockEventPools(eventId);
        int promoted = 0;
        if (pools.isEmpty()) {
            promoted = promoteQueue(event, null, event.registeredCount(), triggeredByUserId, now, audits);
        } else {
            for (EventPoolRow pool : pools) {
                boolean reserved = pool.reservedUntil() != null && now.isBefore(pool.reservedUntil());
                if (!reserved) {
                    promoted += promoteQueue(event, pool, event.registeredCount() + promoted, triggeredByUserId, now, audits);
                }
            }
        }
        recordAuditsAfterCommit(audits);
        return promoted;
    }

    private int promoteQueue(
            LockedEventForCancelSnapshot event,
            EventPoolRow pool,
            int registeredCount,
            UUID triggeredByUserId,
            Instant now,
            List<AuditEntry> audits
    ) {
        UUID poolId = pool != null ? pool.id() : null;
        int used = pool != null ? pool.used() : 0;
        int capacity = pool != null ? pool.capacity() : Integer.MAX_VALUE;
        int registered = registeredCount;
        Set<UUID> excludedIds = new LinkedHashSet<>();
        int promoted = 0;

        while (used < capacity && registered < event.quotaTotal()) {
            Optional<RegistrationRow> candidateOpt = allocationStore.lockNextWaitlistCandidateSkipLocked(
                    event.id(), poolId, excludedIds);
            if (candidateOpt.isEmpty()) {
                break;
            }

            RegistrationRow candidate = candidateOpt.get();
            String skipReason = registrationService.evaluatePromotionIneligibilityReason(event.id(), pool, candidate, now);
            if (skipReason != null) {
                excludedIds.add(candidate.id());
                audits.add(new AuditEntry(
                        "WAITLIST_PROMOTE_SKIPPED", candidate.id(), "REJECTED", skipReason,
                        candidateAuditDetails(event, candidate, poolId, triggeredByUserId, "candidateStudentId")));
                continue;
            }

            if (pool != null && allocationStore.incrementPoolUsed(poolId) != 1) {
                break;
            }
            if (allocationStore.incrementEventRegisteredCount(event.id()) != 1) {
                if (pool != null) {
                    allocationStore.decrementPoolUsed(poolId);
                }
                break;
            }
            if (allocationStore.promoteRegistrationToRegistered(candidate.id(), now) != 1) {
                allocationStore.decrementEventRegisteredCount(event.id());
                if (pool != null) {
                    allocationStore.decrementPoolUsed(poolId);
                }
                break;
            }

            outboxPublisher.publish(NOTIFY_WAITLIST_PROMOTED, promotedNotification(event, candidate, poolId));
            audits.add(new AuditEntry(
                    "WAITLIST_PROMOTED", candidate.id(), "SUCCESS", null,
                    candidateAuditDetails(event, candidate, poolId, triggeredByUserId, "promotedStudentId")));
            used++;
            registered++;
            promoted++;
        }
        return promoted;
    }

    private static Map<String, Object> candidateAuditDetails(
            LockedEventForCancelSnapshot event,
            RegistrationRow candidate,
            UUID poolId,
            UUID triggeredByUserId,
            String studentKey
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", event.id().toString());
        if (poolId != null) {
            details.put("poolId", poolId.toString());
        }
        details.put(studentKey, candidate.studentId().toString());
        if (candidate.waitOrder() != null) {
            details.put("previousWaitOrder", candidate.waitOrder());
        }
        details.put("trigger", TRIGGER_EVENT_CAPACITY_INCREASE);
        details.put("triggeredByUserId", triggeredByUserId.toString());
        return details;
    }

    private static Map<String, Object> promotedNotification(
            LockedEventForCancelSnapshot event,
            RegistrationRow candidate,
            UUID poolId
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", candidate.studentId().toString());
        payload.put("eventId", event.id().toString());
        payload.put("registrationId", candidate.id().toString());
        if (poolId != null) {
            payload.put("poolId", poolId.toString());
        }
        payload.put("eventTitle", event.title());
        payload.put("title", "Bạn đã được đôn lên danh sách tham gia");
        payload.put(
                "body",
                "Bạn đã được tự động chuyển từ hàng chờ sang trạng thái REGISTERED cho sự kiện \"" + event.title() + "\"."
        );
        return payload;
    }

    // Audit ghi REQUIRES_NEW nên hoãn tới sau commit để không giữ hai kết nối trong giao dịch của người gọi (A-QE8-01);
    // giao dịch bị rollback thì không ghi gì.
    private void recordAuditsAfterCommit(List<AuditEntry> audits) {
        if (audits.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            audits.forEach(this::recordAuditSafely);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                audits.forEach(WaitingListPromotionService.this::recordAuditSafely);
            }
        });
    }

    private void recordAuditSafely(AuditEntry audit) {
        try {
            auditService.record(
                    null,
                    ACTOR_ROLE_SYSTEM,
                    audit.action(),
                    TARGET_TYPE,
                    audit.registrationId().toString(),
                    audit.outcome(),
                    audit.reasonCode(),
                    audit.details()
            );
        } catch (RuntimeException ex) {
            log.error("Không thể ghi audit sau khi đôn hàng chờ [action={}, registrationId={}]: {}",
                    audit.action(), audit.registrationId(), ex.getMessage());
        }
    }

    private record AuditEntry(
            String action,
            UUID registrationId,
            String outcome,
            String reasonCode,
            Map<String, Object> details
    ) {
    }
}
