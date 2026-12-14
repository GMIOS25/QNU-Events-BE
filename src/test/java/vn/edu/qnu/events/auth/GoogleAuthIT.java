package vn.edu.qnu.events.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-74 / QE-168: Integration test end-to-end cho {@code POST /api/v1/auth/google} trên PostgreSQL 17.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class GoogleAuthIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcClient jdbcClient;

    @MockitoBean
    private GoogleIdTokenVerifier googleIdTokenVerifier;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private AppUser demoSv1;
    private AppUser demoOwner1;

    @BeforeEach
    void setUp() {
        cleanUpTestRows();
        demoSv1 = appUserRepository.findByLoginId("sv001").orElseThrow();
        demoSv1.setEmail("sv001@st.qnu.edu.vn");
        demoSv1.setGoogleSub(null);
        appUserRepository.save(demoSv1);

        demoOwner1 = appUserRepository.findByLoginId("owner01").orElseThrow();
        demoOwner1.setEmail("owner01@qnu.edu.vn");
        demoOwner1.setGoogleSub(null);
        appUserRepository.save(demoOwner1);
    }

    @AfterEach
    void tearDown() {
        cleanUpTestRows();
    }

    private void cleanUpTestRows() {
        jdbcClient.sql("UPDATE app_user SET google_sub = NULL WHERE login_id IN ('sv001', 'sv002', 'sv003', 'owner01', 'owner02', 'admin01', 'cvht01')").update();
        jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'google_it_%')").update();
        jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'google_it_%')").update();
        jdbcClient.sql("""
                DELETE FROM app_user
                WHERE login_id LIKE 'google_it_%'
                  AND id NOT IN (SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL)
                """).update();
    }

    @Test
    @DisplayName("QE-74: Sinh viên email @st.qnu.edu.vn đăng nhập lần đầu bind google_sub, nhận JWT + cookie và ghi audit")
    void studentLogsInWithQnuGoogleAndBindsGoogleSub() throws Exception {
        when(googleIdTokenVerifier.verify("tok-sv1"))
                .thenReturn(new GoogleUserClaims("sub-sv001-it", "sv001@st.qnu.edu.vn", true, "st.qnu.edu.vn"));

        MvcResult result = mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "idToken": "tok-sv1", "rememberMe": true }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.loginId").value("sv001"))
                .andExpect(jsonPath("$.user.googleSub").doesNotExist())
                .andExpect(jsonPath("$.user.email").doesNotExist())
                .andExpect(header().string("Set-Cookie", containsString("qnu_refresh=")))
                .andReturn();

        Cookie refreshCookie = result.getResponse().getCookie("qnu_refresh");
        assertThat(refreshCookie).isNotNull();
        assertThat(refreshCookie.isHttpOnly()).isTrue();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        String accessToken = body.get("accessToken").asText();

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loginId").value("sv001"));

        AppUser reloaded = appUserRepository.findById(demoSv1.getId()).orElseThrow();
        assertThat(reloaded.getGoogleSub()).isEqualTo("sub-sv001-it");

        Integer auditCount = jdbcClient.sql("""
                        SELECT COUNT(*) FROM audit_logs
                        WHERE actor_id = :userId AND action = 'AUTH_GOOGLE_SUCCESS' AND outcome = 'SUCCESS'
                        """)
                .param("userId", demoSv1.getId())
                .query(Integer.class)
                .single();
        assertThat(auditCount).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("QE-168: Chặn subdomain giả mạo evil.st.qnu.edu.vn, domain fakeqnu.edu.vn và Gmail cá nhân")
    void blocksSpoofedSubdomainsAndExternalDomains() throws Exception {
        for (String spoofEmail : new String[]{"sv001@evil.st.qnu.edu.vn", "sv001@fakeqnu.edu.vn", "sv001@gmail.com"}) {
            when(googleIdTokenVerifier.verify("tok-" + spoofEmail))
                    .thenReturn(new GoogleUserClaims("sub-evil", spoofEmail, true, null));

            mockMvc.perform(post("/api/v1/auth/google")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"idToken\":\"tok-" + spoofEmail + "\"}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("OAUTH_DOMAIN_NOT_ALLOWED"));
        }

        AppUser reloaded = appUserRepository.findById(demoSv1.getId()).orElseThrow();
        assertThat(reloaded.getGoogleSub()).isNull();
    }

    @Test
    @DisplayName("QE-168: Tài khoản @st.qnu.edu.vn chưa cấp phát bị từ chối OAUTH_ACCOUNT_NOT_PROVISIONED và không tự tạo user")
    void blocksUnprovisionedQnuAccountWithoutAutoCreate() throws Exception {
        long usersBefore = appUserRepository.count();

        when(googleIdTokenVerifier.verify("tok-unprovisioned"))
                .thenReturn(new GoogleUserClaims("sub-unprov", "chuacapphat999@st.qnu.edu.vn", true, "st.qnu.edu.vn"));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "idToken": "tok-unprovisioned" }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OAUTH_ACCOUNT_NOT_PROVISIONED"));

        assertThat(appUserRepository.count()).isEqualTo(usersBefore);
    }

    @Test
    @DisplayName("QE-74: Tài khoản đã gắn google_sub A bị từ chối OAUTH_IDENTITY_MISMATCH khi đăng nhập bằng google_sub B")
    void rejectsMismatchedGoogleSub() throws Exception {
        demoSv1.setGoogleSub("sub-original-it");
        appUserRepository.save(demoSv1);

        when(googleIdTokenVerifier.verify("tok-mismatch"))
                .thenReturn(new GoogleUserClaims("sub-attacker-it", "sv001@st.qnu.edu.vn", true, "st.qnu.edu.vn"));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "idToken": "tok-mismatch" }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OAUTH_IDENTITY_MISMATCH"));
    }

    @Test
    @DisplayName("QE-74: Tài khoản LOCKED có email QNU hợp lệ vẫn bị chặn 403 FORBIDDEN")
    void rejectsLockedUserEvenWithValidQnuGoogleEmail() throws Exception {
        AppUser locked = new AppUser(
                UUID.randomUUID(),
                "google_it_locked",
                passwordEncoder.encode("Demo@12345"),
                "Locked Google User",
                null,
                null,
                Set.of("STUDENT")
        );
        locked.setEmail("google_it_locked@st.qnu.edu.vn");
        locked.setStatus(UserStatus.LOCKED);
        appUserRepository.save(locked);

        when(googleIdTokenVerifier.verify("tok-locked"))
                .thenReturn(new GoogleUserClaims("sub-locked-it", "google_it_locked@st.qnu.edu.vn", true, "st.qnu.edu.vn"));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "idToken": "tok-locked" }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        AppUser reloaded = appUserRepository.findById(locked.getId()).orElseThrow();
        assertThat(reloaded.getGoogleSub()).isNull();
    }

    @Test
    @DisplayName("QE-74: Token không hợp lệ trả 401 UNAUTHENTICATED và tài khoản @qnu.edu.vn giữ nguyên vai trò DB")
    void rejectsInvalidTokenAndSupportsStaffQnuRoles() throws Exception {
        when(googleIdTokenVerifier.verify("tok-invalid"))
                .thenThrow(new ApiException(ErrorCode.UNAUTHENTICATED, "Token Google không hợp lệ."));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "idToken": "tok-invalid" }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        when(googleIdTokenVerifier.verify("tok-owner"))
                .thenReturn(new GoogleUserClaims("sub-owner-it", "owner01@qnu.edu.vn", true, "qnu.edu.vn"));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "idToken": "tok-owner" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.loginId").value("owner01"))
                .andExpect(jsonPath("$.user.roles[0]").value("EVENT_OWNER"));
    }
}
