package vn.edu.qnu.events.evidence;

/**
 * Optional request payload for {@code POST /api/v1/review/evidences/{id}/approve}.
 */
public record ApproveEvidenceRequest(String note) {
}
