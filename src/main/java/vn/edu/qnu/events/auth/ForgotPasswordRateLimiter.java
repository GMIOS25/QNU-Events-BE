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
    static final int SWEEP_THRESHOLD = 10_000;

    private final int maxRequests;
    private final Duration window;
    // Khóa là địa chỉ IP do client tự kiểm soát nên bản đồ phải được dọn, nếu không nó lớn dần theo số địa chỉ từng gọi
    private final ConcurrentMap<String, AcceptedRequests> acceptedByClient = new ConcurrentHashMap<>();

    private static final class AcceptedRequests {
        private final Deque<Instant> stamps = new ArrayDeque<>();
        private volatile Instant lastAccepted;
    }

    public ForgotPasswordRateLimiter() {
        this(DEFAULT_MAX_REQUESTS, DEFAULT_WINDOW);
    }

    ForgotPasswordRateLimiter(int maxRequests, Duration window) {
        this.maxRequests = maxRequests;
        this.window = window;
    }

    int trackedClients() {
        return acceptedByClient.size();
    }

    public boolean tryAcquire(String clientKey, Instant now) {
        Instant windowStart = now.minus(window);
        boolean[] accepted = {false};
        acceptedByClient.compute(clientKey, (key, acceptedBefore) -> {
            AcceptedRequests requests = acceptedBefore != null ? acceptedBefore : new AcceptedRequests();
            Deque<Instant> kept = requests.stamps;
            while (!kept.isEmpty() && !kept.getFirst().isAfter(windowStart)) {
                kept.removeFirst();
            }
            if (kept.size() < maxRequests) {
                kept.addLast(now);
                requests.lastAccepted = now;
                accepted[0] = true;
            }
            return requests;
        });
        if (acceptedByClient.size() >= SWEEP_THRESHOLD) {
            acceptedByClient.keySet().removeIf(key -> hasBeenQuietSince(acceptedByClient.get(key), windowStart));
        }
        return accepted[0];
    }

    private static boolean hasBeenQuietSince(AcceptedRequests requests, Instant windowStart) {
        Instant lastAccepted = requests != null ? requests.lastAccepted : null;
        return lastAccepted == null || !lastAccepted.isAfter(windowStart);
    }
}
