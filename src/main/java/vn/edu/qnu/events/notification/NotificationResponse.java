package vn.edu.qnu.events.notification;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record NotificationResponse(
        UUID id,
        String type,
        String title,
        String body,
        Map<String, Object> payload,
        Instant readAt,
        Instant createdAt
) {
    public static NotificationResponse from(Notification entity) {
        return new NotificationResponse(
                entity.getId(),
                entity.getType(),
                entity.getTitle(),
                entity.getBody(),
                entity.getPayload(),
                entity.getReadAt(),
                entity.getCreatedAt()
        );
    }
}
