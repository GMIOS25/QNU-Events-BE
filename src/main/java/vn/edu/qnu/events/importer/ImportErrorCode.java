package vn.edu.qnu.events.importer;

import org.springframework.http.HttpStatus;

/**
 * File-level import error codes (HTTP 4xx) and canonical row-level error/warning codes
 * for student and academic catalog imports.
 */
public enum ImportErrorCode {
    FILE_EMPTY(HttpStatus.BAD_REQUEST, "Tệp tải lên rỗng hoặc không có dòng dữ liệu."),
    FILE_INVALID_ENCODING(HttpStatus.BAD_REQUEST, "Tệp CSV không đúng bảng mã UTF-8."),
    FILE_MALFORMED_CSV(HttpStatus.BAD_REQUEST, "Cấu trúc tệp CSV không hợp lệ."),
    FILE_CORRUPTED(HttpStatus.BAD_REQUEST, "Tệp Excel bị hỏng hoặc không thể đọc."),
    FILE_MISSING_REQUIRED_COLUMNS(HttpStatus.BAD_REQUEST, "Tệp thiếu cột bắt buộc."),
    FILE_TOO_LARGE(HttpStatus.valueOf(413), "Kích thước tệp vượt quá giới hạn 10MB."),
    FILE_UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Định dạng tệp không được hỗ trợ. Chỉ chấp nhận .csv hoặc .xlsx."),
    FILE_ROW_LIMIT_EXCEEDED(HttpStatus.valueOf(422), "Số dòng dữ liệu vượt quá giới hạn tối đa 10.000 dòng.");

    public static final String ROW_MISSING_REQUIRED_FIELD = "ROW_MISSING_REQUIRED_FIELD";
    public static final String ROW_INVALID_STUDENT_ID_FORMAT = "ROW_INVALID_STUDENT_ID_FORMAT";
    public static final String ROW_DUPLICATE_STUDENT_ID_IN_FILE = "ROW_DUPLICATE_STUDENT_ID_IN_FILE";
    public static final String ROW_STUDENT_ALREADY_EXISTS = "ROW_STUDENT_ALREADY_EXISTS";
    public static final String ROW_FIELD_TOO_LONG = "ROW_FIELD_TOO_LONG";
    public static final String ROW_INVALID_STUDENT_NAME = "ROW_INVALID_STUDENT_NAME";
    public static final String ROW_MISSING_CLASS_REFERENCE = "ROW_MISSING_CLASS_REFERENCE";
    public static final String ROW_INVALID_UUID_FORMAT = "ROW_INVALID_UUID_FORMAT";
    public static final String ROW_CLASS_NOT_FOUND = "ROW_CLASS_NOT_FOUND";
    public static final String ROW_CLASS_ID_NAME_MISMATCH = "ROW_CLASS_ID_NAME_MISMATCH";
    public static final String ROW_DEPARTMENT_CLASS_MISMATCH = "ROW_DEPARTMENT_CLASS_MISMATCH";
    public static final String ROW_SPECIALIZATION_CLASS_MISMATCH = "ROW_SPECIALIZATION_CLASS_MISMATCH";
    public static final String ROW_CLASS_CHANGE_REQUIRES_CONFIRMATION = "ROW_CLASS_CHANGE_REQUIRES_CONFIRMATION";
    public static final String ROW_INVALID_EMAIL = "ROW_INVALID_EMAIL";
    public static final String ROW_DUPLICATE_QNU_EMAIL = "ROW_DUPLICATE_QNU_EMAIL";
    public static final String ROW_INVALID_BIRTH_DATE = "ROW_INVALID_BIRTH_DATE";
    public static final String ROW_INVALID_STUDY_STATUS = "ROW_INVALID_STUDY_STATUS";
    public static final String ROW_FORMULA_INJECTION_DETECTED = "ROW_FORMULA_INJECTION_DETECTED";
    public static final String ROW_DUPLICATE_LOGIN_ID = "ROW_DUPLICATE_LOGIN_ID";
    public static final String ROW_INVALID_FIELD_FORMAT = "ROW_INVALID_FIELD_FORMAT";

    // Academic catalog (Department, Specialization, IntakeProgram, Class) row-level codes
    public static final String ROW_ALREADY_EXISTS = "ROW_ALREADY_EXISTS";
    public static final String ROW_INVALID_CODE_FORMAT = "ROW_INVALID_CODE_FORMAT";
    public static final String ROW_DUPLICATE_CODE_IN_FILE = "ROW_DUPLICATE_CODE_IN_FILE";
    public static final String ROW_DUPLICATE_UUID_CONFLICT = "ROW_DUPLICATE_UUID_CONFLICT";
    public static final String ROW_PARENT_NOT_FOUND = "ROW_PARENT_NOT_FOUND";
    public static final String ROW_CIRCULAR_PARENT_REFERENCE = "ROW_CIRCULAR_PARENT_REFERENCE";
    public static final String ROW_INVALID_SPEC_CODE_FORMAT = "ROW_INVALID_SPEC_CODE_FORMAT";
    public static final String ROW_DEPARTMENT_NOT_FOUND = "ROW_DEPARTMENT_NOT_FOUND";
    public static final String ROW_DEPARTMENT_ID_CODE_MISMATCH = "ROW_DEPARTMENT_ID_CODE_MISMATCH";
    public static final String ROW_ORG_HIERARCHY_CHANGE_BLOCKED = "ROW_ORG_HIERARCHY_CHANGE_BLOCKED";
    public static final String ROW_INVALID_PROGRAM_CODE_FORMAT = "ROW_INVALID_PROGRAM_CODE_FORMAT";
    public static final String ROW_PROGRAM_CODE_SPEC_MISMATCH = "ROW_PROGRAM_CODE_SPEC_MISMATCH";
    public static final String ROW_PROGRAM_CODE_INTAKE_MISMATCH = "ROW_PROGRAM_CODE_INTAKE_MISMATCH";
    public static final String ROW_INVALID_INTAKE_NO = "ROW_INVALID_INTAKE_NO";
    public static final String ROW_INVALID_START_YEAR = "ROW_INVALID_START_YEAR";
    public static final String ROW_SPECIALIZATION_NOT_FOUND = "ROW_SPECIALIZATION_NOT_FOUND";
    public static final String ROW_DEPARTMENT_SPEC_MISMATCH = "ROW_DEPARTMENT_SPEC_MISMATCH";
    public static final String ROW_CLASS_CODE_TOO_LONG = "ROW_CLASS_CODE_TOO_LONG";
    public static final String ROW_DUPLICATE_CLASS_IN_FILE = "ROW_DUPLICATE_CLASS_IN_FILE";
    public static final String ROW_UNRESOLVED_SPECIALIZATION = "ROW_UNRESOLVED_SPECIALIZATION";
    public static final String ROW_CLASS_HIERARCHY_LOCKED = "ROW_CLASS_HIERARCHY_LOCKED";

    public static final String WARN_COHORT_CLASS_DIFF = "WARN_COHORT_CLASS_DIFF";
    public static final String WARN_STUDENT_ID_SPEC_DIFF = "WARN_STUDENT_ID_SPEC_DIFF";
    public static final String WARN_MISSING_INTAKE_PROGRAM = "WARN_MISSING_INTAKE_PROGRAM";
    public static final String WARN_EXTERNAL_PARENT_GROUP = "WARN_EXTERNAL_PARENT_GROUP";
    public static final String WARN_CLASS_NAME_SPELLING_DIFF = "WARN_CLASS_NAME_SPELLING_DIFF";

    private final HttpStatus httpStatus;
    private final String defaultMessage;

    ImportErrorCode(HttpStatus httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
