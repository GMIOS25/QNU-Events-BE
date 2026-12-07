package vn.edu.qnu.events.registration;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RegistrationIdempotencyCacheTest {

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        private MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }

        void advance(Duration duration) {
            current.updateAndGet(t -> t.plus(duration));
        }
    }

    @Test
    void putGetRemoveClearAndNullSafety() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T00:00:00Z"));
        RegistrationIdempotencyCache cache = new RegistrationIdempotencyCache(clock, 10);

        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID regId = UUID.randomUUID();

        cache.put(null, studentId, "k", regId);
        cache.put(eventId, null, "k", regId);
        cache.put(eventId, studentId, null, regId);
        cache.put(eventId, studentId, "k", null);
        assertThat(cache.size()).isZero();

        assertThat(cache.get(null, studentId, "k")).isEmpty();
        assertThat(cache.get(eventId, null, "k")).isEmpty();
        assertThat(cache.get(eventId, studentId, null)).isEmpty();

        cache.put(eventId, studentId, "k1", regId);
        assertThat(cache.get(eventId, studentId, "k1")).contains(regId);

        cache.remove(eventId, studentId, "k1");
        assertThat(cache.get(eventId, studentId, "k1")).isEmpty();

        cache.put(eventId, studentId, "k2", regId);
        cache.clear();
        assertThat(cache.size()).isZero();
    }

    @Test
    void expiresEntriesAfter24Hours() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T00:00:00Z"));
        RegistrationIdempotencyCache cache = new RegistrationIdempotencyCache(clock, 10);

        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID regId = UUID.randomUUID();

        cache.put(eventId, studentId, "k-ttl", regId);
        clock.advance(Duration.ofHours(23).plusMinutes(59));
        assertThat(cache.get(eventId, studentId, "k-ttl")).contains(regId);

        clock.advance(Duration.ofMinutes(1));
        assertThat(cache.get(eventId, studentId, "k-ttl")).isEmpty();
        assertThat(cache.size()).isZero();
    }

    @Test
    void evictsExpiredFirstThenOldestWhenReachingMaxEntries() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T00:00:00Z"));
        RegistrationIdempotencyCache cache = new RegistrationIdempotencyCache(clock, 3);

        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        UUID id3 = UUID.randomUUID();
        UUID id4 = UUID.randomUUID();

        cache.put(eventId, studentId, "k1", id1);
        clock.advance(Duration.ofSeconds(10));
        cache.put(eventId, studentId, "k2", id2);
        clock.advance(Duration.ofSeconds(10));
        cache.put(eventId, studentId, "k3", id3);

        clock.advance(Duration.ofSeconds(10));
        // Inserting k4 at size == 3 evicts k1 (oldest expiresAt)
        cache.put(eventId, studentId, "k4", id4);

        assertThat(cache.get(eventId, studentId, "k1")).isEmpty();
        assertThat(cache.get(eventId, studentId, "k2")).contains(id2);
        assertThat(cache.get(eventId, studentId, "k3")).contains(id3);
        assertThat(cache.get(eventId, studentId, "k4")).contains(id4);
    }

    @Test
    void concurrentEvictionCompletesWithoutErrorAndReleasesGuard() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T00:00:00Z"));
        RegistrationIdempotencyCache cache = new RegistrationIdempotencyCache(clock, 32);

        int threads = 16;
        int perThread = 200;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        for (int t = 0; t < threads; t++) {
            final int threadIdx = t;
            futures.add(executor.submit(() -> {
                startLatch.await();
                UUID eventId = UUID.randomUUID();
                UUID studentId = UUID.randomUUID();
                for (int i = 0; i < perThread; i++) {
                    cache.put(eventId, studentId, "k-" + threadIdx + "-" + i, UUID.randomUUID());
                }
                return null;
            }));
        }

        startLatch.countDown();
        for (Future<?> future : futures) {
            future.get();
        }
        executor.shutdown();

        // Guard must be released so subsequent single-threaded eviction still enforces maxEntries
        clock.advance(Duration.ofSeconds(1));
        for (int i = 0; i < 40; i++) {
            cache.put(UUID.randomUUID(), UUID.randomUUID(), "post-" + i, UUID.randomUUID());
        }
        assertThat(cache.size()).isLessThanOrEqualTo(32);
    }

    @Test
    void separatesRegisterAndCancelNamespacesForSameIdempotencyKey() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T00:00:00Z"));
        RegistrationIdempotencyCache cache = new RegistrationIdempotencyCache(clock, 10);

        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID registerRegId = UUID.randomUUID();
        UUID cancelRegId = UUID.randomUUID();

        cache.put(RegistrationIdempotencyCache.Operation.REGISTER, eventId, studentId, "shared-key", registerRegId);
        cache.put(RegistrationIdempotencyCache.Operation.CANCEL, eventId, studentId, "shared-key", cancelRegId);

        assertThat(cache.get(RegistrationIdempotencyCache.Operation.REGISTER, eventId, studentId, "shared-key"))
                .contains(registerRegId);
        assertThat(cache.get(RegistrationIdempotencyCache.Operation.CANCEL, eventId, studentId, "shared-key"))
                .contains(cancelRegId);

        cache.remove(RegistrationIdempotencyCache.Operation.REGISTER, eventId, studentId, "shared-key");
        assertThat(cache.get(RegistrationIdempotencyCache.Operation.REGISTER, eventId, studentId, "shared-key"))
                .isEmpty();
        assertThat(cache.get(RegistrationIdempotencyCache.Operation.CANCEL, eventId, studentId, "shared-key"))
                .contains(cancelRegId);
    }
}
