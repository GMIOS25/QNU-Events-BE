package vn.edu.qnu.events.admin;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record ClassAssignmentRequest(

        @NotNull(message = "Người dùng là bắt buộc")
        UUID userId,

        @NotNull(message = "Lớp là bắt buộc")
        UUID classId
) {}
