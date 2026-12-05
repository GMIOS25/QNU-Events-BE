package vn.edu.qnu.events.evidence;

/**
 * Request payload for {@code POST /api/v1/review/evidences/{id}/reject}.
 * {@code reason} is required and must be 1–255 characters after trimming ({@code REQ-REV-004}).
 */
public record RejectEvidenceRequest(String reason) {
}
