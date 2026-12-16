package vn.edu.qnu.events.registration;

/**
 * Request body for {@code POST /api/v1/restrictions/{id}/lift} ({@code QE-14}).
 */
public record LiftRestrictionRequest(String reason) {
}
