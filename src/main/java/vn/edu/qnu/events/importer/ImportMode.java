package vn.edu.qnu.events.importer;

import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.util.Locale;

/**
 * Duplicate handling policy when importing student records against existing database rows.
 */
public enum ImportMode {
    UPSERT,
    CREATE_ONLY,
    SKIP_EXISTING;

    /**
     * Parses a raw request parameter into {@link ImportMode}, defaulting blank/null values to {@link #UPSERT}.
     */
    public static ImportMode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return UPSERT;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (ImportMode mode : values()) {
            if (mode.name().equals(normalized)) {
                return mode;
            }
        }
        throw new ApiException(ErrorCode.VALIDATION_FAILED, "Giá trị importMode không hợp lệ: " + raw);
    }
}
