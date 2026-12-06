package vn.edu.qnu.events.event;

import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Instant;

// Sự kiện phải đã PUBLISHED và người gọi phải là chủ sự kiện; hai điều đó kiểm ở lớp dịch vụ.
final class EventStateTransition {

    record Rejection(ApiException exception, String reasonCode) {}

    record Result(boolean changed, String from, String to, Rejection rejection) {
        static Result unchanged(String state) {
            return new Result(false, state, state, null);
        }

        static Result changed(String from, String to) {
            return new Result(true, from, to, null);
        }
    }

    private EventStateTransition() {
    }

    static Result apply(Event event, EventStateAction action, Instant now) {
        return switch (action) {
            case CLOSE_REG -> closeRegistration(event);
            case OPEN_REG -> openRegistration(event, now);
            case CLOSE_ATT -> closeAttendance(event, now);
            case OPEN_ATT -> reopenAttendance(event, now, AttendanceManualState.OPEN);
            case AUTO_ATT -> reopenAttendance(event, now, AttendanceManualState.AUTO);
        };
    }

    private static Result closeRegistration(Event event) {
        if (event.isRegistrationClosedEarly()) {
            return Result.unchanged("CLOSED");
        }
        event.setRegistrationClosedEarly(true);
        return Result.changed("OPEN", "CLOSED");
    }

    private static Result openRegistration(Event event, Instant now) {
        // Quá hạn gốc thì cổng đã đóng theo lịch, chủ sự kiện không thể mở lại (A-EVT-03).
        if (now.isAfter(event.getRegistrationDeadline())) {
            return rejected(ErrorCode.REGISTRATION_CLOSED,
                    "Đã quá hạn đăng ký gốc nên không thể mở lại đăng ký.");
        }
        if (!event.isRegistrationClosedEarly()) {
            return Result.unchanged("OPEN");
        }
        event.setRegistrationClosedEarly(false);
        return Result.changed("CLOSED", "OPEN");
    }

    private static Result closeAttendance(Event event, Instant now) {
        // Đóng tay là đóng sớm trong khung; ngoài khung cổng đã đóng theo lịch và không được mở lại (A-EVT-04).
        if (isOutsideAttendanceWindow(event, now)) {
            return rejected(ErrorCode.ATTENDANCE_NOT_OPEN, null);
        }
        String from = event.getAttendanceManualState().name();
        if (event.getAttendanceManualState() == AttendanceManualState.CLOSED) {
            return Result.unchanged(from);
        }
        event.setAttendanceManualState(AttendanceManualState.CLOSED);
        return Result.changed(from, "CLOSED");
    }

    private static Result reopenAttendance(Event event, Instant now, AttendanceManualState target) {
        // Chỉ được mở lại trong khung đã công bố, không nới vượt attendanceCloseAt (A-EVT-04).
        if (isOutsideAttendanceWindow(event, now)) {
            return rejected(ErrorCode.ATTENDANCE_NOT_OPEN, null);
        }
        String from = event.getAttendanceManualState().name();
        if (event.getAttendanceManualState() == target) {
            return Result.unchanged(from);
        }
        event.setAttendanceManualState(target);
        return Result.changed(from, target.name());
    }

    private static boolean isOutsideAttendanceWindow(Event event, Instant now) {
        return now.isBefore(event.getAttendanceOpenAt()) || now.isAfter(event.getAttendanceCloseAt());
    }

    private static Result rejected(ErrorCode errorCode, String message) {
        ApiException exception = message == null ? new ApiException(errorCode) : new ApiException(errorCode, message);
        return new Result(false, null, null, new Rejection(exception, errorCode.name()));
    }
}
