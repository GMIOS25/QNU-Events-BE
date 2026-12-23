package vn.edu.qnu.events.event;

import vn.edu.qnu.events.common.CurrentUser;

/** Góc nhìn quyết định phạm vi sự kiện của lịch, theo tham số {@code as} của GET /api/v1/events/calendar. */
public enum CalendarPerspective {
    OWNER("EVENT_OWNER"),
    CVHT("CVHT"),
    STUDENT("STUDENT");

    private final String role;

    CalendarPerspective(String role) {
        this.role = role;
    }

    // Thứ tự khai báo chính là thứ tự ưu tiên khi người gọi nhiều vai trò bỏ qua `as`.
    public static CalendarPerspective forUser(CurrentUser user) {
        for (CalendarPerspective perspective : values()) {
            if (user.hasRole(perspective.role)) {
                return perspective;
            }
        }
        return STUDENT;
    }

    public String role() {
        return role;
    }
}
