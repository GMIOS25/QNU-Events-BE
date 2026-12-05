package vn.edu.qnu.events.attendance;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.evidence.AttendanceEvidence;
import vn.edu.qnu.events.evidence.AttendanceEvidenceRepository;
import vn.edu.qnu.events.evidence.EvidenceFileValidator;
import vn.edu.qnu.events.evidence.EvidenceFileValidatorTest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EvidenceAttendanceServiceTest {

    private EventRepository eventRepository;
    private RegistrationRepository registrationRepository;
    private AttendanceRepository attendanceRepository;
    private AttendanceAttemptRepository attemptRepository;
    private AttendanceAttemptService attemptService;
    private AttendanceEvidenceRepository evidenceRepository;
    private EvidenceStoragePort evidenceStoragePort;
    private AuditService auditService;
    private QrTokenService qrTokenService;
    private List<String> lifecycleEvents;
    private AttendanceService attendanceService;

    private final Instant now = Instant.parse("2026-12-04T09:00:00Z");
    private final UUID studentId = UUID.randomUUID();
    private final UUID classId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        eventRepository = mock(EventRepository.class);
        registrationRepository = mock(RegistrationRepository.class);
        attendanceRepository = mock(AttendanceRepository.class);
        attemptRepository = mock(AttendanceAttemptRepository.class);
        attemptService = mock(AttendanceAttemptService.class);
        evidenceRepository = mock(AttendanceEvidenceRepository.class);
        evidenceStoragePort = mock(EvidenceStoragePort.class);
        auditService = mock(AuditService.class);
        qrTokenService = new QrTokenService("test-secret-key-at-least-32-chars-long-1234567890!");
        lifecycleEvents = new ArrayList<>();

        EntityManager entityManager = mock(EntityManager.class);
        Query lockQuery = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(lockQuery);
        when(lockQuery.setParameter(anyInt(), any())).thenReturn(lockQuery);
        when(lockQuery.getSingleResult()).thenReturn(1L);

        PlatformTransactionManager recordingTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                lifecycleEvents.add("TX_BEGIN");
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
                lifecycleEvents.add("TX_COMMIT");
            }

            @Override
            public void rollback(TransactionStatus status) {
                lifecycleEvents.add("TX_ROLLBACK");
            }
        };

        doAnswer(inv -> {
            lifecycleEvents.add("STORAGE_PUT");
            return null;
        }).when(evidenceStoragePort).put(anyString(), any());

        doAnswer(inv -> {
            lifecycleEvents.add("AUDIT");
            return null;
        }).when(auditService).record(any(), any(), any(), any(), any(), any(), any(), any(), any());

        when(attemptService.recordAttempt(
                any(), any(), any(), any(), any(), any(), any(), anyBoolean(), anyInt(), any()
        )).thenAnswer(inv -> {
            UUID attemptId = UUID.randomUUID();
            AttendanceAttempt attempt = new AttendanceAttempt(
                    attemptId,
                    inv.getArgument(0),
                    inv.getArgument(1),
                    inv.getArgument(2),
                    inv.getArgument(3),
                    inv.getArgument(4),
                    inv.getArgument(5),
                    inv.getArgument(6),
                    inv.getArgument(7),
                    ((Integer) inv.getArgument(8)).shortValue(),
                    inv.getArgument(9),
                    now
            );
            when(attemptRepository.findById(attemptId)).thenReturn(Optional.of(attempt));
            return attempt;
        });

        attendanceService = new AttendanceService(
                eventRepository,
                registrationRepository,
                attendanceRepository,
                attemptRepository,
                attemptService,
                qrTokenService,
                new GpsVerificationService(),
                evidenceRepository,
                new EvidenceFileValidator(),
                evidenceStoragePort,
                auditService,
                Clock.fixed(now, ZoneOffset.UTC),
                entityManager,
                recordingTxManager
        );

        authenticateStudent();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("File I/O chạy NGOÀI transaction/lock và Audit chạy SAU TX_COMMIT")
    void storagePutOccursBeforeTxAndAuditAfterCommit() throws Exception {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE);
        mockEligibleStudent(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        CheckInResult result = attendanceService.checkInWithEvidence(eventId, "ev-key-1", jpeg, "trace-1");

        assertThat(result.httpStatus()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.responseBody()).contains("\"status\":\"PENDING\"");
        assertThat(lifecycleEvents).containsExactly("STORAGE_PUT", "TX_BEGIN", "TX_COMMIT", "AUDIT");
    }

    @Test
    @DisplayName("Replay cùng Idempotency-Key + cùng ảnh trả 200 OK và KHÔNG ghi lại tệp xuống storage")
    void idempotentReplayReturns200WithoutRewritingStorage() throws Exception {
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        String payloadHash = AttendanceService.computeEvidencePayloadHash(jpeg);
        AttendanceAttempt existing = new AttendanceAttempt(
                UUID.randomUUID(), eventId, studentId, "EVIDENCE", "ev-key-replay", payloadHash,
                "ACCEPTED", null, false, (short) 201,
                "{\"attendanceId\":\"00000000-0000-0000-0000-000000000001\",\"evidenceId\":\"00000000-0000-0000-0000-000000000002\",\"status\":\"PENDING\"}",
                now
        );
        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(eventId, studentId, "ev-key-replay"))
                .thenReturn(Optional.of(existing));

        CheckInResult replay = attendanceService.checkInWithEvidence(eventId, "ev-key-replay", jpeg, "trace-2");

        assertThat(replay.httpStatus()).isEqualTo(HttpStatus.OK);
        assertThat(replay.responseBody()).isEqualTo(existing.getResponseBody());
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Tái dùng Idempotency-Key với ảnh khác trả 400 VALIDATION_FAILED (IDEMPOTENCY_PAYLOAD_MISMATCH)")
    void reusedKeyWithDifferentImageThrows400Mismatch() throws Exception {
        byte[] img1 = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        byte[] img2 = EvidenceFileValidatorTest.createValidImage("png", 25, 25);
        AttendanceAttempt existing = new AttendanceAttempt(
                UUID.randomUUID(), eventId, studentId, "EVIDENCE", "ev-key-dup",
                AttendanceService.computeEvidencePayloadHash(img1),
                "ACCEPTED", null, false, (short) 201, "{}", now
        );
        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(eventId, studentId, "ev-key-dup"))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> attendanceService.checkInWithEvidence(eventId, "ev-key-dup", img2, "trace-3"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(apiEx.getDetails()).containsEntry("reason", "IDEMPOTENCY_PAYLOAD_MISMATCH");
                });
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Lỗi commit mơ hồ (TransactionSystemException): KHÔNG xóa tệp nếu đã tồn tại trong DB, CÓ xóa nếu chưa tồn tại")
    void ambiguousCommitChecksMetadataBeforeDeletingFile() throws Exception {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE);
        mockEligibleStudent(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        // Case 1: DB chưa có storageKey -> phải xóa tệp mới ghi
        doThrow(new TransactionSystemException("Connection dropped during commit"))
                .when(evidenceRepository).saveAndFlush(any());
        when(evidenceRepository.existsByStorageKey(anyString())).thenReturn(false);

        assertThatThrownBy(() -> attendanceService.checkInWithEvidence(eventId, "ev-err-1", jpeg, "trace-4"))
                .isInstanceOf(TransactionSystemException.class);
        verify(evidenceStoragePort).delete(anyString());

        // Case 2: DB đã commit storageKey (existsByStorageKey = true) -> KHÔNG xóa tệp đã gắn vào hồ sơ
        EvidenceStoragePort storage2 = mock(EvidenceStoragePort.class);
        AttendanceEvidenceRepository evidenceRepo2 = mock(AttendanceEvidenceRepository.class);
        doThrow(new TransactionSystemException("Commit response lost after commit"))
                .when(evidenceRepo2).saveAndFlush(any());
        when(evidenceRepo2.existsByStorageKey(anyString())).thenReturn(true);

        EntityManager em2 = mock(EntityManager.class);
        Query lockQ2 = mock(Query.class);
        when(em2.createNativeQuery(anyString())).thenReturn(lockQ2);
        when(lockQ2.setParameter(anyInt(), any())).thenReturn(lockQ2);
        when(lockQ2.getSingleResult()).thenReturn(1L);

        AttendanceService service2 = new AttendanceService(
                eventRepository, registrationRepository, attendanceRepository,
                attemptRepository, attemptService, qrTokenService, new GpsVerificationService(),
                evidenceRepo2, new EvidenceFileValidator(), storage2, auditService,
                Clock.fixed(now, ZoneOffset.UTC), em2,
                new PlatformTransactionManager() {
                    @Override public TransactionStatus getTransaction(TransactionDefinition d) { return new SimpleTransactionStatus(); }
                    @Override public void commit(TransactionStatus s) {}
                    @Override public void rollback(TransactionStatus s) {}
                }
        );

        assertThatThrownBy(() -> service2.checkInWithEvidence(eventId, "ev-err-2", jpeg, "trace-5"))
                .isInstanceOf(TransactionSystemException.class);
        verify(storage2, never()).delete(anyString());
    }

    @Test
    @DisplayName("QR ACCEPTED tự động chuyển PENDING Evidence sang REJECTED với rejectionReason = SUPERSEDED_BY_ACCEPTED")
    void qrAcceptedSupersedesPendingEvidence() {
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR);
        mockEligibleStudent(event);

        UUID pendingAttId = UUID.randomUUID();
        Attendance pendingAttendance = new Attendance(pendingAttId, eventId, studentId, "EVIDENCE", "PENDING", now.minusSeconds(60));
        AttendanceEvidence pendingEvidence = new AttendanceEvidence(
                UUID.randomUUID(), pendingAttId, eventId, studentId, studentId, false,
                "ev_test.jpg", "image/jpeg", 1024, now.minusSeconds(60)
        );
        when(attendanceRepository.findAllByEventIdAndStudentIdAndStatus(eventId, studentId, "PENDING"))
                .thenReturn(List.of(pendingAttendance));
        when(evidenceRepository.findByAttendanceIdIn(List.of(pendingAttId)))
                .thenReturn(List.of(pendingEvidence));

        String validToken = qrTokenService.issue(eventId, now, 10);
        CheckInResult result = attendanceService.checkInWithQr(eventId, "qr-key-sup", new CheckInRequest(validToken), "trace-6");

        assertThat(result.httpStatus()).isEqualTo(HttpStatus.OK);
        assertThat(pendingAttendance.getStatus()).isEqualTo("REJECTED");
        assertThat(pendingEvidence.getRejectionReason()).isEqualTo("SUPERSEDED_BY_ACCEPTED");
        assertThat(pendingEvidence.getReviewedAt()).isEqualTo(now);
        assertThat(pendingEvidence.getReviewedBy()).isNull();
    }

    @Test
    @DisplayName("Audit thất bại sau khi TX đã commit: vẫn trả 201 PENDING khớp dữ liệu DB đã lưu")
    void auditFailureAfterCommitStillReturnsCommitted201Response() throws Exception {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE);
        mockEligibleStudent(event);
        doThrow(new RuntimeException("Transient audit DB timeout"))
                .when(auditService).record(any(), any(), any(), any(), any(), any(), any(), any(), any());

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        CheckInResult result = attendanceService.checkInWithEvidence(eventId, "ev-audit-fail", jpeg, "trace-audit");

        assertThat(result.httpStatus()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.responseBody()).contains("\"status\":\"PENDING\"");
        assertThat(lifecycleEvents).containsExactly("STORAGE_PUT", "TX_BEGIN", "TX_COMMIT");
        verify(evidenceStoragePort, never()).delete(anyString());
    }

    @Test
    @DisplayName("Replay cùng Idempotency-Key sau khi đã có ACCEPTED vẫn trả 200 OK (kiểm tra idempotency trước 409)")
    void replaySameKeyAfterAlreadyAcceptedReturns200InsteadOf409() throws Exception {
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        String payloadHash = AttendanceService.computeEvidencePayloadHash(jpeg);
        String originalBody = "{\"attendanceId\":\"00000000-0000-0000-0000-000000000010\",\"evidenceId\":\"00000000-0000-0000-0000-000000000020\",\"status\":\"PENDING\"}";
        AttendanceAttempt existing = new AttendanceAttempt(
                UUID.randomUUID(), eventId, studentId, "EVIDENCE", "ev-after-acc", payloadHash,
                "ACCEPTED", null, false, (short) 201, originalBody, now.minusSeconds(30)
        );
        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED")).thenReturn(true);
        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(eventId, studentId, "ev-after-acc"))
                .thenReturn(Optional.of(existing));

        CheckInResult replay = attendanceService.checkInWithEvidence(eventId, "ev-after-acc", jpeg, "trace-replay-acc");

        assertThat(replay.httpStatus()).isEqualTo(HttpStatus.OK);
        assertThat(replay.responseBody()).isEqualTo(originalBody);
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Kiểm tra biên thời gian [attendanceOpenAt, effectiveDeadline]: đúng mốc mở, đúng mốc hạn, +1s quá hạn và hạn riêng > 24h")
    void enforcesInclusiveEvidenceWindowBoundaries() throws Exception {
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 16, 16);

        // 1. Đúng mốc mở (now == attendanceOpenAt) -> 201
        Event atOpen = publishedEventWithWindow(now, now.plus(1, ChronoUnit.HOURS), null);
        mockEligibleStudent(atOpen);
        assertThat(attendanceService.checkInWithEvidence(eventId, "ev-b-open", jpeg, "t1").httpStatus())
                .isEqualTo(HttpStatus.CREATED);

        // 2. Đúng mốc hạn mặc định +24h (now == attendanceCloseAt + 24h) -> 201
        Event atDefaultDeadline = publishedEventWithWindow(
                now.minus(26, ChronoUnit.HOURS), now.minus(24, ChronoUnit.HOURS), null
        );
        mockEligibleStudent(atDefaultDeadline);
        assertThat(attendanceService.checkInWithEvidence(eventId, "ev-b-close", jpeg, "t2").httpStatus())
                .isEqualTo(HttpStatus.CREATED);

        // 3. Vừa quá hạn +1 giây (now == attendanceCloseAt + 24h + 1s) -> 409 ATTENDANCE_NOT_OPEN
        Event oneSecPastDefault = publishedEventWithWindow(
                now.minus(26, ChronoUnit.HOURS), now.minus(24, ChronoUnit.HOURS).minusSeconds(1), null
        );
        mockEligibleStudent(oneSecPastDefault);
        CheckInResult pastDefault = attendanceService.checkInWithEvidence(eventId, "ev-b-past", jpeg, "t3");
        assertThat(pastDefault.httpStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(pastDefault.responseBody()).contains("ATTENDANCE_NOT_OPEN");

        // 4. Đúng mốc hạn riêng dài hơn 24h (evidenceDeadline = close + 48h, now == evidenceDeadline) -> 201
        Event atCustomDeadline = publishedEventWithWindow(
                now.minus(50, ChronoUnit.HOURS), now.minus(48, ChronoUnit.HOURS), now
        );
        mockEligibleStudent(atCustomDeadline);
        assertThat(attendanceService.checkInWithEvidence(eventId, "ev-b-custom", jpeg, "t4").httpStatus())
                .isEqualTo(HttpStatus.CREATED);

        // 5. Vừa quá hạn riêng +1 giây -> 409 ATTENDANCE_NOT_OPEN
        Event oneSecPastCustom = publishedEventWithWindow(
                now.minus(50, ChronoUnit.HOURS), now.minus(48, ChronoUnit.HOURS), now.minusSeconds(1)
        );
        mockEligibleStudent(oneSecPastCustom);
        CheckInResult pastCustom = attendanceService.checkInWithEvidence(eventId, "ev-b-custom-past", jpeg, "t5");
        assertThat(pastCustom.httpStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(pastCustom.responseBody()).contains("ATTENDANCE_NOT_OPEN");
    }

    @Test
    @DisplayName("Từ chối vai trò không phải STUDENT (EVENT_OWNER) với 403 FORBIDDEN, không ghi tệp")
    void rejectsNonStudentRoleWith403() throws Exception {
        Jwt ownerJwt = Jwt.withTokenValue("owner-tok")
                .header("alg", "HS256")
                .subject(UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .claim("loginId", "owner01")
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(ownerJwt, "owner-tok", List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 10, 10);
        assertThatThrownBy(() -> attendanceService.checkInWithEvidence(eventId, "ev-role-1", jpeg, "t-role"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Từ chối thiếu / rỗng / quá 100 ký tự Idempotency-Key với 400 VALIDATION_FAILED")
    void rejectsInvalidIdempotencyKeys() throws Exception {
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 10, 10);

        assertThatThrownBy(() -> attendanceService.checkInWithEvidence(eventId, null, jpeg, "t-k1"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> attendanceService.checkInWithEvidence(eventId, "   ", jpeg, "t-k2"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> attendanceService.checkInWithEvidence(eventId, "k".repeat(101), jpeg, "t-k3"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Tái dùng Idempotency-Key đã dùng cho kênh DYNAMIC_QR sang EVIDENCE trả 400 IDEMPOTENCY_PAYLOAD_MISMATCH")
    void rejectsIdempotencyKeyReusedAcrossDifferentMethod() throws Exception {
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 10, 10);
        AttendanceAttempt qrAttempt = new AttendanceAttempt(
                UUID.randomUUID(), eventId, studentId, "DYNAMIC_QR", "shared-method-key",
                AttendanceService.computeQrPayloadHash("qr1.a.b.c"),
                "ACCEPTED", null, false, (short) 200, "{}", now
        );
        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(eventId, studentId, "shared-method-key"))
                .thenReturn(Optional.of(qrAttempt));

        assertThatThrownBy(() -> attendanceService.checkInWithEvidence(eventId, "shared-method-key", jpeg, "t-cross"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(apiEx.getDetails()).containsEntry("reason", "IDEMPOTENCY_PAYLOAD_MISMATCH");
                });
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Từ chối sự kiện chưa PUBLISHED (DRAFT) với 409 EVENT_NOT_PUBLISHED, không ghi tệp")
    void rejectsUnpublishedEventWithoutWritingStorage() throws Exception {
        Event draft = publishedEvent(AttendanceMethod.EVIDENCE);
        draft.setStatus(EventStatus.DRAFT);
        mockEligibleStudent(draft);

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 16, 16);
        CheckInResult result = attendanceService.checkInWithEvidence(eventId, "ev-draft", jpeg, "t-draft");

        assertThat(result.httpStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(result.responseBody()).contains("EVENT_NOT_PUBLISHED");
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Từ chối sinh viên chưa REGISTERED (WAITING_LIST / chưa đăng ký) với 403 NOT_REGISTERED, không ghi tệp")
    void rejectsUnregisteredOrWaitlistedStudentWith403() throws Exception {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE);
        mockEligibleStudent(event);
        Registration waitlist = new Registration(
                UUID.randomUUID(), eventId, studentId, RegistrationStatus.WAITING_LIST, now.minusSeconds(120), now.minusSeconds(120)
        );
        when(registrationRepository.findActiveByEventAndStudent(eventId, studentId)).thenReturn(Optional.of(waitlist));

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 16, 16);
        CheckInResult result = attendanceService.checkInWithEvidence(eventId, "ev-wl", jpeg, "t-wl");

        assertThat(result.httpStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(result.responseBody()).contains("NOT_REGISTERED");
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Từ chối sinh viên đã ACCEPTED với 409 ALREADY_CHECKED_IN và đang PENDING với 409 VERSION_CONFLICT")
    void rejectsAlreadyAcceptedAndAlreadyPendingWithoutWritingStorage() throws Exception {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE);
        mockEligibleStudent(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 16, 16);

        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED")).thenReturn(true);
        CheckInResult accRes = attendanceService.checkInWithEvidence(eventId, "ev-acc", jpeg, "t-acc");
        assertThat(accRes.httpStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(accRes.responseBody()).contains("ALREADY_CHECKED_IN");

        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED")).thenReturn(false);
        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "PENDING")).thenReturn(true);
        CheckInResult pendRes = attendanceService.checkInWithEvidence(eventId, "ev-pend", jpeg, "t-pend");
        assertThat(pendRes.httpStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(pendRes.responseBody()).contains("VERSION_CONFLICT");

        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Tệp giả mạo trả 422 INVALID_EVIDENCE_FILE với counted=false, không ghi tệp và không tạo Attendance")
    void rejectsFakeFileWith422AndZeroStorageWrites() {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE);
        mockEligibleStudent(event);

        CheckInResult result = attendanceService.checkInWithEvidence(
                eventId, "ev-fake-unit", "fake-bytes".getBytes(), "t-fake"
        );

        assertThat(result.httpStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(result.responseBody()).contains("INVALID_EVIDENCE_FILE");
        verify(evidenceStoragePort, never()).put(anyString(), any());
        verify(attendanceRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("Khi có race replay trùng key sau bước pre-write, tệp mới ghi ngoài lock được dọn sạch")
    void cleansUpPreWrittenFileWhenRaceHitsIdempotencyCacheInsideLock() throws Exception {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE);
        mockEligibleStudent(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        String payloadHash = AttendanceService.computeEvidencePayloadHash(jpeg);
        AttendanceAttempt concurrentCached = new AttendanceAttempt(
                UUID.randomUUID(), eventId, studentId, "EVIDENCE", "ev-race-key", payloadHash,
                "ACCEPTED", null, false, (short) 201,
                "{\"attendanceId\":\"00000000-0000-0000-0000-000000000001\",\"evidenceId\":\"00000000-0000-0000-0000-000000000002\",\"status\":\"PENDING\"}",
                now
        );
        // Lần 1 (fast-path) chưa thấy cache -> ghi tệp; lần 2 (trong TX) thấy cache -> trả 200 và xóa tệp mới ghi
        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(eventId, studentId, "ev-race-key"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(concurrentCached));

        CheckInResult result = attendanceService.checkInWithEvidence(eventId, "ev-race-key", jpeg, "t-race");

        assertThat(result.httpStatus()).isEqualTo(HttpStatus.OK);
        verify(evidenceStoragePort).put(anyString(), eq(jpeg));
        verify(evidenceStoragePort).delete(anyString());
    }

    @Test
    @DisplayName("GPS ACCEPTED tự động ghi đè PENDING Evidence sang REJECTED (SUPERSEDED_BY_ACCEPTED)")
    void gpsAcceptedSupersedesPendingEvidence() {
        Event event = publishedEvent(AttendanceMethod.GPS);
        event.setGpsLat(13.7586);
        event.setGpsLng(109.2189);
        event.setAllowedRadiusMeters(50);
        mockEligibleStudent(event);

        UUID pendingAttId = UUID.randomUUID();
        Attendance pendingAttendance = new Attendance(pendingAttId, eventId, studentId, "EVIDENCE", "PENDING", now.minusSeconds(60));
        AttendanceEvidence pendingEvidence = new AttendanceEvidence(
                UUID.randomUUID(), pendingAttId, eventId, studentId, studentId, false,
                "ev_gps_sup.jpg", "image/jpeg", 2048, now.minusSeconds(60)
        );
        when(attendanceRepository.findAllByEventIdAndStudentIdAndStatus(eventId, studentId, "PENDING"))
                .thenReturn(List.of(pendingAttendance));
        when(evidenceRepository.findByAttendanceIdIn(List.of(pendingAttId)))
                .thenReturn(List.of(pendingEvidence));

        CheckInResult result = attendanceService.checkInWithGps(
                eventId, "gps-sup-key", new GpsCheckInRequest(13.7586, 109.2189, 12.0), "t-gps-sup"
        );

        assertThat(result.httpStatus()).isEqualTo(HttpStatus.OK);
        assertThat(pendingAttendance.getStatus()).isEqualTo("REJECTED");
        assertThat(pendingEvidence.getRejectionReason()).isEqualTo("SUPERSEDED_BY_ACCEPTED");
        assertThat(pendingEvidence.getReviewedAt()).isEqualTo(now);
        assertThat(pendingEvidence.getReviewedBy()).isNull();
    }

    @Test
    @DisplayName("getMyAttendance ưu tiên ACCEPTED > PENDING > REJECTED (bỏ qua SUPERSEDED_BY_ACCEPTED) > NOT_CHECKED_IN")
    void getMyAttendanceResolvesPriorityAndIgnoresSupersededRejection() {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE);
        when(eventRepository.findPublishedByIdAndClass(eventId, classId)).thenReturn(Optional.of(event));
        when(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(eventId, studentId)).thenReturn(1L);

        // 1. Có PENDING -> trả PENDING kèm evidenceId
        UUID pendAttId = UUID.randomUUID();
        UUID pendEvId = UUID.randomUUID();
        Attendance pendAtt = new Attendance(pendAttId, eventId, studentId, "EVIDENCE", "PENDING", now.minusSeconds(30));
        AttendanceEvidence pendEv = new AttendanceEvidence(
                pendEvId, pendAttId, eventId, studentId, studentId, false, "ev_p.jpg", "image/jpeg", 500, now.minusSeconds(25)
        );
        when(attendanceRepository.findByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED")).thenReturn(Optional.empty());
        when(attendanceRepository.findTopByEventIdAndStudentIdAndStatusOrderByRecordedAtDescCreatedAtDesc(eventId, studentId, "PENDING"))
                .thenReturn(Optional.of(pendAtt));
        when(evidenceRepository.findTopByAttendanceIdOrderByCreatedAtDesc(pendAttId)).thenReturn(Optional.of(pendEv));

        MyAttendanceResponse pendingResp = attendanceService.getMyAttendance(eventId);
        assertThat(pendingResp.status()).isEqualTo("PENDING");
        assertThat(pendingResp.evidenceId()).isEqualTo(pendEvId);
        assertThat(pendingResp.submittedAt()).isEqualTo(now.minusSeconds(25));

        // 2. Không có PENDING, có REJECTED bởi BCS -> trả REJECTED kèm rejectionReason
        UUID rejAttId = UUID.randomUUID();
        UUID rejEvId = UUID.randomUUID();
        Attendance rejAtt = new Attendance(rejAttId, eventId, studentId, "EVIDENCE", "REJECTED", now.minusSeconds(40));
        AttendanceEvidence rejEv = new AttendanceEvidence(
                rejEvId, rejAttId, eventId, studentId, studentId, false, "ev_r.jpg", "image/jpeg", 500, now.minusSeconds(40)
        );
        rejEv.setRejectionReason("Ảnh mờ");
        when(attendanceRepository.findTopByEventIdAndStudentIdAndStatusOrderByRecordedAtDescCreatedAtDesc(eventId, studentId, "PENDING"))
                .thenReturn(Optional.empty());
        when(attendanceRepository.findTopByEventIdAndStudentIdAndStatusOrderByRecordedAtDescCreatedAtDesc(eventId, studentId, "REJECTED"))
                .thenReturn(Optional.of(rejAtt));
        when(evidenceRepository.findTopByAttendanceIdOrderByCreatedAtDesc(rejAttId)).thenReturn(Optional.of(rejEv));

        MyAttendanceResponse rejResp = attendanceService.getMyAttendance(eventId);
        assertThat(rejResp.status()).isEqualTo("REJECTED");
        assertThat(rejResp.rejectionReason()).isEqualTo("Ảnh mờ");

        // 3. Nếu REJECTED chỉ mang lý do SUPERSEDED_BY_ACCEPTED -> rơi về NOT_CHECKED_IN
        rejEv.setRejectionReason("SUPERSEDED_BY_ACCEPTED");
        MyAttendanceResponse supersededResp = attendanceService.getMyAttendance(eventId);
        assertThat(supersededResp.status()).isEqualTo("NOT_CHECKED_IN");
    }

    private Event publishedEventWithWindow(Instant openAt, Instant closeAt, Instant evidenceDeadline) {
        Event event = new Event(
                eventId,
                UUID.randomUUID(),
                "Hội thảo Boundary",
                "Mô tả",
                "Hội trường A",
                openAt,
                closeAt.plus(1, ChronoUnit.HOURS),
                openAt.minus(1, ChronoUnit.HOURS),
                openAt,
                closeAt,
                AttendanceMethod.EVIDENCE,
                10,
                3,
                100,
                "SEMINAR",
                5,
                Set.of(classId)
        );
        event.setEvidenceDeadline(evidenceDeadline);
        event.setStatus(EventStatus.PUBLISHED);
        return event;
    }

    private Event publishedEvent(AttendanceMethod method) {
        Event event = new Event(
                eventId,
                UUID.randomUUID(),
                "Hội thảo Evidence",
                "Mô tả",
                "Hội trường A",
                now.minus(30, ChronoUnit.MINUTES),
                now.plus(2, ChronoUnit.HOURS),
                now.minus(1, ChronoUnit.HOURS),
                now.minus(15, ChronoUnit.MINUTES),
                now.plus(1, ChronoUnit.HOURS),
                method,
                10,
                3,
                100,
                "SEMINAR",
                5,
                Set.of(classId)
        );
        event.setStatus(EventStatus.PUBLISHED);
        return event;
    }

    private void mockEligibleStudent(Event event) {
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(eq(eventId), eq(studentId), anyString()))
                .thenReturn(Optional.empty());
        Registration reg = new Registration(UUID.randomUUID(), eventId, studentId, RegistrationStatus.REGISTERED, now.minus(2, ChronoUnit.HOURS), now.minus(2, ChronoUnit.HOURS));
        when(registrationRepository.findActiveByEventAndStudent(eventId, studentId)).thenReturn(Optional.of(reg));
        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED")).thenReturn(false);
        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "PENDING")).thenReturn(false);
    }

    private void authenticateStudent() {
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "HS256")
                .subject(studentId.toString())
                .claim("roles", List.of("STUDENT"))
                .claim("classId", classId.toString())
                .claim("loginId", "sv001")
                .build();
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                jwt,
                "test-token",
                List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
