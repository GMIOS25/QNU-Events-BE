package vn.edu.qnu.events.outbox;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs outbox event handlers in an isolated REQUIRES_NEW transaction so handler failures
 * roll back downstream writes cleanly without poisoning the poller lock transaction.
 */
@Service
public class OutboxDispatchService {

    private final Map<String, List<OutboxEventHandler>> handlersByType;

    public OutboxDispatchService(List<OutboxEventHandler> handlers) {
        Map<String, List<OutboxEventHandler>> registry = new HashMap<>();
        if (handlers != null) {
            for (OutboxEventHandler handler : handlers) {
                for (String eventType : handler.supportedEventTypes()) {
                    registry.computeIfAbsent(eventType, ignored -> new ArrayList<>()).add(handler);
                }
            }
        }
        this.handlersByType = Map.copyOf(registry);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void dispatch(OutboxEvent eventSnapshot) {
        List<OutboxEventHandler> handlers = handlersByType.get(eventSnapshot.getEventType());
        if (handlers == null || handlers.isEmpty()) {
            throw new IllegalStateException("No OutboxEventHandler registered for eventType=" + eventSnapshot.getEventType());
        }
        for (OutboxEventHandler handler : handlers) {
            handler.handle(eventSnapshot);
        }
    }
}
