package vn.edu.qnu.events.registration;

import java.time.Instant;
import java.util.UUID;

/**
 * API representation of a 7-day No-show registration restriction ({@code QE-14}).
 */
public record StudentRestrictionDto(
        UUID id,
        UUID studentId,
        UUID sourceEventId,
        String sourceEventTitle,
        Instant bannedUntil,
        String status,
        UUID pausedByAppealId,
        UUID liftedBy,
        String liftedReason,
        Instant liftedAt,
        Instant createdAt
) {
    static String resolveStatus(Instant bannedUntil, UUID pausedByAppealId, Instant liftedAt, Instant now) {
        if (liftedAt != null) {
            return "LIFTED";
        }
        if (pausedByAppealId != null) {
            return "PAUSED";
        }
        if (bannedUntil != null && bannedUntil.isAfter(now)) {
            return "ACTIVE";
        }
        return "EXPIRED";
    }
}
