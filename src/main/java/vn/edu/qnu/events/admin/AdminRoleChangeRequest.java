package vn.edu.qnu.events.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/** Thân yêu cầu cấp và gỡ vai trò; `unitId` chỉ được dùng khi cấp `EVENT_OWNER`. */
public record AdminRoleChangeRequest(

        @NotNull(message = "Vai trò là bắt buộc")
        AdminRole role,

        UUID unitId,

        @NotBlank(message = "Lý do là bắt buộc")
        @Size(max = 500, message = "Lý do tối đa 500 ký tự")
        String reason
) {}
