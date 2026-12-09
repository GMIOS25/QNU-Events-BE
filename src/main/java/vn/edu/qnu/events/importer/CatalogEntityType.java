package vn.edu.qnu.events.importer;

import java.util.List;

/**
 * Supported academic catalog entity types for UC026 CSV/XLSX imports and templates.
 */
public enum CatalogEntityType {
    DEPARTMENT(
            "DEPARTMENT",
            "qnu-departments-template",
            List.of("Departments", "Khoa", "DonVi")
    ),
    SPECIALIZATION(
            "SPECIALIZATION",
            "qnu-specializations-template",
            List.of("Specializations", "Nganh", "ChuyenNganh")
    ),
    INTAKE_PROGRAM(
            "INTAKE_PROGRAM",
            "qnu-intake-programs-template",
            List.of("IntakePrograms", "KhoaHoc", "CTDT")
    ),
    CLASS(
            "CLASS",
            "qnu-classes-template",
            List.of("Classes", "Lop", "LopSinhHoat")
    );

    private final String reportEntityType;
    private final String templateFilePrefix;
    private final List<String> preferredSheetNames;

    CatalogEntityType(String reportEntityType, String templateFilePrefix, List<String> preferredSheetNames) {
        this.reportEntityType = reportEntityType;
        this.templateFilePrefix = templateFilePrefix;
        this.preferredSheetNames = preferredSheetNames;
    }

    public String getReportEntityType() {
        return reportEntityType;
    }

    public String getTemplateFilePrefix() {
        return templateFilePrefix;
    }

    public List<String> getPreferredSheetNames() {
        return preferredSheetNames;
    }
}
