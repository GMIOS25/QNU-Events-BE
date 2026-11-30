package vn.edu.qnu.events.attendance;

import jakarta.persistence.EntityManager;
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
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AttendanceServiceTest {

    private EventRepository eventRepository;
    private RegistrationRepository registrationRepository;
    private AttendanceRepository attendanceRepository;
    private AttendanceAttemptRepository attemptRepository;
    private AttendanceAttemptService attemptService;
    private AuditService auditService;
    private QrTokenService qrTokenService;
    private List<String> lifecycleEvents;
    private AttendanceService attendanceService;

    private final Instant now = Instant.parse("2026-11-26T12:00:00Z");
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
        auditService = mock(AuditService.class);
        qrTokenService = new QrTokenService("test-secret-key-at-least-32-chars-long-1234567890!");
        lifecycleEvents = new ArrayList<>();

        jakarta.persistence.EntityManager entityManager = mock(jakarta.persistence.EntityManager.class);
        jakarta.persistence.Query lockQuery = mock(jakarta.persistence.Query.class);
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
                lifecycleEvents.add(status.isRollbackOnly() ? "TX_ROLLBACK" : "TX_COMMIT");
            }

            @Override
            public void rollback(TransactionStatus status) {
                lifecycleEvents.add("TX_ROLLBACK");
            }
        };

        doAnswer(inv -> {
            lifecycleEvents.add("AUDIT:" + inv.getArgument(5) + ":" + inv.getArgument(6));
            return null;
        }).when(auditService).record(any(), any(), any(), any(), any(), any(), any(), any(), any());

        attendanceService = new AttendanceService(
                eventRepository,
                registrationRepository,
                attendanceRepository,
                attemptRepository,
                attemptService,
                qrTokenService,
                auditService,
                Clock.fixed(now, ZoneOffset.UTC),
                entityManager,
                recordingTxManager
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(String role, UUID userClassId) {
        Jwt.Builder builder = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(studentId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of(role));
        if (userClassId != null) {
            builder.claim("classId", userClassId.toString());
        }
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        builder.build(), null, List.of(new SimpleGrantedAuthority("ROLE_" + role))
                )
        );
    }

    private Event publishedEvent() {
        Event event = new Event(
                eventId, UUID.randomUUID(), "Hội thảo AI", "Mô tả", "Hội trường A",
                now.plusSeconds(3600), now.plusSeconds(7200),
                now.plusSeconds(1800), now.minusSeconds(600), now.plusSeconds(7200),
                AttendanceMethod.DYNAMIC_QR, 10, 3, 50, "Workshop", 5, Set.of(classId)
        );
        event.setStatus(EventStatus.PUBLISHED);
        return event;
    }

    @Test
    @DisplayName("getMyAttendance trả về 2/3 lượt sai và canRetry=true khi chưa điểm danh (BUG-09)")
    void getMyAttendanceReturnsAttemptProgressWhenNotCheckedIn() {
        authenticateAs("STUDENT", classId);
        when(eventRepository.findPublishedByIdAndClass(eventId, classId)).thenReturn(Optional.of(publishedEvent()));
        when(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(eventId, studentId)).thenReturn(2L);
        when(attendanceRepository.findByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED"))
                .thenReturn(Optional.empty());

        MyAttendanceResponse res = attendanceService.getMyAttendance(eventId);

        assertThat(res.status()).isEqualTo("NOT_CHECKED_IN");
        assertThat(res.acceptedAt()).isNull();
        assertThat(res.attemptCount()).isEqualTo(2L);
        assertThat(res.maxAttempts()).isEqualTo(3);
        assertThat(res.remainingAttempts()).isEqualTo(1L);
        assertThat(res.canRetry()).isTrue();
    }

    @Test
    @DisplayName("getMyAttendance trả về canRetry=false khi chạm trần 3/3 lượt sai (BUG-09)")
    void getMyAttendanceReturnsLockedWhenLimitReached() {
        authenticateAs("STUDENT", classId);
        when(eventRepository.findPublishedByIdAndClass(eventId, classId)).thenReturn(Optional.of(publishedEvent()));
        when(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(eventId, studentId)).thenReturn(3L);
        when(attendanceRepository.findByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED"))
                .thenReturn(Optional.empty());

        MyAttendanceResponse res = attendanceService.getMyAttendance(eventId);

        assertThat(res.status()).isEqualTo("NOT_CHECKED_IN");
        assertThat(res.attemptCount()).isEqualTo(3L);
        assertThat(res.remainingAttempts()).isZero();
        assertThat(res.canRetry()).isFalse();
    }

    @Test
    @DisplayName("getMyAttendance trả về ACCEPTED cùng thời điểm ghi nhận sau khi điểm danh thành công (BUG-09)")
    void getMyAttendanceReturnsAcceptedWhenCheckedIn() {
        authenticateAs("STUDENT", classId);
        when(eventRepository.findPublishedByIdAndClass(eventId, classId)).thenReturn(Optional.of(publishedEvent()));
        when(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(eventId, studentId)).thenReturn(1L);
        Attendance accepted = new Attendance(UUID.randomUUID(), eventId, studentId, "DYNAMIC_QR", "ACCEPTED", now);
        when(attendanceRepository.findByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED"))
                .thenReturn(Optional.of(accepted));

        MyAttendanceResponse res = attendanceService.getMyAttendance(eventId);

        assertThat(res.status()).isEqualTo("ACCEPTED");
        assertThat(res.acceptedAt()).isEqualTo(now);
        assertThat(res.attemptCount()).isEqualTo(1L);
        assertThat(res.canRetry()).isFalse();
    }

    @Test
    @DisplayName("getMyAttendance trả 404 khi sự kiện không tồn tại hoặc không thuộc lớp sinh viên")
    void getMyAttendanceReturns404ForInaccessibleEvent() {
        authenticateAs("STUDENT", classId);
        when(eventRepository.findPublishedByIdAndClass(eventId, classId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> attendanceService.getMyAttendance(eventId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("getMyAttendance từ chối vai trò EVENT_OWNER với 403 FORBIDDEN")
    void getMyAttendanceRejectsNonStudent() {
        authenticateAs("EVENT_OWNER", null);

        assertThatThrownBy(() -> attendanceService.getMyAttendance(eventId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("checkInWithQr thành công: Audit ghi SAU KHI transaction DB đã commit (tránh cạn HikariCP pool)")
    void checkInWithQrCommitsDbTransactionBeforeCallingAudit() {
        authenticateAs("STUDENT", classId);
        Event event = publishedEvent();
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(eventId, studentId, "idem-ok"))
                .thenReturn(Optional.empty());
        when(registrationRepository.findActiveByEventAndStudent(eventId, studentId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, studentId, RegistrationStatus.REGISTERED, now, now)));
        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED")).thenReturn(false);
        when(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(eventId, studentId)).thenReturn(0L);

        UUID attemptId = UUID.randomUUID();
        when(attemptService.recordAttempt(
                eq(eventId), eq(studentId), eq("DYNAMIC_QR"), eq("idem-ok"),
                eq("ACCEPTED"), isNull(), eq(false), eq(200), anyString()
        )).thenAnswer(inv -> {
            AttendanceAttempt saved = new AttendanceAttempt(
                    attemptId, eventId, studentId, "DYNAMIC_QR", "idem-ok",
                    "ACCEPTED", null, false, (short) 200, inv.getArgument(8), now
            );
            when(attemptRepository.findById(attemptId)).thenReturn(Optional.of(saved));
            return saved;
        });

        String token = qrTokenService.issue(eventId, now, 10);
        CheckInResult res = attendanceService.checkInWithQr(eventId, "idem-ok", new CheckInRequest(token), "trace-1");

        assertThat(res.httpStatus()).isEqualTo(org.springframework.http.HttpStatus.OK);
        assertThat(lifecycleEvents).containsExactly("TX_BEGIN", "TX_COMMIT", "AUDIT:SUCCESS:null");
    }

    @Test
    @DisplayName("checkInWithQr thất bại có trừ lượt: Commit AttendanceAttempt TRƯỚC KHI ghi AuditLog REQUIRES_NEW")
    void checkInWithQrRejectionCommitsAttemptBeforeCallingAudit() {
        authenticateAs("STUDENT", classId);
        Event event = publishedEvent();
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(eventId, studentId, "idem-bad"))
                .thenReturn(Optional.empty());
        when(registrationRepository.findActiveByEventAndStudent(eventId, studentId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, studentId, RegistrationStatus.REGISTERED, now, now)));
        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED")).thenReturn(false);
        when(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(eventId, studentId)).thenReturn(0L);

        UUID attemptId = UUID.randomUUID();
        when(attemptService.recordAttempt(
                eq(eventId), eq(studentId), eq("DYNAMIC_QR"), eq("idem-bad"),
                eq("REJECTED"), eq("QR_BAD_SIGNATURE"), eq(true), eq(422), anyString()
        )).thenAnswer(inv -> {
            AttendanceAttempt saved = new AttendanceAttempt(
                    attemptId, eventId, studentId, "DYNAMIC_QR", "idem-bad",
                    "REJECTED", "QR_BAD_SIGNATURE", true, (short) 422, inv.getArgument(8), now
            );
            when(attemptRepository.findById(attemptId)).thenReturn(Optional.of(saved));
            return saved;
        });

        CheckInResult res = attendanceService.checkInWithQr(
                eventId, "idem-bad", new CheckInRequest("qr1." + eventId + ".1.bad"), "trace-2"
        );

        assertThat(res.httpStatus().value()).isEqualTo(422);
        assertThat(lifecycleEvents).containsExactly("TX_BEGIN", "TX_COMMIT", "AUDIT:REJECTED:QR_BAD_SIGNATURE");
    }
}
