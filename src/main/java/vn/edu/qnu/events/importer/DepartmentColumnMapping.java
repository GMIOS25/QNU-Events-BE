package vn.edu.qnu.events.importer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Resolves {@code khoa.csv} and standard department template header aliases to canonical fields.
 */
public final class DepartmentColumnMapping {

    public enum Field {
        DEPARTMENT_CODE,
        DEPARTMENT_ID,
        DEPARTMENT_NAME,
        PARENT_CODE,
        PARENT_ID,
        IS_ACADEMIC_FACULTY
    }

    private static final Map<String, Field> HEADER_ALIASES = Map.ofEntries(
            Map.entry("departmentcode", Field.DEPARTMENT_CODE),
            Map.entry("department_code", Field.DEPARTMENT_CODE),
            Map.entry("code", Field.DEPARTMENT_CODE),
            Map.entry("faculty_code", Field.DEPARTMENT_CODE),
            Map.entry("ma_khoa", Field.DEPARTMENT_CODE),
            Map.entry("departmentid", Field.DEPARTMENT_ID),
            Map.entry("department_id", Field.DEPARTMENT_ID),
            Map.entry("id", Field.DEPARTMENT_ID),
            Map.entry("faculty_id", Field.DEPARTMENT_ID),
            Map.entry("departmentname", Field.DEPARTMENT_NAME),
            Map.entry("department_name", Field.DEPARTMENT_NAME),
            Map.entry("name", Field.DEPARTMENT_NAME),
            Map.entry("faculty_name", Field.DEPARTMENT_NAME),
            Map.entry("ten_khoa", Field.DEPARTMENT_NAME),
            Map.entry("parent", Field.PARENT_CODE),
            Map.entry("parent_code", Field.PARENT_CODE),
            Map.entry("parentcode", Field.PARENT_CODE),
            Map.entry("ma_don_vi_cha", Field.PARENT_CODE),
            Map.entry("parentid", Field.PARENT_ID),
            Map.entry("parent_id", Field.PARENT_ID),
            Map.entry("isacademicfaculty", Field.IS_ACADEMIC_FACULTY),
            Map.entry("is_academic_faculty", Field.IS_ACADEMIC_FACULTY),
            Map.entry("academic_faculty", Field.IS_ACADEMIC_FACULTY)
    );

    private final Map<Field, Integer> fieldIndices;

    private DepartmentColumnMapping(Map<Field, Integer> fieldIndices) {
        this.fieldIndices = Collections.unmodifiableMap(fieldIndices);
    }

    public static DepartmentColumnMapping resolve(List<String> rawHeaders) {
        Map<Field, Integer> indices = CatalogImportSupport.resolveHeaderIndices(rawHeaders, Field.class, HEADER_ALIASES);

        List<String> missingColumns = new ArrayList<>();
        if (!indices.containsKey(Field.DEPARTMENT_CODE)) {
            missingColumns.add("DepartmentCode");
        }
        if (!indices.containsKey(Field.DEPARTMENT_NAME)) {
            missingColumns.add("DepartmentName");
        }
        if (!missingColumns.isEmpty()) {
            throw CatalogImportSupport.missingRequiredColumnsException(missingColumns);
        }

        return new DepartmentColumnMapping(indices);
    }

    public boolean hasColumn(Field field) {
        return field != null && fieldIndices.containsKey(field);
    }

    public String rawValue(ParsedRow row, Field field) {
        return CatalogImportSupport.rawValue(row, fieldIndices, field);
    }
}
