package vn.edu.qnu.events.auth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final String DUMMY_HASH = "$2a$12$e8x1KqIkn.wQnU4Bqg4K9.z9vA9oK5iQ8g5k7mZ4x1p2q3r4s5t6u";
    private static final long DEFAULT_ACCESS_VALIDITY_SECONDS = 28800L;
    private static final long DEFAULT_REFRESH_VALIDITY_SECONDS = 604800L;
    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final long LOCKOUT_WINDOW_SECONDS = 900L;
    private static final long LOCKOUT_DURATION_SECONDS = 900L;
    private static final int MAX_ACTIVE_SESSIONS = 5;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    public record LoginOutcome(LoginResponse response, String rawRefreshToken) {}

    private record TxLoginResult(
            LoginOutcome outcome,
            ErrorCode errorCode,
            String errorMessage,
            UUID auditUserId,
            String auditRole,
            String auditAction,
            int failedAttempts
    ) {
        static TxLoginResult success(LoginOutcome outcome) {
            return new TxLoginResult(outcome, null, null, null, null, null, 0);
        }

        static TxLoginResult invalidCredentials(UUID userId, String role, boolean lockedByBruteForce, int failedAttempts) {
            return new TxLoginResult(
                    null,
                    ErrorCode.INVALID_CREDENTIALS,
                    null,
                    userId,
                    role,
                    lockedByBruteForce ? "USER_LOCKED_BRUTE_FORCE" : null,
                    failedAttempts
            );
        }

        static TxLoginResult denied(UUID userId, String role, String auditAction, String message) {
            return new TxLoginResult(null, ErrorCode.FORBIDDEN, message, userId, role, auditAction, 0);
        }
    }

    private record TxRefreshResult(
            LoginOutcome outcome,
            ErrorCode errorCode,
            boolean reuseDetected,
            UUID userId,
            UUID sessionId
    ) {
        static TxRefreshResult success(LoginOutcome outcome) {
            return new TxRefreshResult(outcome, null, false, null, null);
        }

        static TxRefreshResult error(ErrorCode code) {
            return new TxRefreshResult(null, code, false, null, null);
        }

        static TxRefreshResult reuseDetected(UUID userId, UUID sessionId) {
            return new TxRefreshResult(null, ErrorCode.SESSION_REVOKED, true, userId, sessionId);
        }
    }

    private final AppUserRepository appUserRepository;
    private final AuthSessionRepository authSessionRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final long accessTokenValiditySeconds;
    private final long refreshTokenValiditySeconds;

    @Autowired
    public AuthService(
            AppUserRepository appUserRepository,
            AuthSessionRepository authSessionRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AuditService auditService,
            PlatformTransactionManager transactionManager,
            Clock clock,
            @Value("${app.security.jwt-access-token-validity-seconds:28800}") long accessTokenValiditySeconds,
            @Value("${app.security.jwt-refresh-token-validity-seconds:604800}") long refreshTokenValiditySeconds
    ) {
        this.appUserRepository = appUserRepository;
        this.authSessionRepository = authSessionRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.accessTokenValiditySeconds = accessTokenValiditySeconds > 0
                ? accessTokenValiditySeconds
                : DEFAULT_ACCESS_VALIDITY_SECONDS;
        this.refreshTokenValiditySeconds = refreshTokenValiditySeconds > 0
                ? refreshTokenValiditySeconds
                : DEFAULT_REFRESH_VALIDITY_SECONDS;
    }

    public LoginResponse login(LoginRequest request) {
        return loginWithCookies(request).response();
    }

    public LoginOutcome loginWithCookies(LoginRequest request) {
        Optional<AppUser> initialOpt = appUserRepository.findByLoginId(request.loginId());
        if (initialOpt.isEmpty()) {
            passwordEncoder.matches(request.password(), DUMMY_HASH);
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }

        // A-AUTH-03: Luôn chạy BCrypt trước khi xét LOCKED / lockedUntil để tránh dò tài khoản theo thời gian phản hồi
        boolean passwordMatched = passwordEncoder.matches(request.password(), initialOpt.get().getPasswordHash());

        TxLoginResult txResult = transactionTemplate.execute(status -> {
            Optional<AppUser> lockedUserOpt = appUserRepository.findByLoginIdForUpdate(request.loginId());
            if (lockedUserOpt.isEmpty()) {
                return TxLoginResult.invalidCredentials(null, null, false, 0);
            }

            AppUser user = lockedUserOpt.get();
            Instant now = Instant.now(clock);

            if (!passwordMatched) {
                boolean windowExpired = user.getLastFailedAt() == null
                        || user.getLastFailedAt().isBefore(now.minusSeconds(LOCKOUT_WINDOW_SECONDS));
                boolean previousTempLockExpired = user.getLockedUntil() != null
                        && !user.getLockedUntil().isAfter(now);

                int attempts = (windowExpired || previousTempLockExpired)
                        ? 1
                        : user.getFailedLoginAttempts() + 1;

                user.setFailedLoginAttempts((short) Math.min(attempts, Short.MAX_VALUE));
                user.setLastFailedAt(now);

                boolean triggeredLockout = false;
                if (previousTempLockExpired) {
                    user.setLockedUntil(null);
                }
                if (attempts >= MAX_FAILED_ATTEMPTS && (user.getLockedUntil() == null || !user.getLockedUntil().isAfter(now))) {
                    user.setLockedUntil(now.plusSeconds(LOCKOUT_DURATION_SECONDS));
                    triggeredLockout = true;
                }
                appUserRepository.save(user);
                return TxLoginResult.invalidCredentials(user.getId(), primaryRole(user), triggeredLockout, attempts);
            }

            if (user.getStatus() == UserStatus.LOCKED) {
                return TxLoginResult.denied(user.getId(), primaryRole(user), "LOGIN_DENIED_LOCKED", "Tài khoản của bạn đã bị khóa.");
            }

            if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) {
                return TxLoginResult.denied(
                        user.getId(),
                        primaryRole(user),
                        "LOGIN_DENIED_BRUTE_FORCE",
                        "Tài khoản tạm thời bị khóa do đăng nhập sai quá nhiều lần. Vui lòng thử lại sau."
                );
            }

            if (user.getFailedLoginAttempts() != 0 || user.getLastFailedAt() != null || user.getLockedUntil() != null) {
                user.setFailedLoginAttempts((short) 0);
                user.setLastFailedAt(null);
                user.setLockedUntil(null);
                appUserRepository.save(user);
            }

            evictOldestSessionsIfNeeded(user.getId(), now);
            return TxLoginResult.success(issueSessionForAuthenticatedUser(user, request.isRememberMe(), now));
        });

        if (txResult == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        if (txResult.auditAction() != null && txResult.auditUserId() != null) {
            Map<String, Object> details = txResult.failedAttempts() > 0
                    ? Map.of("failedAttempts", txResult.failedAttempts())
                    : Map.of();
            auditService.record(
                    txResult.auditUserId(),
                    txResult.auditRole(),
                    txResult.auditAction(),
                    "USER",
                    txResult.auditUserId().toString(),
                    "DENIED",
                    txResult.errorCode().name(),
                    details
            );
        }

        if (txResult.errorCode() != null) {
            throw txResult.errorMessage() != null
                    ? new ApiException(txResult.errorCode(), txResult.errorMessage())
                    : new ApiException(txResult.errorCode());
        }

        return txResult.outcome();
    }

    public LoginOutcome refresh(String rawRefreshToken) {
        UUID sessionId = parseSessionIdFromRefreshToken(rawRefreshToken);
        if (sessionId == null) {
            throw new ApiException(ErrorCode.SESSION_EXPIRED);
        }

        TxRefreshResult txResult = transactionTemplate.execute(status -> {
            Optional<AuthSession> sessionOpt = authSessionRepository.findByIdForUpdate(sessionId);
            if (sessionOpt.isEmpty()) {
                return TxRefreshResult.error(ErrorCode.SESSION_EXPIRED);
            }

            AuthSession session = sessionOpt.get();
            Instant now = Instant.now(clock);

            if (session.getRevokedAt() != null || !session.isRememberMe() || session.getRefreshTokenHash() == null) {
                return TxRefreshResult.error(ErrorCode.SESSION_REVOKED);
            }

            String incomingHash = sha256Hex(rawRefreshToken);
            boolean hashMatches = MessageDigest.isEqual(
                    incomingHash.getBytes(StandardCharsets.UTF_8),
                    session.getRefreshTokenHash().getBytes(StandardCharsets.UTF_8)
            );
            if (!hashMatches) {
                session.setRevokedAt(now);
                session.setRefreshTokenHash(null);
                authSessionRepository.save(session);
                return TxRefreshResult.reuseDetected(session.getUserId(), session.getId());
            }

            if (session.getExpiresAt().isBefore(now)) {
                return TxRefreshResult.error(ErrorCode.SESSION_EXPIRED);
            }

            Optional<AppUser> userOpt = appUserRepository.findById(session.getUserId());
            if (userOpt.isEmpty() || userOpt.get().getStatus() != UserStatus.ACTIVE) {
                session.setRevokedAt(now);
                session.setRefreshTokenHash(null);
                authSessionRepository.save(session);
                return TxRefreshResult.error(ErrorCode.SESSION_REVOKED);
            }

            AppUser user = userOpt.get();
            String rotatedRawRefreshToken = generateRefreshToken(session.getId());
            session.setRefreshTokenHash(sha256Hex(rotatedRawRefreshToken));
            authSessionRepository.save(session);

            Instant accessExpiresAt = now.plusSeconds(accessTokenValiditySeconds);
            String accessToken = jwtService.createToken(
                    user.getId(),
                    session.getId(),
                    user.getRoles().stream().toList(),
                    user.getClassId(),
                    accessExpiresAt,
                    user.getAuthVersion()
            );

            return TxRefreshResult.success(new LoginOutcome(
                    new LoginResponse(accessToken, accessExpiresAt, UserInfo.from(user)),
                    rotatedRawRefreshToken
            ));
        });

        if (txResult == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        if (txResult.reuseDetected() && txResult.userId() != null) {
            auditService.record(
                    txResult.userId(),
                    "AUTHENTICATED",
                    "TOKEN_REFRESH_REUSE_DETECTED",
                    "SESSION",
                    txResult.sessionId().toString(),
                    "DENIED",
                    ErrorCode.SESSION_REVOKED.name(),
                    Map.of()
            );
        }

        if (txResult.errorCode() != null) {
            throw new ApiException(txResult.errorCode());
        }

        return txResult.outcome();
    }

    public void logout() {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (currentUser.sessionId() != null) {
            transactionTemplate.executeWithoutResult(status ->
                    authSessionRepository.findByIdForUpdate(currentUser.sessionId())
                            .ifPresent(session -> {
                                session.setRevokedAt(Instant.now(clock));
                                session.setRefreshTokenHash(null);
                                authSessionRepository.save(session);
                            })
            );
        }
    }

    public void logoutAll() {
        CurrentUser currentUser = CurrentUserProvider.require();
        transactionTemplate.executeWithoutResult(status -> {
            Instant now = Instant.now(clock);
            appUserRepository.findByIdForUpdate(currentUser.userId()).ifPresent(user -> {
                user.setAuthVersion(user.getAuthVersion() + 1);
                appUserRepository.save(user);
            });
            List<AuthSession> activeSessions = authSessionRepository.findByUserIdAndRevokedAtIsNull(currentUser.userId());
            for (AuthSession session : activeSessions) {
                session.setRevokedAt(now);
                session.setRefreshTokenHash(null);
                authSessionRepository.save(session);
            }
        });

        String actorRole = (currentUser.roles() != null && !currentUser.roles().isEmpty())
                ? currentUser.roles().get(0)
                : "AUTHENTICATED";
        auditService.record(
                currentUser.userId(),
                actorRole,
                "LOGOUT_ALL",
                "USER",
                currentUser.userId().toString(),
                "SUCCESS",
                null,
                Map.of()
        );
    }

    @Transactional(readOnly = true)
    public UserInfo getMe() {
        CurrentUser currentUser = CurrentUserProvider.require();
        AppUser user = appUserRepository.findById(currentUser.userId())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
        return UserInfo.from(user);
    }

    LoginOutcome issueSessionForAuthenticatedUser(AppUser user, boolean rememberMe, Instant now) {
        evictOldestSessionsIfNeeded(user.getId(), now);

        UUID sessionId = UUID.randomUUID();
        Instant accessExpiresAt = now.plusSeconds(accessTokenValiditySeconds);
        Instant sessionExpiresAt = rememberMe ? now.plusSeconds(refreshTokenValiditySeconds) : accessExpiresAt;

        AuthSession session = new AuthSession(sessionId, user.getId(), now, sessionExpiresAt);
        session.setRememberMe(rememberMe);
        String rawRefreshToken = null;
        if (rememberMe) {
            rawRefreshToken = generateRefreshToken(sessionId);
            session.setRefreshTokenHash(sha256Hex(rawRefreshToken));
        }
        authSessionRepository.save(session);

        String token = jwtService.createToken(
                user.getId(),
                session.getId(),
                user.getRoles().stream().toList(),
                user.getClassId(),
                accessExpiresAt,
                user.getAuthVersion()
        );

        return new LoginOutcome(new LoginResponse(token, accessExpiresAt, UserInfo.from(user)), rawRefreshToken);
    }

    private void evictOldestSessionsIfNeeded(UUID userId, Instant now) {
        List<AuthSession> active = authSessionRepository
                .findByUserIdAndRevokedAtIsNullAndExpiresAtAfterOrderByIssuedAtAsc(userId, now);
        int toEvict = active.size() - MAX_ACTIVE_SESSIONS + 1;
        for (int i = 0; i < toEvict; i++) {
            AuthSession oldest = active.get(i);
            oldest.setRevokedAt(now);
            oldest.setRefreshTokenHash(null);
            authSessionRepository.save(oldest);
        }
    }

    private static String primaryRole(AppUser user) {
        return user.getRoles().stream().sorted().findFirst().orElse("USER");
    }

    private static UUID parseSessionIdFromRefreshToken(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return null;
        }
        int dotIndex = rawRefreshToken.indexOf('.');
        if (dotIndex <= 0 || dotIndex >= rawRefreshToken.length() - 1) {
            return null;
        }
        try {
            return UUID.fromString(rawRefreshToken.substring(0, dotIndex));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String generateRefreshToken(UUID sessionId) {
        byte[] randomBytes = new byte[32];
        SECURE_RANDOM.nextBytes(randomBytes);
        return sessionId + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }
}
