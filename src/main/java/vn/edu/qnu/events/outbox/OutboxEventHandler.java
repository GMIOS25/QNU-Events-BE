package vn.edu.qnu.events.outbox;

import java.util.Set;

/**
 * Extension point implemented by domain modules consuming asynchronous outbox events.
 */
public interface OutboxEventHandler {

    Set<String> supportedEventTypes();

    void handle(OutboxEvent event);
}
