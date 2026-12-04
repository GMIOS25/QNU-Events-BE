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
        RegistrationResponse response = new RegistrationResponse(regId, "REGISTERED", null, null, null, false);

        cache.put(null, studentId, "k", response);
        cache.put(eventId, null, "k", response);
        cache.put(eventId, studentId, null, response);
        cache.put(eventId, studentId, "k", null);
        assertThat(cache.size()).isZero();

        assertThat(cache.get(null, studentId, "k")).isEmpty();
        assertThat(cache.get(eventId, null, "k")).isEmpty();
        assertThat(cache.get(eventId, studentId, null)).isEmpty();

        cache.put(eventId, studentId, "k1", response);
        assertThat(cache.get(eventId, studentId, "k1"))
                .isPresent()
                .get()
                .satisfies(r -> {
                    assertThat(r.id()).isEqualTo(regId);
                    assertThat(r.alreadyRegistered()).isTrue();
                });

        cache.remove(eventId, studentId, "k1");
        assertThat(cache.get(eventId, studentId, "k1")).isEmpty();

        cache.put(eventId, studentId, "k2", response);
        cache.clear();
        assertThat(cache.size()).isZero();
    }

    @Test
    void expiresEntriesAfter24Hours() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T00:00:00Z"));
        RegistrationIdempotencyCache cache = new RegistrationIdempotencyCache(clock, 10);

        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        RegistrationResponse response = new RegistrationResponse(UUID.randomUUID(), "REGISTERED", null, null, null, false);

        cache.put(eventId, studentId, "k-ttl", response);
        clock.advance(Duration.ofHours(23).plusMinutes(59));
        assertThat(cache.get(eventId, studentId, "k-ttl")).isPresent();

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

        cache.put(eventId, studentId, "k1", new RegistrationResponse(UUID.randomUUID(), "REGISTERED", null, null, null, false));
        clock.advance(Duration.ofSeconds(10));
        cache.put(eventId, studentId, "k2", new RegistrationResponse(UUID.randomUUID(), "REGISTERED", null, null, null, false));
        clock.advance(Duration.ofSeconds(10));
        cache.put(eventId, studentId, "k3", new RegistrationResponse(UUID.randomUUID(), "REGISTERED", null, null, null, false));

        clock.advance(Duration.ofSeconds(10));
        // Inserting k4 at size == 3 evicts k1 (oldest expiresAt)
        cache.put(eventId, studentId, "k4", new RegistrationResponse(UUID.randomUUID(), "REGISTERED", null, null, null, false));

        assertThat(cache.get(eventId, studentId, "k1")).isEmpty();
        assertThat(cache.get(eventId, studentId, "k2")).isPresent();
        assertThat(cache.get(eventId, studentId, "k3")).isPresent();
        assertThat(cache.get(eventId, studentId, "k4")).isPresent();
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
                    cache.put(
                            eventId,
                            studentId,
                            "k-" + threadIdx + "-" + i,
                            new RegistrationResponse(UUID.randomUUID(), "REGISTERED", null, null, null, false)
                    );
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
            cache.put(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "post-" + i,
                    new RegistrationResponse(UUID.randomUUID(), "REGISTERED", null, null, null, false)
            );
        }
        assertThat(cache.size()).isLessThanOrEqualTo(32);
    }
}
