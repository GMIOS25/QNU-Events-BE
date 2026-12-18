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
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.registration.StudentRestrictionStore.RestrictionRecord;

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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

class StudentRestrictionServiceTest {

    private StudentRestrictionStore store;
    private AuditService auditService;
    private List<String> lifecycleEvents;
    private StudentRestrictionService service;

    private final Instant now = Instant.parse("2026-12-16T12:00:00Z");
    private final UUID ownerId = UUID.randomUUID();
    private final UUID otherOwnerId = UUID.randomUUID();
    private final UUID studentId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();
    private final UUID restrictionId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        store = mock(StudentRestrictionStore.class);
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

        service = new StudentRestrictionService(
                store,
                auditService,
                Clock.fixed(now, ZoneOffset.UTC),
                recordingTxManager
        );

        authenticateAs(ownerId, "EVENT_OWNER");

        doAnswer(inv -> {
            lifecycleEvents.add("AUDIT:" + inv.getArgument(2) + ":" + inv.getArgument(5) + ":" + inv.getArgument(6));
            return null;
        }).when(auditService).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(UUID userId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(userId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of(roles))
                .build();
        List<SimpleGrantedAuthority> authorities = java.util.Arrays.stream(roles)
                .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, authorities)
        );
    }

    private RestrictionRecord activeRecord(UUID sourceOwnerId) {
        return new RestrictionRecord(
                restrictionId,
                studentId,
                eventId,
                "Hội thảo QNU",
                sourceOwnerId,
                now.plus(Duration.ofDays(5)),
                null,
                null,
                null,
                null,
                now.minus(Duration.ofDays(2))
        );
    }

    @Test
    @DisplayName("Không phải EVENT_OWNER -> 403 FORBIDDEN và không chạm store")
    void requiresEventOwnerRole() {
        authenticateAs(studentId, "STUDENT");
        assertThatThrownBy(() -> service.lift(restrictionId, new LiftRestrictionRequest("Lý do"), "trace-1"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
        verify(store, never()).findRestrictionById(any());
    }

    @Test
    @DisplayName("Không tìm thấy chế tài -> 404 NOT_FOUND")
    void unknownRestrictionReturns404() {
        when(store.findRestrictionById(restrictionId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.lift(restrictionId, new LiftRestrictionRequest("Lý do"), "trace-404"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("EVENT_OWNER khác sở hữu -> kiểm tra quyền trước lý do, trả 403 và ghi audit DENIED")
    void wrongOwnerIsCheckedBeforeReasonAndAuditsDenied() {
        when(store.findRestrictionById(restrictionId)).thenReturn(Optional.of(activeRecord(otherOwnerId)));

        assertThatThrownBy(() -> service.lift(restrictionId, new LiftRestrictionRequest("  "), "trace-denied"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        assertThat(lifecycleEvents).containsExactly("AUDIT:RESTRICTION_LIFT:DENIED:FORBIDDEN");
    }

    @Test
    @DisplayName("Lý do rỗng hoặc vượt 500 ký tự -> 400 VALIDATION_FAILED với details.fields.reason")
    void validatesReasonTrimmedLength() {
        when(store.findRestrictionById(restrictionId)).thenReturn(Optional.of(activeRecord(ownerId)));

        for (String badReason : List.of("", "   ", "a".repeat(501))) {
            assertThatThrownBy(() -> service.lift(restrictionId, new LiftRestrictionRequest(badReason), "trace-val"))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> {
                        ApiException apiEx = (ApiException) ex;
                        assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                        assertThat(apiEx.getDetails()).containsKey("fields");
                    });
        }
        assertThatThrownBy(() -> service.lift(restrictionId, null, "trace-null"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("Gỡ chế tài ACTIVE thành công -> trả DTO LIFTED, audit SUCCESS sau commit và nuốt lỗi audit")
    void activeRestrictionLiftSucceedsAndAuditsAfterCommit() {
        RestrictionRecord record = activeRecord(ownerId);
        when(store.findRestrictionById(restrictionId)).thenReturn(Optional.of(record));
        when(store.lockRestrictionById(restrictionId)).thenReturn(Optional.of(record));
        when(store.markRestrictionLifted(restrictionId, ownerId, "Sinh viên bổ sung giấy xác nhận", now))
                .thenReturn(1);

        StudentRestrictionDto dto = service.lift(
                restrictionId,
                new LiftRestrictionRequest("  Sinh viên bổ sung giấy xác nhận  "),
                "trace-lift-ok"
        );

        assertThat(dto.status()).isEqualTo("LIFTED");
        assertThat(dto.liftedBy()).isEqualTo(ownerId);
        assertThat(dto.liftedReason()).isEqualTo("Sinh viên bổ sung giấy xác nhận");
        assertThat(dto.liftedAt()).isEqualTo(now);
        assertThat(dto.pausedByAppealId()).isNull();
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN", "TX_COMMIT", "AUDIT:RESTRICTION_LIFT:SUCCESS:null"
        );
        verify(auditService).record(
                eq(ownerId), eq("EVENT_OWNER"), eq("RESTRICTION_LIFT"), eq("STUDENT_RESTRICTION"),
                eq(restrictionId.toString()), eq("SUCCESS"), isNull(),
                argThat((Map<String, Object> details) -> details.containsKey("before") && details.containsKey("after")),
                eq("trace-lift-ok")
        );

        when(store.markRestrictionLifted(restrictionId, ownerId, "Lý do hợp lệ", now))
                .thenReturn(1);
        doThrow(new RuntimeException("audit down")).when(auditService)
                .record(any(), any(), any(), any(), any(), any(), any(), any(), any());
        StudentRestrictionDto second = service.lift(
                restrictionId,
                new LiftRestrictionRequest("Lý do hợp lệ"),
                "trace-audit-down"
        );
        assertThat(second.status()).isEqualTo("LIFTED");
    }

    @Test
    @DisplayName("Chế tài đang PAUSED bởi Appeal vẫn được Owner gỡ kể cả khi bannedUntil đã qua")
    void pausedRestrictionCanBeLiftedEvenWhenBannedUntilElapsed() {
        UUID appealId = UUID.randomUUID();
        RestrictionRecord pausedPast = new RestrictionRecord(
                restrictionId,
                studentId,
                eventId,
                "Hội thảo QNU",
                ownerId,
                now.minus(Duration.ofHours(2)),
                appealId,
                null,
                null,
                null,
                now.minus(Duration.ofDays(9))
        );
        when(store.findRestrictionById(restrictionId)).thenReturn(Optional.of(pausedPast));
        when(store.lockRestrictionById(restrictionId)).thenReturn(Optional.of(pausedPast));
        when(store.markRestrictionLifted(restrictionId, ownerId, "Miễn phạt trực tiếp", now)).thenReturn(1);

        StudentRestrictionDto dto = service.lift(restrictionId, new LiftRestrictionRequest("Miễn phạt trực tiếp"), "trace-paused");

        assertThat(dto.status()).isEqualTo("LIFTED");
        assertThat(dto.pausedByAppealId()).isNull();
    }

    @Test
    @DisplayName("Chế tài đã LIFTED hoặc EXPIRED -> 409 VERSION_CONFLICT kèm status và audit REJECTED")
    void alreadyLiftedOrExpiredReturns409VersionConflict() {
        RestrictionRecord lifted = new RestrictionRecord(
                restrictionId, studentId, eventId, "Hội thảo QNU", ownerId,
                now.plus(Duration.ofDays(3)), null, ownerId, "Đã gỡ", now.minusSeconds(60), now.minus(Duration.ofDays(2))
        );
        when(store.findRestrictionById(restrictionId)).thenReturn(Optional.of(lifted));
        when(store.lockRestrictionById(restrictionId)).thenReturn(Optional.of(lifted));

        assertThatThrownBy(() -> service.lift(restrictionId, new LiftRestrictionRequest("Gỡ lại"), "trace-lifted"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VERSION_CONFLICT);
                    assertThat(apiEx.getDetails()).containsEntry("status", "LIFTED");
                });
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN", "TX_COMMIT", "AUDIT:RESTRICTION_LIFT:REJECTED:VERSION_CONFLICT"
        );

        lifecycleEvents.clear();
        RestrictionRecord expired = new RestrictionRecord(
                restrictionId, studentId, eventId, "Hội thảo QNU", ownerId,
                now.minusSeconds(1), null, null, null, null, now.minus(Duration.ofDays(8))
        );
        when(store.findRestrictionById(restrictionId)).thenReturn(Optional.of(expired));
        when(store.lockRestrictionById(restrictionId)).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> service.lift(restrictionId, new LiftRestrictionRequest("Gỡ hết hạn"), "trace-expired"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VERSION_CONFLICT);
                    assertThat(apiEx.getDetails()).containsEntry("status", "EXPIRED");
                });
        assertThat(lifecycleEvents).containsExactly(
                "TX_BEGIN", "TX_COMMIT", "AUDIT:RESTRICTION_LIFT:REJECTED:VERSION_CONFLICT"
        );
    }

    @Test
    @DisplayName("listMyActiveOrPaused: không phải STUDENT -> 403 FORBIDDEN và không chạm store")
    void listMyActiveOrPausedRequiresStudentRole() {
        for (String role : List.of("EVENT_OWNER", "CLASS_REPRESENTATIVE", "CVHT", "SYSTEM_ADMIN")) {
            authenticateAs(ownerId, role);
            assertThatThrownBy(() -> service.listMyActiveOrPaused())
                    .isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).getErrorCode())
                    .isEqualTo(ErrorCode.FORBIDDEN);
        }
        verify(store, never()).findActiveOrPausedByStudentId(any(), any());
    }

    @Test
    @DisplayName("listMyActiveOrPaused: trả ACTIVE và PAUSED theo đồng hồ server, lọc LIFTED/EXPIRED, không ghi audit")
    void listMyActiveOrPausedResolvesStatusesAndDoesNotAudit() {
        authenticateAs(studentId, "STUDENT");
        UUID appealId = UUID.randomUUID();
        UUID pausedId = UUID.randomUUID();
        UUID liftedId = UUID.randomUUID();
        UUID expiredId = UUID.randomUUID();

        RestrictionRecord active = activeRecord(ownerId);
        RestrictionRecord pausedEvenIfPast = new RestrictionRecord(
                pausedId, studentId, UUID.randomUUID(), "Sự kiện đang khiếu nại", ownerId,
                now.minus(Duration.ofHours(3)), appealId, null, null, null, now.minus(Duration.ofDays(8))
        );
        RestrictionRecord staleLifted = new RestrictionRecord(
                liftedId, studentId, UUID.randomUUID(), "Đã gỡ", ownerId,
                now.plus(Duration.ofDays(2)), null, ownerId, "Đã gỡ", now.minusSeconds(10), now.minus(Duration.ofDays(2))
        );
        RestrictionRecord staleExpired = new RestrictionRecord(
                expiredId, studentId, UUID.randomUUID(), "Hết hạn", ownerId,
                now, null, null, null, null, now.minus(Duration.ofDays(7))
        );

        when(store.findActiveOrPausedByStudentId(studentId, now))
                .thenReturn(List.of(active, pausedEvenIfPast, staleLifted, staleExpired));

        List<StudentRestrictionDto> result = service.listMyActiveOrPaused();

        assertThat(result).hasSize(2);
        assertThat(result.get(0).id()).isEqualTo(restrictionId);
        assertThat(result.get(0).status()).isEqualTo("ACTIVE");
        assertThat(result.get(0).sourceEventTitle()).isEqualTo("Hội thảo QNU");
        assertThat(result.get(1).id()).isEqualTo(pausedId);
        assertThat(result.get(1).status()).isEqualTo("PAUSED");
        assertThat(result.get(1).pausedByAppealId()).isEqualTo(appealId);
        verify(auditService, never()).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("listMyActiveOrPaused: không có chế tài -> trả danh sách rỗng []")
    void listMyActiveOrPausedReturnsEmptyListWhenNone() {
        authenticateAs(studentId, "STUDENT");
        when(store.findActiveOrPausedByStudentId(studentId, now)).thenReturn(List.of());

        assertThat(service.listMyActiveOrPaused()).isEmpty();
        verify(auditService, never()).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }
}
