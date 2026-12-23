package vn.edu.qnu.events.auth;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.common.ApiException;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final GoogleAuthService googleAuthService;
    private final AuthCookieHelper authCookieHelper;
    private final AuthEndpointRateLimiter authEndpointRateLimiter;

    public AuthController(
            AuthService authService,
            GoogleAuthService googleAuthService,
            AuthCookieHelper authCookieHelper,
            AuthEndpointRateLimiter authEndpointRateLimiter
    ) {
        this.authService = authService;
        this.googleAuthService = googleAuthService;
        this.authCookieHelper = authCookieHelper;
        this.authEndpointRateLimiter = authEndpointRateLimiter;
    }

    @PostMapping("/login")
    @SecurityRequirements
    public LoginResponse login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse response
    ) {
        authEndpointRateLimiter.enforce(httpRequest, "LOGIN");
        AuthService.LoginOutcome outcome = authService.loginWithCookies(request);
        if (outcome.rawRefreshToken() != null) {
            authCookieHelper.addAuthCookies(response, outcome.rawRefreshToken());
        }
        return outcome.response();
    }

    @PostMapping("/google")
    @SecurityRequirements
    public LoginResponse loginWithGoogle(
            @Valid @RequestBody GoogleLoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse response
    ) {
        authEndpointRateLimiter.enforce(httpRequest, "GOOGLE");
        AuthService.LoginOutcome outcome = googleAuthService.loginWithGoogle(request);
        if (outcome.rawRefreshToken() != null) {
            authCookieHelper.addAuthCookies(response, outcome.rawRefreshToken());
        }
        return outcome.response();
    }

    @PostMapping("/refresh")
    @SecurityRequirements
    public LoginResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        authEndpointRateLimiter.enforce(request, "REFRESH");
        authCookieHelper.validateDoubleSubmitCsrf(request);
        String rawRefreshToken = authCookieHelper.extractCookie(request, AuthCookieHelper.REFRESH_COOKIE_NAME);
        try {
            AuthService.LoginOutcome outcome = authService.refresh(rawRefreshToken);
            if (outcome.rawRefreshToken() != null) {
                authCookieHelper.addAuthCookies(response, outcome.rawRefreshToken());
            }
            return outcome.response();
        } catch (ApiException ex) {
            authCookieHelper.clearAuthCookies(response);
            throw ex;
        }
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletResponse response) {
        try {
            authService.logout();
        } finally {
            authCookieHelper.clearAuthCookies(response);
        }
    }

    @PostMapping("/logout-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logoutAll(HttpServletResponse response) {
        try {
            authService.logoutAll();
        } finally {
            authCookieHelper.clearAuthCookies(response);
        }
    }

    @GetMapping("/me")
    public UserInfo getMe() {
        return authService.getMe();
    }
}

