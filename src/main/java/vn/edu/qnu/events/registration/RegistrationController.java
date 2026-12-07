package vn.edu.qnu.events.registration;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.common.GlobalExceptionHandler;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events/{id}/registrations")
public class RegistrationController {

    private final RegistrationService registrationService;

    public RegistrationController(RegistrationService registrationService) {
        this.registrationService = registrationService;
    }

    @PostMapping
    public ResponseEntity<RegistrationResponse> register(
            @PathVariable("id") UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpRequest
    ) {
        String traceId = GlobalExceptionHandler.resolveTraceId(httpRequest);
        RegistrationResponse response = registrationService.register(id, idempotencyKey, traceId);
        if (response.alreadyRegistered()) {
            return ResponseEntity.ok(response);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/me")
    public ResponseEntity<MyRegistrationResponse> getMyRegistration(@PathVariable("id") UUID id) {
        MyRegistrationResponse response = registrationService.getMyRegistration(id);
        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/me")
    public ResponseEntity<CancelRegistrationResponse> cancelMyRegistration(
            @PathVariable("id") UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpRequest
    ) {
        String traceId = GlobalExceptionHandler.resolveTraceId(httpRequest);
        CancelRegistrationResponse response = registrationService.cancelMyRegistration(id, idempotencyKey, traceId);
        return ResponseEntity.ok(response);
    }
}
