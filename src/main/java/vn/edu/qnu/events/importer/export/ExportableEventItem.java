package vn.edu.qnu.events.importer.export;

import java.time.Instant;
import java.util.UUID;

/**
 * Read-only non-sensitive event summary for SYSTEM_ADMIN attendance export selection (UC027 / QE-63).
 */
public record ExportableEventItem(
        UUID id,
        String title,
        String status,
        Instant startAt,
        Instant endAt,
        String location,
        String activityType,
        int activityPoints,
        int quotaTotal,
        int registeredCount
) {
}
