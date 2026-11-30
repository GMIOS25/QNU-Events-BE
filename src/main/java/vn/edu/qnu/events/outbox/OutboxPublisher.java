package vn.edu.qnu.events.outbox;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Persists outbox messages atomically inside the caller's active business transaction.
 */
@Service
public class OutboxPublisher {

    private final OutboxEventRepository outboxEventRepository;
    private final Clock clock;

    public OutboxPublisher(OutboxEventRepository outboxEventRepository, Clock clock) {
        this.outboxEventRepository = outboxEventRepository;
        this.clock = clock;
    }

    @Transactional
    public UUID publish(String eventType, Map<String, Object> payload) {
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("eventType must not be blank");
        }
        OutboxEvent event = new OutboxEvent(eventType.trim(), OutboxEvent.copyNonNullEntries(payload), Instant.now(clock));
        return outboxEventRepository.save(event).getId();
    }
}
