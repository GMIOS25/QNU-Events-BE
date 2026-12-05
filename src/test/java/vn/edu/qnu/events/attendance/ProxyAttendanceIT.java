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
import vn.edu.qnu.events.evidence.EvidenceFileValidatorTest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;
import vn.edu.qnu.events.student.OrgClassRepository;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class ProxyAttendanceIT {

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

    private String sv1Token;
    private String sv2Token;
    private String sv3Token;
    private UUID k49Class1Id;
    private UUID k49Class2Id;
    private UUID ownerId;
    private UUID sv1Id;
    private UUID sv2Id;
    private UUID sv3Id;

    @BeforeEach
    void setUp() {
        sv1Token = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        sv2Token = authService.login(new LoginRequest("sv002", "Demo@12345")).accessToken();
        sv3Token = authService.login(new LoginRequest("sv003", "Demo@12345")).accessToken();
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        k49Class2Id = orgClassRepository.findByCode("K49CNTT2").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        sv1Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
        sv2Id = appUserRepository.findByLoginId("sv002").orElseThrow().getId();
        sv3Id = appUserRepository.findByLoginId("sv003").orElseThrow().getId();
    }

    @AfterEach
    void cleanUpUploadedFiles() {
        for (String key : createdStorageKeys) {
            evidenceStoragePort.delete(key);
        }
        createdStorageKeys.clear();
    }

    @Test
    @DisplayName("QE-19 IT 1: sv001 nộp minh chứng hộ sv002 bằng studentCode -> 201 PENDING (isProxy=true), DB lưu submitted_by != student_id và audit không lộ storageKey")
    void proxyUploadByStudentCodeCreatesPendingAndPreservesSubmitterAndTarget() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.DYNAMIC_QR,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), sv1Id);
        registerStudent(event.getId(), sv2Id);

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 40, 40);
        MockMultipartFile file = new MockMultipartFile("file", "two-students.jpg", "image/jpeg", jpeg);

        MvcResult mvcResult = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(file)
                        .param("studentCode", "4901040002")
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", "proxy-it-1-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.isProxy").value(true))
                .andExpect(jsonPath("$.attendanceId").isNotEmpty())
                .andExpect(jsonPath("$.evidenceId").isNotEmpty())
                .andReturn();

        JsonNode body = objectMapper.readTree(mvcResult.getResponse().getContentAsString());
        UUID attendanceId = UUID.fromString(body.get("attendanceId").asText());
        UUID evidenceId = UUID.fromString(body.get("evidenceId").asText());

        Attendance attendance = attendanceRepository.findById(attendanceId).orElseThrow();
        assertThat(attendance.getStudentId()).isEqualTo(sv2Id);
        assertThat(attendance.getMethod()).isEqualTo("PROXY_EVIDENCE");
        assertThat(attendance.getStatus()).isEqualTo("PENDING");

        AttendanceEvidence evidence = evidenceRepository.findById(evidenceId).orElseThrow();
        createdStorageKeys.add(evidence.getStorageKey());
        assertThat(evidence.getStudentId()).isEqualTo(sv2Id);
        assertThat(evidence.getSubmittedBy()).isEqualTo(sv1Id);
        assertThat(evidence.isProxy()).isTrue();
        assertThat(evidenceStoragePort.exists(evidence.getStorageKey())).isTrue();

        // sv002 xem GET /attendance/me thấy PENDING & isProxy=true; sv001 vẫn NOT_CHECKED_IN & 0 attempt counted
        mockMvc.perform(get("/api/v1/events/{id}/attendance/me", event.getId())
                        .header("Authorization", "Bearer " + sv2Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.evidenceId").value(evidenceId.toString()))
                .andExpect(jsonPath("$.isProxy").value(true));

        mockMvc.perform(get("/api/v1/events/{id}/attendance/me", event.getId())
                        .header("Authorization", "Bearer " + sv1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_CHECKED_IN"))
                .andExpect(jsonPath("$.attemptCount").value(0));

        // Audit log không lộ storageKey
        List<AuditLog> logs = auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc(
                "ATTENDANCE", attendanceId.toString()
        );
        assertThat(logs).isNotEmpty();
        AuditLog submitAudit = logs.stream()
                .filter(l -> "ATTENDANCE_PROXY_SUBMIT".equals(l.getAction()))
                .findFirst()
                .orElseThrow();
        assertThat(submitAudit.getActorId()).isEqualTo(sv1Id);
        assertThat(submitAudit.getDetails().toString()).doesNotContain(evidence.getStorageKey());
    }

    @Test
    @DisplayName("QE-19 IT 2 (QE-148): Proxy không bao giờ tự ACCEPTED và tách biệt tuyệt đối khỏi kênh QR/GPS")
    void proxyNeverAutoAcceptsAndQrGpsCannotProxyForAnotherStudent() throws Exception {
        Event qrEvent = createPublishedEvent(
                AttendanceMethod.DYNAMIC_QR,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(qrEvent.getId(), sv1Id);
        registerStudent(qrEvent.getId(), sv2Id);

        // Cố tình chèn targetStudentId/studentCode vào body /attendance/qr -> chỉ ghi nhận cho chính sv001, KHÔNG ghi cho sv002
        String qrToken = qrTokenService.issue(qrEvent.getId(), Instant.now(), 10);
        mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", qrEvent.getId())
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", "qr-attempt-proxy-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + qrToken + "\",\"targetStudentId\":\"" + sv2Id + "\",\"studentCode\":\"4901040002\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        assertThat(attendanceRepository.existsByEventIdAndStudentIdAndStatus(qrEvent.getId(), sv1Id, "ACCEPTED")).isTrue();
        assertThat(attendanceRepository.existsByEventIdAndStudentIdAndStatus(qrEvent.getId(), sv2Id, "ACCEPTED")).isFalse();

        // Tương tự cho kênh GPS: sv001 gửi kèm targetStudentId -> không thể điểm danh GPS hộ sv002
        Event gpsEvent = createPublishedEvent(
                AttendanceMethod.GPS,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        gpsEvent.setGpsLat(13.7586);
        gpsEvent.setGpsLng(109.2189);
        gpsEvent.setAllowedRadiusMeters(100);
        eventRepository.saveAndFlush(gpsEvent);
        registerStudent(gpsEvent.getId(), sv1Id);
        registerStudent(gpsEvent.getId(), sv2Id);

        mockMvc.perform(post("/api/v1/events/{id}/attendance/gps", gpsEvent.getId())
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", "gps-attempt-proxy-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":13.7586,\"longitude\":109.2189,\"accuracyMeters\":10.0,\"targetStudentId\":\"" + sv2Id + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        assertThat(attendanceRepository.existsByEventIdAndStudentIdAndStatus(gpsEvent.getId(), sv1Id, "ACCEPTED")).isTrue();
        assertThat(attendanceRepository.existsByEventIdAndStudentIdAndStatus(gpsEvent.getId(), sv2Id, "ACCEPTED")).isFalse();
    }

    @Test
    @DisplayName("QE-19 IT 3: Chặn self-proxy, chặn người nộp chưa đăng ký trước khi tra MSSV (403), thống nhất 404 cho mục tiêu ngoài phạm vi và chặn reason không rỗng (400)")
    void rejectsSelfProxyUnregisteredSubmitterOutOfScopeTargetAndReason() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.DYNAMIC_QR,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), sv1Id);
        byte[] png = EvidenceFileValidatorTest.createValidImage("png", 20, 20);

        // 1. Self-proxy -> 400 SELF_PROXY_NOT_ALLOWED
        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "self.png", "image/png", png))
                        .param("studentCode", "4901040001")
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", "proxy-self-" + UUID.randomUUID()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.reason").value("SELF_PROXY_NOT_ALLOWED"));

        // 2. Tài khoản chưa đăng ký (sv002) dò MSSV không tồn tại -> 403 NOT_REGISTERED trước khi tra MSSV
        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "probe.png", "image/png", png))
                        .param("studentCode", "9999999999")
                        .header("Authorization", "Bearer " + sv2Token)
                        .header("Idempotency-Key", "proxy-probe-" + UUID.randomUUID()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_REGISTERED"))
                .andExpect(jsonPath("$.details.reason").value("SUBMITTER_NOT_REGISTERED"));

        // 3. Người đã đăng ký (sv001) tra MSSV không tồn tại vs SV tồn tại nhưng chưa đăng ký -> CÙNG 404 trung tính
        MvcResult unknownRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "u1.png", "image/png", png))
                        .param("studentCode", "9999999999")
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", "proxy-u1-" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andReturn();
        MvcResult unregTargetRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "u2.png", "image/png", png))
                        .param("studentCode", "4901040002")
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", "proxy-u2-" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andReturn();
        assertThat(objectMapper.readTree(unregTargetRes.getResponse().getContentAsString()).get("message").asText())
                .isEqualTo(objectMapper.readTree(unknownRes.getResponse().getContentAsString()).get("message").asText());

        // 4. Request gửi kèm reason không rỗng -> 400 VALIDATION_FAILED (không trả 201 rồi âm thầm bỏ qua)
        registerStudent(event.getId(), sv2Id);
        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "reason.png", "image/png", png))
                        .param("studentCode", "4901040002")
                        .param("reason", "Bạn bị hết pin điện thoại")
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", "proxy-reason-" + UUID.randomUUID()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());
    }

    @Test
    @DisplayName("QE-19 IT 4: Cho phép sv001 (K49CNTT1) nộp hộ sv003 (K49CNTT2) cùng sự kiện sau khi cổng QR đóng nhưng còn trong hạn +24h")
    void allowsCrossClassProxyAfterQrCloseWithinDefault24hWindow() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.DYNAMIC_QR,
                Instant.now().minus(3, ChronoUnit.HOURS),
                Instant.now().minus(1, ChronoUnit.HOURS),
                null
        );
        registerStudent(event.getId(), sv1Id);
        registerStudent(event.getId(), sv3Id);

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 24, 24);
        MvcResult res = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "cross-class.jpg", "image/jpeg", jpeg))
                        .param("targetStudentId", sv3Id.toString())
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", "proxy-xclass-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.isProxy").value(true))
                .andReturn();

        UUID evId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("evidenceId").asText());
        createdStorageKeys.add(evidenceRepository.findById(evId).orElseThrow().getStorageKey());
    }

    @Test
    @DisplayName("QE-19 IT 5: Replay cùng Idempotency-Key trả 200 OK; đổi mục tiêu hoặc ảnh trả 400 IDEMPOTENCY_PAYLOAD_MISMATCH")
    void idempotentReplayAndMismatchChecks() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.EVIDENCE,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), sv1Id);
        registerStudent(event.getId(), sv2Id);
        registerStudent(event.getId(), sv3Id);

        byte[] img1 = EvidenceFileValidatorTest.createValidImage("jpg", 24, 24);
        byte[] img2 = EvidenceFileValidatorTest.createValidImage("png", 28, 28);
        String key = "proxy-idem-" + UUID.randomUUID();

        MvcResult first = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "one.jpg", "image/jpeg", img1))
                        .param("studentCode", "4901040002")
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", key))
                .andExpect(status().isCreated())
                .andReturn();
        String firstBody = first.getResponse().getContentAsString();
        UUID evId = UUID.fromString(objectMapper.readTree(firstBody).get("evidenceId").asText());
        createdStorageKeys.add(evidenceRepository.findById(evId).orElseThrow().getStorageKey());

        // Replay -> 200 OK cùng body
        MvcResult replay = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "one.jpg", "image/jpeg", img1))
                        .param("targetStudentId", sv2Id.toString())
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", key))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(replay.getResponse().getContentAsString()).isEqualTo(firstBody);

        // Đổi mục tiêu sang sv003 -> 400 mismatch
        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "one.jpg", "image/jpeg", img1))
                        .param("studentCode", "4901040003")
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", key))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.reason").value("IDEMPOTENCY_PAYLOAD_MISMATCH"));

        // Đổi ảnh -> 400 mismatch
        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "two.png", "image/png", img2))
                        .param("studentCode", "4901040002")
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", key))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.reason").value("IDEMPOTENCY_PAYLOAD_MISMATCH"));
    }

    @Test
    @DisplayName("QE-19 IT 6: Khi sv002 tự quét QR ACCEPTED sau khi được sv001 nộp hộ, hồ sơ Proxy PENDING chuyển REJECTED (SUPERSEDED_BY_ACCEPTED)")
    void qrAcceptedSupersedesPendingProxyEvidence() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.DYNAMIC_QR,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), sv1Id);
        registerStudent(event.getId(), sv2Id);

        byte[] jpeg = EvidenceFileValidatorTest.createValidImage("jpg", 24, 24);
        MvcResult proxyRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                        .file(new MockMultipartFile("file", "proxy.jpg", "image/jpeg", jpeg))
                        .param("studentCode", "4901040002")
                        .header("Authorization", "Bearer " + sv1Token)
                        .header("Idempotency-Key", "proxy-sup-" + UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode proxyBody = objectMapper.readTree(proxyRes.getResponse().getContentAsString());
        UUID pendingAttId = UUID.fromString(proxyBody.get("attendanceId").asText());
        UUID evidenceId = UUID.fromString(proxyBody.get("evidenceId").asText());
        createdStorageKeys.add(evidenceRepository.findById(evidenceId).orElseThrow().getStorageKey());

        String qrToken = qrTokenService.issue(event.getId(), Instant.now(), 10);
        mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", event.getId())
                        .header("Authorization", "Bearer " + sv2Token)
                        .header("Idempotency-Key", "qr-sup-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + qrToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        assertThat(attendanceRepository.findById(pendingAttId).orElseThrow().getStatus()).isEqualTo("REJECTED");
        assertThat(evidenceRepository.findById(evidenceId).orElseThrow().getRejectionReason())
                .isEqualTo("SUPERSEDED_BY_ACCEPTED");
    }

    @Test
    @DisplayName("QE-19 IT 7: 2 sinh viên nộp hộ cùng 1 bạn đồng thời -> đúng 1 bản ghi PENDING (1x201, 1x409); nộp hộ chéo đồng thời (sv1<->sv2) không deadlock")
    void concurrentProxySameTargetAndMutualProxyNoDeadlock() throws Exception {
        Event event = createPublishedEvent(
                AttendanceMethod.EVIDENCE,
                Instant.now().minus(10, ChronoUnit.MINUTES),
                Instant.now().plus(30, ChronoUnit.MINUTES),
                null
        );
        registerStudent(event.getId(), sv1Id);
        registerStudent(event.getId(), sv2Id);
        registerStudent(event.getId(), sv3Id);

        byte[] imgA = EvidenceFileValidatorTest.createValidImage("jpg", 22, 22);
        byte[] imgB = EvidenceFileValidatorTest.createValidImage("png", 26, 26);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Phần 1: sv001 và sv003 cùng nộp hộ cho sv002 đồng thời -> đúng 1 201 và 1 409
            CountDownLatch ready1 = new CountDownLatch(2);
            CountDownLatch start1 = new CountDownLatch(1);
            Callable<MvcResult> task1 = () -> {
                ready1.countDown();
                start1.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                                .file(new MockMultipartFile("file", "a.jpg", "image/jpeg", imgA))
                                .param("studentCode", "4901040002")
                                .header("Authorization", "Bearer " + sv1Token)
                                .header("Idempotency-Key", "race-p1-" + UUID.randomUUID()))
                        .andReturn();
            };
            Callable<MvcResult> task2 = () -> {
                ready1.countDown();
                start1.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                                .file(new MockMultipartFile("file", "b.png", "image/png", imgB))
                                .param("studentCode", "4901040002")
                                .header("Authorization", "Bearer " + sv3Token)
                                .header("Idempotency-Key", "race-p2-" + UUID.randomUUID()))
                        .andReturn();
            };

            Future<MvcResult> f1 = pool.submit(task1);
            Future<MvcResult> f2 = pool.submit(task2);
            assertThat(ready1.await(5, TimeUnit.SECONDS)).isTrue();
            start1.countDown();

            List<MvcResult> results1 = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            long createdCount = results1.stream().filter(r -> r.getResponse().getStatus() == 201).count();
            long conflictCount = results1.stream().filter(r -> r.getResponse().getStatus() == 409).count();
            assertThat(createdCount).isEqualTo(1);
            assertThat(conflictCount).isEqualTo(1);
            assertThat(attendanceRepository.findAllByEventIdAndStudentIdAndStatus(event.getId(), sv2Id, "PENDING"))
                    .hasSize(1);
            for (MvcResult r : results1) {
                if (r.getResponse().getStatus() == 201) {
                    UUID evId = UUID.fromString(objectMapper.readTree(r.getResponse().getContentAsString()).get("evidenceId").asText());
                    createdStorageKeys.add(evidenceRepository.findById(evId).orElseThrow().getStorageKey());
                }
            }

            // Phần 2: Nộp hộ chéo đồng thời (sv001 -> sv003 VÀ sv003 -> sv001) -> cả 2 đều 201, 0 deadlock
            CountDownLatch ready2 = new CountDownLatch(2);
            CountDownLatch start2 = new CountDownLatch(1);
            Future<MvcResult> m1 = pool.submit(() -> {
                ready2.countDown();
                start2.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                                .file(new MockMultipartFile("file", "m1.jpg", "image/jpeg", imgA))
                                .param("studentCode", "4901040003")
                                .header("Authorization", "Bearer " + sv1Token)
                                .header("Idempotency-Key", "mutual-1-" + UUID.randomUUID()))
                        .andReturn();
            });
            Future<MvcResult> m2 = pool.submit(() -> {
                ready2.countDown();
                start2.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", event.getId())
                                .file(new MockMultipartFile("file", "m2.png", "image/png", imgB))
                                .param("studentCode", "4901040001")
                                .header("Authorization", "Bearer " + sv3Token)
                                .header("Idempotency-Key", "mutual-2-" + UUID.randomUUID()))
                        .andReturn();
            });
            assertThat(ready2.await(5, TimeUnit.SECONDS)).isTrue();
            start2.countDown();

            MvcResult mr1 = m1.get(15, TimeUnit.SECONDS);
            MvcResult mr2 = m2.get(15, TimeUnit.SECONDS);
            assertThat(mr1.getResponse().getStatus()).isEqualTo(201);
            assertThat(mr2.getResponse().getStatus()).isEqualTo(201);
            for (MvcResult r : List.of(mr1, mr2)) {
                UUID evId = UUID.fromString(objectMapper.readTree(r.getResponse().getContentAsString()).get("evidenceId").asText());
                createdStorageKeys.add(evidenceRepository.findById(evId).orElseThrow().getStorageKey());
            }
        } finally {
            pool.shutdownNow();
        }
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
                "Proxy IT " + UUID.randomUUID(),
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
                Set.of(k49Class1Id, k49Class2Id)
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
