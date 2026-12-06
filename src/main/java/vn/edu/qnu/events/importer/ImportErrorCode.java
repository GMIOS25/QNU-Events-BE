package vn.edu.qnu.events.importer;

import org.springframework.http.HttpStatus;

/**
 * File-level import error codes (HTTP 4xx) and canonical row-level error/warning codes for student import.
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

    public static final String WARN_COHORT_CLASS_DIFF = "WARN_COHORT_CLASS_DIFF";
    public static final String WARN_STUDENT_ID_SPEC_DIFF = "WARN_STUDENT_ID_SPEC_DIFF";
    public static final String WARN_MISSING_INTAKE_PROGRAM = "WARN_MISSING_INTAKE_PROGRAM";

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
