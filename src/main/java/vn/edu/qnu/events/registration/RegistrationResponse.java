package vn.edu.qnu.events.registration;

import java.util.UUID;

public record RegistrationResponse(
        UUID id,
        String status,
        UUID poolId,
        Long waitOrder,
        Integer waitPosition,
        boolean alreadyRegistered
) {}
