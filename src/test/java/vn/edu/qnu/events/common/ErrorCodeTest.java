package vn.edu.qnu.events.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorCodeTest {

    @Test
    @DisplayName("Toàn bộ catalog ErrorCode chuẩn trong docs/api/error-codes.md phải tồn tại và ánh xạ đúng HTTP status + message")
    void allCanonicalErrorCodesPresentWithExpectedStatusAndMessage() {
        Map<String, HttpStatus> expectedCatalog = Map.ofEntries(
                Map.entry("VALIDATION_FAILED", HttpStatus.BAD_REQUEST),
                Map.entry("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED),
                Map.entry("INVALID_CREDENTIALS", HttpStatus.UNAUTHORIZED),
                Map.entry("SESSION_REVOKED", HttpStatus.UNAUTHORIZED),
                Map.entry("SESSION_EXPIRED", HttpStatus.UNAUTHORIZED),
                Map.entry("FORBIDDEN", HttpStatus.FORBIDDEN),
                Map.entry("NOT_IN_AUDIENCE", HttpStatus.FORBIDDEN),
                Map.entry("NOT_REGISTERED", HttpStatus.FORBIDDEN),
                Map.entry("STUDENT_PENALIZED", HttpStatus.FORBIDDEN),
                Map.entry("OAUTH_DOMAIN_NOT_ALLOWED", HttpStatus.FORBIDDEN),
                Map.entry("OAUTH_ACCOUNT_NOT_PROVISIONED", HttpStatus.FORBIDDEN),
                Map.entry("OAUTH_IDENTITY_MISMATCH", HttpStatus.FORBIDDEN),
                Map.entry("PASSWORD_CHANGE_REQUIRED", HttpStatus.FORBIDDEN),
                Map.entry("NOT_FOUND", HttpStatus.NOT_FOUND),
                Map.entry("EVENT_NOT_PUBLISHED", HttpStatus.CONFLICT),
                Map.entry("REGISTRATION_CLOSED", HttpStatus.CONFLICT),
                Map.entry("CAPACITY_FULL", HttpStatus.CONFLICT),
                Map.entry("PREVIEW_REQUIRED", HttpStatus.CONFLICT),
                Map.entry("PREVIEW_OUTDATED", HttpStatus.CONFLICT),
                Map.entry("VERSION_CONFLICT", HttpStatus.CONFLICT),
                Map.entry("CANCELLATION_CUTOFF_PASSED", HttpStatus.CONFLICT),
                Map.entry("ATTENDANCE_NOT_OPEN", HttpStatus.CONFLICT),
                Map.entry("GPS_NOT_CONFIGURED", HttpStatus.CONFLICT),
                Map.entry("ALREADY_CHECKED_IN", HttpStatus.CONFLICT),
                Map.entry("ATTEMPT_LIMIT_REACHED", HttpStatus.CONFLICT),
                Map.entry("APPEAL_NOT_ELIGIBLE", HttpStatus.CONFLICT),
                Map.entry("APPEAL_WINDOW_CLOSED", HttpStatus.CONFLICT),
                Map.entry("APPEAL_ALREADY_SUBMITTED", HttpStatus.CONFLICT),
                Map.entry("QR_MALFORMED", HttpStatus.UNPROCESSABLE_ENTITY),
                Map.entry("QR_BAD_SIGNATURE", HttpStatus.UNPROCESSABLE_ENTITY),
                Map.entry("QR_WRONG_EVENT", HttpStatus.UNPROCESSABLE_ENTITY),
                Map.entry("QR_EXPIRED", HttpStatus.UNPROCESSABLE_ENTITY),
                Map.entry("QR_FROM_FUTURE", HttpStatus.UNPROCESSABLE_ENTITY),
                Map.entry("GPS_OUT_OF_RANGE", HttpStatus.UNPROCESSABLE_ENTITY),
                Map.entry("INVALID_EVIDENCE_FILE", HttpStatus.UNPROCESSABLE_ENTITY),
                Map.entry("OFFLINE_SYNC_WINDOW_EXPIRED", HttpStatus.UNPROCESSABLE_ENTITY),
                Map.entry("RATE_LIMIT_EXCEEDED", HttpStatus.TOO_MANY_REQUESTS),
                Map.entry("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR)
        );

        assertThat(ErrorCode.values()).hasSize(expectedCatalog.size());

        expectedCatalog.forEach((codeName, status) -> {
            ErrorCode code = ErrorCode.valueOf(codeName);
            assertThat(code.getHttpStatus())
                    .as("HTTP status for %s", codeName)
                    .isEqualTo(status);
            assertThat(code.getDefaultMessage())
                    .as("Default message for %s", codeName)
                    .isNotBlank();

            ApiError apiError = ApiError.of(code, "trace-" + codeName);
            assertThat(apiError.code()).isEqualTo(codeName);
            assertThat(apiError.message()).isEqualTo(code.getDefaultMessage());
            assertThat(apiError.traceId()).isEqualTo("trace-" + codeName);
        });
    }
}
