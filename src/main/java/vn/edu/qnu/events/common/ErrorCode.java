package vn.edu.qnu.events.common;

import org.springframework.http.HttpStatus;

public enum ErrorCode {
    // 400 Bad Request
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Dữ liệu không hợp lệ."),

    // 401 Unauthorized
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "Yêu cầu đăng nhập để thực hiện."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Thông tin đăng nhập không chính xác."),
    SESSION_REVOKED(HttpStatus.UNAUTHORIZED, "Phiên đăng nhập đã bị thu hồi."),
    SESSION_EXPIRED(HttpStatus.UNAUTHORIZED, "Phiên đăng nhập đã hết hạn."),

    // 403 Forbidden
    FORBIDDEN(HttpStatus.FORBIDDEN, "Bạn không có quyền thực hiện thao tác này."),
    NOT_IN_AUDIENCE(HttpStatus.FORBIDDEN, "Sự kiện không dành cho lớp của bạn."),
    NOT_REGISTERED(HttpStatus.FORBIDDEN, "Bạn chưa có suất đăng ký sự kiện này."),
    STUDENT_PENALIZED(HttpStatus.FORBIDDEN, "Tài khoản sinh viên đang bị hạn chế đăng ký do vi phạm No-show."),
    OAUTH_DOMAIN_NOT_ALLOWED(HttpStatus.FORBIDDEN, "Email Google không thuộc tên miền được phép truy cập."),
    OAUTH_ACCOUNT_NOT_PROVISIONED(HttpStatus.FORBIDDEN, "Tài khoản Google chưa được cấp phát trong hệ thống."),
    OAUTH_IDENTITY_MISMATCH(HttpStatus.FORBIDDEN, "Danh tính Google không khớp với tài khoản đã liên kết."),
    PASSWORD_CHANGE_REQUIRED(HttpStatus.FORBIDDEN, "Bạn phải đổi mật khẩu trước khi tiếp tục sử dụng hệ thống."),

    // 404 Not Found
    NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy tài nguyên yêu cầu."),

    // 409 Conflict
    EVENT_NOT_PUBLISHED(HttpStatus.CONFLICT, "Sự kiện chưa được công bố."),
    REGISTRATION_CLOSED(HttpStatus.CONFLICT, "Thời gian đăng ký sự kiện đã kết thúc."),
    CAPACITY_FULL(HttpStatus.CONFLICT, "Sự kiện đã hết suất tham gia."),
    PREVIEW_REQUIRED(HttpStatus.CONFLICT, "Cần xem trước sự kiện trước khi công bố."),
    PREVIEW_OUTDATED(HttpStatus.CONFLICT, "Nội dung sự kiện đã thay đổi, vui lòng xem trước lại."),
    VERSION_CONFLICT(HttpStatus.CONFLICT, "Dữ liệu đã bị thay đổi bởi người khác, vui lòng tải lại."),
    CANCELLATION_CUTOFF_PASSED(HttpStatus.CONFLICT, "Đã quá thời hạn cho phép hủy đăng ký sự kiện."),
    ATTENDANCE_NOT_OPEN(HttpStatus.CONFLICT, "Chưa đến hoặc đã hết thời gian điểm danh."),
    GPS_NOT_CONFIGURED(HttpStatus.CONFLICT, "Sự kiện chưa được cấu hình tọa độ GPS để điểm danh."),
    ALREADY_CHECKED_IN(HttpStatus.CONFLICT, "Bạn đã điểm danh sự kiện này rồi."),
    ATTEMPT_LIMIT_REACHED(HttpStatus.CONFLICT, "Bạn đã vượt quá số lần thử điểm danh cho phép."),
    APPEAL_NOT_ELIGIBLE(HttpStatus.CONFLICT, "Không đủ điều kiện nộp đơn khiếu nại cho sự kiện này."),
    APPEAL_WINDOW_CLOSED(HttpStatus.CONFLICT, "Đã quá thời hạn nộp đơn khiếu nại."),
    APPEAL_ALREADY_SUBMITTED(HttpStatus.CONFLICT, "Bạn đã nộp đơn khiếu nại ở vòng này cho sự kiện này."),

    // 422 Unprocessable Entity
    QR_MALFORMED(HttpStatus.UNPROCESSABLE_ENTITY, "Mã QR không đúng định dạng."),
    QR_BAD_SIGNATURE(HttpStatus.UNPROCESSABLE_ENTITY, "Chữ ký mã QR không hợp lệ."),
    QR_WRONG_EVENT(HttpStatus.UNPROCESSABLE_ENTITY, "Mã QR không thuộc về sự kiện này."),
    QR_EXPIRED(HttpStatus.UNPROCESSABLE_ENTITY, "Mã QR đã hết hạn."),
    QR_FROM_FUTURE(HttpStatus.UNPROCESSABLE_ENTITY, "Mã QR không hợp lệ (thời gian tương lai)."),
    GPS_OUT_OF_RANGE(HttpStatus.UNPROCESSABLE_ENTITY, "Vị trí của bạn nằm ngoài bán kính điểm danh cho phép."),
    INVALID_EVIDENCE_FILE(HttpStatus.UNPROCESSABLE_ENTITY, "Tệp minh chứng không hợp lệ hoặc vượt quá dung lượng cho phép."),
    OFFLINE_SYNC_WINDOW_EXPIRED(HttpStatus.UNPROCESSABLE_ENTITY, "Đã quá thời hạn đồng bộ điểm danh ngoại tuyến."),

    // 429 Too Many Requests
    RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "Bạn đã gửi quá nhiều yêu cầu. Vui lòng thử lại sau ít phút."),

    // 500 Internal Server Error
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Đã xảy ra lỗi hệ thống.");

    private final HttpStatus httpStatus;
    private final String defaultMessage;

    ErrorCode(HttpStatus httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}

