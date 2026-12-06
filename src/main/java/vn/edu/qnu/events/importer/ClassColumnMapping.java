package vn.edu.qnu.events.importer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Resolves 18-column {@code lop.csv} and 8-column standard class template header aliases.
 */
public final class ClassColumnMapping {

    public enum Field {
        CLASS_STUDENT_NAME,
        CLASS_CODE,
        CLASS_ID,
        DEPARTMENT_CODE,
        DEPARTMENT_ID,
        FACULTY_NAME,
        SPECIALIZATION_CODE,
        INFERRED_SPECIALIZATION_CODE,
        SPECIALIZATION_ID,
        INTAKE_NO,
        CLASS_SECTION,
        MATCH_METHOD,
        NEEDS_REVIEW
    }

    private static final Map<String, Field> HEADER_ALIASES = Map.ofEntries(
            Map.entry("classstudentname", Field.CLASS_STUDENT_NAME),
            Map.entry("class_name", Field.CLASS_STUDENT_NAME),
            Map.entry("classname", Field.CLASS_STUDENT_NAME),
            Map.entry("name", Field.CLASS_STUDENT_NAME),
            Map.entry("ten_lop", Field.CLASS_STUDENT_NAME),
            Map.entry("classcode", Field.CLASS_CODE),
            Map.entry("class_code", Field.CLASS_CODE),
            Map.entry("code", Field.CLASS_CODE),
            Map.entry("ma_lop", Field.CLASS_CODE),
            Map.entry("classid", Field.CLASS_ID),
            Map.entry("class_id", Field.CLASS_ID),
            Map.entry("id", Field.CLASS_ID),
            Map.entry("departmentcode", Field.DEPARTMENT_CODE),
            Map.entry("department_code", Field.DEPARTMENT_CODE),
            Map.entry("ma_khoa", Field.DEPARTMENT_CODE),
            Map.entry("departmentid", Field.DEPARTMENT_ID),
            Map.entry("department_id", Field.DEPARTMENT_ID),
            Map.entry("facultyname", Field.FACULTY_NAME),
            Map.entry("faculty_name", Field.FACULTY_NAME),
            Map.entry("departmentname", Field.FACULTY_NAME),
            Map.entry("department_name", Field.FACULTY_NAME),
            Map.entry("ten_khoa", Field.FACULTY_NAME),
            Map.entry("specializationcode", Field.SPECIALIZATION_CODE),
            Map.entry("specialization_code", Field.SPECIALIZATION_CODE),
            Map.entry("ma_nganh", Field.SPECIALIZATION_CODE),
            Map.entry("inferredspecializationcode", Field.INFERRED_SPECIALIZATION_CODE),
            Map.entry("inferred_specialization_code", Field.INFERRED_SPECIALIZATION_CODE),
            Map.entry("specializationid", Field.SPECIALIZATION_ID),
            Map.entry("specialization_id", Field.SPECIALIZATION_ID),
            Map.entry("intakeno", Field.INTAKE_NO),
            Map.entry("intake_no", Field.INTAKE_NO),
            Map.entry("so_khoa", Field.INTAKE_NO),
            Map.entry("classsection", Field.CLASS_SECTION),
            Map.entry("class_section", Field.CLASS_SECTION),
            Map.entry("phan_ban", Field.CLASS_SECTION),
            Map.entry("matchmethod", Field.MATCH_METHOD),
            Map.entry("match_method", Field.MATCH_METHOD),
            Map.entry("needsreview", Field.NEEDS_REVIEW),
            Map.entry("needs_review", Field.NEEDS_REVIEW)
    );

    private final Map<Field, Integer> fieldIndices;

    private ClassColumnMapping(Map<Field, Integer> fieldIndices) {
        this.fieldIndices = Collections.unmodifiableMap(fieldIndices);
    }

    public static ClassColumnMapping resolve(List<String> rawHeaders) {
        Map<Field, Integer> indices = CatalogImportSupport.resolveHeaderIndices(rawHeaders, Field.class, HEADER_ALIASES);

        List<String> missingColumns = new ArrayList<>();
        if (!indices.containsKey(Field.CLASS_STUDENT_NAME)) {
            missingColumns.add("ClassStudentName");
        }
        if (!indices.containsKey(Field.INTAKE_NO)) {
            missingColumns.add("IntakeNo");
        }
        if (!indices.containsKey(Field.DEPARTMENT_CODE)
                && !indices.containsKey(Field.DEPARTMENT_ID)
                && !indices.containsKey(Field.FACULTY_NAME)) {
            missingColumns.add("DepartmentCode/FacultyName");
        }
        if (!indices.containsKey(Field.SPECIALIZATION_CODE)
                && !indices.containsKey(Field.INFERRED_SPECIALIZATION_CODE)) {
            missingColumns.add("SpecializationCode");
        }
        if (!missingColumns.isEmpty()) {
            throw CatalogImportSupport.missingRequiredColumnsException(missingColumns);
        }

        return new ClassColumnMapping(indices);
    }

    public boolean hasColumn(Field field) {
        return field != null && fieldIndices.containsKey(field);
    }

    public String rawValue(ParsedRow row, Field field) {
        return CatalogImportSupport.rawValue(row, fieldIndices, field);
    }
}
