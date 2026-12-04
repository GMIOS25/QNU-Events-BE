package vn.edu.qnu.events.registration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
class RegistrationIdempotencyCache {

    private static final int DEFAULT_MAX_ENTRIES = 10_000;
    private static final Duration TTL = Duration.ofHours(24);

    private final Clock clock;
    private final int maxEntries;
    private final ConcurrentHashMap<CacheKey, CachedEntry> entries = new ConcurrentHashMap<>();
    private final AtomicBoolean evicting = new AtomicBoolean(false);

    @Autowired
    RegistrationIdempotencyCache(Clock clock) {
        this(clock, DEFAULT_MAX_ENTRIES);
    }

    RegistrationIdempotencyCache(Clock clock, int maxEntries) {
        this.clock = clock;
        this.maxEntries = Math.max(1, maxEntries);
    }

    Optional<RegistrationResponse> get(UUID eventId, UUID studentId, String idempotencyKey) {
        if (eventId == null || studentId == null || idempotencyKey == null) {
            return Optional.empty();
        }
        CacheKey key = new CacheKey(eventId, studentId, idempotencyKey);
        CachedEntry entry = entries.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        Instant now = Instant.now(clock);
        if (!now.isBefore(entry.expiresAt())) {
            entries.remove(key, entry);
            return Optional.empty();
        }
        RegistrationResponse cached = entry.response();
        return Optional.of(new RegistrationResponse(
                cached.id(),
                cached.status(),
                cached.poolId(),
                cached.waitOrder(),
                cached.waitPosition(),
                true
        ));
    }

    void put(UUID eventId, UUID studentId, String idempotencyKey, RegistrationResponse response) {
        if (eventId == null || studentId == null || idempotencyKey == null || response == null) {
            return;
        }
        Instant now = Instant.now(clock);
        if (entries.size() >= maxEntries) {
            evictIfNeeded(now);
        }
        RegistrationResponse snapshot = new RegistrationResponse(
                response.id(),
                response.status(),
                response.poolId(),
                response.waitOrder(),
                response.waitPosition(),
                true
        );
        entries.put(new CacheKey(eventId, studentId, idempotencyKey), new CachedEntry(snapshot, now.plus(TTL)));
    }

    void remove(UUID eventId, UUID studentId, String idempotencyKey) {
        if (eventId == null || studentId == null || idempotencyKey == null) {
            return;
        }
        entries.remove(new CacheKey(eventId, studentId, idempotencyKey));
    }

    int size() {
        return entries.size();
    }

    void clear() {
        entries.clear();
    }

    private void evictIfNeeded(Instant now) {
        if (!evicting.compareAndSet(false, true)) {
            return;
        }
        try {
            entries.entrySet().removeIf(e -> !now.isBefore(e.getValue().expiresAt()));
            if (entries.size() < maxEntries) {
                return;
            }
            int toRemove = Math.max(1, entries.size() - maxEntries + 1);
            entries.entrySet().stream()
                    .sorted(Comparator.comparing(e -> e.getValue().expiresAt()))
                    .limit(toRemove)
                    .map(Map.Entry::getKey)
                    .forEach(entries::remove);
        } finally {
            evicting.set(false);
        }
    }

    private record CacheKey(UUID eventId, UUID studentId, String idempotencyKey) {
    }

    private record CachedEntry(RegistrationResponse response, Instant expiresAt) {
    }
}
