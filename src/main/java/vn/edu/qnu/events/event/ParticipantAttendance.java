package vn.edu.qnu.events.event;

/** Trạng thái điểm danh dùng để lọc danh sách người tham gia; cùng bộ giá trị với {@code attendanceStatus} của dòng. */
public enum ParticipantAttendance {
    NOT_CHECKED_IN,
    ACCEPTED,
    PENDING,
    REJECTED
}
