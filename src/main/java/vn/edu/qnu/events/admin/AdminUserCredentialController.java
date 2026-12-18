package vn.edu.qnu.events.admin;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.auth.CredentialPurpose;
import vn.edu.qnu.events.common.CurrentUserProvider;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserCredentialController {

    private final AdminCredentialService adminCredentialService;

    public AdminUserCredentialController(AdminCredentialService adminCredentialService) {
        this.adminCredentialService = adminCredentialService;
    }

    @PostMapping("/{id}/activation-link")
    public AdminCredentialLinkResponse activationLink(@PathVariable UUID id) {
        return adminCredentialService.issue(id, CredentialPurpose.ACTIVATION, CurrentUserProvider.require().userId());
    }

    @PostMapping("/{id}/reset-link")
    public AdminCredentialLinkResponse resetLink(@PathVariable UUID id) {
        return adminCredentialService.issue(id, CredentialPurpose.PASSWORD_RESET, CurrentUserProvider.require().userId());
    }
}
