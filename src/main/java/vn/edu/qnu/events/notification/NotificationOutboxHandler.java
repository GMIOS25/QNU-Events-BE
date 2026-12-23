package vn.edu.qnu.events.notification;

import org.springframework.stereotype.Component;
import vn.edu.qnu.events.outbox.OutboxEvent;
import vn.edu.qnu.events.outbox.OutboxEventHandler;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Translates notification outbox events into persisted rows in {@code notifications}.
 */
@Component
public class NotificationOutboxHandler implements OutboxEventHandler {

    private static final Map<String, Set<String>> ALLOWED_METADATA_KEYS = Map.of(
            "NOTIFY_EVENT_CANCELLED", Set.of("eventId", "eventTitle", "reason"),
            "NOTIFY_WAITLIST_PROMOTED", Set.of("eventId", "eventTitle", "registrationId", "poolId", "previousWaitOrder"),
            "NOTIFY_APPEAL_DECIDED", Set.of("appealId", "eventId", "eventTitle", "round", "decision", "category"),
            "NOTIFY_NO_SHOW_RESTRICTED", Set.of("eventId", "eventTitle", "restrictionId", "restrictionDays", "bannedUntil")
    );

    private static final Map<String, String> DEFAULT_TITLES = Map.of(
            "NOTIFY_EVENT_CANCELLED", "Sự kiện đã bị hủy",
            "NOTIFY_WAITLIST_PROMOTED", "Bạn đã được đôn lên danh sách tham gia",
            "NOTIFY_APPEAL_DECIDED", "Đơn phúc khảo đã có kết quả",
            "NOTIFY_NO_SHOW_RESTRICTED", "Cảnh báo hạn chế đăng ký do vắng mặt"
    );

    private static final Map<String, String> DEFAULT_BODIES = Map.of(
            "NOTIFY_EVENT_CANCELLED", "Một sự kiện bạn đã đăng ký vừa bị hủy.",
            "NOTIFY_WAITLIST_PROMOTED", "Suất từ hàng chờ của bạn đã được chuyển sang REGISTERED.",
            "NOTIFY_APPEAL_DECIDED", "Đơn phúc khảo của bạn đã được xem xét và cập nhật kết quả.",
            "NOTIFY_NO_SHOW_RESTRICTED", "Bạn đang bị tạm khóa quyền đăng ký sự kiện do không tham gia."
    );

    private final NotificationRepository notificationRepository;
    private final Clock clock;

    public NotificationOutboxHandler(NotificationRepository notificationRepository, Clock clock) {
        this.notificationRepository = notificationRepository;
        this.clock = clock;
    }

    @Override
    public Set<String> supportedEventTypes() {
        return DEFAULT_TITLES.keySet();
    }

    @Override
    public void handle(OutboxEvent event) {
        Map<String, Object> payload = event.getPayload() != null ? event.getPayload() : Collections.emptyMap();
        Set<UUID> recipientIds = extractRecipientIds(payload);
        String eventType = event.getEventType();
        String title = nonBlankString(payload.get("title"), DEFAULT_TITLES.getOrDefault(eventType, "Thông báo hệ thống"));
        String body = nonBlankString(payload.get("body"), DEFAULT_BODIES.getOrDefault(eventType, ""));
        Map<String, Object> metadata = extractMetadata(eventType, payload);
        Instant now = Instant.now(clock);

        List<Notification> batch = new ArrayList<>(recipientIds.size());
        for (UUID recipientId : recipientIds) {
            batch.add(new Notification(recipientId, eventType, title, body, metadata, now));
        }
        notificationRepository.saveAll(batch);
    }

    private Set<UUID> extractRecipientIds(Map<String, Object> payload) {
        Set<UUID> recipients = new LinkedHashSet<>();
        Object singleUser = payload.get("userId");
        if (singleUser != null) {
            recipients.add(parseUuid(singleUser, "userId"));
        }
        Object multiUsers = payload.get("userIds");
        if (multiUsers instanceof Collection<?> list) {
            for (Object item : list) {
                if (item != null) {
                    recipients.add(parseUuid(item, "userIds element"));
                }
            }
        }
        if (recipients.isEmpty()) {
            throw new IllegalArgumentException("Outbox notification payload requires userId or non-empty userIds");
        }
        return recipients;
    }

    private UUID parseUuid(Object raw, String fieldName) {
        if (raw instanceof UUID uuid) {
            return uuid;
        }
        try {
            return UUID.fromString(String.valueOf(raw).trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid UUID for " + fieldName + ": " + raw, ex);
        }
    }

    private String nonBlankString(Object raw, String fallback) {
        if (raw == null) {
            return fallback;
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? fallback : text;
    }

    private Map<String, Object> extractMetadata(String eventType, Map<String, Object> payload) {
        Set<String> allowedKeys = ALLOWED_METADATA_KEYS.getOrDefault(eventType, Set.of());
        Map<String, Object> metadata = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            if (allowedKeys.contains(entry.getKey()) && entry.getValue() != null) {
                metadata.put(entry.getKey(), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(metadata);
    }
}
