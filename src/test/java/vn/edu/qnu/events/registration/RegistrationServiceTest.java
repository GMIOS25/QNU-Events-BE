package vn.edu.qnu.events.registration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.UserStatus;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.outbox.OutboxPublisher;
import vn.edu.qnu.events.registration.EventPoolMatcher.StudentScopeProfile;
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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RegistrationServiceTest {

    private RegistrationRepository registrationRepository;
    private RegistrationAllocationStore allocationStore;
    private RegistrationIdempotencyCache idempotencyCache;
    private AppUserRepository appUserRepository;
    private AuditService auditService;
    private OutboxPublisher outboxPublisher;
    private List<String> lifecycleEvents;
    private RegistrationService registrationService;

    private final Instant now = Instant.parse("2026-11-24T12:00:00Z");
    private final UUID studentId = UUID.randomUUID();
    private final UUID classId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    private AppUser activeStudent;
    private StudentScopeProfile defaultProfile;

    @BeforeEach
    void setUp() {
        registrationRepository = mock(RegistrationRepository.class);
        allocationStore = mock(RegistrationAllocationStore.class);
        idempotencyCache = new RegistrationIdempotencyCache(Clock.fixed(now, ZoneOffset.UTC));
        appUserRepository = mock(AppUserRepository.class);
        auditService = mock(AuditService.class);
        outboxPublisher = mock(OutboxPublisher.class);
        lifecycleEvents = new ArrayList<>();

        PlatformTransactionManager recordingTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                lifecycleEvents.add("TX_BEGIN");
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
                if (status.isRollbackOnly()) {
                    lifecycleEvents.add("TX_ROLLBACK");
                } else {
                    lifecycleEvents.add("TX_COMMIT");
                }
            }

            @Override
            public void rollback(TransactionStatus status) {
                lifecycleEvents.add("TX_ROLLBACK");
            }
        };

        registrationService = new RegistrationService(
                registrationRepository,
                allocationStore,
                idempotencyCache,
                appUserRepository,
                auditService,
                outboxPublisher,
                Clock.fixed(now, ZoneOffset.UTC),
                recordingTxManager
        );

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(studentId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("STUDENT"))
                .claim("classId", classId.toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_STUDENT")))
        );

        activeStudent = new AppUser(studentId, "sv001", "$2a$12$hash", "SV 1", "4651050001", classId, Set.of("STUDENT"));
        when(appUserRepository.findById(studentId)).thenReturn(Optional.of(activeStudent));

        defaultProfile = new StudentScopeProfile(
                classId, "K49CNTT1", "CNTT", (short) 49, "CNTT", "Công nghệ thông tin", (short) 49, "CNTT"
        );
        when(allocationStore.findStudentScopeProfile(studentId, classId)).thenReturn(Optional.of(defaultProfile));

        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false)
        ));
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, true, false, null)
        ));
        when(allocationStore.findActiveRegistration(eventId, studentId)).thenReturn(Optional.empty());
        when(allocationStore.lockEventForRegistration(eventId)).thenReturn(Optional.of(
                new LockedEventSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, 10, 0, 0)
        ));
        when(allocationStore.findInLockContext(eventId, studentId, classId, now)).thenReturn(
                new InLockContext(true, false, null, null)
        );
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.empty());
        when(allocationStore.findActiveRestriction(studentId, now)).thenReturn(Optional.empty());
        when(allocationStore.hasActiveRestriction(studentId, now)).thenReturn(false);
        when(allocationStore.isClassInEventAudience(eventId, classId)).thenReturn(true);
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of());

        doAnswer(inv -> {
            lifecycleEvents.add("AUDIT:" + inv.getArgument(2) + ":" + inv.getArgument(5) + ":" + inv.getArgument(6) + ":" + inv.getArgument(8));
            return null;
        }).when(auditService).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Đăng ký 0-pool thành công: bỏ qua lockEventPools và ghi Audit SAU KHI transaction DB đã commit với requestId")
    void registerCommitsDbTransactionBeforeCallingAudit() {
        when(allocationStore.claimSeatWithoutPoolAtomic(eq(eventId), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);

        RegistrationResponse res = registrationService.register(eventId, null, "trace-123");

        assertThat(res.status()).isEqualTo("REGISTERED");
        assertThat(res.poolId()).isNull();
        assertThat(res.waitOrder()).isNull();
        assertThat(res.waitPosition()).isNull();
        assertThat(res.alreadyRegistered()).isFalse();
        verify(allocationStore, never()).lockEventPools(any());
        verify(allocationStore, never()).findStudentScopeProfile(any(), any());
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN", "TX_COMMIT", "AUDIT:REGISTRATION_CREATE:SUCCESS:null:trace-123"
        );
    }

    @Test
    @DisplayName("0-pool đầy quota_total -> chuyển WAITING_LIST (không trả 409 CAPACITY_FULL)")
    void zeroPoolFullTransitionsToWaitingList() {
        when(allocationStore.lockEventForRegistration(eventId)).thenReturn(Optional.of(
                new LockedEventSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, 1, 1, 0)
        ));
        when(allocationStore.enqueueWaitlistWithoutPoolAtomic(eq(eventId), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(new WaitlistInsertResult(1L, 1));

        RegistrationResponse res = registrationService.register(eventId, null, "trace-wait");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isNull();
        assertThat(res.waitOrder()).isEqualTo(1L);
        assertThat(res.waitPosition()).isEqualTo(1);
        assertThat(res.alreadyRegistered()).isFalse();
        verify(allocationStore, never()).lockEventPools(any());
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN", "TX_COMMIT", "AUDIT:REGISTRATION_CREATE:SUCCESS:null:trace-wait"
        );
    }

    @Test
    @DisplayName("BUG-02: Mọi nhánh từ chối ghi action=REGISTRATION_REJECTED, outcome=REJECTED và requestId=traceId")
    void bug02AllRejectionBranchesRecordRegistrationRejectedAndTraceId() {
        // 1. EVENT_NOT_PUBLISHED (pre-lock)
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.DRAFT, now.plusSeconds(3600), false, true, false, null)
        ));
        assertPreLockRejectedAudit(ErrorCode.EVENT_NOT_PUBLISHED, "trace-draft");

        // 2. REGISTRATION_CLOSED (quá hạn, pre-lock)
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.minusSeconds(1), false, true, false, null)
        ));
        assertPreLockRejectedAudit(ErrorCode.REGISTRATION_CLOSED, "trace-deadline");

        // 3. REGISTRATION_CLOSED (registration_closed_early = true, pre-lock)
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), true, true, false, null)
        ));
        assertPreLockRejectedAudit(ErrorCode.REGISTRATION_CLOSED, "trace-early");

        // 4a. STUDENT_PENALIZED (pre-lock short-circuits before FOR UPDATE OF e)
        UUID restrictionId = UUID.randomUUID();
        UUID sourceEventId = UUID.randomUUID();
        Instant bannedUntil = now.plus(Duration.ofDays(7));
        ActiveRestrictionSummary restrictionSummary = new ActiveRestrictionSummary(restrictionId, sourceEventId, bannedUntil);
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, true, false, restrictionSummary)
        ));
        assertPreLockRejectedAudit(ErrorCode.STUDENT_PENALIZED, "trace-penalized-pre");
        verify(allocationStore, never()).lockEventForRegistration(any());

        // 4b. STUDENT_PENALIZED (in-lock re-check catches race after pre-lock)
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, true, false, null)
        ));
        when(allocationStore.findInLockContext(eventId, studentId, classId, now)).thenReturn(
                new InLockContext(true, false, null, restrictionSummary)
        );
        lifecycleEvents.clear();
        assertThatThrownBy(() -> registrationService.register(eventId, null, "trace-penalized"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.STUDENT_PENALIZED);
                    assertThat(apiEx.getDetails()).containsExactlyInAnyOrderEntriesOf(Map.of(
                            "restrictionId", restrictionId.toString(),
                            "sourceEventId", sourceEventId.toString(),
                            "bannedUntil", bannedUntil.toString()
                    ));
                });
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN", "TX_COMMIT", "AUDIT:REGISTRATION_REJECTED:REJECTED:STUDENT_PENALIZED:trace-penalized"
        );
        verify(auditService).record(
                eq(studentId), eq("STUDENT"), eq("REGISTRATION_REJECTED"), eq("EVENT"),
                eq(eventId.toString()), eq("REJECTED"), eq("STUDENT_PENALIZED"),
                argThat(details -> restrictionId.toString().equals(details.get("restrictionId"))
                        && sourceEventId.toString().equals(details.get("sourceEventId"))
                        && bannedUntil.toString().equals(details.get("bannedUntil"))),
                eq("trace-penalized")
        );

        // 5a. NOT_IN_AUDIENCE (pre-lock event_audience)
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, false, false, null)
        ));
        assertPreLockRejectedAudit(ErrorCode.NOT_IN_AUDIENCE, "trace-audience-pre");

        // 5b. NOT_IN_AUDIENCE (in-lock event_audience re-check)
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, true, false, null)
        ));
        when(allocationStore.findInLockContext(eventId, studentId, classId, now)).thenReturn(
                new InLockContext(false, false, null, null)
        );
        assertRejectedAudit(ErrorCode.NOT_IN_AUDIENCE, "trace-audience");

        // 6. NOT_IN_AUDIENCE (không khớp pool nào)
        UUID otherPoolId = UUID.randomUUID();
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, true, true, null)
        ));
        when(allocationStore.findInLockContext(eventId, studentId, classId, now)).thenReturn(
                new InLockContext(true, true, null, null)
        );
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(otherPoolId, eventId, "LOP", "K49CNTT2", 5, 0, 1, false, false, null)
        ));
        assertRejectedAudit(ErrorCode.NOT_IN_AUDIENCE, "trace-pool-mismatch");
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of());

        // 7. FORBIDDEN (user LOCKED) + traceId > 64 ký tự được cắt gọn
        activeStudent.setStatus(UserStatus.LOCKED);
        String longTrace = "x".repeat(80);
        assertThatThrownBy(() -> registrationService.register(eventId, null, longTrace))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
        verify(auditService).record(
                eq(studentId), eq("STUDENT"), eq("REGISTRATION_REJECTED"), eq("EVENT"),
                eq(eventId.toString()), eq("REJECTED"), eq("FORBIDDEN"), any(), eq("x".repeat(64))
        );
    }

    private void assertPreLockRejectedAudit(ErrorCode expectedCode, String traceId) {
        lifecycleEvents.clear();
        assertThatThrownBy(() -> registrationService.register(eventId, null, traceId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(expectedCode);
        assertThat(lifecycleEvents).containsExactly(
                "AUDIT:REGISTRATION_REJECTED:REJECTED:" + expectedCode.name() + ":" + traceId
        );
    }

    private void assertRejectedAudit(ErrorCode expectedCode, String traceId) {
        lifecycleEvents.clear();
        assertThatThrownBy(() -> registrationService.register(eventId, null, traceId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(expectedCode);
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN", "TX_COMMIT", "AUDIT:REGISTRATION_REJECTED:REJECTED:" + expectedCode.name() + ":" + traceId
        );
    }

    private void stubPooledContext() {
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, true, true, null)
        ));
        when(allocationStore.findInLockContext(eventId, studentId, classId, now)).thenReturn(
                new InLockContext(true, true, null, null)
        );
    }

    @Test
    @DisplayName("Rule A1: Chọn pool khớp có priority nhỏ nhất còn chỗ và gắn poolId (preload profile đúng 1 lần trước lock)")
    void poolAllocationRuleA1PriorityAsc() {
        stubPooledContext();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 5, 2, 1, false, true, null),
                new EventPoolRow(p2, eventId, "ALL", "ALL", 5, 0, 2, true, false, null)
        ));
        when(allocationStore.claimSeatWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);

        RegistrationResponse res = registrationService.register(eventId, null, "t-a1");

        assertThat(res.status()).isEqualTo("REGISTERED");
        assertThat(res.poolId()).isEqualTo(p1);
        verify(allocationStore, times(1)).findStudentScopeProfile(studentId, classId);
        verify(allocationStore, never()).claimSeatWithPoolAtomic(eq(eventId), eq(p2), any(), any(), any());
    }

    @Test
    @DisplayName("Rule A2: Pool đầy + allowOverflow=true -> mượn chỗ pool khớp kế tiếp")
    void poolAllocationRuleA2OverflowToNextPool() {
        stubPooledContext();
        UUID p3 = UUID.randomUUID();
        UUID p4 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p3, eventId, "KHOA", "CNTT", 20, 20, 3, true, false, null),
                new EventPoolRow(p4, eventId, "ALL", "ALL", 10, 1, 4, true, false, null)
        ));
        when(allocationStore.claimSeatWithPoolAtomic(eq(eventId), eq(p4), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);

        RegistrationResponse res = registrationService.register(eventId, null, "t-a2");

        assertThat(res.status()).isEqualTo("REGISTERED");
        assertThat(res.poolId()).isEqualTo(p4);
        verify(allocationStore, never()).claimSeatWithPoolAtomic(eq(eventId), eq(p3), any(), any(), any());
    }

    @Test
    @DisplayName("Rule A3: Pool đầy + allowOverflow=false (mandatory) -> DỪNG, vào WAITING_LIST đúng pool đó")
    void poolAllocationRuleA3MandatoryStopsWithoutOverflow() {
        stubPooledContext();
        UUID p1 = UUID.randomUUID();
        UUID p4 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 40, 40, 1, false, true, null),
                new EventPoolRow(p4, eventId, "ALL", "ALL", 10, 0, 4, true, false, null)
        ));
        when(allocationStore.enqueueWaitlistWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(new WaitlistInsertResult(7L, 2));

        RegistrationResponse res = registrationService.register(eventId, null, "t-a3");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isEqualTo(p1);
        assertThat(res.waitOrder()).isEqualTo(7L);
        assertThat(res.waitPosition()).isEqualTo(2);
        verify(allocationStore, never()).claimSeatWithPoolAtomic(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Rule A4: Hết mọi pool overflow -> vào WAITING_LIST của pool ưu tiên cao nhất khớp scope")
    void poolAllocationRuleA4AllOverflowExhaustedGoesToFirstMatchingPool() {
        stubPooledContext();
        UUID p3 = UUID.randomUUID();
        UUID p4 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p3, eventId, "KHOA", "CNTT", 20, 20, 3, true, false, null),
                new EventPoolRow(p4, eventId, "ALL", "ALL", 10, 10, 4, true, false, null)
        ));
        when(allocationStore.enqueueWaitlistWithPoolAtomic(eq(eventId), eq(p3), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(new WaitlistInsertResult(3L, 1));

        RegistrationResponse res = registrationService.register(eventId, null, "t-a4");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isEqualTo(p3);
        assertThat(res.waitOrder()).isEqualTo(3L);
    }

    @Test
    @DisplayName("Rule A5: Pool còn chỗ nhưng quota_total đã đầy -> WAITING_LIST (không trả 409)")
    void poolAllocationRuleA5QuotaTotalFullGoesToWaitlist() {
        UUID p1 = UUID.randomUUID();
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, true, true, null)
        ));
        when(allocationStore.lockEventForRegistration(eventId)).thenReturn(Optional.of(
                new LockedEventSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, 10, 10, 2)
        ));
        when(allocationStore.findInLockContext(eventId, studentId, classId, now)).thenReturn(
                new InLockContext(true, true, null, null)
        );
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 20, 5, 1, false, true, null)
        ));
        when(allocationStore.enqueueWaitlistWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(new WaitlistInsertResult(3L, 3));

        RegistrationResponse res = registrationService.register(eventId, null, "t-a5");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isEqualTo(p1);
        assertThat(res.waitOrder()).isEqualTo(3L);
        verify(allocationStore, never()).claimSeatWithPoolAtomic(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Rule A5/C4: Khi claimSeatWithPoolAtomic trả false (quota_total/pool đầy nguyên tử) -> vào WAITING_LIST không gọi decrementPoolUsed")
    void poolAllocationRuleA5CompensatesPoolUsedWhenQuotaIncrementFails() {
        UUID p1 = UUID.randomUUID();
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, true, true, null)
        ));
        when(allocationStore.lockEventForRegistration(eventId)).thenReturn(Optional.of(
                new LockedEventSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, 10, 9, 2)
        ));
        when(allocationStore.findInLockContext(eventId, studentId, classId, now)).thenReturn(
                new InLockContext(true, true, null, null)
        );
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 20, 5, 1, false, true, null)
        ));
        when(allocationStore.claimSeatWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(false);
        when(allocationStore.enqueueWaitlistWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(new WaitlistInsertResult(3L, 1));

        RegistrationResponse res = registrationService.register(eventId, null, "t-c4-guard");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isEqualTo(p1);
        assertThat(res.waitOrder()).isEqualTo(3L);
        assertThat(res.waitPosition()).isEqualTo(1);
        assertThat(res.alreadyRegistered()).isFalse();
        verify(allocationStore, never()).decrementPoolUsed(any());
    }

    @Test
    @DisplayName("Rule A6: reserved_until > now không cấp suất (overflow nếu allowOverflow, không thì WAITING_LIST); >= reserved_until thì cấp")
    void poolAllocationRuleA6ReservedUntil() {
        stubPooledContext();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        Instant futureReserve = now.plusSeconds(600);

        // Trường hợp 1: P1 reserved + allowOverflow=false -> WAITING_LIST ở P1
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 10, 0, 1, false, false, futureReserve),
                new EventPoolRow(p2, eventId, "ALL", "ALL", 10, 0, 2, true, false, null)
        ));
        when(allocationStore.enqueueWaitlistWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(new WaitlistInsertResult(1L, 1));

        RegistrationResponse res1 = registrationService.register(eventId, null, "t-a6-1");
        assertThat(res1.status()).isEqualTo("WAITING_LIST");
        assertThat(res1.poolId()).isEqualTo(p1);

        // Trường hợp 2: P1 reserved + allowOverflow=true -> overflow sang P2
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 10, 0, 1, true, false, futureReserve),
                new EventPoolRow(p2, eventId, "ALL", "ALL", 10, 0, 2, true, false, null)
        ));
        when(allocationStore.claimSeatWithPoolAtomic(eq(eventId), eq(p2), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);

        RegistrationResponse res2 = registrationService.register(eventId, null, "t-a6-2");
        assertThat(res2.status()).isEqualTo("REGISTERED");
        assertThat(res2.poolId()).isEqualTo(p2);

        // Trường hợp 3: now >= reserved_until -> P1 cấp bình thường
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 10, 0, 1, false, false, now)
        ));
        when(allocationStore.claimSeatWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);

        RegistrationResponse res3 = registrationService.register(eventId, null, "t-a6-3");
        assertThat(res3.status()).isEqualTo("REGISTERED");
        assertThat(res3.poolId()).isEqualTo(p1);
    }

    @Test
    @DisplayName("EventPoolMatcher khớp đúng LOP, KHOA, KHOI, ALL và từ chối CLB")
    void eventPoolMatcherScopeRules() {
        UUID poolId = UUID.randomUUID();
        assertThat(EventPoolMatcher.matches(new EventPoolRow(poolId, eventId, "ALL", "ALL", 1, 0, 1, false, false, null), defaultProfile)).isTrue();
        assertThat(EventPoolMatcher.matches(new EventPoolRow(poolId, eventId, "LOP", " k49cntt1 ", 1, 0, 1, false, false, null), defaultProfile)).isTrue();
        assertThat(EventPoolMatcher.matches(new EventPoolRow(poolId, eventId, "LOP", classId.toString(), 1, 0, 1, false, false, null), defaultProfile)).isTrue();
        assertThat(EventPoolMatcher.matches(new EventPoolRow(poolId, eventId, "KHOA", "CNTT", 1, 0, 1, false, false, null), defaultProfile)).isTrue();
        assertThat(EventPoolMatcher.matches(new EventPoolRow(poolId, eventId, "KHOA", "Công nghệ thông tin", 1, 0, 1, false, false, null), defaultProfile)).isTrue();
        assertThat(EventPoolMatcher.matches(new EventPoolRow(poolId, eventId, "KHOI", "K49", 1, 0, 1, false, false, null), defaultProfile)).isTrue();
        assertThat(EventPoolMatcher.matches(new EventPoolRow(poolId, eventId, "KHOI", "49", 1, 0, 1, false, false, null), defaultProfile)).isTrue();
        assertThat(EventPoolMatcher.matches(new EventPoolRow(poolId, eventId, "CLB", "IT_CLUB", 1, 0, 1, false, false, null), defaultProfile)).isFalse();
    }

    @Test
    @DisplayName("Idempotency-Key: từ chối 400 nếu sai định dạng, replay từ cache không gọi audit lần 2")
    void idempotencyKeyValidationAndCacheReplay() {
        assertThatThrownBy(() -> registrationService.register(eventId, "   ", "t-bad1"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> registrationService.register(eventId, "k".repeat(101), "t-bad2"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        when(allocationStore.claimSeatWithoutPoolAtomic(eq(eventId), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);
        RegistrationResponse first = registrationService.register(eventId, "idem-key-1", "t-1");
        assertThat(first.alreadyRegistered()).isFalse();

        when(allocationStore.findRegistrationById(first.id())).thenReturn(Optional.of(
                new RegistrationRow(first.id(), eventId, studentId, RegistrationStatus.REGISTERED, null, null, null, now)
        ));
        lifecycleEvents.clear();
        RegistrationResponse replay = registrationService.register(eventId, "idem-key-1", "t-2");
        assertThat(replay.alreadyRegistered()).isTrue();
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(lifecycleEvents).isEmpty();
    }

    @Test
    @DisplayName("Idempotency-Key fallback từ audit_logs: bản ghi cũ đã CANCELLED vẫn replay 200, không tạo dòng mới")
    void idempotencyKeyAuditFallbackPreventsReRegisterAfterCancel() {
        UUID cancelledId = UUID.randomUUID();
        when(allocationStore.findRegistrationIdByIdempotencyKey(eventId, studentId, "idem-cancel"))
                .thenReturn(Optional.of(cancelledId));
        when(allocationStore.findRegistrationById(cancelledId)).thenReturn(Optional.of(
                new RegistrationRow(cancelledId, eventId, studentId, RegistrationStatus.CANCELLED, null, null, null, now.minusSeconds(60))
        ));

        RegistrationResponse replay = registrationService.register(eventId, "idem-cancel", "t-replay");

        assertThat(replay.id()).isEqualTo(cancelledId);
        assertThat(replay.status()).isEqualTo("CANCELLED");
        assertThat(replay.alreadyRegistered()).isTrue();
        verify(allocationStore, never()).claimSeatWithoutPoolAtomic(any(), any(), any(), any());
        verify(allocationStore, never()).insertRegistration(any(), any(), any(), any(), any(), any(), anyLong(), any());
        verify(auditService, never()).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Warm cache replay luôn đọc mới từ DB cho mọi trạng thái (CANCELLED, NO_SHOW, WAITING_LIST, promoted) và không mở write TX")
    void warmCacheReplayRefreshesStatusFromDatabaseWithoutWriteTransaction() {
        UUID poolId = UUID.randomUUID();
        when(allocationStore.claimSeatWithoutPoolAtomic(eq(eventId), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);
        RegistrationResponse first = registrationService.register(eventId, "idem-warm-refresh", "t-init");
        UUID regId = first.id();

        // 1. CANCELLED
        when(allocationStore.findRegistrationById(regId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.CANCELLED, poolId, null, null, now)
        ));
        lifecycleEvents.clear();
        RegistrationResponse cancelledReplay = registrationService.register(eventId, "idem-warm-refresh", "t-cancel");
        assertThat(cancelledReplay.status()).isEqualTo("CANCELLED");
        assertThat(cancelledReplay.alreadyRegistered()).isTrue();
        assertThat(lifecycleEvents).isEmpty();

        // 2. NO_SHOW
        when(allocationStore.findRegistrationById(regId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.NO_SHOW, poolId, null, null, now)
        ));
        lifecycleEvents.clear();
        RegistrationResponse noShowReplay = registrationService.register(eventId, "idem-warm-refresh", "t-noshow");
        assertThat(noShowReplay.status()).isEqualTo("NO_SHOW");
        assertThat(noShowReplay.alreadyRegistered()).isTrue();
        assertThat(lifecycleEvents).isEmpty();

        // 3. WAITING_LIST (fresh waitPosition)
        when(allocationStore.findRegistrationById(regId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.WAITING_LIST, poolId, now, 5L, now)
        ));
        when(allocationStore.computeWaitPosition(eventId, poolId, 5L)).thenReturn(2);
        lifecycleEvents.clear();
        RegistrationResponse waitReplay = registrationService.register(eventId, "idem-warm-refresh", "t-wait");
        assertThat(waitReplay.status()).isEqualTo("WAITING_LIST");
        assertThat(waitReplay.waitOrder()).isEqualTo(5L);
        assertThat(waitReplay.waitPosition()).isEqualTo(2);
        assertThat(waitReplay.alreadyRegistered()).isTrue();
        assertThat(lifecycleEvents).isEmpty();

        // 4. Promoted REGISTERED
        when(allocationStore.findRegistrationById(regId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, now)
        ));
        lifecycleEvents.clear();
        RegistrationResponse promotedReplay = registrationService.register(eventId, "idem-warm-refresh", "t-promoted");
        assertThat(promotedReplay.status()).isEqualTo("REGISTERED");
        assertThat(promotedReplay.waitOrder()).isNull();
        assertThat(promotedReplay.waitPosition()).isNull();
        assertThat(promotedReplay.alreadyRegistered()).isTrue();
        assertThat(lifecycleEvents).isEmpty();

        verify(allocationStore, org.mockito.Mockito.times(1)).lockEventForRegistration(eventId);
    }

    @Test
    @DisplayName("Warm cache replay: nếu dòng DB không còn tồn tại thì evict cache key và rơi xuống luồng đăng ký")
    void warmCacheReplayEvictsMissingRowAndFallsThrough() {
        when(allocationStore.claimSeatWithoutPoolAtomic(eq(eventId), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);
        RegistrationResponse first = registrationService.register(eventId, "idem-evict", "t-1");

        when(allocationStore.findRegistrationById(first.id())).thenReturn(Optional.empty());
        when(allocationStore.findRegistrationIdByIdempotencyKey(eventId, studentId, "idem-evict"))
                .thenReturn(Optional.empty());

        RegistrationResponse second = registrationService.register(eventId, "idem-evict", "t-2");
        assertThat(second.alreadyRegistered()).isFalse();
        assertThat(second.id()).isNotEqualTo(first.id());
        verify(allocationStore, org.mockito.Mockito.times(2)).lockEventForRegistration(eventId);
    }

    @Test
    @DisplayName("Warm cache replay kiểm tra đầy đủ precondition giống cold path (ACTIVE, PUBLISHED, closedEarly, deadline)")
    void warmCacheReplayEnforcesIdenticalPreconditionsAsColdPath() {
        when(allocationStore.claimSeatWithoutPoolAtomic(eq(eventId), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);
        RegistrationResponse first = registrationService.register(eventId, "idem-precond", "t-1");
        when(allocationStore.findRegistrationById(first.id())).thenReturn(Optional.of(
                new RegistrationRow(first.id(), eventId, studentId, RegistrationStatus.REGISTERED, null, null, null, now)
        ));

        // 1. User LOCKED -> 403 FORBIDDEN + audit, không gọi lockEventForRegistration lần 2
        activeStudent.setStatus(UserStatus.LOCKED);
        assertPreLockRejectedAuditOnKey("idem-precond", ErrorCode.FORBIDDEN, "t-locked");
        activeStudent.setStatus(UserStatus.ACTIVE);

        // 2. Event CANCELLED -> 409 EVENT_NOT_PUBLISHED
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.CANCELLED, now.plusSeconds(3600), false, true, false, null)
        ));
        assertPreLockRejectedAuditOnKey("idem-precond", ErrorCode.EVENT_NOT_PUBLISHED, "t-cancelled");

        // 3. registrationClosedEarly -> 409 REGISTRATION_CLOSED
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), true, true, false, null)
        ));
        assertPreLockRejectedAuditOnKey("idem-precond", ErrorCode.REGISTRATION_CLOSED, "t-closed-early");

        // 4. Past deadline -> 409 REGISTRATION_CLOSED
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.minusSeconds(1), false, true, false, null)
        ));
        assertPreLockRejectedAuditOnKey("idem-precond", ErrorCode.REGISTRATION_CLOSED, "t-past-deadline");

        verify(allocationStore, org.mockito.Mockito.times(1)).lockEventForRegistration(eventId);
    }

    private void assertPreLockRejectedAuditOnKey(String idempotencyKey, ErrorCode expectedCode, String traceId) {
        lifecycleEvents.clear();
        assertThatThrownBy(() -> registrationService.register(eventId, idempotencyKey, traceId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(expectedCode);
        assertThat(lifecycleEvents).containsExactly(
                "AUDIT:REGISTRATION_REJECTED:REJECTED:" + expectedCode.name() + ":" + traceId
        );
    }

    @Test
    @DisplayName("Pre-lock audit_logs fallback và findActiveRegistration không khóa FOR UPDATE và không mở write TX")
    void preLockAuditFallbackAndActiveRegistrationAvoidEventRowLock() {
        UUID auditRegId = UUID.randomUUID();
        when(allocationStore.findRegistrationIdByIdempotencyKey(eventId, studentId, "idem-cold"))
                .thenReturn(Optional.of(auditRegId));
        when(allocationStore.findRegistrationById(auditRegId)).thenReturn(Optional.of(
                new RegistrationRow(auditRegId, eventId, studentId, RegistrationStatus.REGISTERED, null, null, null, now)
        ));

        lifecycleEvents.clear();
        RegistrationResponse auditReplay = registrationService.register(eventId, "idem-cold", "t-audit");
        assertThat(auditReplay.id()).isEqualTo(auditRegId);
        assertThat(auditReplay.alreadyRegistered()).isTrue();
        assertThat(lifecycleEvents).isEmpty();
        verify(allocationStore, never()).lockEventForRegistration(any());

        UUID activeId = UUID.randomUUID();
        when(allocationStore.findActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(activeId, eventId, studentId, RegistrationStatus.REGISTERED, null, null, null, now)
        ));
        lifecycleEvents.clear();
        RegistrationResponse activeReplay = registrationService.register(eventId, null, "t-active");
        assertThat(activeReplay.id()).isEqualTo(activeId);
        assertThat(activeReplay.alreadyRegistered()).isTrue();
        assertThat(lifecycleEvents).isEmpty();
        verify(allocationStore, never()).lockEventForRegistration(any());
    }

    @Test
    @DisplayName("allocateWithPools: khi claimSeatWithPoolAtomic trả false và allowOverflow=true -> tiếp tục overflow sang pool kế tiếp")
    void allocateWithPoolsOverflowsWhenIncrementPoolUsedReturnsZeroAndAllowOverflowTrue() {
        stubPooledContext();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "KHOA", "CNTT", 1, 0, 1, true, false, null),
                new EventPoolRow(p2, eventId, "ALL", "ALL", 5, 0, 2, true, false, null)
        ));
        when(allocationStore.claimSeatWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(false);
        when(allocationStore.claimSeatWithPoolAtomic(eq(eventId), eq(p2), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);

        RegistrationResponse res = registrationService.register(eventId, null, "t-race-overflow");

        assertThat(res.status()).isEqualTo("REGISTERED");
        assertThat(res.poolId()).isEqualTo(p2);
        verify(allocationStore).claimSeatWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now));
        verify(allocationStore).claimSeatWithPoolAtomic(eq(eventId), eq(p2), any(UUID.class), eq(studentId), eq(now));
    }

    @Test
    @DisplayName("allocateWithPools: khi claimSeatWithPoolAtomic trả false và allowOverflow=false -> gán đúng targetWaitlistPool, không nhảy sang pool sau")
    void allocateWithPoolsAssignsNoOverflowPoolToWaitlistWhenIncrementPoolUsedReturnsZero() {
        stubPooledContext();
        UUID p0 = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p0, eventId, "KHOI", "K49", 5, 5, 1, true, false, null),
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 1, 0, 2, false, false, null),
                new EventPoolRow(p2, eventId, "ALL", "ALL", 5, 0, 3, true, false, null)
        ));
        when(allocationStore.claimSeatWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(false);
        when(allocationStore.enqueueWaitlistWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(new WaitlistInsertResult(4L, 1));

        RegistrationResponse res = registrationService.register(eventId, null, "t-race-no-overflow");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isEqualTo(p1);
        assertThat(res.waitOrder()).isEqualTo(4L);
        assertThat(res.waitPosition()).isEqualTo(1);
        verify(allocationStore).claimSeatWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now));
        verify(allocationStore, never()).claimSeatWithPoolAtomic(eq(eventId), eq(p2), any(), any(), any());
    }

    @Test
    @DisplayName("Fallback in-lock StudentScopeProfile khi pool được thêm giữa pre-lock và FOR UPDATE OF e")
    void registerFallsBackToInLockStudentScopeProfileWhenPoolAppearsAfterPreCheck() {
        when(allocationStore.findPreconditionContext(eventId, studentId, classId, now)).thenReturn(Optional.of(
                new PreconditionContext(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, true, false, null)
        ));
        when(allocationStore.findInLockContext(eventId, studentId, classId, now)).thenReturn(
                new InLockContext(true, true, null, null)
        );
        UUID p1 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "ALL", "ALL", 5, 0, 1, false, false, null)
        ));
        when(allocationStore.claimSeatWithPoolAtomic(eq(eventId), eq(p1), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);

        RegistrationResponse res = registrationService.register(eventId, null, "t-pool-race");

        assertThat(res.status()).isEqualTo("REGISTERED");
        assertThat(res.poolId()).isEqualTo(p1);
        verify(allocationStore, times(1)).findStudentScopeProfile(studentId, classId);
    }

    @Test
    @DisplayName("Lỗi ghi audit sau commit không làm fail kết quả đăng ký đã commit")
    void registerReturnsCommittedResponseWhenPostCommitAuditThrows() {
        when(allocationStore.claimSeatWithoutPoolAtomic(eq(eventId), any(UUID.class), eq(studentId), eq(now)))
                .thenReturn(true);
        doThrow(new RuntimeException("audit storage unavailable"))
                .when(auditService)
                .record(any(), any(), any(), any(), any(), any(), any(), any(), any());

        RegistrationResponse res = registrationService.register(eventId, null, "trace-audit-fail");

        assertThat(res.status()).isEqualTo("REGISTERED");
        assertThat(res.alreadyRegistered()).isFalse();
        assertThat(lifecycleEvents).containsExactly("TX_BEGIN", "TX_COMMIT");
        verify(auditService).record(
                eq(studentId),
                eq("STUDENT"),
                eq("REGISTRATION_CREATE"),
                eq("REGISTRATION"),
                eq(res.id().toString()),
                eq("SUCCESS"),
                isNull(),
                any(),
                eq("trace-audit-fail")
        );
    }

    @Test
    @DisplayName("QE-40: chặn role khác STUDENT, chặn tài khoản LOCKED (+audit) và chặn Idempotency-Key sai độ dài")
    void cancelRejectsNonStudentLockedUserAndInvalidIdempotencyKey() {
        Jwt ownerJwt = Jwt.withTokenValue("tok-owner")
                .header("alg", "HS256")
                .subject(studentId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(ownerJwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, null, "t-non-student"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        // Restore STUDENT auth
        Jwt studentJwt = Jwt.withTokenValue("tok-student")
                .header("alg", "HS256")
                .subject(studentId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("STUDENT"))
                .claim("classId", classId.toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(studentJwt, null, List.of(new SimpleGrantedAuthority("ROLE_STUDENT")))
        );

        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, "   ", "t-empty-key"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, "x".repeat(101), "t-long-key"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        activeStudent.setStatus(UserStatus.LOCKED);
        lifecycleEvents.clear();
        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, null, "t-locked"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(lifecycleEvents).containsExactly("AUDIT:REGISTRATION_CANCEL:REJECTED:FORBIDDEN:t-locked");
        verify(allocationStore, never()).lockEventForCancel(any());
    }

    @Test
    @DisplayName("QE-40 C3: REGISTERED hủy đúng mốc startAt - 12h và sau mốc đều bị chặn 409 CANCELLATION_CUTOFF_PASSED")
    void cancelRegisteredAtOrAfter12hCutoffThrowsConflictAndRecordsAuditAfterTx() {
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        Instant exactCutoffStart = now.plus(Duration.ofHours(12));

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Sự kiện Test", EventStatus.PUBLISHED, exactCutoffStart, now.minusSeconds(60), false, 10, 5
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, now.minusSeconds(3600))
        ));

        lifecycleEvents.clear();
        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, null, "t-c3-exact"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.CANCELLATION_CUTOFF_PASSED);

        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:REGISTRATION_CANCEL:REJECTED:CANCELLATION_CUTOFF_PASSED:t-c3-exact"
        );
        verify(allocationStore, never()).markRegistrationCancelled(any(), any(), any());
        verify(allocationStore, never()).decrementPoolUsed(any());
        verify(allocationStore, never()).decrementEventRegisteredCount(any());
        verify(outboxPublisher, never()).publish(any(), any());
    }

    @Test
    @DisplayName("QE-40: REGISTERED hủy trước mốc 12h khi hàng chờ trống -> hoàn đúng pool_id và registered_count")
    void cancelRegisteredBeforeCutoffWithEmptyWaitlistRefundsExactPoolAndCount() {
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(12)).plusSeconds(1);

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Sự kiện Test", EventStatus.PUBLISHED, startAt, now.plusSeconds(1000), false, 10, 4
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, now.minusSeconds(600))
        ));
        when(allocationStore.markRegistrationCancelled(regId, RegistrationStatus.REGISTERED, now)).thenReturn(1);
        when(allocationStore.lockEventPoolById(eventId, poolId)).thenReturn(Optional.of(
                new EventPoolRow(poolId, eventId, "LOP", "K49CNTT1", 5, 4, 1, false, true, null)
        ));
        when(allocationStore.decrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.decrementEventRegisteredCount(eventId)).thenReturn(1);
        when(allocationStore.lockNextWaitlistCandidateSkipLocked(eq(eventId), eq(poolId), any())).thenReturn(Optional.empty());

        lifecycleEvents.clear();
        CancelRegistrationResponse res = registrationService.cancelMyRegistration(eventId, null, "t-refund");

        assertThat(res).isEqualTo(new CancelRegistrationResponse(regId, "CANCELLED"));
        verify(allocationStore).decrementPoolUsed(poolId);
        verify(allocationStore).decrementEventRegisteredCount(eventId);
        verify(outboxPublisher, never()).publish(any(), any());
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:REGISTRATION_CANCEL:SUCCESS:null:t-refund"
        );
    }

    @Test
    @DisplayName("QE-40: WAITING_LIST hủy sau mốc 12h và sau deadline vẫn thành công, không chạm quota và không promote")
    void cancelWaitingListAfter12hCutoffAndDeadlineSucceedsWithoutTouchingQuota() {
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(2));
        Instant pastDeadline = now.minus(Duration.ofHours(5));

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Sự kiện Test", EventStatus.PUBLISHED, startAt, pastDeadline, true, 10, 10
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.WAITING_LIST, poolId, now.minusSeconds(300), 3L, now.minusSeconds(300))
        ));
        when(allocationStore.markRegistrationCancelled(regId, RegistrationStatus.WAITING_LIST, now)).thenReturn(1);

        lifecycleEvents.clear();
        CancelRegistrationResponse res = registrationService.cancelMyRegistration(eventId, null, "t-wl-cancel");

        assertThat(res).isEqualTo(new CancelRegistrationResponse(regId, "CANCELLED"));
        verify(allocationStore, never()).decrementPoolUsed(any());
        verify(allocationStore, never()).decrementEventRegisteredCount(any());
        verify(allocationStore, never()).lockNextWaitlistCandidateSkipLocked(any(), any(), any());
        verify(outboxPublisher, never()).publish(any(), any());
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:REGISTRATION_CANCEL:SUCCESS:null:t-wl-cancel"
        );
    }

    @Test
    @DisplayName("QE-40: Auto-promote vẫn chạy sau registration_deadline và closedEarly miễn trước startAt - 12h, đẩy Outbox NOTIFY_WAITLIST_PROMOTED")
    void cancelRegisteredPromotesEligibleWaitlistAfterDeadlineAndPublishesOutbox() {
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        UUID candidateRegId = UUID.randomUUID();
        UUID candidateStudentId = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(20));
        Instant pastDeadline = now.minus(Duration.ofHours(1));

        AppUser candidateUser = new AppUser(
                candidateStudentId, "sv002", "$2a$12$hash", "SV 2", "4651050002", classId, Set.of("STUDENT")
        );
        when(appUserRepository.findById(candidateStudentId)).thenReturn(Optional.of(candidateUser));
        when(allocationStore.hasActiveRestriction(candidateStudentId, now)).thenReturn(false);
        when(allocationStore.isClassInEventAudience(eventId, classId)).thenReturn(true);
        when(allocationStore.findStudentScopeProfile(candidateStudentId, classId)).thenReturn(Optional.of(defaultProfile));

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Workshop Java 21", EventStatus.PUBLISHED, startAt, pastDeadline, true, 10, 10
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, now.minusSeconds(1000))
        ));
        when(allocationStore.markRegistrationCancelled(regId, RegistrationStatus.REGISTERED, now)).thenReturn(1);
        when(allocationStore.lockEventPoolById(eventId, poolId)).thenReturn(Optional.of(
                new EventPoolRow(poolId, eventId, "LOP", "K49CNTT1", 5, 5, 1, false, true, null)
        ));
        when(allocationStore.decrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.decrementEventRegisteredCount(eventId)).thenReturn(1);

        RegistrationRow candidateRow = new RegistrationRow(
                candidateRegId, eventId, candidateStudentId, RegistrationStatus.WAITING_LIST, poolId, now.minusSeconds(500), 1L, now.minusSeconds(500)
        );
        when(allocationStore.lockNextWaitlistCandidateSkipLocked(eq(eventId), eq(poolId), any()))
                .thenReturn(Optional.of(candidateRow));
        when(allocationStore.incrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);
        when(allocationStore.promoteRegistrationToRegistered(candidateRegId, now)).thenReturn(1);

        lifecycleEvents.clear();
        CancelRegistrationResponse res = registrationService.cancelMyRegistration(eventId, null, "t-promote");

        assertThat(res).isEqualTo(new CancelRegistrationResponse(regId, "CANCELLED"));
        verify(outboxPublisher).publish(eq("NOTIFY_WAITLIST_PROMOTED"), argThat(payload ->
                candidateStudentId.toString().equals(payload.get("userId"))
                        && eventId.toString().equals(payload.get("eventId"))
                        && candidateRegId.toString().equals(payload.get("registrationId"))
                        && poolId.toString().equals(payload.get("poolId"))
                        && "Workshop Java 21".equals(payload.get("eventTitle"))
                        && payload.get("title") != null
                        && payload.get("body") != null
        ));
        verify(auditService).record(
                isNull(), eq("SYSTEM"), eq("WAITLIST_PROMOTED"), eq("REGISTRATION"),
                eq(candidateRegId.toString()), eq("SUCCESS"), isNull(),
                argThat(details -> Long.valueOf(1L).equals(details.get("previousWaitOrder"))
                        && candidateStudentId.toString().equals(details.get("promotedStudentId"))),
                eq("t-promote")
        );
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:REGISTRATION_CANCEL:SUCCESS:null:t-promote",
                "AUDIT:WAITLIST_PROMOTED:SUCCESS:null:t-promote"
        );
    }

    @Test
    @DisplayName("QE-40: Skip #01 LOCKED, #02 PENALIZED, #03 NOT_IN_AUDIENCE, #04 OUT_OF_POOL_SCOPE và đôn #05")
    void cancelSkipsIneligibleCandidatesWithSpecificReasonsAndPromotesNextValid() {
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        UUID otherClassId = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(24));

        UUID s1 = UUID.randomUUID();
        UUID r1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        UUID s3 = UUID.randomUUID();
        UUID r3 = UUID.randomUUID();
        UUID s4 = UUID.randomUUID();
        UUID r4 = UUID.randomUUID();
        UUID s5 = UUID.randomUUID();
        UUID r5 = UUID.randomUUID();

        AppUser u1Locked = new AppUser(s1, "sv101", "h", "U1", "4651050101", classId, Set.of("STUDENT"));
        u1Locked.setStatus(UserStatus.LOCKED);
        AppUser u2Penalized = new AppUser(s2, "sv102", "h", "U2", "4651050102", classId, Set.of("STUDENT"));
        AppUser u3NotAudience = new AppUser(s3, "sv103", "h", "U3", "4651050103", otherClassId, Set.of("STUDENT"));
        AppUser u4WrongScope = new AppUser(s4, "sv104", "h", "U4", "4651050104", otherClassId, Set.of("STUDENT"));
        AppUser u5Valid = new AppUser(s5, "sv105", "h", "U5", "4651050105", classId, Set.of("STUDENT"));

        when(appUserRepository.findById(s1)).thenReturn(Optional.of(u1Locked));
        when(appUserRepository.findById(s2)).thenReturn(Optional.of(u2Penalized));
        when(appUserRepository.findById(s3)).thenReturn(Optional.of(u3NotAudience));
        when(appUserRepository.findById(s4)).thenReturn(Optional.of(u4WrongScope));
        when(appUserRepository.findById(s5)).thenReturn(Optional.of(u5Valid));

        when(allocationStore.hasActiveRestriction(s2, now)).thenReturn(true);
        when(allocationStore.hasActiveRestriction(s3, now)).thenReturn(false);
        when(allocationStore.hasActiveRestriction(s4, now)).thenReturn(false);
        when(allocationStore.hasActiveRestriction(s5, now)).thenReturn(false);

        when(allocationStore.isClassInEventAudience(eventId, otherClassId)).thenReturn(false).thenReturn(true);
        when(allocationStore.isClassInEventAudience(eventId, classId)).thenReturn(true);

        when(allocationStore.findStudentScopeProfile(s4, otherClassId)).thenReturn(Optional.of(
                new StudentScopeProfile(otherClassId, "K49CNTT2", "CNTT", (short) 49, "CNTT", "CNTT", (short) 49, "CNTT")
        ));
        when(allocationStore.findStudentScopeProfile(s5, classId)).thenReturn(Optional.of(defaultProfile));

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Event Skip", EventStatus.PUBLISHED, startAt, now.plusSeconds(3600), false, 10, 5
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, now.minusSeconds(1000))
        ));
        when(allocationStore.markRegistrationCancelled(regId, RegistrationStatus.REGISTERED, now)).thenReturn(1);
        when(allocationStore.lockEventPoolById(eventId, poolId)).thenReturn(Optional.of(
                new EventPoolRow(poolId, eventId, "LOP", "K49CNTT1", 5, 5, 1, false, true, null)
        ));
        when(allocationStore.decrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.decrementEventRegisteredCount(eventId)).thenReturn(1);

        RegistrationRow row1 = new RegistrationRow(r1, eventId, s1, RegistrationStatus.WAITING_LIST, poolId, now, 1L, now);
        RegistrationRow row2 = new RegistrationRow(r2, eventId, s2, RegistrationStatus.WAITING_LIST, poolId, now, 2L, now);
        RegistrationRow row3 = new RegistrationRow(r3, eventId, s3, RegistrationStatus.WAITING_LIST, poolId, now, 3L, now);
        RegistrationRow row4 = new RegistrationRow(r4, eventId, s4, RegistrationStatus.WAITING_LIST, poolId, now, 4L, now);
        RegistrationRow row5 = new RegistrationRow(r5, eventId, s5, RegistrationStatus.WAITING_LIST, poolId, now, 5L, now);

        List<Integer> excludedSizes = new ArrayList<>();
        when(allocationStore.lockNextWaitlistCandidateSkipLocked(eq(eventId), eq(poolId), any()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    Collection<UUID> excluded = (Collection<UUID>) inv.getArgument(2);
                    excludedSizes.add(excluded.size());
                    if (!excluded.contains(r1)) return Optional.of(row1);
                    if (!excluded.contains(r2)) return Optional.of(row2);
                    if (!excluded.contains(r3)) return Optional.of(row3);
                    if (!excluded.contains(r4)) return Optional.of(row4);
                    return Optional.of(row5);
                });
        when(allocationStore.incrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);
        when(allocationStore.promoteRegistrationToRegistered(r5, now)).thenReturn(1);

        lifecycleEvents.clear();
        CancelRegistrationResponse res = registrationService.cancelMyRegistration(eventId, null, "t-skip-chain");

        assertThat(res).isEqualTo(new CancelRegistrationResponse(regId, "CANCELLED"));
        assertThat(excludedSizes).containsExactly(0, 1, 2, 3, 4);
        verify(allocationStore, never()).promoteRegistrationToRegistered(eq(r1), any());
        verify(allocationStore, never()).promoteRegistrationToRegistered(eq(r2), any());
        verify(allocationStore, never()).promoteRegistrationToRegistered(eq(r3), any());
        verify(allocationStore, never()).promoteRegistrationToRegistered(eq(r4), any());
        verify(allocationStore).promoteRegistrationToRegistered(r5, now);

        verify(outboxPublisher, times(1)).publish(eq("NOTIFY_WAITLIST_PROMOTED"), argThat(p -> s5.toString().equals(p.get("userId"))));
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:REGISTRATION_CANCEL:SUCCESS:null:t-skip-chain",
                "AUDIT:WAITLIST_PROMOTE_SKIPPED:REJECTED:USER_NOT_ACTIVE:t-skip-chain",
                "AUDIT:WAITLIST_PROMOTE_SKIPPED:REJECTED:STUDENT_PENALIZED:t-skip-chain",
                "AUDIT:WAITLIST_PROMOTE_SKIPPED:REJECTED:NOT_IN_AUDIENCE:t-skip-chain",
                "AUDIT:WAITLIST_PROMOTE_SKIPPED:REJECTED:OUT_OF_POOL_SCOPE:t-skip-chain",
                "AUDIT:WAITLIST_PROMOTED:SUCCESS:null:t-skip-chain"
        );
    }

    @Test
    @DisplayName("QE-40: Hủy lặp khi đã CANCELLED trả 200 lũy biến và replay Idempotency-Key cũ không hủy đăng ký mới")
    void cancelRepeatAndIdempotencyReplayDoNotDoubleDecrementOrCancelNewRegistration() {
        UUID oldRegId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(24));

        // 1. Repeat cancel without Idempotency-Key when latest row is already CANCELLED
        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Event Idem", EventStatus.PUBLISHED, startAt, now.plusSeconds(3600), false, 10, 5
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.empty());
        when(allocationStore.findLatestRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(oldRegId, eventId, studentId, RegistrationStatus.CANCELLED, poolId, null, null, now.minusSeconds(100))
        ));

        lifecycleEvents.clear();
        CancelRegistrationResponse repeatRes = registrationService.cancelMyRegistration(eventId, null, "t-repeat");
        assertThat(repeatRes).isEqualTo(new CancelRegistrationResponse(oldRegId, "CANCELLED"));
        verify(allocationStore, never()).markRegistrationCancelled(any(), any(), any());
        verify(allocationStore, never()).decrementPoolUsed(any());
        verify(allocationStore, never()).decrementEventRegisteredCount(any());
        assertThat(lifecycleEvents).containsExactly("TX_BEGIN", "TX_COMMIT");

        // 2. Replay with Idempotency-Key after DB audit fallback (warm cache empty -> DB hit -> cached)
        UUID cancelledViaKeyId = UUID.randomUUID();
        when(allocationStore.findCancelledRegistrationIdByIdempotencyKey(eventId, studentId, "cancel-k1"))
                .thenReturn(Optional.of(cancelledViaKeyId));

        lifecycleEvents.clear();
        CancelRegistrationResponse coldReplay = registrationService.cancelMyRegistration(eventId, "cancel-k1", "t-cold");
        CancelRegistrationResponse warmReplay = registrationService.cancelMyRegistration(eventId, "cancel-k1", "t-warm");

        assertThat(coldReplay).isEqualTo(new CancelRegistrationResponse(cancelledViaKeyId, "CANCELLED"));
        assertThat(warmReplay).isEqualTo(new CancelRegistrationResponse(cancelledViaKeyId, "CANCELLED"));
        assertThat(lifecycleEvents).isEmpty();
        verify(allocationStore, times(1)).lockEventForCancel(eventId);
    }

    @Test
    @DisplayName("QE-40: Sự kiện DRAFT/CANCELLED trả 404, chưa đăng ký trả 404, NO_SHOW trả 409 VERSION_CONFLICT")
    void cancelHandlesDraftCancelledNotRegisteredAndNoShowStatuses() {
        Instant startAt = now.plus(Duration.ofHours(24));

        // DRAFT (pre-check short-circuits before lockEventForCancel) -> 404 NOT_FOUND
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.DRAFT, now.plusSeconds(3600), false)
        ));
        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, null, "t-draft"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
        verify(allocationStore, never()).lockEventForCancel(eventId);

        // CANCELLED event (pre-check short-circuits) -> 404 NOT_FOUND
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.CANCELLED, now.plusSeconds(3600), false)
        ));
        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, null, "t-cancelled-evt"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
        verify(allocationStore, never()).lockEventForCancel(eventId);

        // Race: pre-check saw PUBLISHED, but inside TX lockEventForCancel sees CANCELLED -> 404 NOT_FOUND
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false)
        ));
        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(eventId, "Cancelled Race", EventStatus.CANCELLED, startAt, now.plusSeconds(3600), false, 10, 0)
        ));
        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, null, "t-cancelled-race"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);

        // Never registered -> 404 NOT_FOUND
        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(eventId, "Published", EventStatus.PUBLISHED, startAt, now.plusSeconds(3600), false, 10, 0)
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.empty());
        when(allocationStore.findLatestRegistration(eventId, studentId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, null, "t-none"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);

        // NO_SHOW -> 409 VERSION_CONFLICT + audit
        UUID noShowId = UUID.randomUUID();
        when(allocationStore.findLatestRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(noShowId, eventId, studentId, RegistrationStatus.NO_SHOW, null, null, null, now.minusSeconds(100))
        ));
        lifecycleEvents.clear();
        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, null, "t-noshow"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VERSION_CONFLICT);
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:REGISTRATION_CANCEL:REJECTED:VERSION_CONFLICT:t-noshow"
        );
    }

    @Test
    @DisplayName("QE-40: Sự kiện 0-pool (legacy poolId == null) hoàn registered_count và đôn candidate pool_id IS NULL")
    void cancelZeroPoolEventRefundsCountAndPromotesNullPoolCandidate() {
        UUID regId = UUID.randomUUID();
        UUID candidateRegId = UUID.randomUUID();
        UUID candidateStudentId = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(20));

        AppUser candidateUser = new AppUser(
                candidateStudentId, "sv003", "$2a$12$hash", "SV 3", "4651050003", classId, Set.of("STUDENT")
        );
        when(appUserRepository.findById(candidateStudentId)).thenReturn(Optional.of(candidateUser));
        when(allocationStore.hasActiveRestriction(candidateStudentId, now)).thenReturn(false);
        when(allocationStore.isClassInEventAudience(eventId, classId)).thenReturn(true);

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Legacy Event", EventStatus.PUBLISHED, startAt, now.plusSeconds(3600), false, 5, 5
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, null, null, null, now.minusSeconds(1000))
        ));
        when(allocationStore.markRegistrationCancelled(regId, RegistrationStatus.REGISTERED, now)).thenReturn(1);
        when(allocationStore.decrementEventRegisteredCount(eventId)).thenReturn(1);
        when(allocationStore.lockNextWaitlistCandidateSkipLocked(eq(eventId), isNull(), any())).thenReturn(Optional.of(
                new RegistrationRow(candidateRegId, eventId, candidateStudentId, RegistrationStatus.WAITING_LIST, null, now.minusSeconds(100), 1L, now.minusSeconds(100))
        ));
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);
        when(allocationStore.promoteRegistrationToRegistered(candidateRegId, now)).thenReturn(1);

        CancelRegistrationResponse res = registrationService.cancelMyRegistration(eventId, null, "t-legacy");

        assertThat(res).isEqualTo(new CancelRegistrationResponse(regId, "CANCELLED"));
        verify(allocationStore, never()).lockEventPoolById(any(), any());
        verify(allocationStore, never()).decrementPoolUsed(any());
        verify(outboxPublisher).publish(eq("NOTIFY_WAITLIST_PROMOTED"), argThat(payload ->
                candidateStudentId.toString().equals(payload.get("userId"))
                        && !payload.containsKey("poolId")
        ));
    }

    @Test
    @DisplayName("QE-40: Chặn hủy REGISTERED nếu đã điểm danh ACCEPTED (409 ALREADY_CHECKED_IN) hoặc PENDING (409 VERSION_CONFLICT)")
    void cancelRegisteredBlockedWhenBlockingAttendanceExists() {
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(24));

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Sự kiện Điểm Danh Sớm", EventStatus.PUBLISHED, startAt, now.plusSeconds(3600), false, 10, 5
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, now.minusSeconds(600))
        ));

        // 1. ACCEPTED attendance -> 409 ALREADY_CHECKED_IN
        when(allocationStore.findBlockingAttendanceStatus(eventId, studentId)).thenReturn(Optional.of("ACCEPTED"));
        lifecycleEvents.clear();
        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, null, "t-att-accepted"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.ALREADY_CHECKED_IN);
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:REGISTRATION_CANCEL:REJECTED:ALREADY_CHECKED_IN:t-att-accepted"
        );

        // 2. PENDING evidence attendance -> 409 VERSION_CONFLICT
        when(allocationStore.findBlockingAttendanceStatus(eventId, studentId)).thenReturn(Optional.of("PENDING"));
        lifecycleEvents.clear();
        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, null, "t-att-pending"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VERSION_CONFLICT);
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:REGISTRATION_CANCEL:REJECTED:VERSION_CONFLICT:t-att-pending"
        );

        verify(allocationStore, never()).markRegistrationCancelled(any(), any(), any());
        verify(allocationStore, never()).decrementPoolUsed(any());
        verify(allocationStore, never()).decrementEventRegisteredCount(any());
        verify(outboxPublisher, never()).publish(any(), any());
    }

    @Test
    @DisplayName("QE-40: Lỗi Audit sau commit không trả 500 và không làm rơi các bản ghi audit tiếp theo")
    void cancelPostTxAuditFailureDoesNotReturn500OrDropSubsequentAudits() {
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        UUID skippedId = UUID.randomUUID();
        UUID skippedRegId = UUID.randomUUID();
        UUID validId = UUID.randomUUID();
        UUID validRegId = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(24));

        AppUser skippedUser = new AppUser(skippedId, "sv201", "h", "Skipped", "4651050201", classId, Set.of("STUDENT"));
        skippedUser.setStatus(UserStatus.LOCKED);
        AppUser validUser = new AppUser(validId, "sv202", "h", "Valid", "4651050202", classId, Set.of("STUDENT"));

        when(appUserRepository.findById(skippedId)).thenReturn(Optional.of(skippedUser));
        when(appUserRepository.findById(validId)).thenReturn(Optional.of(validUser));
        when(allocationStore.hasActiveRestriction(validId, now)).thenReturn(false);
        when(allocationStore.isClassInEventAudience(eventId, classId)).thenReturn(true);
        when(allocationStore.findStudentScopeProfile(validId, classId)).thenReturn(Optional.of(defaultProfile));

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Event Audit Resilient", EventStatus.PUBLISHED, startAt, now.plusSeconds(3600), false, 10, 5
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, now.minusSeconds(1000))
        ));
        when(allocationStore.markRegistrationCancelled(regId, RegistrationStatus.REGISTERED, now)).thenReturn(1);
        when(allocationStore.lockEventPoolById(eventId, poolId)).thenReturn(Optional.of(
                new EventPoolRow(poolId, eventId, "LOP", "K49CNTT1", 5, 5, 1, false, true, null)
        ));
        when(allocationStore.decrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.decrementEventRegisteredCount(eventId)).thenReturn(1);

        RegistrationRow rowSkipped = new RegistrationRow(skippedRegId, eventId, skippedId, RegistrationStatus.WAITING_LIST, poolId, now, 1L, now);
        RegistrationRow rowValid = new RegistrationRow(validRegId, eventId, validId, RegistrationStatus.WAITING_LIST, poolId, now, 2L, now);
        when(allocationStore.lockNextWaitlistCandidateSkipLocked(eq(eventId), eq(poolId), any()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    Collection<UUID> excluded = (Collection<UUID>) inv.getArgument(2);
                    return !excluded.contains(skippedRegId) ? Optional.of(rowSkipped) : Optional.of(rowValid);
                });
        when(allocationStore.incrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);
        when(allocationStore.promoteRegistrationToRegistered(validRegId, now)).thenReturn(1);

        doThrow(new RuntimeException("Simulated audit DB failure"))
                .when(auditService).record(any(), any(), eq("REGISTRATION_CANCEL"), any(), any(), any(), any(), any(), any());

        lifecycleEvents.clear();
        CancelRegistrationResponse res = registrationService.cancelMyRegistration(eventId, null, "t-audit-resilient");

        assertThat(res).isEqualTo(new CancelRegistrationResponse(regId, "CANCELLED"));
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:WAITLIST_PROMOTE_SKIPPED:REJECTED:USER_NOT_ACTIVE:t-audit-resilient",
                "AUDIT:WAITLIST_PROMOTED:SUCCESS:null:t-audit-resilient"
        );
    }

    @Test
    @DisplayName("QE-40: Pool đang trong reserved_until > now -> hoàn suất nhưng không đôn waitlist")
    void cancelRegisteredWithReservedUntilInFutureRefundsSlotWithoutPromoting() {
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(24));

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Reserved Pool Event", EventStatus.PUBLISHED, startAt, now.plusSeconds(3600), false, 10, 5
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, now.minusSeconds(600))
        ));
        when(allocationStore.markRegistrationCancelled(regId, RegistrationStatus.REGISTERED, now)).thenReturn(1);
        when(allocationStore.lockEventPoolById(eventId, poolId)).thenReturn(Optional.of(
                new EventPoolRow(poolId, eventId, "LOP", "K49CNTT1", 5, 5, 1, false, true, now.plus(Duration.ofHours(2)))
        ));
        when(allocationStore.decrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.decrementEventRegisteredCount(eventId)).thenReturn(1);

        CancelRegistrationResponse res = registrationService.cancelMyRegistration(eventId, null, "t-reserved");

        assertThat(res).isEqualTo(new CancelRegistrationResponse(regId, "CANCELLED"));
        verify(allocationStore).decrementPoolUsed(poolId);
        verify(allocationStore).decrementEventRegisteredCount(eventId);
        verify(allocationStore, never()).lockNextWaitlistCandidateSkipLocked(any(), any(), any());
        verify(outboxPublisher, never()).publish(any(), any());
    }

    @Test
    @DisplayName("QE-40: Toàn bộ waitlist không hợp lệ -> hoàn suất thực sự và ghi đủ audit WAITLIST_PROMOTE_SKIPPED")
    void cancelWhenAllWaitlistCandidatesIneligibleRefundsSlotAndPublishesNoOutbox() {
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID r1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(24));

        AppUser u1 = new AppUser(s1, "sv301", "h", "U1", "4651050301", classId, Set.of("STUDENT"));
        u1.setStatus(UserStatus.LOCKED);
        AppUser u2 = new AppUser(s2, "sv302", "h", "U2", "4651050302", classId, Set.of("STUDENT"));

        when(appUserRepository.findById(s1)).thenReturn(Optional.of(u1));
        when(appUserRepository.findById(s2)).thenReturn(Optional.of(u2));
        when(allocationStore.hasActiveRestriction(s2, now)).thenReturn(true);

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "All Ineligible", EventStatus.PUBLISHED, startAt, now.plusSeconds(3600), false, 10, 5
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, now.minusSeconds(1000))
        ));
        when(allocationStore.markRegistrationCancelled(regId, RegistrationStatus.REGISTERED, now)).thenReturn(1);
        when(allocationStore.lockEventPoolById(eventId, poolId)).thenReturn(Optional.of(
                new EventPoolRow(poolId, eventId, "LOP", "K49CNTT1", 5, 5, 1, false, true, null)
        ));
        when(allocationStore.decrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.decrementEventRegisteredCount(eventId)).thenReturn(1);

        RegistrationRow row1 = new RegistrationRow(r1, eventId, s1, RegistrationStatus.WAITING_LIST, poolId, now, 1L, now);
        RegistrationRow row2 = new RegistrationRow(r2, eventId, s2, RegistrationStatus.WAITING_LIST, poolId, now, 2L, now);
        when(allocationStore.lockNextWaitlistCandidateSkipLocked(eq(eventId), eq(poolId), any()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    Collection<UUID> excluded = (Collection<UUID>) inv.getArgument(2);
                    if (!excluded.contains(r1)) return Optional.of(row1);
                    if (!excluded.contains(r2)) return Optional.of(row2);
                    return Optional.empty();
                });

        lifecycleEvents.clear();
        CancelRegistrationResponse res = registrationService.cancelMyRegistration(eventId, null, "t-all-skip");

        assertThat(res).isEqualTo(new CancelRegistrationResponse(regId, "CANCELLED"));
        verify(allocationStore).decrementPoolUsed(poolId);
        verify(allocationStore).decrementEventRegisteredCount(eventId);
        verify(allocationStore, never()).incrementPoolUsed(any());
        verify(allocationStore, never()).incrementEventRegisteredCount(any());
        verify(allocationStore, never()).promoteRegistrationToRegistered(any(), any());
        verify(outboxPublisher, never()).publish(any(), any());
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:REGISTRATION_CANCEL:SUCCESS:null:t-all-skip",
                "AUDIT:WAITLIST_PROMOTE_SKIPPED:REJECTED:USER_NOT_ACTIVE:t-all-skip",
                "AUDIT:WAITLIST_PROMOTE_SKIPPED:REJECTED:STUDENT_PENALIZED:t-all-skip"
        );
    }

    @Test
    @DisplayName("QE-40: Ứng viên ACTIVE nhưng mất role STUDENT -> skip ROLE_NOT_STUDENT và đôn người kế tiếp")
    void cancelSkipsCandidateWithoutStudentRoleAndPromotesNextValid() {
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID r1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        Instant startAt = now.plus(Duration.ofHours(24));

        AppUser nonStudentRoleUser = new AppUser(s1, "owner01", "h", "No Role", "4651050401", classId, Set.of("EVENT_OWNER"));
        AppUser validStudent = new AppUser(s2, "sv402", "h", "Valid SV", "4651050402", classId, Set.of("STUDENT"));

        when(appUserRepository.findById(s1)).thenReturn(Optional.of(nonStudentRoleUser));
        when(appUserRepository.findById(s2)).thenReturn(Optional.of(validStudent));
        when(allocationStore.hasActiveRestriction(s2, now)).thenReturn(false);
        when(allocationStore.isClassInEventAudience(eventId, classId)).thenReturn(true);
        when(allocationStore.findStudentScopeProfile(s2, classId)).thenReturn(Optional.of(defaultProfile));

        when(allocationStore.lockEventForCancel(eventId)).thenReturn(Optional.of(
                new LockedEventForCancelSnapshot(
                        eventId, "Role Re-check", EventStatus.PUBLISHED, startAt, now.plusSeconds(3600), false, 10, 5
                )
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, now.minusSeconds(1000))
        ));
        when(allocationStore.markRegistrationCancelled(regId, RegistrationStatus.REGISTERED, now)).thenReturn(1);
        when(allocationStore.lockEventPoolById(eventId, poolId)).thenReturn(Optional.of(
                new EventPoolRow(poolId, eventId, "LOP", "K49CNTT1", 5, 5, 1, false, true, null)
        ));
        when(allocationStore.decrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.decrementEventRegisteredCount(eventId)).thenReturn(1);

        RegistrationRow row1 = new RegistrationRow(r1, eventId, s1, RegistrationStatus.WAITING_LIST, poolId, now, 1L, now);
        RegistrationRow row2 = new RegistrationRow(r2, eventId, s2, RegistrationStatus.WAITING_LIST, poolId, now, 2L, now);
        when(allocationStore.lockNextWaitlistCandidateSkipLocked(eq(eventId), eq(poolId), any()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    Collection<UUID> excluded = (Collection<UUID>) inv.getArgument(2);
                    return !excluded.contains(r1) ? Optional.of(row1) : Optional.of(row2);
                });
        when(allocationStore.incrementPoolUsed(poolId)).thenReturn(1);
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);
        when(allocationStore.promoteRegistrationToRegistered(r2, now)).thenReturn(1);

        lifecycleEvents.clear();
        CancelRegistrationResponse res = registrationService.cancelMyRegistration(eventId, null, "t-role-skip");

        assertThat(res).isEqualTo(new CancelRegistrationResponse(regId, "CANCELLED"));
        verify(allocationStore, never()).promoteRegistrationToRegistered(eq(r1), any());
        verify(allocationStore).promoteRegistrationToRegistered(r2, now);
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN",
                "TX_COMMIT",
                "AUDIT:REGISTRATION_CANCEL:SUCCESS:null:t-role-skip",
                "AUDIT:WAITLIST_PROMOTE_SKIPPED:REJECTED:ROLE_NOT_STUDENT:t-role-skip",
                "AUDIT:WAITLIST_PROMOTED:SUCCESS:null:t-role-skip"
        );
    }

    @Test
    @DisplayName("QE-40: DELETE có Idempotency-Key khi sự kiện đã chuyển sang CANCELLED -> trả 404 NOT_FOUND thay vì replay 200")
    void cancelWithIdempotencyKeyReturns404WhenEventNoLongerPublished() {
        UUID cachedRegId = UUID.randomUUID();
        idempotencyCache.put(Operation.CANCEL, eventId, studentId, "cancel-k-cancelled", cachedRegId);
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.CANCELLED, now.plusSeconds(3600), false)
        ));

        assertThatThrownBy(() -> registrationService.cancelMyRegistration(eventId, "cancel-k-cancelled", "t-idem-cancelled"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);

        verify(allocationStore, never()).findCancelledRegistrationIdByIdempotencyKey(any(), any(), any());
        verify(allocationStore, never()).lockEventForCancel(any());
    }
}
