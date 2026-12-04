package vn.edu.qnu.events.registration;

import java.time.Instant;
import java.util.UUID;

public record MyRegistrationResponse(
        UUID id,
        String status,
        UUID poolId,
        Long waitOrder,
        Integer waitPosition,
        Instant waitingAt,
        Instant registeredAt
) {}
