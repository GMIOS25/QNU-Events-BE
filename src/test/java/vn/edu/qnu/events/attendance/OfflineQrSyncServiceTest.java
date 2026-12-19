package vn.edu.qnu.events.attendance;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import vn.edu.qnu.events.evidence.AttendanceEvidenceRepository;
import vn.edu.qnu.events.evidence.EvidenceFileValidator;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Bộ kiểm thử đơn vị chuyên sâu cho luồng đồng bộ Dynamic QR ngoại tuyến (QE-76 / QE-197):
 * xác thực HMAC + epoch đã ký, chống lùi đồng hồ client, cấm Offline Prefetch, dùng chung trần 3 lượt
 * với kênh online, idempotency chống trùng lặp và khử nhạy cảm audit log (R7 / R9).
 */
class OfflineQrSyncServiceTest {

    private EventRepository eventRepository;
    private RegistrationRepository registrationRepository;
    private AttendanceRepository attendanceRepository;
    private AttendanceAttemptRepository attemptRepository;
    private AttendanceAttemptService attemptService;
    private QrTokenService qrTokenService;
    private AuditService auditService;

    private final Map<String, AttendanceAttempt> storedAttempts = new HashMap<>();
    private final List<Attendance> storedAttendances = new ArrayList<>();
    private final AtomicReference<Instant> currentTime = new AtomicReference<>(Instant.parse("2026-12-10T10:30:00Z"));

    private final UUID eventId = UUID.randomUUID();
    private final UUID studentId = UUID.randomUUID();
    private final UUID classId = UUID.randomUUID();

    private OfflineSyncService offlineSyncService;

    @BeforeEach
    void setUp() {
        eventRepository = mock(EventRepository.class);
        registrationRepository = mock(RegistrationRepository.class);
        attendanceRepository = mock(AttendanceRepository.class);
        attemptRepository = mock(AttendanceAttemptRepository.class);
        attemptService = mock(AttendanceAttemptService.class);
        qrTokenService = new QrTokenService("test-secret-key-at-least-32-chars-long-1234567890!");
        auditService = mock(AuditService.class);

        EntityManager entityManager = mock(EntityManager.class);
        Query lockQuery = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(lockQuery);
        when(lockQuery.setParameter(anyInt(), any())).thenReturn(lockQuery);
        when(lockQuery.getSingleResult()).thenReturn(1L);

        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {}

            @Override
            public void rollback(TransactionStatus status) {}
        };

        when(attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(any(), any(), anyString()))
                .thenAnswer(inv -> Optional.ofNullable(storedAttempts.get(inv.getArgument(2))));
        when(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(any(), any()))
                .thenAnswer(inv -> storedAttempts.values().stream()
                        .filter(a -> a.getEventId().equals(inv.getArgument(0))
                                && a.getStudentId().equals(inv.getArgument(1))
                                && a.isCounted())
                        .count());
        when(attemptService.recordAttempt(
                any(), any(), anyString(), anyString(), any(), anyString(), any(), anyBoolean(), anyInt(), anyString()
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
                    currentTime.get()
            );
            storedAttempts.put(attempt.getIdempotencyKey(), attempt);
            return attempt;
        });

        when(attendanceRepository.existsByEventIdAndStudentIdAndStatus(any(), any(), anyString()))
                .thenAnswer(inv -> storedAttendances.stream().anyMatch(a ->
                        a.getEventId().equals(inv.getArgument(0))
                                && a.getStudentId().equals(inv.getArgument(1))
                                && a.getStatus().equals(inv.getArgument(2))));
        when(attendanceRepository.findAllByEventIdAndStudentIdAndStatus(any(), any(), anyString()))
                .thenAnswer(inv -> storedAttendances.stream().filter(a ->
                        a.getEventId().equals(inv.getArgument(0))
                                && a.getStudentId().equals(inv.getArgument(1))
                                && a.getStatus().equals(inv.getArgument(2))).toList());
        when(attendanceRepository.saveAndFlush(any(Attendance.class))).thenAnswer(inv -> {
            Attendance att = inv.getArgument(0);
            storedAttendances.removeIf(existing -> existing.getId().equals(att.getId()));
            storedAttendances.add(att);
            return att;
        });

        Clock mutableClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentTime.get();
            }
        };

        offlineSyncService = new OfflineSyncService(
                eventRepository,
                registrationRepository,
                attendanceRepository,
                attemptRepository,
                attemptService,
                qrTokenService,
                new GpsVerificationService(),
                mock(AttendanceEvidenceRepository.class),
                new EvidenceFileValidator(),
                mock(EvidenceStoragePort.class),
                auditService,
                mutableClock,
                entityManager,
                txManager,
                24L,
                20,
                300L
        );

        authenticateAs("STUDENT");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(String role) {
        Jwt jwt = Jwt.withTokenValue("mock-jwt")
                .header("alg", "HS256")
                .subject(studentId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("loginId", "sv001")
                .claim("role", role)
                .claim("roles", List.of(role))
                .build();
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                jwt,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private Event createQrEvent(Instant openAt, Instant closeAt, boolean allowOfflineSync) {
        Event event = new Event(
                eventId,
                UUID.randomUUID(),
                "Hội thảo QR Offline QE-76",
                "Mô tả",
                "Hội trường A",
                openAt,
                closeAt.plus(1, ChronoUnit.HOURS),
                openAt.minus(1, ChronoUnit.HOURS),
                openAt,
                closeAt,
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                100,
                "WORKSHOP",
                5,
                Set.of(classId)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setAllowOfflineSync(allowOfflineSync);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        return event;
    }

    private void stubRegistration(RegistrationStatus status) {
        Instant now = Instant.parse("2026-12-09T12:00:00Z");
        when(registrationRepository.findActiveByEventAndStudent(eventId, studentId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, studentId, status, now, now)));
    }

    @Test
    @DisplayName("1. Chỉnh/lùi đồng hồ thiết bị không hợp thức hóa token trước giờ mở, tương lai (Prefetch) hay quá hạn 24h; token HMAC hợp lệ vẫn được nhận dù đồng hồ client lệch (R9)")
    void clientClockTamperingNeverOverridesSignedEpochOrServer24hWindow() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createQrEvent(openAt, closeAt, true);
        stubRegistration(RegistrationStatus.REGISTERED);

        Instant forgedInWindowCapturedAt = Instant.parse("2026-12-10T08:30:00Z");
        currentTime.set(Instant.parse("2026-12-10T09:00:00Z"));

        // (a) Token ngay trước giờ mở (07:59:59, grace tràn sang 08:00:03) với capturedAt giả trong khung -> QR_EXPIRED (counted)
        String preOpenToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T07:59:59Z"), 10);
        // (b) Token tương lai (epoch 09:05:00 > serverNow 09:00:00) mô phỏng Prefetch, dù client lùi capturedAt -> QR_FROM_FUTURE (counted)
        String futurePrefetchToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T09:05:00Z"), 10);

        OfflineSyncBatchResponse firstBatch = offlineSyncService.syncBatch(
                eventId,
                "qe76-clock-1",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest(
                                "qe76-pre-open",
                                OfflineSyncService.computeQrPayloadSha256(eventId, preOpenToken),
                                "OFFLINE_QR",
                                forgedInWindowCapturedAt,
                                preOpenToken,
                                null, null, null, null
                        ),
                        new OfflineSyncItemRequest(
                                "qe76-future-prefetch",
                                OfflineSyncService.computeQrPayloadSha256(eventId, futurePrefetchToken),
                                "OFFLINE_QR",
                                forgedInWindowCapturedAt,
                                futurePrefetchToken,
                                null, null, null, null
                        )
                )),
                Map.of(),
                "trace-qe76-1"
        );

        assertThat(firstBatch.results().get(0).outcome()).isEqualTo("REJECTED");
        assertThat(firstBatch.results().get(0).reasonCode()).isEqualTo("QR_EXPIRED");
        assertThat(firstBatch.results().get(0).httpStatus()).isEqualTo(422);
        assertThat(firstBatch.results().get(0).attemptCount()).isEqualTo(1L);

        assertThat(firstBatch.results().get(1).outcome()).isEqualTo("REJECTED");
        assertThat(firstBatch.results().get(1).reasonCode()).isEqualTo("QR_FROM_FUTURE");
        assertThat(firstBatch.results().get(1).httpStatus()).isEqualTo(422);
        assertThat(firstBatch.results().get(1).attemptCount()).isEqualTo(2L);

        // (c) Quá cửa sổ 24h (closeAt + 24h + 1s) dù client lùi capturedAt vào trong khung -> 422 OFFLINE_SYNC_WINDOW_EXPIRED
        currentTime.set(closeAt.plus(24, ChronoUnit.HOURS).plusSeconds(1));
        String validToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T08:45:00Z"), 10);
        OfflineSyncBatchResponse expiredResp = offlineSyncService.syncBatch(
                eventId,
                "qe76-clock-24h-over",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "qe76-past-24h",
                        OfflineSyncService.computeQrPayloadSha256(eventId, validToken),
                        "OFFLINE_QR",
                        forgedInWindowCapturedAt,
                        validToken,
                        null, null, null, null
                ))),
                Map.of(),
                "trace-qe76-2"
        );
        assertThat(expiredResp.results().getFirst().outcome()).isEqualTo("REJECTED");
        assertThat(expiredResp.results().getFirst().reasonCode()).isEqualTo("OFFLINE_SYNC_WINDOW_EXPIRED");
        assertThat(expiredResp.results().getFirst().httpStatus()).isEqualTo(422);
        assertThat(expiredResp.results().getFirst().syncDeadlineAt()).isEqualTo(closeAt.plus(24, ChronoUnit.HOURS));
        assertThat(expiredResp.results().getFirst().remainingAttempts()).isEqualTo(0L);
        assertThat(expiredResp.results().getFirst().canRetry()).isFalse();

        // (d) Kiểm chứng riêng trường hợp đồng hồ client bị lùi 2 ngày nhưng token HMAC hợp lệ và serverNow trong hạn 24h (kèm khoảng trắng 2 đầu) -> ACCEPTED
        storedAttempts.clear();
        currentTime.set(closeAt.plus(6, ChronoUnit.HOURS));
        String tokenWithSpaces = "  " + validToken + "  ";
        OfflineSyncBatchResponse validResp = offlineSyncService.syncBatch(
                eventId,
                "qe76-drifted-client-clock-valid-hmac",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "qe76-valid-drifted",
                        OfflineSyncService.computeQrPayloadSha256(eventId, tokenWithSpaces),
                        "OFFLINE_QR",
                        openAt.minus(48, ChronoUnit.HOURS),
                        tokenWithSpaces,
                        null, null, null, null
                ))),
                Map.of(),
                "trace-qe76-3"
        );

        OfflineSyncItemResult accepted = validResp.results().getFirst();
        assertThat(accepted.outcome()).isEqualTo("ACCEPTED");
        assertThat(accepted.attendanceStatus()).isEqualTo("ACCEPTED");
        assertThat(accepted.isOfflineLateSync()).isTrue();
        assertThat(storedAttendances).hasSize(1);
        assertThat(storedAttendances.getFirst().getMethod()).isEqualTo("OFFLINE_QR");
        assertThat(storedAttendances.getFirst().isOfflineLateSync()).isTrue();
    }

    @Test
    @DisplayName("2. Từ chối token sửa chữ ký, lệch payloadSha256, sai sự kiện, sai định dạng và khử nhạy cảm audit log (R7)")
    void rejectsTamperedWrongEventMalformedAndSanitizesAuditLog() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createQrEvent(openAt, closeAt, true);
        stubRegistration(RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T09:15:00Z"));

        String realToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T08:15:00Z"), 10);
        String tamperedSig = realToken.substring(0, realToken.length() - 2) + "xx";
        String wrongEventToken = qrTokenService.issue(UUID.randomUUID(), Instant.parse("2026-12-10T08:15:00Z"), 10);

        // (a) Chữ ký bị sửa dù client tính lại payloadSha256 khớp -> QR_BAD_SIGNATURE (lượt 1)
        // (b) Sửa nội dung token nhưng không cập nhật payloadSha256 -> VALIDATION_FAILED / PAYLOAD_INTEGRITY_MISMATCH (lượt 2)
        // (c) Token ký hợp lệ nhưng thuộc sự kiện khác -> QR_WRONG_EVENT (lượt 3 -> hết lượt)
        OfflineSyncBatchResponse resp = offlineSyncService.syncBatch(
                eventId,
                "qe76-tamper-batch",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest(
                                "tamper-sig",
                                OfflineSyncService.computeQrPayloadSha256(eventId, tamperedSig),
                                "OFFLINE_QR",
                                Instant.parse("2026-12-10T08:15:00Z"),
                                tamperedSig,
                                null, null, null, null
                        ),
                        new OfflineSyncItemRequest(
                                "tamper-hash",
                                OfflineSyncService.computeQrPayloadSha256(eventId, realToken),
                                "OFFLINE_QR",
                                Instant.parse("2026-12-10T08:15:00Z"),
                                tamperedSig,
                                null, null, null, null
                        ),
                        new OfflineSyncItemRequest(
                                "wrong-event",
                                OfflineSyncService.computeQrPayloadSha256(eventId, wrongEventToken),
                                "OFFLINE_QR",
                                Instant.parse("2026-12-10T08:15:00Z"),
                                wrongEventToken,
                                null, null, null, null
                        )
                )),
                Map.of(),
                "trace-qe76-tamper"
        );

        assertThat(resp.results()).hasSize(3);
        assertThat(resp.results().get(0).reasonCode()).isEqualTo("QR_BAD_SIGNATURE");
        assertThat(resp.results().get(0).httpStatus()).isEqualTo(422);
        assertThat(resp.results().get(0).remainingAttempts()).isEqualTo(2L);

        assertThat(resp.results().get(1).reasonCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(resp.results().get(1).detailReason()).isEqualTo("PAYLOAD_INTEGRITY_MISMATCH");
        assertThat(resp.results().get(1).httpStatus()).isEqualTo(400);
        assertThat(resp.results().get(1).remainingAttempts()).isEqualTo(1L);

        assertThat(resp.results().get(2).reasonCode()).isEqualTo("QR_WRONG_EVENT");
        assertThat(resp.results().get(2).httpStatus()).isEqualTo(422);
        assertThat(resp.results().get(2).remainingAttempts()).isEqualTo(0L);
        assertThat(resp.results().get(2).canRetry()).isFalse();

        // Kiểm tra audit không rò rỉ chuỗi QR thô (R7)
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> detailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService, atLeastOnce()).record(
                any(), any(), any(), any(), any(), any(), any(), detailsCaptor.capture(), any()
        );
        for (Map<String, Object> auditDetails : detailsCaptor.getAllValues()) {
            String serialized = auditDetails.toString();
            assertThat(serialized).doesNotContain(tamperedSig);
            assertThat(serialized).doesNotContain(wrongEventToken);
            assertThat(serialized).doesNotContain(realToken);
        }
    }

    @Test
    @DisplayName("3. Dùng chung ngân sách 3 lượt thử giữa DYNAMIC_QR online và OFFLINE_QR; mục thứ 4 bị chặn 409 ATTEMPT_LIMIT_REACHED (counted=false)")
    void sharesThreeAttemptQuotaAcrossOnlineAndOfflineQrAndBlocksFourthEvenIfValid() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createQrEvent(openAt, closeAt, true);
        stubRegistration(RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T09:10:00Z"));

        // Giả lập 2 lần thử thất bại trước đó từ kênh online DYNAMIC_QR
        storedAttempts.put("online-fail-1", new AttendanceAttempt(
                UUID.randomUUID(), eventId, studentId, "DYNAMIC_QR", "online-fail-1", "h1",
                "REJECTED", "QR_EXPIRED", true, (short) 422, "{}", Instant.parse("2026-12-10T08:10:00Z")
        ));
        storedAttempts.put("online-fail-2", new AttendanceAttempt(
                UUID.randomUUID(), eventId, studentId, "DYNAMIC_QR", "online-fail-2", "h2",
                "REJECTED", "QR_BAD_SIGNATURE", true, (short) 422, "{}", Instant.parse("2026-12-10T08:12:00Z")
        ));

        String malformed = "not-a-valid-qr";
        String validToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T08:20:00Z"), 10);

        OfflineSyncBatchResponse resp = offlineSyncService.syncBatch(
                eventId,
                "qe76-shared-quota",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest(
                                "offline-fail-3",
                                OfflineSyncService.computeQrPayloadSha256(eventId, malformed),
                                "OFFLINE_QR",
                                Instant.parse("2026-12-10T08:15:00Z"),
                                malformed,
                                null, null, null, null
                        ),
                        new OfflineSyncItemRequest(
                                "offline-valid-4",
                                OfflineSyncService.computeQrPayloadSha256(eventId, validToken),
                                "OFFLINE_QR",
                                Instant.parse("2026-12-10T08:20:00Z"),
                                validToken,
                                null, null, null, null
                        )
                )),
                Map.of(),
                "trace-qe76-quota"
        );

        assertThat(resp.results().get(0).reasonCode()).isEqualTo("QR_MALFORMED");
        assertThat(resp.results().get(0).httpStatus()).isEqualTo(422);
        assertThat(resp.results().get(0).attemptCount()).isEqualTo(3L);
        assertThat(resp.results().get(0).remainingAttempts()).isEqualTo(0L);
        assertThat(resp.results().get(0).canRetry()).isFalse();

        assertThat(resp.results().get(1).outcome()).isEqualTo("REJECTED");
        assertThat(resp.results().get(1).reasonCode()).isEqualTo("ATTEMPT_LIMIT_REACHED");
        assertThat(resp.results().get(1).httpStatus()).isEqualTo(409);
        assertThat(resp.results().get(1).attemptCount()).isEqualTo(3L);
        assertThat(resp.results().get(1).canRetry()).isFalse();

        assertThat(storedAttendances).isEmpty();
        assertThat(storedAttempts.get("offline-valid-4").isCounted()).isFalse();
    }

    @Test
    @DisplayName("4. Batch chứa 2 mục OFFLINE_QR hợp lệ khác key chỉ tạo đúng 1 attendance; replay cùng key trả replayed=true; đổi payload cùng key bị chặn")
    void duplicateQrItemsInSameBatchAndReplayNeverCreateDuplicateAttendance() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createQrEvent(openAt, closeAt, true);
        stubRegistration(RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T09:00:00Z"));

        String token1 = qrTokenService.issue(eventId, Instant.parse("2026-12-10T08:10:00Z"), 10);
        String token2 = qrTokenService.issue(eventId, Instant.parse("2026-12-10T08:11:00Z"), 10);

        OfflineSyncBatchResponse first = offlineSyncService.syncBatch(
                eventId,
                "qe76-dup-batch",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest(
                                "dup-key-1",
                                OfflineSyncService.computeQrPayloadSha256(eventId, token1),
                                "OFFLINE_QR",
                                Instant.parse("2026-12-10T08:10:00Z"),
                                token1,
                                null, null, null, null
                        ),
                        new OfflineSyncItemRequest(
                                "dup-key-2",
                                OfflineSyncService.computeQrPayloadSha256(eventId, token2),
                                "OFFLINE_QR",
                                Instant.parse("2026-12-10T08:11:00Z"),
                                token2,
                                null, null, null, null
                        )
                )),
                Map.of(),
                "trace-qe76-dup"
        );

        assertThat(first.results().get(0).outcome()).isEqualTo("ACCEPTED");
        assertThat(first.results().get(0).isOfflineLateSync()).isFalse();
        assertThat(first.results().get(1).outcome()).isEqualTo("REJECTED");
        assertThat(first.results().get(1).reasonCode()).isEqualTo("ALREADY_CHECKED_IN");
        assertThat(first.results().get(1).attendanceStatus()).isEqualTo("ACCEPTED");
        assertThat(storedAttendances).hasSize(1);

        // Replay dup-key-1 nguyên trạng -> replayed = true
        OfflineSyncBatchResponse replay = offlineSyncService.syncBatch(
                eventId,
                "qe76-dup-replay",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "dup-key-1",
                        OfflineSyncService.computeQrPayloadSha256(eventId, token1),
                        "OFFLINE_QR",
                        Instant.parse("2026-12-10T08:10:00Z"),
                        token1,
                        null, null, null, null
                ))),
                Map.of(),
                "trace-qe76-replay"
        );
        assertThat(replay.results().getFirst().replayed()).isTrue();
        assertThat(replay.results().getFirst().attendanceId()).isEqualTo(first.results().get(0).attendanceId());
        assertThat(storedAttendances).hasSize(1);

        // Tái sử dụng dup-key-1 với token2 -> IDEMPOTENCY_PAYLOAD_MISMATCH
        OfflineSyncBatchResponse mismatch = offlineSyncService.syncBatch(
                eventId,
                "qe76-dup-mismatch",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "dup-key-1",
                        OfflineSyncService.computeQrPayloadSha256(eventId, token2),
                        "OFFLINE_QR",
                        Instant.parse("2026-12-10T08:11:00Z"),
                        token2,
                        null, null, null, null
                ))),
                Map.of(),
                "trace-qe76-mismatch"
        );
        assertThat(mismatch.results().getFirst().outcome()).isEqualTo("REJECTED");
        assertThat(mismatch.results().getFirst().reasonCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(mismatch.results().getFirst().detailReason()).isEqualTo("IDEMPOTENCY_PAYLOAD_MISMATCH");
    }

    @Test
    @DisplayName("5. Chặn đăng ký WAITING_LIST, tắt allow_offline_sync và vai trò ngoài STUDENT (phân quyền phủ định)")
    void enforcesRegistrationOfflineFlagAndStudentRoleOnly() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createQrEvent(openAt, closeAt, true);
        stubRegistration(RegistrationStatus.WAITING_LIST);
        currentTime.set(Instant.parse("2026-12-10T09:00:00Z"));

        String validToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T08:30:00Z"), 10);
        OfflineSyncItemRequest item = new OfflineSyncItemRequest(
                "waitlist-qr",
                OfflineSyncService.computeQrPayloadSha256(eventId, validToken),
                "OFFLINE_QR",
                Instant.parse("2026-12-10T08:30:00Z"),
                validToken,
                null, null, null, null
        );

        OfflineSyncBatchResponse waitlistResp = offlineSyncService.syncBatch(
                eventId, "qe76-waitlist", new OfflineSyncBatchRequest(List.of(item)), Map.of(), "trace-wait"
        );
        assertThat(waitlistResp.results().getFirst().reasonCode()).isEqualTo("NOT_REGISTERED");
        assertThat(waitlistResp.results().getFirst().httpStatus()).isEqualTo(403);
        assertThat(storedAttempts.get("waitlist-qr").isCounted()).isFalse();

        // Tắt allow_offline_sync -> 403 FORBIDDEN (OFFLINE_SYNC_DISABLED), không trừ lượt
        createQrEvent(openAt, closeAt, false);
        stubRegistration(RegistrationStatus.REGISTERED);
        OfflineSyncBatchResponse disabledResp = offlineSyncService.syncBatch(
                eventId,
                "qe76-disabled",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "disabled-qr",
                        OfflineSyncService.computeQrPayloadSha256(eventId, validToken),
                        "OFFLINE_QR",
                        Instant.parse("2026-12-10T08:30:00Z"),
                        validToken,
                        null, null, null, null
                ))),
                Map.of(),
                "trace-disabled"
        );
        assertThat(disabledResp.results().getFirst().reasonCode()).isEqualTo("FORBIDDEN");
        assertThat(disabledResp.results().getFirst().detailReason()).isEqualTo("OFFLINE_SYNC_DISABLED");
        assertThat(storedAttempts.get("disabled-qr").isCounted()).isFalse();

        // Các vai trò không phải STUDENT đều bị 403 FORBIDDEN
        for (String role : List.of("CLASS_REPRESENTATIVE", "EVENT_OWNER", "CVHT", "SYSTEM_ADMIN")) {
            authenticateAs(role);
            assertThatThrownBy(() -> offlineSyncService.syncBatch(
                    eventId, "qe76-role-" + role, new OfflineSyncBatchRequest(List.of(item)), Map.of(), "trace-role"
            ))
                    .isInstanceOf(ApiException.class)
                    .extracting(ex -> ((ApiException) ex).getErrorCode())
                    .isEqualTo(ErrorCode.FORBIDDEN);
        }
    }
}
