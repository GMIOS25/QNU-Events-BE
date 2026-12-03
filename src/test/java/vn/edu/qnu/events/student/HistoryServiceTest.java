package vn.edu.qnu.events.student;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class HistoryServiceTest {

    private final HistoryService historyService = new HistoryService(
            mock(JdbcTemplate.class),
            Clock.fixed(Instant.parse("2026-11-24T12:00:00Z"), ZoneOffset.UTC)
    );

    @Test
    @DisplayName("academicYear thiếu phần sau dấu '-' hoặc quá nhiều dấu '-' không ném 500 (BUG-06)")
    void malformedAcademicYearReturnsNullSafely() {
        assertThat(historyService.resolveDateRange("2026-", 1)).isNull();
        assertThat(historyService.resolveDateRange("-2027", 1)).isNull();
        assertThat(historyService.resolveDateRange("2026-2027-2028", 1)).isNull();
        assertThat(historyService.resolveDateRange("9999999999", 1)).isNull();
        assertThat(historyService.resolveDateRange("2027-2026", 1)).isNull();
        assertThat(historyService.resolveDateRange("abc", null)).isNull();
    }

    @Test
    @DisplayName("academicYear và semester hợp lệ trả về khoảng thời gian chính xác theo giờ Việt Nam GMT+7 (QE-58)")
    void validAcademicYearResolvesCorrectRange() {
        var sem1 = historyService.resolveDateRange("2026-2027", 1);
        assertThat(sem1).isNotNull();
        assertThat(sem1.from()).isEqualTo(Instant.parse("2026-09-01T00:00:00+07:00"));
        assertThat(sem1.to()).isEqualTo(Instant.parse("2027-01-31T23:59:59.999999999+07:00"));

        var sem2 = historyService.resolveDateRange("2026-2027", 2);
        assertThat(sem2).isNotNull();
        assertThat(sem2.from()).isEqualTo(Instant.parse("2027-02-01T00:00:00+07:00"));
        assertThat(sem2.to()).isEqualTo(Instant.parse("2027-06-30T23:59:59.999999999+07:00"));

        var sem3 = historyService.resolveDateRange("2026-2027", 3);
        assertThat(sem3).isNotNull();
        assertThat(sem3.from()).isEqualTo(Instant.parse("2027-07-01T00:00:00+07:00"));
        assertThat(sem3.to()).isEqualTo(Instant.parse("2027-08-31T23:59:59.999999999+07:00"));

        var fullYear = historyService.resolveDateRange("2026", null);
        assertThat(fullYear).isNotNull();
        assertThat(fullYear.from()).isEqualTo(Instant.parse("2026-09-01T00:00:00+07:00"));
        assertThat(fullYear.to()).isEqualTo(Instant.parse("2027-08-31T23:59:59.999999999+07:00"));
    }

    @Test
    @DisplayName("Biên học kỳ: 01:00 sáng 01/09 giờ VN (= 18:00 UTC 31/08) thuộc HK1; 23:30 tối 31/01 giờ VN cũng thuộc HK1 (QE-58)")
    void semesterBoundariesUseVietnamTime() {
        var sem1 = historyService.resolveDateRange("2026-2027", 1);
        Instant earlyFirstDayVn = Instant.parse("2026-08-31T18:00:00Z");
        Instant lateLastDayVn = Instant.parse("2027-01-31T16:30:00Z");
        Instant firstSecondAfterSem1Vn = Instant.parse("2027-01-31T17:00:00Z");

        assertThat(earlyFirstDayVn).isBetween(sem1.from(), sem1.to());
        assertThat(lateLastDayVn).isBetween(sem1.from(), sem1.to());
        assertThat(firstSecondAfterSem1Vn).isAfter(sem1.to());
    }
}
