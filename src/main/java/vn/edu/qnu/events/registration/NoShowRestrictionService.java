package vn.edu.qnu.events.registration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.outbox.OutboxPublisher;
import vn.edu.qnu.events.registration.StudentRestrictionStore.EligibleEventSnapshot;
import vn.edu.qnu.events.registration.StudentRestrictionStore.RegisteredCandidate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Automated 7-day No-show restriction evaluator ({@code QE-14} / {@code UC014} / {@code D-9}).
 *
 * <p>Evaluates {@code PUBLISHED} events strictly after
 * {@code MAX(attendance_close_at + offlineWindow, COALESCE(evidence_deadline, attendance_close_at))},
 * marks absent {@code REGISTERED} students as {@code NO_SHOW}, enforces overlapping
 * {@code MAX(current_active_banned_until, now + 7d)} bans in {@code student_restrictions},
 * emits {@code NOTIFY_NO_SHOW_RESTRICTED} to {@code outbox_events} in the same transaction,
 * marks {@code events.noshow_processed = true} idempotently, and writes post-commit audit logs.
 */
@Service
public class NoShowRestrictionService {

    static final int RESTRICTION_DAYS = 7;
    static final String NOTIFY_NO_SHOW_RESTRICTED = "NOTIFY_NO_SHOW_RESTRICTED";
    static final String ACTION_NO_SHOW_APPLY = "NO_SHOW_APPLY";
    static final String ACTION_EVENT_PROCESSED = "NO_SHOW_EVENT_PROCESSED";
    static final String ACTOR_ROLE_SYSTEM = "SYSTEM";
    static final String TARGET_TYPE_RESTRICTION = "STUDENT_RESTRICTION";
    static final String TARGET_TYPE_EVENT = "EVENT";

    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter VIETNAM_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(VIETNAM_ZONE);
    private static final Logger log = LoggerFactory.getLogger(NoShowRestrictionService.class);

    private final StudentRestrictionStore store;
    private final OutboxPublisher outboxPublisher;
    private final AuditService auditService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;
    private final Duration offlineWindow;
    private final int batchSize;

    public NoShowRestrictionService(
            StudentRestrictionStore store,
            OutboxPublisher outboxPublisher,
            AuditService auditService,
            Clock clock,
            PlatformTransactionManager transactionManager,
            @Value("${app.attendance.offline-sync-max-window-hours:24}") long offlineWindowHours,
            @Value("${app.noshow.batch-size:50}") int batchSize
    ) {
        this.store = store;
        this.outboxPublisher = outboxPublisher;
        this.auditService = auditService;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.offlineWindow = Duration.ofHours(Math.max(1L, offlineWindowHours));
        this.batchSize = Math.max(1, batchSize);
    }

    public record RunResult(
            int eventsScanned,
            int eventsProcessed,
            int eventsSkipped,
            int eventsFailed,
            int studentsPenalized,
            int studentsExcluded
    ) {
    }

    public record EventRunResult(
            boolean processed,
            int evaluatedCount,
            int penalizedCount,
            int excludedCount
    ) {
    }

    public RunResult runOnce() {
        Instant startedAt = Instant.now(clock);
        List<UUID> dueEventIds = store.findDueEventIds(startedAt, offlineWindow, batchSize);

        int processed = 0;
        int skipped = 0;
        int failed = 0;
        int penalized = 0;
        int excluded = 0;

        for (UUID eventId : dueEventIds) {
            try {
                EventRunResult eventResult = processEvent(eventId);
                if (eventResult.processed()) {
                    processed++;
                    penalized += eventResult.penalizedCount();
                    excluded += eventResult.excludedCount();
                } else {
                    skipped++;
                }
            } catch (RuntimeException ex) {
                failed++;
                log.error("Không thể xử lý job No-show cho sự kiện [eventId={}]: {}", eventId, ex.getMessage(), ex);
            }
        }

        RunResult result = new RunResult(dueEventIds.size(), processed, skipped, failed, penalized, excluded);
        if (!dueEventIds.isEmpty()) {
            log.info(
                    "No-show job run finished: scanned={}, processed={}, skipped={}, failed={}, penalized={}, excluded={}",
                    result.eventsScanned(),
                    result.eventsProcessed(),
                    result.eventsSkipped(),
                    result.eventsFailed(),
                    result.studentsPenalized(),
                    result.studentsExcluded()
            );
        }
        return result;
    }

    public EventRunResult processEvent(UUID eventId) {
        EventTxOutcome outcome = transactionTemplate.execute(status -> processEventInTransaction(eventId));
        if (outcome == null || !outcome.processed()) {
            return new EventRunResult(false, 0, 0, 0);
        }

        for (AuditPayload audit : outcome.audits()) {
            recordAuditSafely(audit);
        }

        return new EventRunResult(
                true,
                outcome.evaluatedCount(),
                outcome.penalizedCount(),
                outcome.excludedCount()
        );
    }

    private EventTxOutcome processEventInTransaction(UUID eventId) {
        Optional<EligibleEventSnapshot> eventOpt = store.lockEligibleEventSkipLocked(eventId);
        if (eventOpt.isEmpty()) {
            return EventTxOutcome.skipped();
        }

        EligibleEventSnapshot event = eventOpt.get();
        Instant now = Instant.now(clock);
        Instant windowEnd = computeEffectiveWindowEnd(event.attendanceCloseAt(), event.evidenceDeadline(), offlineWindow);
        if (!now.isAfter(windowEnd)) {
            return EventTxOutcome.skipped();
        }

        List<RegisteredCandidate> candidates = store.findRegisteredCandidates(eventId);
        List<AuditPayload> audits = new ArrayList<>();
        int evaluatedCount = 0;
        int penalizedCount = 0;
        int excludedCount = 0;

        for (RegisteredCandidate candidate : candidates) {
            UUID studentId = candidate.studentId();
            store.acquireAttendanceLock(eventId, studentId);
            store.acquireAppealLock(eventId, studentId);

            Optional<String> currentRegStatus = store.lockRegistrationStatus(candidate.registrationId());
            if (currentRegStatus.isEmpty() || !"REGISTERED".equals(currentRegStatus.get())) {
                continue;
            }

            evaluatedCount++;
            if (isExcludedFromNoShow(eventId, studentId)) {
                excludedCount++;
                continue;
            }

            if (store.markRegistrationNoShow(candidate.registrationId(), now) != 1) {
                continue;
            }

            if (store.existsRestrictionForEventAndStudent(eventId, studentId)) {
                continue;
            }

            Instant baseBannedUntil = now.plus(Duration.ofDays(RESTRICTION_DAYS));
            Optional<Instant> existingMaxOpt = store.findMaxActiveBannedUntil(studentId, now);
            Instant effectiveBannedUntil = existingMaxOpt
                    .filter(existingMax -> existingMax.isAfter(baseBannedUntil))
                    .orElse(baseBannedUntil);

            UUID restrictionId = UUID.randomUUID();
            store.insertRestriction(restrictionId, studentId, eventId, effectiveBannedUntil, now);

            outboxPublisher.publish(
                    NOTIFY_NO_SHOW_RESTRICTED,
                    buildOutboxPayload(event, studentId, restrictionId, effectiveBannedUntil)
            );

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("eventId", eventId.toString());
            details.put("registrationId", candidate.registrationId().toString());
            details.put("studentId", studentId.toString());
            details.put("restrictionDays", RESTRICTION_DAYS);
            details.put("bannedUntil", effectiveBannedUntil.toString());
            existingMaxOpt.ifPresent(prev -> details.put("previousMaxBannedUntil", prev.toString()));
            details.put("extendedFromExisting", existingMaxOpt.isPresent() && existingMaxOpt.get().isAfter(baseBannedUntil));
            audits.add(new AuditPayload(
                    ACTION_NO_SHOW_APPLY,
                    TARGET_TYPE_RESTRICTION,
                    restrictionId.toString(),
                    details
            ));
            penalizedCount++;
        }

        store.markEventNoShowProcessed(eventId, now);

        Map<String, Object> eventDetails = new LinkedHashMap<>();
        eventDetails.put("evaluatedCount", evaluatedCount);
        eventDetails.put("penalizedCount", penalizedCount);
        eventDetails.put("excludedCount", excludedCount);
        eventDetails.put("noshowProcessedAt", now.toString());
        audits.add(new AuditPayload(
                ACTION_EVENT_PROCESSED,
                TARGET_TYPE_EVENT,
                eventId.toString(),
                eventDetails
        ));

        return EventTxOutcome.processed(evaluatedCount, penalizedCount, excludedCount, audits);
    }

    private boolean isExcludedFromNoShow(UUID eventId, UUID studentId) {
        return store.hasAcceptedOrPendingAttendance(eventId, studentId)
                || store.hasUnreviewedEvidence(eventId, studentId)
                || store.hasOpenOrAcceptedAppeal(eventId, studentId);
    }

    static Instant computeEffectiveWindowEnd(
            Instant attendanceCloseAt,
            Instant evidenceDeadline,
            Duration offlineWindow
    ) {
        Instant offlineCutoff = attendanceCloseAt.plus(offlineWindow);
        Instant evidenceCutoff = evidenceDeadline != null ? evidenceDeadline : attendanceCloseAt;
        return evidenceCutoff.isAfter(offlineCutoff) ? evidenceCutoff : offlineCutoff;
    }

    private static Map<String, Object> buildOutboxPayload(
            EligibleEventSnapshot event,
            UUID studentId,
            UUID restrictionId,
            Instant bannedUntil
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", studentId.toString());
        payload.put("title", "Cảnh báo hạn chế đăng ký do vắng mặt");
        payload.put(
                "body",
                "Bạn đã bị đánh dấu vắng mặt (NO_SHOW) tại sự kiện \"" + event.title()
                        + "\" và bị hạn chế đăng ký sự kiện mới trong " + RESTRICTION_DAYS
                        + " ngày (đến " + VIETNAM_TIME_FORMATTER.format(bannedUntil) + " GMT+7)."
        );
        payload.put("eventId", event.id().toString());
        payload.put("eventTitle", event.title());
        payload.put("restrictionId", restrictionId.toString());
        payload.put("restrictionDays", RESTRICTION_DAYS);
        payload.put("bannedUntil", bannedUntil.toString());
        return payload;
    }

    private void recordAuditSafely(AuditPayload audit) {
        try {
            auditService.record(
                    null,
                    ACTOR_ROLE_SYSTEM,
                    audit.action(),
                    audit.targetType(),
                    audit.targetId(),
                    "SUCCESS",
                    null,
                    audit.details()
            );
        } catch (RuntimeException ex) {
            log.error(
                    "Không thể ghi audit sau khi xử lý job No-show [action={}, targetType={}, targetId={}]: {}",
                    audit.action(),
                    audit.targetType(),
                    audit.targetId(),
                    ex.getMessage()
            );
        }
    }

    private record AuditPayload(
            String action,
            String targetType,
            String targetId,
            Map<String, Object> details
    ) {
    }

    private record EventTxOutcome(
            boolean processed,
            int evaluatedCount,
            int penalizedCount,
            int excludedCount,
            List<AuditPayload> audits
    ) {
        static EventTxOutcome skipped() {
            return new EventTxOutcome(false, 0, 0, 0, List.of());
        }

        static EventTxOutcome processed(
                int evaluatedCount,
                int penalizedCount,
                int excludedCount,
                List<AuditPayload> audits
        ) {
            return new EventTxOutcome(true, evaluatedCount, penalizedCount, excludedCount, List.copyOf(audits));
        }
    }
}
