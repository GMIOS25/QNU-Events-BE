package vn.edu.qnu.events.importer;

import java.util.UUID;

/**
 * Validated department row ready for persistence or dry-run reporting.
 */
public record ValidatedDepartmentRow(
        int rowNumber,
        RowAction action,
        UUID id,
        String code,
        String name,
        String rawName,
        UUID parentId,
        boolean isAcademicFaculty,
        boolean nameChanged
) {
    public enum RowAction {
        CREATE,
        UPDATE,
        UNCHANGED,
        SKIP
    }
}
