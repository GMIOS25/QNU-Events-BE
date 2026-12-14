package vn.edu.qnu.events.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-84 / QE-169 (Subsumed QE-52): Kiểm chứng /v3/api-docs sinh đặc tả OpenAPI 3.x hợp lệ
 * chứa đủ security schemes và các endpoint cốt lõi khi bật springdoc.api-docs.enabled=true.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "springdoc.api-docs.enabled=true",
        "app.scheduling.enabled=false"
})
class OpenApiSpecIT {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("GET /v3/api-docs sinh OpenAPI JSON hợp lệ với đầy đủ paths và security schemes")
    void openApiEndpointExposesValidSpecAndCorePaths() throws Exception {
        MvcResult result = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(root.path("openapi").asText()).startsWith("3.");
        assertThat(root.path("info").path("title").asText()).isEqualTo("QNU Events API");
        assertThat(root.path("info").path("version").asText()).isEqualTo("v1");

        JsonNode securitySchemes = root.path("components").path("securitySchemes");
        assertThat(securitySchemes.has("bearerAuth")).isTrue();
        assertThat(securitySchemes.has("refreshCookieAuth")).isTrue();

        JsonNode paths = root.path("paths");
        assertThat(paths.has("/api/v1/auth/login")).isTrue();
        assertThat(paths.has("/api/v1/auth/google")).isTrue();
        assertThat(paths.has("/api/v1/events")).isTrue();
        assertThat(paths.has("/api/v1/me/notifications")).isTrue();
        assertThat(paths.has("/api/v1/admin/audit-logs")).isTrue();
        assertThat(paths.has("/api/v1/review/evidences")).isTrue();
    }
}
