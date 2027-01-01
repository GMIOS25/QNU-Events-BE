package vn.edu.qnu.events.event;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Một dòng trong danh sách người tham gia mà chủ sự kiện theo dõi: lần đăng ký mới nhất của sinh viên cho sự kiện
 * và trạng thái điểm danh tương ứng.
 *
 * @param attendanceStatus {@code NOT_CHECKED_IN | ACCEPTED | PENDING | REJECTED}; {@code PENDING} là minh chứng
 *                         đang chờ duyệt, chưa được tính là đã điểm danh
 */
public record EventParticipantItem(
        UUID studentId,
        String studentCode,
        String fullName,
        String className,
        RegistrationStatus status,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID poolId,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Long waitOrder,
        String attendanceStatus,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String attendanceMethod,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Instant attendanceAt,
        Instant registeredAt,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Boolean suspiciousFlag,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String suspiciousReason,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Double checkinDistanceMeters,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Double gpsAccuracyMeters
) {}
