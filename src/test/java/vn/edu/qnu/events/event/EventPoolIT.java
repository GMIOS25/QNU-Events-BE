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
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.edu.qnu.events.event.EventTestRequests.eventWithPools;
import static vn.edu.qnu.events.event.EventTestRequests.pool;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventPoolIT {

    private static final String K49CNTT1 = "K49CNTT1";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcClient jdbcClient;

    private String ownerToken;
    private final List<UUID> createdEventIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
    }

    @AfterEach
    void tearDown() {
        for (UUID eventId : createdEventIds) {
            jdbcClient.sql("DELETE FROM event_pools WHERE event_id = :id").param("id", eventId).update();
            jdbcClient.sql("DELETE FROM event_audience WHERE event_id = :id").param("id", eventId).update();
            jdbcClient.sql("DELETE FROM events WHERE id = :id").param("id", eventId).update();
        }
    }

    @Test
    @DisplayName("QE-12: tạo sự kiện có pool thì pools[] được lưu vào event_pools và trả về sắp theo priority")
    void createStoresPoolsAndReturnsThemOrderedByPriority() throws Exception {
        Map<String, Object> body = EventTestRequests.validEvent("Hội thảo có pool");
        body.put("pools", List.of(
                pool("ALL", null, 20, 2, true, false),
                pool("LOP", K49CNTT1, 30, 1, false, true)));

        String response = createEvent(body);

        List<Map<String, Object>> pools = JsonPath.read(response, "$.pools");
        assertThat(pools).hasSize(2);
        assertThat(JsonPath.<String>read(response, "$.pools[0].id")).isNotBlank();
        assertThat(pools.get(0))
                .containsEntry("scopeType", "LOP")
                .containsEntry("scopeRef", K49CNTT1)
                .containsEntry("capacity", 30)
                .containsEntry("used", 0)
                .containsEntry("priority", 1)
                .containsEntry("allowOverflow", false)
                .containsEntry("isMandatory", true)
                .containsEntry("reservedUntil", null);
        assertThat(pools.get(1))
                .containsEntry("scopeType", "ALL")
                .containsEntry("scopeRef", "ALL")
                .containsEntry("capacity", 20)
                .containsEntry("used", 0)
                .containsEntry("priority", 2)
                .containsEntry("allowOverflow", true)
                .containsEntry("isMandatory", false);

        List<Map<String, Object>> rows = poolRows(response);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0))
                .containsEntry("scope_type", "LOP")
                .containsEntry("scope_ref", K49CNTT1)
                .containsEntry("capacity", 30)
                .containsEntry("used", 0)
                .containsEntry("priority", 1)
                .containsEntry("allow_overflow", false)
                .containsEntry("is_mandatory", true)
                .containsEntry("reserved_until", null);
        assertThat(rows.get(1))
                .containsEntry("scope_type", "ALL")
                .containsEntry("scope_ref", "ALL")
                .containsEntry("capacity", 20)
                .containsEntry("priority", 2)
                .containsEntry("allow_overflow", true)
                .containsEntry("is_mandatory", false);
    }

    @Test
    @DisplayName("QE-12: pool ALL gửi không có scopeRef thì lưu scope_ref = 'ALL'")
    void allPoolIsStoredWithScopeRefAll() throws Exception {
        Map<String, Object> body = EventTestRequests.validEvent("Hội thảo pool toàn trường");
        body.put("pools", List.of(pool("ALL", null, 50, 1, false, false)));

        String response = createEvent(body);

        assertThat(JsonPath.<String>read(response, "$.pools[0].scopeRef")).isEqualTo("ALL");
        assertThat(onlyPoolRow(response)).containsEntry("scope_ref", "ALL");
    }

    @Test
    @DisplayName("QE-12: sửa sự kiện nháp thay toàn bộ pool bằng danh sách mới")
    void updateReplacesPools() throws Exception {
        String created = createEvent(eventWithPools("Hội thảo sửa pool",
                pool("LOP", K49CNTT1, 30, 1, false, true),
                pool("ALL", null, 20, 2, true, false)));

        String updated = updateEvent(created, eventWithPools("Hội thảo sửa pool",
                pool("KHOA", "Khoa Công nghệ Thông tin", 50, 1, true, false)));

        assertThat(JsonPath.<List<Object>>read(updated, "$.pools")).hasSize(1);
        assertThat(JsonPath.<String>read(updated, "$.pools[0].scopeType")).isEqualTo("KHOA");
        assertThat(onlyPoolRow(updated))
                .containsEntry("scope_type", "KHOA")
                .containsEntry("scope_ref", "Khoa Công nghệ Thông tin")
                .containsEntry("capacity", 50);
    }

    @Test
    @DisplayName("QE-12: sửa sự kiện nháp giữ nguyên phạm vi pool (đổi sức chứa) không bị lỗi trùng phạm vi")
    void updateAcceptsPoolWithSameScopeAsBefore() throws Exception {
        String created = createEvent(eventWithPools("Hội thảo giữ phạm vi pool",
                pool("LOP", K49CNTT1, 30, 1, false, true)));

        String updated = updateEvent(created, eventWithPools("Hội thảo giữ phạm vi pool",
                pool("LOP", K49CNTT1, 40, 1, false, true)));

        assertThat(JsonPath.<Integer>read(updated, "$.pools[0].capacity")).isEqualTo(40);
        assertThat(onlyPoolRow(updated))
                .containsEntry("scope_type", "LOP")
                .containsEntry("scope_ref", K49CNTT1)
                .containsEntry("capacity", 40);
    }

    @Test
    @DisplayName("QE-12: sửa sự kiện nháp không gửi pools thì xoá toàn bộ pool cũ")
    void updateWithoutPoolsClearsThem() throws Exception {
        String created = createEvent(eventWithPools("Hội thảo bỏ pool",
                pool("LOP", K49CNTT1, 30, 1, false, true)));

        String updated = updateEvent(created, EventTestRequests.validEvent("Hội thảo bỏ pool"));

        assertThat(JsonPath.<List<Object>>read(updated, "$.pools")).isEmpty();
        assertThat(poolRows(updated)).isEmpty();
    }

    @Test
    @DisplayName("QE-12: GET /api/v1/events/{id} trả về pools[] đã lưu")
    void detailReturnsStoredPools() throws Exception {
        String created = createEvent(eventWithPools("Hội thảo xem pool",
                pool("LOP", K49CNTT1, 30, 1, false, true)));

        mockMvc.perform(get("/api/v1/events/{id}", JsonPath.<String>read(created, "$.id"))
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pools").isArray())
                .andExpect(jsonPath("$.pools[0].scopeType").value("LOP"))
                .andExpect(jsonPath("$.pools[0].scopeRef").value(K49CNTT1))
                .andExpect(jsonPath("$.pools[0].capacity").value(30))
                .andExpect(jsonPath("$.pools[0].isMandatory").value(true));
    }

    @Test
    @DisplayName("QE-12: pool không hợp lệ bị từ chối 400 với lỗi gắn theo pools[i].<trường>")
    void invalidPoolsAreRejectedWithFieldKeys() throws Exception {
        Map<String, Object> outsideAudience = EventTestRequests.validEvent("Hội thảo pool sai phạm vi");
        outsideAudience.put("pools", List.of(pool("LOP", "K49NOPE", 10, 1, false, false)));
        createEventExpectingFailure(outsideAudience)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields['pools[0].scopeRef']").isNotEmpty());

        Map<String, Object> overQuota = EventTestRequests.validEvent("Hội thảo pool vượt quota");
        overQuota.put("pools", List.of(pool("LOP", K49CNTT1, 30, 1, false, false), pool("ALL", null, 21, 2, true, false)));
        createEventExpectingFailure(overQuota)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.pools").isNotEmpty());
    }

    private Map<String, Object> onlyPoolRow(String eventJson) {
        List<Map<String, Object>> rows = poolRows(eventJson);
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    @Test
    @DisplayName("QE-12: pool đã được cấp suất thì không thay được danh sách pool (409), pool cũ giữ nguyên")
    void poolsWithGrantedSeatsCannotBeReplaced() throws Exception {
        String created = createEvent(eventWithPools("Hội thảo pool đã cấp suất",
                pool("LOP", K49CNTT1, 30, 1, false, true)));
        jdbcClient.sql("UPDATE event_pools SET used = 1 WHERE event_id = :id")
                .param("id", UUID.fromString(JsonPath.<String>read(created, "$.id")))
                .update();

        updateEventRequest(created, eventWithPools("Hội thảo pool đã cấp suất",
                pool("ALL", null, 50, 1, false, false)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        assertThat(onlyPoolRow(created))
                .containsEntry("scope_type", "LOP")
                .containsEntry("capacity", 30)
                .containsEntry("used", 1);
    }

    @Test
    @DisplayName("QE-12: reservedUntil của pool được lưu và trả về đúng")
    void reservedUntilIsStoredAndReturned() throws Exception {
        Map<String, Object> reserved = pool("LOP", K49CNTT1, 30, 1, false, true);
        reserved.put("reservedUntil", "2026-12-20T09:00:00Z");

        String response = createEvent(eventWithPools("Hội thảo pool giữ chỗ", reserved));

        assertThat(Instant.parse(JsonPath.<String>read(response, "$.pools[0].reservedUntil")))
                .isEqualTo(Instant.parse("2026-12-20T09:00:00Z"));
        assertThat(jdbcClient.sql("SELECT reserved_until FROM event_pools WHERE event_id = :id")
                .param("id", UUID.fromString(JsonPath.<String>read(response, "$.id")))
                .query(OffsetDateTime.class)
                .single()
                .toInstant())
                .isEqualTo(Instant.parse("2026-12-20T09:00:00Z"));
    }

    private String updateEvent(String createdJson, Map<String, Object> body) throws Exception {
        return updateEventRequest(createdJson, body)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private ResultActions updateEventRequest(String createdJson, Map<String, Object> body) throws Exception {
        body.put("version", JsonPath.<Integer>read(createdJson, "$.version"));
        return mockMvc.perform(put("/api/v1/events/{id}", JsonPath.<String>read(createdJson, "$.id"))
                .header("Authorization", "Bearer " + ownerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private List<Map<String, Object>> poolRows(String eventJson) {
        return jdbcClient.sql("""
                        SELECT scope_type, scope_ref, capacity, used, priority, allow_overflow, is_mandatory, reserved_until
                        FROM event_pools WHERE event_id = :id
                        ORDER BY priority, id
                        """)
                .param("id", UUID.fromString(JsonPath.read(eventJson, "$.id")))
                .query()
                .listOfRows();
    }

    private String createEvent(Map<String, Object> body) throws Exception {
        String response = createEventExpectingFailure(body)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        createdEventIds.add(UUID.fromString(JsonPath.<String>read(response, "$.id")));
        return response;
    }

    private ResultActions createEventExpectingFailure(Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/api/v1/events")
                .header("Authorization", "Bearer " + ownerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }
}
