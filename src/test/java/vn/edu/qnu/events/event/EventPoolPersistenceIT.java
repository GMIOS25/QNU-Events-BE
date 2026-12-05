package vn.edu.qnu.events.event;

import com.jayway.jsonpath.JsonPath;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.edu.qnu.events.event.EventTestRequests.eventWithPools;
import static vn.edu.qnu.events.event.EventTestRequests.pool;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Ngữ cảnh riêng phải giữ pool nhỏ và đóng lại sau lớp: mỗi ngữ cảnh mặc định chiếm 30 trong tổng
// 100 kết nối của Postgres, bộ IT giữ nhiều ngữ cảnh cùng lúc nên ngữ cảnh sau sẽ không kết nối được.
@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=5")
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EventPoolPersistenceIT {

    private static final String K49CNTT1 = "K49CNTT1";

    // Đồng hồ đứng yên để hai lần lưu liên tiếp có cùng updatedAt. Mốc lấy theo thời điểm khởi động
    // ngữ cảnh (token được kiểm bằng đồng hồ thật, mốc cứng sẽ trả 401 sau khi hết hạn) và cắt tới
    // micro giây cho khớp độ phân giải của cột timestamp.
    @TestConfiguration
    static class PersistenceProbeConfiguration {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.now().truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
        }

        @Bean
        HibernatePropertiesCustomizer poolStatementInspector() {
            return properties -> properties.put(
                    "hibernate.session_factory.statement_inspector", PoolSqlCollector.INSTANCE);
        }
    }

    static final class PoolSqlCollector implements StatementInspector {

        private static final PoolSqlCollector INSTANCE = new PoolSqlCollector();
        private final List<String> statements = new CopyOnWriteArrayList<>();

        @Override
        public String inspect(String sql) {
            statements.add(sql);
            return sql;
        }

        private void clear() {
            statements.clear();
        }

        private List<String> drain() {
            List<String> drained = List.copyOf(statements);
            statements.clear();
            return drained;
        }
    }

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
    @DisplayName("QE-12: đổi pool khi dòng sự kiện không đổi vẫn làm version tăng, preview cũ hết hiệu lực")
    void changingOnlyPoolsInvalidatesThePreviousPreview() throws Exception {
        String title = "Hội thảo đổi pool cùng thời điểm";
        Map<String, Object> firstBody = withWholeSecondTimestamps(eventWithPools(title,
                pool("ALL", null, 20, 1, true, false)));
        Map<String, Object> secondBody = new LinkedHashMap<>(firstBody);
        secondBody.put("pools", List.of(pool("ALL", null, 30, 1, true, false)));

        String created = createEvent(EventTestRequests.validEvent(title));
        String eventId = JsonPath.<String>read(created, "$.id");

        String firstUpdate = updateEvent(created, firstBody);
        assertThat(JsonPath.<Integer>read(firstUpdate, "$.version")).isEqualTo(1);

        mockMvc.perform(get("/api/v1/events/{id}/preview", eventId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previewVersion").value(1));

        String secondUpdate = updateEvent(firstUpdate, secondBody);

        assertThat(JsonPath.<Integer>read(secondUpdate, "$.version")).isEqualTo(2);
        mockMvc.perform(post("/api/v1/events/{id}/publish", eventId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirm\": true, \"previewVersion\": 1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PREVIEW_OUTDATED"));
    }

    @Test
    @DisplayName("QE-12: lưu pool mới không SELECT từng pool theo id trước khi INSERT (tạo và sửa sự kiện)")
    void savingNewPoolsDoesNotSelectEachPoolByIdFirst() throws Exception {
        PoolSqlCollector.INSTANCE.clear();
        String created = createEvent(eventWithPools("Hội thảo kiểm tra persist",
                pool("LOP", K49CNTT1, 30, 1, false, true),
                pool("ALL", null, 20, 2, true, false)));
        List<String> createStatements = PoolSqlCollector.INSTANCE.drain();

        updateEvent(created, eventWithPools("Hội thảo kiểm tra persist",
                pool("KHOA", "Khoa Công nghệ Thông tin", 50, 1, true, false)));
        List<String> updateStatements = PoolSqlCollector.INSTANCE.drain();

        assertThat(selectsByPoolId(createStatements)).as("tạo sự kiện").isEmpty();
        assertThat(selectsByPoolId(updateStatements)).as("sửa sự kiện").isEmpty();
        assertThat(insertsIntoPools(createStatements)).as("pool mới được INSERT khi tạo").isEqualTo(2);
        assertThat(insertsIntoPools(updateStatements)).as("pool mới được INSERT khi sửa").isEqualTo(1);
    }

    // Mốc thời gian đúng từng giây để giá trị gửi lên khớp tuyệt đối với giá trị đã lưu (cột timestamp
    // chỉ giữ micro giây); nhờ vậy lần lưu thứ hai không còn cột nào của events thay đổi.
    private static Map<String, Object> withWholeSecondTimestamps(Map<String, Object> body) {
        for (String field : List.of("startAt", "endAt", "registrationDeadline", "attendanceOpenAt",
                "attendanceCloseAt")) {
            body.put(field, Instant.parse((String) body.get(field)).truncatedTo(ChronoUnit.SECONDS).toString());
        }
        return body;
    }

    private static final Pattern SELECT_POOL_BY_ID =
            Pattern.compile("^select .* from event_pools \\w+ where \\w+\\.id=\\?$");

    private static List<String> selectsByPoolId(List<String> statements) {
        return statements.stream().filter(sql -> SELECT_POOL_BY_ID.matcher(sql).find()).toList();
    }

    private static long insertsIntoPools(List<String> statements) {
        return statements.stream().filter(sql -> sql.startsWith("insert into event_pools ")).count();
    }

    private String updateEvent(String currentJson, Map<String, Object> body) throws Exception {
        body.put("version", JsonPath.<Integer>read(currentJson, "$.version"));
        return mockMvc.perform(put("/api/v1/events/{id}", JsonPath.<String>read(currentJson, "$.id"))
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private String createEvent(Map<String, Object> body) throws Exception {
        String response = mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        createdEventIds.add(UUID.fromString(JsonPath.<String>read(response, "$.id")));
        return response;
    }
}
