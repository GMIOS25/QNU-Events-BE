package vn.edu.qnu.events.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Authenticates pre-provisioned QNU users using verified Google OIDC {@code id_token}s (QE-74).
 * Uses explicit {@link TransactionTemplate} before writing audit logs to preserve lock discipline (ARCH-A06).
 */
@Service
public class GoogleAuthService {

    private static final Logger log = LoggerFactory.getLogger(GoogleAuthService.class);

    private record TxGoogleOutcome(
            AuthService.LoginOutcome loginOutcome,
            ErrorCode errorCode,
            String errorMessage,
            UUID userId,
            String role,
            boolean googleSubBound
    ) {
        static TxGoogleOutcome success(AuthService.LoginOutcome outcome, UUID userId, String role, boolean boundNow) {
            return new TxGoogleOutcome(outcome, null, null, userId, role, boundNow);
        }

        static TxGoogleOutcome denied(ErrorCode code, String message, UUID userId, String role) {
            return new TxGoogleOutcome(null, code, message, userId, role, false);
        }
    }

    private final GoogleIdTokenVerifier idTokenVerifier;
    private final GoogleDomainPolicy domainPolicy;
    private final AppUserRepository appUserRepository;
    private final AuthService authService;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public GoogleAuthService(
            GoogleIdTokenVerifier idTokenVerifier,
            GoogleDomainPolicy domainPolicy,
            AppUserRepository appUserRepository,
            AuthService authService,
            AuditService auditService,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.idTokenVerifier = idTokenVerifier;
        this.domainPolicy = domainPolicy;
        this.appUserRepository = appUserRepository;
        this.authService = authService;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public AuthService.LoginOutcome loginWithGoogle(GoogleLoginRequest request) {
        GoogleUserClaims claims;
        try {
            claims = idTokenVerifier.verify(request.idToken());
        } catch (ApiException ex) {
            recordAuditSafely(null, "ANONYMOUS", "AUTH_GOOGLE_REJECTED", "google", "DENIED",
                    ex.getErrorCode().name(), Map.of());
            throw ex;
        }

        String normalizedEmail = domainPolicy.normalizeEmail(claims.email());
        String domain = domainPolicy.extractDomain(normalizedEmail);
        if (!domainPolicy.isAllowedEmail(normalizedEmail, claims.hostedDomain())) {
            Map<String, Object> details = domain != null ? Map.of("domain", domain) : Map.of();
            recordAuditSafely(null, "ANONYMOUS", "AUTH_GOOGLE_REJECTED", "google", "DENIED",
                    ErrorCode.OAUTH_DOMAIN_NOT_ALLOWED.name(), details);
            throw new ApiException(ErrorCode.OAUTH_DOMAIN_NOT_ALLOWED);
        }

        boolean rememberMe = request.isRememberMe();
        TxGoogleOutcome txResult = transactionTemplate.execute(status -> {
            Instant now = Instant.now(clock);

            Optional<AppUser> bySub = appUserRepository.findByGoogleSubForUpdate(claims.sub());
            Optional<AppUser> byEmail = appUserRepository.findByEmailIgnoreCaseForUpdate(normalizedEmail);

            if (bySub.isPresent() && byEmail.isPresent() && !bySub.get().getId().equals(byEmail.get().getId())) {
                AppUser emailOwner = byEmail.get();
                return TxGoogleOutcome.denied(
                        ErrorCode.OAUTH_IDENTITY_MISMATCH,
                        ErrorCode.OAUTH_IDENTITY_MISMATCH.getDefaultMessage(),
                        emailOwner.getId(),
                        primaryRole(emailOwner)
                );
            }

            AppUser user;
            if (bySub.isPresent()) {
                user = bySub.get();
                if (user.getEmail() != null && !user.getEmail().trim().equalsIgnoreCase(normalizedEmail)) {
                    return TxGoogleOutcome.denied(
                            ErrorCode.OAUTH_IDENTITY_MISMATCH,
                            ErrorCode.OAUTH_IDENTITY_MISMATCH.getDefaultMessage(),
                            user.getId(),
                            primaryRole(user)
                    );
                }
            } else if (byEmail.isPresent()) {
                user = byEmail.get();
                if (user.getGoogleSub() != null && !user.getGoogleSub().equals(claims.sub())) {
                    return TxGoogleOutcome.denied(
                            ErrorCode.OAUTH_IDENTITY_MISMATCH,
                            ErrorCode.OAUTH_IDENTITY_MISMATCH.getDefaultMessage(),
                            user.getId(),
                            primaryRole(user)
                    );
                }
            } else {
                return TxGoogleOutcome.denied(
                        ErrorCode.OAUTH_ACCOUNT_NOT_PROVISIONED,
                        "Chỉ chấp nhận tài khoản email do Trường Đại học Quy Nhơn cấp và đã được khai báo trên hệ thống.",
                        null,
                        "ANONYMOUS"
                );
            }

            if (user.getStatus() == UserStatus.LOCKED) {
                return TxGoogleOutcome.denied(
                        ErrorCode.FORBIDDEN,
                        "Tài khoản của bạn đã bị khóa.",
                        user.getId(),
                        primaryRole(user)
                );
            }

            boolean boundNow = false;
            if (user.getGoogleSub() == null) {
                int updated = appUserRepository.bindGoogleSubIfUnbound(user.getId(), claims.sub(), now);
                if (updated == 1) {
                    boundNow = true;
                } else {
                    AppUser reloaded = appUserRepository.findById(user.getId())
                            .orElseThrow(() -> new ApiException(ErrorCode.OAUTH_ACCOUNT_NOT_PROVISIONED));
                    if (!claims.sub().equals(reloaded.getGoogleSub())) {
                        return TxGoogleOutcome.denied(
                                ErrorCode.OAUTH_IDENTITY_MISMATCH,
                                ErrorCode.OAUTH_IDENTITY_MISMATCH.getDefaultMessage(),
                                user.getId(),
                                primaryRole(user)
                        );
                    }
                    user = reloaded;
                }
            }

            AuthService.LoginOutcome outcome = authService.issueSessionForAuthenticatedUser(user, rememberMe, now);
            return TxGoogleOutcome.success(outcome, user.getId(), primaryRole(user), boundNow);
        });

        if (txResult == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }

        if (txResult.errorCode() != null) {
            String targetId = txResult.userId() != null ? txResult.userId().toString() : "google";
            recordAuditSafely(
                    txResult.userId(),
                    txResult.role() != null ? txResult.role() : "ANONYMOUS",
                    "AUTH_GOOGLE_REJECTED",
                    targetId,
                    "DENIED",
                    txResult.errorCode().name(),
                    domain != null ? Map.of("domain", domain) : Map.of()
            );
            throw txResult.errorMessage() != null
                    ? new ApiException(txResult.errorCode(), txResult.errorMessage())
                    : new ApiException(txResult.errorCode());
        }

        recordAuditSafely(
                txResult.userId(),
                txResult.role(),
                "AUTH_GOOGLE_SUCCESS",
                txResult.userId().toString(),
                "SUCCESS",
                null,
                Map.of("rememberMe", rememberMe, "googleSubBound", txResult.googleSubBound())
        );

        return txResult.loginOutcome();
    }

    private void recordAuditSafely(
            UUID actorId,
            String actorRole,
            String action,
            String targetId,
            String outcome,
            String reasonCode,
            Map<String, Object> details
    ) {
        try {
            auditService.record(actorId, actorRole, action, "USER", targetId, outcome, reasonCode, details);
        } catch (RuntimeException ex) {
            log.error("Không thể ghi audit cho luồng Google OAuth [action={}, targetId={}]: {}",
                    action, targetId, ex.getMessage());
        }
    }

    private static String primaryRole(AppUser user) {
        return user.getRoles().stream().sorted().findFirst().orElse("USER");
    }
}
