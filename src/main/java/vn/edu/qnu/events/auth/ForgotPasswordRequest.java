package vn.edu.qnu.events.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ForgotPasswordRequest(

        @NotBlank(message = "Email không được để trống")
        @Size(max = 255, message = "Email không được dài quá 255 ký tự.")
        @Email(message = "Email không đúng định dạng.")
        String email
) {}
