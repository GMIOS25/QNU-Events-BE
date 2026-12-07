package vn.edu.qnu.events.importer;

import java.util.UUID;

/**
 * Validated intake program row ready for persistence or dry-run reporting.
 */
public record ValidatedIntakeProgramRow(
        int rowNumber,
        RowAction action,
        UUID id,
        String code,
        String name,
        short intakeNo,
        short startYear,
        String programLevelCode,
        String trainingModeCode,
        UUID departmentId,
        UUID specializationId
) {
    public enum RowAction {
        CREATE,
        UPDATE,
        UNCHANGED,
        SKIP
    }
}
