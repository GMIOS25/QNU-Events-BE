package vn.edu.qnu.events.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Dùng chung cho đặt lại mật khẩu và kích hoạt tài khoản: cả hai đều tiêu thụ một token một lần để đặt mật khẩu mới. */
public record TokenPasswordRequest(

        @NotBlank(message = "Liên kết không hợp lệ hoặc đã hết hạn.")
        String token,

        @NotBlank(message = "Mật khẩu mới không được để trống")
        @Size(min = 8, max = 64, message = "Mật khẩu mới phải từ 8 đến 64 ký tự.")
        String newPassword
) {}
