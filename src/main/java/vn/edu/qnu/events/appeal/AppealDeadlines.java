package vn.edu.qnu.events.appeal;

import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * Tính hạn khiếu nại theo A-REV-01: ngày lịch giờ Việt Nam (GMT+7), kết thúc lúc 23:59:59 ngày cuối.
 * <ul>
 *   <li>Vòng 1: tối đa 5 ngày lịch từ {@code T0}.</li>
 *   <li>Vòng 2: tối đa 3 ngày lịch từ kết quả Vòng 1, không vượt trần.</li>
 *   <li>Trần tuyệt đối: 30 ngày lịch từ {@code T0}.</li>
 * </ul>
 */
final class AppealDeadlines {

    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    static final int ROUND1_DAYS = 5;
    static final int ROUND2_DAYS = 3;
    static final int ABSOLUTE_DAYS = 30;

    private AppealDeadlines() {
    }

    /** 23:59:59 (GMT+7) của ngày {@code anchor + days} tính theo lịch Việt Nam. */
    static Instant endOfDayAfter(Instant anchor, int days) {
        return anchor.atZone(ZONE).toLocalDate()
                .plusDays(days)
                .atTime(23, 59, 59)
                .atZone(ZONE)
                .toInstant();
    }

    static Instant round1Deadline(Instant t0) {
        return endOfDayAfter(t0, ROUND1_DAYS);
    }

    static Instant absoluteDeadline(Instant t0) {
        return endOfDayAfter(t0, ABSOLUTE_DAYS);
    }

    static Instant round2Deadline(Instant t0, Instant round1DecidedAt) {
        Instant byDecision = endOfDayAfter(round1DecidedAt, ROUND2_DAYS);
        Instant absolute = absoluteDeadline(t0);
        return byDecision.isBefore(absolute) ? byDecision : absolute;
    }

    /** Còn hạn khi {@code now} chưa vượt quá giây 23:59:59 của hạn chót. */
    static boolean isOpen(Instant now, Instant deadline) {
        return !now.truncatedTo(ChronoUnit.SECONDS).isAfter(deadline);
    }
}
