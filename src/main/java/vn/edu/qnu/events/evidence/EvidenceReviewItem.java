package vn.edu.qnu.events.evidence;

import java.time.Instant;
import java.util.UUID;

/**
 * Projection DTO representing an attendance evidence record in the BCS review queue
 * and decision responses ({@code QE-43} / {@code UC020}).
 *
 * <p>Deliberately omits {@code storageKey}, filesystem paths, and personal contact fields
 * to comply with {@code NFR-SEC-007} and {@code sprint2-contract.md} §5.
 */
public record EvidenceReviewItem(
        UUID id,
        UUID attendanceId,
        UUID eventId,
        String eventTitle,
        UUID studentId,
        String studentCode,
        String studentFullName,
        UUID classId,
        String classCode,
        String className,
        UUID submittedById,
        String submittedByStudentCode,
        String submittedByFullName,
        boolean isProxy,
        String method,
        String status,
        String mimeType,
        int fileSizeBytes,
        Instant submittedAt,
        UUID reviewedById,
        String reviewedByFullName,
        Instant reviewedAt,
        String rejectionReason
) {
}
