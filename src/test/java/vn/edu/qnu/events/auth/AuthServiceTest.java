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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private static final String TEST_SECRET = "test-jwt-secret-key-must-be-at-least-32-bytes-long!";

    private AppUserRepository userRepository;
    private AuthSessionRepository sessionRepository;
    private PasswordEncoder passwordEncoder;
    private AuditService auditService;
    private JwtService jwtService;
    private MutableClock clock;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userRepository = mock(AppUserRepository.class);
        sessionRepository = mock(AuthSessionRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        auditService = mock(AuditService.class);
        clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        jwtService = new JwtService(TEST_SECRET, clock);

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

        authService = new AuthService(
                userRepository,
                sessionRepository,
                passwordEncoder,
                jwtService,
                auditService,
                txManager,
                clock,
                28800L,
                604800L
        );

        when(sessionRepository.findByUserIdAndRevokedAtIsNullAndExpiresAtAfterOrderByIssuedAtAsc(any(), any()))
                .thenReturn(List.of());
        when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private void stubUserLookup(AppUser user) {
        when(userRepository.findByLoginId(user.getLoginId())).thenReturn(Optional.of(user));
        when(userRepository.findByLoginIdForUpdate(user.getLoginId())).thenReturn(Optional.of(user));
    }

    @Test
    @DisplayName("login và refresh không được gắn @Transactional để tránh giữ row lock trong khi gọi audit REQUIRES_NEW")
    void loginAndRefreshAreNotAnnotatedTransactional() throws NoSuchMethodException {
        assertThat(AuthService.class.getMethod("login", LoginRequest.class).isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(AuthService.class.getMethod("loginWithCookies", LoginRequest.class).isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(AuthService.class.getMethod("refresh", String.class).isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    @DisplayName("A-AUTH-03: User LOCKED gửi sai mật khẩu vẫn chạy BCrypt và trả 401 INVALID_CREDENTIALS (chống user enumeration)")
    void lockedUserWithWrongPasswordRunsBcryptAndReturnsInvalidCredentials() {
        AppUser locked = new AppUser(UUID.randomUUID(), "locked01", "$2a$12$realhash", "Locked", null, null, Set.of("STUDENT"));
        locked.setStatus(UserStatus.LOCKED);
        stubUserLookup(locked);
        when(passwordEncoder.matches("WrongPass", "$2a$12$realhash")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest("locked01", "WrongPass")))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CREDENTIALS);

        verify(passwordEncoder).matches("WrongPass", "$2a$12$realhash");
        verify(sessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("A-AUTH-03: User LOCKED gửi đúng mật khẩu bị từ chối với 403 FORBIDDEN sau khi BCrypt khớp")
    void lockedUserWithCorrectPasswordReturnsForbidden() {
        AppUser locked = new AppUser(UUID.randomUUID(), "locked01", "$2a$12$realhash", "Locked", null, null, Set.of("STUDENT"));
        locked.setStatus(UserStatus.LOCKED);
        stubUserLookup(locked);
        when(passwordEncoder.matches("Demo@12345", "$2a$12$realhash")).thenReturn(true);

        assertThatThrownBy(() -> authService.login(new LoginRequest("locked01", "Demo@12345")))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(passwordEncoder).matches("Demo@12345", "$2a$12$realhash");
        verify(sessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("A-AUTH-06: Sai mật khẩu 5 lần liên tiếp khóa tài khoản 15 phút; hết 15 phút đăng nhập đúng thành công và reset bộ đếm")
    void fiveFailedLoginsLockForFifteenMinutesThenRecover() {
        AppUser user = new AppUser(UUID.randomUUID(), "sv001", "$2a$12$realhash", "SV 1", "4901", null, Set.of("STUDENT"));
        stubUserLookup(user);
        when(passwordEncoder.matches("WrongPass", "$2a$12$realhash")).thenReturn(false);
        when(passwordEncoder.matches("Demo@12345", "$2a$12$realhash")).thenReturn(true);

        for (int i = 1; i <= 4; i++) {
            assertThatThrownBy(() -> authService.login(new LoginRequest("sv001", "WrongPass")))
                    .isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_CREDENTIALS);
            assertThat(user.getFailedLoginAttempts()).isEqualTo((short) i);
            assertThat(user.getLockedUntil()).isNull();
        }

        // Lần sai thứ 5 -> lockedUntil = now + 15 phút
        assertThatThrownBy(() -> authService.login(new LoginRequest("sv001", "WrongPass")))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CREDENTIALS);
        assertThat(user.getFailedLoginAttempts()).isEqualTo((short) 5);
        assertThat(user.getLockedUntil()).isEqualTo(clock.instant().plusSeconds(900));
        verify(auditService).record(
                eq(user.getId()),
                eq("STUDENT"),
                eq("USER_LOCKED_BRUTE_FORCE"),
                eq("USER"),
                eq(user.getId().toString()),
                eq("DENIED"),
                eq("INVALID_CREDENTIALS"),
                any()
        );

        // Trong thời gian khóa, nhập đúng mật khẩu vẫn bị từ chối 403
        clock.advanceSeconds(300);
        assertThatThrownBy(() -> authService.login(new LoginRequest("sv001", "Demo@12345")))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        // Sau 15 phút (tổng +901s), nhập đúng mật khẩu thành công và reset counters
        clock.advanceSeconds(601);
        LoginResponse response = authService.login(new LoginRequest("sv001", "Demo@12345"));
        assertThat(response.accessToken()).isNotBlank();
        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLastFailedAt()).isNull();
        assertThat(user.getLockedUntil()).isNull();
    }

    @Test
    @DisplayName("D-3: Giới hạn tối đa 5 phiên active / user, phiên thứ 6 thu hồi FIFO phiên cũ nhất")
    void sixthLoginEvictsOldestActiveSession() {
        AppUser user = new AppUser(UUID.randomUUID(), "sv001", "$2a$12$realhash", "SV 1", "4901", null, Set.of("STUDENT"));
        stubUserLookup(user);
        when(passwordEncoder.matches("Demo@12345", "$2a$12$realhash")).thenReturn(true);

        List<AuthSession> existing = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            existing.add(new AuthSession(
                    UUID.randomUUID(),
                    user.getId(),
                    clock.instant().minusSeconds(600 - i * 60L),
                    clock.instant().plusSeconds(3600)
            ));
        }
        existing.sort(Comparator.comparing(AuthSession::getIssuedAt));
        when(sessionRepository.findByUserIdAndRevokedAtIsNullAndExpiresAtAfterOrderByIssuedAtAsc(eq(user.getId()), any()))
                .thenReturn(existing);

        authService.login(new LoginRequest("sv001", "Demo@12345"));

        assertThat(existing.get(0).getRevokedAt()).isEqualTo(clock.instant());
        assertThat(existing.get(1).getRevokedAt()).isNull();
    }

    @Test
    @DisplayName("rememberMe=true tạo refresh token hash SHA-256 và xoay vòng token khi refresh")
    void rememberMeIssuesAndRotatesRefreshToken() throws Exception {
        AppUser user = new AppUser(UUID.randomUUID(), "sv001", "$2a$12$realhash", "SV 1", "4901", null, Set.of("STUDENT"));
        stubUserLookup(user);
        when(passwordEncoder.matches("Demo@12345", "$2a$12$realhash")).thenReturn(true);

        List<AuthSession> savedSessions = new ArrayList<>();
        when(sessionRepository.save(any())).thenAnswer(inv -> {
            AuthSession s = inv.getArgument(0);
            savedSessions.add(s);
            return s;
        });

        AuthService.LoginOutcome loginOutcome = authService.loginWithCookies(new LoginRequest("sv001", "Demo@12345", true));
        assertThat(loginOutcome.rawRefreshToken()).isNotBlank();
        AuthSession created = savedSessions.get(0);
        assertThat(created.isRememberMe()).isTrue();
        assertThat(created.getRefreshTokenHash()).isEqualTo(sha256Hex(loginOutcome.rawRefreshToken()));
        assertThat(created.getExpiresAt()).isEqualTo(clock.instant().plusSeconds(604800L));

        when(sessionRepository.findByIdForUpdate(created.getId()))
                .thenReturn(Optional.of(created));
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));

        AuthService.LoginOutcome refreshed = authService.refresh(loginOutcome.rawRefreshToken());
        assertThat(refreshed.rawRefreshToken()).isNotBlank();
        assertThat(refreshed.rawRefreshToken()).isNotEqualTo(loginOutcome.rawRefreshToken());
        assertThat(created.getRefreshTokenHash()).isEqualTo(sha256Hex(refreshed.rawRefreshToken()));

        // Reuse token cũ -> thu hồi session + ném SESSION_REVOKED
        assertThatThrownBy(() -> authService.refresh(loginOutcome.rawRefreshToken()))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.SESSION_REVOKED);
        assertThat(created.getRevokedAt()).isEqualTo(clock.instant());
    }

    private static String sha256Hex(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
