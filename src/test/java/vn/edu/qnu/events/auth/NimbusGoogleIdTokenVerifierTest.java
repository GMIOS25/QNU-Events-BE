package vn.edu.qnu.events.auth;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NimbusGoogleIdTokenVerifierTest {

    private static final String CLIENT_ID = "qnu-events-web-client.apps.googleusercontent.com";
    private static final Instant NOW = Instant.parse("2026-12-14T05:00:00Z");

    private static RSAPublicKey publicKey;
    private static RSAPrivateKey privateKey;
    private static RSAPrivateKey wrongPrivateKey;

    @BeforeAll
    static void initKeys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        publicKey = (RSAPublicKey) pair.getPublic();
        privateKey = (RSAPrivateKey) pair.getPrivate();

        KeyPair wrongPair = generator.generateKeyPair();
        wrongPrivateKey = (RSAPrivateKey) wrongPair.getPrivate();
    }

    private NimbusGoogleIdTokenVerifier createVerifier(String clientId) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey).build();
        JwtTimestampValidator timestampValidator = new JwtTimestampValidator(Duration.ZERO);
        timestampValidator.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        decoder.setJwtValidator(timestampValidator);
        return new NimbusGoogleIdTokenVerifier(clientId, decoder, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private String signToken(JWTClaimsSet claims, RSAPrivateKey key) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-kid").build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    @Test
    @DisplayName("Xác minh thành công Google id_token hợp lệ (RS256, iss, aud, exp, email_verified=true)")
    void verifiesValidGoogleIdToken() throws Exception {
        String token = signToken(new JWTClaimsSet.Builder()
                .issuer("https://accounts.google.com")
                .audience(List.of(CLIENT_ID))
                .subject("google-sub-123456")
                .claim("email", "sv001@st.qnu.edu.vn")
                .claim("email_verified", true)
                .claim("hd", "st.qnu.edu.vn")
                .issueTime(Date.from(NOW.minusSeconds(60)))
                .expirationTime(Date.from(NOW.plusSeconds(300)))
                .build(), privateKey);

        GoogleUserClaims claims = createVerifier(CLIENT_ID).verify(token);

        assertThat(claims.sub()).isEqualTo("google-sub-123456");
        assertThat(claims.email()).isEqualTo("sv001@st.qnu.edu.vn");
        assertThat(claims.emailVerified()).isTrue();
        assertThat(claims.hostedDomain()).isEqualTo("st.qnu.edu.vn");
    }

    @Test
    @DisplayName("Từ chối id_token khi sai chữ ký, sai aud, sai iss, hết hạn hoặc email_verified=false")
    void rejectsInvalidGoogleIdTokens() throws Exception {
        NimbusGoogleIdTokenVerifier verifier = createVerifier(CLIENT_ID);

        String wrongSig = signToken(new JWTClaimsSet.Builder()
                .issuer("https://accounts.google.com")
                .audience(List.of(CLIENT_ID))
                .subject("sub-1")
                .claim("email", "sv001@st.qnu.edu.vn")
                .claim("email_verified", true)
                .expirationTime(Date.from(NOW.plusSeconds(300)))
                .build(), wrongPrivateKey);
        assertThatThrownBy(() -> verifier.verify(wrongSig))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHENTICATED);

        String wrongAud = signToken(new JWTClaimsSet.Builder()
                .issuer("https://accounts.google.com")
                .audience(List.of("other-app.apps.googleusercontent.com"))
                .subject("sub-1")
                .claim("email", "sv001@st.qnu.edu.vn")
                .claim("email_verified", true)
                .expirationTime(Date.from(NOW.plusSeconds(300)))
                .build(), privateKey);
        assertThatThrownBy(() -> verifier.verify(wrongAud))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHENTICATED);

        String wrongIss = signToken(new JWTClaimsSet.Builder()
                .issuer("https://evil.example.com")
                .audience(List.of(CLIENT_ID))
                .subject("sub-1")
                .claim("email", "sv001@st.qnu.edu.vn")
                .claim("email_verified", true)
                .expirationTime(Date.from(NOW.plusSeconds(300)))
                .build(), privateKey);
        assertThatThrownBy(() -> verifier.verify(wrongIss))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHENTICATED);

        String expired = signToken(new JWTClaimsSet.Builder()
                .issuer("https://accounts.google.com")
                .audience(List.of(CLIENT_ID))
                .subject("sub-1")
                .claim("email", "sv001@st.qnu.edu.vn")
                .claim("email_verified", true)
                .expirationTime(Date.from(NOW.minusSeconds(10)))
                .build(), privateKey);
        assertThatThrownBy(() -> verifier.verify(expired))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHENTICATED);

        String unverifiedEmail = signToken(new JWTClaimsSet.Builder()
                .issuer("https://accounts.google.com")
                .audience(List.of(CLIENT_ID))
                .subject("sub-1")
                .claim("email", "sv001@st.qnu.edu.vn")
                .claim("email_verified", false)
                .expirationTime(Date.from(NOW.plusSeconds(300)))
                .build(), privateKey);
        assertThatThrownBy(() -> verifier.verify(unverifiedEmail))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHENTICATED);
    }

    @Test
    @DisplayName("Fail-closed 401 khi GOOGLE_CLIENT_ID chưa được cấu hình")
    void rejectsWhenClientIdNotConfigured() {
        NimbusGoogleIdTokenVerifier unconfigured = createVerifier("");
        assertThatThrownBy(() -> unconfigured.verify("any.token.value"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHENTICATED);
    }
}
