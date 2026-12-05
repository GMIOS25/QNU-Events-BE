package vn.edu.qnu.events.attendance;

import java.util.UUID;

public record ProxyEvidenceCheckInResponse(
        UUID attendanceId,
        UUID evidenceId,
        String status,
        boolean isProxy
) {
}
