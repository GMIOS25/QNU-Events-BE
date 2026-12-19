package vn.edu.qnu.events.auth;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.importer.UnmatchablePasswordHashGenerator;
import vn.edu.qnu.events.support.TestUsers;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-73: đổi mật khẩu, quên và đặt lại mật khẩu, kích hoạt tài khoản cấp từ import bằng token dùng một lần.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PasswordCredentialIT {

    private static final String CLIENT_BASE_URL = "http://localhost:5173";
    private static final String OLD_PASSWORD = "Qe73-Old-Passw0rd!";
    private static final String NEW_PASSWORD = "Qe73-New-Passw0rd!";
    private static final long RESET_VALIDITY_SECONDS = 30 * 60L;
    private static final long ACTIVATION_VALIDITY_SECONDS = 72 * 3600L;
    private static final Pattern LINK_IN_MAIL = Pattern.compile(
            Pattern.quote(CLIENT_BASE_URL) + "/set-password\\?token=[A-Za-z0-9_-]+&purpose=(ACTIVATION|PASSWORD_RESET)");
    private static final String RESET_SUBJECT = "QNU-Events: Đặt lại mật khẩu";
    private static final String ACTIVATION_SUBJECT = "QNU-Events: Kích hoạt tài khoản";

    private static final Path MAIL_DIR;

    static {
        try {
            MAIL_DIR = Files.createTempDirectory("qe73-mail-");
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void credentialProperties(DynamicPropertyRegistry registry) {
        registry.add("app.mail.outbox-dir", MAIL_DIR::toString);
        registry.add("app.auth.client-base-url", () -> CLIENT_BASE_URL);
    }

    @AfterAll
    static void removeMailDir() throws IOException {
        try (Stream<Path> walk = Files.walk(MAIL_DIR)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private AuthSessionRepository authSessionRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private UnmatchablePasswordHashGenerator unmatchablePasswordHashGenerator;

    @Value("${app.seed.demo-password}")
    private String demoPassword;

    private final List<UUID> userIds = new ArrayList<>();
    private UUID adminId;
    private String adminToken;
    private String studentToken;

    @BeforeEach
    void setUp() {
        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
        adminToken = login("admin01", demoPassword);
        studentToken = login("sv001", demoPassword);
    }

    @AfterEach
    void tearDown() throws IOException {
        if (!userIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM credential_tokens WHERE user_id IN (:userIds)").param("userIds", userIds).update();
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:userIds)").param("userIds", userIds).update();
            jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (:userIds)").param("userIds", userIds).update();
            // audit_logs chỉ ghi thêm và tham chiếu người thao tác: tài khoản đã ghi audit phải giữ lại
            for (UUID userId : userIds) {
                jdbcClient.sql("""
                                DELETE FROM app_user u
                                 WHERE u.id = :userId
                                   AND NOT EXISTS (SELECT 1 FROM audit_logs a WHERE a.actor_id = u.id)
                                """)
                        .param("userId", userId)
                        .update();
            }
        }
        try (Stream<Path> files = Files.list(MAIL_DIR)) {
            for (Path path : files.toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    // ---------- đổi mật khẩu ----------

    @Test
    void changeOwnPasswordUpdatesHashClearsFlagAndRevokesEverySession() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String loginId = loginIdOf(userId);
        jdbcClient.sql("UPDATE app_user SET must_change_password = true WHERE id = :id").param("id", userId).update();
        String currentToken = login(loginId, OLD_PASSWORD);
        Instant before = Instant.now();

        changePassword(currentToken, OLD_PASSWORD, NEW_PASSWORD).andExpect(status().isNoContent());

        AppUser user = appUserRepository.findById(userId).orElseThrow();
        assertThat(user.isMustChangePassword()).isFalse();
        assertThat(user.getAuthVersion()).isEqualTo(1);
        assertThat(passwordEncoder.matches(NEW_PASSWORD, user.getPasswordHash())).isTrue();
        assertThat(authSessionRepository.findByUserIdAndRevokedAtIsNull(userId)).isEmpty();
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", bearer(currentToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        assertThatThrownBy(() -> login(loginId, OLD_PASSWORD)).isInstanceOf(ApiException.class);
        LoginResponse reLogin = authService.login(new LoginRequest(loginId, NEW_PASSWORD));
        assertThat(reLogin.user().mustChangePassword()).isFalse();
        assertThat(auditCount("PASSWORD_CHANGE", userId, "SUCCESS", before, Instant.now())).isEqualTo(1);
    }

    @Test
    void changeOwnPasswordRejectsWrongCurrentPasswordAndKeepsEverything() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String loginId = loginIdOf(userId);
        String token = login(loginId, OLD_PASSWORD);

        changePassword(token, "wrong-password-1", NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.currentPassword").exists());

        assertThat(appUserRepository.findById(userId).orElseThrow().getAuthVersion()).isZero();
        assertThat(authSessionRepository.findByUserIdAndRevokedAtIsNull(userId)).hasSize(1);
        login(loginId, OLD_PASSWORD);
    }

    @Test
    void changeOwnPasswordRequiresCurrentPasswordOnceTheAccountHasAPassword() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String token = login(loginIdOf(userId), OLD_PASSWORD);

        postJson("/api/v1/auth/change-password", Map.of("newPassword", NEW_PASSWORD), token)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.currentPassword").exists());
        assertThat(appUserRepository.findById(userId).orElseThrow().getAuthVersion()).isZero();
    }

    @Test
    void changeOwnPasswordNeedsNoCurrentPasswordForAnAccountAwaitingActivation() throws Exception {
        UUID userId = newUser("STUDENT", false);
        String loginId = loginIdOf(userId);
        // Tài khoản cấp từ import chưa có mật khẩu: phiên ở đây tương đương phiên Google của chính chủ tài khoản
        AppUser user = appUserRepository.findById(userId).orElseThrow();
        String token = authService.issueSessionForAuthenticatedUser(user, false, Instant.now()).response().accessToken();

        postJson("/api/v1/auth/change-password", Map.of("newPassword", NEW_PASSWORD), token)
                .andExpect(status().isNoContent());

        AppUser updated = appUserRepository.findById(userId).orElseThrow();
        assertThat(updated.isMustChangePassword()).isFalse();
        assertThat(updated.getAuthVersion()).isEqualTo(1);
        assertThat(authSessionRepository.findByUserIdAndRevokedAtIsNull(userId)).isEmpty();
        login(loginId, NEW_PASSWORD);
    }

    @Test
    void changeOwnPasswordRejectsPasswordsOutsideTheAllowedLength() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String token = login(loginIdOf(userId), OLD_PASSWORD);
        String tooShort = "A1".repeat(3) + "x";
        String tooLong = "A1".repeat(32) + "xyz";

        for (String invalid : List.of(tooShort, tooLong, "   ")) {
            changePassword(token, OLD_PASSWORD, invalid)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.details.fields.newPassword").exists());
        }
        assertThat(appUserRepository.findById(userId).orElseThrow().getAuthVersion()).isZero();
    }

    @Test
    void changeOwnPasswordRejectsReusingTheCurrentPassword() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String token = login(loginIdOf(userId), OLD_PASSWORD);

        changePassword(token, OLD_PASSWORD, OLD_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.reason").value("PASSWORD_UNCHANGED"));
        assertThat(appUserRepository.findById(userId).orElseThrow().getAuthVersion()).isZero();
    }

    // ---------- quên mật khẩu và đặt lại ----------

    @Test
    void forgotPasswordMailsAResetLinkThatSetsANewPassword() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String email = emailOf(userId);
        String oldHash = passwordHashOf(userId);
        String existingSession = login(loginIdOf(userId), OLD_PASSWORD);
        Instant before = Instant.now();

        forgotPassword(email.toUpperCase(Locale.ROOT))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.message").exists());

        String link = linkFromLatestMail(RESET_SUBJECT, email);
        assertThat(link).contains("purpose=PASSWORD_RESET");
        String token = tokenOf(link);
        Map<String, Object> stored = tokenRow(token);
        assertThat(stored.get("token_hash").toString()).hasSize(64).matches("[0-9a-f]{64}").isNotEqualTo(token);
        assertThat(stored.get("purpose")).isEqualTo("PASSWORD_RESET");
        assertThat(stored.get("used_at")).isNull();
        assertThat(instantOf(stored.get("expires_at")))
                .isBetween(before.plusSeconds(RESET_VALIDITY_SECONDS), Instant.now().plusSeconds(RESET_VALIDITY_SECONDS));

        redeem("/api/v1/auth/reset-password", token, NEW_PASSWORD).andExpect(status().isNoContent());

        assertThat(tokenRow(token).get("used_at")).isNotNull();
        AppUser user = appUserRepository.findById(userId).orElseThrow();
        assertThat(passwordEncoder.matches(NEW_PASSWORD, user.getPasswordHash())).isTrue();
        assertThat(user.getPasswordHash()).isNotEqualTo(oldHash);
        assertThat(user.getAuthVersion()).isEqualTo(1);
        assertThat(authSessionRepository.findByUserIdAndRevokedAtIsNull(userId)).isEmpty();
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", bearer(existingSession)))
                .andExpect(status().isUnauthorized());
        login(loginIdOf(userId), NEW_PASSWORD);
        assertThat(auditCount("PASSWORD_RESET", userId, "SUCCESS", before, Instant.now())).isEqualTo(1);
    }

    @Test
    void forgotPasswordAnswersTheSameWayForAnUnknownEmailAndSendsNothing() throws Exception {
        String unknown = "qe73-unknown-" + System.nanoTime() + "@st.qnu.edu.vn";

        String unknownBody = forgotPassword(unknown).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID userId = newUser("STUDENT", true);
        String knownBody = forgotPassword(emailOf(userId)).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String unknownMessage = JsonPath.parse(unknownBody).read("$.message");
        String knownMessage = JsonPath.parse(knownBody).read("$.message");
        assertThat(unknownMessage).isNotBlank().isEqualTo(knownMessage);
        assertThat(mailCount()).isEqualTo(1);
        assertThat(jdbcClient.sql("SELECT count(*) FROM credential_tokens t LEFT JOIN app_user u ON u.id = t.user_id WHERE u.id IS NULL")
                .query(Long.class).single()).isZero();
    }

    @Test
    void forgotPasswordIgnoresLockedAccounts() throws Exception {
        UUID userId = newUser("STUDENT", true);
        jdbcClient.sql("UPDATE app_user SET status = 'LOCKED' WHERE id = :id").param("id", userId).update();

        forgotPassword(emailOf(userId)).andExpect(status().isAccepted());

        assertThat(mailCount()).isZero();
        assertThat(tokenRowsOf(userId)).isEmpty();
    }

    @Test
    void forgotPasswordWithinTheCooldownDoesNotMailAgain() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String email = emailOf(userId);

        forgotPassword(email).andExpect(status().isAccepted());
        forgotPassword(email).andExpect(status().isAccepted());

        assertThat(mailCount()).isEqualTo(1);
        assertThat(tokenRowsOf(userId)).hasSize(1);
    }

    @Test
    void aNewerForgotRequestInvalidatesTheEarlierToken() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String email = emailOf(userId);
        forgotPassword(email).andExpect(status().isAccepted());
        String firstToken = tokenOf(linkFromLatestMail(RESET_SUBJECT, email));
        jdbcClient.sql("UPDATE credential_tokens SET created_at = created_at - interval '5 minutes' WHERE user_id = :id")
                .param("id", userId)
                .update();

        forgotPassword(email).andExpect(status().isAccepted());

        String secondToken = tokenOf(linkFromLatestMail(RESET_SUBJECT, email));
        assertThat(secondToken).isNotEqualTo(firstToken);
        redeem("/api/v1/auth/reset-password", firstToken, NEW_PASSWORD)
                .andExpect(status().isBadRequest());
        redeem("/api/v1/auth/reset-password", secondToken, NEW_PASSWORD)
                .andExpect(status().isNoContent());
    }

    @Test
    void resetPasswordRejectsReplayingAUsedToken() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String email = emailOf(userId);
        String token = adminIssuedLink(userId, "/reset-link", "PASSWORD_RESET");
        redeem("/api/v1/auth/reset-password", token, NEW_PASSWORD).andExpect(status().isNoContent());

        redeem("/api/v1/auth/reset-password", token, "Another-Passw0rd#")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(passwordEncoder.matches(NEW_PASSWORD, passwordHashOf(userId))).isTrue();
    }

    @Test
    void resetPasswordRejectsAnExpiredToken() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String token = adminIssuedLink(userId, "/reset-link", "PASSWORD_RESET");
        jdbcClient.sql("UPDATE credential_tokens SET expires_at = now() - interval '1 second' WHERE token_hash = :hash")
                .param("hash", sha256Hex(token))
                .update();
        Instant before = Instant.now();

        redeem("/api/v1/auth/reset-password", token, NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(passwordEncoder.matches(OLD_PASSWORD, passwordHashOf(userId))).isTrue();
        assertThat(auditCount("PASSWORD_RESET", userId, "REJECTED", before, Instant.now())).isEqualTo(1);
    }

    @Test
    void tokenRedemptionGivesTheSameAnswerForUnknownAndExpiredTokens() throws Exception {
        String unknown = "qe73-unknown-token-" + Long.toHexString(System.nanoTime());
        String unknownBody2 = redeem("/api/v1/auth/reset-password", unknown, NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        UUID userId = newUser("STUDENT", true);
        String expired = adminIssuedLink(userId, "/reset-link", "PASSWORD_RESET");
        jdbcClient.sql("UPDATE credential_tokens SET expires_at = now() - interval '1 second' WHERE token_hash = :hash")
                .param("hash", sha256Hex(expired))
                .update();
        String expiredBody = redeem("/api/v1/auth/reset-password", expired, NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String messageForUnknown = JsonPath.parse(unknownBody2).read("$.message");
        String messageForExpired = JsonPath.parse(expiredBody).read("$.message");
        assertThat(messageForUnknown).isNotBlank().isEqualTo(messageForExpired);
        assertThat(tokenRow(expired).get("used_at")).isNull();
    }

    @Test
    void activationAndResetTokensAreNotInterchangeable() throws Exception {
        UUID userId = newUser("STUDENT", false);
        String activationToken = adminIssuedLink(userId, "/activation-link", "ACTIVATION");

        redeem("/api/v1/auth/reset-password", activationToken, NEW_PASSWORD)
                .andExpect(status().isBadRequest());
        assertThat(tokenRow(activationToken).get("used_at")).isNull();

        redeem("/api/v1/auth/activate", activationToken, NEW_PASSWORD)
                .andExpect(status().isNoContent());
    }

    @Test
    void resetPasswordIsRejectedForAnAccountLockedAfterTheLinkWasIssued() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String token = adminIssuedLink(userId, "/reset-link", "PASSWORD_RESET");
        String hashBefore = passwordHashOf(userId);
        jdbcClient.sql("UPDATE app_user SET status = 'LOCKED' WHERE id = :id").param("id", userId).update();

        redeem("/api/v1/auth/reset-password", token, NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(passwordHashOf(userId)).isEqualTo(hashBefore);
        assertThat(tokenRow(token).get("used_at")).isNull();
    }

    @Test
    void resetPasswordRejectsAWeakPasswordWithoutConsumingTheToken() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String token = adminIssuedLink(userId, "/reset-link", "PASSWORD_RESET");

        redeem("/api/v1/auth/reset-password", token, "short")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.newPassword").exists());
        assertThat(tokenRow(token).get("used_at")).isNull();

        redeem("/api/v1/auth/reset-password", token, NEW_PASSWORD)
                .andExpect(status().isNoContent());
    }

    // ---------- admin phát link ----------

    @Test
    void adminIssuesAnActivationLinkThatIsMailedAndShownOnce() throws Exception {
        UUID userId = newUser("STUDENT", false);
        String email = emailOf(userId);
        Instant before = Instant.now();

        String body = adminLink(userId, "/activation-link", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId.toString()))
                .andExpect(jsonPath("$.purpose").value("ACTIVATION"))
                .andExpect(jsonPath("$.email").value(email))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String link = JsonPath.read(body, "$.link");
        assertThat(link).startsWith(CLIENT_BASE_URL + "/set-password?").contains("purpose=ACTIVATION");
        assertThat(Instant.parse(JsonPath.read(body, "$.expiresAt")))
                .isBetween(before.plusSeconds(ACTIVATION_VALIDITY_SECONDS),
                        Instant.now().plusSeconds(ACTIVATION_VALIDITY_SECONDS));
        String token = tokenOf(link);
        String mail = latestMail(ACTIVATION_SUBJECT, email);
        assertThat(mail).contains(link);
        assertThat(tokenRow(token).get("purpose")).isEqualTo("ACTIVATION");
        assertThat(auditCount("ACTIVATION_LINK_ISSUED", adminId, "SUCCESS", before, Instant.now())).isEqualTo(1);
        assertThat(jdbcClient.sql("SELECT count(*) FROM audit_logs WHERE details::text LIKE :needle")
                .param("needle", "%" + token + "%")
                .query(Long.class).single()).isZero();

        redeem("/api/v1/auth/activate", token, NEW_PASSWORD).andExpect(status().isNoContent());

        AppUser user = appUserRepository.findById(userId).orElseThrow();
        assertThat(user.isMustChangePassword()).isFalse();
        assertThat(passwordEncoder.matches(NEW_PASSWORD, user.getPasswordHash())).isTrue();
        login(loginIdOf(userId), NEW_PASSWORD);
        assertThat(auditCount("ACCOUNT_ACTIVATED", userId, "SUCCESS", before, Instant.now())).isEqualTo(1);
    }

    @Test
    void activationLinkIsRejectedWhenTheAccountAlreadyHasAPassword() throws Exception {
        UUID userId = newUser("STUDENT", true);
        Instant before = Instant.now();

        adminLink(userId, "/activation-link", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.reason").value("PASSWORD_ALREADY_SET"));

        assertThat(mailCount()).isZero();
        assertThat(tokenRowsOf(userId)).isEmpty();
        assertThat(auditCount("ACTIVATION_LINK_ISSUED", adminId, "REJECTED", before, Instant.now())).isEqualTo(1);
    }

    @Test
    void adminLinksAreRejectedForALockedAccount() throws Exception {
        UUID userId = newUser("STUDENT", false);
        jdbcClient.sql("UPDATE app_user SET status = 'LOCKED' WHERE id = :id").param("id", userId).update();

        adminLink(userId, "/activation-link", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.reason").value("USER_LOCKED"));
        adminLink(userId, "/reset-link", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.reason").value("USER_LOCKED"));

        assertThat(mailCount()).isZero();
        assertThat(tokenRowsOf(userId)).isEmpty();
    }

    @Test
    void adminResetLinkResetsThePasswordOfAnActiveAccount() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String email = emailOf(userId);
        Instant before = Instant.now();

        String body = adminLink(userId, "/reset-link", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value("PASSWORD_RESET"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String link = JsonPath.read(body, "$.link");
        assertThat(Instant.parse(JsonPath.read(body, "$.expiresAt")))
                .isBetween(before.plusSeconds(RESET_VALIDITY_SECONDS), Instant.now().plusSeconds(RESET_VALIDITY_SECONDS));
        assertThat(latestMail(RESET_SUBJECT, email)).contains(link);
        assertThat(auditCount("PASSWORD_RESET_LINK_ISSUED", adminId, "SUCCESS", before, Instant.now())).isEqualTo(1);

        redeem("/api/v1/auth/reset-password", tokenOf(link), NEW_PASSWORD).andExpect(status().isNoContent());

        login(loginIdOf(userId), NEW_PASSWORD);
    }

    @Test
    void issuingANewActivationLinkInvalidatesThePreviousOne() throws Exception {
        UUID userId = newUser("STUDENT", false);
        String firstToken = adminIssuedLink(userId, "/activation-link", "ACTIVATION");

        String secondToken = adminIssuedLink(userId, "/activation-link", "ACTIVATION");

        assertThat(secondToken).isNotEqualTo(firstToken);
        redeem("/api/v1/auth/activate", firstToken, NEW_PASSWORD).andExpect(status().isBadRequest());
        redeem("/api/v1/auth/activate", secondToken, NEW_PASSWORD).andExpect(status().isNoContent());
    }

    // ---------- đặt mật khẩu làm mất hiệu lực liên kết đã phát ----------

    @Test
    void settingTheFirstPasswordInvalidatesLinksIssuedEarlier() throws Exception {
        UUID userId = newUser("STUDENT", false);
        String loginId = loginIdOf(userId);
        String activationToken = adminIssuedLink(userId, "/activation-link", "ACTIVATION");
        String resetToken = adminIssuedLink(userId, "/reset-link", "PASSWORD_RESET");
        // Tài khoản chưa có mật khẩu nên đặt được mật khẩu đầu tiên từ phiên Google, không cần mật khẩu hiện tại
        AppUser user = appUserRepository.findById(userId).orElseThrow();
        String googleSession = authService.issueSessionForAuthenticatedUser(user, false, Instant.now())
                .response().accessToken();

        postJson("/api/v1/auth/change-password", Map.of("newPassword", NEW_PASSWORD), googleSession)
                .andExpect(status().isNoContent());

        redeem("/api/v1/auth/activate", activationToken, "Another-Passw0rd#").andExpect(status().isBadRequest());
        redeem("/api/v1/auth/reset-password", resetToken, "Another-Passw0rd#").andExpect(status().isBadRequest());
        login(loginId, NEW_PASSWORD);
        assertThat(tokenRowsOf(userId)).isEmpty();
    }

    @Test
    void changingThePasswordInvalidatesTheResetLinkIssuedEarlier() throws Exception {
        UUID userId = newUser("STUDENT", true);
        String loginId = loginIdOf(userId);
        String resetToken = adminIssuedLink(userId, "/reset-link", "PASSWORD_RESET");

        changePassword(login(loginId, OLD_PASSWORD), OLD_PASSWORD, NEW_PASSWORD).andExpect(status().isNoContent());

        redeem("/api/v1/auth/reset-password", resetToken, "Another-Passw0rd#").andExpect(status().isBadRequest());
        login(loginId, NEW_PASSWORD);
        assertThat(tokenRowsOf(userId)).isEmpty();
    }

    @Test
    void resettingThePasswordInvalidatesLinksIssuedEarlier() throws Exception {
        UUID userId = newUser("STUDENT", false);
        String activationToken = adminIssuedLink(userId, "/activation-link", "ACTIVATION");
        String resetToken = adminIssuedLink(userId, "/reset-link", "PASSWORD_RESET");

        redeem("/api/v1/auth/reset-password", resetToken, NEW_PASSWORD).andExpect(status().isNoContent());

        redeem("/api/v1/auth/activate", activationToken, "Another-Passw0rd#").andExpect(status().isBadRequest());
        login(loginIdOf(userId), NEW_PASSWORD);
        assertThat(tokenRowsOf(userId)).hasSize(1);
        assertThat(tokenRow(resetToken).get("used_at")).isNotNull();
    }

    @Test
    void activationLinkIsRejectedOnceTheAccountHasAPassword() throws Exception {
        UUID userId = newUser("STUDENT", false);
        String activationToken = adminIssuedLink(userId, "/activation-link", "ACTIVATION");
        // Mô phỏng mật khẩu được đặt bằng đường khác trong lúc liên kết còn hiệu lực
        jdbcClient.sql("UPDATE app_user SET password_hash = :hash, must_change_password = false WHERE id = :id")
                .param("hash", passwordEncoder.encode(OLD_PASSWORD))
                .param("id", userId)
                .update();
        Instant before = Instant.now();

        redeem("/api/v1/auth/activate", activationToken, NEW_PASSWORD).andExpect(status().isBadRequest());

        assertThat(tokenRow(activationToken).get("used_at")).isNull();
        assertThat(passwordEncoder.matches(OLD_PASSWORD, passwordHashOf(userId))).isTrue();
        assertThat(auditCount("ACCOUNT_ACTIVATED", userId, "REJECTED", before, Instant.now())).isEqualTo(1);
        assertThat(jdbcClient.sql("""
                        SELECT reason_code FROM audit_logs
                         WHERE action = 'ACCOUNT_ACTIVATED' AND actor_id = :id AND outcome = 'REJECTED'
                           AND occurred_at BETWEEN :from AND :to
                        """)
                .param("id", userId)
                .param("from", Timestamp.from(before))
                .param("to", Timestamp.from(Instant.now()))
                .query(String.class)
                .list()).containsExactly("PASSWORD_ALREADY_SET");
    }

    @Test
    void adminLinkEndpointsRejectNonAdminCallersAndUnknownUsers() throws Exception {
        UUID userId = newUser("STUDENT", false);
        UUID unknownId = UUID.randomUUID();

        adminLink(userId, "/activation-link", studentToken).andExpect(status().isForbidden());
        adminLink(userId, "/reset-link", studentToken).andExpect(status().isForbidden());
        adminLink(userId, "/activation-link", null).andExpect(status().isUnauthorized());
        adminLink(unknownId, "/reset-link", adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(mailCount()).isZero();
    }

    // ---------- helper ----------

    private UUID newUser(String role, boolean hasPassword) {
        String loginId = "qe73u" + Long.toString(System.nanoTime(), 36);
        UUID id = TestUsers.createUser(jdbcClient, loginId, role, null);
        jdbcClient.sql("""
                        UPDATE app_user
                           SET email = :email,
                               must_change_password = :mustChange,
                               password_hash = :hash
                         WHERE id = :id
                        """)
                .param("email", loginId + "@st.qnu.edu.vn")
                .param("mustChange", !hasPassword)
                .param("hash", hasPassword ? passwordEncoder.encode(OLD_PASSWORD) : unmatchablePasswordHashGenerator.generate())
                .param("id", id)
                .update();
        userIds.add(id);
        return id;
    }

    private String login(String loginId, String password) {
        return authService.login(new LoginRequest(loginId, password)).accessToken();
    }

    private ResultActions changePassword(String token, String currentPassword, String newPassword) throws Exception {
        return postJson("/api/v1/auth/change-password",
                Map.of("currentPassword", currentPassword, "newPassword", newPassword), token);
    }

    private ResultActions forgotPassword(String email) throws Exception {
        return postJson("/api/v1/auth/forgot-password", Map.of("email", email), null);
    }

    private ResultActions redeem(String path, String token, String newPassword) throws Exception {
        return postJson(path, Map.of("token", token, "newPassword", newPassword), null);
    }

    private ResultActions adminLink(UUID userId, String suffix, String token) throws Exception {
        return postJson("/api/v1/admin/users/" + userId + suffix, Map.of(), token);
    }

    private String adminIssuedLink(UUID userId, String suffix, String purpose) throws Exception {
        String body = adminLink(userId, suffix, adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value(purpose))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return tokenOf(JsonPath.read(body, "$.link"));
    }

    private ResultActions postJson(String path, Object body, String token) throws Exception {
        StringBuilder json = new StringBuilder("{");
        String separator = "";
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) body).entrySet()) {
            json.append(separator).append('"').append(entry.getKey()).append("\":\"").append(entry.getValue()).append('"');
            separator = ",";
        }
        json.append('}');
        MockHttpServletRequestBuilder request = post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.toString());
        if (token != null) {
            request = request.header("Authorization", bearer(token));
        }
        return mockMvc.perform(request);
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private String loginIdOf(UUID userId) {
        return appUserRepository.findById(userId).orElseThrow().getLoginId();
    }

    private String emailOf(UUID userId) {
        return appUserRepository.findById(userId).orElseThrow().getEmail();
    }

    private String passwordHashOf(UUID userId) {
        return appUserRepository.findById(userId).orElseThrow().getPasswordHash();
    }

    private Map<String, Object> tokenRow(String token) {
        List<Map<String, Object>> rows = jdbcClient.sql("""
                        SELECT user_id, token_hash, purpose, used_at, expires_at, created_at
                          FROM credential_tokens
                         WHERE token_hash = :hash
                        """)
                .param("hash", sha256Hex(token))
                .query()
                .listOfRows();
        assertThat(rows).as("credential token row for a freshly issued token").hasSize(1);
        return rows.getFirst();
    }

    private List<Map<String, Object>> tokenRowsOf(UUID userId) {
        return jdbcClient.sql("SELECT id, purpose, used_at FROM credential_tokens WHERE user_id = :id ORDER BY created_at")
                .param("id", userId)
                .query()
                .listOfRows();
    }

    private long auditCount(String action, UUID actorId, String outcome, Instant from, Instant to) {
        return jdbcClient.sql("""
                        SELECT count(*) FROM audit_logs
                         WHERE action = :action AND outcome = :outcome AND actor_id = :actorId
                           AND occurred_at BETWEEN :from AND :to
                        """)
                .param("action", action)
                .param("outcome", outcome)
                .param("actorId", actorId)
                .param("from", Timestamp.from(from))
                .param("to", Timestamp.from(to))
                .query(Long.class)
                .single();
    }

    private static Instant instantOf(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }
        if (value instanceof OffsetDateTime offsetDateTime) {
            return offsetDateTime.toInstant();
        }
        return (Instant) value;
    }

    private static String sha256Hex(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String tokenOf(String link) {
        String query = URI.create(link).getRawQuery();
        for (String pair : query.split("&")) {
            if (pair.startsWith("token=")) {
                return pair.substring("token=".length());
            }
        }
        throw new AssertionError("no token in link " + link);
    }

    private long mailCount() throws IOException {
        try (Stream<Path> files = Files.list(MAIL_DIR)) {
            return files.filter(path -> path.toString().endsWith(".eml")).count();
        }
    }

    private String latestMail(String subject, String recipient) throws IOException {
        Path latest;
        try (Stream<Path> files = Files.list(MAIL_DIR)) {
            latest = files.filter(path -> path.toString().endsWith(".eml")).max(Comparator.naturalOrder())
                    .orElseThrow(() -> new AssertionError("no email written to the dev outbox"));
        }
        String content = Files.readString(latest, StandardCharsets.UTF_8);
        assertThat(content).contains("To: " + recipient).contains("Subject: " + subject);
        return content;
    }

    private String linkFromLatestMail(String subject, String recipient) throws IOException {
        Matcher matcher = LINK_IN_MAIL.matcher(latestMail(subject, recipient));
        assertThat(matcher.find()).as("reset or activation link inside the mailed message").isTrue();
        return matcher.group();
    }
}
