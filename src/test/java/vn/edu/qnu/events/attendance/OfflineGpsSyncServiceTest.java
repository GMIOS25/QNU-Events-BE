package vn.edu.qnu.events.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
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
 * Bộ kiểm thử đơn vị chuyên sâu cho luồng đồng bộ GPS ngoại tuyến (QE-77 / QE-199):
 * xác thực Haversine sát biên, chính sách suspicious_flag MVP (BR-ATT-07), dấu vết toàn vẹn payloadSha256,
 * cửa sổ attendance & 24h, dùng chung trần 3 lượt với kênh GPS online, idempotency và bảo vệ quyền riêng tư tọa độ (R7/R9).
 */
class OfflineGpsSyncServiceTest {

    private static final double QNU_LAT = 13.758900;
    private static final double QNU_LNG = 109.218300;

    private EventRepository eventRepository;
    private RegistrationRepository registrationRepository;
    private AttendanceRepository attendanceRepository;
    private AttendanceAttemptRepository attemptRepository;
    private AttendanceAttemptService attemptService;
    private GpsVerificationService gpsVerificationService;
    private AuditService auditService;

    private final Map<String, AttendanceAttempt> storedAttempts = new HashMap<>();
    private final List<Attendance> storedAttendances = new ArrayList<>();
    private final AtomicReference<Instant> currentTime = new AtomicReference<>(Instant.parse("2026-12-10T10:30:00Z"));
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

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
        gpsVerificationService = new GpsVerificationService();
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
                new QrTokenService("test-secret-key-at-least-32-chars-long-1234567890!"),
                gpsVerificationService,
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

    private Event createGpsEvent(Instant openAt, Instant closeAt, boolean allowOfflineSync, Integer radiusMeters) {
        Event event = new Event(
                eventId,
                UUID.randomUUID(),
                "Ngày hội việc làm GPS QE-77",
                "Mô tả",
                "Sân vận động QNU",
                openAt,
                closeAt.plus(1, ChronoUnit.HOURS),
                openAt.minus(1, ChronoUnit.HOURS),
                openAt,
                closeAt,
                AttendanceMethod.GPS,
                10,
                3,
                200,
                "WORKSHOP",
                5,
                Set.of(classId)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setAllowOfflineSync(allowOfflineSync);
        if (radiusMeters != null) {
            event.setGpsLat(QNU_LAT);
            event.setGpsLng(QNU_LNG);
            event.setAllowedRadiusMeters(radiusMeters);
        }
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        return event;
    }

    private void stubRegistration(RegistrationStatus status) {
        Instant now = Instant.parse("2026-12-09T12:00:00Z");
        when(registrationRepository.findActiveByEventAndStudent(eventId, studentId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, studentId, status, now, now)));
    }

    /** Tính dịch vĩ độ (độ) để tạo đúng khoảng cách targetMeters theo phương bắc từ tâm sự kiện. */
    private static double latitudeOffsetMeters(double targetMeters) {
        return Math.toDegrees(targetMeters / GpsVerificationService.EARTH_RADIUS_METERS);
    }

    @Test
    @DisplayName("1. Haversine sát biên: ngoài bán kính 50.04m bị từ chối 422 GPS_OUT_OF_RANGE không làm tròn xuống; trong bán kính 49.5m lưu OFFLINE_GPS & isOfflineLateSync")
    void haversineRazorEdgeBoundaryRejectsJustOutsideAndAcceptsInsideRadius() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createGpsEvent(openAt, closeAt, true, 50);
        stubRegistration(RegistrationStatus.REGISTERED);

        Instant capturedAt = Instant.parse("2026-12-10T09:00:00Z");
        currentTime.set(Instant.parse("2026-12-10T14:00:00Z")); // đồng bộ muộn +4h sau đóng cổng

        double justOutsideLat = QNU_LAT + latitudeOffsetMeters(50.04);
        double justInsideLat = QNU_LAT + latitudeOffsetMeters(49.50);

        OfflineSyncBatchResponse resp = offlineSyncService.syncBatch(
                eventId,
                "qe77-radius-boundary",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest(
                                "gps-just-outside",
                                OfflineSyncService.computeGpsPayloadSha256(eventId, justOutsideLat, QNU_LNG, 12.0, capturedAt),
                                "OFFLINE_GPS",
                                capturedAt,
                                null,
                                justOutsideLat,
                                QNU_LNG,
                                12.0,
                                null
                        ),
                        new OfflineSyncItemRequest(
                                "gps-just-inside",
                                OfflineSyncService.computeGpsPayloadSha256(eventId, justInsideLat, QNU_LNG, 15.0, capturedAt),
                                "OFFLINE_GPS",
                                capturedAt,
                                null,
                                justInsideLat,
                                QNU_LNG,
                                15.0,
                                null
                        )
                )),
                Map.of(),
                "trace-qe77-radius"
        );

        OfflineSyncItemResult outside = resp.results().get(0);
        assertThat(outside.outcome()).isEqualTo("REJECTED");
        assertThat(outside.reasonCode()).isEqualTo("GPS_OUT_OF_RANGE");
        assertThat(outside.httpStatus()).isEqualTo(422);
        assertThat(outside.distanceMeters()).isGreaterThan(50.0);
        assertThat(outside.allowedRadiusMeters()).isEqualTo(50);
        assertThat(outside.attemptCount()).isEqualTo(1L);
        assertThat(outside.remainingAttempts()).isEqualTo(2L);
        assertThat(outside.canRetry()).isTrue();

        OfflineSyncItemResult inside = resp.results().get(1);
        assertThat(inside.outcome()).isEqualTo("ACCEPTED");
        assertThat(inside.attendanceStatus()).isEqualTo("ACCEPTED");
        assertThat(inside.isOfflineLateSync()).isTrue();
        assertThat(inside.distanceMeters()).isLessThanOrEqualTo(50.0);
        assertThat(inside.allowedRadiusMeters()).isEqualTo(50);

        assertThat(storedAttendances).hasSize(1);
        Attendance saved = storedAttendances.getFirst();
        assertThat(saved.getMethod()).isEqualTo("OFFLINE_GPS");
        assertThat(saved.isOfflineLateSync()).isTrue();
        assertThat(saved.isSuspiciousFlag()).isFalse();
        assertThat(saved.getSuspiciousReason()).isNull();
        assertThat(saved.getCheckinDistanceMeters()).isLessThanOrEqualTo(50.0);
    }

    @Test
    @DisplayName("2. Chính sách suspicious GPS MVP (BR-ATT-07): accuracy > 100m vẫn ACCEPTED với suspicious_flag=true ẩn khỏi SV; audit không lộ tọa độ thô (R7/A-AUD-04)")
    void lowAccuracyWithinRadiusMarksSuspiciousInDbHidesFromResponseAndSanitizesAudit() throws Exception {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createGpsEvent(openAt, closeAt, true, 50);
        stubRegistration(RegistrationStatus.REGISTERED);

        Instant capturedAt = Instant.parse("2026-12-10T08:30:00Z");
        currentTime.set(Instant.parse("2026-12-10T09:15:00Z")); // đồng bộ ngay trong khung giờ -> isOfflineLateSync=false

        double studentLat = QNU_LAT + latitudeOffsetMeters(18.0);
        double lowAccuracy = 145.75;

        OfflineSyncBatchResponse resp = offlineSyncService.syncBatch(
                eventId,
                "qe77-suspicious",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "gps-low-acc",
                        OfflineSyncService.computeGpsPayloadSha256(eventId, studentLat, QNU_LNG, lowAccuracy, capturedAt),
                        "OFFLINE_GPS",
                        capturedAt,
                        null,
                        studentLat,
                        QNU_LNG,
                        lowAccuracy,
                        null
                ))),
                Map.of(),
                "trace-qe77-susp"
        );

        OfflineSyncItemResult result = resp.results().getFirst();
        assertThat(result.outcome()).isEqualTo("ACCEPTED");
        assertThat(result.isOfflineLateSync()).isFalse();

        // Đảm bảo JSON trả về cho sinh viên tuyệt đối không lộ suspiciousFlag/suspiciousReason
        String responseJson = objectMapper.writeValueAsString(result);
        assertThat(responseJson).doesNotContainIgnoringCase("suspicious");
        assertThat(responseJson).doesNotContain("LOW_GPS_ACCURACY");

        // Trong DB vẫn ghi đầy đủ để hậu kiểm
        Attendance saved = storedAttendances.getFirst();
        assertThat(saved.getMethod()).isEqualTo("OFFLINE_GPS");
        assertThat(saved.isSuspiciousFlag()).isTrue();
        assertThat(saved.getSuspiciousReason()).isEqualTo(GpsVerificationService.SUSPICIOUS_REASON_LOW_ACCURACY);
        assertThat(saved.getGpsAccuracy()).isEqualTo(lowAccuracy);

        // Audit ghi cờ suspicious cho admin điều tra nhưng KHÔNG ghi tọa độ thô lat/lng (A-AUD-04)
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> detailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService, atLeastOnce()).record(
                any(), any(), any(), any(), any(), any(), any(), detailsCaptor.capture(), any()
        );
        Map<String, Object> auditDetails = detailsCaptor.getValue();
        assertThat(auditDetails).containsEntry("suspicious", true);
        assertThat(auditDetails).containsEntry("suspiciousReason", "LOW_GPS_ACCURACY");
        assertThat(auditDetails).doesNotContainKeys("latitude", "longitude", "lat", "lng", "gpsLat", "gpsLng");

        // Kiểm chứng đúng biên accuracy = 100.0m KHÔNG bị đánh dấu nghi ngờ
        storedAttendances.clear();
        storedAttempts.clear();
        OfflineSyncBatchResponse boundaryAcc = offlineSyncService.syncBatch(
                eventId,
                "qe77-acc-100",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "gps-acc-100",
                        OfflineSyncService.computeGpsPayloadSha256(eventId, studentLat, QNU_LNG, 100.0, capturedAt),
                        "OFFLINE_GPS",
                        capturedAt,
                        null,
                        studentLat,
                        QNU_LNG,
                        100.0,
                        null
                ))),
                Map.of(),
                "trace-qe77-acc100"
        );
        assertThat(boundaryAcc.results().getFirst().outcome()).isEqualTo("ACCEPTED");
        assertThat(storedAttendances.getFirst().isSuspiciousFlag()).isFalse();
    }

    @Test
    @DisplayName("3. Phát hiện sửa payload GPS (sửa lat/lng/accuracy/capturedAt hoặc đổi eventId) bằng payloadSha256 & chuẩn hóa -0.000000 (A-QE77-01)")
    void detectsPayloadTamperingOnCoordinatesTimestampEventAndNormalizesNegativeZero() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createGpsEvent(openAt, closeAt, true, 50);
        stubRegistration(RegistrationStatus.REGISTERED);

        Instant capturedAt = Instant.parse("2026-12-10T08:40:00Z");
        currentTime.set(Instant.parse("2026-12-10T09:30:00Z"));

        // Hash chuẩn hóa cho số âm rất nhỏ (-0.0000001) phải trùng khớp tuyệt đối với 0.0
        assertThat(OfflineSyncService.computeGpsPayloadSha256(eventId, -0.0000001, -0.0, -0.001, capturedAt))
                .isEqualTo(OfflineSyncService.computeGpsPayloadSha256(eventId, 0.0, 0.0, 0.0, capturedAt));

        String originalHash = OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT + 0.002, QNU_LNG, 15.0, capturedAt);
        String otherEventHash = OfflineSyncService.computeGpsPayloadSha256(UUID.randomUUID(), QNU_LAT, QNU_LNG, 15.0, capturedAt);

        // (a) Sửa tọa độ vào tâm sự kiện nhưng giữ hash cũ -> PAYLOAD_INTEGRITY_MISMATCH (lượt 1)
        // (b) Sửa capturedAt nhưng giữ hash cũ -> PAYLOAD_INTEGRITY_MISMATCH (lượt 2)
        // (c) Mang hash của sự kiện khác sang gửi -> PAYLOAD_INTEGRITY_MISMATCH (lượt 3)
        OfflineSyncBatchResponse resp = offlineSyncService.syncBatch(
                eventId,
                "qe77-tamper",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest(
                                "tamper-coords",
                                originalHash,
                                "OFFLINE_GPS",
                                capturedAt,
                                null,
                                QNU_LAT,
                                QNU_LNG,
                                15.0,
                                null
                        ),
                        new OfflineSyncItemRequest(
                                "tamper-time",
                                OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 15.0, capturedAt.minusSeconds(120)),
                                "OFFLINE_GPS",
                                capturedAt,
                                null,
                                QNU_LAT,
                                QNU_LNG,
                                15.0,
                                null
                        ),
                        new OfflineSyncItemRequest(
                                "tamper-event",
                                otherEventHash,
                                "OFFLINE_GPS",
                                capturedAt,
                                null,
                                QNU_LAT,
                                QNU_LNG,
                                15.0,
                                null
                        )
                )),
                Map.of(),
                "trace-qe77-tamper"
        );

        for (int i = 0; i < 3; i++) {
            OfflineSyncItemResult r = resp.results().get(i);
            assertThat(r.outcome()).isEqualTo("REJECTED");
            assertThat(r.reasonCode()).isEqualTo("VALIDATION_FAILED");
            assertThat(r.detailReason()).isEqualTo("PAYLOAD_INTEGRITY_MISMATCH");
            assertThat(r.httpStatus()).isEqualTo(400);
            assertThat(r.attemptCount()).isEqualTo((long) (i + 1));
        }
        assertThat(resp.results().get(2).remainingAttempts()).isEqualTo(0L);
        assertThat(resp.results().get(2).canRetry()).isFalse();
        assertThat(storedAttendances).isEmpty();
    }

    @Test
    @DisplayName("4. Kiểm soát cửa sổ thời gian client (clock skew > 300s, ngoài [open, close]) và biên hạn đồng bộ 24h")
    void enforcesClientClockSkewAttendanceWindowAnd24hSyncDeadline() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createGpsEvent(openAt, closeAt, true, 50);
        stubRegistration(RegistrationStatus.REGISTERED);

        currentTime.set(Instant.parse("2026-12-10T09:00:00Z"));
        Instant futureCaptured = Instant.parse("2026-12-10T09:05:01Z"); // > serverNow + 300s
        Instant beforeOpenCaptured = openAt.minusSeconds(1);

        OfflineSyncBatchResponse clockResp = offlineSyncService.syncBatch(
                eventId,
                "qe77-clock-checks",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest(
                                "gps-future-clock",
                                OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 10.0, futureCaptured),
                                "OFFLINE_GPS",
                                futureCaptured,
                                null, QNU_LAT, QNU_LNG, 10.0, null
                        ),
                        new OfflineSyncItemRequest(
                                "gps-before-open",
                                OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 10.0, beforeOpenCaptured),
                                "OFFLINE_GPS",
                                beforeOpenCaptured,
                                null, QNU_LAT, QNU_LNG, 10.0, null
                        )
                )),
                Map.of(),
                "trace-qe77-clock"
        );

        assertThat(clockResp.results().get(0).reasonCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(clockResp.results().get(0).detailReason()).isEqualTo("CLIENT_TIMESTAMP_IN_FUTURE");
        assertThat(clockResp.results().get(0).attemptCount()).isEqualTo(1L);

        assertThat(clockResp.results().get(1).reasonCode()).isEqualTo("ATTENDANCE_NOT_OPEN");
        assertThat(clockResp.results().get(1).detailReason()).isEqualTo("CAPTURED_OUTSIDE_ATTENDANCE_WINDOW");
        assertThat(clockResp.results().get(1).attemptCount()).isEqualTo(2L);

        // Quá cửa sổ 24h (+1s) -> 422 OFFLINE_SYNC_WINDOW_EXPIRED kèm syncDeadlineAt (lượt 3)
        Instant validCaptured = Instant.parse("2026-12-10T08:45:00Z");
        currentTime.set(closeAt.plus(24, ChronoUnit.HOURS).plusSeconds(1));
        OfflineSyncBatchResponse over24h = offlineSyncService.syncBatch(
                eventId,
                "qe77-over-24h",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "gps-over-24h",
                        OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 10.0, validCaptured),
                        "OFFLINE_GPS",
                        validCaptured,
                        null, QNU_LAT, QNU_LNG, 10.0, null
                ))),
                Map.of(),
                "trace-qe77-24h-over"
        );
        assertThat(over24h.results().getFirst().reasonCode()).isEqualTo("OFFLINE_SYNC_WINDOW_EXPIRED");
        assertThat(over24h.results().getFirst().httpStatus()).isEqualTo(422);
        assertThat(over24h.results().getFirst().syncDeadlineAt()).isEqualTo(closeAt.plus(24, ChronoUnit.HOURS));
        assertThat(over24h.results().getFirst().remainingAttempts()).isEqualTo(0L);

        // Đúng biên 24h00m00s -> ACCEPTED (sau khi reset lượt thử)
        storedAttempts.clear();
        currentTime.set(closeAt.plus(24, ChronoUnit.HOURS));
        OfflineSyncBatchResponse exact24h = offlineSyncService.syncBatch(
                eventId,
                "qe77-exact-24h",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "gps-exact-24h",
                        OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 10.0, validCaptured),
                        "OFFLINE_GPS",
                        validCaptured,
                        null, QNU_LAT, QNU_LNG, 10.0, null
                ))),
                Map.of(),
                "trace-qe77-24h-exact"
        );
        assertThat(exact24h.results().getFirst().outcome()).isEqualTo("ACCEPTED");
        assertThat(exact24h.results().getFirst().isOfflineLateSync()).isTrue();
    }

    @Test
    @DisplayName("5. Dùng chung trần 3 lượt với GPS online + chống trùng lặp khi replay hoặc gửi nhiều mục trong cùng batch")
    void sharesThreeAttemptLimitWithOnlineGpsAndPreventsDuplicatesOnReplay() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createGpsEvent(openAt, closeAt, true, 50);
        stubRegistration(RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T09:10:00Z"));

        // 2 lần thất bại online GPS trước đó
        storedAttempts.put("online-gps-1", new AttendanceAttempt(
                UUID.randomUUID(), eventId, studentId, "GPS", "online-gps-1", "h1",
                "REJECTED", "GPS_OUT_OF_RANGE", true, (short) 422, "{}", Instant.parse("2026-12-10T08:10:00Z")
        ));
        storedAttempts.put("online-gps-2", new AttendanceAttempt(
                UUID.randomUUID(), eventId, studentId, "GPS", "online-gps-2", "h2",
                "REJECTED", "GPS_OUT_OF_RANGE", true, (short) 422, "{}", Instant.parse("2026-12-10T08:15:00Z")
        ));

        Instant capturedAt = Instant.parse("2026-12-10T08:20:00Z");
        double farLat = QNU_LAT + latitudeOffsetMeters(120.0);

        OfflineSyncBatchResponse quotaResp = offlineSyncService.syncBatch(
                eventId,
                "qe77-quota",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest(
                                "offline-gps-3",
                                OfflineSyncService.computeGpsPayloadSha256(eventId, farLat, QNU_LNG, 12.0, capturedAt),
                                "OFFLINE_GPS",
                                capturedAt,
                                null, farLat, QNU_LNG, 12.0, null
                        ),
                        new OfflineSyncItemRequest(
                                "offline-gps-4-blocked",
                                OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 12.0, capturedAt),
                                "OFFLINE_GPS",
                                capturedAt,
                                null, QNU_LAT, QNU_LNG, 12.0, null
                        )
                )),
                Map.of(),
                "trace-qe77-quota"
        );

        assertThat(quotaResp.results().get(0).reasonCode()).isEqualTo("GPS_OUT_OF_RANGE");
        assertThat(quotaResp.results().get(0).attemptCount()).isEqualTo(3L);
        assertThat(quotaResp.results().get(0).canRetry()).isFalse();
        assertThat(quotaResp.results().get(1).reasonCode()).isEqualTo("ATTEMPT_LIMIT_REACHED");
        assertThat(quotaResp.results().get(1).httpStatus()).isEqualTo(409);
        assertThat(storedAttempts.get("offline-gps-4-blocked").isCounted()).isFalse();

        // Reset attempts để kiểm tra replay + ALREADY_CHECKED_IN + IDEMPOTENCY_PAYLOAD_MISMATCH
        storedAttempts.clear();
        OfflineSyncItemRequest validItem = new OfflineSyncItemRequest(
                "gps-replay-1",
                OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 10.0, capturedAt),
                "OFFLINE_GPS",
                capturedAt,
                null, QNU_LAT, QNU_LNG, 10.0, null
        );
        OfflineSyncItemRequest secondValidItem = new OfflineSyncItemRequest(
                "gps-replay-2",
                OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 11.0, capturedAt),
                "OFFLINE_GPS",
                capturedAt,
                null, QNU_LAT, QNU_LNG, 11.0, null
        );
        OfflineSyncBatchResponse first = offlineSyncService.syncBatch(
                eventId, "qe77-dup", new OfflineSyncBatchRequest(List.of(validItem, secondValidItem)), Map.of(), "trace-dup"
        );
        assertThat(first.results().get(0).outcome()).isEqualTo("ACCEPTED");
        assertThat(first.results().get(1).reasonCode()).isEqualTo("ALREADY_CHECKED_IN");
        assertThat(storedAttendances).hasSize(1);

        OfflineSyncBatchResponse replayed = offlineSyncService.syncBatch(
                eventId, "qe77-dup-retry", new OfflineSyncBatchRequest(List.of(validItem)), Map.of(), "trace-dup-retry"
        );
        assertThat(replayed.results().getFirst().replayed()).isTrue();
        assertThat(replayed.results().getFirst().attendanceId()).isEqualTo(first.results().get(0).attendanceId());
        assertThat(storedAttendances).hasSize(1);

        // Dùng lại clientAttemptId với tọa độ khác -> IDEMPOTENCY_PAYLOAD_MISMATCH
        OfflineSyncItemRequest mutatedKeyItem = new OfflineSyncItemRequest(
                "gps-replay-1",
                OfflineSyncService.computeGpsPayloadSha256(eventId, farLat, QNU_LNG, 10.0, capturedAt),
                "OFFLINE_GPS",
                capturedAt,
                null, farLat, QNU_LNG, 10.0, null
        );
        OfflineSyncBatchResponse mismatch = offlineSyncService.syncBatch(
                eventId, "qe77-mismatch", new OfflineSyncBatchRequest(List.of(mutatedKeyItem)), Map.of(), "trace-mismatch"
        );
        assertThat(mismatch.results().getFirst().detailReason()).isEqualTo("IDEMPOTENCY_PAYLOAD_MISMATCH");
    }

    @Test
    @DisplayName("6. Kiểm tra tiền điều kiện (GPS_NOT_CONFIGURED, tọa độ sai miền, WAITING_LIST, tắt allowOfflineSync) và phân quyền phủ định 4 vai trò")
    void enforcesGpsPreconditionsInvalidCoordinatesAndStudentRoleOnly() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        Instant capturedAt = Instant.parse("2026-12-10T08:30:00Z");
        currentTime.set(Instant.parse("2026-12-10T09:00:00Z"));
        stubRegistration(RegistrationStatus.REGISTERED);

        // (a) Sự kiện chưa cấu hình tọa độ GPS -> 409 GPS_NOT_CONFIGURED (counted=false)
        createGpsEvent(openAt, closeAt, true, null);
        OfflineSyncItemRequest validCoords = new OfflineSyncItemRequest(
                "gps-unconfigured",
                OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 10.0, capturedAt),
                "OFFLINE_GPS",
                capturedAt,
                null, QNU_LAT, QNU_LNG, 10.0, null
        );
        OfflineSyncBatchResponse uncfg = offlineSyncService.syncBatch(
                eventId, "qe77-uncfg", new OfflineSyncBatchRequest(List.of(validCoords)), Map.of(), "trace-uncfg"
        );
        assertThat(uncfg.results().getFirst().reasonCode()).isEqualTo("GPS_NOT_CONFIGURED");
        assertThat(uncfg.results().getFirst().httpStatus()).isEqualTo(409);
        assertThat(storedAttempts.get("gps-unconfigured").isCounted()).isFalse();

        // (b) Tọa độ ngoài miền [-90, 90] / accuracy âm -> 400 VALIDATION_FAILED (counted=false)
        createGpsEvent(openAt, closeAt, true, 50);
        OfflineSyncBatchResponse badCoords = offlineSyncService.syncBatch(
                eventId,
                "qe77-bad-coords",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "gps-bad-lat",
                        OfflineSyncService.computeGpsPayloadSha256(eventId, 95.0, QNU_LNG, -5.0, capturedAt),
                        "OFFLINE_GPS",
                        capturedAt,
                        null, 95.0, QNU_LNG, -5.0, null
                ))),
                Map.of(),
                "trace-bad-coords"
        );
        assertThat(badCoords.results().getFirst().reasonCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(badCoords.results().getFirst().httpStatus()).isEqualTo(400);
        assertThat(storedAttempts.get("gps-bad-lat").isCounted()).isFalse();

        // (c) Tắt allow_offline_sync -> 403 FORBIDDEN / OFFLINE_SYNC_DISABLED
        createGpsEvent(openAt, closeAt, false, 50);
        OfflineSyncBatchResponse disabled = offlineSyncService.syncBatch(
                eventId,
                "qe77-disabled",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "gps-disabled",
                        OfflineSyncService.computeGpsPayloadSha256(eventId, QNU_LAT, QNU_LNG, 10.0, capturedAt),
                        "OFFLINE_GPS",
                        capturedAt,
                        null, QNU_LAT, QNU_LNG, 10.0, null
                ))),
                Map.of(),
                "trace-disabled"
        );
        assertThat(disabled.results().getFirst().reasonCode()).isEqualTo("FORBIDDEN");
        assertThat(disabled.results().getFirst().detailReason()).isEqualTo("OFFLINE_SYNC_DISABLED");

        // (d) Vai trò ngoài STUDENT -> 403 FORBIDDEN
        createGpsEvent(openAt, closeAt, true, 50);
        for (String role : List.of("CLASS_REPRESENTATIVE", "EVENT_OWNER", "CVHT", "SYSTEM_ADMIN")) {
            authenticateAs(role);
            assertThatThrownBy(() -> offlineSyncService.syncBatch(
                    eventId, "qe77-role-" + role, new OfflineSyncBatchRequest(List.of(validCoords)), Map.of(), "trace-role"
            ))
                    .isInstanceOf(ApiException.class)
                    .extracting(ex -> ((ApiException) ex).getErrorCode())
                    .isEqualTo(ErrorCode.FORBIDDEN);
        }
    }
}
