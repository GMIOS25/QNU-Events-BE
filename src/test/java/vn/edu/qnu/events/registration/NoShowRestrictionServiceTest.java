package vn.edu.qnu.events.registration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.outbox.OutboxPublisher;
import vn.edu.qnu.events.registration.NoShowRestrictionService.EventRunResult;
import vn.edu.qnu.events.registration.NoShowRestrictionService.RunResult;
import vn.edu.qnu.events.registration.StudentRestrictionStore.EligibleEventSnapshot;
import vn.edu.qnu.events.registration.StudentRestrictionStore.RegisteredCandidate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NoShowRestrictionServiceTest {

    private StudentRestrictionStore store;
    private OutboxPublisher outboxPublisher;
    private AuditService auditService;
    private List<String> lifecycleEvents;
    private NoShowRestrictionService service;

    private final Instant closeAt = Instant.parse("2026-12-15T10:00:00Z");
    private final Instant now = Instant.parse("2026-12-16T10:00:01Z");
    private final UUID ownerId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        store = mock(StudentRestrictionStore.class);
        outboxPublisher = mock(OutboxPublisher.class);
        auditService = mock(AuditService.class);
        lifecycleEvents = new ArrayList<>();

        PlatformTransactionManager recordingTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                lifecycleEvents.add("TX_BEGIN");
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
                lifecycleEvents.add(status.isRollbackOnly() ? "TX_ROLLBACK" : "TX_COMMIT");
            }

            @Override
            public void rollback(TransactionStatus status) {
                lifecycleEvents.add("TX_ROLLBACK");
            }
        };

        service = new NoShowRestrictionService(
                store,
                outboxPublisher,
                auditService,
                Clock.fixed(now, ZoneOffset.UTC),
                recordingTxManager,
                24L,
                50
        );

        doAnswer(inv -> {
            lifecycleEvents.add("AUDIT:" + inv.getArgument(2) + ":" + inv.getArgument(5));
            return null;
        }).when(auditService).record(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("computeEffectiveWindowEnd tính đúng MAX(attendance_close_at + 24h, COALESCE(evidence_deadline, attendance_close_at))")
    void computeEffectiveWindowEndRespectsMaxRule() {
        Duration offlineWindow = Duration.ofHours(24);
        assertThat(NoShowRestrictionService.computeEffectiveWindowEnd(closeAt, null, offlineWindow))
                .isEqualTo(closeAt.plus(offlineWindow));
        assertThat(NoShowRestrictionService.computeEffectiveWindowEnd(closeAt, closeAt.plus(Duration.ofHours(12)), offlineWindow))
                .isEqualTo(closeAt.plus(offlineWindow));
        Instant longDeadline = closeAt.plus(Duration.ofHours(72));
        assertThat(NoShowRestrictionService.computeEffectiveWindowEnd(closeAt, longDeadline, offlineWindow))
                .isEqualTo(longDeadline);
    }

    @Test
    @DisplayName("Biên cửa sổ: đúng mốc close+24h hoặc đúng evidence_deadline vẫn bỏ qua; quá 1ms mới xử lý")
    void strictWindowBoundariesSkipAtExactBoundaryAndProcessAfter() {
        NoShowRestrictionService boundaryService = new NoShowRestrictionService(
                store,
                outboxPublisher,
                auditService,
                Clock.fixed(closeAt.plus(Duration.ofHours(24)), ZoneOffset.UTC),
                new SimpleTxManager(),
                24L,
                50
        );

        when(store.lockEligibleEventSkipLocked(eventId)).thenReturn(Optional.of(
                new EligibleEventSnapshot(eventId, ownerId, "Sự kiện A", closeAt, null)
        ));

        EventRunResult at24h = boundaryService.processEvent(eventId);
        assertThat(at24h.processed()).isFalse();
        verify(store, never()).markEventNoShowProcessed(any(), any());

        Instant longDeadline = closeAt.plus(Duration.ofHours(48));
        NoShowRestrictionService atEvidenceDeadlineService = new NoShowRestrictionService(
                store,
                outboxPublisher,
                auditService,
                Clock.fixed(longDeadline, ZoneOffset.UTC),
                new SimpleTxManager(),
                24L,
                50
        );
        when(store.lockEligibleEventSkipLocked(eventId)).thenReturn(Optional.of(
                new EligibleEventSnapshot(eventId, ownerId, "Sự kiện A", closeAt, longDeadline)
        ));
        assertThat(atEvidenceDeadlineService.processEvent(eventId).processed()).isFalse();
        verify(store, never()).markEventNoShowProcessed(any(), any());
    }

    @Test
    @DisplayName("Loại trừ đủ attendance ACCEPTED/PENDING, evidence chưa duyệt, appeal PENDING/ACCEPTED và chỉ phạt REGISTERED vắng mặt")
    void processEventExcludesValidCasesAndPenalizesAbsentStudentsWithOverlappingMax() {
        UUID sAcceptedAtt = UUID.randomUUID();
        UUID sPendingAtt = UUID.randomUUID();
        UUID sUnreviewedEv = UUID.randomUUID();
        UUID sOpenAppeal = UUID.randomUUID();
        UUID sNotRegistered = UUID.randomUUID();
        UUID sAbsentShortExisting = UUID.randomUUID();
        UUID sAbsentLongExisting = UUID.randomUUID();

        UUID r1 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        UUID r3 = UUID.randomUUID();
        UUID r4 = UUID.randomUUID();
        UUID r5 = UUID.randomUUID();
        UUID r6 = UUID.randomUUID();
        UUID r7 = UUID.randomUUID();

        when(store.lockEligibleEventSkipLocked(eventId)).thenReturn(Optional.of(
                new EligibleEventSnapshot(eventId, ownerId, "Hội thảo QNU", closeAt, null)
        ));
        when(store.findRegisteredCandidates(eventId)).thenReturn(List.of(
                new RegisteredCandidate(r1, sAcceptedAtt),
                new RegisteredCandidate(r2, sPendingAtt),
                new RegisteredCandidate(r3, sUnreviewedEv),
                new RegisteredCandidate(r4, sOpenAppeal),
                new RegisteredCandidate(r5, sNotRegistered),
                new RegisteredCandidate(r6, sAbsentShortExisting),
                new RegisteredCandidate(r7, sAbsentLongExisting)
        ));

        when(store.lockRegistrationStatus(r1)).thenReturn(Optional.of("REGISTERED"));
        when(store.lockRegistrationStatus(r2)).thenReturn(Optional.of("REGISTERED"));
        when(store.lockRegistrationStatus(r3)).thenReturn(Optional.of("REGISTERED"));
        when(store.lockRegistrationStatus(r4)).thenReturn(Optional.of("REGISTERED"));
        when(store.lockRegistrationStatus(r5)).thenReturn(Optional.of("CANCELLED"));
        when(store.lockRegistrationStatus(r6)).thenReturn(Optional.of("REGISTERED"));
        when(store.lockRegistrationStatus(r7)).thenReturn(Optional.of("REGISTERED"));

        when(store.hasAcceptedOrPendingAttendance(eventId, sAcceptedAtt)).thenReturn(true);
        when(store.hasAcceptedOrPendingAttendance(eventId, sPendingAtt)).thenReturn(true);
        when(store.hasUnreviewedEvidence(eventId, sUnreviewedEv)).thenReturn(true);
        when(store.hasOpenOrAcceptedAppeal(eventId, sOpenAppeal)).thenReturn(true);

        when(store.markRegistrationNoShow(r6, now)).thenReturn(1);
        when(store.markRegistrationNoShow(r7, now)).thenReturn(1);

        Instant shorterExisting = now.plus(Duration.ofDays(3));
        Instant longerExisting = now.plus(Duration.ofDays(10));
        when(store.findMaxActiveBannedUntil(sAbsentShortExisting, now)).thenReturn(Optional.of(shorterExisting));
        when(store.findMaxActiveBannedUntil(sAbsentLongExisting, now)).thenReturn(Optional.of(longerExisting));

        EventRunResult result = service.processEvent(eventId);

        assertThat(result).isEqualTo(new EventRunResult(true, 6, 2, 4));
        Instant expectedSevenDays = now.plus(Duration.ofDays(7));
        verify(store).insertRestriction(any(UUID.class), eq(sAbsentShortExisting), eq(eventId), eq(expectedSevenDays), eq(now));
        verify(store).insertRestriction(any(UUID.class), eq(sAbsentLongExisting), eq(eventId), eq(longerExisting), eq(now));
        verify(store).markEventNoShowProcessed(eventId, now);

        verify(outboxPublisher).publish(
                eq("NOTIFY_NO_SHOW_RESTRICTED"),
                argThat((Map<String, Object> p) ->
                        sAbsentShortExisting.toString().equals(p.get("userId"))
                                && eventId.toString().equals(p.get("eventId"))
                                && "Hội thảo QNU".equals(p.get("eventTitle"))
                                && Integer.valueOf(7).equals(p.get("restrictionDays"))
                                && expectedSevenDays.toString().equals(p.get("bannedUntil"))
                                && p.get("restrictionId") != null)
        );
        verify(outboxPublisher).publish(
                eq("NOTIFY_NO_SHOW_RESTRICTED"),
                argThat((Map<String, Object> p) ->
                        sAbsentLongExisting.toString().equals(p.get("userId"))
                                && longerExisting.toString().equals(p.get("bannedUntil")))
        );

        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:NO_SHOW_APPLY:SUCCESS",
                "AUDIT:NO_SHOW_APPLY:SUCCESS",
                "AUDIT:NO_SHOW_EVENT_PROCESSED:SUCCESS"
        );
    }

    @Test
    @DisplayName("Lỗi ghi audit sau commit không làm hỏng processEvent; runOnce cô lập lỗi từng sự kiện")
    void auditFailureIsSwallowedAndRunOnceIsolatesPerEventFailure() {
        UUID failingEventId = UUID.randomUUID();
        UUID okEventId = UUID.randomUUID();
        when(store.findDueEventIds(now, Duration.ofHours(24), 50)).thenReturn(List.of(failingEventId, okEventId));

        when(store.lockEligibleEventSkipLocked(failingEventId)).thenThrow(new IllegalStateException("DB transient error"));
        when(store.lockEligibleEventSkipLocked(okEventId)).thenReturn(Optional.of(
                new EligibleEventSnapshot(okEventId, ownerId, "Sự kiện OK", closeAt, null)
        ));
        when(store.findRegisteredCandidates(okEventId)).thenReturn(List.of());
        doThrow(new RuntimeException("audit failure")).when(auditService)
                .record(isNull(), eq("SYSTEM"), any(), any(), any(), any(), any(), any());

        RunResult runResult = service.runOnce();

        assertThat(runResult).isEqualTo(new RunResult(2, 1, 0, 1, 0, 0));
        verify(store).markEventNoShowProcessed(okEventId, now);
    }

    @Test
    @DisplayName("NoShowRestrictionJob.scheduledRun ủy quyền runOnce và nuốt lỗi RuntimeException an toàn")
    void scheduledJobDelegatesAndDoesNotPropagateExceptions() {
        NoShowRestrictionService mockService = mock(NoShowRestrictionService.class);
        NoShowRestrictionJob job = new NoShowRestrictionJob(mockService);

        job.scheduledRun();
        verify(mockService).runOnce();

        doThrow(new RuntimeException("boom")).when(mockService).runOnce();
        job.scheduledRun();
    }

    private static final class SimpleTxManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
