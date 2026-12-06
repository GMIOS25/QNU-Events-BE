package vn.edu.qnu.events.importer;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Validated and merged student record ready for persistence or dry-run reporting.
 */
public record ValidatedStudentRow(
        int rowNumber,
        RowAction action,
        UUID existingUserId,
        String studentCode,
        String fullName,
        UUID targetClassId,
        UUID previousClassId,
        boolean classTransferred,
        String resolvedQnuEmail,
        String targetUserStatus,
        boolean shouldLockActiveUser,
        String personalEmail,
        LocalDate birthDate,
        String gender,
        String idCard,
        Short studyStatusCode,
        Short intakeNo,
        String specializationCode,
        String departmentCode
) {
    public enum RowAction {
        CREATE,
        UPDATE,
        UNCHANGED,
        SKIP
    }
}
