package vn.edu.qnu.events.attendance;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

public record MyAttendanceResponse(
        String status,
        Instant acceptedAt,
        long attemptCount,
        int maxAttempts,
        long remainingAttempts,
        boolean canRetry,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID evidenceId,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Instant submittedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String rejectionReason,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Boolean isProxy
) {
    public MyAttendanceResponse(
            String status,
            Instant acceptedAt,
            long attemptCount,
            int maxAttempts,
            long remainingAttempts,
            boolean canRetry
    ) {
        this(status, acceptedAt, attemptCount, maxAttempts, remainingAttempts, canRetry, null, null, null, null);
    }

    public MyAttendanceResponse(
            String status,
            Instant acceptedAt,
            long attemptCount,
            int maxAttempts,
            long remainingAttempts,
            boolean canRetry,
            UUID evidenceId,
            Instant submittedAt,
            String rejectionReason
    ) {
        this(status, acceptedAt, attemptCount, maxAttempts, remainingAttempts, canRetry, evidenceId, submittedAt, rejectionReason, null);
    }
}
