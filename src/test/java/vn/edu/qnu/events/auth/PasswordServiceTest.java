package vn.edu.qnu.events.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.mail.EmailSender;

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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PasswordServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-19T14:00:00Z");
    private static final UUID USER_ID = UUID.fromString("00000000-0000-4000-8000-000000000073");
    private static final String NEW_PASSWORD = "New-Passw0rd!";

    private AuditService auditService;
    private CredentialTokenRepository credentialTokenRepository;
    private AppUser user;
    private CredentialToken token;
    private PasswordService passwordService;

    @BeforeEach
    void setUp() {
        AppUserRepository appUserRepository = mock(AppUserRepository.class);
        AuthSessionRepository authSessionRepository = mock(AuthSessionRepository.class);
        credentialTokenRepository = mock(CredentialTokenRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        auditService = mock(AuditService.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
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
        passwordService = new PasswordService(appUserRepository, authSessionRepository, credentialTokenRepository,
                passwordEncoder, mock(EmailSender.class), new ForgotPasswordRateLimiter(), auditService, txManager, clock,
                "http://localhost:5173", 259200L, 1800L);

        user = new AppUser(USER_ID, "sv073", "old-hash", "Test User", "4901040073", null, Set.of("STUDENT"));
        user.setMustChangePassword(true);
        token = new CredentialToken(USER_ID, "token-hash", CredentialPurpose.ACTIVATION, NOW.plusSeconds(3600), NOW);
        when(appUserRepository.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        // Service tự băm token gốc nên mock không ghim theo giá trị hash cụ thể
        when(credentialTokenRepository.findUserIdByTokenHash(anyString())).thenReturn(Optional.of(USER_ID));
        when(credentialTokenRepository.findByTokenHashForUpdate(anyString())).thenReturn(Optional.of(token));
        when(authSessionRepository.findByUserIdAndRevokedAtIsNull(USER_ID)).thenReturn(List.of());
        when(passwordEncoder.encode(NEW_PASSWORD)).thenReturn("new-hash");
    }

    @Test
    void aFailingAuditWriteDoesNotTurnACommittedPasswordChangeIntoAnError() {
        doThrow(new IllegalStateException("audit unavailable")).when(auditService)
                .record(any(), any(), any(), any(), any(), any(), any(), any());

        passwordService.redeem(CredentialPurpose.ACTIVATION, new TokenPasswordRequest("raw-token", NEW_PASSWORD));

        assertThat(token.getUsedAt()).isEqualTo(NOW);
        assertThat(user.getPasswordHash()).isEqualTo("new-hash");
        assertThat(user.isMustChangePassword()).isFalse();
    }

    @Test
    void aFailingAuditWriteDoesNotHideTheRejectionOfAnExpiredLink() {
        token = new CredentialToken(USER_ID, "token-hash", CredentialPurpose.PASSWORD_RESET, NOW.minusSeconds(1), NOW.minusSeconds(2));
        when(credentialTokenRepository.findByTokenHashForUpdate(anyString())).thenReturn(Optional.of(token));
        doThrow(new IllegalStateException("audit unavailable")).when(auditService)
                .record(any(), any(), any(), any(), any(), any(), any(), any());

        assertThatThrownBy(() -> passwordService.redeem(CredentialPurpose.PASSWORD_RESET,
                new TokenPasswordRequest("raw-token", NEW_PASSWORD)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(token.getUsedAt()).isNull();
        assertThat(user.getPasswordHash()).isEqualTo("old-hash");
    }
}
