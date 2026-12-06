package vn.edu.qnu.events.importer;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Unchecked exception thrown when an uploaded import file fails file-level or structural validation.
 */
public class ImportFileException extends RuntimeException {

    private final ImportErrorCode errorCode;
    private final Map<String, Object> details;

    public ImportFileException(ImportErrorCode errorCode) {
        this(errorCode, Objects.requireNonNull(errorCode, "errorCode must not be null").getDefaultMessage(), null);
    }

    public ImportFileException(ImportErrorCode errorCode, String message) {
        this(errorCode, message, null);
    }

    public ImportFileException(ImportErrorCode errorCode, String message, Map<String, Object> details) {
        super(message != null ? message : Objects.requireNonNull(errorCode, "errorCode must not be null").getDefaultMessage());
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
        this.details = details == null || details.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }

    public ImportErrorCode getErrorCode() {
        return errorCode;
    }

    public Map<String, Object> getDetails() {
        return details;
    }
}
