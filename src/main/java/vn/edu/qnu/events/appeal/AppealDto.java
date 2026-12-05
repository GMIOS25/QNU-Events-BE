package vn.edu.qnu.events.appeal;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/**
 * Đơn khiếu nại theo {@code sprint2-contract.md} §6 (A-REV-07).
 * Trường tùy chọn vắng mặt trong JSON khi không có dữ liệu. Không trả {@code decidedBy}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AppealDto(
        UUID id,
        UUID eventId,
        String eventTitle,
        UUID attendanceId,
        int round,
        UUID parentAppealId,
        String category,
        String assignedRole,
        String status,
        String reason,
        Instant t0At,
        Instant deadlineAt,
        Instant createdAt,
        Instant decidedAt,
        String decidedRole,
        String decisionNote,
        boolean canEscalate,
        Instant escalateDeadlineAt,
        AppealStudent student,
        // ---- Chỉ trả cho người xử lý đơn (CVHT/Owner) ----
        /** Minh chứng mới nhất liên quan để mở {@code GET /api/v1/review/evidences/{id}/file}. */
        UUID evidenceId,
        /** Tóm tắt Vòng 1 cho đơn Vòng 2 (Owner không đọc được đơn Vòng 1 trong hàng chờ của mình). */
        String parentReason,
        String parentDecisionNote,
        Instant parentDecidedAt
) {

    /** Chỉ trả cho người xử lý đơn (QE-60); không có email cá nhân. */
    public record AppealStudent(String studentCode, String fullName) {
    }
}
