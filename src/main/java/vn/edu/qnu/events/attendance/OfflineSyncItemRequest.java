package vn.edu.qnu.events.attendance;

import java.time.Instant;

/**
 * Một bản ghi điểm danh ngoại tuyến trong batch đồng bộ {@code POST /api/v1/events/{id}/attendance/offline-sync}.
 */
public record OfflineSyncItemRequest(
        String clientAttemptId,
        String payloadSha256,
        String method,
        Instant capturedAt,
        String token,
        Double latitude,
        Double longitude,
        Double accuracyMeters,
        String fileRef
) {
    public OfflineSyncItemRequest(
            String clientAttemptId,
            String payloadSha256,
            String method,
            Instant capturedAt,
            String token,
            Double latitude,
            Double longitude,
            Double accuracyMeters
    ) {
        this(clientAttemptId, payloadSha256, method, capturedAt, token, latitude, longitude, accuracyMeters, null);
    }
}
