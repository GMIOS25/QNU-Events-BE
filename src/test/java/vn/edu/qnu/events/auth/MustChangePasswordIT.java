package vn.edu.qnu.events.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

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
class MustChangePasswordIT {

    private static final String TEMP_PASSWORD = "TempPassword@123";
    private static final String NEW_PASSWORD = "NewStrongPassword@456";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    @DisplayName("BUG-BE-02: must_change_password=true chặn API nghiệp vụ 403 PASSWORD_CHANGE_REQUIRED và mở lại sau khi đổi mật khẩu")
    void enforcesPasswordChangeBeforeAllowingBusinessEndpoints() throws Exception {
        String loginId = "must_change_" + UUID.randomUUID().toString().substring(0, 8);
        AppUser user = new AppUser(
                UUID.randomUUID(),
                loginId,
                passwordEncoder.encode(TEMP_PASSWORD),
                "Sinh Viên Cần Đổi MK",
                null,
                null,
                Set.of("STUDENT")
        );
        user.setMustChangePassword(true);
        appUserRepository.save(user);

        String initialToken = login(loginId, TEMP_PASSWORD);

        mockMvc.perform(get("/api/v1/events")
                        .header("Authorization", "Bearer " + initialToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));

        mockMvc.perform(get("/api/v1/me/history")
                        .header("Authorization", "Bearer " + initialToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + initialToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(true));

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer " + initialToken))
                .andExpect(status().isNoContent());

        String secondToken = login(loginId, TEMP_PASSWORD);
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header("Authorization", "Bearer " + secondToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "currentPassword": "%s",
                                    "newPassword": "%s"
                                }
                                """.formatted(TEMP_PASSWORD, NEW_PASSWORD)))
                .andExpect(status().isNoContent());

        assertThat(appUserRepository.findByLoginId(loginId).orElseThrow().isMustChangePassword()).isFalse();

        String postChangeToken = login(loginId, NEW_PASSWORD);
        mockMvc.perform(get("/api/v1/events")
                        .header("Authorization", "Bearer " + postChangeToken))
                .andExpect(status().isOk());
    }

    private String login(String loginId, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "loginId": "%s",
                                    "password": "%s"
                                }
                                """.formatted(loginId, password)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .get("accessToken")
                .asText();
    }
}
