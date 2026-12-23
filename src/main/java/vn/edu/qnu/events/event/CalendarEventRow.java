package vn.edu.qnu.events.event;

import java.time.Instant;
import java.util.UUID;

/** Dòng sự kiện cho lịch, lấy thẳng các cột cần thiết thay vì nạp entity {@link Event}. */
public record CalendarEventRow(
        UUID id,
        String title,
        String location,
        Instant startAt,
        Instant endAt,
        EventStatus status,
        String activityType,
        int activityPoints,
        String cancelReason
) {
}
