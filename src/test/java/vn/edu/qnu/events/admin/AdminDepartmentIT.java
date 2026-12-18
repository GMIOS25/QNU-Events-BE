package vn.edu.qnu.events.admin;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-73: danh sách khoa/đơn vị để chọn phạm vi khi cấp vai trò chủ sự kiện.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AdminDepartmentIT {

    private static final String PATH = "/api/v1/admin/departments";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private JdbcClient jdbcClient;

    @Value("${app.seed.demo-password}")
    private String demoPassword;

    private final List<UUID> departmentIds = new ArrayList<>();
    private String adminToken;
    private String studentToken;
    private String rootCode;
    private String childCode;
    private String otherCode;
    private UUID rootId;

    @BeforeEach
    void setUp() {
        String suffix = Long.toString(System.nanoTime(), 36);
        rootCode = "QE73A" + suffix;
        childCode = "QE73B" + suffix;
        otherCode = "QE73C" + suffix;
        rootId = newDepartment(rootCode, "Khoa QE-73", null, true);
        newDepartment(childCode, "Bộ môn QE-73", rootId, false);
        newDepartment(otherCode, "Trung tâm QE-73", null, false);
        adminToken = login("admin01");
        studentToken = login("sv001");
    }

    @AfterEach
    void tearDown() {
        jdbcClient.sql("DELETE FROM org_department WHERE code = :code").param("code", childCode).update();
        for (UUID id : departmentIds) {
            jdbcClient.sql("DELETE FROM org_department WHERE id = :id").param("id", id).update();
        }
    }

    @Test
    void listsDepartmentsOrderedByCodeWithHierarchyFields() throws Exception {
        String body = mockMvc.perform(get(PATH).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        List<Map<String, Object>> mine = JsonPath.parse(body)
                .read("$[?(@.code == '%s' || @.code == '%s' || @.code == '%s')]".formatted(rootCode, childCode, otherCode));
        assertThat(mine).extracting(item -> item.get("code")).containsExactly(rootCode, childCode, otherCode);
        Map<String, Object> root = mine.get(0);
        assertThat(root).containsOnlyKeys("id", "code", "name", "parentId", "isAcademicFaculty");
        assertThat(root.get("id")).isEqualTo(rootId.toString());
        assertThat(root.get("name")).isEqualTo("Khoa QE-73");
        assertThat(root.get("parentId")).isNull();
        assertThat(root.get("isAcademicFaculty")).isEqualTo(true);
        Map<String, Object> child = mine.get(1);
        assertThat(child.get("parentId")).isEqualTo(rootId.toString());
        assertThat(child.get("isAcademicFaculty")).isEqualTo(false);
    }

    @Test
    void departmentListIsOnlyForSystemAdmin() throws Exception {
        mockMvc.perform(get(PATH).header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get(PATH).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    private UUID newDepartment(String code, String name, UUID parentId, boolean isAcademicFaculty) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO org_department (id, code, name, parent_id, is_academic_faculty)
                        VALUES (:id, :code, :name, :parentId, :isAcademicFaculty)
                        """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .param("parentId", parentId)
                .param("isAcademicFaculty", isAcademicFaculty)
                .update();
        departmentIds.add(id);
        return id;
    }

    private String login(String loginId) {
        return authService.login(new LoginRequest(loginId, demoPassword)).accessToken();
    }
}
