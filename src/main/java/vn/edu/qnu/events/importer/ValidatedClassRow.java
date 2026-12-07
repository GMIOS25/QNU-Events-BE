package vn.edu.qnu.events.importer;

import java.util.UUID;

/**
 * Validated administrative class row ready for JDBC persistence into {@code org_class} or dry-run preview.
 */
public record ValidatedClassRow(
        int rowNumber,
        RowAction action,
        UUID id,
        String code,
        String name,
        String facultyName,
        short cohortYear,
        UUID departmentId,
        UUID specializationId,
        boolean hierarchyChanged,
        UUID previousDepartmentId,
        UUID previousSpecializationId
) {
    public enum RowAction {
        CREATE,
        UPDATE,
        UNCHANGED,
        SKIP
    }
}
