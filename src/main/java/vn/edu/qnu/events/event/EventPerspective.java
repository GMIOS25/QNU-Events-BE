package vn.edu.qnu.events.event;

/**
 * Góc nhìn mà người có nhiều vai trò muốn dùng khi xem sự kiện (tham số {@code as} của GET /api/v1/events).
 */
public enum EventPerspective {
    OWNER,
    STUDENT
}
