package vn.edu.qnu.events.importer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Resolves 19-column {@code nganh.csv} and reduced 7-column specialization template header aliases.
 */
public final class SpecializationColumnMapping {

    public enum Field {
        SPECIALIZATION_CODE,
        SPECIALIZATION_NAME,
        DEPARTMENT_CODE,
        DEPARTMENT_ID,
        SPECIALIZATION_ID,
        PARENT_SPECIALIZATION_ID,
        ABBREVIATION,
        ENGLISH_NAME,
        IS_ACTIVE
    }

    private static final Map<String, Field> HEADER_ALIASES = Map.ofEntries(
            Map.entry("specializationcode", Field.SPECIALIZATION_CODE),
            Map.entry("specialization_code", Field.SPECIALIZATION_CODE),
            Map.entry("code", Field.SPECIALIZATION_CODE),
            Map.entry("major_code", Field.SPECIALIZATION_CODE),
            Map.entry("ma_nganh", Field.SPECIALIZATION_CODE),
            Map.entry("specializationname", Field.SPECIALIZATION_NAME),
            Map.entry("specialization_name", Field.SPECIALIZATION_NAME),
            Map.entry("name", Field.SPECIALIZATION_NAME),
            Map.entry("major_name", Field.SPECIALIZATION_NAME),
            Map.entry("ten_nganh", Field.SPECIALIZATION_NAME),
            Map.entry("departmentcode", Field.DEPARTMENT_CODE),
            Map.entry("department_code", Field.DEPARTMENT_CODE),
            Map.entry("ma_khoa", Field.DEPARTMENT_CODE),
            Map.entry("departmentid", Field.DEPARTMENT_ID),
            Map.entry("department_id", Field.DEPARTMENT_ID),
            Map.entry("specializationid", Field.SPECIALIZATION_ID),
            Map.entry("specialization_id", Field.SPECIALIZATION_ID),
            Map.entry("id", Field.SPECIALIZATION_ID),
            Map.entry("major_id", Field.SPECIALIZATION_ID),
            Map.entry("parentspecializationid", Field.PARENT_SPECIALIZATION_ID),
            Map.entry("parent_specialization_id", Field.PARENT_SPECIALIZATION_ID),
            Map.entry("parent_specialization_code", Field.PARENT_SPECIALIZATION_ID),
            Map.entry("parent_id", Field.PARENT_SPECIALIZATION_ID),
            Map.entry("parent_code", Field.PARENT_SPECIALIZATION_ID),
            Map.entry("abbreviation", Field.ABBREVIATION),
            Map.entry("ten_viet_tat", Field.ABBREVIATION),
            Map.entry("englishname", Field.ENGLISH_NAME),
            Map.entry("english_name", Field.ENGLISH_NAME),
            Map.entry("isactive", Field.IS_ACTIVE),
            Map.entry("is_active", Field.IS_ACTIVE),
            Map.entry("active", Field.IS_ACTIVE)
    );

    private final Map<Field, Integer> fieldIndices;

    private SpecializationColumnMapping(Map<Field, Integer> fieldIndices) {
        this.fieldIndices = Collections.unmodifiableMap(fieldIndices);
    }

    public static SpecializationColumnMapping resolve(List<String> rawHeaders) {
        Map<Field, Integer> indices = CatalogImportSupport.resolveHeaderIndices(rawHeaders, Field.class, HEADER_ALIASES);

        List<String> missingColumns = new ArrayList<>();
        if (!indices.containsKey(Field.SPECIALIZATION_CODE)) {
            missingColumns.add("SpecializationCode");
        }
        if (!indices.containsKey(Field.SPECIALIZATION_NAME)) {
            missingColumns.add("SpecializationName");
        }
        if (!indices.containsKey(Field.DEPARTMENT_CODE) && !indices.containsKey(Field.DEPARTMENT_ID)) {
            missingColumns.add("DepartmentCode/DepartmentId");
        }
        if (!missingColumns.isEmpty()) {
            throw CatalogImportSupport.missingRequiredColumnsException(missingColumns);
        }

        return new SpecializationColumnMapping(indices);
    }

    public boolean hasColumn(Field field) {
        return field != null && fieldIndices.containsKey(field);
    }

    public String rawValue(ParsedRow row, Field field) {
        return CatalogImportSupport.rawValue(row, fieldIndices, field);
    }
}
