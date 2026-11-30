package vn.edu.qnu.events.evidence;

/**
 * Unchecked storage failure or unsafe key rejection raised by {@link EvidenceStoragePort}.
 */
public class EvidenceStorageException extends RuntimeException {

    public EvidenceStorageException(String message) {
        super(message);
    }

    public EvidenceStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
