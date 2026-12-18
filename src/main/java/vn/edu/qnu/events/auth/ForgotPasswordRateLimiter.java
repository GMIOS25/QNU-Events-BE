package vn.edu.qnu.events.auth;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Giới hạn số yêu cầu quên mật khẩu của mỗi địa chỉ client trong một cửa sổ trượt; bộ đếm nằm trong bộ nhớ của tiến trình.
 */
@Component
public class ForgotPasswordRateLimiter {

    static final int DEFAULT_MAX_REQUESTS = 20;
    static final Duration DEFAULT_WINDOW = Duration.ofMinutes(15);

    private final int maxRequests;
    private final Duration window;
    private final ConcurrentMap<String, Deque<Instant>> acceptedByClient = new ConcurrentHashMap<>();

    public ForgotPasswordRateLimiter() {
        this(DEFAULT_MAX_REQUESTS, DEFAULT_WINDOW);
    }

    ForgotPasswordRateLimiter(int maxRequests, Duration window) {
        this.maxRequests = maxRequests;
        this.window = window;
    }

    public boolean tryAcquire(String clientKey, Instant now) {
        Instant windowStart = now.minus(window);
        boolean[] accepted = {false};
        acceptedByClient.compute(clientKey, (key, acceptedBefore) -> {
            Deque<Instant> kept = acceptedBefore != null ? acceptedBefore : new ArrayDeque<>();
            while (!kept.isEmpty() && !kept.getFirst().isAfter(windowStart)) {
                kept.removeFirst();
            }
            if (kept.size() < maxRequests) {
                kept.addLast(now);
                accepted[0] = true;
            }
            return kept;
        });
        return accepted[0];
    }
}
