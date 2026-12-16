package vn.edu.qnu.events.event;

import java.time.Instant;
import java.util.UUID;

/** Một sự kiện trên lịch tuần/tháng; chi tiết đầy đủ lấy qua GET /api/v1/events/{id}. */
public record CalendarEventItem(
        UUID id,
        String title,
        String location,
        Instant startAt,
        Instant endAt,
        EventStatus status,
        String activityType,
        int activityPoints,
        String cancelReason,
        String myRegistrationStatus
) {
    static CalendarEventItem from(Event event, String registrationStatus) {
        return new CalendarEventItem(
                event.getId(),
                event.getTitle(),
                event.getLocation(),
                event.getStartAt(),
                event.getEndAt(),
                event.getStatus(),
                event.getActivityType(),
                event.getActivityPoints(),
                event.getCancelReason(),
                registrationStatus
        );
    }
}
