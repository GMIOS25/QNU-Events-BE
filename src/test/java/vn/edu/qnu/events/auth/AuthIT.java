package vn.edu.qnu.events.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import jakarta.servlet.http.Cookie;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AuthIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    @DisplayName("A-AUTH-03: Tài khoản LOCKED gửi sai mật khẩu trả 401 INVALID_CREDENTIALS, đúng mật khẩu trả 403 FORBIDDEN")
    void loginWithLockedUserReturnsForbidden() throws Exception {
        String encodedDemoPassword = passwordEncoder.encode("Demo@12345");
        AppUser lockedUser = appUserRepository.findByLoginId("locked_user_01")
                .orElseGet(() -> new AppUser(
                        java.util.UUID.randomUUID(),
                        "locked_user_01",
                        encodedDemoPassword,
                        "Người Dùng Bị Khóa",
                        null,
                        null,
                        java.util.Set.of("STUDENT")
                ));
        lockedUser.setPasswordHash(encodedDemoPassword);
        lockedUser.setStatus(UserStatus.LOCKED);
        appUserRepository.save(lockedUser);

        String wrongPasswordPayload = """
                {
                    "loginId": "locked_user_01",
                    "password": "WrongPassword"
                }
                """;
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongPasswordPayload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        String correctPasswordPayload = """
                {
                    "loginId": "locked_user_01",
                    "password": "Demo@12345"
                }
                """;
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correctPasswordPayload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("Tài khoản của bạn đã bị khóa."));
    }

    @Test
    @DisplayName("Mật khẩu trong database phải là chuỗi băm BCrypt ($2) và không phải plaintext")
    void passwordsInDatabaseAreBcryptHashedNotPlaintext() {
        AppUser owner = appUserRepository.findByLoginId("owner01").orElseThrow();
        assertTrue(owner.getPasswordHash().startsWith("$2"), "Password hash phải bắt đầu bằng $2");
        assertFalse(owner.getPasswordHash().contains("Demo@12345"), "Password hash không được chứa plaintext");
    }

    @Test
    @DisplayName("STUDENT không có quyền gọi endpoint tạo sự kiện của EVENT_OWNER (403 FORBIDDEN)")
    void studentCallingPostEventsReturns403() throws Exception {
        String loginPayload = """
                {
                    "loginId": "sv001",
                    "password": "Demo@12345"
                }
                """;

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isOk())
                .andReturn();

        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString())
                .get("accessToken").asText();

        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("EVENT_OWNER không có quyền gọi endpoint đăng ký sự kiện của STUDENT (403 FORBIDDEN)")
    void ownerCallingPostRegistrationsReturns403() throws Exception {
        String loginPayload = """
                {
                    "loginId": "owner01",
                    "password": "Demo@12345"
                }
                """;

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isOk())
                .andReturn();

        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString())
                .get("accessToken").asText();

        mockMvc.perform(post("/api/v1/events/" + java.util.UUID.randomUUID() + "/registrations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("Đăng nhập thành công với tài khoản hợp lệ trả về JWT token và thông tin người dùng")
    void loginWithValidCredentialsReturnsJwtAndUserInfo() throws Exception {
        String loginPayload = """
                {
                    "loginId": "owner01",
                    "password": "Demo@12345"
                }
                """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken", not(emptyOrNullString())))
                .andExpect(jsonPath("$.expiresAt", not(emptyOrNullString())))
                .andExpect(jsonPath("$.user.fullName").value("Nguyễn Văn Chủ Sự Kiện"))
                .andExpect(jsonPath("$.user.roles", hasItem("EVENT_OWNER")));
    }

    @Test
    @DisplayName("Sai mật khẩu và tài khoản không tồn tại trả về cùng cấu trúc lỗi INVALID_CREDENTIALS")
    void loginWithInvalidCredentialsReturnsIdenticalError() throws Exception {
        String wrongPasswordPayload = """
                {
                    "loginId": "owner01",
                    "password": "WrongPassword@123"
                }
                """;

        String nonExistentUserPayload = """
                {
                    "loginId": "non_existent_user_999",
                    "password": "AnyPassword@123"
                }
                """;

        MvcResult resultWrongPw = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongPasswordPayload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Thông tin đăng nhập không chính xác."))
                .andReturn();

        MvcResult resultWrongUser = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(nonExistentUserPayload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Thông tin đăng nhập không chính xác."))
                .andReturn();

        JsonNode jsonWrongPw = objectMapper.readTree(resultWrongPw.getResponse().getContentAsString());
        JsonNode jsonWrongUser = objectMapper.readTree(resultWrongUser.getResponse().getContentAsString());

        org.junit.jupiter.api.Assertions.assertEquals(jsonWrongPw.get("code").asText(), jsonWrongUser.get("code").asText());
        org.junit.jupiter.api.Assertions.assertEquals(jsonWrongPw.get("message").asText(), jsonWrongUser.get("message").asText());
    }

    @Test
    @DisplayName("Đăng xuất thu hồi session và dùng lại token cũ sẽ bị từ chối với SESSION_REVOKED")
    void logoutRevokesSessionAndSubsequentCallFails() throws Exception {
        String loginPayload = """
                {
                    "loginId": "sv001",
                    "password": "Demo@12345"
                }
                """;

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isOk())
                .andReturn();

        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString())
                .get("accessToken").asText();

        // Kiểm tra token hoạt động bình thường trên /auth/me
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Trần Sinh Viên 1"));

        // Gọi logout -> 204 No Content
        mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        // Dùng lại token đã bị thu hồi -> 401 SESSION_REVOKED
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    @Test
    @DisplayName("EVENT_OWNER lấy danh sách lớp học thành công qua GET /api/v1/classes")
    void ownerCanFetchClasses() throws Exception {
        String loginPayload = """
                {
                    "loginId": "owner01",
                    "password": "Demo@12345"
                }
                """;

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isOk())
                .andReturn();

        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString())
                .get("accessToken").asText();

        mockMvc.perform(get("/api/v1/classes")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code", not(emptyOrNullString())))
                .andExpect(jsonPath("$[0].name", not(emptyOrNullString())));
    }

    @Test
    @DisplayName("A-AUTH-06 IT: Sai mật khẩu 5 lần liên tiếp khóa tạm 15 phút và chặn mật khẩu đúng với 403")
    void bruteForceFiveFailuresLocksAccountTemporarily() throws Exception {
        String loginId = "bf_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        AppUser user = new AppUser(
                java.util.UUID.randomUUID(),
                loginId,
                passwordEncoder.encode("Demo@12345"),
                "Brute Force User",
                null,
                null,
                java.util.Set.of("STUDENT")
        );
        appUserRepository.save(user);

        String wrongPayload = """
                {"loginId": "%s", "password": "WrongPassword!"}
                """.formatted(loginId);

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(wrongPayload))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        }

        String rightPayload = """
                {"loginId": "%s", "password": "Demo@12345"}
                """.formatted(loginId);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rightPayload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("A-AUTH-07 IT: rememberMe=true cấp HttpOnly refresh cookie + CSRF, refresh xoay vòng token & chặn reuse")
    void rememberMeIssuesCookiesRefreshesAndBlocksReuse() throws Exception {
        String loginPayload = """
                {"loginId": "sv001", "password": "Demo@12345", "rememberMe": true}
                """;

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isOk())
                .andExpect(header().stringValues("Set-Cookie", hasItem(containsString("qnu_refresh="))))
                .andExpect(header().stringValues("Set-Cookie", hasItem(containsString("HttpOnly"))))
                .andExpect(header().stringValues("Set-Cookie", hasItem(containsString("XSRF-TOKEN="))))
                .andReturn();

        Cookie refreshCookie = loginResult.getResponse().getCookie("qnu_refresh");
        Cookie xsrfCookie = loginResult.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(refreshCookie);
        assertNotNull(xsrfCookie);

        // Thiếu X-XSRF-TOKEN header -> 403 FORBIDDEN
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie, xsrfCookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Đúng Double-Submit CSRF -> 200 OK + accessToken mới + xoay refresh cookie
        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken", not(emptyOrNullString())))
                .andReturn();

        Cookie rotatedRefresh = refreshResult.getResponse().getCookie("qnu_refresh");
        Cookie rotatedXsrf = refreshResult.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(rotatedRefresh);
        assertNotNull(rotatedXsrf);
        assertFalse(rotatedRefresh.getValue().equals(refreshCookie.getValue()));

        // Reuse token cũ -> 401 SESSION_REVOKED
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie, rotatedXsrf)
                        .header("X-XSRF-TOKEN", rotatedXsrf.getValue()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    @Test
    @DisplayName("D-3 IT: logout-all thu hồi toàn bộ phiên và tăng auth_version chặn JWT cũ ngay lập tức")
    void logoutAllRevokesAllSessionsAndInvalidatesOldTokens() throws Exception {
        String loginId = "lo_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        AppUser user = new AppUser(
                java.util.UUID.randomUUID(),
                loginId,
                passwordEncoder.encode("Demo@12345"),
                "Logout All User",
                null,
                null,
                java.util.Set.of("STUDENT")
        );
        appUserRepository.save(user);

        String loginPayload = """
                {"loginId": "%s", "password": "Demo@12345"}
                """.formatted(loginId);

        String token1 = objectMapper.readTree(
                mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginPayload))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()
        ).get("accessToken").asText();

        String token2 = objectMapper.readTree(
                mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginPayload))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()
        ).get("accessToken").asText();

        mockMvc.perform(post("/api/v1/auth/logout-all")
                        .header("Authorization", "Bearer " + token2))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token1))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token2))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    @Test
    @DisplayName("D-3 IT: Giới hạn 5 phiên đồng thời FIFO thu hồi phiên thứ nhất khi mở phiên thứ 6")
    void sixthConcurrentSessionEvictsOldest() throws Exception {
        String loginId = "fifo_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        AppUser user = new AppUser(
                java.util.UUID.randomUUID(),
                loginId,
                passwordEncoder.encode("Demo@12345"),
                "FIFO User",
                null,
                null,
                java.util.Set.of("STUDENT")
        );
        appUserRepository.save(user);

        String loginPayload = """
                {"loginId": "%s", "password": "Demo@12345"}
                """.formatted(loginId);

        String firstToken = null;
        String lastToken = null;
        for (int i = 0; i < 6; i++) {
            String token = objectMapper.readTree(
                    mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginPayload))
                            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()
            ).get("accessToken").asText();
            if (i == 0) {
                firstToken = token;
            }
            lastToken = token;
        }

        assertEquals(true, firstToken != null && lastToken != null);

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + firstToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + lastToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loginId").value(loginId));
    }
}

