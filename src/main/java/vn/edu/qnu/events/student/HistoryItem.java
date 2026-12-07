package vn.edu.qnu.events.student;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/**
 * Một dòng lịch sử tham gia của sinh viên (mỗi sự kiện tối đa 1 dòng).
 *
 * <p>Sprint 2 (QE-58) bổ sung trạng thái minh chứng và khiếu nại. Các trường mới là tùy chọn:
 * vắng mặt trong JSON khi sinh viên chưa nộp minh chứng / chưa khiếu nại.
 *
 * @param attendanceStatus {@code NOT_CHECKED_IN | PENDING | ACCEPTED | REJECTED}
 * @param attendanceId bản ghi điểm danh gắn với minh chứng mới nhất; không có minh chứng thì là bản ghi điểm danh
 *                     đang hiển thị; vắng mặt khi chưa điểm danh. FE gửi giá trị này làm {@code attendanceId}
 *                     khi nộp khiếu nại {@code EVIDENCE_REJECTED}.
 * @param evidenceStatus {@code PENDING | ACCEPTED | REJECTED} của minh chứng mới nhất
 * @param evidenceId id minh chứng mới nhất (cùng minh chứng với {@code evidenceStatus}); FE xem ảnh qua
 *                   {@code GET /api/v1/review/evidences/{evidenceId}/file}. File đã dọn theo thời hạn lưu trữ thì
 *                   endpoint đó trả 404.
 * @param evidenceRejectionReason lý do BCS từ chối, chỉ có khi {@code evidenceStatus = REJECTED}
 * @param appealStatus {@code PENDING | ACCEPTED | REJECTED | EXPIRED} của đơn khiếu nại mới nhất
 * @param appealRound vòng của đơn khiếu nại mới nhất ({@code 1 | 2})
 */
public record HistoryItem(
        UUID eventId,
        String title,
        Instant startAt,
        String location,
        String registrationStatus,
        Instant registeredAt,
        String attendanceStatus,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID attendanceId,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Instant attendanceAt,
        String method,
        String activityType,
        Integer activityPoints,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String evidenceStatus,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID evidenceId,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String evidenceRejectionReason,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String appealStatus,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Integer appealRound
) {}
