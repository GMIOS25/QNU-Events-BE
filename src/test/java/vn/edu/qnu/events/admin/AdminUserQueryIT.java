package vn.edu.qnu.events.admin;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.support.TestUsers;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Ngữ cảnh riêng (bộ đếm SQL) phải giữ pool nhỏ và đóng lại sau lớp: mỗi ngữ cảnh mặc định chiếm 30 trong
// tổng 100 kết nối của Postgres, bộ IT giữ nhiều ngữ cảnh cùng lúc nên ngữ cảnh sau sẽ không kết nối được.
@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=5")
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AdminUserQueryIT {

    private static final String BASE_PATH = "/api/v1/admin/users";
    private static final int MANY_USERS = 30;

    @TestConfiguration
    static class SqlProbeConfiguration {

        // StatementInspector của Hibernate chỉ thấy câu SQL do JPA sinh ra, không thấy câu do JdbcClient chạy,
        // nên câu JDBC được đếm bằng một lớp bọc JdbcClient vẫn chạy đúng SQL thật.
        @Bean
        static BeanPostProcessor countingJdbcClient() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (!(bean instanceof JdbcClient delegate)) {
                        return bean;
                    }
                    return new JdbcClient() {
                        @Override
                        public StatementSpec sql(String sql) {
                            AccountSqlCollector.INSTANCE.record(sql);
                            return delegate.sql(sql);
                        }
                    };
                }
            };
        }
    }

    // Chỉ đếm câu SQL đọc danh sách tài khoản: bỏ qua truy vấn phiên của tầng bảo mật và của tiến trình nền.
    static final class AccountSqlCollector {

        private static final AccountSqlCollector INSTANCE = new AccountSqlCollector();

        private final List<String> statements = new CopyOnWriteArrayList<>();

        private void record(String sql) {
            statements.add(sql);
        }

        private void clear() {
            statements.clear();
        }

        private List<String> drainAccountQueries() {
            List<String> accountQueries = statements.stream()
                    .filter(sql -> sql.toLowerCase(Locale.ROOT).contains("from app_user"))
                    .toList();
            statements.clear();
            return accountQueries;
        }
    }

    private record Reads(List<Map<String, Object>> rows, List<String> queries) {
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AuditService auditService;

    @Autowired
    private JdbcClient jdbcClient;

    @Value("${app.seed.demo-password}")
    private String demoPassword;

    private String adminToken;
    private UUID adminId;
    private String prefix;
    private final List<UUID> userIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        adminToken = authService.login(new LoginRequest("admin01", demoPassword)).accessToken();
        adminId = jdbcClient.sql("SELECT id FROM app_user WHERE login_id = 'admin01'").query(UUID.class).single();
        prefix = "qe35q" + System.nanoTime();
    }

    @AfterEach
    void tearDown() {
        if (!userIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:ids)").param("ids", userIds).update();
            jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (:ids)").param("ids", userIds).update();
            jdbcClient.sql("DELETE FROM app_user WHERE id IN (:ids)").param("ids", userIds).update();
        }
    }

    @Test
    @DisplayName("QE-35: danh sách tài khoản luôn đọc đúng hai câu SQL (đếm, trang dữ liệu) và chi tiết đúng một câu dù có nhiều tài khoản và nhiều dòng audit, và không đọc cột bí mật")
    void accountReadsStayConstantAndSkipCredentialColumns() throws Exception {
        users(3, "few");
        List<UUID> many = users(MANY_USERS, "many");

        Reads small = list("few", 3);
        Reads large = list("many", MANY_USERS);
        Reads detail = detail(many.get(0));

        assertThat(small.rows()).hasSize(3);
        assertThat(large.rows()).hasSize(20);
        assertThat(small.queries()).hasSize(2);
        assertThat(large.queries()).hasSize(2);
        assertThat(detail.rows()).hasSize(1);
        assertThat(detail.queries()).hasSize(1);

        Stream<String> lowered = Stream.concat(large.queries().stream(), detail.queries().stream())
                .map(sql -> sql.toLowerCase(Locale.ROOT));
        assertThat(lowered).allSatisfy(sql -> assertThat(sql)
                .doesNotContain("password_hash")
                .doesNotContain("google_sub"));
        assertThat(large.queries())
                .filteredOn(sql -> sql.toLowerCase(Locale.ROOT).contains("limit :limit offset :offset"))
                .hasSize(1);
    }

    // Tạo nhóm tài khoản cùng tiền tố tên đăng nhập; cứ ba tài khoản thì một tài khoản có thêm vai trò và một dòng audit.
    private List<UUID> users(int count, String group) {
        List<UUID> created = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            UUID userId = TestUsers.createUser(jdbcClient, prefix + group + String.format("%02d", i), "STUDENT", null);
            userIds.add(userId);
            created.add(userId);
            if (i % 3 == 0) {
                jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:userId, 'CLASS_REPRESENTATIVE')")
                        .param("userId", userId).update();
                auditService.record(adminId, "SYSTEM_ADMIN", "GRANT_ROLE", "USER", userId.toString(),
                        "SUCCESS", null, Map.of("reason", "QE-35", "role", "CLASS_REPRESENTATIVE"));
            }
        }
        return created;
    }

    private Reads list(String group, int expectedTotal) throws Exception {
        AccountSqlCollector.INSTANCE.clear();
        String body = mockMvc.perform(get(BASE_PATH).param("q", prefix + group)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<Integer>read(body, "$.totalElements")).isEqualTo(expectedTotal);
        return new Reads(JsonPath.read(body, "$.content"), AccountSqlCollector.INSTANCE.drainAccountQueries());
    }

    private Reads detail(UUID userId) throws Exception {
        AccountSqlCollector.INSTANCE.clear();
        MockHttpServletRequestBuilder request = get(BASE_PATH + "/" + userId)
                .header("Authorization", "Bearer " + adminToken);
        String body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId.toString()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> row = JsonPath.read(body, "$");
        return new Reads(List.of(row), AccountSqlCollector.INSTANCE.drainAccountQueries());
    }
}
