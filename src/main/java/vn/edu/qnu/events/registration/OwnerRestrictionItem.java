package vn.edu.qnu.events.registration;

import java.time.Instant;
import java.util.UUID;

/**
 * API representation of a student No-show restriction scoped to the owning {@code EVENT_OWNER}
 * ({@code GET /api/v1/owner/restrictions}, {@code QE-226}).
 */
public record OwnerRestrictionItem(
        UUID id,
        UUID studentId,
        String studentCode,
        String studentFullName,
        String className,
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
}
