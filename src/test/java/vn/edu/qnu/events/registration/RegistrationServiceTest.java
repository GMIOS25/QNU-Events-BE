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
import vn.edu.qnu.events.registration.RegistrationAllocationStore.EventPoolRow;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.EventPreconditionSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.LockedEventSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.RegistrationRow;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
        when(allocationStore.findActiveRegistration(eventId, studentId)).thenReturn(Optional.empty());
        when(allocationStore.lockEventForRegistration(eventId)).thenReturn(Optional.of(
                new LockedEventSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, 10, 0, 0)
        ));
        when(allocationStore.lockActiveRegistration(eventId, studentId)).thenReturn(Optional.empty());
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
    @DisplayName("Đăng ký 0-pool thành công: Audit ghi SAU KHI transaction DB đã commit với requestId")
    void registerCommitsDbTransactionBeforeCallingAudit() {
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);

        RegistrationResponse res = registrationService.register(eventId, null, "trace-123");

        assertThat(res.status()).isEqualTo("REGISTERED");
        assertThat(res.poolId()).isNull();
        assertThat(res.waitOrder()).isNull();
        assertThat(res.waitPosition()).isNull();
        assertThat(res.alreadyRegistered()).isFalse();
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
        when(allocationStore.allocateNextWaitOrder(eventId)).thenReturn(1L);
        when(allocationStore.computeWaitPosition(eventId, null, 1L)).thenReturn(1);

        RegistrationResponse res = registrationService.register(eventId, null, "trace-wait");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isNull();
        assertThat(res.waitOrder()).isEqualTo(1L);
        assertThat(res.waitPosition()).isEqualTo(1);
        assertThat(res.alreadyRegistered()).isFalse();
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN", "TX_COMMIT", "AUDIT:REGISTRATION_CREATE:SUCCESS:null:trace-wait"
        );
    }

    @Test
    @DisplayName("BUG-02: Mọi nhánh từ chối ghi action=REGISTRATION_REJECTED, outcome=REJECTED và requestId=traceId")
    void bug02AllRejectionBranchesRecordRegistrationRejectedAndTraceId() {
        // 1. EVENT_NOT_PUBLISHED
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.DRAFT, now.plusSeconds(3600), false)
        ));
        assertPreLockRejectedAudit(ErrorCode.EVENT_NOT_PUBLISHED, "trace-draft");

        // 2. REGISTRATION_CLOSED (quá hạn)
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.PUBLISHED, now.minusSeconds(1), false)
        ));
        assertPreLockRejectedAudit(ErrorCode.REGISTRATION_CLOSED, "trace-deadline");

        // 3. REGISTRATION_CLOSED (registration_closed_early = true)
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), true)
        ));
        assertPreLockRejectedAudit(ErrorCode.REGISTRATION_CLOSED, "trace-early");

        // 4. STUDENT_PENALIZED
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false)
        ));
        when(allocationStore.lockEventForRegistration(eventId)).thenReturn(Optional.of(
                new LockedEventSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, 10, 0, 0)
        ));
        when(allocationStore.hasActiveRestriction(studentId, now)).thenReturn(true);
        assertRejectedAudit(ErrorCode.STUDENT_PENALIZED, "trace-penalized");
        when(allocationStore.hasActiveRestriction(studentId, now)).thenReturn(false);

        // 5. NOT_IN_AUDIENCE (event_audience)
        when(allocationStore.isClassInEventAudience(eventId, classId)).thenReturn(false);
        assertRejectedAudit(ErrorCode.NOT_IN_AUDIENCE, "trace-audience");
        when(allocationStore.isClassInEventAudience(eventId, classId)).thenReturn(true);

        // 6. NOT_IN_AUDIENCE (không khớp pool nào)
        UUID otherPoolId = UUID.randomUUID();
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

    @Test
    @DisplayName("Rule A1: Chọn pool khớp có priority nhỏ nhất còn chỗ và gắn poolId")
    void poolAllocationRuleA1PriorityAsc() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 5, 2, 1, false, true, null),
                new EventPoolRow(p2, eventId, "ALL", "ALL", 5, 0, 2, true, false, null)
        ));
        when(allocationStore.incrementPoolUsed(p1)).thenReturn(1);
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);

        RegistrationResponse res = registrationService.register(eventId, null, "t-a1");

        assertThat(res.status()).isEqualTo("REGISTERED");
        assertThat(res.poolId()).isEqualTo(p1);
        verify(allocationStore, never()).incrementPoolUsed(p2);
    }

    @Test
    @DisplayName("Rule A2: Pool đầy + allowOverflow=true -> mượn chỗ pool khớp kế tiếp")
    void poolAllocationRuleA2OverflowToNextPool() {
        UUID p3 = UUID.randomUUID();
        UUID p4 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p3, eventId, "KHOA", "CNTT", 20, 20, 3, true, false, null),
                new EventPoolRow(p4, eventId, "ALL", "ALL", 10, 1, 4, true, false, null)
        ));
        when(allocationStore.incrementPoolUsed(p4)).thenReturn(1);
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);

        RegistrationResponse res = registrationService.register(eventId, null, "t-a2");

        assertThat(res.status()).isEqualTo("REGISTERED");
        assertThat(res.poolId()).isEqualTo(p4);
        verify(allocationStore, never()).incrementPoolUsed(p3);
    }

    @Test
    @DisplayName("Rule A3: Pool đầy + allowOverflow=false (mandatory) -> DỪNG, vào WAITING_LIST đúng pool đó")
    void poolAllocationRuleA3MandatoryStopsWithoutOverflow() {
        UUID p1 = UUID.randomUUID();
        UUID p4 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 40, 40, 1, false, true, null),
                new EventPoolRow(p4, eventId, "ALL", "ALL", 10, 0, 4, true, false, null)
        ));
        when(allocationStore.allocateNextWaitOrder(eventId)).thenReturn(7L);
        when(allocationStore.computeWaitPosition(eventId, p1, 7L)).thenReturn(2);

        RegistrationResponse res = registrationService.register(eventId, null, "t-a3");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isEqualTo(p1);
        assertThat(res.waitOrder()).isEqualTo(7L);
        assertThat(res.waitPosition()).isEqualTo(2);
        verify(allocationStore, never()).incrementPoolUsed(any());
    }

    @Test
    @DisplayName("Rule A4: Hết mọi pool overflow -> vào WAITING_LIST của pool ưu tiên cao nhất khớp scope")
    void poolAllocationRuleA4AllOverflowExhaustedGoesToFirstMatchingPool() {
        UUID p3 = UUID.randomUUID();
        UUID p4 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p3, eventId, "KHOA", "CNTT", 20, 20, 3, true, false, null),
                new EventPoolRow(p4, eventId, "ALL", "ALL", 10, 10, 4, true, false, null)
        ));
        when(allocationStore.allocateNextWaitOrder(eventId)).thenReturn(3L);
        when(allocationStore.computeWaitPosition(eventId, p3, 3L)).thenReturn(1);

        RegistrationResponse res = registrationService.register(eventId, null, "t-a4");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isEqualTo(p3);
        assertThat(res.waitOrder()).isEqualTo(3L);
    }

    @Test
    @DisplayName("Rule A5: Pool còn chỗ nhưng quota_total đã đầy -> WAITING_LIST (không trả 409)")
    void poolAllocationRuleA5QuotaTotalFullGoesToWaitlist() {
        UUID p1 = UUID.randomUUID();
        when(allocationStore.lockEventForRegistration(eventId)).thenReturn(Optional.of(
                new LockedEventSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, 10, 10, 2)
        ));
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 20, 5, 1, false, true, null)
        ));
        when(allocationStore.allocateNextWaitOrder(eventId)).thenReturn(3L);
        when(allocationStore.computeWaitPosition(eventId, p1, 3L)).thenReturn(3);

        RegistrationResponse res = registrationService.register(eventId, null, "t-a5");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isEqualTo(p1);
        assertThat(res.waitOrder()).isEqualTo(3L);
        verify(allocationStore, never()).incrementPoolUsed(any());
    }

    @Test
    @DisplayName("Rule A5/C4: Khi incrementPoolUsed=1 nhưng incrementEventRegisteredCount=0 -> bù trừ decrementPoolUsed và vào WAITING_LIST")
    void poolAllocationRuleA5CompensatesPoolUsedWhenQuotaIncrementFails() {
        UUID p1 = UUID.randomUUID();
        when(allocationStore.lockEventForRegistration(eventId)).thenReturn(Optional.of(
                new LockedEventSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), false, 10, 9, 2)
        ));
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 20, 5, 1, false, true, null)
        ));
        when(allocationStore.incrementPoolUsed(p1)).thenReturn(1);
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(0);
        when(allocationStore.decrementPoolUsed(p1)).thenReturn(1);
        when(allocationStore.allocateNextWaitOrder(eventId)).thenReturn(3L);
        when(allocationStore.computeWaitPosition(eventId, p1, 3L)).thenReturn(1);

        RegistrationResponse res = registrationService.register(eventId, null, "t-c4-guard");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isEqualTo(p1);
        assertThat(res.waitOrder()).isEqualTo(3L);
        assertThat(res.waitPosition()).isEqualTo(1);
        assertThat(res.alreadyRegistered()).isFalse();
        verify(allocationStore).decrementPoolUsed(p1);
    }

    @Test
    @DisplayName("Rule A6: reserved_until > now không cấp suất (overflow nếu allowOverflow, không thì WAITING_LIST); >= reserved_until thì cấp")
    void poolAllocationRuleA6ReservedUntil() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        Instant futureReserve = now.plusSeconds(600);

        // Trường hợp 1: P1 reserved + allowOverflow=false -> WAITING_LIST ở P1
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 10, 0, 1, false, false, futureReserve),
                new EventPoolRow(p2, eventId, "ALL", "ALL", 10, 0, 2, true, false, null)
        ));
        when(allocationStore.allocateNextWaitOrder(eventId)).thenReturn(1L);
        when(allocationStore.computeWaitPosition(eventId, p1, 1L)).thenReturn(1);

        RegistrationResponse res1 = registrationService.register(eventId, null, "t-a6-1");
        assertThat(res1.status()).isEqualTo("WAITING_LIST");
        assertThat(res1.poolId()).isEqualTo(p1);

        // Trường hợp 2: P1 reserved + allowOverflow=true -> overflow sang P2
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 10, 0, 1, true, false, futureReserve),
                new EventPoolRow(p2, eventId, "ALL", "ALL", 10, 0, 2, true, false, null)
        ));
        when(allocationStore.incrementPoolUsed(p2)).thenReturn(1);
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);

        RegistrationResponse res2 = registrationService.register(eventId, null, "t-a6-2");
        assertThat(res2.status()).isEqualTo("REGISTERED");
        assertThat(res2.poolId()).isEqualTo(p2);

        // Trường hợp 3: now >= reserved_until -> P1 cấp bình thường
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 10, 0, 1, false, false, now)
        ));
        when(allocationStore.incrementPoolUsed(p1)).thenReturn(1);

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

        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);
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
        verify(allocationStore, never()).insertRegistration(any(), any(), any(), any(), any(), any(), anyLong(), any());
        verify(auditService, never()).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Warm cache replay luôn đọc mới từ DB cho mọi trạng thái (CANCELLED, NO_SHOW, WAITING_LIST, promoted) và không mở write TX")
    void warmCacheReplayRefreshesStatusFromDatabaseWithoutWriteTransaction() {
        UUID poolId = UUID.randomUUID();
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);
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
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);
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
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);
        RegistrationResponse first = registrationService.register(eventId, "idem-precond", "t-1");
        when(allocationStore.findRegistrationById(first.id())).thenReturn(Optional.of(
                new RegistrationRow(first.id(), eventId, studentId, RegistrationStatus.REGISTERED, null, null, null, now)
        ));

        // 1. User LOCKED -> 403 FORBIDDEN + audit, không gọi lockEventForRegistration lần 2
        activeStudent.setStatus(UserStatus.LOCKED);
        assertPreLockRejectedAuditOnKey("idem-precond", ErrorCode.FORBIDDEN, "t-locked");
        activeStudent.setStatus(UserStatus.ACTIVE);

        // 2. Event CANCELLED -> 409 EVENT_NOT_PUBLISHED
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.CANCELLED, now.plusSeconds(3600), false)
        ));
        assertPreLockRejectedAuditOnKey("idem-precond", ErrorCode.EVENT_NOT_PUBLISHED, "t-cancelled");

        // 3. registrationClosedEarly -> 409 REGISTRATION_CLOSED
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.PUBLISHED, now.plusSeconds(3600), true)
        ));
        assertPreLockRejectedAuditOnKey("idem-precond", ErrorCode.REGISTRATION_CLOSED, "t-closed-early");

        // 4. Past deadline -> 409 REGISTRATION_CLOSED
        when(allocationStore.findEventPreconditionSnapshot(eventId)).thenReturn(Optional.of(
                new EventPreconditionSnapshot(eventId, EventStatus.PUBLISHED, now.minusSeconds(1), false)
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
        verify(allocationStore, never()).lockEventForRegistration(eventId);

        UUID activeId = UUID.randomUUID();
        when(allocationStore.findActiveRegistration(eventId, studentId)).thenReturn(Optional.of(
                new RegistrationRow(activeId, eventId, studentId, RegistrationStatus.REGISTERED, null, null, null, now)
        ));
        lifecycleEvents.clear();
        RegistrationResponse activeReplay = registrationService.register(eventId, null, "t-active");
        assertThat(activeReplay.id()).isEqualTo(activeId);
        assertThat(activeReplay.alreadyRegistered()).isTrue();
        assertThat(lifecycleEvents).isEmpty();
        verify(allocationStore, never()).lockEventForRegistration(eventId);
    }

    @Test
    @DisplayName("allocateWithPools: khi incrementPoolUsed=0 và allowOverflow=true -> tiếp tục overflow sang pool kế tiếp")
    void allocateWithPoolsOverflowsWhenIncrementPoolUsedReturnsZeroAndAllowOverflowTrue() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p1, eventId, "KHOA", "CNTT", 1, 0, 1, true, false, null),
                new EventPoolRow(p2, eventId, "ALL", "ALL", 5, 0, 2, true, false, null)
        ));
        when(allocationStore.incrementPoolUsed(p1)).thenReturn(0);
        when(allocationStore.incrementPoolUsed(p2)).thenReturn(1);
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);

        RegistrationResponse res = registrationService.register(eventId, null, "t-race-overflow");

        assertThat(res.status()).isEqualTo("REGISTERED");
        assertThat(res.poolId()).isEqualTo(p2);
        verify(allocationStore).incrementPoolUsed(p1);
        verify(allocationStore).incrementPoolUsed(p2);
    }

    @Test
    @DisplayName("allocateWithPools: khi incrementPoolUsed=0 và allowOverflow=false -> gán đúng targetWaitlistPool, không nhảy sang pool sau")
    void allocateWithPoolsAssignsNoOverflowPoolToWaitlistWhenIncrementPoolUsedReturnsZero() {
        UUID p0 = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        when(allocationStore.lockEventPools(eventId)).thenReturn(List.of(
                new EventPoolRow(p0, eventId, "KHOI", "K49", 5, 5, 1, true, false, null),
                new EventPoolRow(p1, eventId, "LOP", "K49CNTT1", 1, 0, 2, false, false, null),
                new EventPoolRow(p2, eventId, "ALL", "ALL", 5, 0, 3, true, false, null)
        ));
        when(allocationStore.incrementPoolUsed(p1)).thenReturn(0);
        when(allocationStore.allocateNextWaitOrder(eventId)).thenReturn(4L);
        when(allocationStore.computeWaitPosition(eventId, p1, 4L)).thenReturn(1);

        RegistrationResponse res = registrationService.register(eventId, null, "t-race-no-overflow");

        assertThat(res.status()).isEqualTo("WAITING_LIST");
        assertThat(res.poolId()).isEqualTo(p1);
        assertThat(res.waitOrder()).isEqualTo(4L);
        assertThat(res.waitPosition()).isEqualTo(1);
        verify(allocationStore).incrementPoolUsed(p1);
        verify(allocationStore, never()).incrementPoolUsed(p2);
    }

    @Test
    @DisplayName("Lỗi ghi audit sau commit không làm fail kết quả đăng ký đã commit")
    void registerReturnsCommittedResponseWhenPostCommitAuditThrows() {
        when(allocationStore.incrementEventRegisteredCount(eventId)).thenReturn(1);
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
}
