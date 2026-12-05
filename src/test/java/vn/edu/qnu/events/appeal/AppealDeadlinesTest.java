package vn.edu.qnu.events.appeal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** QE-157: biên thời hạn khiếu nại theo giờ Việt Nam GMT+7 (A-REV-01). */
class AppealDeadlinesTest {

    @Test
    @DisplayName("Vòng 1: hạn = 23:59:59 GMT+7 của ngày T0 + 5 ngày lịch")
    void round1DeadlineIsEndOfFifthCalendarDayInVietnam() {
        Instant t0 = Instant.parse("2026-12-01T10:00:00+07:00");
        assertThat(AppealDeadlines.round1Deadline(t0)).isEqualTo(Instant.parse("2026-12-06T23:59:59+07:00"));
    }

    @Test
    @DisplayName("Vòng 1: T0 lúc 00:30 sáng giờ VN (vẫn là ngày hôm trước theo UTC) tính theo ngày VN")
    void round1DeadlineUsesVietnamCalendarDateNotUtc() {
        // 2026-12-01 00:30 GMT+7 = 2026-11-30 17:30 UTC
        Instant t0 = Instant.parse("2026-11-30T17:30:00Z");
        assertThat(AppealDeadlines.round1Deadline(t0)).isEqualTo(Instant.parse("2026-12-06T23:59:59+07:00"));
    }

    @Test
    @DisplayName("Còn hạn tới hết giây 23:59:59 (kể cả phần lẻ của giây), hết hạn từ 00:00:00 ngày kế tiếp")
    void windowIsOpenUntilLastSecondInclusive() {
        Instant deadline = Instant.parse("2026-12-06T23:59:59+07:00");
        assertThat(AppealDeadlines.isOpen(Instant.parse("2026-12-06T23:59:58+07:00"), deadline)).isTrue();
        assertThat(AppealDeadlines.isOpen(Instant.parse("2026-12-06T23:59:59+07:00"), deadline)).isTrue();
        assertThat(AppealDeadlines.isOpen(Instant.parse("2026-12-06T23:59:59.999+07:00"), deadline)).isTrue();
        assertThat(AppealDeadlines.isOpen(Instant.parse("2026-12-07T00:00:00+07:00"), deadline)).isFalse();
    }

    @Test
    @DisplayName("Vòng 2: hạn = 23:59:59 GMT+7 của ngày quyết định Vòng 1 + 3 ngày lịch")
    void round2DeadlineIsThreeCalendarDaysAfterDecision() {
        Instant t0 = Instant.parse("2026-12-01T10:00:00+07:00");
        Instant decidedAt = Instant.parse("2026-12-03T15:00:00+07:00");
        assertThat(AppealDeadlines.round2Deadline(t0, decidedAt))
                .isEqualTo(Instant.parse("2026-12-06T23:59:59+07:00"));
    }

    @Test
    @DisplayName("Vòng 2: không vượt trần tuyệt đối T0 + 30 ngày lịch")
    void round2DeadlineIsCappedAtThirtyDaysFromT0() {
        Instant t0 = Instant.parse("2026-11-01T10:00:00+07:00");
        Instant decidedAt = Instant.parse("2026-11-30T10:00:00+07:00");
        assertThat(AppealDeadlines.absoluteDeadline(t0)).isEqualTo(Instant.parse("2026-12-01T23:59:59+07:00"));
        // decidedAt + 3 ngày = 03/12, nhưng trần là 01/12
        assertThat(AppealDeadlines.round2Deadline(t0, decidedAt))
                .isEqualTo(Instant.parse("2026-12-01T23:59:59+07:00"));
    }
}
