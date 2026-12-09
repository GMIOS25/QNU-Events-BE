package vn.edu.qnu.events.event;

import jakarta.validation.constraints.NotNull;

public record EventStateRequest(
        @NotNull(message = "Action điều khiển trạng thái là bắt buộc.")
        EventStateAction action
) {}
