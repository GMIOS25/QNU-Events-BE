package vn.edu.qnu.events.auth;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.audit.AuditLog;
import vn.edu.qnu.events.audit.AuditLogRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.security.auth-rate-limit.enabled=true",
        "app.security.auth-rate-limit.max-requests=3",
        "app.security.auth-rate-limit.window-seconds=60"
})
class AuthRateLimitIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Test
    @DisplayName("SEC3-04: POST /api/v1/auth/login trả 429 RATE_LIMIT_EXCEEDED kèm Retry-After và ghi audit AUTH_RATE_LIMITED")
    void loginEndpointReturns429AndAuditsAfterLimit() throws Exception {
        String ip = "198.51.100.10";
        String payload = """
                {
                    "loginId": "unknown_rate_limit_user",
                    "password": "WrongPassword1!"
                }
                """;

        for (int i = 0; i < 3; i++) {
            int statusCode = mockMvc.perform(post("/api/v1/auth/login")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andReturn()
                    .getResponse()
                    .getStatus();
            assertThat(statusCode).isNotEqualTo(429);
        }

        mockMvc.perform(post("/api/v1/auth/login")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value("RATE_LIMIT_EXCEEDED"));

        List<AuditLog> logs = auditLogRepository.findByActionOrderByOccurredAtDesc(AuthEndpointRateLimiter.AUDIT_ACTION);
        String expectedHash = AuthEndpointRateLimiter.sha256Prefix16(ip);
        assertThat(logs).anySatisfy(entry -> {
            assertThat(entry.getOutcome()).isEqualTo("DENIED");
            assertThat(entry.getReasonCode()).isEqualTo("RATE_LIMIT_EXCEEDED");
            assertThat(entry.getTargetId()).isEqualTo("LOGIN");
            assertThat(entry.getDetails()).containsEntry("clientHash", expectedHash);
            assertThat(entry.getDetails().values()).doesNotContain(ip);
        });
    }

    @Test
    @DisplayName("SEC3-04: POST /api/v1/auth/google và /refresh áp giới hạn IP độc lập")
    void googleAndRefreshEndpointsEnforceRateLimitIndependently() throws Exception {
        String ip = "198.51.100.20";
        String googlePayload = """
                {
                    "idToken": "invalid-google-id-token"
                }
                """;

        for (int i = 0; i < 3; i++) {
            int statusCode = mockMvc.perform(post("/api/v1/auth/google")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(googlePayload))
                    .andReturn()
                    .getResponse()
                    .getStatus();
            assertThat(statusCode).isNotEqualTo(429);
        }

        mockMvc.perform(post("/api/v1/auth/google")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(googlePayload))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value("RATE_LIMIT_EXCEEDED"));

        // Cùng IP nhưng gọi /refresh vẫn còn quota riêng 3 lượt
        for (int i = 0; i < 3; i++) {
            int statusCode = mockMvc.perform(post("/api/v1/auth/refresh")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            }))
                    .andReturn()
                    .getResponse()
                    .getStatus();
            assertThat(statusCode).isNotEqualTo(429);
        }

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        }))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value("RATE_LIMIT_EXCEEDED"));
    }
}
