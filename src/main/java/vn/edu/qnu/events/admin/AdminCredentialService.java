package vn.edu.qnu.events.admin;

import org.springframework.stereotype.Service;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.CredentialPurpose;
import vn.edu.qnu.events.auth.PasswordService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.util.Map;
import java.util.UUID;

@Service
public class AdminCredentialService {

    private static final String ACTOR_ROLE = "SYSTEM_ADMIN";
    private static final String TARGET_TYPE = "USER";
    private static final String ACTION_ACTIVATION_LINK_ISSUED = "ACTIVATION_LINK_ISSUED";
    private static final String ACTION_PASSWORD_RESET_LINK_ISSUED = "PASSWORD_RESET_LINK_ISSUED";

    private final PasswordService passwordService;
    private final AuditService auditService;

    public AdminCredentialService(PasswordService passwordService, AuditService auditService) {
        this.passwordService = passwordService;
        this.auditService = auditService;
    }

    public AdminCredentialLinkResponse issue(UUID userId, CredentialPurpose purpose, UUID actorId) {
        String action = purpose == CredentialPurpose.ACTIVATION
                ? ACTION_ACTIVATION_LINK_ISSUED
                : ACTION_PASSWORD_RESET_LINK_ISSUED;
        PasswordService.IssuedCredential issued;
        try {
            issued = passwordService.issueLink(userId, purpose);
        } catch (ApiException ex) {
            if (ex.getErrorCode() == ErrorCode.NOT_FOUND) {
                throw ex;
            }
            String reason = (String) ex.getDetails().get("reason");
            auditService.record(actorId, ACTOR_ROLE, action, TARGET_TYPE, userId.toString(), "REJECTED", reason,
                    Map.of("reason", reason));
            throw ex;
        }
        auditService.record(actorId, ACTOR_ROLE, action, TARGET_TYPE, userId.toString(), "SUCCESS", null,
                Map.of("purpose", purpose.name(), "expiresAt", issued.expiresAt().toString()));
        return new AdminCredentialLinkResponse(issued.userId(), issued.purpose().name(), issued.link(),
                issued.expiresAt(), issued.email());
    }
}
