package vn.edu.qnu.events.attendance;

import java.util.UUID;

public record EvidenceCheckInResponse(
        UUID attendanceId,
        UUID evidenceId,
        String status
) {
}
