package vn.edu.qnu.events.attendance;

import java.util.Locale;

/**
 * Phương thức điểm danh được hỗ trợ trong batch đồng bộ ngoại tuyến (UC019 / QE-33).
 */
public enum OfflineSyncMethod {
    OFFLINE_QR,
    OFFLINE_GPS,
    EVIDENCE;

    public boolean isAutomaticMethod() {
        return this == OFFLINE_QR || this == OFFLINE_GPS;
    }

    public static OfflineSyncMethod parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OfflineSyncMethod.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
