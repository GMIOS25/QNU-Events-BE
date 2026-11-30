package vn.edu.qnu.events.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * JPA entity mapped to the {@code outbox_events} table for reliable async dispatch.
 */
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "event_type", nullable = false, length = 80)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OutboxStatus status;

    @Column(name = "retry_count", nullable = false)
    private short retryCount;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    protected OutboxEvent() {
    }

    public OutboxEvent(String eventType, Map<String, Object> payload, Instant now) {
        this.eventType = eventType;
        this.payload = copyNonNullEntries(payload);
        this.status = OutboxStatus.PENDING;
        this.retryCount = 0;
        this.nextAttemptAt = now;
        this.createdAt = now;
    }

    static Map<String, Object> copyNonNullEntries(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private OutboxEvent(OutboxEvent source) {
        this.id = source.id;
        this.eventType = source.eventType;
        this.payload = source.payload != null ? Collections.unmodifiableMap(source.payload) : Collections.emptyMap();
        this.status = source.status;
        this.retryCount = source.retryCount;
        this.nextAttemptAt = source.nextAttemptAt;
        this.createdAt = source.createdAt;
        this.processedAt = source.processedAt;
    }

    /**
     * Returns an unattached snapshot so downstream REQUIRES_NEW handlers never touch outbox persistence state.
     */
    public OutboxEvent snapshot() {
        return new OutboxEvent(this);
    }

    public void markProcessed(Instant now) {
        this.status = OutboxStatus.PROCESSED;
        this.processedAt = now;
    }

    public void recordFailure(Instant nextAttemptAt, int maxRetries) {
        int nextRetry = Math.min(Short.MAX_VALUE, this.retryCount + 1);
        this.retryCount = (short) nextRetry;
        if (nextRetry >= maxRetries) {
            this.status = OutboxStatus.DEAD_LETTER;
        } else {
            this.status = OutboxStatus.PENDING;
            this.nextAttemptAt = nextAttemptAt;
        }
    }

    public UUID getId() {
        return id;
    }

    public String getEventType() {
        return eventType;
    }

    public Map<String, Object> getPayload() {
        return payload;
    }

    public OutboxStatus getStatus() {
        return status;
    }

    public short getRetryCount() {
        return retryCount;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}
