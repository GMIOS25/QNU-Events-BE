package vn.edu.qnu.events.admin;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthSession;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.UserStatus;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AdminUserService {

    private static final String ACTOR_ROLE = "SYSTEM_ADMIN";
    private static final String TARGET_TYPE = "USER";
    private static final String REASON_SELF_LOCK = "SELF_LOCK";
    private static final String REASON_SELF_ADMIN_REVOKE = "SELF_ADMIN_REVOKE";
    private static final String REASON_LAST_SYSTEM_ADMIN = "LAST_SYSTEM_ADMIN";
    private static final String REASON_LAST_ROLE = "LAST_ROLE";

    private sealed interface ChangeResult permits Changed, Unchanged, Denied {}

    private record Changed(int revokedSessions, Snapshot before, Snapshot after) implements ChangeResult {}

    private record Unchanged() implements ChangeResult {}

    private record Denied(String reasonCode, ErrorCode errorCode, String message, Map<String, Object> details)
            implements ChangeResult {}

    private record Snapshot(List<String> roles, String status, UUID unitId) {

        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("roles", roles);
            map.put("status", status);
            map.put("unitId", unitId);
            return map;
        }
    }

    private final AppUserRepository appUserRepository;
    private final AuthSessionRepository authSessionRepository;
    private final AuditService auditService;
    private final AdminUserQueryService adminUserQueryService;
    private final JdbcClient jdbcClient;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public AdminUserService(
            AppUserRepository appUserRepository,
            AuthSessionRepository authSessionRepository,
            AuditService auditService,
            AdminUserQueryService adminUserQueryService,
            JdbcClient jdbcClient,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.appUserRepository = appUserRepository;
        this.authSessionRepository = authSessionRepository;
        this.auditService = auditService;
        this.adminUserQueryService = adminUserQueryService;
        this.jdbcClient = jdbcClient;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // DB chạy trong TransactionTemplate để giải phóng kết nối trước khi auditService.record (REQUIRES_NEW)
    // mở giao dịch riêng; audit chỉ ghi sau khi giao dịch đổi tài khoản đã commit (A-AUTH-02).
    public AdminUserChangeResponse change(UUID userId, UUID actorId, AdminAction action, AdminRole role,
                                          UUID unitId, String reason) {
        if (action == AdminAction.GRANT_ROLE && role == AdminRole.EVENT_OWNER) {
            requireExistingUnit(unitId);
        }
        String notedReason = reason.strip();
        ChangeResult result = transactionTemplate.execute(status -> apply(userId, actorId, action, role, unitId));
        if (result == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        return switch (result) {
            case Denied denied -> {
                audit(actorId, action, userId, "DENIED", denied.reasonCode(), deniedDetails(notedReason, role, unitId));
                throw new ApiException(denied.errorCode(), denied.message(), denied.details());
            }
            case Unchanged ignored -> new AdminUserChangeResponse(adminUserQueryService.detail(userId), false, 0);
            case Changed changed -> {
                audit(actorId, action, userId, "SUCCESS", null, changeDetails(notedReason, role, changed));
                yield new AdminUserChangeResponse(adminUserQueryService.detail(userId), true, changed.revokedSessions());
            }
        };
    }

    private ChangeResult apply(UUID userId, UUID actorId, AdminAction action, AdminRole role, UUID unitId) {
        AppUser user = appUserRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng."));
        Snapshot before = snapshot(user, unitOf(userId));
        UUID unitAfter = before.unitId();

        switch (action) {
            case GRANT_ROLE -> {
                boolean held = user.getRoles().contains(role.name());
                boolean scopeChanges = role == AdminRole.EVENT_OWNER && !unitId.equals(before.unitId());
                if (held && !scopeChanges) {
                    return new Unchanged();
                }
                if (!held) {
                    user.getRoles().add(role.name());
                }
                if (scopeChanges) {
                    setUnit(userId, unitId);
                    unitAfter = unitId;
                }
            }
            case REVOKE_ROLE -> {
                if (!user.getRoles().contains(role.name())) {
                    return new Unchanged();
                }
                if (actorId.equals(userId) && role == AdminRole.SYSTEM_ADMIN) {
                    return new Denied(REASON_SELF_ADMIN_REVOKE, ErrorCode.FORBIDDEN,
                            "Bạn không thể gỡ vai trò SYSTEM_ADMIN của chính mình.",
                            Map.of("reason", REASON_SELF_ADMIN_REVOKE));
                }
                // Khoá mọi dòng vai trò SYSTEM_ADMIN để hai admin gỡ vai trò của nhau cùng lúc không cùng qua được bước đếm
                if (role == AdminRole.SYSTEM_ADMIN && systemAdminsForUpdate().size() <= 1) {
                    return new Denied(REASON_LAST_SYSTEM_ADMIN, ErrorCode.FORBIDDEN,
                            "Không thể gỡ vai trò SYSTEM_ADMIN của người quản trị cuối cùng.",
                            Map.of("reason", REASON_LAST_SYSTEM_ADMIN));
                }
                if (user.getRoles().size() <= 1) {
                    String message = "Tài khoản phải giữ ít nhất một vai trò.";
                    return new Denied(REASON_LAST_ROLE, ErrorCode.VALIDATION_FAILED, message,
                            Map.of("fields", Map.of("role", message)));
                }
                user.getRoles().remove(role.name());
            }
            case LOCK -> {
                if (actorId.equals(userId)) {
                    return new Denied(REASON_SELF_LOCK, ErrorCode.FORBIDDEN,
                            "Bạn không thể khóa tài khoản của chính mình.",
                            Map.of("reason", REASON_SELF_LOCK));
                }
                if (user.getStatus() == UserStatus.LOCKED) {
                    return new Unchanged();
                }
                user.setStatus(UserStatus.LOCKED);
            }
            case UNLOCK -> {
                if (user.getStatus() == UserStatus.ACTIVE) {
                    return new Unchanged();
                }
                user.setStatus(UserStatus.ACTIVE);
            }
        }

        int revokedSessions = 0;
        if (action != AdminAction.UNLOCK) {
            user.setAuthVersion(user.getAuthVersion() + 1);
            revokedSessions = revokeOpenSessions(userId);
        }
        user.setUpdatedAt(Instant.now(clock));
        return new Changed(revokedSessions, before, snapshot(user, unitAfter));
    }

    private void requireExistingUnit(UUID unitId) {
        boolean exists = unitId != null && Boolean.TRUE.equals(jdbcClient
                .sql("SELECT EXISTS (SELECT 1 FROM org_department WHERE id = :unitId)")
                .param("unitId", unitId)
                .query(Boolean.class)
                .single());
        if (!exists) {
            String message = unitId == null
                    ? "Cấp vai trò EVENT_OWNER cần chọn đơn vị."
                    : "Đơn vị không tồn tại.";
            throw new ApiException(ErrorCode.VALIDATION_FAILED, message, Map.of("fields", Map.of("unitId", message)));
        }
    }

    // Phạm vi đơn vị chưa được ánh xạ vào AppUser, ghi thẳng bằng JDBC trong cùng giao dịch.
    private void setUnit(UUID userId, UUID unitId) {
        jdbcClient.sql("UPDATE app_user SET unit_id = :unitId WHERE id = :userId")
                .param("unitId", unitId)
                .param("userId", userId)
                .update();
    }

    private UUID unitOf(UUID userId) {
        return jdbcClient.sql("SELECT unit_id FROM app_user WHERE id = :userId")
                .param("userId", userId)
                .query(UUID.class)
                .list()
                .getFirst();
    }

    private List<UUID> systemAdminsForUpdate() {
        return jdbcClient.sql("SELECT user_id FROM user_role WHERE role = 'SYSTEM_ADMIN' FOR UPDATE")
                .query(UUID.class)
                .list();
    }

    private int revokeOpenSessions(UUID userId) {
        Instant now = Instant.now(clock);
        List<AuthSession> openSessions = authSessionRepository.findByUserIdAndRevokedAtIsNull(userId);
        for (AuthSession session : openSessions) {
            session.setRevokedAt(now);
            session.setRefreshTokenHash(null);
        }
        return openSessions.size();
    }

    private static Snapshot snapshot(AppUser user, UUID unitId) {
        return new Snapshot(user.getRoles().stream().sorted().toList(), user.getStatus().name(), unitId);
    }

    private void audit(UUID actorId, AdminAction action, UUID userId, String outcome, String reasonCode,
                       Map<String, Object> details) {
        auditService.record(actorId, ACTOR_ROLE, action.name(), TARGET_TYPE, userId.toString(), outcome,
                reasonCode, details);
    }

    private static Map<String, Object> changeDetails(String reason, AdminRole role, Changed changed) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        if (role != null) {
            details.put("role", role.name());
        }
        if (changed.after().unitId() != null && !changed.after().unitId().equals(changed.before().unitId())) {
            details.put("unitId", changed.after().unitId().toString());
        }
        details.put("revokedSessions", changed.revokedSessions());
        details.put("before", changed.before().toMap());
        details.put("after", changed.after().toMap());
        return details;
    }

    private static Map<String, Object> deniedDetails(String reason, AdminRole role, UUID unitId) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        if (role != null) {
            details.put("role", role.name());
        }
        if (unitId != null) {
            details.put("unitId", unitId.toString());
        }
        return details;
    }
}
