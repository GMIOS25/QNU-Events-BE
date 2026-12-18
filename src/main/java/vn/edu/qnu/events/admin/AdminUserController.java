package vn.edu.qnu.events.admin;

import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.auth.UserStatus;
import vn.edu.qnu.events.common.CurrentUserProvider;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserController {

    private final AdminUserQueryService adminUserQueryService;
    private final AdminUserService adminUserService;

    public AdminUserController(AdminUserQueryService adminUserQueryService, AdminUserService adminUserService) {
        this.adminUserQueryService = adminUserQueryService;
        this.adminUserService = adminUserService;
    }

    @GetMapping
    public AdminUserPageResponse list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) AdminRole role,
            @RequestParam(required = false) UserStatus status,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        return adminUserQueryService.list(q, role, status, pageable);
    }

    @GetMapping("/{id}")
    public AdminUserDto detail(@PathVariable UUID id) {
        return adminUserQueryService.detail(id);
    }

    @PostMapping("/{id}/grant-role")
    public AdminUserChangeResponse grantRole(@PathVariable UUID id,
                                             @Valid @RequestBody AdminRoleChangeRequest request) {
        return adminUserService.change(id, CurrentUserProvider.require().userId(), AdminAction.GRANT_ROLE,
                request.role(), request.unitId(), request.reason());
    }

    @PostMapping("/{id}/revoke-role")
    public AdminUserChangeResponse revokeRole(@PathVariable UUID id,
                                              @Valid @RequestBody AdminRoleChangeRequest request) {
        return adminUserService.change(id, CurrentUserProvider.require().userId(), AdminAction.REVOKE_ROLE,
                request.role(), null, request.reason());
    }

    @PostMapping("/{id}/lock")
    public AdminUserChangeResponse lock(@PathVariable UUID id, @Valid @RequestBody AdminUserReasonRequest request) {
        return adminUserService.change(id, CurrentUserProvider.require().userId(), AdminAction.LOCK,
                null, null, request.reason());
    }

    @PostMapping("/{id}/unlock")
    public AdminUserChangeResponse unlock(@PathVariable UUID id, @Valid @RequestBody AdminUserReasonRequest request) {
        return adminUserService.change(id, CurrentUserProvider.require().userId(), AdminAction.UNLOCK,
                null, null, request.reason());
    }
}
