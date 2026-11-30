package vn.edu.qnu.events.outbox;

/**
 * Processing lifecycle states for rows in {@code outbox_events}.
 */
public enum OutboxStatus {
    PENDING,
    PROCESSED,
    DEAD_LETTER
}
