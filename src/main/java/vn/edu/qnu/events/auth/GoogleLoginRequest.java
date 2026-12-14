package vn.edu.qnu.events.auth;

import jakarta.validation.constraints.NotBlank;

public record GoogleLoginRequest(
        @NotBlank(message = "idToken không được để trống.") String idToken,
        Boolean rememberMe
) {
    public GoogleLoginRequest(String idToken) {
        this(idToken, false);
    }

    public boolean isRememberMe() {
        return Boolean.TRUE.equals(rememberMe);
    }
}
