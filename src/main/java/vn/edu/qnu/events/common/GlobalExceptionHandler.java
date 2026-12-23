package vn.edu.qnu.events.common;

import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final Clock clock;

    public GlobalExceptionHandler() {
        this.clock = Clock.systemUTC();
    }

    @org.springframework.beans.factory.annotation.Autowired
    public GlobalExceptionHandler(org.springframework.beans.factory.ObjectProvider<Clock> clockProvider) {
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    public GlobalExceptionHandler(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> handleApiException(ApiException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.warn("Business error [{}]: {} (traceId: {})", ex.getErrorCode(), ex.getMessage(), traceId);
        ApiError error = new ApiError(
                ex.getErrorCode().name(),
                ex.getMessage(),
                ex.getDetails(),
                traceId,
                Instant.now(clock)
        );
        ResponseEntity.BodyBuilder responseBuilder = ResponseEntity.status(ex.getErrorCode().getHttpStatus());
        if (ex.getErrorCode() == ErrorCode.RATE_LIMIT_EXCEEDED
                && ex.getDetails() != null
                && ex.getDetails().get("retryAfterSeconds") instanceof Number retryAfter) {
            responseBuilder.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1L, retryAfter.longValue())));
        }
        return responseBuilder.body(error);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidationException(MethodArgumentNotValidException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        Map<String, String> fieldErrors = new HashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.put(fieldError.getField(), fieldError.getDefaultMessage());
        }

        Map<String, Object> details = Map.of("fields", fieldErrors);
        ApiError error = new ApiError(
                ErrorCode.VALIDATION_FAILED.name(),
                ErrorCode.VALIDATION_FAILED.getDefaultMessage(),
                details,
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.getHttpStatus()).body(error);
    }

    @ExceptionHandler({ConstraintViolationException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<ApiError> handleBadRequestExceptions(Exception ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ApiError error = new ApiError(
                ErrorCode.VALIDATION_FAILED.name(),
                "Dữ liệu yêu cầu không hợp lệ hoặc sai định dạng.",
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.getHttpStatus()).body(error);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        String paramName = ex.getName() != null ? ex.getName() : "parameter";
        ApiError error = new ApiError(
                ErrorCode.VALIDATION_FAILED.name(),
                "Tham số '" + paramName + "' không đúng định dạng.",
                Map.of("fields", Map.of(paramName, "Giá trị không đúng định dạng yêu cầu.")),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.getHttpStatus()).body(error);
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MissingRequestHeaderException.class})
    public ResponseEntity<ApiError> handleMissingParameter(Exception ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ApiError error = new ApiError(
                ErrorCode.VALIDATION_FAILED.name(),
                "Thiếu tham số hoặc header bắt buộc trong yêu cầu.",
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.getHttpStatus()).body(error);
    }

    @ExceptionHandler({PropertyReferenceException.class, InvalidDataAccessApiUsageException.class})
    public ResponseEntity<ApiError> handleInvalidQueryUsage(Exception ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ApiError error = new ApiError(
                ErrorCode.VALIDATION_FAILED.name(),
                "Tham số sắp xếp hoặc truy vấn không hợp lệ.",
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.getHttpStatus()).body(error);
    }

    @ExceptionHandler({ObjectOptimisticLockingFailureException.class, OptimisticLockException.class})
    public ResponseEntity<ApiError> handleOptimisticLockingFailure(Exception ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ApiError error = new ApiError(
                ErrorCode.VERSION_CONFLICT.name(),
                ErrorCode.VERSION_CONFLICT.getDefaultMessage(),
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.VERSION_CONFLICT.getHttpStatus()).body(error);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ApiError error = new ApiError(
                ErrorCode.FORBIDDEN.name(),
                ErrorCode.FORBIDDEN.getDefaultMessage(),
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.FORBIDDEN.getHttpStatus()).body(error);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiError> handleAuthentication(AuthenticationException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ApiError error = new ApiError(
                ErrorCode.UNAUTHENTICATED.name(),
                ErrorCode.UNAUTHENTICATED.getDefaultMessage(),
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.UNAUTHENTICATED.getHttpStatus()).body(error);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNoResourceFound(NoResourceFoundException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        ApiError error = new ApiError(
                ErrorCode.NOT_FOUND.name(),
                ErrorCode.NOT_FOUND.getDefaultMessage(),
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.NOT_FOUND.getHttpStatus()).body(error);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrityViolation(DataIntegrityViolationException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.warn("Data integrity violation (traceId: {}): {}", traceId, describeDataIntegrityViolation(ex));
        ApiError error = new ApiError(
                ErrorCode.VERSION_CONFLICT.name(),
                "Xung đột dữ liệu hoặc vi phạm ràng buộc toàn vẹn.",
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.VERSION_CONFLICT.getHttpStatus()).body(error);
    }

    /**
     * Trích xuất tên constraint và SQLState ở mức tối thiểu để ghi log chẩn đoán, tuyệt đối không
     * ghi {@code SQLException.getMessage()} gốc vì PostgreSQL thường nhúng PII (email, MSSV) trong Detail.
     */
    static String describeDataIntegrityViolation(Throwable ex) {
        String constraintName = null;
        String sqlState = null;
        Throwable current = ex;
        Throwable mostSpecific = ex;
        int depth = 0;
        while (current != null && depth++ < 16) {
            mostSpecific = current;
            if (current instanceof org.hibernate.exception.ConstraintViolationException cve) {
                if (constraintName == null && cve.getConstraintName() != null) {
                    constraintName = cve.getConstraintName();
                }
                if (sqlState == null && cve.getSQLState() != null) {
                    sqlState = cve.getSQLState();
                }
            }
            if (current instanceof java.sql.SQLException sqlEx && sqlState == null && sqlEx.getSQLState() != null) {
                sqlState = sqlEx.getSQLState();
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        String causeType = mostSpecific != null ? mostSpecific.getClass().getSimpleName() : "Unknown";
        return "sqlState=" + (sqlState != null ? sqlState : "unknown")
                + ", constraint=" + (constraintName != null ? constraintName : "unknown")
                + ", cause=" + causeType;
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handleMaxUploadSizeExceeded(MaxUploadSizeExceededException ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        String requestUri = request != null ? request.getRequestURI() : null;
        log.warn("Upload size exceeded (traceId: {}, uri: {}): {}", traceId, requestUri, ex.getMessage());

        if (isEvidenceUploadPath(requestUri)) {
            ApiError error = new ApiError(
                    ErrorCode.INVALID_EVIDENCE_FILE.name(),
                    ErrorCode.INVALID_EVIDENCE_FILE.getDefaultMessage(),
                    Map.of(),
                    traceId,
                    Instant.now(clock)
            );
            return ResponseEntity.status(ErrorCode.INVALID_EVIDENCE_FILE.getHttpStatus()).body(error);
        }

        if (isAdminImportPath(requestUri)) {
            ApiError error = new ApiError(
                    "FILE_TOO_LARGE",
                    "Kích thước tệp vượt quá giới hạn 10MB.",
                    Map.of(),
                    traceId,
                    Instant.now(clock)
            );
            return ResponseEntity.status(HttpStatus.valueOf(413)).body(error);
        }

        ApiError error = new ApiError(
                ErrorCode.VALIDATION_FAILED.name(),
                "Kích thước tệp tải lên vượt quá giới hạn cho phép.",
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.getHttpStatus()).body(error);
    }

    private static boolean isEvidenceUploadPath(String requestUri) {
        return requestUri != null
                && requestUri.matches("^/api/v1/events/[^/]+/attendance/(evidence|proxy)/?$");
    }

    private static boolean isAdminImportPath(String requestUri) {
        return requestUri != null
                && requestUri.matches("^/api/v1/admin/imports/(students|departments|specializations|intake-programs|classes)/?$");
    }

    @ExceptionHandler({MissingServletRequestPartException.class, MultipartException.class})
    public ResponseEntity<ApiError> handleMultipartException(Exception ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.warn("Multipart request error (traceId: {}): {}", traceId, ex.getMessage());
        ApiError error = new ApiError(
                ErrorCode.VALIDATION_FAILED.name(),
                "Yêu cầu tải tệp không hợp lệ hoặc thiếu dữ liệu multipart.",
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.getHttpStatus()).body(error);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleGenericException(Exception ex, HttpServletRequest request) {
        String traceId = resolveTraceId(request);
        log.error("Unhandled server exception (traceId: {}): {}", traceId, ex.getMessage(), ex);
        ApiError error = new ApiError(
                ErrorCode.INTERNAL_ERROR.name(),
                ErrorCode.INTERNAL_ERROR.getDefaultMessage(),
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.getHttpStatus()).body(error);
    }

    public static String resolveTraceId(HttpServletRequest request) {
        if (request == null) {
            return UUID.randomUUID().toString();
        }
        String headerTraceId = request.getHeader("X-Request-Id");
        if (headerTraceId == null || headerTraceId.isBlank()) {
            headerTraceId = request.getHeader("X-Trace-Id");
        }
        return (headerTraceId != null && !headerTraceId.isBlank()) ? headerTraceId : UUID.randomUUID().toString();
    }
}

