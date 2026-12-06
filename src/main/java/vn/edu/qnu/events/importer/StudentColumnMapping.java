package vn.edu.qnu.events.importer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Resolves Profile A (45-column QNU export) and Profile B (standard template) header aliases
 * to canonical student import fields.
 */
public final class StudentColumnMapping {

    public enum Field {
        STUDENT_ID,
        STUDENT_NAME,
        LAST_NAME,
        FIRST_NAME,
        CLASS_ID,
        CLASS_NAME,
        DEPARTMENT_CODE,
        DEPARTMENT_NAME,
        SPECIALIZATION_CODE,
        INTAKE_NO,
        PERSONAL_EMAIL,
        BIRTH_DAY,
        GENDERS,
        GENDER_BOOL,
        ID_CARD,
        STUDY_STATUS_ID,
        QNU_EMAIL,
        INTAKE_PROGRAM_ID,
        DATA_ISSUES
    }

    private static final Map<String, Field> HEADER_ALIASES = Map.ofEntries(
            Map.entry("studentid", Field.STUDENT_ID),
            Map.entry("student_code", Field.STUDENT_ID),
            Map.entry("mssv", Field.STUDENT_ID),
            Map.entry("studentname", Field.STUDENT_NAME),
            Map.entry("full_name", Field.STUDENT_NAME),
            Map.entry("ho_ten", Field.STUDENT_NAME),
            Map.entry("lastname", Field.LAST_NAME),
            Map.entry("ho_dem", Field.LAST_NAME),
            Map.entry("ho", Field.LAST_NAME),
            Map.entry("firstname", Field.FIRST_NAME),
            Map.entry("ten", Field.FIRST_NAME),
            Map.entry("classid", Field.CLASS_ID),
            Map.entry("class_id", Field.CLASS_ID),
            Map.entry("classstudentname", Field.CLASS_NAME),
            Map.entry("class_name", Field.CLASS_NAME),
            Map.entry("class_code", Field.CLASS_NAME),
            Map.entry("ten_lop", Field.CLASS_NAME),
            Map.entry("ma_lop", Field.CLASS_NAME),
            Map.entry("departmentcode", Field.DEPARTMENT_CODE),
            Map.entry("department_code", Field.DEPARTMENT_CODE),
            Map.entry("ma_khoa", Field.DEPARTMENT_CODE),
            Map.entry("departmentname", Field.DEPARTMENT_NAME),
            Map.entry("department_name", Field.DEPARTMENT_NAME),
            Map.entry("faculty_name", Field.DEPARTMENT_NAME),
            Map.entry("ten_khoa", Field.DEPARTMENT_NAME),
            Map.entry("specializationcode", Field.SPECIALIZATION_CODE),
            Map.entry("specialization_code", Field.SPECIALIZATION_CODE),
            Map.entry("ma_nganh", Field.SPECIALIZATION_CODE),
            Map.entry("intakeno", Field.INTAKE_NO),
            Map.entry("intake_no", Field.INTAKE_NO),
            Map.entry("cohort", Field.INTAKE_NO),
            Map.entry("khoa_hoc", Field.INTAKE_NO),
            Map.entry("email", Field.PERSONAL_EMAIL),
            Map.entry("personal_email", Field.PERSONAL_EMAIL),
            Map.entry("birthday", Field.BIRTH_DAY),
            Map.entry("birth_day", Field.BIRTH_DAY),
            Map.entry("birth_date", Field.BIRTH_DAY),
            Map.entry("ngay_sinh", Field.BIRTH_DAY),
            Map.entry("genders", Field.GENDERS),
            Map.entry("gender_text", Field.GENDERS),
            Map.entry("gioi_tinh", Field.GENDERS),
            Map.entry("gender", Field.GENDER_BOOL),
            Map.entry("idcard", Field.ID_CARD),
            Map.entry("id_card", Field.ID_CARD),
            Map.entry("cccd", Field.ID_CARD),
            Map.entry("cmnd", Field.ID_CARD),
            Map.entry("studystatusid", Field.STUDY_STATUS_ID),
            Map.entry("study_status_id", Field.STUDY_STATUS_ID),
            Map.entry("status", Field.STUDY_STATUS_ID),
            Map.entry("qnuemail", Field.QNU_EMAIL),
            Map.entry("qnu_email", Field.QNU_EMAIL),
            Map.entry("school_email", Field.QNU_EMAIL),
            Map.entry("intakeprogramid", Field.INTAKE_PROGRAM_ID),
            Map.entry("intake_program_id", Field.INTAKE_PROGRAM_ID),
            Map.entry("dataissues", Field.DATA_ISSUES),
            Map.entry("data_issues", Field.DATA_ISSUES)
    );

    private final Map<Field, Integer> fieldIndices;

    private StudentColumnMapping(Map<Field, Integer> fieldIndices) {
        this.fieldIndices = Collections.unmodifiableMap(fieldIndices);
    }

    /**
     * Resolves header names case-insensitively after stripping UTF-8 BOM and surrounding whitespace.
     * Throws {@link ImportFileException} with {@link ImportErrorCode#FILE_MISSING_REQUIRED_COLUMNS}
     * when mandatory columns are absent.
     */
    public static StudentColumnMapping resolve(List<String> rawHeaders) {
        Map<Field, Integer> indices = new EnumMap<>(Field.class);
        if (rawHeaders != null) {
            for (int i = 0; i < rawHeaders.size(); i++) {
                String normalized = normalizeHeader(rawHeaders.get(i));
                if (normalized.isEmpty()) {
                    continue;
                }
                Field mapped = HEADER_ALIASES.get(normalized);
                if (mapped != null) {
                    indices.putIfAbsent(mapped, i);
                }
            }
        }

        List<String> missingColumns = new ArrayList<>();
        if (!indices.containsKey(Field.STUDENT_ID)) {
            missingColumns.add("StudentID");
        }
        boolean hasName = indices.containsKey(Field.STUDENT_NAME)
                || (indices.containsKey(Field.LAST_NAME) && indices.containsKey(Field.FIRST_NAME));
        if (!hasName) {
            missingColumns.add("StudentName");
        }
        boolean hasClass = indices.containsKey(Field.CLASS_ID) || indices.containsKey(Field.CLASS_NAME);
        if (!hasClass) {
            missingColumns.add("ClassId/ClassStudentName");
        }

        if (!missingColumns.isEmpty()) {
            throw new ImportFileException(
                    ImportErrorCode.FILE_MISSING_REQUIRED_COLUMNS,
                    "Tệp thiếu cột bắt buộc: " + String.join(", ", missingColumns) + ".",
                    Map.of("missingColumns", List.copyOf(missingColumns))
            );
        }

        return new StudentColumnMapping(indices);
    }

    public Optional<Integer> indexOf(Field field) {
        return field == null ? Optional.empty() : Optional.ofNullable(fieldIndices.get(field));
    }

    public boolean hasColumn(Field field) {
        return field != null && fieldIndices.containsKey(field);
    }

    /**
     * Returns the raw cell value for {@code field} without trimming, or {@code ""} if absent/out of bounds.
     */
    public String rawValue(ParsedRow row, Field field) {
        if (row == null || field == null) {
            return "";
        }
        Integer idx = fieldIndices.get(field);
        if (idx == null) {
            return "";
        }
        List<String> values = row.rawValues();
        if (idx < 0 || idx >= values.size()) {
            return "";
        }
        String value = values.get(idx);
        return value != null ? value : "";
    }

    private static String normalizeHeader(String rawHeader) {
        if (rawHeader == null) {
            return "";
        }
        return rawHeader.replace("\uFEFF", "").trim().toLowerCase(Locale.ROOT);
    }
}
