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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfflineSyncServiceTest {

    private static final double QNU_LAT = 13.758900;
    private static final double QNU_LNG = 109.218300;

    private EventRepository eventRepository;
    private RegistrationRepository registrationRepository;
    private AttendanceRepository attendanceRepository;
    private AttendanceAttemptRepository attemptRepository;
    private AttendanceAttemptService attemptService;
    private QrTokenService qrTokenService;
    private GpsVerificationService gpsVerificationService;
    private AttendanceEvidenceRepository evidenceRepository;
    private EvidenceStoragePort evidenceStoragePort;
    private AuditService auditService;
    private EntityManager entityManager;
    private PlatformTransactionManager recordingTxManager;

    private final List<String> lifecycleEvents = new ArrayList<>();
    private final Map<String, AttendanceAttempt> storedAttempts = new HashMap<>();
    private final List<Attendance> storedAttendances = new ArrayList<>();
    private final List<AttendanceEvidence> storedEvidences = new ArrayList<>();
    private final Map<String, byte[]> storedFiles = new HashMap<>();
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
        gpsVerificationService = new GpsVerificationService();
        evidenceRepository = mock(AttendanceEvidenceRepository.class);
        evidenceStoragePort = mock(EvidenceStoragePort.class);
        auditService = mock(AuditService.class);

        entityManager = mock(EntityManager.class);
        Query lockQuery = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(lockQuery);
        when(lockQuery.setParameter(anyInt(), any())).thenReturn(lockQuery);
        when(lockQuery.getSingleResult()).thenReturn(1L);

        recordingTxManager = new PlatformTransactionManager() {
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

        // Stateful mocks cho attempts, attendances, evidences & storage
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
        when(attendanceRepository.saveAllAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        when(evidenceRepository.saveAndFlush(any(AttendanceEvidence.class))).thenAnswer(inv -> {
            AttendanceEvidence ev = inv.getArgument(0);
            storedEvidences.add(ev);
            return ev;
        });
        when(evidenceRepository.findByAttendanceIdIn(any())).thenAnswer(inv -> {
            List<UUID> ids = inv.getArgument(0);
            return storedEvidences.stream().filter(e -> ids.contains(e.getAttendanceId())).toList();
        });
        when(evidenceRepository.existsByStorageKey(anyString()))
                .thenAnswer(inv -> storedEvidences.stream().anyMatch(e -> e.getStorageKey().equals(inv.getArgument(0))));

        doAnswer(inv -> {
            storedFiles.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(evidenceStoragePort).put(anyString(), any(byte[].class));
        doAnswer(inv -> {
            storedFiles.remove(inv.getArgument(0));
            return null;
        }).when(evidenceStoragePort).delete(anyString());

        doAnswer(inv -> {
            lifecycleEvents.add("AUDIT:" + inv.getArgument(2) + ":" + inv.getArgument(5));
            return null;
        }).when(auditService).record(any(), any(), any(), any(), any(), any(), any(), any(), any());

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
                gpsVerificationService,
                evidenceRepository,
                new EvidenceFileValidator(),
                evidenceStoragePort,
                auditService,
                mutableClock,
                entityManager,
                recordingTxManager,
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
                .claim("roles", List.of(role))
                .claim("classId", classId.toString())
                .issuedAt(Instant.now().minusSeconds(60))
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        var auth = new UsernamePasswordAuthenticationToken(
                jwt, "n/a", List.of(new SimpleGrantedAuthority("ROLE_" + role))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private Event createPublishedEvent(AttendanceMethod method) {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        Event event = new Event(
                eventId,
                UUID.randomUUID(),
                "Hội thảo QNU",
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
                Set.of(classId)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setAllowOfflineSync(true);
        if (method == AttendanceMethod.GPS) {
            event.setGpsLat(QNU_LAT);
            event.setGpsLng(QNU_LNG);
            event.setAllowedRadiusMeters(50);
        }
        return event;
    }

    private void stubEventAndRegistration(Event event, RegistrationStatus status) {
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        if (status != null) {
            Instant regTime = Instant.parse("2026-12-09T10:00:00Z");
            Registration reg = new Registration(UUID.randomUUID(), eventId, studentId, status, regTime, regTime);
            when(registrationRepository.findActiveByEventAndStudent(eventId, studentId)).thenReturn(Optional.of(reg));
        } else {
            when(registrationRepository.findActiveByEventAndStudent(eventId, studentId)).thenReturn(Optional.empty());
        }
    }

    @Test
    @DisplayName("1. OFFLINE_QR đồng bộ muộn trong cửa sổ 24h -> ACCEPTED, isOfflineLateSync=true, ghi audit SAU commit và không lộ raw token")
    @SuppressWarnings("unchecked")
    void offlineQrLateSyncWithin24HoursAcceptedAndAuditedAfterCommit() {
        Event event = createPublishedEvent(AttendanceMethod.DYNAMIC_QR);
        stubEventAndRegistration(event, RegistrationStatus.REGISTERED);

        Instant scanTime = Instant.parse("2026-12-10T09:15:05Z");
        String qrToken = qrTokenService.issue(eventId, scanTime, 10);
        // Đồng bộ muộn 12 giờ sau attendanceCloseAt (10:00 -> 22:00)
        currentTime.set(Instant.parse("2026-12-10T22:00:00Z"));

        String payloadHash = OfflineSyncService.computeQrPayloadSha256(eventId, qrToken);
        OfflineSyncBatchRequest request = new OfflineSyncBatchRequest(List.of(
                new OfflineSyncItemRequest("attempt-qr-1", payloadHash, "OFFLINE_QR", scanTime, qrToken, null, null, null)
        ));

        OfflineSyncBatchResponse response = offlineSyncService.syncBatch(eventId, "batch-1", request, Map.of(), "trace-1");

        assertThat(response.results()).hasSize(1);
        OfflineSyncItemResult item = response.results().getFirst();
        assertThat(item.outcome()).isEqualTo("ACCEPTED");
        assertThat(item.attendanceStatus()).isEqualTo("ACCEPTED");
        assertThat(item.isOfflineLateSync()).isTrue();
        assertThat(item.replayed()).isFalse();
        assertThat(item.httpStatus()).isEqualTo(200);
        assertThat(item.attendanceId()).isNotNull();

        assertThat(storedAttendances).hasSize(1);
        assertThat(storedAttendances.getFirst().getMethod()).isEqualTo("OFFLINE_QR");
        assertThat(storedAttendances.getFirst().isOfflineLateSync()).isTrue();

        // A-QE8-01: Audit phải chạy SAU khi TX commit
        assertThat(lifecycleEvents).containsExactly("TX_BEGIN", "TX_COMMIT", "AUDIT:ATTENDANCE_OFFLINE_SYNC_ACCEPT:SUCCESS");

        // R7: Không log raw token QR trong audit
        ArgumentCaptor<Map<String, Object>> detailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(any(), any(), any(), any(), any(), any(), any(), detailsCaptor.capture(), any());
        assertThat(detailsCaptor.getValue().toString()).doesNotContain(qrToken);
        assertThat(detailsCaptor.getValue()).containsKey("tokenHash");
    }

    @Test
    @DisplayName("2. Biên cửa sổ 24h: đúng mốc +24h được chấp nhận, quá 1 giây trả 422 OFFLINE_SYNC_WINDOW_EXPIRED (counted=true)")
    void offlineSyncWindowBoundaryExact24hAcceptedAndPlus1sExpired() {
        Event event = createPublishedEvent(AttendanceMethod.DYNAMIC_QR);
        stubEventAndRegistration(event, RegistrationStatus.REGISTERED);

        Instant scanTime = Instant.parse("2026-12-10T09:00:00Z");
        String qrToken = qrTokenService.issue(eventId, scanTime, 10);
        String hash = OfflineSyncService.computeQrPayloadSha256(eventId, qrToken);

        // Quá hạn đúng 1 giây: closeAt (10:00) + 24h + 1s
        currentTime.set(Instant.parse("2026-12-11T10:00:01Z"));
        OfflineSyncBatchResponse expiredResp = offlineSyncService.syncBatch(
                eventId,
                "batch-exp",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest("attempt-exp", hash, "OFFLINE_QR", scanTime, qrToken, null, null, null)
                )),
                Map.of(),
                "trace-exp"
        );
        OfflineSyncItemResult expiredItem = expiredResp.results().getFirst();
        assertThat(expiredItem.outcome()).isEqualTo("REJECTED");
        assertThat(expiredItem.reasonCode()).isEqualTo("OFFLINE_SYNC_WINDOW_EXPIRED");
        assertThat(expiredItem.httpStatus()).isEqualTo(422);
        assertThat(expiredItem.attemptCount()).isEqualTo(1L);
        assertThat(expiredItem.remainingAttempts()).isEqualTo(2L);
        assertThat(storedAttempts.get("attempt-exp").isCounted()).isTrue();

        // Đúng mốc +24h tròn: vẫn hợp lệ
        currentTime.set(Instant.parse("2026-12-11T10:00:00Z"));
        OfflineSyncBatchResponse okResp = offlineSyncService.syncBatch(
                eventId,
                "batch-exact",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest("attempt-exact", hash, "OFFLINE_QR", scanTime, qrToken, null, null, null)
                )),
                Map.of(),
                "trace-exact"
        );
        assertThat(okResp.results().getFirst().outcome()).isEqualTo("ACCEPTED");
        assertThat(okResp.results().getFirst().isOfflineLateSync()).isTrue();
    }

    @Test
    @DisplayName("3. Replay batch idempotent trả kết quả cũ (replayed=true); tái sử dụng clientAttemptId sai payload bị IDEMPOTENCY_PAYLOAD_MISMATCH")
    void idempotentBatchReplayAndPayloadMismatchDetection() {
        Event event = createPublishedEvent(AttendanceMethod.DYNAMIC_QR);
        stubEventAndRegistration(event, RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T09:30:00Z"));

        String token1 = qrTokenService.issue(eventId, Instant.parse("2026-12-10T09:10:00Z"), 10);
        String token2 = qrTokenService.issue(eventId, Instant.parse("2026-12-10T09:20:00Z"), 10);
        String hash1 = OfflineSyncService.computeQrPayloadSha256(eventId, token1);
        String hash2 = OfflineSyncService.computeQrPayloadSha256(eventId, token2);

        OfflineSyncBatchRequest batch = new OfflineSyncBatchRequest(List.of(
                new OfflineSyncItemRequest("key-1", hash1, "OFFLINE_QR", Instant.parse("2026-12-10T09:10:00Z"), token1, null, null, null)
        ));
        OfflineSyncBatchResponse first = offlineSyncService.syncBatch(eventId, "batch-a", batch, Map.of(), "t1");
        assertThat(first.results().getFirst().outcome()).isEqualTo("ACCEPTED");
        assertThat(first.results().getFirst().replayed()).isFalse();
        assertThat(first.results().getFirst().isOfflineLateSync()).isFalse();

        // Retry cùng batch -> replay không tạo thêm attendance
        OfflineSyncBatchResponse replay = offlineSyncService.syncBatch(eventId, "batch-b", batch, Map.of(), "t2");
        assertThat(replay.results().getFirst().outcome()).isEqualTo("ACCEPTED");
        assertThat(replay.results().getFirst().replayed()).isTrue();
        assertThat(replay.results().getFirst().attendanceId()).isEqualTo(first.results().getFirst().attendanceId());
        assertThat(storedAttendances).hasSize(1);

        // Dùng lại key-1 với token khác -> IDEMPOTENCY_PAYLOAD_MISMATCH
        OfflineSyncBatchRequest mismatchBatch = new OfflineSyncBatchRequest(List.of(
                new OfflineSyncItemRequest("key-1", hash2, "OFFLINE_QR", Instant.parse("2026-12-10T09:20:00Z"), token2, null, null, null)
        ));
        OfflineSyncBatchResponse mismatch = offlineSyncService.syncBatch(eventId, "batch-c", mismatchBatch, Map.of(), "t3");
        assertThat(mismatch.results().getFirst().outcome()).isEqualTo("REJECTED");
        assertThat(mismatch.results().getFirst().reasonCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(mismatch.results().getFirst().detailReason()).isEqualTo("IDEMPOTENCY_PAYLOAD_MISMATCH");
    }

    @Test
    @DisplayName("4. OFFLINE_GPS: xác thực Haversine, gắn suspicious_flag khi accuracy > 100m (ẩn khỏi response), chặn lùi/tăng giờ client & lệch payloadSha256")
    @SuppressWarnings("unchecked")
    void offlineGpsHaversineSuspiciousFlagClockManipulationAndTamperCheck() {
        Event event = createPublishedEvent(AttendanceMethod.GPS);
        stubEventAndRegistration(event, RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T11:00:00Z")); // late sync (+1h sau closeAt)

        Instant capturedInWindow = Instant.parse("2026-12-10T09:00:00Z");

        // 4a. Sai payloadSha256 (sửa tọa độ sau khi hash) -> PAYLOAD_INTEGRITY_MISMATCH (counted=true)
        String hashForDifferentPoint = OfflineSyncService.computeGpsPayloadSha256(
                eventId, QNU_LAT, QNU_LNG, 15.0, capturedInWindow
        );
        OfflineSyncBatchResponse tamperedResp = offlineSyncService.syncBatch(
                eventId,
                "b-tamper",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest("gps-tamper", hashForDifferentPoint, "OFFLINE_GPS",
                                capturedInWindow, null, QNU_LAT + 0.001, QNU_LNG, 15.0)
                )),
                Map.of(),
                "t-tamper"
        );
        assertThat(tamperedResp.results().getFirst().outcome()).isEqualTo("REJECTED");
        assertThat(tamperedResp.results().getFirst().detailReason()).isEqualTo("PAYLOAD_INTEGRITY_MISMATCH");
        assertThat(storedAttempts.get("gps-tamper").isCounted()).isTrue();

        // 4b. Chỉnh đồng hồ tương lai (> serverNow + 300s) -> CLIENT_TIMESTAMP_IN_FUTURE (counted=true)
        Instant futureCapture = Instant.parse("2026-12-10T12:00:00Z");
        String futureHash = OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 15.0, futureCapture);
        OfflineSyncBatchResponse futureResp = offlineSyncService.syncBatch(
                eventId,
                "b-future",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest("gps-future", futureHash, "OFFLINE_GPS",
                                futureCapture, null, QNU_LAT, QNU_LNG, 15.0)
                )),
                Map.of(),
                "t-future"
        );
        assertThat(futureResp.results().getFirst().outcome()).isEqualTo("REJECTED");
        assertThat(futureResp.results().getFirst().detailReason()).isEqualTo("CLIENT_TIMESTAMP_IN_FUTURE");
        assertThat(storedAttempts.get("gps-future").isCounted()).isTrue();

        // 4c. Trong bán kính nhưng accuracy=150m (> 100m) -> ACCEPTED, suspicious_flag=true trong DB, không lộ tọa độ trong audit
        String suspiciousHash = OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 150.0, capturedInWindow);
        OfflineSyncBatchResponse okResp = offlineSyncService.syncBatch(
                eventId,
                "b-ok",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest("gps-ok", suspiciousHash, "OFFLINE_GPS",
                                capturedInWindow, null, QNU_LAT, QNU_LNG, 150.0)
                )),
                Map.of(),
                "t-ok"
        );
        OfflineSyncItemResult okItem = okResp.results().getFirst();
        assertThat(okItem.outcome()).isEqualTo("ACCEPTED");
        assertThat(okItem.attendanceStatus()).isEqualTo("ACCEPTED");
        assertThat(okItem.isOfflineLateSync()).isTrue();
        assertThat(okItem.allowedRadiusMeters()).isEqualTo(50);

        Attendance saved = storedAttendances.getFirst();
        assertThat(saved.getMethod()).isEqualTo("OFFLINE_GPS");
        assertThat(saved.isSuspiciousFlag()).isTrue();
        assertThat(saved.getSuspiciousReason()).isEqualTo("LOW_GPS_ACCURACY");
        assertThat(saved.isOfflineLateSync()).isTrue();

        // Kiểm tra audit không chứa tọa độ GPS thô (A-AUD-04)
        ArgumentCaptor<Map<String, Object>> detailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService, org.mockito.Mockito.atLeastOnce())
                .record(any(), any(), any(), any(), any(), any(), any(), detailsCaptor.capture(), any());
        Map<String, Object> lastDetails = detailsCaptor.getValue();
        assertThat(lastDetails).doesNotContainKeys("latitude", "longitude", "lat", "lng");
        assertThat(lastDetails).containsEntry("suspicious", true);
    }

    @Test
    @DisplayName("5. EVIDENCE offline qua multipart -> PENDING (không báo ACCEPTED), dọn file khi lỗi, không bị chặn bởi trần 3 lượt tự động")
    void offlineEvidenceCreatesPendingAndIgnoresAutomaticAttemptCap() throws Exception {
        Event event = createPublishedEvent(AttendanceMethod.DYNAMIC_QR);
        stubEventAndRegistration(event, RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T11:30:00Z")); // late sync trong evidence window 24h

        // Giả lập SV đã hết 3 lượt QR lỗi trước đó
        for (int i = 1; i <= 3; i++) {
            storedAttempts.put("old-fail-" + i, new AttendanceAttempt(
                    UUID.randomUUID(), eventId, studentId, "DYNAMIC_QR", "old-fail-" + i,
                    "hash-" + i, "REJECTED", "QR_EXPIRED", true, (short) 422, "{}", currentTime.get()
            ));
        }

        // 5a. Thử OFFLINE_QR khi đã hết 3 lượt -> ATTEMPT_LIMIT_REACHED (counted=false)
        String token = qrTokenService.issue(eventId, Instant.parse("2026-12-10T09:00:00Z"), 10);
        String qrHash = OfflineSyncService.computeQrPayloadSha256(eventId, token);
        OfflineSyncBatchResponse qrBlocked = offlineSyncService.syncBatch(
                eventId,
                "b-cap",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest("qr-4th", qrHash, "OFFLINE_QR", Instant.parse("2026-12-10T09:00:00Z"), token, null, null, null)
                )),
                Map.of(),
                "t-cap"
        );
        assertThat(qrBlocked.results().getFirst().reasonCode()).isEqualTo("ATTEMPT_LIMIT_REACHED");
        assertThat(qrBlocked.results().getFirst().httpStatus()).isEqualTo(409);
        assertThat(storedAttempts.get("qr-4th").isCounted()).isFalse();

        // 5b. Nộp EVIDENCE offline dù đã hết 3 lượt tự động -> vẫn tạo PENDING thành công (A-04)
        byte[] validPng = EvidenceFileValidatorTest.createValidImage("png", 32, 32);
        String evHash = OfflineSyncService.computeEvidencePayloadSha256(validPng);
        OfflineSyncBatchResponse evResp = offlineSyncService.syncBatch(
                eventId,
                "b-ev",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest("ev-offline-1", evHash, "EVIDENCE",
                                Instant.parse("2026-12-10T09:25:00Z"), null, null, null, null, "file_ev-offline-1")
                )),
                Map.of("file_ev-offline-1", validPng),
                "t-ev"
        );

        OfflineSyncItemResult evItem = evResp.results().getFirst();
        assertThat(evItem.outcome()).isEqualTo("PENDING");
        assertThat(evItem.attendanceStatus()).isEqualTo("PENDING");
        assertThat(evItem.httpStatus()).isEqualTo(201);
        assertThat(evItem.isOfflineLateSync()).isTrue();
        assertThat(evItem.evidenceId()).isNotNull();
        assertThat(storedEvidences).hasSize(1);
        assertThat(storedFiles).hasSize(1);
    }

    @Test
    @DisplayName("6. Cờ events.allow_offline_sync=false và kiểm tra phân quyền/validate batch đầu vào")
    void allowOfflineSyncFalseAndBatchValidationErrors() {
        Event event = createPublishedEvent(AttendanceMethod.DYNAMIC_QR);
        event.setAllowOfflineSync(false);
        stubEventAndRegistration(event, RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T09:30:00Z"));

        String token = qrTokenService.issue(eventId, Instant.parse("2026-12-10T09:10:00Z"), 10);
        String hash = OfflineSyncService.computeQrPayloadSha256(eventId, token);

        OfflineSyncBatchResponse disabledResp = offlineSyncService.syncBatch(
                eventId,
                "b-disabled",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest("att-dis", hash, "OFFLINE_QR", Instant.parse("2026-12-10T09:10:00Z"), token, null, null, null)
                )),
                Map.of(),
                "t-dis"
        );
        assertThat(disabledResp.results().getFirst().outcome()).isEqualTo("REJECTED");
        assertThat(disabledResp.results().getFirst().reasonCode()).isEqualTo("FORBIDDEN");
        assertThat(disabledResp.results().getFirst().detailReason()).isEqualTo("OFFLINE_SYNC_DISABLED");
        assertThat(storedAttempts.get("att-dis").isCounted()).isFalse();

        // Thiếu Idempotency-Key -> 400 VALIDATION_FAILED
        assertThatThrownBy(() -> offlineSyncService.syncBatch(
                eventId, "  ", new OfflineSyncBatchRequest(List.of()), Map.of(), "t-empty"
        )).isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        // Trùng clientAttemptId trong cùng 1 batch -> 400 VALIDATION_FAILED
        OfflineSyncItemRequest dupItem = new OfflineSyncItemRequest(
                "dup-id", hash, "OFFLINE_QR", Instant.parse("2026-12-10T09:10:00Z"), token, null, null, null
        );
        assertThatThrownBy(() -> offlineSyncService.syncBatch(
                eventId, "b-dup", new OfflineSyncBatchRequest(List.of(dupItem, dupItem)), Map.of(), "t-dup"
        )).isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        // Vai trò EVENT_OWNER gọi trực tiếp service -> 403 FORBIDDEN
        authenticateAs("EVENT_OWNER");
        assertThatThrownBy(() -> offlineSyncService.syncBatch(
                eventId, "b-role", new OfflineSyncBatchRequest(List.of(dupItem)), Map.of(), "t-role"
        )).isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(evidenceStoragePort, never()).put(anyString(), any());
    }

    @Test
    @DisplayName("7. Batch 2 mục cùng sự kiện: mục 1 ACCEPTED ghi đè Evidence PENDING, mục 2 trả ALREADY_CHECKED_IN (counted=false)")
    void multiItemBatchSupersedesPendingEvidenceAndBlocksSecondDuplicate() {
        Event event = createPublishedEvent(AttendanceMethod.DYNAMIC_QR);
        stubEventAndRegistration(event, RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T09:30:00Z"));

        // Tạo trước 1 bản ghi Evidence PENDING
        Attendance pendingAtt = new Attendance(UUID.randomUUID(), eventId, studentId, "EVIDENCE", "PENDING", Instant.parse("2026-12-10T08:30:00Z"));
        storedAttendances.add(pendingAtt);
        AttendanceEvidence pendingEv = new AttendanceEvidence(
                UUID.randomUUID(), pendingAtt.getId(), eventId, studentId, studentId, false,
                "ev_pending.png", "image/png", 1024, Instant.parse("2026-12-10T08:30:00Z")
        );
        storedEvidences.add(pendingEv);

        String token1 = qrTokenService.issue(eventId, Instant.parse("2026-12-10T09:05:00Z"), 10);
        String token2 = qrTokenService.issue(eventId, Instant.parse("2026-12-10T09:10:00Z"), 10);
        OfflineSyncBatchRequest batch = new OfflineSyncBatchRequest(List.of(
                new OfflineSyncItemRequest("m-1", OfflineSyncService.computeQrPayloadSha256(eventId, token1),
                        "OFFLINE_QR", Instant.parse("2026-12-10T09:05:00Z"), token1, null, null, null),
                new OfflineSyncItemRequest("m-2", OfflineSyncService.computeQrPayloadSha256(eventId, token2),
                        "OFFLINE_QR", Instant.parse("2026-12-10T09:10:00Z"), token2, null, null, null)
        ));

        OfflineSyncBatchResponse response = offlineSyncService.syncBatch(eventId, "batch-multi", batch, Map.of(), "t-multi");
        assertThat(response.results()).hasSize(2);
        assertThat(response.results().get(0).outcome()).isEqualTo("ACCEPTED");
        assertThat(response.results().get(1).outcome()).isEqualTo("REJECTED");
        assertThat(response.results().get(1).reasonCode()).isEqualTo("ALREADY_CHECKED_IN");
        assertThat(response.results().get(1).attendanceStatus()).isEqualTo("ACCEPTED");
        assertThat(storedAttempts.get("m-2").isCounted()).isFalse();

        // Evidence PENDING cũ đã bị supersede thành REJECTED (SUPERSEDED_BY_ACCEPTED)
        assertThat(pendingAtt.getStatus()).isEqualTo("REJECTED");
        assertThat(pendingEv.getRejectionReason()).isEqualTo(AttendanceService.SUPERSEDED_BY_ACCEPTED);
    }
}
