package vn.edu.qnu.events.event;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.notification.Notification;
import vn.edu.qnu.events.notification.NotificationRepository;
import vn.edu.qnu.events.outbox.OutboxPoller;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventCancelIT {

    private static final UUID K49CNTT1 = EventTestRequests.K49CNTT1;
    private static final String REASON = "Trời mưa lớn, sự kiện được dời sang tuần sau.";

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
    private OutboxPoller outboxPoller;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private EvidenceStoragePort evidenceStorage;

    private String ownerToken;
    private String otherOwnerToken;
    private String sv001Token;
    private String sv002Token;
    private String sv003Token;
    private UUID ownerId;
    private final List<UUID> createdEventIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        otherOwnerToken = authService.login(new LoginRequest("owner02", "Demo@12345")).accessToken();
        sv001Token = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        sv002Token = authService.login(new LoginRequest("sv002", "Demo@12345")).accessToken();
        sv003Token = authService.login(new LoginRequest("sv003", "Demo@12345")).accessToken();
        ownerId = userId("owner01");
    }

    @AfterEach
    void tearDown() {
        for (UUID eventId : createdEventIds) {
            EventLifecycleTestSupport.deleteEventRows(jdbcClient, evidenceStorage, eventId);
        }
    }

    @Test
    @DisplayName("QE-32: hủy sự kiện đã công bố lưu lý do và thông báo cho sinh viên đang đăng ký")
    void ownerCancelsPublishedEventAndActiveRegistrantsAreNotified() throws Exception {
        String title = "Hội thảo bị hủy " + UUID.randomUUID();
        Event event = publishedEvent(title);
        UUID sv001 = userId("sv001");
        UUID sv002 = userId("sv002");
        UUID sv003 = userId("sv003");
        mockMvc.perform(post("/api/v1/events/{id}/registrations", event.getId())
                        .header("Authorization", "Bearer " + sv001Token))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/events/{id}/registrations", event.getId())
                        .header("Authorization", "Bearer " + sv002Token))
                .andExpect(status().isCreated());
        register(event.getId(), sv003, RegistrationStatus.CANCELLED);
        Instant before = Instant.now();

        cancel(event.getId(), ownerToken, REASON)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value(REASON))
                .andExpect(jsonPath("$.registrationOpen").value(false))
                .andExpect(jsonPath("$.attendanceOpen").value(false))
                .andExpect(jsonPath("$.cancelledAt").isNotEmpty());

        Map<String, Object> row = jdbcClient.sql("SELECT status, cancel_reason, cancelled_by FROM events WHERE id = :id")
                .param("id", event.getId())
                .query().singleRow();
        assertThat(row).containsEntry("status", "CANCELLED").containsEntry("cancel_reason", REASON);
        assertThat(row.get("cancelled_by")).isEqualTo(ownerId);
        assertThat(jdbcClient.sql("SELECT cancelled_at FROM events WHERE id = :id")
                .param("id", event.getId())
                .query(java.time.OffsetDateTime.class)
                .single()
                .toInstant()).isAfter(before.minusSeconds(5));

        Map<?, ?> payload = singleCancellationOutboxPayload(event.getId());
        assertThat(recipientsOf(payload)).containsExactlyInAnyOrder(sv001.toString(), sv002.toString());
        assertThat(payload.get("reason")).isEqualTo(REASON);

        outboxPoller.pollOnce();

        List<Notification> notes = cancellationNotifications(event.getId());
        assertThat(notes).extracting(Notification::getUserId).containsExactlyInAnyOrder(sv001, sv002);
        assertThat(notes).allSatisfy(n -> {
            assertThat(n.getTitle()).isEqualTo("Sự kiện đã bị hủy");
            assertThat(n.getBody()).contains(title).contains(REASON);
        });

        String inbox = mockMvc.perform(get("/api/v1/me/notifications")
                        .header("Authorization", "Bearer " + sv001Token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(inbox).contains("NOTIFY_EVENT_CANCELLED").contains(REASON);

        List<Map<String, Object>> audits = auditRows(event.getId(), "EVENT_CANCELLED");
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0)).containsEntry("outcome", "SUCCESS");
        assertThat(detailsOf(audits.get(0))).containsExactlyInAnyOrderEntriesOf(Map.of(
                "from", "PUBLISHED", "to", "CANCELLED", "reason", REASON, "notifiedStudents", 2));
    }

    @Test
    @DisplayName("QE-32: sinh viên ở danh sách chờ cũng nhận thông báo hủy, sinh viên đã hủy đăng ký thì không")
    void waitingListStudentsAlsoReceiveTheCancellationNotification() throws Exception {
        Event event = publishedEvent("Hội thảo hủy có danh sách chờ " + UUID.randomUUID());
        UUID sv001 = userId("sv001");
        UUID sv002 = userId("sv002");
        UUID sv003 = userId("sv003");
        mockMvc.perform(post("/api/v1/events/{id}/registrations", event.getId())
                        .header("Authorization", "Bearer " + sv001Token))
                .andExpect(status().isCreated());
        register(event.getId(), sv002, RegistrationStatus.WAITING_LIST);
        register(event.getId(), sv003, RegistrationStatus.CANCELLED);

        cancel(event.getId(), ownerToken, REASON)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(recipientsOf(singleCancellationOutboxPayload(event.getId())))
                .containsExactlyInAnyOrder(sv001.toString(), sv002.toString());

        outboxPoller.pollOnce();

        assertThat(cancellationNotifications(event.getId()))
                .extracting(Notification::getUserId)
                .containsExactlyInAnyOrder(sv001, sv002);
        mockMvc.perform(get("/api/v1/me/notifications")
                        .header("Authorization", "Bearer " + sv002Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].type").value("NOTIFY_EVENT_CANCELLED"));
        assertThat(jdbcClient.sql("""
                        SELECT status FROM registrations WHERE event_id = :id AND student_id = :student
                        """)
                .param("id", event.getId()).param("student", sv002)
                .query(String.class).single()).isEqualTo("WAITING_LIST");
    }

    @Test
    @DisplayName("QE-32: sự kiện chưa có ai đăng ký vẫn hủy được và không tạo sự kiện outbox rỗng")
    void eventWithoutRegistrantsCanBeCancelledWithoutOutboxEvent() throws Exception {
        Event event = publishedEvent("Hội thảo hủy khi chưa có đăng ký " + UUID.randomUUID());

        cancel(event.getId(), ownerToken, REASON)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(outboxEventCount(event.getId())).isZero();
    }

    @Test
    @DisplayName("QE-32: lý do hủy phải dài 10–500 ký tự sau khi cắt khoảng trắng hai đầu")
    void cancelValidatesReasonLength() throws Exception {
        Event event = publishedEvent("Hội thảo kiểm tra lý do " + UUID.randomUUID());

        // Body thiếu hẳn lý do (không có trường, để null, hoặc rỗng) đều bị từ chối
        for (String bodyWithoutReason : List.of("{}", "{\"reason\":null}")) {
            cancelRaw(event.getId(), ownerToken, bodyWithoutReason)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());
        }
        cancelRaw(event.getId(), ownerToken, "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        for (String invalid : List.of("", "   ", "ngắn quá", "  " + "x".repeat(9) + "  ", "y".repeat(501))) {
            cancel(event.getId(), ownerToken, invalid)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());
        }
        assertThat(eventStatus(event.getId())).isEqualTo("PUBLISHED");

        cancel(event.getId(), ownerToken, "  " + "z".repeat(10) + "  ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelReason").value("z".repeat(10)));

        Event other = publishedEvent("Hội thảo lý do 500 ký tự " + UUID.randomUUID());
        cancel(other.getId(), ownerToken, "r".repeat(500))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelReason").value("r".repeat(500)));
    }

    @Test
    @DisplayName("QE-32: sự kiện đã hủy ẩn với sinh viên, chặn đăng ký và điểm danh, dữ liệu lịch sử vẫn còn")
    void cancelledEventIsHiddenFromStudentsAndKeepsHistory() throws Exception {
        String marker = UUID.randomUUID().toString().substring(0, 8);
        Instant now = Instant.now();
        Event event = publishedEvent("Hội thảo đã hủy " + marker, now.minus(10, ChronoUnit.MINUTES),
                now.plus(1, ChronoUnit.HOURS));
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED);

        cancel(event.getId(), ownerToken, REASON).andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/events/{id}", event.getId())
                        .header("Authorization", "Bearer " + sv001Token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        String studentList = mockMvc.perform(get("/api/v1/events").param("q", marker)
                        .header("Authorization", "Bearer " + sv001Token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(studentList).doesNotContain(event.getId().toString());
        mockMvc.perform(post("/api/v1/events/{id}/registrations", event.getId())
                        .header("Authorization", "Bearer " + sv003Token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_PUBLISHED"));
        mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", event.getId())
                        .header("Authorization", "Bearer " + sv001Token)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"anything\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_PUBLISHED"));
        mockMvc.perform(get("/api/v1/events/{id}/qr", event.getId())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_PUBLISHED"));

        mockMvc.perform(get("/api/v1/events/{id}", event.getId())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value(REASON))
                .andExpect(jsonPath("$.cancelledAt").isNotEmpty());

        assertThat(jdbcClient.sql(
                        "SELECT count(*) FROM registrations WHERE event_id = :id AND status = 'REGISTERED'")
                .param("id", event.getId()).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    @DisplayName("QE-32: hủy lần hai trả trạng thái hiện tại và không gửi thông báo lần hai")
    void cancellingTwiceDoesNotNotifyAgain() throws Exception {
        Event event = publishedEvent("Hội thảo hủy hai lần " + UUID.randomUUID());
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED);

        cancel(event.getId(), ownerToken, REASON).andExpect(status().isOk());

        cancel(event.getId(), ownerToken, "Lý do khác nhập ở lần hủy thứ hai.")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value(REASON));

        assertThat(outboxEventCount(event.getId())).isEqualTo(1L);
        assertThat(auditRows(event.getId(), "EVENT_CANCELLED")).hasSize(1);
    }

    @Test
    @DisplayName("QE-32: hủy sự kiện yêu cầu chủ sự kiện và sự kiện đã công bố")
    void cancelRequiresOwnerAndPublishedEvent() throws Exception {
        Instant now = Instant.now();
        Event draft = EventLifecycleTestSupport.newEvent(ownerId, "Hội thảo nháp không hủy " + UUID.randomUUID(),
                EventStatus.DRAFT, now.plus(1, ChronoUnit.DAYS), now.plus(2, ChronoUnit.DAYS),
                now.plus(2, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS), Set.of(K49CNTT1));
        createdEventIds.add(eventRepository.saveAndFlush(draft).getId());
        Event published = publishedEvent("Hội thảo kiểm tra quyền hủy " + UUID.randomUUID());

        cancel(draft.getId(), ownerToken, REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_PUBLISHED"));
        cancel(published.getId(), otherOwnerToken, REASON)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        cancel(published.getId(), sv001Token, REASON)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        // Quyền được kiểm trước lý do: người không phải chủ nhận 403, sự kiện không có nhận 404 dù lý do không hợp lệ
        cancel(published.getId(), otherOwnerToken, "ngắn")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        cancel(UUID.randomUUID(), ownerToken, "ngắn")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        cancel(published.getId(), null, REASON)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        assertThat(eventStatus(published.getId())).isEqualTo("PUBLISHED");
    }

    private Event publishedEvent(String title) {
        Instant now = Instant.now();
        return publishedEvent(title, now.plus(1, ChronoUnit.DAYS), now.plus(2, ChronoUnit.DAYS),
                now.plus(2, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));
    }

    private Event publishedEvent(String title, Instant attendanceOpenAt, Instant attendanceCloseAt) {
        Instant now = Instant.now();
        return publishedEvent(title, now.plus(1, ChronoUnit.DAYS), attendanceOpenAt, attendanceCloseAt);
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

    private ResultActions cancel(UUID eventId, String token, String reason) throws Exception {
        return cancelRaw(eventId, token, objectMapper.writeValueAsString(Map.of("reason", reason)));
    }

    private ResultActions cancelRaw(UUID eventId, String token, String jsonBody) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/v1/events/{id}/cancel", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonBody);
        if (token != null) {
            request = request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private Map<?, ?> singleCancellationOutboxPayload(UUID eventId) {
        List<String> payloads = jdbcClient.sql("""
                        SELECT payload::text FROM outbox_events
                        WHERE event_type = 'NOTIFY_EVENT_CANCELLED' AND payload->>'eventId' = :id
                        """)
                .param("id", eventId.toString())
                .query(String.class)
                .list();
        assertThat(payloads).hasSize(1);
        return objectMapper.readValue(payloads.get(0), Map.class);
    }

    private static List<String> recipientsOf(Map<?, ?> payload) {
        return ((List<?>) payload.get("userIds")).stream().map(String::valueOf).toList();
    }

    private List<Notification> cancellationNotifications(UUID eventId) {
        return notificationRepository.findAll().stream()
                .filter(n -> "NOTIFY_EVENT_CANCELLED".equals(n.getType()))
                .filter(n -> eventId.toString().equals(String.valueOf(n.getPayload().get("eventId"))))
                .toList();
    }

    private UUID userId(String loginId) {
        return jdbcClient.sql("SELECT id FROM app_user WHERE login_id = :login")
                .param("login", loginId).query(UUID.class).single();
    }

    private String eventStatus(UUID eventId) {
        return jdbcClient.sql("SELECT status FROM events WHERE id = :id").param("id", eventId)
                .query(String.class).single();
    }

    private long outboxEventCount(UUID eventId) {
        return jdbcClient.sql("""
                        SELECT count(*) FROM outbox_events
                        WHERE event_type = 'NOTIFY_EVENT_CANCELLED' AND payload->>'eventId' = :id
                        """)
                .param("id", eventId.toString())
                .query(Long.class)
                .single();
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
}
