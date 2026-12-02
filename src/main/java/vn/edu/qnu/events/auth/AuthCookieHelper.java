package vn.edu.qnu.events.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

@Component
public class AuthCookieHelper {

    public static final String REFRESH_COOKIE_NAME = "qnu_refresh";
    public static final String XSRF_COOKIE_NAME = "XSRF-TOKEN";
    public static final String XSRF_HEADER_NAME = "X-XSRF-TOKEN";

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final boolean cookieSecure;
    private final long refreshTokenValiditySeconds;

    public AuthCookieHelper(
            @Value("${app.security.cookie-secure:true}") boolean cookieSecure,
            @Value("${app.security.jwt-refresh-token-validity-seconds:604800}") long refreshTokenValiditySeconds
    ) {
        this.cookieSecure = cookieSecure;
        this.refreshTokenValiditySeconds = refreshTokenValiditySeconds > 0 ? refreshTokenValiditySeconds : 604800L;
    }

    public void addAuthCookies(HttpServletResponse response, String rawRefreshToken) {
        ResponseCookie refreshCookie = ResponseCookie.from(REFRESH_COOKIE_NAME, rawRefreshToken)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(refreshTokenValiditySeconds)
                .build();

        ResponseCookie xsrfCookie = ResponseCookie.from(XSRF_COOKIE_NAME, generateXsrfToken())
                .httpOnly(false)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/")
                .maxAge(refreshTokenValiditySeconds)
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.toString());
        response.addHeader(HttpHeaders.SET_COOKIE, xsrfCookie.toString());
    }

    public void clearAuthCookies(HttpServletResponse response) {
        ResponseCookie clearRefresh = ResponseCookie.from(REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(0)
                .build();

        ResponseCookie clearXsrf = ResponseCookie.from(XSRF_COOKIE_NAME, "")
                .httpOnly(false)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/")
                .maxAge(0)
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, clearRefresh.toString());
        response.addHeader(HttpHeaders.SET_COOKIE, clearXsrf.toString());
    }

    public String extractCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    public void validateDoubleSubmitCsrf(HttpServletRequest request) {
        String cookieToken = extractCookie(request, XSRF_COOKIE_NAME);
        String headerToken = request.getHeader(XSRF_HEADER_NAME);
        if (cookieToken == null || cookieToken.isBlank() || headerToken == null || headerToken.isBlank()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Thiếu mã xác thực CSRF.");
        }
        boolean matched = MessageDigest.isEqual(
                cookieToken.getBytes(StandardCharsets.UTF_8),
                headerToken.getBytes(StandardCharsets.UTF_8)
        );
        if (!matched) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Mã xác thực CSRF không hợp lệ.");
        }
    }

    private static String generateXsrfToken() {
        byte[] bytes = new byte[24];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
