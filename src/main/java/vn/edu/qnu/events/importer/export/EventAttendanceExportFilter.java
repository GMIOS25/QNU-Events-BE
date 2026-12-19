package vn.edu.qnu.events.importer.export;

import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Validated server-side filter parameters for event attendance export (UC027 / QE-63).
 */
public record EventAttendanceExportFilter(
        ExportFormat format,
        RegistrationStatus status,
        AttendanceStatusFilter attendance,
        AttendanceMethodFilter method,
        UUID classId,
        UUID departmentId,
        String keyword
) {

    public static final int MAX_KEYWORD_LENGTH = 200;

    public enum AttendanceStatusFilter {
        ACCEPTED,
        PENDING,
        REJECTED,
        NOT_CHECKED_IN
    }

    public enum AttendanceMethodFilter {
        DYNAMIC_QR,
        GPS,
        EVIDENCE,
        PROXY_EVIDENCE,
        OFFLINE_QR,
        OFFLINE_GPS
    }

    /**
     * Parses and validates raw query parameters, aggregating all invalid fields into
     * {@code VALIDATION_FAILED} {@code details.fields}.
     */
    public static EventAttendanceExportFilter parseAndValidate(
            String formatRaw,
            String statusRaw,
            String attendanceRaw,
            String methodRaw,
            String classIdRaw,
            String departmentIdRaw,
            String qRaw
    ) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();

        ExportFormat format = ExportFormat.parseOptional(formatRaw).orElse(null);
        if (format == null) {
            fieldErrors.put("format", "Định dạng xuất chỉ hỗ trợ 'csv' hoặc 'xlsx'.");
        }

        RegistrationStatus status = parseEnum(
                statusRaw,
                RegistrationStatus.class,
                "status",
                "Trạng thái đăng ký phải là REGISTERED, WAITING_LIST, CANCELLED hoặc NO_SHOW.",
                fieldErrors
        );
        AttendanceStatusFilter attendance = parseEnum(
                attendanceRaw,
                AttendanceStatusFilter.class,
                "attendance",
                "Trạng thái điểm danh phải là ACCEPTED, PENDING, REJECTED hoặc NOT_CHECKED_IN.",
                fieldErrors
        );
        AttendanceMethodFilter method = parseEnum(
                methodRaw,
                AttendanceMethodFilter.class,
                "method",
                "Phương thức điểm danh không hợp lệ.",
                fieldErrors
        );
        UUID classId = parseUuid(classIdRaw, "classId", "Mã lớp không đúng định dạng UUID.", fieldErrors);
        UUID departmentId = parseUuid(departmentIdRaw, "departmentId", "Mã khoa không đúng định dạng UUID.", fieldErrors);

        String keyword = null;
        if (qRaw != null) {
            String trimmed = qRaw.trim();
            if (!trimmed.isEmpty()) {
                if (trimmed.length() > MAX_KEYWORD_LENGTH) {
                    fieldErrors.put("q", "Từ khóa tìm kiếm tối đa 200 ký tự.");
                } else {
                    keyword = trimmed;
                }
            }
        }

        if (!fieldErrors.isEmpty()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Tham số xuất báo cáo không hợp lệ.",
                    Map.of("fields", Map.copyOf(fieldErrors))
            );
        }

        return new EventAttendanceExportFilter(format, status, attendance, method, classId, departmentId, keyword);
    }

    /**
     * Builds an audit-safe metadata map without storing raw user search text.
     */
    public Map<String, Object> toAuditFilterMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        if (status != null) {
            map.put("status", status.name());
        }
        if (attendance != null) {
            map.put("attendance", attendance.name());
        }
        if (method != null) {
            map.put("method", method.name());
        }
        if (classId != null) {
            map.put("classId", classId.toString());
        }
        if (departmentId != null) {
            map.put("departmentId", departmentId.toString());
        }
        if (keyword != null) {
            map.put("hasKeyword", true);
        }
        return Collections.unmodifiableMap(map);
    }

    private static <E extends Enum<E>> E parseEnum(
            String raw,
            Class<E> enumType,
            String field,
            String message,
            Map<String, String> fieldErrors
    ) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            fieldErrors.put(field, message);
            return null;
        }
    }

    private static UUID parseUuid(
            String raw,
            String field,
            String message,
            Map<String, String> fieldErrors
    ) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            fieldErrors.put(field, message);
            return null;
        }
    }
}
