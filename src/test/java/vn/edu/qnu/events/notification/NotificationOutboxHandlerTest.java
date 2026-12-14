package vn.edu.qnu.events.notification;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vn.edu.qnu.events.outbox.OutboxEvent;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationOutboxHandlerTest {

    @Test
    @DisplayName("Chỉ giữ metadata thuộc allowlist của từng loại thông báo, loại bỏ trường PII ngoài danh sách")
    @SuppressWarnings("unchecked")
    void stripsUnexpectedPiiKeysAndKeepsAllowedMetadata() {
        NotificationRepository repository = mock(NotificationRepository.class);
        when(repository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        NotificationOutboxHandler handler = new NotificationOutboxHandler(
                repository, Clock.fixed(Instant.parse("2026-12-14T05:00:00Z"), ZoneOffset.UTC));

        UUID userId = UUID.randomUUID();
        OutboxEvent event = new OutboxEvent(
                "NOTIFY_EVENT_CANCELLED",
                Map.of(
                        "userId", userId.toString(),
                        "title", "Sự kiện hủy",
                        "body", "Hội thảo đã bị hủy",
                        "eventId", "evt-1",
                        "eventTitle", "Hội thảo AI",
                        "reason", "Bảo trì hội trường",
                        "personalEmail", "secret@gmail.com",
                        "idCard", "079123456789",
                        "studentLat", 13.75
                ),
                Instant.parse("2026-12-14T04:59:00Z")
        );

        handler.handle(event);

        var captor = org.mockito.ArgumentCaptor.forClass((Class<List<Notification>>) (Class<?>) List.class);
        verify(repository).saveAll(captor.capture());
        List<Notification> saved = captor.getValue();
        assertThat(saved).hasSize(1);
        assertThat(saved.getFirst().getPayload())
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "eventId", "evt-1",
                        "eventTitle", "Hội thảo AI",
                        "reason", "Bảo trì hội trường"
                ))
                .doesNotContainKeys("personalEmail", "idCard", "studentLat", "userId", "title", "body");
    }
}
