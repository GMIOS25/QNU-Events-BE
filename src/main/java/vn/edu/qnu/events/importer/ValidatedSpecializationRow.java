package vn.edu.qnu.events.importer;

import java.util.UUID;

/**
 * Validated specialization row ready for persistence or dry-run reporting.
 */
public record ValidatedSpecializationRow(
        int rowNumber,
        RowAction action,
        UUID id,
        String code,
        String name,
        String abbreviation,
        String englishName,
        UUID departmentId,
        UUID parentId,
        UUID externalGroupId,
        boolean isActive,
        boolean hierarchyChanged,
        UUID previousDepartmentId
) {
    public enum RowAction {
        CREATE,
        UPDATE,
        UNCHANGED,
        SKIP
    }
}
