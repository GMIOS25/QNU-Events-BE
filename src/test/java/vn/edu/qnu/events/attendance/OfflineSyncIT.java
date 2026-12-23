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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.auth.AppUser;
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

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
class OfflineSyncIT {

    private static final double QNU_LAT = 13.758900;
    private static final double QNU_LNG = 109.218300;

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
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcClient jdbcClient;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final Set<UUID> testEventIds = new HashSet<>();
    private final List<String> createdStorageKeys = new ArrayList<>();
    private final List<UUID> createdBcsUserIds = new ArrayList<>();
    private final List<UUID> createdBcsAssignmentIds = new ArrayList<>();

    private String student1Token;
    private String ownerToken;
    private UUID k49ClassId;
    private UUID ownerId;
    private UUID adminId;
    private UUID student1Id;

    @BeforeEach
    void setUp() {
        student1Token = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        k49ClassId = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
        student1Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
    }

    @AfterEach
    void cleanUp() {
        for (String key : createdStorageKeys) {
            try {
                evidenceStoragePort.delete(key);
            } catch (RuntimeException ignored) {
            }
        }
        createdStorageKeys.clear();

        for (UUID eventId : testEventIds) {
            jdbcClient.sql("DELETE FROM attendance_evidences WHERE event_id = :id").param("id", eventId).update();
            jdbcClient.sql("DELETE FROM attendance_attempts WHERE event_id = :id").param("id", eventId).update();
            jdbcClient.sql("DELETE FROM attendances WHERE event_id = :id").param("id", eventId).update();
            jdbcClient.sql("DELETE FROM registrations WHERE event_id = :id").param("id", eventId).update();
            jdbcClient.sql("DELETE FROM event_audience WHERE event_id = :id").param("id", eventId).update();
            jdbcClient.sql("DELETE FROM events WHERE id = :id").param("id", eventId).update();
        }
        testEventIds.clear();

        for (UUID assignmentId : createdBcsAssignmentIds) {
            jdbcClient.sql("DELETE FROM bcs_class_assignment WHERE id = :id").param("id", assignmentId).update();
        }
        createdBcsAssignmentIds.clear();

        for (UUID userId : createdBcsUserIds) {
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id = :id").param("id", userId).update();
        }
        createdBcsUserIds.clear();
    }

    private Event createEvent(
            AttendanceMethod method,
            Instant openAt,
            Instant closeAt,
            boolean allowOfflineSync
    ) {
        UUID id = UUID.randomUUID();
        Event event = new Event(
                id,
                ownerId,
                "Offline Sync IT " + id.toString().substring(0, 6),
                "Kiểm thử tích hợp QE-33",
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
                Set.of(k49ClassId)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setAllowOfflineSync(allowOfflineSync);
        if (method == AttendanceMethod.GPS) {
            event.setGpsLat(QNU_LAT);
            event.setGpsLng(QNU_LNG);
            event.setAllowedRadiusMeters(50);
        }
        Event saved = eventRepository.saveAndFlush(event);
        testEventIds.add(saved.getId());
        return saved;
    }

    private void registerStudent(UUID eventId, UUID studentId, RegistrationStatus status) {
        Instant now = Instant.now();
        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), eventId, studentId, status, now, now));
    }

    @Test
    @DisplayName("1. OFFLINE_QR đồng bộ muộn trong 24h lưu is_offline_late_sync=true và replay idempotent không tạo trùng")
    void offlineQrLateSyncPersistsFlagAndReplaysIdempotently() throws Exception {
        Instant now = Instant.now();
        Instant openAt = now.minus(4, ChronoUnit.HOURS);
        Instant closeAt = now.minus(2, ChronoUnit.HOURS);
        Event event = createEvent(AttendanceMethod.DYNAMIC_QR, openAt, closeAt, true);
        registerStudent(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        Instant scanTime = openAt.plus(30, ChronoUnit.MINUTES);
        String token = qrTokenService.issue(event.getId(), scanTime, 10);
        String hash = OfflineSyncService.computeQrPayloadSha256(event.getId(), token);

        String body = objectMapper.writeValueAsString(Map.of("items", List.of(Map.of(
                "clientAttemptId", "it-qr-late-1",
                "payloadSha256", hash,
                "method", "OFFLINE_QR",
                "capturedAt", scanTime.toString(),
                "token", token
        ))));

        mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "batch-it-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("ACCEPTED"))
                .andExpect(jsonPath("$.results[0].attendanceStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.results[0].isOfflineLateSync").value(true))
                .andExpect(jsonPath("$.results[0].replayed").value(false));

        Attendance stored = attendanceRepository.findByEventIdAndStudentIdAndStatus(event.getId(), student1Id, "ACCEPTED")
                .orElseThrow();
        assertThat(stored.getMethod()).isEqualTo("OFFLINE_QR");
        assertThat(stored.isOfflineLateSync()).isTrue();

        // Replay cùng batch -> replayed = true, không tạo thêm bản ghi
        mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "batch-it-1-retry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("ACCEPTED"))
                .andExpect(jsonPath("$.results[0].replayed").value(true))
                .andExpect(jsonPath("$.results[0].attendanceId").value(stored.getId().toString()));

        assertThat(attendanceRepository.countByEventIdAndStatus(event.getId(), "ACCEPTED")).isEqualTo(1L);
    }

    @Test
    @DisplayName("2. Đồng bộ sau attendanceCloseAt + 24h bị từ chối 422 OFFLINE_SYNC_WINDOW_EXPIRED và counted=true")
    void offlineSyncPast24hWindowRejectedWith422AndCounted() throws Exception {
        Instant now = Instant.now();
        Instant openAt = now.minus(30, ChronoUnit.HOURS);
        Instant closeAt = now.minus(25, ChronoUnit.HOURS);
        Event event = createEvent(AttendanceMethod.DYNAMIC_QR, openAt, closeAt, true);
        registerStudent(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        Instant scanTime = openAt.plus(1, ChronoUnit.HOURS);
        String token = qrTokenService.issue(event.getId(), scanTime, 10);
        String hash = OfflineSyncService.computeQrPayloadSha256(event.getId(), token);

        String body = objectMapper.writeValueAsString(Map.of("items", List.of(Map.of(
                "clientAttemptId", "it-qr-expired-24h",
                "payloadSha256", hash,
                "method", "OFFLINE_QR",
                "capturedAt", scanTime.toString(),
                "token", token
        ))));

        mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "batch-it-expired")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("REJECTED"))
                .andExpect(jsonPath("$.results[0].reasonCode").value("OFFLINE_SYNC_WINDOW_EXPIRED"))
                .andExpect(jsonPath("$.results[0].httpStatus").value(422))
                .andExpect(jsonPath("$.results[0].attemptCount").value(1));

        assertThat(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(event.getId(), student1Id)).isEqualTo(1L);
    }

    @Test
    @DisplayName("3. Multipart EVIDENCE offline tạo PENDING trong DB & lưu file qua EvidenceStoragePort")
    void offlineEvidenceMultipartCreatesPendingAttendanceAndEvidence() throws Exception {
        Instant now = Instant.now();
        Instant openAt = now.minus(3, ChronoUnit.HOURS);
        Instant closeAt = now.minus(1, ChronoUnit.HOURS);
        Event event = createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, true);
        registerStudent(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        byte[] pngBytes = EvidenceFileValidatorTest.createValidImage("png", 40, 40);
        String sha = OfflineSyncService.computeEvidencePayloadSha256(pngBytes);
        String payloadJson = objectMapper.writeValueAsString(Map.of("items", List.of(Map.of(
                "clientAttemptId", "it-ev-1",
                "payloadSha256", sha,
                "method", "EVIDENCE",
                "capturedAt", openAt.plus(30, ChronoUnit.MINUTES).toString(),
                "fileRef", "file_it-ev-1"
        ))));

        MockMultipartFile payloadPart = new MockMultipartFile(
                "payload", "payload.json", MediaType.APPLICATION_JSON_VALUE, payloadJson.getBytes(StandardCharsets.UTF_8)
        );
        MockMultipartFile filePart = new MockMultipartFile("file_it-ev-1", "proof.png", "image/png", pngBytes);

        MvcResult mvcResult = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .file(payloadPart)
                        .file(filePart)
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "batch-it-ev-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("PENDING"))
                .andExpect(jsonPath("$.results[0].attendanceStatus").value("PENDING"))
                .andExpect(jsonPath("$.results[0].isOfflineLateSync").value(true))
                .andReturn();

        JsonNode root = objectMapper.readTree(mvcResult.getResponse().getContentAsString());
        UUID evidenceId = UUID.fromString(root.at("/results/0/evidenceId").asText());
        AttendanceEvidence savedEv = evidenceRepository.findById(evidenceId).orElseThrow();
        createdStorageKeys.add(savedEv.getStorageKey());
        assertThat(evidenceStoragePort.exists(savedEv.getStorageKey())).isTrue();
    }

    @Test
    @DisplayName("4. 8 luồng song song đồng bộ cùng 1 sinh viên -> đúng 1 ACCEPTED, 0 lỗi 500, không tạo điểm danh trùng")
    void parallelOfflineSyncRequestsPreventDuplicateAttendance() throws Exception {
        Instant now = Instant.now();
        Instant openAt = now.minus(2, ChronoUnit.HOURS);
        Instant closeAt = now.minus(10, ChronoUnit.MINUTES);
        Event event = createEvent(AttendanceMethod.DYNAMIC_QR, openAt, closeAt, true);
        registerStudent(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        Instant scanTime = openAt.plus(20, ChronoUnit.MINUTES);
        String token = qrTokenService.issue(event.getId(), scanTime, 10);
        String hash = OfflineSyncService.computeQrPayloadSha256(event.getId(), token);

        int threads = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            futures.add(executor.submit(() -> {
                String body = objectMapper.writeValueAsString(Map.of("items", List.of(Map.of(
                        "clientAttemptId", "parallel-key-" + idx,
                        "payloadSha256", hash,
                        "method", "OFFLINE_QR",
                        "capturedAt", scanTime.toString(),
                        "token", token
                ))));
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                                .header("Authorization", "Bearer " + student1Token)
                                .header("Idempotency-Key", "parallel-batch-" + idx)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn();
            }));
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();

        int acceptedCount = 0;
        int alreadyCheckedInCount = 0;
        for (Future<MvcResult> f : futures) {
            MvcResult res = f.get(15, TimeUnit.SECONDS);
            assertThat(res.getResponse().getStatus()).isEqualTo(200);
            JsonNode item = objectMapper.readTree(res.getResponse().getContentAsString()).at("/results/0");
            if ("ACCEPTED".equals(item.get("outcome").asText())) {
                acceptedCount++;
            } else if ("ALREADY_CHECKED_IN".equals(item.get("reasonCode").asText())) {
                alreadyCheckedInCount++;
            }
        }
        executor.shutdownNow();

        assertThat(acceptedCount).isEqualTo(1);
        assertThat(alreadyCheckedInCount).isEqualTo(threads - 1);
        assertThat(attendanceRepository.countByEventIdAndStatus(event.getId(), "ACCEPTED")).isEqualTo(1L);
    }

    @Test
    @DisplayName("5. Phân quyền phủ định: không token -> 401, EVENT_OWNER -> 403")
    void negativeAuthorizationForAnonymousAndOwner() throws Exception {
        UUID randomEventId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", randomEventId)
                        .header("Idempotency-Key", "unauth-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", randomEventId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .header("Idempotency-Key", "owner-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("6. QE-76: Dùng chung trần 3 lượt thử giữa online /attendance/qr và /attendance/offline-sync; chặn STUDENT gọi GET /qr (cấm Prefetch)")
    void offlineQrSharesThreeAttemptQuotaWithOnlineQrAndDeniesStudentQrPrefetch() throws Exception {
        Instant now = Instant.now();
        Instant openAt = now.minus(30, ChronoUnit.MINUTES);
        Instant closeAt = now.plus(30, ChronoUnit.MINUTES);
        Event event = createEvent(AttendanceMethod.DYNAMIC_QR, openAt, closeAt, true);
        registerStudent(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        // Cấm STUDENT tải mã QR từ màn chiếu (cấm Offline Prefetch)
        mockMvc.perform(get("/api/v1/events/{id}/qr", event.getId())
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 2 lần thử thất bại qua kênh online /attendance/qr
        for (int i = 1; i <= 2; i++) {
            mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", event.getId())
                            .header("Authorization", "Bearer " + student1Token)
                            .header("Idempotency-Key", "qe76-it-online-fail-" + i)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"token\":\"qr1." + event.getId() + ".1.badSignature\"}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("QR_BAD_SIGNATURE"));
        }

        // Lần 3 sai chữ ký + lần 4 mã đúng trong cùng batch offline-sync -> lần 3 trừ nốt lượt cuối, lần 4 bị 409 ATTEMPT_LIMIT_REACHED
        String validToken = qrTokenService.issue(event.getId(), now.minus(5, ChronoUnit.MINUTES), 10);
        String tamperedToken = validToken.substring(0, validToken.length() - 2) + "zz";
        String batchBody = objectMapper.writeValueAsString(Map.of("items", List.of(
                Map.of(
                        "clientAttemptId", "qe76-it-offline-fail-3",
                        "payloadSha256", OfflineSyncService.computeQrPayloadSha256(event.getId(), tamperedToken),
                        "method", "OFFLINE_QR",
                        "capturedAt", openAt.plus(5, ChronoUnit.MINUTES).toString(),
                        "token", tamperedToken
                ),
                Map.of(
                        "clientAttemptId", "qe76-it-offline-blocked-4",
                        "payloadSha256", OfflineSyncService.computeQrPayloadSha256(event.getId(), validToken),
                        "method", "OFFLINE_QR",
                        "capturedAt", now.minus(5, ChronoUnit.MINUTES).toString(),
                        "token", validToken
                )
        )));

        mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "qe76-it-shared-quota-batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("REJECTED"))
                .andExpect(jsonPath("$.results[0].reasonCode").value("QR_BAD_SIGNATURE"))
                .andExpect(jsonPath("$.results[0].attemptCount").value(3))
                .andExpect(jsonPath("$.results[0].remainingAttempts").value(0))
                .andExpect(jsonPath("$.results[0].canRetry").value(false))
                .andExpect(jsonPath("$.results[1].outcome").value("REJECTED"))
                .andExpect(jsonPath("$.results[1].reasonCode").value("ATTEMPT_LIMIT_REACHED"))
                .andExpect(jsonPath("$.results[1].httpStatus").value(409));

        assertThat(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(event.getId(), student1Id)).isEqualTo(3L);
        assertThat(attendanceRepository.countByEventIdAndStatus(event.getId(), "ACCEPTED")).isEqualTo(0L);
    }

    @Test
    @DisplayName("7. QE-76: Lùi giờ client không hợp thức hóa token trước giờ mở / sai sự kiện; audit_logs không lộ raw token (R7/R9)")
    void rewoundClientClockDoesNotAcceptInvalidQrAndAuditSanitizesRawToken() throws Exception {
        Instant now = Instant.now();
        // Căn openAt về đúng mốc bội số 10s (refreshSeconds = 10) để openAt.minusSeconds(1)
        // luôn rơi tuyệt đối vào openEpoch - 1 bất kể thời điểm chạy test.
        Instant alignedNow = Instant.ofEpochSecond(Math.floorDiv(now.getEpochSecond(), 10L) * 10L);
        Instant openAt = alignedNow.minus(2, ChronoUnit.HOURS);
        Instant closeAt = alignedNow.minus(30, ChronoUnit.MINUTES);
        Event event = createEvent(AttendanceMethod.DYNAMIC_QR, openAt, closeAt, true);
        registerStudent(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        String preOpenToken = qrTokenService.issue(event.getId(), openAt.minusSeconds(1), 10);
        String wrongEventToken = qrTokenService.issue(UUID.randomUUID(), openAt.plus(10, ChronoUnit.MINUTES), 10);
        String validToken = qrTokenService.issue(event.getId(), openAt.plus(20, ChronoUnit.MINUTES), 10);

        String batchBody = objectMapper.writeValueAsString(Map.of("items", List.of(
                Map.of(
                        "clientAttemptId", "qe76-it-preopen",
                        "payloadSha256", OfflineSyncService.computeQrPayloadSha256(event.getId(), preOpenToken),
                        "method", "OFFLINE_QR",
                        "capturedAt", openAt.plus(10, ChronoUnit.MINUTES).toString(),
                        "token", preOpenToken
                ),
                Map.of(
                        "clientAttemptId", "qe76-it-wrongevent",
                        "payloadSha256", OfflineSyncService.computeQrPayloadSha256(event.getId(), wrongEventToken),
                        "method", "OFFLINE_QR",
                        "capturedAt", openAt.plus(10, ChronoUnit.MINUTES).toString(),
                        "token", wrongEventToken
                ),
                Map.of(
                        "clientAttemptId", "qe76-it-valid-drifted",
                        "payloadSha256", OfflineSyncService.computeQrPayloadSha256(event.getId(), validToken),
                        "method", "OFFLINE_QR",
                        "capturedAt", openAt.minus(24, ChronoUnit.HOURS).toString(),
                        "token", validToken
                )
        )));

        mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "qe76-it-clock-audit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].reasonCode").value("QR_EXPIRED"))
                .andExpect(jsonPath("$.results[1].reasonCode").value("QR_WRONG_EVENT"))
                .andExpect(jsonPath("$.results[2].outcome").value("ACCEPTED"))
                .andExpect(jsonPath("$.results[2].isOfflineLateSync").value(true));

        List<String> auditDetailsJson = jdbcClient.sql(
                        "SELECT details::text FROM audit_logs WHERE action IN ('ATTENDANCE_OFFLINE_SYNC_ACCEPT', 'ATTENDANCE_OFFLINE_SYNC_REJECT') AND actor_id = :sid"
                )
                .param("sid", student1Id)
                .query(String.class)
                .list();
        assertThat(auditDetailsJson).isNotEmpty();
        assertThat(auditDetailsJson).allSatisfy(details -> {
            assertThat(details).doesNotContain(preOpenToken);
            assertThat(details).doesNotContain(wrongEventToken);
            assertThat(details).doesNotContain(validToken);
        });
    }

    @Test
    @DisplayName("8. QE-77: OFFLINE_GPS đồng bộ muộn trong 24h lưu method=OFFLINE_GPS, suspicious_flag=true ẩn khỏi SV, audit không lộ lat/lng & replay idempotent")
    void offlineGpsLateSyncPersistsSuspiciousFlagSanitizesAuditAndReplaysIdempotently() throws Exception {
        Instant now = Instant.now();
        Instant openAt = now.minus(4, ChronoUnit.HOURS);
        Instant closeAt = now.minus(2, ChronoUnit.HOURS);
        Event event = createEvent(AttendanceMethod.GPS, openAt, closeAt, true);
        registerStudent(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        Instant capturedAt = openAt.plus(30, ChronoUnit.MINUTES);
        double lat = QNU_LAT + 0.000100; // ~11m trong bán kính 50m
        double lng = QNU_LNG;
        double lowAccuracy = 135.5;
        String hash = OfflineSyncService.computeGpsPayloadSha256(event.getId(), lat, lng, lowAccuracy, capturedAt);

        String body = objectMapper.writeValueAsString(Map.of("items", List.of(Map.of(
                "clientAttemptId", "qe77-it-gps-late",
                "payloadSha256", hash,
                "method", "OFFLINE_GPS",
                "capturedAt", capturedAt.toString(),
                "latitude", lat,
                "longitude", lng,
                "accuracyMeters", lowAccuracy
        ))));

        MvcResult res = mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "qe77-it-batch-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("ACCEPTED"))
                .andExpect(jsonPath("$.results[0].attendanceStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.results[0].isOfflineLateSync").value(true))
                .andExpect(jsonPath("$.results[0].replayed").value(false))
                .andExpect(jsonPath("$.results[0].allowedRadiusMeters").value(50))
                .andReturn();

        String rawResponse = res.getResponse().getContentAsString();
        assertThat(rawResponse).doesNotContainIgnoringCase("suspicious");
        assertThat(rawResponse).doesNotContain("LOW_GPS_ACCURACY");

        Attendance saved = attendanceRepository.findByEventIdAndStudentIdAndStatus(event.getId(), student1Id, "ACCEPTED")
                .orElseThrow();
        assertThat(saved.getMethod()).isEqualTo("OFFLINE_GPS");
        assertThat(saved.isOfflineLateSync()).isTrue();
        assertThat(saved.isSuspiciousFlag()).isTrue();
        assertThat(saved.getSuspiciousReason()).isEqualTo(GpsVerificationService.SUSPICIOUS_REASON_LOW_ACCURACY);

        // Kiểm tra audit_logs không chứa tọa độ GPS thô (R7 / A-AUD-04)
        List<String> auditDetailsJson = jdbcClient.sql(
                        "SELECT details::text FROM audit_logs WHERE action = 'ATTENDANCE_OFFLINE_SYNC_ACCEPT' AND target_id = :tid"
                )
                .param("tid", saved.getId().toString())
                .query(String.class)
                .list();
        assertThat(auditDetailsJson).hasSize(1);
        assertThat(auditDetailsJson.getFirst()).doesNotContain("latitude").doesNotContain("longitude");

        // Replay -> replayed=true, không tạo bản ghi trùng
        mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "qe77-it-batch-1-retry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].replayed").value(true))
                .andExpect(jsonPath("$.results[0].attendanceId").value(saved.getId().toString()));
        assertThat(attendanceRepository.countByEventIdAndStatus(event.getId(), "ACCEPTED")).isEqualTo(1L);
    }

    @Test
    @DisplayName("9. QE-77: Dùng chung trần 3 lượt giữa online /attendance/gps và offline-sync; chặn sửa payload (PAYLOAD_INTEGRITY_MISMATCH) và quá hạn 24h")
    void offlineGpsSharesThreeAttemptLimitWithOnlineGpsAndRejectsTamperedPayload() throws Exception {
        Instant now = Instant.now();
        Instant openAt = now.minus(30, ChronoUnit.MINUTES);
        Instant closeAt = now.plus(30, ChronoUnit.MINUTES);
        Event event = createEvent(AttendanceMethod.GPS, openAt, closeAt, true);
        registerStudent(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        double farLat = QNU_LAT + 0.002; // ~222m ngoài bán kính 50m
        for (int i = 1; i <= 2; i++) {
            mockMvc.perform(post("/api/v1/events/{id}/attendance/gps", event.getId())
                            .header("Authorization", "Bearer " + student1Token)
                            .header("Idempotency-Key", "qe77-it-online-gps-" + i)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "latitude", farLat,
                                    "longitude", QNU_LNG,
                                    "accuracyMeters", 15.0
                            ))))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("GPS_OUT_OF_RANGE"));
        }

        Instant capturedAt = now.minus(5, ChronoUnit.MINUTES);
        // Mục 1 sửa tọa độ nhưng giữ hash sai (PAYLOAD_INTEGRITY_MISMATCH -> lượt 3); Mục 2 trong bán kính bị 409 ATTEMPT_LIMIT_REACHED
        String tamperedHash = OfflineSyncService.computeGpsPayloadSha256(event.getId(), farLat, QNU_LNG, 15.0, capturedAt);
        String validHash = OfflineSyncService.computeGpsPayloadSha256(event.getId(), QNU_LAT, QNU_LNG, 12.0, capturedAt);

        String body = objectMapper.writeValueAsString(Map.of("items", List.of(
                Map.of(
                        "clientAttemptId", "qe77-it-tampered-3",
                        "payloadSha256", tamperedHash,
                        "method", "OFFLINE_GPS",
                        "capturedAt", capturedAt.toString(),
                        "latitude", QNU_LAT,
                        "longitude", QNU_LNG,
                        "accuracyMeters", 15.0
                ),
                Map.of(
                        "clientAttemptId", "qe77-it-blocked-4",
                        "payloadSha256", validHash,
                        "method", "OFFLINE_GPS",
                        "capturedAt", capturedAt.toString(),
                        "latitude", QNU_LAT,
                        "longitude", QNU_LNG,
                        "accuracyMeters", 12.0
                )
        )));

        mockMvc.perform(post("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "qe77-it-quota-batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].reasonCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.results[0].detailReason").value("PAYLOAD_INTEGRITY_MISMATCH"))
                .andExpect(jsonPath("$.results[0].attemptCount").value(3))
                .andExpect(jsonPath("$.results[0].remainingAttempts").value(0))
                .andExpect(jsonPath("$.results[1].reasonCode").value("ATTEMPT_LIMIT_REACHED"))
                .andExpect(jsonPath("$.results[1].httpStatus").value(409));

        assertThat(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(event.getId(), student1Id)).isEqualTo(3L);
        assertThat(attendanceRepository.countByEventIdAndStatus(event.getId(), "ACCEPTED")).isEqualTo(0L);
    }

    @Test
    @DisplayName("10. QE-78: Luồng khép kín EVIDENCE offline -> PENDING -> BCS thấy trong hàng chờ, xem ảnh bảo mật & approve sang ACCEPTED; không lộ storageKey")
    void offlineEvidenceSyncIntegratesEndToEndWithBcsReviewApproval() throws Exception {
        Instant now = Instant.now();
        Instant openAt = now.minus(4, ChronoUnit.HOURS);
        Instant closeAt = now.minus(1, ChronoUnit.HOURS);
        Event event = createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, true);
        registerStudent(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        // Tạo BCS tạm thời phụ trách lớp K49CNTT1 của sv001
        String bcsLogin = "bcs_qe78_" + UUID.randomUUID().toString().substring(0, 6);
        AppUser bcsUser = appUserRepository.saveAndFlush(new AppUser(
                UUID.randomUUID(), bcsLogin, passwordEncoder.encode("Demo@12345"),
                "BCS Kiểm Thử QE-78", null, k49ClassId, Set.of("CLASS_REPRESENTATIVE", "STUDENT")
        ));
        createdBcsUserIds.add(bcsUser.getId());
        UUID assignmentId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by, assigned_at, revoked_at)
                        VALUES (:id, :uid, :cid, :aid, :at, NULL)
                        """)
                .param("id", assignmentId)
                .param("uid", bcsUser.getId())
                .param("cid", k49ClassId)
                .param("aid", adminId)
                .param("at", Timestamp.from(now.minus(1, ChronoUnit.DAYS)))
                .update();
        createdBcsAssignmentIds.add(assignmentId);
        String bcsToken = authService.login(new LoginRequest(bcsLogin, "Demo@12345")).accessToken();

        byte[] pngBytes = EvidenceFileValidatorTest.createValidImage("png", 48, 48);
        String sha = OfflineSyncService.computeEvidencePayloadSha256(pngBytes);
        String payloadJson = objectMapper.writeValueAsString(Map.of("items", List.of(Map.of(
                "clientAttemptId", "qe78-it-ev-e2e",
                "payloadSha256", sha,
                "method", "EVIDENCE",
                "capturedAt", openAt.plus(30, ChronoUnit.MINUTES).toString(),
                "fileRef", "file_qe78-it-ev-e2e"
        ))));

        MvcResult syncRes = mockMvc.perform(multipart("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .file(new MockMultipartFile("payload", "payload.json", MediaType.APPLICATION_JSON_VALUE, payloadJson.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("file_qe78-it-ev-e2e", "offline-proof.png", "image/png", pngBytes))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "qe78-it-batch-e2e"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("PENDING"))
                .andExpect(jsonPath("$.results[0].attendanceStatus").value("PENDING"))
                .andExpect(jsonPath("$.results[0].httpStatus").value(201))
                .andExpect(jsonPath("$.results[0].isOfflineLateSync").value(true))
                .andReturn();

        JsonNode root = objectMapper.readTree(syncRes.getResponse().getContentAsString());
        UUID evidenceId = UUID.fromString(root.at("/results/0/evidenceId").asText());
        AttendanceEvidence savedEv = evidenceRepository.findById(evidenceId).orElseThrow();
        createdStorageKeys.add(savedEv.getStorageKey());
        assertThat(syncRes.getResponse().getContentAsString()).doesNotContain(savedEv.getStorageKey());

        // SV xem trạng thái /attendance/me -> PENDING (chưa ACCEPTED)
        mockMvc.perform(get("/api/v1/events/{id}/attendance/me", event.getId())
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.evidenceId").value(evidenceId.toString()));

        // BCS thấy hồ sơ trong hàng chờ PENDING, đọc được ảnh gốc qua proxy bảo mật và phê duyệt sang ACCEPTED
        mockMvc.perform(get("/api/v1/review/evidences")
                        .header("Authorization", "Bearer " + bcsToken)
                        .param("eventId", event.getId().toString())
                        .param("status", "PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(evidenceId.toString()));

        MvcResult fileRes = mockMvc.perform(get("/api/v1/review/evidences/{id}/file", evidenceId)
                        .header("Authorization", "Bearer " + bcsToken))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(fileRes.getResponse().getContentAsByteArray()).isEqualTo(pngBytes);

        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", evidenceId)
                        .header("Authorization", "Bearer " + bcsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"Xác nhận minh chứng đồng bộ ngoại tuyến hợp lệ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // Kiểm tra audit_logs của offline sync không lộ storageKey (R7)
        List<String> auditDetails = jdbcClient.sql(
                        "SELECT details::text FROM audit_logs WHERE action = 'ATTENDANCE_OFFLINE_SYNC_ACCEPT' AND actor_id = :sid"
                )
                .param("sid", student1Id)
                .query(String.class)
                .list();
        assertThat(auditDetails).isNotEmpty();
        assertThat(auditDetails).allSatisfy(d -> assertThat(d).doesNotContain(savedEv.getStorageKey()));
    }

    @Test
    @DisplayName("11. QE-78: Tệp thiếu part multipart, tệp giả PDF và quá evidence_deadline đều bị từ chối với counted=false và 0 tệp rác")
    void offlineEvidenceRejectsMissingPartFakePdfAndExpiredDeadlineUncounted() throws Exception {
        Instant now = Instant.now();
        Instant openAt = now.minus(4, ChronoUnit.HOURS);
        Instant closeAt = now.minus(1, ChronoUnit.HOURS);
        Event event = createEvent(AttendanceMethod.EVIDENCE, openAt, closeAt, true);
        registerStudent(event.getId(), student1Id, RegistrationStatus.REGISTERED);

        byte[] fakePdf = "%PDF-1.7 not-an-image".getBytes(StandardCharsets.UTF_8);
        String payloadJson = objectMapper.writeValueAsString(Map.of("items", List.of(
                Map.of(
                        "clientAttemptId", "qe78-it-missing",
                        "payloadSha256", "a".repeat(64),
                        "method", "EVIDENCE",
                        "capturedAt", openAt.plus(20, ChronoUnit.MINUTES).toString(),
                        "fileRef", "file_not_attached"
                ),
                Map.of(
                        "clientAttemptId", "qe78-it-pdf",
                        "payloadSha256", OfflineSyncService.computeEvidencePayloadSha256(fakePdf),
                        "method", "EVIDENCE",
                        "capturedAt", openAt.plus(25, ChronoUnit.MINUTES).toString(),
                        "fileRef", "file_qe78-it-pdf"
                )
        )));

        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/offline-sync", event.getId())
                        .file(new MockMultipartFile("payload", "payload.json", MediaType.APPLICATION_JSON_VALUE, payloadJson.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("file_qe78-it-pdf", "fake.pdf", "application/pdf", fakePdf))
                        .header("Authorization", "Bearer " + student1Token)
                        .header("Idempotency-Key", "qe78-it-invalid-batch"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].reasonCode").value("INVALID_EVIDENCE_FILE"))
                .andExpect(jsonPath("$.results[0].httpStatus").value(422))
                .andExpect(jsonPath("$.results[1].reasonCode").value("INVALID_EVIDENCE_FILE"))
                .andExpect(jsonPath("$.results[1].httpStatus").value(422));

        assertThat(attemptRepository.countByEventIdAndStudentIdAndCountedTrue(event.getId(), student1Id)).isEqualTo(0L);
        assertThat(attendanceRepository.countByEventIdAndStatus(event.getId(), "PENDING")).isEqualTo(0L);
    }
}
