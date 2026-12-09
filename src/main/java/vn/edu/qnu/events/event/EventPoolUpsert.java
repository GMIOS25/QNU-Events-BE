package vn.edu.qnu.events.event;

import java.time.Instant;

public record EventPoolUpsert(
        PoolScopeType scopeType,
        String scopeRef,
        Integer capacity,
        Integer priority,
        Boolean allowOverflow,
        Boolean isMandatory,
        Instant reservedUntil
) {

    public boolean mandatory() {
        return Boolean.TRUE.equals(isMandatory);
    }

    public boolean overflow() {
        return Boolean.TRUE.equals(allowOverflow);
    }
}
