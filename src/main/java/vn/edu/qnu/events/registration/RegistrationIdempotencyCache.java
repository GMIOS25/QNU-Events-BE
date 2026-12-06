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

    enum Operation {
        REGISTER,
        CANCEL
    }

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

    Optional<UUID> get(UUID eventId, UUID studentId, String idempotencyKey) {
        return get(Operation.REGISTER, eventId, studentId, idempotencyKey);
    }

    Optional<UUID> get(Operation operation, UUID eventId, UUID studentId, String idempotencyKey) {
        if (operation == null || eventId == null || studentId == null || idempotencyKey == null) {
            return Optional.empty();
        }
        CacheKey key = new CacheKey(operation, eventId, studentId, idempotencyKey);
        CachedEntry entry = entries.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        Instant now = Instant.now(clock);
        if (!now.isBefore(entry.expiresAt())) {
            entries.remove(key, entry);
            return Optional.empty();
        }
        return Optional.of(entry.registrationId());
    }

    void put(UUID eventId, UUID studentId, String idempotencyKey, UUID registrationId) {
        put(Operation.REGISTER, eventId, studentId, idempotencyKey, registrationId);
    }

    void put(Operation operation, UUID eventId, UUID studentId, String idempotencyKey, UUID registrationId) {
        if (operation == null || eventId == null || studentId == null || idempotencyKey == null || registrationId == null) {
            return;
        }
        Instant now = Instant.now(clock);
        if (entries.size() >= maxEntries) {
            evictIfNeeded(now);
        }
        entries.put(new CacheKey(operation, eventId, studentId, idempotencyKey), new CachedEntry(registrationId, now.plus(TTL)));
    }

    void remove(UUID eventId, UUID studentId, String idempotencyKey) {
        remove(Operation.REGISTER, eventId, studentId, idempotencyKey);
    }

    void remove(Operation operation, UUID eventId, UUID studentId, String idempotencyKey) {
        if (operation == null || eventId == null || studentId == null || idempotencyKey == null) {
            return;
        }
        entries.remove(new CacheKey(operation, eventId, studentId, idempotencyKey));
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

    private record CacheKey(Operation operation, UUID eventId, UUID studentId, String idempotencyKey) {
    }

    private record CachedEntry(UUID registrationId, Instant expiresAt) {
    }
}
