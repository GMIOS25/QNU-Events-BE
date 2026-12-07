package vn.edu.qnu.events.importer;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import vn.edu.qnu.events.common.ApiError;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.common.GlobalExceptionHandler;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

/**
 * Maps import file-level exceptions and multipart upload errors on {@link StudentImportController}
 * and {@link AcademicCatalogImportController} to standardized {@link ApiError} envelopes.
 */
@RestControllerAdvice(assignableTypes = {StudentImportController.class, AcademicCatalogImportController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ImportExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ImportExceptionHandler.class);

    private final Clock clock;

    public ImportExceptionHandler() {
        this.clock = Clock.systemUTC();
    }

    @Autowired
    public ImportExceptionHandler(ObjectProvider<Clock> clockProvider) {
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    @ExceptionHandler(ImportFileException.class)
    public ResponseEntity<ApiError> handleImportFileException(ImportFileException ex, HttpServletRequest request) {
        String traceId = GlobalExceptionHandler.resolveTraceId(request);
        ImportErrorCode errorCode = ex.getErrorCode();
        log.warn("Import file rejected [{}]: {} (traceId: {})", errorCode, ex.getMessage(), traceId);
        ApiError error = new ApiError(
                errorCode.name(),
                ex.getMessage(),
                ex.getDetails(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(errorCode.getHttpStatus()).body(error);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handleMaxUploadSizeExceeded(
            MaxUploadSizeExceededException ex,
            HttpServletRequest request
    ) {
        String traceId = GlobalExceptionHandler.resolveTraceId(request);
        log.warn("Import upload size exceeded (traceId: {}): {}", traceId, ex.getMessage());
        ImportErrorCode errorCode = ImportErrorCode.FILE_TOO_LARGE;
        ApiError error = new ApiError(
                errorCode.name(),
                errorCode.getDefaultMessage(),
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(errorCode.getHttpStatus()).body(error);
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiError> handleMissingServletRequestPart(
            MissingServletRequestPartException ex,
            HttpServletRequest request
    ) {
        String traceId = GlobalExceptionHandler.resolveTraceId(request);
        log.warn("Import multipart part missing (traceId: {}): {}", traceId, ex.getMessage());
        ImportErrorCode errorCode = ImportErrorCode.FILE_EMPTY;
        ApiError error = new ApiError(
                errorCode.name(),
                errorCode.getDefaultMessage(),
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(errorCode.getHttpStatus()).body(error);
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiError> handleMultipartException(MultipartException ex, HttpServletRequest request) {
        String traceId = GlobalExceptionHandler.resolveTraceId(request);
        log.warn("Import multipart error (traceId: {}): {}", traceId, ex.getMessage());
        ApiError error = new ApiError(
                ErrorCode.VALIDATION_FAILED.name(),
                "Yêu cầu tải tệp không hợp lệ hoặc sai định dạng multipart.",
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.getHttpStatus()).body(error);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiError> handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException ex,
            HttpServletRequest request
    ) {
        String traceId = GlobalExceptionHandler.resolveTraceId(request);
        log.warn("Import unsupported request content type (traceId: {}): {}", traceId, ex.getMessage());
        ImportErrorCode errorCode = ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE;
        ApiError error = new ApiError(
                errorCode.name(),
                "Yêu cầu phải sử dụng định dạng multipart/form-data.",
                Map.of(),
                traceId,
                Instant.now(clock)
        );
        return ResponseEntity.status(errorCode.getHttpStatus()).body(error);
    }
}
