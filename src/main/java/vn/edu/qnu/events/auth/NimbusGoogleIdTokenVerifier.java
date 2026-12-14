package vn.edu.qnu.events.auth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;

/**
 * Verifies Google OIDC {@code id_token} RS256 signatures against Google JWKS as well as
 * {@code iss}, {@code aud}, {@code exp}, and {@code email_verified=true} claims on the server (R9).
 */
@Component
public class NimbusGoogleIdTokenVerifier implements GoogleIdTokenVerifier {

    private static final Set<String> VALID_ISSUERS = Set.of(
            "https://accounts.google.com",
            "accounts.google.com"
    );

    private final String clientId;
    private final String jwkSetUri;
    private final Clock clock;
    private volatile JwtDecoder jwtDecoder;

    @Autowired
    public NimbusGoogleIdTokenVerifier(
            @Value("${app.security.google-client-id:}") String clientId,
            @Value("${app.security.google-jwk-set-uri:https://www.googleapis.com/oauth2/v3/certs}") String jwkSetUri,
            Clock clock
    ) {
        this.clientId = clientId != null ? clientId.trim() : "";
        this.jwkSetUri = (jwkSetUri != null && !jwkSetUri.isBlank())
                ? jwkSetUri.trim()
                : "https://www.googleapis.com/oauth2/v3/certs";
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    NimbusGoogleIdTokenVerifier(String clientId, JwtDecoder jwtDecoder, Clock clock) {
        this.clientId = clientId != null ? clientId.trim() : "";
        this.jwkSetUri = "https://www.googleapis.com/oauth2/v3/certs";
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    public GoogleUserClaims verify(String idToken) {
        if (clientId.isEmpty()) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "Đăng nhập Google chưa được cấu hình trên máy chủ.");
        }
        if (idToken == null || idToken.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "Thiếu mã xác thực Google.");
        }

        Jwt jwt;
        try {
            jwt = getOrCreateDecoder().decode(idToken);
        } catch (JwtException ex) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "Token Google không hợp lệ hoặc đã hết hạn.");
        }

        String issuer = jwt.getIssuer() != null ? jwt.getIssuer().toString() : jwt.getClaimAsString("iss");
        if (issuer == null || !VALID_ISSUERS.contains(issuer)) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "Nhà cung cấp danh tính Google không hợp lệ.");
        }

        List<String> audiences = jwt.getAudience();
        if (audiences == null || !audiences.contains(clientId)) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "Token Google không dành cho ứng dụng QNU Events.");
        }

        String sub = jwt.getSubject();
        String email = jwt.getClaimAsString("email");
        if (sub == null || sub.isBlank() || email == null || email.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "Token Google thiếu thông tin định danh cần thiết.");
        }

        if (!isEmailVerified(jwt.getClaim("email_verified"))) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "Email Google chưa được xác minh.");
        }

        String hostedDomain = jwt.getClaimAsString("hd");
        return new GoogleUserClaims(sub.trim(), email.trim(), true, hostedDomain);
    }

    private JwtDecoder getOrCreateDecoder() {
        JwtDecoder current = this.jwtDecoder;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (this.jwtDecoder == null) {
                NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
                JwtTimestampValidator timestampValidator = new JwtTimestampValidator(Duration.ofSeconds(60));
                timestampValidator.setClock(clock);
                decoder.setJwtValidator(timestampValidator);
                this.jwtDecoder = decoder;
            }
            return this.jwtDecoder;
        }
    }

    private static boolean isEmailVerified(Object claim) {
        if (claim instanceof Boolean b) {
            return b;
        }
        if (claim instanceof String s) {
            return "true".equalsIgnoreCase(s.trim());
        }
        return false;
    }
}
