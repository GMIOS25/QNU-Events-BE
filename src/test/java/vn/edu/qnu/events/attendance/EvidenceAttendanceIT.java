package vn.edu.qnu.events.attendance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.audit.AuditLog;
import vn.edu.qnu.events.audit.AuditLogRepository;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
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
import vn.edu.qnu.events.student.OrgClassRepository;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EvidenceAttendanceIT {

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthService authService;
    @Autowired private EventRepository eventRepository;
    @Autowired private RegistrationRepository registrationRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private AttendanceAttemptRepository attemptRepository;
    @Autowired private AttendanceEvidenceRepository evidenceRepository;
    @Autowired private EvidenceStoragePort evidenceStoragePort;
    @Autowired private QrTokenService qrTokenService;
    @Autowired private OrgClassRepository orgClassRepository;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final List<String> createdStorageKeys = new ArrayList<>();

    private String student1Token;
    private String ownerToken;
    private UUID k49ClassId;
    private UUID ownerId;
    private UUID student1Id;

    @BeforeEach
    void setUp() {
        student1Token = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        k49ClassId = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        student1Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
    }

    @AfterEach
    void cleanUpUploadedFiles() {
        for (String key : createdStorageKeys) {
            evidenceStoragePort.delete(key);
        }
        createdStorageKeys.clear();
    }

    @Test
    @DisplayName("QE-42 IT 1: Upload JPEG hợp lệ tạo PENDING, lưu file qua EvidenceStoragePort và audit không lộ storageKey")
    void uploadValidJpegCreatesPendingAndStoresPrivateFile() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.EVIDENCE,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), student1Id);

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 40, 40);
        MockMultipartFile file = new MockMultipartFile("file", "my-selfie.jpg", "image/jpeg", jpeg);

        MvcResult mvcResult = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(file)
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-it-1-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.attendanceId").isNotEmpty())
                .andExpect(jsonPath("$.evidenceId").isNotEmpty())
                .andReturn();

        JsonNode json = objectMapper.readTree(mvcResult.getResponse().getContentAsString());
        UUID attendanceId = UUID.fromString(json.get("attendanceId").asText());
        UUID evidenceId = UUID.fromString(json.get("evidenceId").asText());

        Attendance attendance = attendanceRepository.findById(attendanceId).orElseThrow();
        assertThat(attendance.getStatus()).isEqualTo("PENDING");
        assertThat(attendance.getMethod()).isEqualTo("EVIDENCE");

        AttendanceEvidence evidence = evidenceRepository.findById(evidenceId).orElseThrow();
        createdStorageKeys.add(evidence.getStorageKey());
        assertThat(evidence.getMimeType()).isEqualTo("image/jpeg");
        assertThat(evidence.getFileSizeBytes()).isEqualTo(jpeg.length);
        assertThat(evidence.isProxy()).isFalse();
        assertThat(evidence.getSubmittedBy()).isEqualTo(student1Id);
        assertThat(evidence.getStorageKey()).doesNotContain("my-selfie");
        assertThat(evidenceStoragePort.exists(evidence.getStorageKey())).isTrue();

        // GET /attendance/me khôi phục PENDING
        mockMvc.perform(get("/api/v1/events/{id}/attendance/me", event.getId())
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.evidenceId").value(evidenceId.toString()));

        // Audit không lộ storageKey
        List<AuditLog> logs = auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc(
                "ATTENDANCE", attendanceId.toString()
        );
        assertThat(logs).hasSize(1);
        assertThat(logs.getFirst().getAction()).isEqualTo("ATTENDANCE_EVIDENCE_SUBMIT");
        assertThat(logs.getFirst().getDetails().toString()).doesNotContain(evidence.getStorageKey());
    }

    @Test
    @DisplayName("QE-42 IT 2: Hợp lệ trong +24h sau attendance_close_at kể cả khi cổng QR đã đóng, và từ chối sau +24h")
    void evidenceAllowedWithin24HoursAfterAttendanceCloseEvenWhenQrClosed() throws Exception {
        // Cổng điểm danh đã đóng cách đây 2 giờ (vẫn trong +24h)
        Event recentClosed = createPublishedEvent(
                AttendanceMethod.DYNAMIC_QR,
                Instant.now().minus(4, ChronoUnit.HOURS),
                Instant.now().minus(2, ChronoUnit.HOURS),
                null
        );
        registerStudent(recentClosed.getId(), student1Id);

        // QR check-in phải bị 409 ATTENDANCE_NOT_OPEN
        String qrToken = qrTokenService.issue(recentClosed.getId(), Instant.now(), 10);
        mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", recentClosed.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "qr-closed-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + qrToken + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));

        // Evidence vẫn nộp được 201 PENDING trong +24h
        byte[] png = EvidenceFileValidatorTest.createValidImage("png", 20, 20);
        MvcResult okRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", recentClosed.getId())
                        .file(new MockMultipartFile("file", "proof.png", "image/png", png))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-after-close-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        UUID evId = UUID.fromString(objectMapper.readTree(okRes.getResponse().getContentAsString()).get("evidenceId").asText());
        createdStorageKeys.add(evidenceRepository.findById(evId).orElseThrow().getStorageKey());

        // Sự kiện đã đóng cách đây 25 giờ (quá +24h mặc định) -> 409 ATTENDANCE_NOT_OPEN
        Event expiredEvent = createPublishedEvent(
                AttendanceMethod.EVIDENCE,
                Instant.now().minus(27, ChronoUnit.HOURS),
                Instant.now().minus(25, ChronoUnit.HOURS),
                null
        );
        registerStudent(expiredEvent.getId(), student1Id);

        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", expiredEvent.getId())
                        .file(new MockMultipartFile("file", "late.png", "image/png", png))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-too-late-" + UUID.randomUUID()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
    }

    @Test
    @DisplayName("QE-42 IT 3: Tôn trọng evidence_deadline tùy chỉnh (kể cả > 24h sau đóng điểm danh)")
    void honorsCustomEvidenceDeadlineBeyond24Hours() throws Exception {
        Event extendedDeadlineEvent = createPublishedEvent(
                AttendanceMethod.EVIDENCE,
                Instant.now().minus(32, ChronoUnit.HOURS),
                Instant.now().minus(30, ChronoUnit.HOURS),
                Instant.now().plus(6, ChronoUnit.HOURS) // > 24h sau attendance_close_at
        );
        registerStudent(extendedDeadlineEvent.getId(), student1Id);

        byte[] png = EvidenceFileValidatorTest.createValidImage("png", 16, 16);
        MvcResult okRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", extendedDeadlineEvent.getId())
                        .file(new MockMultipartFile("file", "custom.png", "image/png", png))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-custom-dl-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        UUID evId = UUID.fromString(objectMapper.readTree(okRes.getResponse().getContentAsString()).get("evidenceId").asText());
        createdStorageKeys.add(evidenceRepository.findById(evId).orElseThrow().getStorageKey());
    }

    @Test
    @DisplayName("QE-42 IT 4: Ảnh giả mạo (đổi đuôi) và ảnh đúng 5 MiB trả 422 INVALID_EVIDENCE_FILE, không tạo PENDING, không trừ lượt")
    void rejectsFakeAndFiveMiBFilesWithoutCreatingPendingOrConsumingAttempts() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.DYNAMIC_QR,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), student1Id);

        // 1. Ảnh giả mạo (.jpg nhưng nội dung text)
        MockMultipartFile fakeJpg = new MockMultipartFile(
                "file", "fake.jpg", "image/jpeg", "definitely not a jpeg".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(fakeJpg)
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-fake-" + UUID.randomUUID()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_EVIDENCE_FILE"));

        // 2. Ảnh đúng biên 5 MiB (5_242_880 bytes) -> phải bị từ chối
        byte[] basePng = EvidenceFileValidatorTest.createValidImage("png", 4, 4);
        byte[] exactFiveMiB = EvidenceFileValidatorTest.padPngToExactSize(
                basePng, EvidenceFileValidator.MAX_FILE_SIZE_BYTES_EXCLUSIVE
        );
        MockMultipartFile oversized = new MockMultipartFile("file", "5mb.png", "image/png", exactFiveMiB);
        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(oversized)
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-5mb-" + UUID.randomUUID()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_EVIDENCE_FILE"));

        // Không tạo PENDING và không trừ lượt tự động (counted = 0)
        assertThat(attendanceRepository.existsByEventIdAndStudentIdAndStatus(event.getId(), student1Id, "PENDING")).isFalse();
        assertThat(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(event.getId(), student1Id)).isZero();
    }

    @Test
    @DisplayName("QE-42 IT 5: Sinh viên đã hết 3 lượt thất bại QR vẫn nộp được Evidence 201 PENDING (A-04)")
    void studentExhaustedThreeQrAttemptsCanStillSubmitEvidence() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.DYNAMIC_QR,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), student1Id);

        for (int i = 1; i <= 3; i++) {
            mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", event.getId())
                            .header("Authorization", "Bearer " + student1Token)
                            .header("Idempotency-Key", "qr-fail-" + i + "-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"token\":\"qr1.invalid.token\"}"))
                    .andExpect(status().isUnprocessableEntity());
        }
        assertThat(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(event.getId(), student1Id)).isEqualTo(3);

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        MvcResult okRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(new MockMultipartFile("file", "fallback.jpg", "image/jpeg", jpeg))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-fallback-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        UUID evId = UUID.fromString(objectMapper.readTree(okRes.getResponse().getContentAsString()).get("evidenceId").asText());
        createdStorageKeys.add(evidenceRepository.findById(evId).orElseThrow().getStorageKey());
    }

    @Test
    @DisplayName("QE-42 IT 6: QR ACCEPTED ghi đè PENDING Evidence thành REJECTED (SUPERSEDED_BY_ACCEPTED)")
    void qrAcceptedSupersedesPendingEvidence() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.DYNAMIC_QR,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), student1Id);

        // Nộp Evidence -> PENDING
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        MvcResult evRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(new MockMultipartFile("file", "before-qr.jpg", "image/jpeg", jpeg))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-before-qr-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode evJson = objectMapper.readTree(evRes.getResponse().getContentAsString());
        UUID pendingAttId = UUID.fromString(evJson.get("attendanceId").asText());
        UUID evidenceId = UUID.fromString(evJson.get("evidenceId").asText());
        createdStorageKeys.add(evidenceRepository.findById(evidenceId).orElseThrow().getStorageKey());

        // Quét QR hợp lệ -> ACCEPTED
        String validToken = qrTokenService.issue(event.getId(), Instant.now(), 10);
        mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", event.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "qr-override-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + validToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // Kiểm tra PENDING cũ bị ghi đè
        Attendance oldPending = attendanceRepository.findById(pendingAttId).orElseThrow();
        assertThat(oldPending.getStatus()).isEqualTo("REJECTED");

        AttendanceEvidence updatedEvidence = evidenceRepository.findById(evidenceId).orElseThrow();
        assertThat(updatedEvidence.getRejectionReason()).isEqualTo("SUPERSEDED_BY_ACCEPTED");
        assertThat(updatedEvidence.getReviewedAt()).isNotNull();
        assertThat(updatedEvidence.getReviewedBy()).isNull();

        // Nộp Evidence lại sau khi đã ACCEPTED -> 409 ALREADY_CHECKED_IN
        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(new MockMultipartFile("file", "after-qr.jpg", "image/jpeg", jpeg))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-after-qr-" + UUID.randomUUID()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_CHECKED_IN"));
    }

    @Test
    @DisplayName("QE-42 IT 7: GPS ACCEPTED ghi đè PENDING Evidence thành REJECTED (SUPERSEDED_BY_ACCEPTED)")
    void gpsAcceptedSupersedesPendingEvidence() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.GPS,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        event.setGpsLat(13.7586);
        event.setGpsLng(109.2189);
        event.setAllowedRadiusMeters(50);
        eventRepository.saveAndFlush(event);
        registerStudent(event.getId(), student1Id);

        byte[] png = EvidenceFileValidatorTest.createValidImage("png", 20, 20);
        MvcResult evRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(new MockMultipartFile("file", "before-gps.png", "image/png", png))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-before-gps-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode evJson = objectMapper.readTree(evRes.getResponse().getContentAsString());
        UUID pendingAttId = UUID.fromString(evJson.get("attendanceId").asText());
        UUID evidenceId = UUID.fromString(evJson.get("evidenceId").asText());
        createdStorageKeys.add(evidenceRepository.findById(evidenceId).orElseThrow().getStorageKey());

        mockMvc.perform(post("/api/v1/events/{id}/attendance/gps", event.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "gps-override-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":13.7586,\"longitude\":109.2189,\"accuracyMeters\":15.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        assertThat(attendanceRepository.findById(pendingAttId).orElseThrow().getStatus()).isEqualTo("REJECTED");
        assertThat(evidenceRepository.findById(evidenceId).orElseThrow().getRejectionReason())
                .isEqualTo("SUPERSEDED_BY_ACCEPTED");
    }

    @Test
    @DisplayName("QE-42 IT 8: Replay cùng Idempotency-Key trả 200 OK; trùng key khác ảnh trả 400; nộp trùng khi đang PENDING trả 409")
    void idempotentReplayAndDuplicatePendingGuards() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.EVIDENCE,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), student1Id);

        byte[] img1 = EvidenceFileValidatorTest.createValidImage("jpg", 24, 24);
        byte[] img2 = EvidenceFileValidatorTest.createValidImage("png", 30, 30);
        String key = "ev-idem-" + UUID.randomUUID();

        MvcResult first = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(new MockMultipartFile("file", "one.jpg", "image/jpeg", img1))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", key))
                .andExpect(status().isCreated())
                .andReturn();
        String firstBody = first.getResponse().getContentAsString();
        UUID evidenceId = UUID.fromString(objectMapper.readTree(firstBody).get("evidenceId").asText());
        createdStorageKeys.add(evidenceRepository.findById(evidenceId).orElseThrow().getStorageKey());

        // Replay cùng key + cùng ảnh -> 200 OK, cùng payload
        MvcResult replay = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(new MockMultipartFile("file", "one.jpg", "image/jpeg", img1))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", key))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(replay.getResponse().getContentAsString()).isEqualTo(firstBody);

        // Cùng key + ảnh khác -> 400 VALIDATION_FAILED (IDEMPOTENCY_PAYLOAD_MISMATCH)
        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(new MockMultipartFile("file", "two.png", "image/png", img2))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", key))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.reason").value("IDEMPOTENCY_PAYLOAD_MISMATCH"));

        // Key mới khi đang có PENDING -> 409 VERSION_CONFLICT
        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(new MockMultipartFile("file", "two.png", "image/png", img2))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-dup-" + UUID.randomUUID()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
    }

    @Test
    @DisplayName("QE-42 IT 9: Nộp lại sau khi BCS REJECTED: hợp lệ trong hạn (201) và bị chặn khi quá hạn (409)")
    void resubmitAfterBcsRejectionAllowedWithinWindowAndBlockedAfterDeadline() throws Exception {
        byte[] png = EvidenceFileValidatorTest.createValidImage("png", 20, 20);

        // Trong hạn -> nộp lại được 201 PENDING
        Event openEvent = createPublishedEvent(
                AttendanceMethod.EVIDENCE,
                Instant.now().minus(1, ChronoUnit.HOURS),
                Instant.now().plus(1, ChronoUnit.HOURS),
                null
        );
        registerStudent(openEvent.getId(), student1Id);
        Attendance rejectedAtt = new Attendance(
                UUID.randomUUID(), openEvent.getId(), student1Id, "EVIDENCE", "REJECTED", Instant.now().minus(10, ChronoUnit.MINUTES)
        );
        attendanceRepository.saveAndFlush(rejectedAtt);
        AttendanceEvidence rejectedEv = new AttendanceEvidence(
                UUID.randomUUID(), rejectedAtt.getId(), openEvent.getId(), student1Id, student1Id,
                false, "ev_old_" + UUID.randomUUID() + ".png", "image/png", 512, Instant.now().minus(10, ChronoUnit.MINUTES)
        );
        rejectedEv.setReviewedAt(Instant.now().minus(5, ChronoUnit.MINUTES));
        rejectedEv.setRejectionReason("Ảnh mờ");
        evidenceRepository.saveAndFlush(rejectedEv);

        MvcResult resubmitOk = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", openEvent.getId())
                        .file(new MockMultipartFile("file", "clear.png", "image/png", png))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-resubmit-ok-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        UUID newEvId = UUID.fromString(objectMapper.readTree(resubmitOk.getResponse().getContentAsString()).get("evidenceId").asText());
        createdStorageKeys.add(evidenceRepository.findById(newEvId).orElseThrow().getStorageKey());

        // Quá hạn -> bị chặn 409 ATTENDANCE_NOT_OPEN
        Event closedEvent = createPublishedEvent(
                AttendanceMethod.EVIDENCE,
                Instant.now().minus(30, ChronoUnit.HOURS),
                Instant.now().minus(26, ChronoUnit.HOURS),
                null
        );
        registerStudent(closedEvent.getId(), student1Id);
        Attendance closedRej = new Attendance(
                UUID.randomUUID(), closedEvent.getId(), student1Id, "EVIDENCE", "REJECTED", Instant.now().minus(28, ChronoUnit.HOURS)
        );
        attendanceRepository.saveAndFlush(closedRej);

        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", closedEvent.getId())
                        .file(new MockMultipartFile("file", "late-resubmit.png", "image/png", png))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-resubmit-late-" + UUID.randomUUID()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
    }

    @Test
    @DisplayName("QE-42 IT 10: Đồng thời 2 request cùng Idempotency-Key chỉ tạo 1 hồ sơ và 1 ảnh; 2 key khác chỉ tạo 1 PENDING")
    void concurrentEvidenceUploadsMaintainSinglePendingAndSingleFile() throws Exception {
        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);

        // 1. 2 luồng cùng key
        Event sameKeyEvent = createPublishedEvent(
                AttendanceMethod.EVIDENCE,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(sameKeyEvent.getId(), student1Id);
        String sharedKey = "ev-conc-same-" + UUID.randomUUID();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            Callable<MvcResult> sameKeyTask = () -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", sameKeyEvent.getId())
                                .file(new MockMultipartFile("file", "same.jpg", "image/jpeg", jpeg))
                                .header("Authorization", "Bearer " + student1Token)
                                .header("Idempotency-Key", sharedKey))
                        .andReturn();
            };
            Future<MvcResult> f1 = pool.submit(sameKeyTask);
            Future<MvcResult> f2 = pool.submit(sameKeyTask);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            MvcResult r1 = f1.get(15, TimeUnit.SECONDS);
            MvcResult r2 = f2.get(15, TimeUnit.SECONDS);
            List<Integer> statuses = List.of(r1.getResponse().getStatus(), r2.getResponse().getStatus());
            assertThat(statuses).containsExactlyInAnyOrder(201, 200);
            assertThat(r1.getResponse().getContentAsString()).isEqualTo(r2.getResponse().getContentAsString());

            List<Attendance> pendingList = attendanceRepository.findAllByEventIdAndStudentIdAndStatus(
                    sameKeyEvent.getId(), student1Id, "PENDING"
            );
            assertThat(pendingList).hasSize(1);
            List<AttendanceEvidence> evList = evidenceRepository.findByAttendanceIdIn(
                    List.of(pendingList.getFirst().getId())
            );
            assertThat(evList).hasSize(1);
            createdStorageKeys.add(evList.getFirst().getStorageKey());

            // 2. 2 luồng khác key
            Event diffKeyEvent = createPublishedEvent(
                    AttendanceMethod.EVIDENCE,
                    Instant.now().minus(10, ChronoUnit.MINUTES),
                    Instant.now().plus(30, ChronoUnit.MINUTES),
                    null
            );
            registerStudent(diffKeyEvent.getId(), student1Id);

            CountDownLatch ready2 = new CountDownLatch(2);
            CountDownLatch start2 = new CountDownLatch(1);
            Callable<MvcResult> diffTask1 = () -> {
                ready2.countDown();
                start2.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", diffKeyEvent.getId())
                                .file(new MockMultipartFile("file", "d1.jpg", "image/jpeg", jpeg))
                                .header("Authorization", "Bearer " + student1Token)
                                .header("Idempotency-Key", "ev-conc-d1-" + UUID.randomUUID()))
                        .andReturn();
            };
            Callable<MvcResult> diffTask2 = () -> {
                ready2.countDown();
                start2.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", diffKeyEvent.getId())
                                .file(new MockMultipartFile("file", "d2.jpg", "image/jpeg", jpeg))
                                .header("Authorization", "Bearer " + student1Token)
                                .header("Idempotency-Key", "ev-conc-d2-" + UUID.randomUUID()))
                        .andReturn();
            };
            Future<MvcResult> d1 = pool.submit(diffTask1);
            Future<MvcResult> d2 = pool.submit(diffTask2);
            assertThat(ready2.await(5, TimeUnit.SECONDS)).isTrue();
            start2.countDown();

            List<Integer> diffStatuses = List.of(
                    d1.get(15, TimeUnit.SECONDS).getResponse().getStatus(),
                    d2.get(15, TimeUnit.SECONDS).getResponse().getStatus()
            );
            assertThat(diffStatuses).containsExactlyInAnyOrder(201, 409);

            List<Attendance> diffPending = attendanceRepository.findAllByEventIdAndStudentIdAndStatus(
                    diffKeyEvent.getId(), student1Id, "PENDING"
            );
            assertThat(diffPending).hasSize(1);
            List<AttendanceEvidence> diffEvs = evidenceRepository.findByAttendanceIdIn(
                    List.of(diffPending.getFirst().getId())
            );
            assertThat(diffEvs).hasSize(1);
            createdStorageKeys.add(diffEvs.getFirst().getStorageKey());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("QE-42 IT 11: Evidence và QR chạy đồng thời -> trạng thái cuối nhất quán ACCEPTED, không còn PENDING")
    void concurrentEvidenceAndQrProduceConsistentAcceptedState() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.DYNAMIC_QR,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), student1Id);

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 20, 20);
        String validToken = qrTokenService.issue(event.getId(), Instant.now(), 10);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            Future<MvcResult> qrFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", event.getId())
                                .header("Authorization", "Bearer " + student1Token)
                                .header("Idempotency-Key", "qr-race-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"token\":\"" + validToken + "\"}"))
                        .andReturn();
            });
            Future<MvcResult> evFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                                .file(new MockMultipartFile("file", "race.jpg", "image/jpeg", jpeg))
                                .header("Authorization", "Bearer " + student1Token)
                                .header("Idempotency-Key", "ev-race-" + UUID.randomUUID()))
                        .andReturn();
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            MvcResult qrResult = qrFuture.get(15, TimeUnit.SECONDS);
            MvcResult evResult = evFuture.get(15, TimeUnit.SECONDS);

            assertThat(qrResult.getResponse().getStatus()).isEqualTo(200);
            assertThat(evResult.getResponse().getStatus()).isIn(201, 409);

            // Trạng thái cuối: đúng 1 ACCEPTED, 0 PENDING
            assertThat(attendanceRepository.existsByEventIdAndStudentIdAndStatus(event.getId(), student1Id, "ACCEPTED"))
                    .isTrue();
            assertThat(attendanceRepository.findAllByEventIdAndStudentIdAndStatus(event.getId(), student1Id, "PENDING"))
                    .isEmpty();

            if (evResult.getResponse().getStatus() == 201) {
                UUID evId = UUID.fromString(
                        objectMapper.readTree(evResult.getResponse().getContentAsString()).get("evidenceId").asText()
                );
                AttendanceEvidence ev = evidenceRepository.findById(evId).orElseThrow();
                createdStorageKeys.add(ev.getStorageKey());
                assertThat(ev.getRejectionReason()).isEqualTo("SUPERSEDED_BY_ACCEPTED");
            }

            // GET /attendance/me sau tải lại hiển thị ACCEPTED
            mockMvc.perform(get("/api/v1/events/{id}/attendance/me", event.getId())
                            .header("Authorization", "Bearer " + student1Token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ACCEPTED"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("QE-42 IT 12: Tạo và sửa sự kiện kèm evidenceDeadline qua API sự kiện rồi nộp ảnh theo hạn đã đặt (> 24h)")
    void createAndUpdateEventWithCustomEvidenceDeadlineViaApiThenSubmitEvidence() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant openAt = now.minus(32, ChronoUnit.HOURS);
        Instant closeAt = now.minus(30, ChronoUnit.HOURS);
        Instant invalidDeadline = closeAt.minus(1, ChronoUnit.MINUTES);
        Instant initialDeadline = closeAt.plus(36, ChronoUnit.HOURS);
        Instant updatedDeadline = closeAt.plus(72, ChronoUnit.HOURS);

        // 1. evidenceDeadline < attendanceCloseAt -> 400 VALIDATION_FAILED
        String invalidPayload = """
                {
                  "title": "Hội thảo hạn riêng không hợp lệ",
                  "description": "Kiểm thử validate evidenceDeadline",
                  "location": "Hội trường A",
                  "startAt": "%s",
                  "endAt": "%s",
                  "registrationDeadline": "%s",
                  "attendanceOpenAt": "%s",
                  "attendanceCloseAt": "%s",
                  "attendanceMethod": "EVIDENCE",
                  "quotaTotal": 50,
                  "audienceClassIds": ["%s"],
                  "activityType": "SEMINAR",
                  "activityPoints": 5,
                  "evidenceDeadline": "%s"
                }
                """.formatted(
                openAt, closeAt.plus(1, ChronoUnit.HOURS), openAt.minus(1, ChronoUnit.HOURS),
                openAt, closeAt, k49ClassId, invalidDeadline
        );
        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.evidenceDeadline").isNotEmpty());

        // 2. Tạo sự kiện với evidenceDeadline = closeAt + 36h
        String createPayload = """
                {
                  "title": "Hội thảo hạn riêng 36h",
                  "description": "Kiểm thử tạo evidenceDeadline qua API",
                  "location": "Hội trường A",
                  "startAt": "%s",
                  "endAt": "%s",
                  "registrationDeadline": "%s",
                  "attendanceOpenAt": "%s",
                  "attendanceCloseAt": "%s",
                  "attendanceMethod": "EVIDENCE",
                  "quotaTotal": 50,
                  "audienceClassIds": ["%s"],
                  "activityType": "SEMINAR",
                  "activityPoints": 5,
                  "evidenceDeadline": "%s"
                }
                """.formatted(
                openAt, closeAt.plus(1, ChronoUnit.HOURS), openAt.minus(1, ChronoUnit.HOURS),
                openAt, closeAt, k49ClassId, initialDeadline
        );
        MvcResult createResult = mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.evidenceDeadline").value(initialDeadline.toString()))
                .andReturn();
        JsonNode createdNode = objectMapper.readTree(createResult.getResponse().getContentAsString());
        UUID eventId = UUID.fromString(createdNode.get("id").asText());
        int version = createdNode.get("version").asInt();

        // 3. Sửa sự kiện nâng evidenceDeadline lên closeAt + 72h
        String updatePayload = """
                {
                  "title": "Hội thảo hạn riêng 72h",
                  "description": "Kiểm thử cập nhật evidenceDeadline qua API",
                  "location": "Hội trường A",
                  "startAt": "%s",
                  "endAt": "%s",
                  "registrationDeadline": "%s",
                  "attendanceOpenAt": "%s",
                  "attendanceCloseAt": "%s",
                  "attendanceMethod": "EVIDENCE",
                  "quotaTotal": 50,
                  "audienceClassIds": ["%s"],
                  "activityType": "SEMINAR",
                  "activityPoints": 5,
                  "version": %d,
                  "evidenceDeadline": "%s"
                }
                """.formatted(
                openAt, closeAt.plus(1, ChronoUnit.HOURS), openAt.minus(1, ChronoUnit.HOURS),
                openAt, closeAt, k49ClassId, version, updatedDeadline
        );
        mockMvc.perform(put("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.evidenceDeadline").value(updatedDeadline.toString()));

        // 4. Preview & publish sự kiện, đăng ký SV và nộp ảnh sau 30h (> mặc định 24h nhưng <= 72h)
        MvcResult previewRes = mockMvc.perform(post("/api/v1/events/{id}/preview", eventId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn();
        int previewVersion = objectMapper.readTree(previewRes.getResponse().getContentAsString())
                .get("previewVersion").asInt();

        mockMvc.perform(post("/api/v1/events/{id}/publish", eventId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirm\":true,\"previewVersion\":" + previewVersion + "}"))
                .andExpect(status().isOk());

        registerStudent(eventId, student1Id);

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 24, 24);
        MvcResult submitRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", eventId)
                        .file(new MockMultipartFile("file", "custom-api-deadline.jpg", "image/jpeg", jpeg))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "ev-api-deadline-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        UUID evidenceId = UUID.fromString(
                objectMapper.readTree(submitRes.getResponse().getContentAsString()).get("evidenceId").asText()
        );
        createdStorageKeys.add(evidenceRepository.findById(evidenceId).orElseThrow().getStorageKey());
    }

    private Event createPublishedEvent(
            AttendanceMethod method,
            Instant openAt,
            Instant closeAt,
            Instant evidenceDeadline
    ) {
        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                "Evidence IT " + UUID.randomUUID(),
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
                "SEMINAR",
                5,
                Set.of(k49ClassId)
        );
        event.setEvidenceDeadline(evidenceDeadline);
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(Instant.now().minus(2, ChronoUnit.HOURS));
        event.setPublishedBy(ownerId);
        return eventRepository.saveAndFlush(event);
    }

    private void registerStudent(UUID eventId, UUID studentId) {
        Instant regTime = Instant.now().minus(3, ChronoUnit.HOURS);
        Registration reg = new Registration(
                UUID.randomUUID(),
                eventId,
                studentId,
                RegistrationStatus.REGISTERED,
                regTime,
                regTime
        );
        registrationRepository.saveAndFlush(reg);
    }
}
