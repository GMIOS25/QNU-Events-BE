package vn.edu.qnu.events.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** `currentPassword` chỉ bắt buộc khi tài khoản đã có mật khẩu; tài khoản chờ kích hoạt đặt mật khẩu lần đầu nên không cần. */
public record PasswordChangeRequest(
        String currentPassword,

        @NotBlank(message = "Mật khẩu mới không được để trống")
        @Size(min = 8, max = 64, message = "Mật khẩu mới phải từ 8 đến 64 ký tự.")
        String newPassword
) {}
