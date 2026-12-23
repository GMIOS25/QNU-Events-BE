package vn.edu.qnu.events.evidence;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EvidenceReviewServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-05T08:00:00Z");

    @Mock
    private EvidenceReviewRepository reviewRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Mock
    private AuditService auditService;

    private EvidenceReviewService service;

    private UUID bcsUserId;
    private UUID class1Id;
    private UUID eventId;
    private UUID studentId;
    private UUID attendanceId;
    private UUID evidenceId;

    @BeforeEach
    void setUp() {
        bcsUserId = UUID.randomUUID();
        class1Id = UUID.randomUUID();
        eventId = UUID.randomUUID();
        studentId = UUID.randomUUID();
        attendanceId = UUID.randomUUID();
        evidenceId = UUID.randomUUID();

        Clock fixedClock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        service = new EvidenceReviewService(reviewRepository, transactionTemplate, auditService, fixedClock);

        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });

        authenticate(bcsUserId, List.of("CLASS_REPRESENTATIVE", "STUDENT"), class1Id);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("listForCurrentBcs chuẩn hóa status filter và giới hạn page size <= 100")
    void listNormalizesStatusAndCapsPageSize() {
        EvidenceReviewItem item = pendingItem(false);
        when(reviewRepository.findPageByBcsScope(eq(bcsUserId), eq(eventId), eq("PENDING"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(item), PageRequest.of(0, 100), 1));

        Page<EvidenceReviewItem> result = service.listForCurrentBcs(eventId, "  pending ", PageRequest.of(0, 500));

        assertThat(result.getContent()).containsExactly(item);
        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(reviewRepository).findPageByBcsScope(eq(bcsUserId), eq(eventId), eq("PENDING"), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(100);
    }

    @Test
    @DisplayName("listForCurrentBcs từ chối status không hợp lệ với 400 VALIDATION_FAILED")
    void listRejectsInvalidStatusFilter() {
        assertThatThrownBy(() -> service.listForCurrentBcs(null, "UNKNOWN_STATUS", PageRequest.of(0, 20)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(api.getDetails()).containsKey("fields");
                });

        verify(reviewRepository, never()).findPageByBcsScope(any(), any(), any(), any());
    }

    @Test
    @DisplayName("listForCurrentBcs chặn tài khoản không có vai trò CLASS_REPRESENTATIVE với 403 FORBIDDEN")
    void listRejectsNonBcsRole() {
        authenticate(UUID.randomUUID(), List.of("STUDENT"), class1Id);

        assertThatThrownBy(() -> service.listForCurrentBcs(null, "PENDING", PageRequest.of(0, 20)))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("approve chuyển PENDING -> ACCEPTED trong 1 TX và ghi audit before/after")
    @SuppressWarnings("unchecked")
    void approveTransitionsPendingToAcceptedAndRecordsAuditBeforeAfter() {
        EvidenceReviewItem pending = pendingItem(false);
        EvidenceReviewItem accepted = decidedItem("ACCEPTED", bcsUserId, "BCS Lớp 1", FIXED_NOW, null, false);

        when(reviewRepository.findItemById(evidenceId)).thenReturn(
                Optional.of(pending),
                Optional.of(pending),
                Optional.of(accepted)
        );
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(true);
        when(reviewRepository.existsAcceptedAttendance(eventId, studentId)).thenReturn(false);
        when(reviewRepository.transitionPendingAttendance(attendanceId, "ACCEPTED")).thenReturn(1);
        when(reviewRepository.markEvidenceReviewed(evidenceId, bcsUserId, FIXED_NOW, null)).thenReturn(1);

        EvidenceReviewItem result = service.approve(evidenceId, new ApproveEvidenceRequest("  Đã đối chiếu ảnh rõ mặt  "));

        assertThat(result.status()).isEqualTo("ACCEPTED");
        assertThat(result.reviewedById()).isEqualTo(bcsUserId);
        assertThat(result.reviewedAt()).isEqualTo(FIXED_NOW);
        verify(reviewRepository).acquireStudentEventLock(eventId, studentId);

        ArgumentCaptor<Map<String, Object>> detailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(
                eq(bcsUserId),
                eq("CLASS_REPRESENTATIVE"),
                eq("EVIDENCE_APPROVE"),
                eq("ATTENDANCE_EVIDENCE"),
                eq(evidenceId.toString()),
                eq("SUCCESS"),
                isNull(),
                detailsCaptor.capture()
        );
        Map<String, Object> details = detailsCaptor.getValue();
        Map<String, Object> before = (Map<String, Object>) details.get("before");
        Map<String, Object> after = (Map<String, Object>) details.get("after");
        assertThat(before.get("status")).isEqualTo("PENDING");
        assertThat(before.get("reviewedBy")).isNull();
        assertThat(after.get("status")).isEqualTo("ACCEPTED");
        assertThat(after.get("reviewedBy")).isEqualTo(bcsUserId.toString());
        assertThat(after.get("note")).isEqualTo("Đã đối chiếu ảnh rõ mặt");
        assertThat(details).doesNotContainKey("storageKey");
    }

    @Test
    @DisplayName("approve chấp nhận body null hoặc note rỗng")
    void approveAllowsNullBody() {
        EvidenceReviewItem pending = pendingItem(true);
        EvidenceReviewItem accepted = decidedItem("ACCEPTED", bcsUserId, "BCS Lớp 1", FIXED_NOW, null, true);

        when(reviewRepository.findItemById(evidenceId)).thenReturn(
                Optional.of(pending),
                Optional.of(pending),
                Optional.of(accepted)
        );
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(true);
        when(reviewRepository.existsAcceptedAttendance(eventId, studentId)).thenReturn(false);
        when(reviewRepository.transitionPendingAttendance(attendanceId, "ACCEPTED")).thenReturn(1);
        when(reviewRepository.markEvidenceReviewed(evidenceId, bcsUserId, FIXED_NOW, null)).thenReturn(1);

        EvidenceReviewItem result = service.approve(evidenceId, null);

        assertThat(result.status()).isEqualTo("ACCEPTED");
        assertThat(result.isProxy()).isTrue();
    }

    @Test
    @DisplayName("approve từ chối note vượt quá 500 ký tự với 400 VALIDATION_FAILED")
    void approveRejectsOverlongNote() {
        String overlong = "a".repeat(501);

        assertThatThrownBy(() -> service.approve(evidenceId, new ApproveEvidenceRequest(overlong)))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        verify(reviewRepository, never()).findItemById(any());
    }

    @Test
    @DisplayName("reject chuyển PENDING -> REJECTED, lưu lý do <= 255 ký tự & reviewed_at (T0), ghi audit before/after")
    @SuppressWarnings("unchecked")
    void rejectTransitionsPendingToRejectedAndRecordsAuditBeforeAfter() {
        EvidenceReviewItem pending = pendingItem(false);
        String reason = "Ảnh mờ, không thấy rõ khuôn mặt sinh viên";
        EvidenceReviewItem rejected = decidedItem("REJECTED", bcsUserId, "BCS Lớp 1", FIXED_NOW, reason, false);

        when(reviewRepository.findItemById(evidenceId)).thenReturn(
                Optional.of(pending),
                Optional.of(pending),
                Optional.of(rejected)
        );
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(true);
        when(reviewRepository.transitionPendingAttendance(attendanceId, "REJECTED")).thenReturn(1);
        when(reviewRepository.markEvidenceReviewed(evidenceId, bcsUserId, FIXED_NOW, reason)).thenReturn(1);

        EvidenceReviewItem result = service.reject(evidenceId, new RejectEvidenceRequest("  " + reason + "  "));

        assertThat(result.status()).isEqualTo("REJECTED");
        assertThat(result.rejectionReason()).isEqualTo(reason);
        assertThat(result.reviewedAt()).isEqualTo(FIXED_NOW);

        ArgumentCaptor<Map<String, Object>> detailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(
                eq(bcsUserId),
                eq("CLASS_REPRESENTATIVE"),
                eq("EVIDENCE_REJECT"),
                eq("ATTENDANCE_EVIDENCE"),
                eq(evidenceId.toString()),
                eq("SUCCESS"),
                isNull(),
                detailsCaptor.capture()
        );
        Map<String, Object> after = (Map<String, Object>) detailsCaptor.getValue().get("after");
        assertThat(after.get("status")).isEqualTo("REJECTED");
        assertThat(after.get("rejectionReason")).isEqualTo(reason);
        assertThat(after.get("reviewedAt")).isEqualTo(FIXED_NOW.toString());
    }

    @Test
    @DisplayName("reject từ chối reason rỗng hoặc > 255 ký tự với 400 VALIDATION_FAILED")
    void rejectValidatesReasonRequiredAndMaxLength() {
        assertThatThrownBy(() -> service.reject(evidenceId, null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> service.reject(evidenceId, new RejectEvidenceRequest("   ")))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> service.reject(evidenceId, new RejectEvidenceRequest("x".repeat(256))))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        verify(reviewRepository, never()).findItemById(any());
    }

    @Test
    @DisplayName("approve/reject trả 404 NOT_FOUND khi evidenceId không tồn tại")
    void decideReturns404WhenEvidenceMissing() {
        when(reviewRepository.findItemById(evidenceId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.approve(evidenceId, null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("approve/reject trả 403 FORBIDDEN và ghi audit DENIED khi sinh viên ngoài phạm vi lớp BCS")
    void decideReturns403AndLogsDeniedAuditWhenOutOfClassScope() {
        EvidenceReviewItem pending = pendingItem(false);
        when(reviewRepository.findItemById(evidenceId)).thenReturn(Optional.of(pending));
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(false);

        assertThatThrownBy(() -> service.approve(evidenceId, null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(auditService).record(
                eq(bcsUserId),
                eq("CLASS_REPRESENTATIVE"),
                eq("EVIDENCE_APPROVE"),
                eq("ATTENDANCE_EVIDENCE"),
                eq(evidenceId.toString()),
                eq("DENIED"),
                eq("FORBIDDEN"),
                any()
        );
        verify(transactionTemplate, never()).execute(any());
    }

    @Test
    @DisplayName("approve/reject trả 403 FORBIDDEN nếu quyền lớp bị thu hồi ngay trước khi nhận khóa")
    void decideReChecksClassScopeUnderLock() {
        EvidenceReviewItem pending = pendingItem(false);
        when(reviewRepository.findItemById(evidenceId)).thenReturn(Optional.of(pending), Optional.of(pending));
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(true, false);

        assertThatThrownBy(() -> service.reject(evidenceId, new RejectEvidenceRequest("Ảnh không rõ")))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(reviewRepository, never()).transitionPendingAttendance(any(), any());
        verify(auditService).record(
                eq(bcsUserId),
                eq("CLASS_REPRESENTATIVE"),
                eq("EVIDENCE_REJECT"),
                eq("ATTENDANCE_EVIDENCE"),
                eq(evidenceId.toString()),
                eq("DENIED"),
                eq("FORBIDDEN"),
                any()
        );
    }

    @ParameterizedTest(name = "blocks self-approval for proxy evidence = {0}")
    @ValueSource(booleans = {false, true})
    void deniesApprovalOfOwnEvidenceBeforeStartingTransaction(boolean proxy) {
        when(reviewRepository.findItemById(evidenceId)).thenReturn(Optional.of(pendingItem(bcsUserId, proxy)));

        assertThatThrownBy(() -> service.approve(evidenceId, null))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));

        verify(transactionTemplate, never()).execute(any());
        verifySelfReviewDenied("EVIDENCE_APPROVE");
    }

    @Test
    void deniesRejectionOfOwnEvidenceBeforeStartingTransaction() {
        when(reviewRepository.findItemById(evidenceId)).thenReturn(Optional.of(pendingItem(bcsUserId, false)));

        assertThatThrownBy(() -> service.reject(evidenceId, new RejectEvidenceRequest("Ảnh không rõ")))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));

        verify(transactionTemplate, never()).execute(any());
        verifySelfReviewDenied("EVIDENCE_REJECT");
    }

    @Test
    void rechecksEvidenceOwnerUnderLockAndAuditsAfterTheTransaction() {
        when(reviewRepository.findItemById(evidenceId))
                .thenReturn(Optional.of(pendingItem(false)), Optional.of(pendingItem(bcsUserId, false)));
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(true);
        doAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            Object result = callback.doInTransaction(mock(TransactionStatus.class));
            verifyNoInteractions(auditService);
            return result;
        }).when(transactionTemplate).execute(any());

        assertThatThrownBy(() -> service.approve(evidenceId, null))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));

        verify(reviewRepository).acquireStudentEventLock(eventId, studentId);
        verifySelfReviewDenied("EVIDENCE_APPROVE");
    }

    @Test
    @DisplayName("approve/reject trả 409 VERSION_CONFLICT khi hồ sơ đã được duyệt/từ chối trước đó")
    void decideReturns409VersionConflictWhenAlreadyDecided() {
        EvidenceReviewItem alreadyAccepted = decidedItem("ACCEPTED", UUID.randomUUID(), "BCS Khác", FIXED_NOW.minusSeconds(60), null, false);
        when(reviewRepository.findItemById(evidenceId)).thenReturn(Optional.of(alreadyAccepted), Optional.of(alreadyAccepted));
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(true);

        assertThatThrownBy(() -> service.approve(evidenceId, null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VERSION_CONFLICT);

        verify(reviewRepository, never()).transitionPendingAttendance(any(), any());
        verify(auditService, never()).record(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("approve trả 409 VERSION_CONFLICT khi UPDATE WHERE status='PENDING' cập nhật 0 dòng")
    void approveReturns409WhenConditionalUpdateAffectsZeroRows() {
        EvidenceReviewItem pending = pendingItem(false);
        when(reviewRepository.findItemById(evidenceId)).thenReturn(Optional.of(pending), Optional.of(pending));
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(true);
        when(reviewRepository.existsAcceptedAttendance(eventId, studentId)).thenReturn(false);
        when(reviewRepository.transitionPendingAttendance(attendanceId, "ACCEPTED")).thenReturn(0);

        assertThatThrownBy(() -> service.approve(evidenceId, null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VERSION_CONFLICT);

        verify(reviewRepository, never()).markEvidenceReviewed(any(), any(), any(), any());
    }

    @Test
    @DisplayName("approve trả 409 ALREADY_CHECKED_IN khi sinh viên đã có bản ghi ACCEPTED khác")
    void approveReturns409AlreadyCheckedInWhenAnotherAcceptedRowExists() {
        EvidenceReviewItem pending = pendingItem(false);
        when(reviewRepository.findItemById(evidenceId)).thenReturn(Optional.of(pending), Optional.of(pending));
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(true);
        when(reviewRepository.existsAcceptedAttendance(eventId, studentId)).thenReturn(true);

        assertThatThrownBy(() -> service.approve(evidenceId, null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.ALREADY_CHECKED_IN);

        verify(reviewRepository, never()).transitionPendingAttendance(any(), any());
    }

    @Test
    @DisplayName("approve ánh xạ vi phạm uq_attendances_valid sang 409 ALREADY_CHECKED_IN thay vì 500")
    void approveMapsUniqueAcceptedConstraintViolationTo409() {
        EvidenceReviewItem pending = pendingItem(false);
        when(reviewRepository.findItemById(evidenceId)).thenReturn(Optional.of(pending), Optional.of(pending));
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(true);
        when(reviewRepository.existsAcceptedAttendance(eventId, studentId)).thenReturn(false);
        when(reviewRepository.transitionPendingAttendance(attendanceId, "ACCEPTED"))
                .thenThrow(new DataIntegrityViolationException("ERROR: duplicate key value violates unique constraint \"uq_attendances_valid\""));

        assertThatThrownBy(() -> service.approve(evidenceId, null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.ALREADY_CHECKED_IN);
    }

    @Test
    @DisplayName("lỗi ghi audit sau commit không làm hỏng phản hồi 200 của quyết định đã lưu")
    void auditFailureAfterCommitDoesNotFailResponse() {
        EvidenceReviewItem pending = pendingItem(false);
        EvidenceReviewItem accepted = decidedItem("ACCEPTED", bcsUserId, "BCS Lớp 1", FIXED_NOW, null, false);

        when(reviewRepository.findItemById(evidenceId)).thenReturn(
                Optional.of(pending),
                Optional.of(pending),
                Optional.of(accepted)
        );
        when(reviewRepository.hasActiveBcsAssignment(bcsUserId, class1Id)).thenReturn(true);
        when(reviewRepository.existsAcceptedAttendance(eventId, studentId)).thenReturn(false);
        when(reviewRepository.transitionPendingAttendance(attendanceId, "ACCEPTED")).thenReturn(1);
        when(reviewRepository.markEvidenceReviewed(evidenceId, bcsUserId, FIXED_NOW, null)).thenReturn(1);
        when(auditService.record(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("audit db hiccup"));

        EvidenceReviewItem result = service.approve(evidenceId, null);

        assertThat(result.status()).isEqualTo("ACCEPTED");
    }

    private void verifySelfReviewDenied(String action) {
        verify(reviewRepository, never()).transitionPendingAttendance(any(), any());
        verify(reviewRepository, never()).markEvidenceReviewed(any(), any(), any(), any());

        ArgumentCaptor<Map<String, Object>> details = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(
                eq(bcsUserId),
                eq("CLASS_REPRESENTATIVE"),
                eq(action),
                eq("ATTENDANCE_EVIDENCE"),
                eq(evidenceId.toString()),
                eq("DENIED"),
                eq("FORBIDDEN"),
                details.capture()
        );
        assertThat(details.getValue())
                .containsEntry("studentId", bcsUserId.toString())
                .containsEntry("denialReason", "SELF_REVIEW_NOT_ALLOWED")
                .doesNotContainKey("storageKey");
    }

    private EvidenceReviewItem pendingItem(boolean proxy) {
        return pendingItem(studentId, proxy);
    }

    private EvidenceReviewItem pendingItem(UUID evidenceStudentId, boolean proxy) {
        return evidenceItem("PENDING", null, null, null, null, proxy, evidenceStudentId);
    }

    private EvidenceReviewItem decidedItem(
            String status,
            UUID reviewedById,
            String reviewedByFullName,
            Instant reviewedAt,
            String rejectionReason,
            boolean proxy
    ) {
        return evidenceItem(status, reviewedById, reviewedByFullName, reviewedAt, rejectionReason, proxy, studentId);
    }

    private EvidenceReviewItem evidenceItem(
            String status,
            UUID reviewedById,
            String reviewedByFullName,
            Instant reviewedAt,
            String rejectionReason,
            boolean proxy,
            UUID evidenceStudentId
    ) {
        UUID submitterId = proxy ? UUID.randomUUID() : evidenceStudentId;
        return new EvidenceReviewItem(
                evidenceId,
                attendanceId,
                eventId,
                "Hội thảo Khoa học 2026",
                evidenceStudentId,
                "4901040001",
                "Trần Sinh Viên 1",
                class1Id,
                "K49CNTT1",
                "K49 Công nghệ thông tin 1",
                submitterId,
                proxy ? "4901040002" : "4901040001",
                proxy ? "Lê Sinh Viên 2" : "Trần Sinh Viên 1",
                proxy,
                proxy ? "PROXY_EVIDENCE" : "EVIDENCE",
                status,
                "image/jpeg",
                123456,
                FIXED_NOW.minusSeconds(300),
                reviewedById,
                reviewedByFullName,
                reviewedAt,
                rejectionReason
        );
    }

    private void authenticate(UUID userId, List<String> roles, UUID classId) {
        Jwt.Builder builder = Jwt.withTokenValue("test-token")
                .header("alg", "HS256")
                .subject(userId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", roles)
                .issuedAt(FIXED_NOW.minusSeconds(60))
                .expiresAt(FIXED_NOW.plusSeconds(3600));
        if (classId != null) {
            builder.claim("classId", classId.toString());
        }
        List<SimpleGrantedAuthority> authorities = roles.stream()
                .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(builder.build(), authorities)
        );
    }
}
