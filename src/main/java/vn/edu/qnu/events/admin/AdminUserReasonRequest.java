package vn.edu.qnu.events.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AdminUserReasonRequest(

        @NotBlank(message = "Lý do là bắt buộc")
        @Size(max = 500, message = "Lý do tối đa 500 ký tự")
        String reason
) {}
