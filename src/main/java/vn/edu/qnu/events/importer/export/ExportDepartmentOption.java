package vn.edu.qnu.events.importer.export;

import java.util.UUID;

/**
 * Read-only department option for event attendance export filtering (UC027 / QE-63).
 */
public record ExportDepartmentOption(
        UUID id,
        String code,
        String name
) {
}
