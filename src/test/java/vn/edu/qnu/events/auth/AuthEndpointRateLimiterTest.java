package vn.edu.qnu.events.auth;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthEndpointRateLimiterTest {

    private static final Instant T0 = Instant.parse("2026-12-23T14:00:00Z");
    private static final Duration WINDOW = Duration.ofSeconds(60);

    @Test
    @SuppressWarnings("unchecked")
    void allowsUpToLimitThenThrows429AndAuditsHashedClientIp() {
        AuditService auditService = mock(AuditService.class);
        Clock clock = Clock.fixed(T0, ZoneOffset.UTC);
        AuthEndpointRateLimiter limiter = new AuthEndpointRateLimiter(true, 3, WINDOW, auditService, clock);

        MockHttpServletRequest req = requestFrom("203.0.113.42");
        assertThatCode(() -> limiter.enforce(req, "LOGIN")).doesNotThrowAnyException();
        assertThatCode(() -> limiter.enforce(req, "LOGIN")).doesNotThrowAnyException();
        assertThatCode(() -> limiter.enforce(req, "LOGIN")).doesNotThrowAnyException();

        assertThatThrownBy(() -> limiter.enforce(req, "LOGIN"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED);
                    assertThat(apiEx.getDetails()).containsEntry("endpoint", "LOGIN");
                    assertThat((Long) apiEx.getDetails().get("retryAfterSeconds")).isBetween(1L, 60L);
                });

        ArgumentCaptor<Map<String, Object>> detailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(
                isNull(),
                eq("ANONYMOUS"),
                eq(AuthEndpointRateLimiter.AUDIT_ACTION),
                eq(AuthEndpointRateLimiter.AUDIT_TARGET_TYPE),
                eq("LOGIN"),
                eq("DENIED"),
                eq(ErrorCode.RATE_LIMIT_EXCEEDED.name()),
                detailsCaptor.capture()
        );
        Map<String, Object> details = detailsCaptor.getValue();
        assertThat(details.get("clientHash"))
                .isEqualTo(AuthEndpointRateLimiter.sha256Prefix16("203.0.113.42"))
                .isNotEqualTo("203.0.113.42");
        assertThat(details.values()).doesNotContain("203.0.113.42");
    }

    @Test
    void tracksIpsAndEndpointsIndependentlyAndRecoversAfterWindow() {
        AuthEndpointRateLimiter limiter = new AuthEndpointRateLimiter(true, 2, WINDOW, null, Clock.fixed(T0, ZoneOffset.UTC));

        assertThat(limiter.tryAcquire("198.51.100.1", "LOGIN", T0)).isZero();
        assertThat(limiter.tryAcquire("198.51.100.1", "LOGIN", T0.plusSeconds(10))).isZero();
        assertThat(limiter.tryAcquire("198.51.100.1", "LOGIN", T0.plusSeconds(20))).isEqualTo(40L);

        // Khác endpoint và khác IP phải độc lập
        assertThat(limiter.tryAcquire("198.51.100.1", "GOOGLE", T0.plusSeconds(20))).isZero();
        assertThat(limiter.tryAcquire("198.51.100.1", "REFRESH", T0.plusSeconds(20))).isZero();
        assertThat(limiter.tryAcquire("198.51.100.2", "LOGIN", T0.plusSeconds(20))).isZero();

        // Hết cửa sổ trượt -> được chấp nhận lại
        assertThat(limiter.tryAcquire("198.51.100.1", "LOGIN", T0.plusSeconds(60))).isZero();
    }

    @Test
    void sweepsExpiredBucketsWhenThresholdIsReached() {
        AuthEndpointRateLimiter limiter = new AuthEndpointRateLimiter(true, 2, WINDOW, null, Clock.fixed(T0, ZoneOffset.UTC));
        for (int i = 0; i < AuthEndpointRateLimiter.SWEEP_THRESHOLD; i++) {
            assertThat(limiter.tryAcquire("10.0." + (i / 256) + "." + (i % 256), "LOGIN", T0)).isZero();
        }
        assertThat(limiter.trackedBuckets()).isEqualTo(AuthEndpointRateLimiter.SWEEP_THRESHOLD);

        assertThat(limiter.tryAcquire("203.0.113.9", "LOGIN", T0.plusSeconds(61))).isZero();
        assertThat(limiter.trackedBuckets()).isEqualTo(1);
    }

    @Test
    void bypassesLimitWhenDisabledAndSurvivesAuditFailure() {
        AuditService auditService = mock(AuditService.class);
        when(auditService.record(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("audit down"));

        AuthEndpointRateLimiter disabled = new AuthEndpointRateLimiter(false, 1, WINDOW, auditService, Clock.fixed(T0, ZoneOffset.UTC));
        MockHttpServletRequest req = requestFrom("198.51.100.5");
        assertThatCode(() -> disabled.enforce(req, "LOGIN")).doesNotThrowAnyException();
        assertThatCode(() -> disabled.enforce(req, "LOGIN")).doesNotThrowAnyException();

        AuthEndpointRateLimiter enabled = new AuthEndpointRateLimiter(true, 1, WINDOW, auditService, Clock.fixed(T0, ZoneOffset.UTC));
        assertThatCode(() -> enabled.enforce(req, "LOGIN")).doesNotThrowAnyException();
        assertThatThrownBy(() -> enabled.enforce(req, "LOGIN"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED);
    }

    private static MockHttpServletRequest requestFrom(String remoteAddr) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remoteAddr);
        return request;
    }
}
