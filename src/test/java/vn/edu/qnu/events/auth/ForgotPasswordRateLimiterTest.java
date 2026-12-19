package vn.edu.qnu.events.auth;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ForgotPasswordRateLimiterTest {

    private static final Instant T0 = Instant.parse("2026-12-18T16:00:00Z");
    private static final Duration WINDOW = Duration.ofMinutes(15);

    @Test
    void allowsUpToTheLimitInsideTheWindowThenRefuses() {
        ForgotPasswordRateLimiter limiter = new ForgotPasswordRateLimiter(3, WINDOW);

        assertThat(limiter.tryAcquire("10.0.0.1", T0)).isTrue();
        assertThat(limiter.tryAcquire("10.0.0.1", T0.plusSeconds(60))).isTrue();
        assertThat(limiter.tryAcquire("10.0.0.1", T0.plusSeconds(120))).isTrue();
        assertThat(limiter.tryAcquire("10.0.0.1", T0.plusSeconds(180))).isFalse();
    }

    @Test
    void windowSlidesSoRefusedCallsDoNotExtendTheLock() {
        ForgotPasswordRateLimiter limiter = new ForgotPasswordRateLimiter(2, WINDOW);

        assertThat(limiter.tryAcquire("10.0.0.1", T0)).isTrue();
        assertThat(limiter.tryAcquire("10.0.0.1", T0.plusSeconds(600))).isTrue();
        assertThat(limiter.tryAcquire("10.0.0.1", T0.plusSeconds(840))).isFalse();
        assertThat(limiter.tryAcquire("10.0.0.1", T0.plusSeconds(899))).isFalse();
        assertThat(limiter.tryAcquire("10.0.0.1", T0.plusSeconds(900))).isTrue();
        assertThat(limiter.tryAcquire("10.0.0.1", T0.plusSeconds(901))).isFalse();
    }

    @Test
    void countsEachClientAddressSeparately() {
        ForgotPasswordRateLimiter limiter = new ForgotPasswordRateLimiter(2, WINDOW);

        assertThat(limiter.tryAcquire("10.0.0.1", T0)).isTrue();
        assertThat(limiter.tryAcquire("10.0.0.1", T0.plusSeconds(1))).isTrue();
        assertThat(limiter.tryAcquire("10.0.0.1", T0.plusSeconds(2))).isFalse();

        assertThat(limiter.tryAcquire("10.0.0.2", T0.plusSeconds(3))).isTrue();
        assertThat(limiter.tryAcquire("10.0.0.2", T0.plusSeconds(4))).isTrue();
        assertThat(limiter.tryAcquire("10.0.0.2", T0.plusSeconds(5))).isFalse();
    }

    @Test
    void forgetsClientsWhoseWindowHasPassedOnceTheMapGrowsLarge() {
        ForgotPasswordRateLimiter limiter = new ForgotPasswordRateLimiter(2, WINDOW);
        fillUpToSweepThreshold(limiter, T0);
        assertThat(limiter.trackedClients()).isEqualTo(ForgotPasswordRateLimiter.SWEEP_THRESHOLD);

        assertThat(limiter.tryAcquire("10.9.9.9", T0.plus(WINDOW).plusSeconds(1))).isTrue();

        assertThat(limiter.trackedClients()).isEqualTo(1);
    }

    @Test
    void keepsClientsStillInsideTheirWindowWhenSweeping() {
        ForgotPasswordRateLimiter limiter = new ForgotPasswordRateLimiter(2, WINDOW);
        fillUpToSweepThreshold(limiter, T0);
        // Địa chỉ đầu còn hoạt động nên phải được giữ; phần còn lại đã hết cửa sổ ở mốc quét
        assertThat(limiter.tryAcquire("client-0", T0.plus(Duration.ofMinutes(14)))).isTrue();

        assertThat(limiter.tryAcquire("10.9.9.9", T0.plus(Duration.ofMinutes(16)))).isTrue();

        assertThat(limiter.trackedClients()).isEqualTo(2);
        assertThat(limiter.tryAcquire("client-0", T0.plus(Duration.ofMinutes(16)).plusSeconds(1))).isTrue();
        assertThat(limiter.tryAcquire("client-0", T0.plus(Duration.ofMinutes(16)).plusSeconds(2))).isFalse();
    }

    private static void fillUpToSweepThreshold(ForgotPasswordRateLimiter limiter, Instant at) {
        for (int i = 0; i < ForgotPasswordRateLimiter.SWEEP_THRESHOLD; i++) {
            assertThat(limiter.tryAcquire("client-" + i, at)).isTrue();
        }
    }
}
