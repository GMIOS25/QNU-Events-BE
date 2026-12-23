package vn.edu.qnu.events.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Giới hạn tần suất theo cặp (địa chỉ IP, endpoint xác thực) bằng cửa sổ trượt trong bộ nhớ
 * nhằm chặn dò mật khẩu và spam đăng nhập ({@code SEC3-04} / {@code QE-217}).
 */
@Component
public class AuthEndpointRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(AuthEndpointRateLimiter.class);

    static final int DEFAULT_MAX_REQUESTS = 60;
    static final long DEFAULT_WINDOW_SECONDS = 60L;
    static final int SWEEP_THRESHOLD = 10_000;
    static final String AUDIT_ACTION = "AUTH_RATE_LIMITED";
    static final String AUDIT_TARGET_TYPE = "AUTH_ENDPOINT";

    private final boolean enabled;
    private final int maxRequests;
    private final Duration window;
    private final AuditService auditService;
    private final Clock clock;
    private final ConcurrentMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    private static final class Bucket {
        private final Deque<Instant> stamps = new ArrayDeque<>();
        private volatile Instant lastAccepted;
    }

    @Autowired
    public AuthEndpointRateLimiter(
            @Value("${app.security.auth-rate-limit.enabled:true}") boolean enabled,
            @Value("${app.security.auth-rate-limit.max-requests:60}") int maxRequests,
            @Value("${app.security.auth-rate-limit.window-seconds:60}") long windowSeconds,
            AuditService auditService,
            Clock clock
    ) {
        this(enabled, maxRequests, Duration.ofSeconds(Math.max(1L, windowSeconds)), auditService, clock);
    }

    AuthEndpointRateLimiter(
            boolean enabled,
            int maxRequests,
            Duration window,
            AuditService auditService,
            Clock clock
    ) {
        this.enabled = enabled;
        this.maxRequests = Math.max(1, maxRequests);
        this.window = (window == null || window.isZero() || window.isNegative())
                ? Duration.ofSeconds(DEFAULT_WINDOW_SECONDS)
                : window;
        this.auditService = auditService;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public void enforce(HttpServletRequest request, String endpointKey) {
        if (!enabled) {
            return;
        }
        String clientIp = resolveClientIp(request);
        Instant now = Instant.now(clock);
        long retryAfterSeconds = tryAcquire(clientIp, endpointKey, now);
        if (retryAfterSeconds > 0L) {
            recordRateLimitedAudit(clientIp, endpointKey);
            throw new ApiException(
                    ErrorCode.RATE_LIMIT_EXCEEDED,
                    ErrorCode.RATE_LIMIT_EXCEEDED.getDefaultMessage(),
                    Map.of(
                            "endpoint", endpointKey,
                            "retryAfterSeconds", retryAfterSeconds
                    )
            );
        }
    }

    /**
     * @return {@code 0} nếu request được chấp nhận; ngược lại là số giây cần đợi ({@code >= 1}).
     */
    long tryAcquire(String clientIp, String endpointKey, Instant now) {
        String key = clientIp + "|" + endpointKey;
        Instant windowStart = now.minus(window);
        long[] retryAfterSeconds = {0L};
        buckets.compute(key, (k, existing) -> {
            Bucket bucket = existing != null ? existing : new Bucket();
            Deque<Instant> stamps = bucket.stamps;
            while (!stamps.isEmpty() && !stamps.getFirst().isAfter(windowStart)) {
                stamps.removeFirst();
            }
            if (stamps.size() < maxRequests) {
                stamps.addLast(now);
                bucket.lastAccepted = now;
            } else {
                Instant oldest = stamps.getFirst();
                long millisRemaining = Duration.between(now, oldest.plus(window)).toMillis();
                long computedSeconds = Math.max(1L, (millisRemaining + 999L) / 1000L);
                retryAfterSeconds[0] = Math.min(Math.max(1L, window.toSeconds()), computedSeconds);
            }
            return bucket;
        });
        if (buckets.size() >= SWEEP_THRESHOLD) {
            buckets.keySet().removeIf(k -> hasBeenQuietSince(buckets.get(k), windowStart));
        }
        return retryAfterSeconds[0];
    }

    int trackedBuckets() {
        return buckets.size();
    }

    private void recordRateLimitedAudit(String clientIp, String endpointKey) {
        if (auditService == null) {
            return;
        }
        Map<String, Object> details = Map.of(
                "endpoint", endpointKey,
                "clientHash", sha256Prefix16(clientIp),
                "maxRequests", maxRequests,
                "windowSeconds", window.toSeconds()
        );
        try {
            auditService.record(
                    null,
                    "ANONYMOUS",
                    AUDIT_ACTION,
                    AUDIT_TARGET_TYPE,
                    endpointKey,
                    "DENIED",
                    ErrorCode.RATE_LIMIT_EXCEEDED.name(),
                    details
            );
        } catch (RuntimeException ex) {
            log.error("Failed to record AUTH_RATE_LIMITED audit for endpoint={} error={}",
                    endpointKey, ex.getClass().getSimpleName());
        }
    }

    private static String resolveClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr == null || remoteAddr.isBlank()) ? "unknown" : remoteAddr.trim();
    }

    private static boolean hasBeenQuietSince(Bucket bucket, Instant windowStart) {
        Instant lastAccepted = bucket != null ? bucket.lastAccepted : null;
        return lastAccepted == null || !lastAccepted.isAfter(windowStart);
    }

    static String sha256Prefix16(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
