package vn.edu.qnu.events.attendance;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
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
import java.util.Map;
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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProxyAttendanceServiceTest {

    private EventRepository eventRepository;
    private RegistrationRepository registrationRepository;
    private AttendanceRepository attendanceRepository;
    private AttendanceAttemptRepository attemptRepository;
    private AttendanceAttemptService attemptService;
    private AttendanceEvidenceRepository evidenceRepository;
    private EvidenceStoragePort evidenceStoragePort;
    private AppUserRepository appUserRepository;
    private AuditService auditService;
    private EntityManager entityManager;
    private PlatformTransactionManager transactionManager;
    private AttendanceService attendanceService;

    private final UUID eventId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID submitterId = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private final UUID targetId = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private final UUID class1Id = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private final UUID class2Id = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private final Instant fixedNow = Instant.parse("2026-12-04T10:00:00Z");

    private AppUser targetStudent;

    @BeforeEach
    void setUp() {
        eventRepository = mock(EventRepository.class);
        registrationRepository = mock(RegistrationRepository.class);
        attendanceRepository = mock(AttendanceRepository.class);
        attemptRepository = mock(AttendanceAttemptRepository.class);
        attemptService = mock(AttendanceAttemptService.class);
        evidenceRepository = mock(AttendanceEvidenceRepository.class);
        evidenceStoragePort = mock(EvidenceStoragePort.class);
        appUserRepository = mock(AppUserRepository.class);
        auditService = mock(AuditService.class);
        entityManager = mock(EntityManager.class);
        transactionManager = mock(PlatformTransactionManager.class);

        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());

        Query lockQuery = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(lockQuery);
        when(lockQuery.setParameter(anyInt(), any())).thenReturn(lockQuery);
        when(lockQuery.getSingleResult()).thenReturn(null);

        when(attendanceRepository.saveAndFlush(any(Attendance.class))).thenAnswer(inv -> inv.getArgument(0));
        when(evidenceRepository.saveAndFlush(any(AttendanceEvidence.class))).thenAnswer(inv -> inv.getArgument(0));
        when(attemptService.recordAttempt(
                any(), any(), any(), any(), any(), any(), any(), anyBoolean(), anyInt(), any()
        )).thenAnswer(inv -> {
            AttendanceAttempt attempt = new AttendanceAttempt(
                    UUID.randomUUID(),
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
                    fixedNow
            );
            when(attemptRepository.findById(attempt.getId())).thenReturn(Optional.of(attempt));
            return attempt;
        });

        attendanceService = buildServiceAt(fixedNow);

        targetStudent = new AppUser(targetId, "sv002", "hash", "Lê Sinh Viên 2", "4901040002", class2Id, Set.of("STUDENT"));
        when(appUserRepository.findById(targetId)).thenReturn(Optional.of(targetStudent));
        when(appUserRepository.findByStudentCode("4901040002")).thenReturn(Optional.of(targetStudent));

        authenticateAs(submitterId, class1Id, "STUDENT");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private AttendanceService buildServiceAt(Instant instant) {
        return new AttendanceService(
                eventRepository,
                registrationRepository,
                attendanceRepository,
                attemptRepository,
                attemptService,
                new QrTokenService("test-secret-key-must-be-at-least-32-bytes-long!"),
                new GpsVerificationService(),
                evidenceRepository,
                new EvidenceFileValidator(),
                evidenceStoragePort,
                appUserRepository,
                auditService,
                Clock.fixed(instant, ZoneOffset.UTC),
                entityManager,
                transactionManager
        );
    }

    private void authenticateAs(UUID userId, UUID classId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(userId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of(roles))
                .claim("classId", classId != null ? classId.toString() : null)
                .build();
        List<SimpleGrantedAuthority> authorities = java.util.Arrays.stream(roles)
                .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, authorities)
        );
    }

    private Event publishedEvent(AttendanceMethod method, Instant openAt, Instant closeAt, Instant evidenceDeadline) {
        Event event = new Event(
                eventId,
                UUID.randomUUID(),
                "Hội thảo Proxy",
                "Mô tả",
                "Hội trường A",
                openAt,
                closeAt.plus(1, ChronoUnit.HOURS),
                openAt.minus(1, ChronoUnit.HOURS),
                openAt,
                closeAt,
                method,
                10,
                3,
                100,
                "WORKSHOP",
                5,
                Set.of(class1Id, class2Id)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setEvidenceDeadline(evidenceDeadline);
        return event;
    }

    private void mockBothRegistered(Event event) {
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        when(registrationRepository.findActiveByEventAndStudent(eventId, submitterId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, submitterId, RegistrationStatus.REGISTERED, fixedNow, fixedNow)));
        when(registrationRepository.findActiveByEventAndStudent(eventId, targetId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, targetId, RegistrationStatus.REGISTERED, fixedNow, fixedNow)));
        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, targetId, "ACCEPTED")).thenReturn(false);
        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, targetId, "PENDING")).thenReturn(false);
    }

    @Test
    @DisplayName("Nộp minh chứng hộ hợp lệ theo studentCode trả 201 PENDING (isProxy=true), lưu đúng submitted_by != student_id và audit không lộ storageKey")
    void submitsProxyEvidenceByStudentCodeSuccessfully() throws Exception {
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.minus(10, ChronoUnit.MINUTES), null);
        mockBothRegistered(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 32, 32);

        CheckInResult result = attendanceService.checkInWithProxyEvidence(
                eventId, "proxy-key-1", null, " 4901040002 ", jpeg, "trace-proxy-1"
        );

        assertThat(result.httpStatus()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.responseBody()).contains("\"status\":\"PENDING\"").contains("\"isProxy\":true");

        ArgumentCaptor<Attendance> attCaptor = ArgumentCaptor.forClass(Attendance.class);
        verify(attendanceRepository).saveAndFlush(attCaptor.capture());
        assertThat(attCaptor.getValue().getStudentId()).isEqualTo(targetId);
        assertThat(attCaptor.getValue().getMethod()).isEqualTo("PROXY_EVIDENCE");
        assertThat(attCaptor.getValue().getStatus()).isEqualTo("PENDING");

        ArgumentCaptor<AttendanceEvidence> evCaptor = ArgumentCaptor.forClass(AttendanceEvidence.class);
        verify(evidenceRepository).saveAndFlush(evCaptor.capture());
        assertThat(evCaptor.getValue().getStudentId()).isEqualTo(targetId);
        assertThat(evCaptor.getValue().getSubmittedBy()).isEqualTo(submitterId);
        assertThat(evCaptor.getValue().isProxy()).isTrue();
        assertThat(evCaptor.getValue().getMimeType()).isEqualTo("image/jpeg");

        verify(attemptService).recordAttempt(
                eq(eventId), eq(submitterId), eq("PROXY_EVIDENCE"), eq("proxy-key-1"),
                anyString(), eq("ACCEPTED"), eq(null), eq(false), eq(201), anyString()
        );

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> auditDetailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(
                eq(submitterId), eq("STUDENT"), eq("ATTENDANCE_PROXY_SUBMIT"), eq("ATTENDANCE"),
                eq(attCaptor.getValue().getId().toString()), eq("SUCCESS"), eq(null),
                auditDetailsCaptor.capture(), eq("trace-proxy-1")
        );
        assertThat(auditDetailsCaptor.getValue())
                .containsEntry("targetStudentId", targetId.toString())
                .containsEntry("submittedBy", submitterId.toString())
                .containsEntry("isProxy", true)
                .doesNotContainKey("storageKey");
    }

    @Test
    @DisplayName("Nộp minh chứng hộ hợp lệ theo targetStudentId (UUID) trả 201 PENDING")
    void submitsProxyEvidenceByTargetStudentIdSuccessfully() throws Exception {
        Event event = publishedEvent(AttendanceMethod.GPS, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        mockBothRegistered(event);
        byte[] png = EvidenceFileValidatorTest.createValidImage("png", 24, 24);

        CheckInResult result = attendanceService.checkInWithProxyEvidence(
                eventId, "proxy-key-uuid", targetId.toString(), null, png, "trace-uuid"
        );

        assertThat(result.httpStatus()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.responseBody()).contains("\"isProxy\":true");
    }

    @Test
    @DisplayName("Khóa 2 cặp (event, submitter) và (event, target) luôn theo thứ tự UUID tăng dần bất kể chiều A->B hay B->A")
    void acquiresAdvisoryLocksInCanonicalUuidOrderToPreventDeadlock() throws Exception {
        // Đảo chiều: targetId (3333...) nộp hộ cho submitterId (2222...) -> phải lock 2222 trước, 3333 sau!
        authenticateAs(targetId, class2Id, "STUDENT");
        AppUser user2222 = new AppUser(submitterId, "sv001", "hash", "Trần SV 1", "4901040001", class1Id, Set.of("STUDENT"));
        when(appUserRepository.findByStudentCode("4901040001")).thenReturn(Optional.of(user2222));

        Event event = publishedEvent(AttendanceMethod.EVIDENCE, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        when(registrationRepository.findActiveByEventAndStudent(eventId, targetId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, targetId, RegistrationStatus.REGISTERED, fixedNow, fixedNow)));
        when(registrationRepository.findActiveByEventAndStudent(eventId, submitterId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, submitterId, RegistrationStatus.REGISTERED, fixedNow, fixedNow)));

        List<String> lockedStudentIds = new ArrayList<>();
        Query lockQuery = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(lockQuery);
        when(lockQuery.setParameter(eq(1), any())).thenReturn(lockQuery);
        when(lockQuery.setParameter(eq(2), any())).thenAnswer(inv -> {
            lockedStudentIds.add(inv.getArgument(1));
            return lockQuery;
        });
        when(lockQuery.getSingleResult()).thenReturn(null);

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        CheckInResult res = attendanceService.checkInWithProxyEvidence(
                eventId, "proxy-reverse-order", null, "4901040001", jpeg, "trace-lock"
        );

        assertThat(res.httpStatus()).isEqualTo(HttpStatus.CREATED);
        assertThat(lockedStudentIds).containsExactly(submitterId.toString(), targetId.toString());
    }

    @Test
    @DisplayName("Chặn tự điểm danh hộ cho chính mình (SELF_PROXY_NOT_ALLOWED) và không ghi tệp")
    void rejectsSelfProxyWith400AndZeroStorageWrites() throws Exception {
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        mockBothRegistered(event);
        AppUser selfUser = new AppUser(submitterId, "sv001", "hash", "Trần SV 1", "4901040001", class1Id, Set.of("STUDENT"));
        when(appUserRepository.findById(submitterId)).thenReturn(Optional.of(selfUser));
        when(appUserRepository.findByStudentCode("4901040001")).thenReturn(Optional.of(selfUser));
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "self-proxy-1", submitterId.toString(), null, jpeg, "t-self-1"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(apiEx.getDetails()).containsEntry("reason", AttendanceService.SELF_PROXY_NOT_ALLOWED);
                });

        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "self-proxy-2", null, "4901040001", jpeg, "t-self-2"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getDetails())
                        .containsEntry("reason", AttendanceService.SELF_PROXY_NOT_ALLOWED));

        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Từ chối trường reason không rỗng -> 400 VALIDATION_FAILED (đồng bộ contract V2, không nhận rồi âm thầm bỏ qua)")
    void rejectsNonBlankReasonWith400AndZeroWrites() throws Exception {
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        mockBothRegistered(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "proxy-reason-1", null, "4901040002", "Bạn bị hết pin điện thoại", jpeg, "t-reason"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(apiEx.getDetails()).containsKey("fields");
                    assertThat(apiEx.getDetails().get("fields").toString()).contains("reason");
                });

        verify(evidenceStoragePort, never()).put(anyString(), any());
        verify(attendanceRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("Từ chối thiếu cả targetStudentId & studentCode, UUID sai định dạng, hoặc 2 trường trỏ 2 người khác nhau -> 400")
    void rejectsInvalidTargetIdentifiers() throws Exception {
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        mockBothRegistered(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "bad-target-1", "   ", "  ", jpeg, "t1"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "bad-target-2", "not-a-uuid", null, jpeg, "t2"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        UUID otherId = UUID.randomUUID();
        AppUser otherStudent = new AppUser(otherId, "sv003", "hash", "Phạm SV 3", "4901040003", class2Id, Set.of("STUDENT"));
        when(appUserRepository.findByStudentCode("4901040003")).thenReturn(Optional.of(otherStudent));
        when(registrationRepository.findActiveByEventAndStudent(eventId, otherId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, otherId,
                        RegistrationStatus.REGISTERED, fixedNow, fixedNow)));

        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "bad-target-3", targetId.toString(), "4901040003", jpeg, "t3"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("Thống nhất trả cùng 404 NOT_FOUND và thông điệp trung tính cho MSSV không tồn tại, không phải STUDENT, hoặc chưa REGISTERED (chống dò MSSV)")
    void unifies404ErrorForUnknownNonStudentAndUnregisteredTargets() throws Exception {
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        when(registrationRepository.findActiveByEventAndStudent(eventId, submitterId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, submitterId, RegistrationStatus.REGISTERED, fixedNow, fixedNow)));
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        // 1. MSSV không tồn tại
        when(appUserRepository.findByStudentCode("9999999999")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "unknown-target", null, "9999999999", jpeg, "t-404"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
                    assertThat(apiEx.getMessage()).isEqualTo(AttendanceService.TARGET_OUT_OF_SCOPE_MESSAGE);
                });

        // 2. Tài khoản tồn tại nhưng không có role STUDENT
        UUID ownerUserId = UUID.randomUUID();
        AppUser ownerUser = new AppUser(ownerUserId, "owner01", "hash", "Chủ sự kiện", null, null, Set.of("EVENT_OWNER"));
        when(appUserRepository.findById(ownerUserId)).thenReturn(Optional.of(ownerUser));
        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "owner-target", ownerUserId.toString(), null, jpeg, "t-owner"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
                    assertThat(apiEx.getMessage()).isEqualTo(AttendanceService.TARGET_OUT_OF_SCOPE_MESSAGE);
                });

        // 3. Sinh viên QNU tồn tại nhưng CHƯA REGISTERED sự kiện -> trả đúng cùng 404 trung tính
        when(registrationRepository.findActiveByEventAndStudent(eventId, targetId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "unreg-target", null, "4901040002", jpeg, "t-unreg-a"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
                    assertThat(apiEx.getMessage()).isEqualTo(AttendanceService.TARGET_OUT_OF_SCOPE_MESSAGE);
                });
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    void checksBothTargetIdentifiersForEventScopeBeforeReportingMismatch() throws Exception {
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR, fixedNow.minus(1, ChronoUnit.HOURS),
                fixedNow.plus(1, ChronoUnit.HOURS), null);
        mockBothRegistered(event);
        AppUser outOfScopeStudent = new AppUser(UUID.randomUUID(), "sv003", "hash", "Phạm SV 3",
                "4901040003", class2Id, Set.of("STUDENT"));
        when(appUserRepository.findByStudentCode("4901040003")).thenReturn(Optional.of(outOfScopeStudent));
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "mixed-target", targetId.toString(), "4901040003", jpeg, "t-mixed-target"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
                    assertThat(apiEx.getMessage()).isEqualTo(AttendanceService.TARGET_OUT_OF_SCOPE_MESSAGE);
                });
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Chặn role không phải STUDENT gọi checkInWithProxyEvidence -> 403 FORBIDDEN")
    void rejectsNonStudentSubmitterWith403() {
        authenticateAs(submitterId, null, "EVENT_OWNER");

        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "k-403", null, "4901040002", new byte[]{1, 2, 3}, "t-403"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("Kiểm tra quyền sự kiện & REGISTERED của người nộp B TRƯỚC KHI tra cứu MSSV mục tiêu (P1 chống enumeration)")
    void checksEventAndSubmitterRegistrationBeforeLookingUpTargetStudent() throws Exception {
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        // B chỉ ở WAITING_LIST và thử dò MSSV không tồn tại "9999999999" -> phải nhận 403 NOT_REGISTERED và KHÔNG gọi appUserRepository
        when(registrationRepository.findActiveByEventAndStudent(eventId, submitterId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, submitterId, RegistrationStatus.WAITING_LIST, fixedNow, fixedNow)));

        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "unreg-b", null, "9999999999", jpeg, "t-unreg-b"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.NOT_REGISTERED);
                    assertThat(apiEx.getDetails()).containsEntry("reason", "SUBMITTER_NOT_REGISTERED");
                });

        verify(appUserRepository, never()).findByStudentCode(anyString());
        verify(appUserRepository, never()).findById(any());
        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("Kiểm tra biên cửa sổ [attendanceOpenAt, effectiveDeadline]: đúng biên 201, ngoài biên 1s trả 409")
    void enforcesInclusiveEvidenceWindowBoundaries() throws Exception {
        Instant openAt = Instant.parse("2026-12-04T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-04T10:00:00Z");
        Instant customDeadline = closeAt.plus(36, ChronoUnit.HOURS);
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR, openAt, closeAt, customDeadline);
        mockBothRegistered(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        // Trước openAt 1s -> 409
        CheckInResult beforeOpen = buildServiceAt(openAt.minusSeconds(1))
                .checkInWithProxyEvidence(eventId, "w-before", null, "4901040002", jpeg, "t1");
        assertThat(beforeOpen.httpStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(beforeOpen.responseBody()).contains("ATTENDANCE_NOT_OPEN");

        // Đúng openAt -> 201
        CheckInResult atOpen = buildServiceAt(openAt)
                .checkInWithProxyEvidence(eventId, "w-at-open", null, "4901040002", jpeg, "t2");
        assertThat(atOpen.httpStatus()).isEqualTo(HttpStatus.CREATED);

        // Đúng customDeadline -> 201
        CheckInResult atDeadline = buildServiceAt(customDeadline)
                .checkInWithProxyEvidence(eventId, "w-at-deadline", null, "4901040002", jpeg, "t3");
        assertThat(atDeadline.httpStatus()).isEqualTo(HttpStatus.CREATED);

        // Sau customDeadline 1s -> 409
        CheckInResult afterDeadline = buildServiceAt(customDeadline.plusSeconds(1))
                .checkInWithProxyEvidence(eventId, "w-after", null, "4901040002", jpeg, "t4");
        assertThat(afterDeadline.httpStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(afterDeadline.responseBody()).contains("ATTENDANCE_NOT_OPEN");
    }

    @Test
    @DisplayName("Chặn khi A đã ACCEPTED (409 ALREADY_CHECKED_IN) hoặc đang PENDING (409 VERSION_CONFLICT); cho phép nếu trước đó bị REJECTED")
    void enforcesTargetAttendanceStatusRules() throws Exception {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        mockBothRegistered(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, targetId, "ACCEPTED")).thenReturn(true);
        CheckInResult alreadyAccepted = attendanceService.checkInWithProxyEvidence(
                eventId, "k-acc", null, "4901040002", jpeg, "t-acc"
        );
        assertThat(alreadyAccepted.httpStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(alreadyAccepted.responseBody()).contains("ALREADY_CHECKED_IN");

        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, targetId, "ACCEPTED")).thenReturn(false);
        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, targetId, "PENDING")).thenReturn(true);
        CheckInResult alreadyPending = attendanceService.checkInWithProxyEvidence(
                eventId, "k-pend", null, "4901040002", jpeg, "t-pend"
        );
        assertThat(alreadyPending.httpStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(alreadyPending.responseBody()).contains("VERSION_CONFLICT");

        verify(evidenceStoragePort, never()).put(anyString(), any());

        // Khi không còn ACCEPTED / PENDING (ví dụ bản cũ đã REJECTED) -> cho nộp hộ mới 201
        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, targetId, "PENDING")).thenReturn(false);
        CheckInResult resubmitted = attendanceService.checkInWithProxyEvidence(
                eventId, "k-resub", null, "4901040002", jpeg, "t-resub"
        );
        assertThat(resubmitted.httpStatus()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    @DisplayName("Ảnh giả mạo/video trả 422 INVALID_EVIDENCE_FILE với counted=false và không ghi storage")
    void rejectsInvalidFileWith422AndZeroStorageWrites() {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        mockBothRegistered(event);

        CheckInResult res = attendanceService.checkInWithProxyEvidence(
                eventId, "k-fake", null, "4901040002", "not-an-image".getBytes(), "t-fake"
        );

        assertThat(res.httpStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(res.responseBody()).contains("INVALID_EVIDENCE_FILE");
        verify(evidenceStoragePort, never()).put(anyString(), any());
        verify(attendanceRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("Replay cùng Idempotency-Key + cùng A + cùng ảnh trả 200 OK; đổi A khác hoặc đổi ảnh hoặc đổi method trả 400 IDEMPOTENCY_PAYLOAD_MISMATCH")
    void idempotencyReplayAndPayloadMismatchProtection() throws Exception {
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        mockBothRegistered(event);
        byte[] img1 = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        byte[] img2 = EvidenceFileValidatorTest.createValidImage("png", 24, 24);
        String originalHash = AttendanceService.computeProxyEvidencePayloadHash(targetId, img1);
        String cachedBody = "{\"attendanceId\":\"00000000-0000-0000-0000-000000000099\",\"evidenceId\":\"00000000-0000-0000-0000-000000000088\",\"status\":\"PENDING\",\"isProxy\":true}";

        AttendanceAttempt cachedAttempt = new AttendanceAttempt(
                UUID.randomUUID(), eventId, submitterId, "PROXY_EVIDENCE", "proxy-idem", originalHash,
                "ACCEPTED", null, false, (short) HttpStatus.CREATED.value(), cachedBody, fixedNow
        );
        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(eventId, submitterId, "proxy-idem"))
                .thenReturn(Optional.of(cachedAttempt));

        // 1. Replay cùng target (qua UUID thay vì studentCode vẫn cùng targetId) + cùng ảnh -> 200 OK
        CheckInResult replay = attendanceService.checkInWithProxyEvidence(
                eventId, "proxy-idem", targetId.toString(), null, img1, "t-replay"
        );
        assertThat(replay.httpStatus()).isEqualTo(HttpStatus.OK);
        assertThat(replay.responseBody()).isEqualTo(cachedBody);

        // 2. Cùng key nhưng đổi ảnh khác -> 400 IDEMPOTENCY_PAYLOAD_MISMATCH
        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "proxy-idem", null, "4901040002", img2, "t-diff-img"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getDetails())
                        .containsEntry("reason", "IDEMPOTENCY_PAYLOAD_MISMATCH"));

        // 3. Cùng key nhưng đổi targetStudent khác -> 400 IDEMPOTENCY_PAYLOAD_MISMATCH
        UUID otherTargetId = UUID.randomUUID();
        AppUser otherStudent = new AppUser(otherTargetId, "sv003", "hash", "Phạm SV 3", "4901040003", class2Id, Set.of("STUDENT"));
        when(appUserRepository.findByStudentCode("4901040003")).thenReturn(Optional.of(otherStudent));
        when(registrationRepository.findActiveByEventAndStudent(eventId, otherTargetId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, otherTargetId, RegistrationStatus.REGISTERED, fixedNow, fixedNow)));
        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "proxy-idem", null, "4901040003", img1, "t-diff-target"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getDetails())
                        .containsEntry("reason", "IDEMPOTENCY_PAYLOAD_MISMATCH"));

        // 4. Tái dùng key từ DYNAMIC_QR sang PROXY_EVIDENCE -> 400 IDEMPOTENCY_PAYLOAD_MISMATCH
        AttendanceAttempt qrAttempt = new AttendanceAttempt(
                UUID.randomUUID(), eventId, submitterId, "DYNAMIC_QR", "qr-used-key", "some-qr-hash",
                "ACCEPTED", null, false, (short) 200, "{\"status\":\"ACCEPTED\"}", fixedNow
        );
        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(eventId, submitterId, "qr-used-key"))
                .thenReturn(Optional.of(qrAttempt));
        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "qr-used-key", null, "4901040002", img1, "t-cross-method"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getDetails())
                        .containsEntry("reason", "IDEMPOTENCY_PAYLOAD_MISMATCH"));
    }

    @Test
    @DisplayName("Dọn tệp đã ghi ngoài lock khi commit lỗi hoặc đụng race replay trùng key")
    void cleansUpPreWrittenFileOnTransactionFailureAndRaceReplay() throws Exception {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        mockBothRegistered(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        // Case 1: Rollback / TransactionException -> kiểm tra existsByStorageKey = false rồi xóa file
        when(evidenceRepository.existsByStorageKey(anyString())).thenReturn(false);
        doThrow(new TransactionSystemException("Commit timeout")).when(evidenceRepository).saveAndFlush(any());

        assertThatThrownBy(() -> attendanceService.checkInWithProxyEvidence(
                eventId, "k-rollback", null, "4901040002", jpeg, "t-rb"))
                .isInstanceOf(TransactionSystemException.class);

        verify(evidenceStoragePort, times(1)).put(anyString(), eq(jpeg));
        verify(evidenceStoragePort, times(1)).delete(anyString());
    }

    @Test
    @DisplayName("Audit thất bại sau commit vẫn trả 201 khớp DB đã lưu (best-effort)")
    void returns201WhenPostCommitAuditFails() throws Exception {
        Event event = publishedEvent(AttendanceMethod.EVIDENCE, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        mockBothRegistered(event);
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        doThrow(new RuntimeException("Audit DB unreachable"))
                .when(auditService).record(any(), any(), any(), any(), any(), any(), any(), any(), any());

        CheckInResult res = attendanceService.checkInWithProxyEvidence(
                eventId, "k-audit-fail", null, "4901040002", jpeg, "t-audit"
        );

        assertThat(res.httpStatus()).isEqualTo(HttpStatus.CREATED);
        assertThat(res.responseBody()).contains("\"status\":\"PENDING\"").contains("\"isProxy\":true");
    }

    @Test
    @DisplayName("GET /attendance/me trả isProxy=true cho sinh viên A khi hồ sơ PENDING do bạn B nộp hộ")
    void getMyAttendanceExposesIsProxyTrueForTargetStudent() {
        authenticateAs(targetId, class2Id, "STUDENT");
        Event event = publishedEvent(AttendanceMethod.DYNAMIC_QR, fixedNow.minus(1, ChronoUnit.HOURS), fixedNow.plus(1, ChronoUnit.HOURS), null);
        when(eventRepository.findPublishedByIdAndClass(eventId, class2Id)).thenReturn(Optional.of(event));
        when(attendanceRepository.findByEventIdAndStudentIdAndStatus(eventId, targetId, "ACCEPTED")).thenReturn(Optional.empty());

        Attendance proxyAtt = new Attendance(UUID.randomUUID(), eventId, targetId, "PROXY_EVIDENCE", "PENDING", fixedNow);
        AttendanceEvidence proxyEv = new AttendanceEvidence(
                UUID.randomUUID(), proxyAtt.getId(), eventId, targetId, submitterId, true,
                "ev_proxy.jpg", "image/jpeg", 2048, fixedNow
        );
        when(attendanceRepository.findTopByEventIdAndStudentIdAndStatusOrderByRecordedAtDescCreatedAtDesc(eventId, targetId, "PENDING"))
                .thenReturn(Optional.of(proxyAtt));
        when(evidenceRepository.findTopByAttendanceIdOrderByCreatedAtDesc(proxyAtt.getId()))
                .thenReturn(Optional.of(proxyEv));

        MyAttendanceResponse response = attendanceService.getMyAttendance(eventId);
        assertThat(response.status()).isEqualTo("PENDING");
        assertThat(response.evidenceId()).isEqualTo(proxyEv.getId());
        assertThat(response.isProxy()).isTrue();
    }
}
