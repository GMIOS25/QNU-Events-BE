package vn.edu.qnu.events.admin;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Tài khoản nhìn từ màn quản trị của SYSTEM_ADMIN; không có mật khẩu băm, Google subject hay thư cá nhân. */
public record AdminUserDto(
        UUID id,
        String loginId,
        String fullName,
        String studentCode,
        String email,
        UUID classId,
        String className,
        List<String> roles,
        String status,
        UUID unitId,
        String unitName,
        Instant updatedAt,
        LastChange lastChange
) {

    /** Thao tác quản trị thành công gần nhất với tài khoản này; `null` nếu chưa có. */
    public record LastChange(
            String action,
            Instant at,
            UUID actorId,
            String actorLoginId,
            String actorFullName
    ) {}
}
