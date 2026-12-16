package vn.edu.qnu.events.event;

import java.time.Duration;

/** Khung thời gian tối đa của một lần tra lịch, theo tham số {@code view} của GET /api/v1/events/calendar. */
public enum CalendarView {
    WEEK(Duration.ofDays(7)),
    MONTH(Duration.ofDays(42));

    private final Duration maxWindow;

    CalendarView(Duration maxWindow) {
        this.maxWindow = maxWindow;
    }

    public Duration maxWindow() {
        return maxWindow;
    }
}
