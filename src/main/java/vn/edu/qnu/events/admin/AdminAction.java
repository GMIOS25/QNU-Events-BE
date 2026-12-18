package vn.edu.qnu.events.admin;

/** Bốn thao tác quản trị tài khoản; tên hằng được dùng làm `action` trong `audit_logs`. */
public enum AdminAction {
    GRANT_ROLE,
    REVOKE_ROLE,
    LOCK,
    UNLOCK
}
