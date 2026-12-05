package vn.edu.qnu.events.appeal;

import java.util.UUID;

/** Request body cho các endpoint khiếu nại của sinh viên (sprint2-contract §6). */
public final class AppealRequests {

    private AppealRequests() {
    }

    /** {@code POST /api/v1/events/{id}/appeals}. Sprint 2 không nhận attachments (A-REV-08). */
    public record SubmitAppealRequest(String category, UUID attendanceId, String reason) {
    }

    /** {@code POST /api/v1/appeals/{id}/escalate}. */
    public record EscalateAppealRequest(String reason) {
    }
}
