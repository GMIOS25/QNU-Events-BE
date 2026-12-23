package vn.edu.qnu.events.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.mail.EmailMessage;
import vn.edu.qnu.events.mail.EmailSender;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Đổi mật khẩu, đặt lại mật khẩu và kích hoạt tài khoản bằng token một lần của {@code credential_tokens}.
 * Token gốc chỉ tồn tại trong liên kết gửi cho chủ tài khoản (và trong phản hồi cho admin lúc phát); DB chỉ lưu hash SHA-256.
 */
@Service
public class PasswordService {

    private static final Logger log = LoggerFactory.getLogger(PasswordService.class);

    private static final String ACTION_PASSWORD_CHANGE = "PASSWORD_CHANGE";
    private static final String ACTION_PASSWORD_RESET = "PASSWORD_RESET";
    private static final String ACTION_ACCOUNT_ACTIVATED = "ACCOUNT_ACTIVATED";

    private static final long DEFAULT_ACTIVATION_TOKEN_VALIDITY_SECONDS = 72 * 3600L;
    private static final long DEFAULT_PASSWORD_RESET_TOKEN_VALIDITY_SECONDS = 30 * 60L;
    private static final long FORGOT_PASSWORD_COOLDOWN_SECONDS = 60L;
    private static final String TARGET_TYPE = "USER";
    private static final String INVALID_LINK_MESSAGE = "Liên kết không hợp lệ hoặc đã hết hạn.";
    private static final String REASON_CURRENT_PASSWORD_MISMATCH = "CURRENT_PASSWORD_MISMATCH";
    private static final String REASON_PASSWORD_UNCHANGED = "PASSWORD_UNCHANGED";
    private static final String REASON_PASSWORD_ALREADY_SET = "PASSWORD_ALREADY_SET";
    private static final String REASON_USER_LOCKED = "USER_LOCKED";
    private static final String REASON_TOKEN_INVALID = "TOKEN_INVALID";
    private static final String REASON_TOKEN_USED = "TOKEN_USED";
    private static final String REASON_TOKEN_EXPIRED = "TOKEN_EXPIRED";
    private static final String PASSWORD_RESET_SUBJECT = "QNU-Events: Đặt lại mật khẩu";
    private static final String ACTIVATION_SUBJECT = "QNU-Events: Kích hoạt tài khoản";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    public record IssuedCredential(UUID userId, CredentialPurpose purpose, String link, Instant expiresAt, String email) {}

    /** `rejection` khác null nghĩa là không đổi gì; `actorRole` dùng để ghi audit sau khi giao dịch kết thúc. */
    private record Attempt(String actorRole, String rejection, Map<String, Object> details) {

        static Attempt rejected(String actorRole, String rejection) {
            return new Attempt(actorRole, rejection, Map.of());
        }
    }

    private final AppUserRepository appUserRepository;
    private final AuthSessionRepository authSessionRepository;
    private final CredentialTokenRepository credentialTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailSender emailSender;
    private final ForgotPasswordRateLimiter rateLimiter;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final String clientBaseUrl;
    private final long activationTokenValiditySeconds;
    private final long passwordResetTokenValiditySeconds;

    public PasswordService(
            AppUserRepository appUserRepository,
            AuthSessionRepository authSessionRepository,
            CredentialTokenRepository credentialTokenRepository,
            PasswordEncoder passwordEncoder,
            EmailSender emailSender,
            ForgotPasswordRateLimiter rateLimiter,
            AuditService auditService,
            PlatformTransactionManager transactionManager,
            Clock clock,
            @Value("${app.auth.client-base-url}") String clientBaseUrl,
            @Value("${app.auth.activation-token-validity-seconds:259200}") long activationTokenValiditySeconds,
            @Value("${app.auth.password-reset-token-validity-seconds:1800}") long passwordResetTokenValiditySeconds
    ) {
        this.appUserRepository = appUserRepository;
        this.authSessionRepository = authSessionRepository;
        this.credentialTokenRepository = credentialTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailSender = emailSender;
        this.rateLimiter = rateLimiter;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.clientBaseUrl = clientBaseUrl;
        this.activationTokenValiditySeconds = activationTokenValiditySeconds > 0
                ? activationTokenValiditySeconds
                : DEFAULT_ACTIVATION_TOKEN_VALIDITY_SECONDS;
        this.passwordResetTokenValiditySeconds = passwordResetTokenValiditySeconds > 0
                ? passwordResetTokenValiditySeconds
                : DEFAULT_PASSWORD_RESET_TOKEN_VALIDITY_SECONDS;
    }

    // DB chạy trong TransactionTemplate để giải phóng kết nối trước khi auditService.record (REQUIRES_NEW) mở giao dịch riêng.
    public void changeOwnPassword(PasswordChangeRequest request) {
        CurrentUser currentUser = CurrentUserProvider.require();
        UUID userId = currentUser.userId();
        Attempt attempt = transactionTemplate.execute(status -> {
            AppUser user = lockUser(userId);
            boolean firstPassword = user.isMustChangePassword();
            String actorRole = primaryRole(user);
            if (!firstPassword) {
                String currentPassword = request.currentPassword();
                if (currentPassword == null || currentPassword.isBlank()
                        || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
                    return Attempt.rejected(actorRole, REASON_CURRENT_PASSWORD_MISMATCH);
                }
                if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
                    return Attempt.rejected(actorRole, REASON_PASSWORD_UNCHANGED);
                }
            }
            setPassword(user, request.newPassword(), Instant.now(clock));
            return new Attempt(actorRole, null, Map.of("firstPassword", firstPassword));
        });

        if (attempt.rejection() == null) {
            audit(userId, attempt.actorRole(), ACTION_PASSWORD_CHANGE, "SUCCESS", null, attempt.details());
            return;
        }
        audit(userId, attempt.actorRole(), ACTION_PASSWORD_CHANGE, "REJECTED", attempt.rejection(), Map.of());
        throw switch (attempt.rejection()) {
            case REASON_PASSWORD_UNCHANGED -> new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Mật khẩu mới phải khác mật khẩu hiện tại.", Map.of("reason", REASON_PASSWORD_UNCHANGED));
            default -> fieldError("currentPassword", "Mật khẩu hiện tại không chính xác.");
        };
    }

    // Luôn trả về như đã gửi thư: không tiết lộ email có tồn tại, tài khoản có bị khóa hay yêu cầu có bị chặn (A-AUTH-06).
    public void forgotPassword(String email, String clientAddress) {
        if (!rateLimiter.tryAcquire(clientAddress, Instant.now(clock))) {
            log.warn("Forgot-password request skipped: per-client limit reached");
            return;
        }
        IssuedCredential issued = transactionTemplate.execute(status -> {
            Optional<AppUser> userOpt = appUserRepository.findByEmailIgnoreCaseForUpdate(email.strip());
            if (userOpt.isEmpty() || userOpt.get().getStatus() != UserStatus.ACTIVE) {
                return null;
            }
            AppUser user = userOpt.get();
            Instant now = Instant.now(clock);
            boolean cooledDown = !credentialTokenRepository.existsByUserIdAndPurposeAndCreatedAtAfter(
                    user.getId(), CredentialPurpose.PASSWORD_RESET, now.minusSeconds(FORGOT_PASSWORD_COOLDOWN_SECONDS));
            return cooledDown ? store(user, CredentialPurpose.PASSWORD_RESET, now) : null;
        });
        if (issued == null) {
            return;
        }
        try {
            emailSender.send(messageFor(issued));
        } catch (RuntimeException ex) {
            log.error("Password reset email could not be queued ({}); the request still gets the neutral answer",
                    ex.getClass().getSimpleName());
        }
    }

    public void redeem(CredentialPurpose purpose, TokenPasswordRequest request) {
        String action = purpose == CredentialPurpose.ACTIVATION ? ACTION_ACCOUNT_ACTIVATED : ACTION_PASSWORD_RESET;
        String tokenHash = sha256Hex(request.token());
        Optional<UUID> tokenUserId = credentialTokenRepository.findUserIdByTokenHash(tokenHash);
        if (tokenUserId.isEmpty()) {
            throw invalidLink();
        }
        UUID userId = tokenUserId.get();
        Attempt attempt = transactionTemplate.execute(status -> consume(userId, tokenHash, purpose, request.newPassword()));

        if (attempt.rejection() == null) {
            audit(userId, attempt.actorRole(), action, "SUCCESS", null, Map.of());
            return;
        }
        audit(userId, attempt.actorRole(), action, "REJECTED", attempt.rejection(), Map.of());
        throw invalidLink();
    }

    public IssuedCredential issueLink(UUID userId, CredentialPurpose purpose) {
        Instant now = Instant.now(clock);
        IssuedCredential issued = transactionTemplate.execute(status -> {
            AppUser user = appUserRepository.findByIdForUpdate(userId)
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng."));
            if (user.getStatus() != UserStatus.ACTIVE) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Tài khoản đang bị khóa.",
                        Map.of("reason", REASON_USER_LOCKED));
            }
            if (purpose == CredentialPurpose.ACTIVATION && !user.isMustChangePassword()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Tài khoản đã có mật khẩu.",
                        Map.of("reason", REASON_PASSWORD_ALREADY_SET));
            }
            return store(user, purpose, now);
        });
        if (issued.email() != null && !issued.email().isBlank()) {
            emailSender.send(messageFor(issued));
        }
        return issued;
    }

    // Khóa tài khoản trước rồi mới khóa dòng token, cùng thứ tự với store(), để phát link và dùng link cùng lúc không bế tắc.
    private Attempt consume(UUID userId, String tokenHash, CredentialPurpose purpose, String newPassword) {
        Instant now = Instant.now(clock);
        Optional<AppUser> userOpt = appUserRepository.findByIdForUpdate(userId);
        if (userOpt.isEmpty()) {
            throw invalidLink();
        }
        AppUser user = userOpt.get();
        String actorRole = primaryRole(user);
        CredentialToken token = credentialTokenRepository.findByTokenHashForUpdate(tokenHash).orElse(null);
        if (token == null || token.getPurpose() != purpose) {
            return Attempt.rejected(actorRole, REASON_TOKEN_INVALID);
        }
        if (token.getUsedAt() != null) {
            return Attempt.rejected(actorRole, REASON_TOKEN_USED);
        }
        if (!token.getExpiresAt().isAfter(now)) {
            return Attempt.rejected(actorRole, REASON_TOKEN_EXPIRED);
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            return Attempt.rejected(actorRole, REASON_USER_LOCKED);
        }
        if (purpose == CredentialPurpose.ACTIVATION && !user.isMustChangePassword()) {
            return Attempt.rejected(actorRole, REASON_PASSWORD_ALREADY_SET);
        }
        // Token đang dùng phải được ghi nhận đã dùng trước khi setPassword xóa mọi token còn chưa dùng
        token.setUsedAt(now);
        credentialTokenRepository.flush();
        setPassword(user, newPassword, now);
        return new Attempt(actorRole, null, Map.of());
    }

    private IssuedCredential store(AppUser user, CredentialPurpose purpose, Instant now) {
        credentialTokenRepository.deleteUnused(user.getId(), purpose);
        String rawToken = newToken();
        Instant expiresAt = now.plusSeconds(
                purpose == CredentialPurpose.ACTIVATION ? activationTokenValiditySeconds : passwordResetTokenValiditySeconds);
        credentialTokenRepository.save(new CredentialToken(user.getId(), sha256Hex(rawToken), purpose, expiresAt, now));
        return new IssuedCredential(user.getId(), purpose, linkFor(rawToken, purpose), expiresAt, user.getEmail());
    }

    // A-AUTH-02: đổi/đặt lại mật khẩu thu hồi mọi phiên đang mở và tăng auth_version trong cùng giao dịch.
    // Liên kết đã phát trước đó cũng mất hiệu lực, kẻo người cầm liên kết rò rỉ ghi đè mật khẩu vừa đặt.
    private void setPassword(AppUser user, String newPassword, Instant now) {
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);
        user.setAuthVersion(user.getAuthVersion() + 1);
        user.setFailedLoginAttempts((short) 0);
        user.setLastFailedAt(null);
        user.setLockedUntil(null);
        user.setUpdatedAt(now);
        for (AuthSession session : authSessionRepository.findByUserIdAndRevokedAtIsNull(user.getId())) {
            session.setRevokedAt(now);
            session.setRefreshTokenHash(null);
            authSessionRepository.save(session);
        }
        credentialTokenRepository.deleteUnused(user.getId(), CredentialPurpose.ACTIVATION);
        credentialTokenRepository.deleteUnused(user.getId(), CredentialPurpose.PASSWORD_RESET);
    }

    private EmailMessage messageFor(IssuedCredential issued) {
        String link = issued.link();
        if (issued.purpose() == CredentialPurpose.ACTIVATION) {
            return new EmailMessage(issued.email(), ACTIVATION_SUBJECT, """
                    Tài khoản QNU-Events của bạn đã được cấp. Hãy đặt mật khẩu để kích hoạt tài khoản.
                    Liên kết dưới đây chỉ dùng được một lần và hết hạn sau %d giờ:
                    %s""".formatted(activationTokenValiditySeconds / 3600, link));
        }
        return new EmailMessage(issued.email(), PASSWORD_RESET_SUBJECT, """
                Có yêu cầu đặt lại mật khẩu cho tài khoản QNU-Events của bạn.
                Liên kết dưới đây chỉ dùng được một lần và hết hạn sau %d phút:
                %s
                Nếu bạn không phải người yêu cầu, hãy bỏ qua email này; mật khẩu hiện tại vẫn được giữ nguyên."""
                .formatted(passwordResetTokenValiditySeconds / 60, link));
    }

    private String linkFor(String rawToken, CredentialPurpose purpose) {
        return clientBaseUrl.replaceAll("/+$", "") + "/set-password?token=" + rawToken + "&purpose=" + purpose.name();
    }

    private void audit(UUID userId, String actorRole, String action, String outcome, String reasonCode,
                       Map<String, Object> details) {
        try {
            auditService.record(userId, actorRole, action, TARGET_TYPE, userId.toString(), outcome, reasonCode, details);
        } catch (RuntimeException ex) {
            // Mật khẩu đã được commit thì không trả lỗi; message của ngoại lệ DB có thể mang PII nên chỉ ghi tên lớp
            log.error("Không thể ghi audit sau khi đặt mật khẩu [action={}, outcome={}, reasonCode={}]: {}",
                    action, outcome, reasonCode, ex.getClass().getSimpleName());
        }
    }

    private AppUser lockUser(UUID userId) {
        return appUserRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
    }

    private static ApiException invalidLink() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, INVALID_LINK_MESSAGE);
    }

    private static ApiException fieldError(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, Map.of("fields", Map.of(field, message)));
    }

    private static String primaryRole(AppUser user) {
        return user.getRoles().stream().sorted().findFirst().orElse("USER");
    }

    private static String newToken() {
        byte[] randomBytes = new byte[32];
        SECURE_RANDOM.nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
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
