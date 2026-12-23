package vn.edu.qnu.events.attendance;

import java.util.List;

/**
 * Payload batch cho endpoint đồng bộ ngoại tuyến {@code POST /api/v1/events/{id}/attendance/offline-sync}.
 */
public record OfflineSyncBatchRequest(
        List<OfflineSyncItemRequest> items
) {}
