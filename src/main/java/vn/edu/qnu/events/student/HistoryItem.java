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
 * @param evidenceStatus {@code PENDING | ACCEPTED | REJECTED} của minh chứng mới nhất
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
        Instant attendanceAt,
        String method,
        String activityType,
        Integer activityPoints,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String evidenceStatus,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String evidenceRejectionReason,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String appealStatus,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Integer appealRound
) {}
