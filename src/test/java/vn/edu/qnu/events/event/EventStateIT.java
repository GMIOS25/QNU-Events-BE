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
import vn.edu.qnu.events.attendance.QrTokenService;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.evidence.EvidenceFileValidatorTest;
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

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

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
            EventLifecycleTestSupport.deleteEventRows(jdbcClient, eventId);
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
        assertThat(String.valueOf(audits.get(0).get("details"))).contains("CLOSE_REG");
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
    @DisplayName("QE-32: OPEN_ATT và AUTO_ATT ngoài khung điểm danh trả 409 ATTENDANCE_NOT_OPEN; CLOSE_ATT ngoài khung vẫn được")
    void openAndAutoAttendanceOutsideWindowAreRejectedButCloseIsAllowed() throws Exception {
        Instant now = Instant.now();
        Event upcoming = publishedEvent("Hội thảo chưa đến giờ điểm danh", now.plus(1, ChronoUnit.DAYS),
                now.plus(1, ChronoUnit.HOURS), now.plus(2, ChronoUnit.HOURS));

        patchState(upcoming.getId(), ownerToken, "OPEN_ATT")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
        patchState(upcoming.getId(), ownerToken, "AUTO_ATT")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
        patchState(upcoming.getId(), ownerToken, "CLOSE_ATT")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attendanceManualState").value("CLOSED"));

        Event finished = publishedEvent("Hội thảo đã hết giờ điểm danh", now.minus(1, ChronoUnit.DAYS),
                now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS));

        patchState(finished.getId(), ownerToken, "OPEN_ATT")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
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
    @DisplayName("QE-32: CLOSE_ATT sau khi khung điểm danh kết thúc vẫn chặn nộp minh chứng trong thời hạn 24 giờ")
    void closingAttendanceAfterTheWindowAlsoBlocksEvidenceSubmission() throws Exception {
        Instant now = Instant.now();
        Event event = publishedEvent("Hội thảo minh chứng sau khi đóng cổng", now.plus(1, ChronoUnit.DAYS),
                now.minus(10, ChronoUnit.MINUTES), now.minus(5, ChronoUnit.MINUTES));
        event.setAttendanceMethod(AttendanceMethod.EVIDENCE);
        eventRepository.saveAndFlush(event);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED);

        patchState(event.getId(), ownerToken, "CLOSE_ATT").andExpect(status().isOk());

        mockMvc.perform(multipart("/api/v1/events/{id}/attendance/evidence", event.getId())
                        .file(new MockMultipartFile("file", "proof.png", "image/png",
                                EvidenceFileValidatorTest.createValidImage("png", 20, 20)))
                        .header("Authorization", "Bearer " + registeredStudentToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_NOT_OPEN"));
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
                        SELECT action, outcome, details FROM audit_logs
                        WHERE target_type = 'EVENT' AND target_id = :id AND action = :action
                        """)
                .param("id", eventId.toString())
                .param("action", action)
                .query().listOfRows();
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
