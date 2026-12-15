package vn.edu.qnu.events.attendance;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

/**
 * Kết quả xử lý từng bản ghi trong batch đồng bộ ngoại tuyến (UC019 / QE-33).
 *
 * <p>Mọi trường phản hồi đều định kiểu tường minh (không dùng {@code Map<String, Object>} mờ)
 * để tuân thủ chính sách kiểm soát phơi nhiễm dữ liệu nhạy cảm {@code QE-164}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OfflineSyncItemResult(
        String clientAttemptId,
        String outcome,
        String attendanceStatus,
        String reasonCode,
        String detailReason,
        String message,
        @JsonProperty("isOfflineLateSync")
        boolean isOfflineLateSync,
        int httpStatus,
        boolean replayed,
        UUID attendanceId,
        UUID evidenceId,
        Instant acceptedAt,
        Instant submittedAt,
        Instant syncDeadlineAt,
        Double distanceMeters,
        Integer allowedRadiusMeters,
        Long attemptCount,
        Integer maxAttempts,
        Long remainingAttempts,
        Boolean canRetry
) {
    public OfflineSyncItemResult asReplayed() {
        return new OfflineSyncItemResult(
                clientAttemptId,
                outcome,
                attendanceStatus,
                reasonCode,
                detailReason,
                message,
                isOfflineLateSync,
                httpStatus,
                true,
                attendanceId,
                evidenceId,
                acceptedAt,
                submittedAt,
                syncDeadlineAt,
                distanceMeters,
                allowedRadiusMeters,
                attemptCount,
                maxAttempts,
                remainingAttempts,
                canRetry
        );
    }
}
