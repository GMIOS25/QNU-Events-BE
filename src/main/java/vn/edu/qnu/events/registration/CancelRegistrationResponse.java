package vn.edu.qnu.events.registration;

import java.util.UUID;

public record CancelRegistrationResponse(
        UUID id,
        String status
) {}
