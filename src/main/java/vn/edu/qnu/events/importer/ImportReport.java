package vn.edu.qnu.events.importer;

import java.time.Instant;
import java.util.List;

/**
 * Structured result returned by student import preview ({@code dryRun=true}) and commit endpoints.
 */
public record ImportReport(
        String entityType,
        String fileName,
        boolean dryRun,
        ImportMode importMode,
        Instant processedAt,
        long durationMs,
        ImportSummary summary,
        List<ImportRowError> errors,
        List<ImportRowWarning> warnings
) {
    public ImportReport {
        errors = errors == null ? List.of() : List.copyOf(errors);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    /**
     * Aggregated row counters for the processed import batch.
     */
    public record ImportSummary(
            int totalRows,
            int validRows,
            int createdCount,
            int updatedCount,
            int unchangedCount,
            int errorCount,
            int warningCount
    ) {
    }

    /**
     * Row-level validation or conflict error preventing a single row from being imported.
     */
    public record ImportRowError(
            int rowNumber,
            String identifier,
            String field,
            String errorCode,
            String rejectedValue,
            String message
    ) {
    }

    /**
     * Non-blocking row-level warning surfaced to System Admin for post-import review.
     */
    public record ImportRowWarning(
            int rowNumber,
            String identifier,
            String field,
            String warningCode,
            String value,
            String message
    ) {
    }
}
