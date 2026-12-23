package vn.edu.qnu.events.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GoogleAuthServiceTest {

    private static final String TEST_SECRET = "test-jwt-secret-key-must-be-at-least-32-bytes-long!";
    private static final Instant NOW = Instant.parse("2026-12-14T05:00:00Z");

    private GoogleIdTokenVerifier verifier;
    private GoogleDomainPolicy domainPolicy;
    private AppUserRepository userRepository;
    private AuthSessionRepository sessionRepository;
    private AuditService auditService;
    private GoogleAuthService googleAuthService;

    @BeforeEach
    void setUp() {
        verifier = mock(GoogleIdTokenVerifier.class);
        domainPolicy = new GoogleDomainPolicy("st.qnu.edu.vn,qnu.edu.vn");
        userRepository = mock(AppUserRepository.class);
        sessionRepository = mock(AuthSessionRepository.class);
        auditService = mock(AuditService.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        JwtService jwtService = new JwtService(TEST_SECRET, clock);

        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }
            @Override
            public void commit(TransactionStatus status) {}
            @Override
            public void rollback(TransactionStatus status) {}
        };

        AuthService authService = new AuthService(
                userRepository, sessionRepository, passwordEncoder, jwtService, auditService, txManager, clock, 28800L, 604800L);
        googleAuthService = new GoogleAuthService(
                verifier, domainPolicy, userRepository, authService, auditService, txManager, clock);

        when(sessionRepository.findByUserIdAndRevokedAtIsNullAndExpiresAtAfterOrderByIssuedAtAsc(any(), any()))
                .thenReturn(List.of());
        when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("loginWithGoogle không gắn @Transactional để giải phóng DB lock trước khi ghi audit REQUIRES_NEW (ARCH-A06)")
    void loginWithGoogleIsNotAnnotatedTransactional() throws NoSuchMethodException {
        assertThat(GoogleAuthService.class.getMethod("loginWithGoogle", GoogleLoginRequest.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    @DisplayName("Lần đầu đăng nhập bằng email QNU liên kết nguyên tử google_sub và phát hành phiên hợp lệ")
    void firstTimeGoogleLoginBindsGoogleSubAtomically() {
        AppUser user = new AppUser(UUID.randomUUID(), "sv001", "$2a$12$hash", "SV 1", "4901", UUID.randomUUID(), Set.of("STUDENT"));
        user.setEmail("sv001@st.qnu.edu.vn");

        when(verifier.verify("valid-id-token"))
                .thenReturn(new GoogleUserClaims("sub-001", "SV001@ST.QNU.EDU.VN", true, "st.qnu.edu.vn"));
        when(userRepository.findByGoogleSubForUpdate("sub-001")).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCaseForUpdate("sv001@st.qnu.edu.vn")).thenReturn(Optional.of(user));
        when(userRepository.bindGoogleSubIfUnbound(user.getId(), "sub-001", NOW)).thenReturn(1);

        AuthService.LoginOutcome outcome = googleAuthService.loginWithGoogle(new GoogleLoginRequest("valid-id-token", true));

        assertThat(outcome.response().accessToken()).isNotBlank();
        assertThat(outcome.rawRefreshToken()).isNotBlank();
        verify(userRepository).bindGoogleSubIfUnbound(user.getId(), "sub-001", NOW);
        verify(auditService).record(
                eq(user.getId()), eq("STUDENT"), eq("AUTH_GOOGLE_SUCCESS"), eq("USER"),
                eq(user.getId().toString()), eq("SUCCESS"), isNull(),
                argThat(details -> Boolean.TRUE.equals(details.get("googleSubBound")) && Boolean.TRUE.equals(details.get("rememberMe")))
        );
    }

    @Test
    @DisplayName("A-AUTH-06: Khóa brute-force mật khẩu cục bộ (lockedUntil) không chặn Google OAuth")
    void localBruteForceLockDoesNotBlockGoogleLogin() {
        AppUser user = new AppUser(UUID.randomUUID(), "sv001", "$2a$12$hash", "SV 1", "4901", null, Set.of("STUDENT"));
        user.setEmail("sv001@st.qnu.edu.vn");
        user.setGoogleSub("sub-001");
        user.setLockedUntil(NOW.plusSeconds(600));

        when(verifier.verify("valid-id-token"))
                .thenReturn(new GoogleUserClaims("sub-001", "sv001@st.qnu.edu.vn", true, "st.qnu.edu.vn"));
        when(userRepository.findByGoogleSubForUpdate("sub-001")).thenReturn(Optional.of(user));
        when(userRepository.findByEmailIgnoreCaseForUpdate("sv001@st.qnu.edu.vn")).thenReturn(Optional.of(user));

        AuthService.LoginOutcome outcome = googleAuthService.loginWithGoogle(new GoogleLoginRequest("valid-id-token", false));
        assertThat(outcome.response().accessToken()).isNotBlank();
    }

    @Test
    @DisplayName("Subdomain giả mạo bị chặn OAUTH_DOMAIN_NOT_ALLOWED và không chạm DB app_user")
    void spoofedSubdomainBlockedBeforeDatabaseLookup() {
        when(verifier.verify("spoof-token"))
                .thenReturn(new GoogleUserClaims("sub-evil", "sv@evil.st.qnu.edu.vn", true, null));

        assertThatThrownBy(() -> googleAuthService.loginWithGoogle(new GoogleLoginRequest("spoof-token")))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.OAUTH_DOMAIN_NOT_ALLOWED);

        verify(userRepository, never()).findByGoogleSubForUpdate(any());
        verify(userRepository, never()).findByEmailIgnoreCaseForUpdate(any());
        verify(auditService).record(
                isNull(), eq("ANONYMOUS"), eq("AUTH_GOOGLE_REJECTED"), eq("USER"), eq("google"),
                eq("DENIED"), eq("OAUTH_DOMAIN_NOT_ALLOWED"), argThat(m -> "evil.st.qnu.edu.vn".equals(m.get("domain")))
        );
    }

    @Test
    @DisplayName("Tài khoản QNU chưa được cấp phát trả 403 OAUTH_ACCOUNT_NOT_PROVISIONED và không tự tạo user")
    void unprovisionedQnuEmailRejectedWithoutAutoCreate() {
        when(verifier.verify("unprovisioned-token"))
                .thenReturn(new GoogleUserClaims("sub-new", "newsv@st.qnu.edu.vn", true, "st.qnu.edu.vn"));
        when(userRepository.findByGoogleSubForUpdate("sub-new")).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCaseForUpdate("newsv@st.qnu.edu.vn")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> googleAuthService.loginWithGoogle(new GoogleLoginRequest("unprovisioned-token")))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.OAUTH_ACCOUNT_NOT_PROVISIONED);

        verify(userRepository, never()).save(any());
        verify(userRepository, never()).bindGoogleSubIfUnbound(any(), any(), any());
    }

    @Test
    @DisplayName("Xung đột google_sub trả 403 OAUTH_IDENTITY_MISMATCH")
    void identityMismatchRejected() {
        AppUser user = new AppUser(UUID.randomUUID(), "sv001", "$2a$12$hash", "SV 1", "4901", null, Set.of("STUDENT"));
        user.setEmail("sv001@st.qnu.edu.vn");
        user.setGoogleSub("sub-original");

        when(verifier.verify("mismatch-token"))
                .thenReturn(new GoogleUserClaims("sub-attacker", "sv001@st.qnu.edu.vn", true, "st.qnu.edu.vn"));
        when(userRepository.findByGoogleSubForUpdate("sub-attacker")).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCaseForUpdate("sv001@st.qnu.edu.vn")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> googleAuthService.loginWithGoogle(new GoogleLoginRequest("mismatch-token")))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.OAUTH_IDENTITY_MISMATCH);
    }

    @Test
    @DisplayName("Tài khoản LOCKED bị từ chối 403 FORBIDDEN và không bind google_sub")
    void lockedAccountRejectedWithoutBindingGoogleSub() {
        AppUser locked = new AppUser(UUID.randomUUID(), "sv001", "$2a$12$hash", "SV 1", "4901", null, Set.of("STUDENT"));
        locked.setEmail("sv001@st.qnu.edu.vn");
        locked.setStatus(UserStatus.LOCKED);

        when(verifier.verify("valid-token"))
                .thenReturn(new GoogleUserClaims("sub-001", "sv001@st.qnu.edu.vn", true, "st.qnu.edu.vn"));
        when(userRepository.findByGoogleSubForUpdate("sub-001")).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCaseForUpdate("sv001@st.qnu.edu.vn")).thenReturn(Optional.of(locked));

        assertThatThrownBy(() -> googleAuthService.loginWithGoogle(new GoogleLoginRequest("valid-token")))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(userRepository, never()).bindGoogleSubIfUnbound(any(), any(), any());
    }
}
