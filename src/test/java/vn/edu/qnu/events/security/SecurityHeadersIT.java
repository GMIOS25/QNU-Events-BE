package vn.edu.qnu.events.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * QE-164 (QE-49, NFR-SEC): header bảo mật chuẩn có mặt trên response API JSON, kể cả 401/403/404,
 * và body lỗi không lộ stack trace hay tên lớp nội bộ.
 *
 * <p>Kiểm tra bộ header đầy đủ theo {@code docs/security/sprint2-dto-pii-review.md} §4.4 gồm
 * {@code X-Content-Type-Options}, {@code X-Frame-Options}, {@code Cache-Control}, {@code Pragma},
 * {@code Referrer-Policy}, {@code Permissions-Policy}, {@code Content-Security-Policy} và HSTS trên HTTPS.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class SecurityHeadersIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    private String studentToken;

    @BeforeEach
    void setUp() {
        studentToken = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private void assertStandardHeaders(MockHttpServletResponse response) {
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        assertThat(response.getHeader("Pragma")).isEqualTo("no-cache");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(response.getHeader("Permissions-Policy")).isEqualTo("camera=(), microphone=(), geolocation=()");
        assertThat(response.getHeader("Content-Security-Policy")).isEqualTo("default-src 'none'; frame-ancestors 'none'");
    }

    private void assertNoInternalDetails(MockHttpServletResponse response) throws Exception {
        String body = response.getContentAsString();
        assertThat(body)
                .doesNotContain("Exception")
                .doesNotContain("vn.edu.qnu")
                .doesNotContain("\"trace\"")
                .doesNotContain("SQL");
    }

    @Test
    @DisplayName("200 JSON có dữ liệu cá nhân (lịch sử SV): đủ header chuẩn, không cache")
    void authenticatedJsonResponseHasStandardHeaders() throws Exception {
        MockHttpServletResponse response = perform(get("/api/v1/me/history")
                .header("Authorization", "Bearer " + studentToken));

        assertThat(response.getStatus()).isEqualTo(200);
        assertStandardHeaders(response);
    }

    @Test
    @DisplayName("401 khi thiếu token: đủ header chuẩn, body không lộ chi tiết nội bộ")
    void unauthorizedResponseHasStandardHeaders() throws Exception {
        MockHttpServletResponse response = perform(get("/api/v1/me/history"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertStandardHeaders(response);
        assertNoInternalDetails(response);
    }

    @Test
    @DisplayName("403 khi sai vai trò: đủ header chuẩn, body không lộ chi tiết nội bộ")
    void forbiddenResponseHasStandardHeaders() throws Exception {
        MockHttpServletResponse response = perform(get("/api/v1/advisor/appeals")
                .header("Authorization", "Bearer " + studentToken));

        assertThat(response.getStatus()).isEqualTo(403);
        assertStandardHeaders(response);
        assertNoInternalDetails(response);
    }

    @Test
    @DisplayName("404 tài nguyên không tồn tại: đủ header chuẩn, body không lộ chi tiết nội bộ")
    void notFoundResponseHasStandardHeaders() throws Exception {
        MockHttpServletResponse response = perform(get("/api/v1/review/evidences/" + UUID.randomUUID() + "/file")
                .header("Authorization", "Bearer " + studentToken));

        assertThat(response.getStatus()).isEqualTo(404);
        assertStandardHeaders(response);
        assertNoInternalDetails(response);
    }

    @Test
    @DisplayName("Tham số sai định dạng (400): body không lộ tên lớp hay thông báo exception gốc")
    void badRequestDoesNotLeakInternals() throws Exception {
        MockHttpServletResponse response = perform(get("/api/v1/review/evidences/not-a-uuid/file")
                .header("Authorization", "Bearer " + studentToken));

        assertThat(response.getStatus()).isEqualTo(400);
        assertStandardHeaders(response);
        assertNoInternalDetails(response);
    }

    @Test
    @DisplayName("HSTS: có trên kết nối HTTPS, không gửi trên HTTP")
    void hstsOnlyOnSecureRequests() throws Exception {
        MockHttpServletResponse secure = perform(get("/api/v1/me/history").secure(true)
                .header("Authorization", "Bearer " + studentToken));
        MockHttpServletResponse plain = perform(get("/api/v1/me/history")
                .header("Authorization", "Bearer " + studentToken));

        assertThat(secure.getHeader("Strict-Transport-Security")).contains("max-age=");
        assertThat(plain.getHeader("Strict-Transport-Security")).isNull();
    }
}
