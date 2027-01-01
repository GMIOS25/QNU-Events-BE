package vn.edu.qnu.events.evidence;

import java.util.UUID;

/**
 * Distinct event option for the BCS evidence review event filter dropdown ({@code QE-226}).
 */
public record ReviewEventOption(UUID id, String title) {
}
