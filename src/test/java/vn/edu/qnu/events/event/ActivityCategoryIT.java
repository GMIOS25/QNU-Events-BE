package vn.edu.qnu.events.event;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class ActivityCategoryIT {

    private static final String PATH = "/api/v1/activity-categories";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private JdbcClient jdbcClient;

    private String ownerToken;
    private String studentToken;
    private String adminToken;

    @BeforeEach
    void setUp() {
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        studentToken = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
    }

    @Test
    @DisplayName("QE-12: chưa đăng nhập thì không xem được danh mục hoạt động (401)")
    void anonymousCannotListCategories() throws Exception {
        mockMvc.perform(get(PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("QE-12: EVENT_OWNER, STUDENT và SYSTEM_ADMIN đều xem được 8 danh mục hoạt động đang bật")
    void everyAuthenticatedRoleCanListCategories() throws Exception {
        for (String token : List.of(ownerToken, studentToken, adminToken)) {
            mockMvc.perform(get(PATH).header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(8)))
                    .andExpect(jsonPath("$[*].code", hasItem("WORKSHOP")))
                    .andExpect(jsonPath("$[*].code", hasItem("VOLUNTEER")))
                    .andExpect(jsonPath("$[*].code", hasItem("SCIENTIFIC_RESEARCH")))
                    .andExpect(jsonPath("$[0].code", not(emptyOrNullString())))
                    .andExpect(jsonPath("$[0].name", not(emptyOrNullString())))
                    .andExpect(jsonPath("$[0].defaultPoints").isNumber());
        }
    }

    @Test
    @DisplayName("QE-12: danh mục hoạt động chỉ nhận GET, phương thức khác trả 403")
    void unsupportedMethodsReturnForbidden() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(PATH)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("QE-12: danh mục bị tắt không xuất hiện trong danh sách, danh sách sắp tăng theo code")
    void inactiveCategoriesAreHiddenAndListIsSortedByCode() throws Exception {
        jdbcClient.sql("UPDATE activity_category SET is_active = false WHERE code = 'WORKSHOP'").update();
        try {
            String body = mockMvc.perform(get(PATH).header("Authorization", "Bearer " + ownerToken))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();

            List<String> codes = JsonPath.read(body, "$[*].code");
            assertThat(codes).hasSize(7).isSorted().doesNotContain("WORKSHOP");
        } finally {
            jdbcClient.sql("UPDATE activity_category SET is_active = true WHERE code = 'WORKSHOP'").update();
        }
    }
}
