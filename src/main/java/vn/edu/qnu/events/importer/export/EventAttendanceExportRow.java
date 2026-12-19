package vn.edu.qnu.events.importer.export;

import java.time.Instant;

/**
 * Approved non-sensitive attendance projection row for CSV/XLSX export.
 */
public record EventAttendanceExportRow(
        String studentCode,
        String fullName,
        String classCode,
        String className,
        String departmentName,
        String registrationStatus,
        Instant registeredAt,
        String attendanceStatus,
        String attendanceMethod,
        Instant attendanceAt
) {
}
