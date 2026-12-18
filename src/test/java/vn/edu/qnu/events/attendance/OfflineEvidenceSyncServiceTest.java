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
import vn.edu.qnu.events.evidence.AttendanceEvidence;
import vn.edu.qnu.events.evidence.AttendanceEvidenceRepository;
import vn.edu.qnu.events.evidence.EvidenceFileValidator;
import vn.edu.qnu.events.evidence.EvidenceFileValidatorTest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.nio.charset.StandardCharsets;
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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Bộ kiểm thử đơn vị chuyên sâu cho luồng đồng bộ ảnh minh chứng ngoại tuyến (QE-78 / QE-201):
 * JPEG/PNG hợp lệ vào PENDING chờ BCS duyệt, hỗ trợ nộp lại sau khi bị BCS từ chối,
 * chặn tệp thiếu/giả/quá 5 MB/lệch hash, dọn tệp mồ côi khi lỗi hoặc rollback,
 * hạn nộp evidence_deadline (counted=false), idempotency và bảo mật storageKey (R7).
 */
class OfflineEvidenceSyncServiceTest {

    private EventRepository eventRepository;
    private RegistrationRepository registrationRepository;
    private AttendanceRepository attendanceRepository;
    private AttendanceAttemptRepository attemptRepository;
    private AttendanceAttemptService attemptService;
    private AttendanceEvidenceRepository evidenceRepository;
    private EvidenceStoragePort evidenceStoragePort;
    private AuditService auditService;

    private final Map<String, AttendanceAttempt> storedAttempts = new HashMap<>();
    private final List<Attendance> storedAttendances = new ArrayList<>();
    private final List<AttendanceEvidence> storedEvidences = new ArrayList<>();
    private final Map<String, byte[]> storedFiles = new HashMap<>();
    private final AtomicReference<Instant> currentTime = new AtomicReference<>(Instant.parse("2026-12-10T12:00:00Z"));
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
        evidenceRepository = mock(AttendanceEvidenceRepository.class);
        evidenceStoragePort = mock(EvidenceStoragePort.class);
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

        when(evidenceRepository.saveAndFlush(any(AttendanceEvidence.class))).thenAnswer(inv -> {
            AttendanceEvidence ev = inv.getArgument(0);
            storedEvidences.add(ev);
            return ev;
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
                new GpsVerificationService(),
                evidenceRepository,
                new EvidenceFileValidator(),
                evidenceStoragePort,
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

    private Event createEvent(
            AttendanceMethod method,
            Instant openAt,
            Instant closeAt,
            Instant customEvidenceDeadline,
            boolean allowOfflineSync
    ) {
        Event event = new Event(
                eventId,
                UUID.randomUUID(),
                "Sự kiện Minh chứng Offline QE-78",
                "Mô tả",
                "Hội trường B",
                openAt,
                closeAt.plus(1, ChronoUnit.HOURS),
                openAt.minus(1, ChronoUnit.HOURS),
                openAt,
                closeAt,
                method,
                10,
                3,
                150,
                "WORKSHOP",
                5,
                Set.of(classId)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setAllowOfflineSync(allowOfflineSync);
        event.setEvidenceDeadline(customEvidenceDeadline);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        return event;
    }

    private void stubRegistration(RegistrationStatus status) {
        Instant now = Instant.parse("2026-12-09T12:00:00Z");
        when(registrationRepository.findActiveByEventAndStudent(eventId, studentId))
                .thenReturn(Optional.of(new Registration(UUID.randomUUID(), eventId, studentId, status, now, now)));
    }

    @Test
    @DisplayName("1. Ảnh JPEG hợp lệ đồng bộ trong evidence_deadline tùy chỉnh (> 24h) vào PENDING chờ BCS duyệt, không lộ storageKey (R7)")
    void validJpegWithinCustomEvidenceDeadlineEntersPendingAndHidesStorageKey() throws Exception {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        Instant customDeadline = closeAt.plus(48, ChronoUnit.HOURS); // hạn minh chứng 48h > 24h
        createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, customDeadline, true);
        stubRegistration(RegistrationStatus.REGISTERED);

        currentTime.set(closeAt.plus(36, ChronoUnit.HOURS)); // sau 24h nhưng vẫn trong customEvidenceDeadline 48h
        byte[] jpegBytes = EvidenceFileValidatorTest.createValidImage("jpg", 64, 48);
        String sha = OfflineSyncService.computeEvidencePayloadSha256(jpegBytes);

        OfflineSyncBatchResponse resp = offlineSyncService.syncBatch(
                eventId,
                "qe78-jpeg-custom-deadline",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "ev-jpeg-1",
                        sha,
                        "EVIDENCE",
                        Instant.parse("2026-12-10T09:15:00Z"),
                        null, null, null, null,
                        "photo_custom_ref"
                ))),
                Map.of("photo_custom_ref", jpegBytes),
                "trace-qe78-1"
        );

        OfflineSyncItemResult item = resp.results().getFirst();
        assertThat(item.outcome()).isEqualTo("PENDING");
        assertThat(item.attendanceStatus()).isEqualTo("PENDING");
        assertThat(item.httpStatus()).isEqualTo(201);
        assertThat(item.isOfflineLateSync()).isTrue();
        assertThat(item.attendanceId()).isNotNull();
        assertThat(item.evidenceId()).isNotNull();
        assertThat(item.submittedAt()).isEqualTo(currentTime.get());

        assertThat(storedAttendances).hasSize(1);
        assertThat(storedAttendances.getFirst().getMethod()).isEqualTo("EVIDENCE");
        assertThat(storedAttendances.getFirst().getStatus()).isEqualTo("PENDING");
        assertThat(storedAttendances.getFirst().isOfflineLateSync()).isTrue();

        assertThat(storedEvidences).hasSize(1);
        AttendanceEvidence ev = storedEvidences.getFirst();
        assertThat(ev.isProxy()).isFalse();
        assertThat(ev.getSubmittedBy()).isEqualTo(studentId);
        assertThat(ev.getStudentId()).isEqualTo(studentId);
        assertThat(ev.getMimeType()).isEqualTo("image/jpeg");
        assertThat(ev.getFileSizeBytes()).isEqualTo(jpegBytes.length);
        assertThat(storedFiles).containsKey(ev.getStorageKey());

        // Response JSON và audit_logs tuyệt đối không lộ storageKey (R7)
        String responseJson = objectMapper.writeValueAsString(item);
        assertThat(responseJson).doesNotContain(ev.getStorageKey()).doesNotContain("storageKey");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> detailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService, atLeastOnce()).record(
                any(), any(), any(), any(), any(), any(), any(), detailsCaptor.capture(), any()
        );
        assertThat(detailsCaptor.getValue()).doesNotContainKeys("storageKey", "storage_key", "storagePath");
        assertThat(detailsCaptor.getValue().toString()).doesNotContain(ev.getStorageKey());
    }

    @Test
    @DisplayName("2. Cho phép nộp lại ảnh offline sau khi hồ sơ trước bị BCS REJECTED; chặn khi đã có PENDING (409 VERSION_CONFLICT) hoặc ACCEPTED (409 ALREADY_CHECKED_IN) và dọn tệp rác")
    void allowsResubmissionAfterRejectedAndBlocksDuplicatePendingOrAcceptedWithCleanup() throws Exception {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, null, true);
        stubRegistration(RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T14:00:00Z"));

        // Hồ sơ trước đã bị BCS REJECTED -> nộp ảnh mới offline phải thành công (201 PENDING)
        storedAttendances.add(new Attendance(UUID.randomUUID(), eventId, studentId, "EVIDENCE", "REJECTED", Instant.parse("2026-12-10T09:00:00Z")));

        byte[] png1 = EvidenceFileValidatorTest.createValidImage("png", 40, 40);
        byte[] png2 = EvidenceFileValidatorTest.createValidImage("png", 44, 44);
        OfflineSyncBatchResponse first = offlineSyncService.syncBatch(
                eventId,
                "qe78-resubmit",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest(
                                "ev-resubmit-1",
                                OfflineSyncService.computeEvidencePayloadSha256(png1),
                                "EVIDENCE",
                                Instant.parse("2026-12-10T09:30:00Z"),
                                null, null, null, null,
                                "file_ev-resubmit-1"
                        ),
                        new OfflineSyncItemRequest(
                                "ev-dup-pending-2",
                                OfflineSyncService.computeEvidencePayloadSha256(png2),
                                "EVIDENCE",
                                Instant.parse("2026-12-10T09:35:00Z"),
                                null, null, null, null,
                                "file_ev-dup-pending-2"
                        )
                )),
                Map.of("file_ev-resubmit-1", png1, "file_ev-dup-pending-2", png2),
                "trace-qe78-resub"
        );

        assertThat(first.results().get(0).outcome()).isEqualTo("PENDING");
        assertThat(first.results().get(0).httpStatus()).isEqualTo(201);

        assertThat(first.results().get(1).outcome()).isEqualTo("REJECTED");
        assertThat(first.results().get(1).reasonCode()).isEqualTo("VERSION_CONFLICT");
        assertThat(first.results().get(1).attendanceStatus()).isEqualTo("PENDING");
        assertThat(first.results().get(1).httpStatus()).isEqualTo(409);
        assertThat(storedAttempts.get("ev-dup-pending-2").isCounted()).isFalse();
        assertThat(storedFiles).hasSize(1); // Không bỏ sót tệp của mục 2

        // Nếu SV đã ACCEPTED -> trả 409 ALREADY_CHECKED_IN, không lưu thêm tệp
        storedAttendances.add(new Attendance(UUID.randomUUID(), eventId, studentId, "DYNAMIC_QR", "ACCEPTED", Instant.parse("2026-12-10T09:40:00Z")));
        OfflineSyncBatchResponse afterAccepted = offlineSyncService.syncBatch(
                eventId,
                "qe78-after-accepted",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "ev-after-acc",
                        OfflineSyncService.computeEvidencePayloadSha256(png2),
                        "EVIDENCE",
                        Instant.parse("2026-12-10T09:45:00Z"),
                        null, null, null, null,
                        "file_ev-after-acc"
                ))),
                Map.of("file_ev-after-acc", png2),
                "trace-qe78-acc"
        );
        assertThat(afterAccepted.results().getFirst().reasonCode()).isEqualTo("ALREADY_CHECKED_IN");
        assertThat(afterAccepted.results().getFirst().attendanceStatus()).isEqualTo("ACCEPTED");
        assertThat(storedFiles).hasSize(1);
    }

    @Test
    @DisplayName("3. Từ chối tệp thiếu part multipart (422 INVALID_EVIDENCE_FILE), tệp giả PDF, tệp >= 5MB và lệch payloadSha256 — 0 tệp rác, counted=false")
    void rejectsMissingFakeOversizedAndTamperedEvidenceWithZeroOrphanFiles() throws Exception {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, null, true);
        stubRegistration(RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T12:00:00Z"));

        byte[] fakePdf = "%PDF-1.7 fake document".getBytes(StandardCharsets.UTF_8);
        byte[] oversized = new byte[5 * 1024 * 1024]; // đúng 5 MiB -> vi phạm < 5 MB
        byte[] validPng = EvidenceFileValidatorTest.createValidImage("png", 32, 32);

        OfflineSyncBatchResponse resp = offlineSyncService.syncBatch(
                eventId,
                "qe78-invalid-files",
                new OfflineSyncBatchRequest(List.of(
                        new OfflineSyncItemRequest(
                                "ev-missing",
                                OfflineSyncService.computeEvidencePayloadSha256(validPng),
                                "EVIDENCE",
                                Instant.parse("2026-12-10T09:00:00Z"),
                                null, null, null, null,
                                "missing_part_ref"
                        ),
                        new OfflineSyncItemRequest(
                                "ev-fake-pdf",
                                OfflineSyncService.computeEvidencePayloadSha256(fakePdf),
                                "EVIDENCE",
                                Instant.parse("2026-12-10T09:05:00Z"),
                                null, null, null, null,
                                "file_ev-fake-pdf"
                        ),
                        new OfflineSyncItemRequest(
                                "ev-oversized",
                                OfflineSyncService.computeEvidencePayloadSha256(oversized),
                                "EVIDENCE",
                                Instant.parse("2026-12-10T09:10:00Z"),
                                null, null, null, null,
                                "file_ev-oversized"
                        ),
                        new OfflineSyncItemRequest(
                                "ev-tampered-hash",
                                "a".repeat(64),
                                "EVIDENCE",
                                Instant.parse("2026-12-10T09:15:00Z"),
                                null, null, null, null,
                                "file_ev-tampered-hash"
                        )
                )),
                Map.of(
                        "file_ev-fake-pdf", fakePdf,
                        "file_ev-oversized", oversized,
                        "file_ev-tampered-hash", validPng
                ),
                "trace-qe78-invalid"
        );

        assertThat(resp.results().get(0).reasonCode()).isEqualTo("INVALID_EVIDENCE_FILE");
        assertThat(resp.results().get(0).httpStatus()).isEqualTo(422);

        assertThat(resp.results().get(1).reasonCode()).isEqualTo("INVALID_EVIDENCE_FILE");
        assertThat(resp.results().get(1).httpStatus()).isEqualTo(422);

        assertThat(resp.results().get(2).reasonCode()).isEqualTo("INVALID_EVIDENCE_FILE");
        assertThat(resp.results().get(2).httpStatus()).isEqualTo(422);

        assertThat(resp.results().get(3).reasonCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(resp.results().get(3).detailReason()).isEqualTo("PAYLOAD_INTEGRITY_MISMATCH");
        assertThat(resp.results().get(3).httpStatus()).isEqualTo(400);

        // Không trừ lượt tự động (A-04) và dọn sạch tệp pre-write (0 tệp rác trong kho)
        assertThat(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(eventId, studentId)).isEqualTo(0L);
        assertThat(storedFiles).isEmpty();
        assertThat(storedEvidences).isEmpty();
    }

    @Test
    @DisplayName("4. Quá evidence_deadline trả 422 OFFLINE_SYNC_WINDOW_EXPIRED kèm syncDeadlineAt, counted=false (A-04) và 0 tệp rác")
    void pastEvidenceDeadlineRejectedWith422UncountedAndZeroOrphanFiles() throws Exception {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        Instant deadline = closeAt.plus(24, ChronoUnit.HOURS);
        createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, deadline, true);
        stubRegistration(RegistrationStatus.REGISTERED);

        currentTime.set(deadline.plusSeconds(1));
        byte[] validPng = EvidenceFileValidatorTest.createValidImage("png", 32, 32);

        OfflineSyncBatchResponse resp = offlineSyncService.syncBatch(
                eventId,
                "qe78-past-deadline",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "ev-past-deadline",
                        OfflineSyncService.computeEvidencePayloadSha256(validPng),
                        "EVIDENCE",
                        Instant.parse("2026-12-10T09:00:00Z"),
                        null, null, null, null,
                        "file_ev-past-deadline"
                ))),
                Map.of("file_ev-past-deadline", validPng),
                "trace-qe78-deadline"
        );

        OfflineSyncItemResult result = resp.results().getFirst();
        assertThat(result.outcome()).isEqualTo("REJECTED");
        assertThat(result.reasonCode()).isEqualTo("OFFLINE_SYNC_WINDOW_EXPIRED");
        assertThat(result.httpStatus()).isEqualTo(422);
        assertThat(result.syncDeadlineAt()).isEqualTo(deadline);
        assertThat(storedAttempts.get("ev-past-deadline").isCounted()).isFalse();
        assertThat(storedFiles).isEmpty();
    }

    @Test
    @DisplayName("5. Idempotent replay không ghi thêm ảnh/bản ghi; tái sử dụng clientAttemptId với ảnh khác bị chặn IDEMPOTENCY_PAYLOAD_MISMATCH")
    void idempotentReplayReusesPendingResultAndRejectsDifferentPhotoUnderSameKey() throws Exception {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, null, true);
        stubRegistration(RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T12:00:00Z"));

        byte[] photoA = EvidenceFileValidatorTest.createValidImage("png", 32, 32);
        byte[] photoB = EvidenceFileValidatorTest.createValidImage("jpg", 50, 50);

        OfflineSyncBatchRequest batchA = new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                "ev-idemp-1",
                OfflineSyncService.computeEvidencePayloadSha256(photoA),
                "EVIDENCE",
                Instant.parse("2026-12-10T09:00:00Z"),
                null, null, null, null,
                "file_ev-idemp-1"
        )));

        OfflineSyncBatchResponse first = offlineSyncService.syncBatch(
                eventId, "b-ev-1", batchA, Map.of("file_ev-idemp-1", photoA), "t1"
        );
        assertThat(first.results().getFirst().outcome()).isEqualTo("PENDING");
        assertThat(storedFiles).hasSize(1);

        // Retry cùng batch -> replayed = true, không ghi thêm ảnh hay tạo thêm evidence
        OfflineSyncBatchResponse replay = offlineSyncService.syncBatch(
                eventId, "b-ev-2", batchA, Map.of("file_ev-idemp-1", photoA), "t2"
        );
        assertThat(replay.results().getFirst().replayed()).isTrue();
        assertThat(replay.results().getFirst().evidenceId()).isEqualTo(first.results().getFirst().evidenceId());
        assertThat(storedFiles).hasSize(1);
        assertThat(storedEvidences).hasSize(1);

        // Tái sử dụng ev-idemp-1 với photoB khác -> IDEMPOTENCY_PAYLOAD_MISMATCH, 0 file rác
        OfflineSyncBatchResponse mismatch = offlineSyncService.syncBatch(
                eventId,
                "b-ev-3",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "ev-idemp-1",
                        OfflineSyncService.computeEvidencePayloadSha256(photoB),
                        "EVIDENCE",
                        Instant.parse("2026-12-10T09:00:00Z"),
                        null, null, null, null,
                        "file_ev-idemp-1"
                ))),
                Map.of("file_ev-idemp-1", photoB),
                "t3"
        );
        assertThat(mismatch.results().getFirst().detailReason()).isEqualTo("IDEMPOTENCY_PAYLOAD_MISMATCH");
        assertThat(storedFiles).hasSize(1);
    }

    @Test
    @DisplayName("6. Dọn tệp pre-write khi DB lỗi bất ngờ; chặn allow_offline_sync=false, WAITING_LIST và 4 vai trò ngoài STUDENT")
    void cleansUpStorageOnDbFailureAndEnforcesOfflineFlagRegistrationAndRole() throws Exception {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, null, true);
        stubRegistration(RegistrationStatus.REGISTERED);
        currentTime.set(Instant.parse("2026-12-10T12:00:00Z"));

        byte[] validPng = EvidenceFileValidatorTest.createValidImage("png", 32, 32);
        OfflineSyncItemRequest item = new OfflineSyncItemRequest(
                "ev-db-fail",
                OfflineSyncService.computeEvidencePayloadSha256(validPng),
                "EVIDENCE",
                Instant.parse("2026-12-10T09:00:00Z"),
                null, null, null, null,
                "file_ev-db-fail"
        );

        // Giả lập DB lỗi khi lưu attendance_evidences -> tệp pre-write phải được xóa sạch khỏi storage
        when(evidenceRepository.saveAndFlush(any(AttendanceEvidence.class)))
                .thenThrow(new RuntimeException("Simulated DB write failure"));
        assertThatThrownBy(() -> offlineSyncService.syncBatch(
                eventId, "b-fail", new OfflineSyncBatchRequest(List.of(item)), Map.of("file_ev-db-fail", validPng), "t-fail"
        )).isInstanceOf(RuntimeException.class);
        assertThat(storedFiles).isEmpty();

        // Tắt allow_offline_sync -> 403 FORBIDDEN (OFFLINE_SYNC_DISABLED), 0 ghi file
        createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, null, false);
        OfflineSyncBatchResponse disabled = offlineSyncService.syncBatch(
                eventId, "b-dis", new OfflineSyncBatchRequest(List.of(item)), Map.of("file_ev-db-fail", validPng), "t-dis"
        );
        assertThat(disabled.results().getFirst().reasonCode()).isEqualTo("FORBIDDEN");
        assertThat(disabled.results().getFirst().detailReason()).isEqualTo("OFFLINE_SYNC_DISABLED");
        assertThat(storedFiles).isEmpty();

        // WAITING_LIST -> 403 NOT_REGISTERED
        createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, null, true);
        stubRegistration(RegistrationStatus.WAITING_LIST);
        OfflineSyncBatchResponse waitlist = offlineSyncService.syncBatch(
                eventId,
                "b-wait",
                new OfflineSyncBatchRequest(List.of(new OfflineSyncItemRequest(
                        "ev-wait",
                        OfflineSyncService.computeEvidencePayloadSha256(validPng),
                        "EVIDENCE",
                        Instant.parse("2026-12-10T09:00:00Z"),
                        null, null, null, null,
                        "file_ev-wait"
                ))),
                Map.of("file_ev-wait", validPng),
                "t-wait"
        );
        assertThat(waitlist.results().getFirst().reasonCode()).isEqualTo("NOT_REGISTERED");
        assertThat(storedFiles).isEmpty();

        // 4 vai trò ngoài STUDENT -> 403 FORBIDDEN
        for (String role : List.of("CLASS_REPRESENTATIVE", "EVENT_OWNER", "CVHT", "SYSTEM_ADMIN")) {
            authenticateAs(role);
            assertThatThrownBy(() -> offlineSyncService.syncBatch(
                    eventId, "b-role-" + role, new OfflineSyncBatchRequest(List.of(item)), Map.of("file_ev-db-fail", validPng), "t-role"
            ))
                    .isInstanceOf(ApiException.class)
                    .extracting(ex -> ((ApiException) ex).getErrorCode())
                    .isEqualTo(ErrorCode.FORBIDDEN);
        }
    }
}
