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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventMetadataIT {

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
    @DisplayName("QE-12: tiêu đề sự kiện dài đúng 255 ký tự được chấp nhận (TC-EVT-006)")
    void titleOf255CharactersIsAccepted() throws Exception {
        String title = "A".repeat(255);

        String response = createEvent(EventTestRequests.validEvent(title));

        assertThat(JsonPath.<String>read(response, "$.title")).hasSize(255);
    }

    @Test
    @DisplayName("QE-12: tiêu đề sự kiện dài 256 ký tự bị từ chối 400 kèm lỗi theo trường title (TC-EVT-007)")
    void titleOf256CharactersIsRejected() throws Exception {
        createEventExpectingFailure(EventTestRequests.validEvent("A".repeat(256)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.title").isNotEmpty());
    }

    @Test
    @DisplayName("QE-12: giới hạn 255 ký tự của tiêu đề cũng áp dụng khi sửa sự kiện nháp")
    void titleLimitAlsoAppliesOnUpdate() throws Exception {
        String eventId = JsonPath.read(createEvent(EventTestRequests.validEvent("Hội thảo QE-12")), "$.id");

        Map<String, Object> update = EventTestRequests.validEvent("B".repeat(256));
        update.put("version", 0);
        mockMvc.perform(put("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(update)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.title").isNotEmpty());
    }

    @Test
    @DisplayName("QE-12: tạo sự kiện lưu được bannerUrl, organizerUnit, participationConditions, participationFee; allowOfflineSync mặc định true")
    void createStoresOptionalMetadataAndDefaultsOfflineSync() throws Exception {
        Map<String, Object> body = EventTestRequests.validEvent("Hội thảo có thông tin mở rộng");
        body.put("bannerUrl", "https://example.edu.vn/banner.png");
        body.put("organizerUnit", "Đoàn Thanh khoa Công nghệ Thông tin");
        body.put("participationConditions", "Sinh viên toàn trường, ưu tiên lớp K49.");
        body.put("participationFee", "Miễn phí");

        String response = createEvent(body);

        assertThat(JsonPath.<String>read(response, "$.bannerUrl")).isEqualTo("https://example.edu.vn/banner.png");
        assertThat(JsonPath.<String>read(response, "$.organizerUnit")).isEqualTo("Đoàn Thanh khoa Công nghệ Thông tin");
        assertThat(JsonPath.<String>read(response, "$.participationConditions"))
                .isEqualTo("Sinh viên toàn trường, ưu tiên lớp K49.");
        assertThat(JsonPath.<String>read(response, "$.participationFee")).isEqualTo("Miễn phí");
        assertThat(JsonPath.<Boolean>read(response, "$.allowOfflineSync")).isTrue();

        assertThat(metadataRow(response))
                .containsEntry("banner_url", "https://example.edu.vn/banner.png")
                .containsEntry("organizer_unit", "Đoàn Thanh khoa Công nghệ Thông tin")
                .containsEntry("participation_conditions", "Sinh viên toàn trường, ưu tiên lớp K49.")
                .containsEntry("participation_fee", "Miễn phí")
                .containsEntry("allow_offline_sync", true);
    }

    @Test
    @DisplayName("QE-12: tạo sự kiện không có trường tùy chọn thì các trường để trống và allowOfflineSync là true")
    void createWithoutOptionalMetadataLeavesItEmpty() throws Exception {
        String response = createEvent(EventTestRequests.validEvent("Hội thảo không có thông tin mở rộng"));

        assertThat(JsonPath.<String>read(response, "$.bannerUrl")).isNull();
        assertThat(JsonPath.<String>read(response, "$.organizerUnit")).isNull();
        assertThat(JsonPath.<String>read(response, "$.participationConditions")).isNull();
        assertThat(JsonPath.<String>read(response, "$.participationFee")).isNull();
        assertThat(JsonPath.<Boolean>read(response, "$.allowOfflineSync")).isTrue();
    }

    @Test
    @DisplayName("QE-12: chủ sự kiện tắt được allowOfflineSync khi tạo sự kiện")
    void offlineSyncCanBeDisabled() throws Exception {
        Map<String, Object> body = EventTestRequests.validEvent("Hội thảo tắt điểm danh ngoại tuyến");
        body.put("allowOfflineSync", false);

        String response = createEvent(body);

        assertThat(JsonPath.<Boolean>read(response, "$.allowOfflineSync")).isFalse();
        assertThat(metadataRow(response)).containsEntry("allow_offline_sync", false);
    }

    @Test
    @DisplayName("QE-12: bannerUrl phải là địa chỉ http/https và không vượt 500 ký tự")
    void invalidBannerUrlIsRejected() throws Exception {
        Map<String, Object> notHttp = EventTestRequests.validEvent("Hội thảo banner sai");
        notHttp.put("bannerUrl", "javascript:alert(1)");
        assertCreateRejected(notHttp, "bannerUrl");

        Map<String, Object> tooLong = EventTestRequests.validEvent("Hội thảo banner dài");
        tooLong.put("bannerUrl", "https://example.edu.vn/" + "a".repeat(500));
        assertCreateRejected(tooLong, "bannerUrl");
    }

    @Test
    @DisplayName("QE-12: organizerUnit và participationFee không vượt 150 ký tự")
    void overlongOptionalTextIsRejected() throws Exception {
        Map<String, Object> badUnit = EventTestRequests.validEvent("Hội thảo đơn vị tổ chức dài");
        badUnit.put("organizerUnit", "u".repeat(151));
        assertCreateRejected(badUnit, "organizerUnit");

        Map<String, Object> badFee = EventTestRequests.validEvent("Hội thảo phí tham gia dài");
        badFee.put("participationFee", "f".repeat(151));
        assertCreateRejected(badFee, "participationFee");
    }

    @Test
    @DisplayName("QE-12: bannerUrl, organizerUnit, participationFee được cắt khoảng trắng hai đầu trước khi lưu; participationConditions giữ nguyên")
    void singleLineMetadataIsStoredTrimmed() throws Exception {
        Map<String, Object> body = EventTestRequests.validEvent("Hội thảo khoảng trắng thừa");
        body.put("bannerUrl", "  https://example.edu.vn/banner.png \n");
        body.put("organizerUnit", "  Đoàn Thanh khoa Công nghệ Thông tin\t");
        body.put("participationFee", " Miễn phí ");
        body.put("participationConditions", "  Điều kiện dòng 1\n  dòng 2  ");

        String response = createEvent(body);

        assertThat(JsonPath.<String>read(response, "$.bannerUrl")).isEqualTo("https://example.edu.vn/banner.png");
        assertThat(JsonPath.<String>read(response, "$.organizerUnit")).isEqualTo("Đoàn Thanh khoa Công nghệ Thông tin");
        assertThat(JsonPath.<String>read(response, "$.participationFee")).isEqualTo("Miễn phí");
        assertThat(JsonPath.<String>read(response, "$.participationConditions"))
                .isEqualTo("  Điều kiện dòng 1\n  dòng 2  ");
        assertThat(metadataRow(response))
                .containsEntry("banner_url", "https://example.edu.vn/banner.png")
                .containsEntry("organizer_unit", "Đoàn Thanh khoa Công nghệ Thông tin")
                .containsEntry("participation_fee", "Miễn phí");
    }

    @Test
    @DisplayName("QE-12: chuỗi chỉ chứa khoảng trắng dù dài hơn giới hạn vẫn được coi là để trống")
    void whitespaceOnlyLongValuesAreTreatedAsBlank() throws Exception {
        Map<String, Object> body = EventTestRequests.validEvent("Hội thảo chỉ khoảng trắng");
        body.put("bannerUrl", " ".repeat(600));
        body.put("organizerUnit", " ".repeat(151));
        body.put("participationFee", "\n".repeat(151));

        String response = createEvent(body);

        assertThat(JsonPath.<String>read(response, "$.bannerUrl")).isNull();
        assertThat(JsonPath.<String>read(response, "$.organizerUnit")).isNull();
        assertThat(JsonPath.<String>read(response, "$.participationFee")).isNull();
    }

    @Test
    @DisplayName("QE-12: giới hạn độ dài tính trên chuỗi đã cắt khoảng trắng hai đầu")
    void lengthLimitsApplyToTrimmedValues() throws Exception {
        String bannerUrl = "https://example.edu.vn/" + "a".repeat(500 - "https://example.edu.vn/".length());
        Map<String, Object> body = EventTestRequests.validEvent("Hội thảo giới hạn sau cắt");
        body.put("bannerUrl", "  " + bannerUrl + "  ");
        body.put("organizerUnit", "  " + "u".repeat(150) + "  ");
        body.put("participationFee", " " + "f".repeat(150) + " ");

        String response = createEvent(body);

        assertThat(JsonPath.<String>read(response, "$.bannerUrl")).isEqualTo(bannerUrl);
        assertThat(JsonPath.<String>read(response, "$.organizerUnit")).isEqualTo("u".repeat(150));
        assertThat(JsonPath.<String>read(response, "$.participationFee")).isEqualTo("f".repeat(150));
    }

    @Test
    @DisplayName("QE-12: sửa sự kiện nháp thay toàn bộ thông tin mở rộng; chuỗi rỗng được lưu là trống")
    void updateReplacesOptionalMetadata() throws Exception {
        Map<String, Object> body = EventTestRequests.validEvent("Hội thảo sửa thông tin mở rộng");
        body.put("bannerUrl", "https://example.edu.vn/old.png");
        body.put("organizerUnit", "Đơn vị cũ");
        String response = createEvent(body);
        String eventId = JsonPath.read(response, "$.id");

        Map<String, Object> update = EventTestRequests.validEvent("Hội thảo sửa thông tin mở rộng");
        update.put("version", JsonPath.read(response, "$.version"));
        update.put("bannerUrl", "   ");
        update.put("participationFee", "20.000đ");

        String updated = mockMvc.perform(put("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<String>read(updated, "$.bannerUrl")).isNull();
        assertThat(JsonPath.<String>read(updated, "$.organizerUnit")).isNull();
        assertThat(JsonPath.<String>read(updated, "$.participationFee")).isEqualTo("20.000đ");

        assertThat(metadataRow(updated))
                .containsEntry("banner_url", null)
                .containsEntry("organizer_unit", null)
                .containsEntry("participation_fee", "20.000đ");
    }

    private void assertCreateRejected(Map<String, Object> body, String field) throws Exception {
        createEventExpectingFailure(body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields." + field).isNotEmpty());
    }

    private Map<String, Object> metadataRow(String eventJson) {
        return jdbcClient.sql("""
                        SELECT banner_url, organizer_unit, participation_conditions, participation_fee, allow_offline_sync
                        FROM events WHERE id = :id
                        """)
                .param("id", UUID.fromString(JsonPath.read(eventJson, "$.id")))
                .query()
                .singleRow();
    }

    private String createEvent(Map<String, Object> body) throws Exception {
        String response = createEventExpectingFailure(body)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(response, "$.id");
        createdEventIds.add(UUID.fromString(id));
        return response;
    }

    private ResultActions createEventExpectingFailure(Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/api/v1/events")
                .header("Authorization", "Bearer " + ownerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }
}
