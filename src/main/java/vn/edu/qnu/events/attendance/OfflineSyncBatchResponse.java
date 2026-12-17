package vn.edu.qnu.events.attendance;

import java.util.List;

/**
 * Phản hồi batch cho endpoint đồng bộ ngoại tuyến {@code POST /api/v1/events/{id}/attendance/offline-sync}.
 */
public record OfflineSyncBatchResponse(
        List<OfflineSyncItemResult> results
) {}
