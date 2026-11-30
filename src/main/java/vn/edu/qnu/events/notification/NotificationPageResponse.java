package vn.edu.qnu.events.notification;

import java.util.List;

public record NotificationPageResponse(
        List<NotificationResponse> content,
        long totalElements,
        int totalPages,
        int size,
        int number,
        long unreadCount
) {
}
