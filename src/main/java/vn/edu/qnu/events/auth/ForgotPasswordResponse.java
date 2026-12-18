package vn.edu.qnu.events.auth;

/** Nội dung cố định cho mọi yêu cầu quên mật khẩu, kể cả khi email không tồn tại hoặc không được gửi thư (A-AUTH-06). */
public record ForgotPasswordResponse(String message) {

    public static final String MESSAGE =
            "Nếu email tồn tại trong hệ thống, hướng dẫn đặt lại mật khẩu đã được gửi tới địa chỉ đó.";
}
