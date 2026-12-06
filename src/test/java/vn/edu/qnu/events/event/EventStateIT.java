package vn.edu.qnu.events.event;

import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;
import vn.edu.qnu.events.attendance.QrTokenService;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.evidence.EvidenceFileValidatorTest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventStateIT {

    private static final UUID K49CNTT1 = EventTestRequests.K49CNTT1;
    // Tọa độ Hội trường A - Trường Đại học Quy Nhơn, cùng với GpsAttendanceIT
    private static final double QNU_LAT = 13.758900;
    private static final double QNU_LON = 109.218300;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    @Autowired
    private EvidenceStoragePort evidenceStorage;

    @Autowired
    private QrTokenService qrTokenService;

    private String ownerToken;
    private String otherOwnerToken;
    private String registeredStudentToken;
    private String studentToken;
    private UUID ownerId;
    private final List<UUID> createdEventIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        otherOwnerToken = authService.login(new LoginRequest("owner02", "Demo@12345")).accessToken();
        registeredStudentToken = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        studentToken = authService.login(new LoginRequest("sv002", "Demo@12345")).accessToken();
        ownerId = userId("owner01");
    }

    @AfterEach
    void tearDown() {
        for (UUID eventId : createdEventIds) {
            EventLifecycleTestSupport.deleteEventRows(jdbcClient, evidenceStorage, eventId);
        }
    }

    @Test
    @DisplayName("QE-32: CLOSE_REG đóng đăng ký sớm, chặn đăng ký mới và giữ nguyên đăng ký cũ")
    void closeRegistrationBlocksNewRegistrationsAndKeepsExistingOnes() throws Exception {
        Instant now = Instant.now();
        Event event = publishedEvent("Hội thảo đóng đăng ký sớm", now.plus(1, ChronoUnit.DAYS),
                now.plus(2, ChronoUnit.DAYS), now.plus(2, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED);

        patchState(event.getId(), ownerToken, "CLOSE_REG")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.registrationClosedEarly").value(true))
                .andExpect(jsonPath("$.registrationOpen").value(false));

        assertThat(jdbcClient.sql("SELECT registration_closed_early FROM events WHERE id = :id")
                .param("id", event.getId()).query(Boolean.class).single()).isTrue();
        assertThat(jdbcClient.sql("SELECT count(*) FROM registrations WHERE event_id = :id")
                .param("id", event.getId()).query(Long.class).single()).isEqualTo(1L);

        mockMvc.perform(post("/api/v1/events/{id}/registrations", event.getId())
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));

        List<Map<String, Object>> audits = auditRows(event.getId(), "EVENT_STATE_CHANGED");
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0)).containsEntry("outcome", "SUCCESS");
        assertThat(detailsOf(audits.get(0))).containsExactlyInAnyOrderEntriesOf(Map.of(
                "action", "CLOSE_REG", "from", "OPEN", "to", "CLOSED"));
    }

    @Test
    @DisplayName("QE-32: lặp lại thao tác đã thành công trả trạng thái hiện tại, không tăng version, không ghi audit lần hai")
    void repeatedStateActionReturnsCurrentStateWithoutChangingAnything() throws Exception {
        Instant now = Instant.now();
        Event event = publishedEvent("Hội thảo lặp thao tác", now.plus(1, ChronoUnit.DAYS),
                now.plus(2, ChronoUnit.DAYS), now.plus(2, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));

        String first = patchState(event.getId(), ownerToken, "CLOSE_REG")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String second = patchState(event.getId(), ownerToken, "CLOSE_REG")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationClosedEarly").value(true))
                .andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<Integer>read(second, "$.version")).isEqualTo(JsonPath.<Integer>read(first, "$.version"));
        assertThat(JsonPath.<Integer>read(first, "$.version")).isEqualTo(event.getVersion() + 1);
        assertThat(auditRows(event.getId(), "EVENT_STATE_CHANGED")).hasSize(1);
    }

    @Test
    @DisplayName("QE-32: OPEN_REG mở lại đăng ký khi chưa quá hạn gốc và sinh viên đăng ký được lại")
    void reopenRegistrationBeforeOriginalDeadlineLetsStudentsRegister() throws Exception {
        Instant now = Instant.now();
        Event event = publishedEvent("Hội thảo mở lại đăng ký", now.plus(1, ChronoUnit.DAYS),
                now.plus(2, ChronoUnit.DAYS), now.plus(2, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));

        patchState(event.getId(), ownerToken, "CLOSE_REG").andExpect(status().isOk());

        patchState(event.getId(), ownerToken, "OPEN_REG")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationClosedEarly").value(false))
                .andExpect(jsonPath("$.registrationOpen").value(true));

        mockMvc.perform(post("/api/v1/events/{id}/registrations", event.getId())
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
    }

    @Test
    @DisplayName("QE-32: OPEN_REG sau hạn đăng ký gốc bị từ chối 409 REGISTRATION_CLOSED")
    void reopenRegistrationAfterOriginalDeadlineIsRejected() throws Exception {
        Instant now = Instant.now();
        Event event = publishedEvent("Hội thảo quá hạn đăng ký", now.minus(1, ChronoUnit.HOURS),
                now.plus(2, ChronoUnit.DAYS), now.plus(2, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));

        patchState(event.getId(), ownerToken, "OPEN_REG")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));

        assertThat(jdbcClient.sql("SELECT registration_closed_early FROM events WHERE id = :id")
                .param("id", event.getId()).query(Boolean.class).single()).isFalse();

        List<Map<String, Object>> audits = auditRows(event.getId(), "EVENT_STATE_CHANGED");
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0)).containsEntry("outcome", "DENIED").containsEntry("reason_code", "REGISTRATION_CLOSED");
        assertThat(detailsOf(audits.get(0))).containsExactlyInAnyOrderEntriesOf(Map.of("action", "OPEN_REG"));
    }

    @Test
    @DisplayName("QE-32: CLOSE_ATT, OPEN_ATT, AUTO_ATT trong khung điểm danh đổi attendanceManualState và attendanceOpen")
    void attendanceControlsInsideWindowChangeTheManualState() throws Exception {
        Instant now = Instant.now();
        Event event = publishedEvent("Hội thảo cổng điểm danh", now.plus(1, ChronoUnit.DAYS),
                now.minus(10, ChronoUnit.MINUTES), now.plus(1, ChronoUnit.HOURS));

        mockMvc.perform(get("/api/v1/events/{id}", event.getId())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attendanceManualState").value("AUTO"))
                .andExpect(jsonPath("$.registrationClosedEarly").value(false))
                .andExpect(jsonPath("$.attendanceOpen").value(true));

        patchState(event.getId(), ownerToken, "CLOSE_ATT")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attendanceManualState").value("CLOSED"))
                .andExpect(jsonPath("$.attendanceOpen").value(false));
        assertThat(jdbcClient.sql("SELECT attendance_manual_state FROM events WHERE id = :id")
                .param("id", event.getId()).query(String.class).single()).isEqualTo("CLOSED");

        patchState(event.getId(), ownerToken, "OPEN_ATT")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attendanceManualState").value("OPEN"))
                .andExpect(jsonPath("$.attendanceOpen").value(true));

        patchState(event.getId(), ownerToken, "AUTO_ATT")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attendanceManualState").value("AUTO"))
                .andExpect(jsonPath("$.attendanceOpen").value(true));
    }

    @Test
    @DisplayName("QE-32: CLOSE_ATT, OPEN_ATT, AUTO_ATT ngoài khung điểm danh đều trả 409 ATTENDANCE_NOT_OPEN và được ghi audit DENIED")
    void attendanceControlsOutsideWindowAreRejected() throws Exception {
        Instant now = Instant.now();
        Event upcoming = publishedEvent("Hội thảo chưa đến giờ điểm danh", now.plus(1, ChronoUnit.DAYS),
                now.plus(1, ChronoUnit.HOURS), now.plus(2, ChronoUnit.HOURS));
        Event finished = publishedEvent("Hội thảo đã hết giờ điểm danh", now.minus(1, ChronoUnit.DAYS),
                now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS));

        for (Event event : List.of(upcoming, finished)) {
            for (String action : List.of("OPEN_ATT", "AUTO_ATT", "CLOSE_ATT")) {
                patchState(event.getId(), ownerToken, action)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
            }
            assertThat(jdbcClient.sql("SELECT attendance_manual_state FROM events WHERE id = :id")
                    .param("id", event.getId()).query(String.class).single()).isEqualTo("AUTO");

            List<Map<String, Object>> audits = auditRows(event.getId(), "EVENT_STATE_CHANGED");
            assertThat(audits).hasSize(3).allSatisfy(audit -> {
                assertThat(audit).containsEntry("outcome", "DENIED").containsEntry("reason_code", "ATTENDANCE_NOT_OPEN");
                assertThat(detailsOf(audit)).containsKey("action");
            });
        }
    }

    @Test
    @DisplayName("QE-32: CLOSE_ATT chặn lấy mã QR và điểm danh, đăng ký của sinh viên vẫn còn")
    void closingAttendanceBlocksQrAndCheckIn() throws Exception {
        Instant now = Instant.now();
        Event event = publishedEvent("Hội thảo đóng điểm danh", now.plus(1, ChronoUnit.DAYS),
                now.minus(10, ChronoUnit.MINUTES), now.plus(1, ChronoUnit.HOURS));
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED);

        patchState(event.getId(), ownerToken, "CLOSE_ATT").andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/events/{id}/qr", event.getId())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));

        String token = qrTokenService.issue(event.getId(), Instant.now(), event.getQrRotationSeconds());
        mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", event.getId())
                        .header("Authorization", "Bearer " + registeredStudentToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));

        assertThat(jdbcClient.sql("SELECT count(*) FROM registrations WHERE event_id = :id AND status = 'REGISTERED'")
                .param("id", event.getId()).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    @DisplayName("QE-32: CLOSE_ATT trong khung chặn cả GPS, nộp minh chứng và nộp hộ")
    void closingAttendanceBlocksGpsEvidenceAndProxy() throws Exception {
        Instant now = Instant.now();
        Instant attendanceOpenAt = now.minus(10, ChronoUnit.MINUTES);
        Instant attendanceCloseAt = now.plus(1, ChronoUnit.HOURS);
        Event gpsEvent = publishedEvent("Hội thảo GPS khi đóng cổng", now.plus(1, ChronoUnit.DAYS),
                attendanceOpenAt, attendanceCloseAt);
        gpsEvent.setAttendanceMethod(AttendanceMethod.GPS);
        gpsEvent.setGpsLat(QNU_LAT);
        gpsEvent.setGpsLng(QNU_LON);
        gpsEvent.setAllowedRadiusMeters(50);
        eventRepository.saveAndFlush(gpsEvent);
        register(gpsEvent.getId(), userId("sv001"), RegistrationStatus.REGISTERED);
        register(gpsEvent.getId(), userId("sv002"), RegistrationStatus.REGISTERED);
        Event evidenceEvent = publishedEvent("Hội thảo minh chứng khi đóng cổng", now.plus(1, ChronoUnit.DAYS),
                attendanceOpenAt, attendanceCloseAt);
        evidenceEvent.setAttendanceMethod(AttendanceMethod.EVIDENCE);
        eventRepository.saveAndFlush(evidenceEvent);
        register(evidenceEvent.getId(), userId("sv001"), RegistrationStatus.REGISTERED);
        register(evidenceEvent.getId(), userId("sv002"), RegistrationStatus.REGISTERED);
        Event proxyEvent = publishedEvent("Hội thảo nộp hộ khi đóng cổng", now.plus(1, ChronoUnit.DAYS),
                attendanceOpenAt, attendanceCloseAt);
        register(proxyEvent.getId(), userId("sv001"), RegistrationStatus.REGISTERED);
        register(proxyEvent.getId(), userId("sv002"), RegistrationStatus.REGISTERED);

        // Làm chứng: khi cổng còn mở thì cả ba phương thức đều nhận
        checkInGps(gpsEvent.getId(), registeredStudentToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
        submitEvidence(evidenceEvent.getId(), registeredStudentToken).andExpect(status().isCreated());
        submitProxy(proxyEvent.getId(), registeredStudentToken, "4901040002").andExpect(status().isCreated());

        for (Event event : List.of(gpsEvent, evidenceEvent, proxyEvent)) {
            patchState(event.getId(), ownerToken, "CLOSE_ATT")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.attendanceManualState").value("CLOSED"));
        }

        checkInGps(gpsEvent.getId(), studentToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
        submitEvidence(evidenceEvent.getId(), studentToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
        submitProxy(proxyEvent.getId(), studentToken, "4901040001")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
    }

    @Test
    @DisplayName("QE-32: đóng điểm danh trong khung không khóa cửa sổ minh chứng và nộp hộ sau attendanceCloseAt")
    void manualCloseDoesNotLockEvidenceAndProxyAfterTheWindow() throws Exception {
        Instant now = Instant.now();
        // Khung kết thúc sau vài giây: CLOSE_ATT gọi trong khung, các kiểm tra phía dưới chạy khi khung đã hết
        Instant attendanceCloseAt = now.plus(8, ChronoUnit.SECONDS);
        Instant attendanceOpenAt = now.minus(10, ChronoUnit.MINUTES);
        Event evidenceEvent = publishedEvent("Hội thảo minh chứng sau khi đóng cổng", now.plus(1, ChronoUnit.DAYS),
                attendanceOpenAt, attendanceCloseAt);
        evidenceEvent.setAttendanceMethod(AttendanceMethod.EVIDENCE);
        eventRepository.saveAndFlush(evidenceEvent);
        register(evidenceEvent.getId(), userId("sv001"), RegistrationStatus.REGISTERED);
        Event proxyEvent = publishedEvent("Hội thảo nộp hộ sau khi đóng cổng", now.plus(1, ChronoUnit.DAYS),
                attendanceOpenAt, attendanceCloseAt);
        register(proxyEvent.getId(), userId("sv001"), RegistrationStatus.REGISTERED);
        register(proxyEvent.getId(), userId("sv002"), RegistrationStatus.REGISTERED);

        for (Event event : List.of(evidenceEvent, proxyEvent)) {
            patchState(event.getId(), ownerToken, "CLOSE_ATT")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.attendanceManualState").value("CLOSED"));
        }
        awaitPast(attendanceCloseAt);

        // Ngoài khung không mở lại được (A-EVT-04), nhưng cờ đóng cũng không còn chặn minh chứng và nộp hộ
        patchState(evidenceEvent.getId(), ownerToken, "OPEN_ATT")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
        submitEvidence(evidenceEvent.getId(), registeredStudentToken)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"));
        submitProxy(proxyEvent.getId(), studentToken, "4901040001")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.isProxy").value(true));
    }

    @Test
    @DisplayName("QE-32: đổi trạng thái yêu cầu chủ sự kiện, sự kiện đã công bố và action hợp lệ")
    void stateChangesRequireOwnerPublishedEventAndKnownAction() throws Exception {
        Instant now = Instant.now();
        Event draft = EventLifecycleTestSupport.newEvent(ownerId, "Hội thảo nháp QE-32", EventStatus.DRAFT,
                now.plus(1, ChronoUnit.DAYS), now.plus(2, ChronoUnit.DAYS), now.plus(2, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS),
                Set.of(K49CNTT1));
        createdEventIds.add(eventRepository.saveAndFlush(draft).getId());
        Event published = publishedEvent("Hội thảo quyền đổi trạng thái", now.plus(1, ChronoUnit.DAYS),
                now.plus(2, ChronoUnit.DAYS), now.plus(2, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));

        patchState(draft.getId(), ownerToken, "CLOSE_REG")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_PUBLISHED"));
        patchState(published.getId(), otherOwnerToken, "CLOSE_REG")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        patchState(published.getId(), studentToken, "CLOSE_REG")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        patchState(published.getId(), null, "CLOSE_REG")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        patchState(published.getId(), ownerToken, "DELETE_EVERYTHING")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(jdbcClient.sql("SELECT registration_closed_early FROM events WHERE id = :id")
                .param("id", published.getId()).query(Boolean.class).single()).isFalse();
    }

    @Test
    @DisplayName("QE-32: danh sách sự kiện của chủ sự kiện cũng trả registrationClosedEarly và attendanceManualState")
    void eventListCarriesTheNewFlags() throws Exception {
        Instant now = Instant.now();
        String marker = "QE32-CO-" + UUID.randomUUID().toString().substring(0, 8);
        Event event = publishedEvent("Hội thảo " + marker, now.plus(1, ChronoUnit.DAYS),
                now.plus(2, ChronoUnit.DAYS), now.plus(2, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));

        patchState(event.getId(), ownerToken, "CLOSE_REG").andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/events").param("q", marker)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(event.getId().toString()))
                .andExpect(jsonPath("$.content[0].registrationClosedEarly").value(true))
                .andExpect(jsonPath("$.content[0].registrationOpen").value(false))
                .andExpect(jsonPath("$.content[0].attendanceManualState").value("AUTO"));
    }

    private Event publishedEvent(String title, Instant registrationDeadline, Instant attendanceOpenAt,
                                 Instant attendanceCloseAt) {
        Event saved = eventRepository.saveAndFlush(EventLifecycleTestSupport.newEvent(ownerId, title,
                EventStatus.PUBLISHED, registrationDeadline, attendanceOpenAt, attendanceCloseAt, Set.of(K49CNTT1)));
        createdEventIds.add(saved.getId());
        return saved;
    }

    private void register(UUID eventId, UUID studentId, RegistrationStatus status) {
        registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), eventId, studentId, status, Instant.now(), Instant.now()));
    }

    private UUID userId(String loginId) {
        return jdbcClient.sql("SELECT id FROM app_user WHERE login_id = :login")
                .param("login", loginId).query(UUID.class).single();
    }

    private List<Map<String, Object>> auditRows(UUID eventId, String action) {
        return jdbcClient.sql("""
                        SELECT action, outcome, reason_code, details FROM audit_logs
                        WHERE target_type = 'EVENT' AND target_id = :id AND action = :action
                        ORDER BY occurred_at, id
                        """)
                .param("id", eventId.toString())
                .param("action", action)
                .query().listOfRows();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> detailsOf(Map<String, Object> audit) {
        return objectMapper.readValue(String.valueOf(audit.get("details")), Map.class);
    }

    private ResultActions checkInGps(UUID eventId, String token) throws Exception {
        return mockMvc.perform(post("/api/v1/events/{id}/attendance/gps", eventId)
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"latitude\":13.758900,\"longitude\":109.218300,\"accuracyMeters\":15.0}"));
    }

    private ResultActions submitEvidence(UUID eventId, String token) throws Exception {
        return mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", eventId)
                .file(new MockMultipartFile("file", "proof.png", "image/png",
                        EvidenceFileValidatorTest.createValidImage("png", 20, 20)))
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString()));
    }

    private ResultActions submitProxy(UUID eventId, String token, String targetStudentCode) throws Exception {
        return mockMvc.perform(multipart("/api/v1/events/{id}/attendance/proxy", eventId)
                .file(new MockMultipartFile("file", "proxy.png", "image/png",
                        EvidenceFileValidatorTest.createValidImage("png", 20, 20)))
                .param("studentCode", targetStudentCode)
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString()));
    }

    private static void awaitPast(Instant instant) throws InterruptedException {
        long giveUpAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!Instant.now().isAfter(instant.plusMillis(300))) {
            if (System.nanoTime() > giveUpAt) {
                throw new IllegalStateException("Đồng hồ hệ thống chưa đi qua " + instant);
            }
            Thread.sleep(50);
        }
    }

    private ResultActions patchState(UUID eventId, String token, String action) throws Exception {
        MockHttpServletRequestBuilder request = patch("/api/v1/events/{id}/state", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"" + action + "\"}");
        if (token != null) {
            request = request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request);
    }
}
