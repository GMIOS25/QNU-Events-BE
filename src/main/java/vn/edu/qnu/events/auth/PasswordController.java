package vn.edu.qnu.events.auth;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class PasswordController {

    private final PasswordService passwordService;
    private final AuthCookieHelper authCookieHelper;

    public PasswordController(PasswordService passwordService, AuthCookieHelper authCookieHelper) {
        this.passwordService = passwordService;
        this.authCookieHelper = authCookieHelper;
    }

    @PostMapping("/change-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@Valid @RequestBody PasswordChangeRequest request, HttpServletResponse response) {
        passwordService.changeOwnPassword(request);
        authCookieHelper.clearAuthCookies(response);
    }

    @PostMapping("/forgot-password")
    @SecurityRequirements
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ForgotPasswordResponse forgotPassword(@Valid @RequestBody ForgotPasswordRequest request,
                                                 HttpServletRequest httpRequest) {
        passwordService.forgotPassword(request.email(), httpRequest.getRemoteAddr());
        return new ForgotPasswordResponse(ForgotPasswordResponse.MESSAGE);
    }

    @PostMapping("/reset-password")
    @SecurityRequirements
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(@Valid @RequestBody TokenPasswordRequest request) {
        passwordService.redeem(CredentialPurpose.PASSWORD_RESET, request);
    }

    @PostMapping("/activate")
    @SecurityRequirements
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void activate(@Valid @RequestBody TokenPasswordRequest request) {
        passwordService.redeem(CredentialPurpose.ACTIVATION, request);
    }
}
