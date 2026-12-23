package vn.edu.qnu.events.auth;

public record GoogleUserClaims(
        String sub,
        String email,
        boolean emailVerified,
        String hostedDomain
) {
}
