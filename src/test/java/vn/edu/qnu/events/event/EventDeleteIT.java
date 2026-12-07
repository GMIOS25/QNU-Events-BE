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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventDeleteIT {

    private static final UUID K49CNTT1 = EventTestRequests.K49CNTT1;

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

    private String ownerToken;
    private String otherOwnerToken;
    private String studentToken;
    private UUID ownerId;
    private final List<UUID> createdEventIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        otherOwnerToken = authService.login(new LoginRequest("owner02", "Demo@12345")).accessToken();
        studentToken = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        ownerId = userId("owner01");
    }

    @AfterEach
    void tearDown() {
        for (UUID eventId : createdEventIds) {
            EventLifecycleTestSupport.deleteEventRows(jdbcClient, evidenceStorage, eventId);
        }
    }

    @Test
    @DisplayName("QE-102: chủ sự kiện xóa được bản nháp của mình; sự kiện, pool và lớp đối tượng đều bị xóa, audit ghi SUCCESS")
    void ownerDeletesOwnDraft() throws Exception {
        UUID eventId = createDraftWithPool("QE-102 xóa nháp");

        mockMvc.perform(delete("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        mockMvc.perform(get("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(countOf("SELECT count(*) FROM event_pools WHERE event_id = :id", eventId)).isZero();
        assertThat(countOf("SELECT count(*) FROM event_audience WHERE event_id = :id", eventId)).isZero();

        List<Map<String, Object>> audits = auditRows(eventId, "EVENT_DELETE");
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0)).containsEntry("outcome", "SUCCESS");
        assertThat(detailsOf(audits.get(0))).containsEntry("title", "QE-102 xóa nháp");
    }

    @Test
    @DisplayName("QE-102: sự kiện đã công bố không xóa được (409 VERSION_CONFLICT), dữ liệu giữ nguyên, audit ghi DENIED")
    void publishedEventCannotBeDeleted() throws Exception {
        Event event = eventWithStatus(EventStatus.PUBLISHED);

        mockMvc.perform(delete("/api/v1/events/{id}", event.getId())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        assertThat(eventRepository.findById(event.getId())).isPresent();
        List<Map<String, Object>> audits = auditRows(event.getId(), "EVENT_DELETE");
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0)).containsEntry("outcome", "DENIED");
        assertThat(audits.get(0)).containsEntry("reason_code", "EVENT_NOT_DRAFT");
        assertThat(detailsOf(audits.get(0))).containsEntry("status", "PUBLISHED");
    }

    @Test
    @DisplayName("QE-102: sự kiện đã hủy không xóa được (409 VERSION_CONFLICT) để giữ lịch sử")
    void cancelledEventCannotBeDeleted() throws Exception {
        Event event = eventWithStatus(EventStatus.CANCELLED);

        mockMvc.perform(delete("/api/v1/events/{id}", event.getId())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        assertThat(eventRepository.findById(event.getId())).isPresent();
        assertThat(auditRows(event.getId(), "EVENT_DELETE")).hasSize(1);
    }

    @Test
    @DisplayName("QE-102: bản nháp có dòng đăng ký (dù đã hủy) không xóa được để giữ lịch sử")
    void draftWithRegistrationHistoryCannotBeDeleted() throws Exception {
        UUID eventId = createDraftWithPool("QE-102 nháp có lịch sử đăng ký");
        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), eventId, userId("sv001"),
                RegistrationStatus.CANCELLED, Instant.now(), Instant.now()));

        mockMvc.perform(delete("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        assertThat(eventRepository.findById(eventId)).isPresent();
        List<Map<String, Object>> audits = auditRows(eventId, "EVENT_DELETE");
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0)).containsEntry("outcome", "DENIED");
        assertThat(audits.get(0)).containsEntry("reason_code", "HAS_REGISTRATIONS");
    }

    @Test
    @DisplayName("QE-102: người không phải chủ sự kiện không xóa được (403), sự kiện giữ nguyên và không ghi audit")
    void otherOwnerCannotDeleteDraft() throws Exception {
        UUID eventId = createDraftWithPool("QE-102 nháp của người khác");

        mockMvc.perform(delete("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + otherOwnerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(eventRepository.findById(eventId)).isPresent();
        assertThat(auditRows(eventId, "EVENT_DELETE")).isEmpty();
    }

    @Test
    @DisplayName("QE-102: xóa sự kiện không có trả 404")
    void unknownEventReturns404() throws Exception {
        mockMvc.perform(delete("/api/v1/events/{id}", UUID.randomUUID())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("QE-102: xóa lặp trả 404 ở lần hai và chỉ có một dòng audit")
    void deletingTwiceReturns404OnSecondCall() throws Exception {
        UUID eventId = createDraftWithPool("QE-102 xóa lặp");

        mockMvc.perform(delete("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        assertThat(auditRows(eventId, "EVENT_DELETE")).hasSize(1);
    }

    @Test
    @DisplayName("QE-102: sinh viên không gọi được endpoint xóa sự kiện (403)")
    void studentCannotDeleteDraft() throws Exception {
        UUID eventId = createDraftWithPool("QE-102 nháp gọi xóa bằng tài khoản sinh viên");

        mockMvc.perform(delete("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(eventRepository.findById(eventId)).isPresent();
    }

    private UUID createDraftWithPool(String title) throws Exception {
        String body = mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(EventTestRequests.eventWithPools(title,
                                EventTestRequests.pool("ALL", null, 5, 1, true, false)))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));
        createdEventIds.add(id);
        return id;
    }

    private Event eventWithStatus(EventStatus status) {
        Instant startAt = Instant.now().plus(1, ChronoUnit.DAYS);
        Event saved = eventRepository.saveAndFlush(EventLifecycleTestSupport.newEvent(ownerId,
                "QE-102 " + status.name(), status,
                startAt.minus(2, ChronoUnit.HOURS), startAt.minus(15, ChronoUnit.MINUTES), startAt.plus(2, ChronoUnit.HOURS),
                Set.of(K49CNTT1)));
        createdEventIds.add(saved.getId());
        return saved;
    }

    private UUID userId(String loginId) {
        return jdbcClient.sql("SELECT id FROM app_user WHERE login_id = :login")
                .param("login", loginId).query(UUID.class).single();
    }

    private long countOf(String sql, UUID eventId) {
        return jdbcClient.sql(sql).param("id", eventId).query(Long.class).single();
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
