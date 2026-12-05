package vn.edu.qnu.events.appeal;

/**
 * Loại đơn khiếu nại, khớp CHECK constraint {@code ck_appeals_category} (V2).
 */
public enum AppealCategory {
    ATTENDANCE_MISSING,
    EVIDENCE_REJECTED,
    GPS_OR_QR_ERROR,
    NO_SHOW_WAIVER,
    OTHER;

    /** Đơn xin miễn phạt đi thẳng tới EVENT_OWNER và không được escalate (A-REV-02). */
    public boolean isNoShowWaiver() {
        return this == NO_SHOW_WAIVER;
    }

    /** Trả {@code null} nếu giá trị không hợp lệ. */
    public static AppealCategory parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return AppealCategory.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
