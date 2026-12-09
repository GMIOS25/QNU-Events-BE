package vn.edu.qnu.events.event;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record EventUpsert(
        @NotBlank(message = "Tiêu đề sự kiện không được để trống")
        @Size(min = 3, max = 255, message = "Tiêu đề phải từ 3 đến 255 ký tự")
        String title,

        String description,

        @NotBlank(message = "Địa điểm không được để trống")
        @Size(max = 300, message = "Địa điểm không vượt quá 300 ký tự")
        String location,

        @NotNull(message = "Thời gian bắt đầu không được để trống")
        Instant startAt,

        @NotNull(message = "Thời gian kết thúc không được để trống")
        Instant endAt,

        @NotNull(message = "Hạn chót đăng ký không được để trống")
        Instant registrationDeadline,

        @NotNull(message = "Thời gian mở điểm danh không được để trống")
        Instant attendanceOpenAt,

        @NotNull(message = "Thời gian đóng điểm danh không được để trống")
        Instant attendanceCloseAt,

        AttendanceMethod attendanceMethod,

        @NotNull(message = "Số lượng chỗ không được để trống")
        @Min(value = 1, message = "Số lượng chỗ tối thiểu là 1")
        Integer quotaTotal,

        @NotEmpty(message = "Phải chọn ít nhất một lớp đối tượng tham gia")
        Set<@NotNull(message = "Mã lớp đối tượng không được để trống") UUID> audienceClassIds,

        @NotBlank(message = "Loại hoạt động không được để trống")
        @Size(max = 50, message = "Loại hoạt động không vượt quá 50 ký tự")
        String activityType,

        @NotNull(message = "Điểm rèn luyện không được để trống")
        @Min(value = 0, message = "Điểm rèn luyện phải lớn hơn hoặc bằng 0")
        Integer activityPoints,

        Integer version,

        Double gpsLat,

        Double gpsLng,

        Integer allowedRadiusMeters,

        Instant evidenceDeadline,

        String bannerUrl,

        String organizerUnit,

        String participationConditions,

        String participationFee,

        Boolean allowOfflineSync,

        List<EventPoolUpsert> pools
) {
    @com.fasterxml.jackson.annotation.JsonCreator
    public EventUpsert {
    }

    public EventUpsert(
            String title,
            String description,
            String location,
            Instant startAt,
            Instant endAt,
            Instant registrationDeadline,
            Instant attendanceOpenAt,
            Instant attendanceCloseAt,
            AttendanceMethod attendanceMethod,
            Integer quotaTotal,
            Set<UUID> audienceClassIds,
            String activityType,
            Integer activityPoints,
            Integer version,
            Double gpsLat,
            Double gpsLng,
            Integer allowedRadiusMeters
    ) {
        this(
                title, description, location, startAt, endAt, registrationDeadline,
                attendanceOpenAt, attendanceCloseAt, attendanceMethod, quotaTotal,
                audienceClassIds, activityType, activityPoints, version,
                gpsLat, gpsLng, allowedRadiusMeters,
                null, null, null, null, null, null, null
        );
    }

    public EventUpsert(
            String title,
            String description,
            String location,
            Instant startAt,
            Instant endAt,
            Instant registrationDeadline,
            Instant attendanceOpenAt,
            Instant attendanceCloseAt,
            AttendanceMethod attendanceMethod,
            Integer quotaTotal,
            Set<UUID> audienceClassIds,
            String activityType,
            Integer activityPoints,
            Integer version
    ) {
        this(
                title, description, location, startAt, endAt, registrationDeadline,
                attendanceOpenAt, attendanceCloseAt, attendanceMethod, quotaTotal,
                audienceClassIds, activityType, activityPoints, version,
                null, null, null, null, null, null, null, null, null, null
        );
    }
}
