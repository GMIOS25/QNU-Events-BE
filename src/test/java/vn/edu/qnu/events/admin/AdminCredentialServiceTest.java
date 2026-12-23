package vn.edu.qnu.events.admin;

import org.junit.jupiter.api.Test;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.CredentialPurpose;
import vn.edu.qnu.events.auth.PasswordService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminCredentialServiceTest {

    private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID USER_ID = UUID.fromString("00000000-0000-4000-8000-000000000073");
    private static final String LINK = "http://localhost:5173/set-password?token=abc&purpose=ACTIVATION";

    private final PasswordService passwordService = mock(PasswordService.class);
    private final AuditService auditService = mock(AuditService.class);
    private final AdminCredentialService adminCredentialService = new AdminCredentialService(passwordService, auditService);

    @Test
    void aFailingAuditWriteDoesNotTurnAnIssuedLinkIntoAnError() {
        when(passwordService.issueLink(USER_ID, CredentialPurpose.ACTIVATION)).thenReturn(new PasswordService.IssuedCredential(
                USER_ID, CredentialPurpose.ACTIVATION, LINK, Instant.parse("2026-12-22T14:00:00Z"), "sv073@st.qnu.edu.vn"));
        doThrow(new IllegalStateException("audit unavailable")).when(auditService)
                .record(any(), any(), any(), any(), any(), any(), any(), any());

        AdminCredentialLinkResponse response = adminCredentialService.issue(USER_ID, CredentialPurpose.ACTIVATION, ADMIN_ID);

        assertThat(response.link()).isEqualTo(LINK);
        assertThat(response.purpose()).isEqualTo("ACTIVATION");
    }

    @Test
    void aRejectionWithoutReasonIsAuditedWithTheErrorCode() {
        ApiException rejection = new ApiException(ErrorCode.FORBIDDEN);
        when(passwordService.issueLink(USER_ID, CredentialPurpose.ACTIVATION)).thenThrow(rejection);

        assertThatThrownBy(() -> adminCredentialService.issue(USER_ID, CredentialPurpose.ACTIVATION, ADMIN_ID))
                .isSameAs(rejection);

        verify(auditService).record(eq(ADMIN_ID), eq("SYSTEM_ADMIN"), eq("ACTIVATION_LINK_ISSUED"), eq("USER"),
                eq(USER_ID.toString()), eq("REJECTED"), eq("FORBIDDEN"), any());
    }
}
