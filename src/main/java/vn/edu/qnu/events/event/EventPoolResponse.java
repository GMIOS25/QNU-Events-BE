package vn.edu.qnu.events.event;

import java.time.Instant;
import java.util.UUID;

public record EventPoolResponse(
        UUID id,
        PoolScopeType scopeType,
        String scopeRef,
        int capacity,
        int used,
        int priority,
        boolean allowOverflow,
        boolean isMandatory,
        Instant reservedUntil
) {
    static EventPoolResponse from(EventPool pool) {
        return new EventPoolResponse(
                pool.getId(),
                pool.getScopeType(),
                pool.getScopeRef(),
                pool.getCapacity(),
                pool.getUsed(),
                pool.getPriority(),
                pool.isAllowOverflow(),
                pool.isMandatory(),
                pool.getReservedUntil()
        );
    }
}
