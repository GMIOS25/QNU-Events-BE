package vn.edu.qnu.events.admin;

/** `changed = false` khi tài khoản đã ở trạng thái đích; khi đó không có phiên nào bị thu hồi và không ghi audit. */
public record AdminUserChangeResponse(
        AdminUserDto user,
        boolean changed,
        int revokedSessions
) {}
