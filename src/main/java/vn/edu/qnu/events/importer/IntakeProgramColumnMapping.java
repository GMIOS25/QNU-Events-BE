package vn.edu.qnu.events.importer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Resolves 24-column {@code khoahoc.csv} and 10-column template header aliases to canonical fields.
 */
public final class IntakeProgramColumnMapping {

    public enum Field {
        INTAKE_PROGRAM_CODE,
        INTAKE_PROGRAM_NAME,
        INTAKE_NO,
        START_YEAR,
        SPECIALIZATION_CODE,
        DEPARTMENT_CODE,
        PROGRAM_LEVEL_CODE,
        TRAINING_MODE_CODE,
        INTAKE_PROGRAM_ID,
        DEPARTMENT_NAME,
        DEPARTMENT_ID,
        SPECIALIZATION_ID
    }

    private static final Map<String, Field> HEADER_ALIASES = Map.ofEntries(
            Map.entry("intakeprogramcode", Field.INTAKE_PROGRAM_CODE),
            Map.entry("intake_program_code", Field.INTAKE_PROGRAM_CODE),
            Map.entry("program_code", Field.INTAKE_PROGRAM_CODE),
            Map.entry("ma_ctdt_khoa", Field.INTAKE_PROGRAM_CODE),
            Map.entry("code", Field.INTAKE_PROGRAM_CODE),
            Map.entry("intakeprogramname", Field.INTAKE_PROGRAM_NAME),
            Map.entry("intake_program_name", Field.INTAKE_PROGRAM_NAME),
            Map.entry("program_name", Field.INTAKE_PROGRAM_NAME),
            Map.entry("ten_ctdt", Field.INTAKE_PROGRAM_NAME),
            Map.entry("name", Field.INTAKE_PROGRAM_NAME),
            Map.entry("intakeno", Field.INTAKE_NO),
            Map.entry("intake_no", Field.INTAKE_NO),
            Map.entry("cohort_no", Field.INTAKE_NO),
            Map.entry("so_khoa", Field.INTAKE_NO),
            Map.entry("startyear", Field.START_YEAR),
            Map.entry("start_year", Field.START_YEAR),
            Map.entry("cohort_year", Field.START_YEAR),
            Map.entry("nam_nhap_hoc", Field.START_YEAR),
            Map.entry("specializationcode", Field.SPECIALIZATION_CODE),
            Map.entry("specialization_code", Field.SPECIALIZATION_CODE),
            Map.entry("ma_nganh", Field.SPECIALIZATION_CODE),
            Map.entry("departmentcode", Field.DEPARTMENT_CODE),
            Map.entry("department_code", Field.DEPARTMENT_CODE),
            Map.entry("ma_khoa", Field.DEPARTMENT_CODE),
            Map.entry("programlevelcode", Field.PROGRAM_LEVEL_CODE),
            Map.entry("program_level_code", Field.PROGRAM_LEVEL_CODE),
            Map.entry("graduate_level_code", Field.PROGRAM_LEVEL_CODE),
            Map.entry("ma_bac", Field.PROGRAM_LEVEL_CODE),
            Map.entry("trainingmodecode", Field.TRAINING_MODE_CODE),
            Map.entry("training_mode_code", Field.TRAINING_MODE_CODE),
            Map.entry("study_type_id", Field.TRAINING_MODE_CODE),
            Map.entry("ma_he", Field.TRAINING_MODE_CODE),
            Map.entry("intakeprogramid", Field.INTAKE_PROGRAM_ID),
            Map.entry("intake_program_id", Field.INTAKE_PROGRAM_ID),
            Map.entry("id", Field.INTAKE_PROGRAM_ID),
            Map.entry("departmentname", Field.DEPARTMENT_NAME),
            Map.entry("department_name", Field.DEPARTMENT_NAME),
            Map.entry("faculty_name", Field.DEPARTMENT_NAME),
            Map.entry("ten_khoa", Field.DEPARTMENT_NAME),
            Map.entry("departmentid", Field.DEPARTMENT_ID),
            Map.entry("department_id", Field.DEPARTMENT_ID),
            Map.entry("specializationid", Field.SPECIALIZATION_ID),
            Map.entry("specialization_id", Field.SPECIALIZATION_ID)
    );

    private final Map<Field, Integer> fieldIndices;

    private IntakeProgramColumnMapping(Map<Field, Integer> fieldIndices) {
        this.fieldIndices = Collections.unmodifiableMap(fieldIndices);
    }

    public static IntakeProgramColumnMapping resolve(List<String> rawHeaders) {
        Map<Field, Integer> indices = CatalogImportSupport.resolveHeaderIndices(rawHeaders, Field.class, HEADER_ALIASES);

        List<String> missingColumns = new ArrayList<>();
        if (!indices.containsKey(Field.INTAKE_PROGRAM_CODE)) {
            missingColumns.add("IntakeProgramCode");
        }
        if (!indices.containsKey(Field.INTAKE_PROGRAM_NAME)) {
            missingColumns.add("IntakeProgramName");
        }
        if (!indices.containsKey(Field.INTAKE_NO)) {
            missingColumns.add("IntakeNo");
        }
        if (!indices.containsKey(Field.SPECIALIZATION_CODE)) {
            missingColumns.add("SpecializationCode");
        }
        if (!indices.containsKey(Field.DEPARTMENT_CODE)) {
            missingColumns.add("DepartmentCode");
        }
        if (!missingColumns.isEmpty()) {
            throw CatalogImportSupport.missingRequiredColumnsException(missingColumns);
        }

        return new IntakeProgramColumnMapping(indices);
    }

    public boolean hasColumn(Field field) {
        return field != null && fieldIndices.containsKey(field);
    }

    public String rawValue(ParsedRow row, Field field) {
        return CatalogImportSupport.rawValue(row, fieldIndices, field);
    }
}
