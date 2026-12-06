package vn.edu.qnu.events.event;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EventStateTransitionTest {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");
    private static final Instant REGISTRATION_DEADLINE = NOW.plus(1, ChronoUnit.DAYS);
    private static final Instant ATTENDANCE_OPEN_AT = NOW.minus(1, ChronoUnit.HOURS);
    private static final Instant ATTENDANCE_CLOSE_AT = NOW.plus(1, ChronoUnit.HOURS);

    @Test
    @DisplayName("CLOSE_REG đặt cờ đóng sớm; lặp lại không đổi gì")
    void closeRegistration() {
        Event event = publishedEvent(NOW.plus(1, ChronoUnit.DAYS), NOW.minus(1, ChronoUnit.HOURS), NOW.plus(1, ChronoUnit.HOURS));

        EventStateTransition.Result first = EventStateTransition.apply(event, EventStateAction.CLOSE_REG, NOW);
        EventStateTransition.Result second = EventStateTransition.apply(event, EventStateAction.CLOSE_REG, NOW);

        assertThat(event.isRegistrationClosedEarly()).isTrue();
        assertThat(first.changed()).isTrue();
        assertThat(first.from()).isEqualTo("OPEN");
        assertThat(first.to()).isEqualTo("CLOSED");
        assertThat(second.changed()).isFalse();
    }

    @Test
    @DisplayName("OPEN_REG mở lại khi chưa quá hạn gốc; chưa từng đóng thì không đổi gì")
    void openRegistrationBeforeOriginalDeadline() {
        Event event = publishedEvent(NOW.plus(1, ChronoUnit.DAYS), NOW.minus(1, ChronoUnit.HOURS), NOW.plus(1, ChronoUnit.HOURS));

        EventStateTransition.Result untouched = EventStateTransition.apply(event, EventStateAction.OPEN_REG, NOW);
        assertThat(untouched.changed()).isFalse();

        EventStateTransition.apply(event, EventStateAction.CLOSE_REG, NOW);
        EventStateTransition.Result reopened = EventStateTransition.apply(event, EventStateAction.OPEN_REG, NOW);

        assertThat(event.isRegistrationClosedEarly()).isFalse();
        assertThat(reopened.changed()).isTrue();
        assertThat(reopened.from()).isEqualTo("CLOSED");
        assertThat(reopened.to()).isEqualTo("OPEN");
    }

    @Test
    @DisplayName("OPEN_REG sau hạn đăng ký gốc bị từ chối REGISTRATION_CLOSED")
    void openRegistrationAfterOriginalDeadlineIsRejected() {
        Event event = publishedEvent(NOW.minus(1, ChronoUnit.HOURS), NOW.minus(1, ChronoUnit.HOURS), NOW.plus(1, ChronoUnit.HOURS));
        EventStateTransition.apply(event, EventStateAction.CLOSE_REG, NOW);

        EventStateTransition.Result result = EventStateTransition.apply(event, EventStateAction.OPEN_REG, NOW);

        assertThat(result.changed()).isFalse();
        assertThat(result.rejection().reasonCode()).isEqualTo(ErrorCode.REGISTRATION_CLOSED.name());
        assertThat(result.rejection().exception().getErrorCode()).isEqualTo(ErrorCode.REGISTRATION_CLOSED);
        assertThat(event.isRegistrationClosedEarly()).isTrue();
    }

    @Test
    @DisplayName("OPEN_REG đúng thời điểm hạn đăng ký gốc vẫn mở lại được; quá hạn 1 giây thì bị từ chối")
    void openRegistrationAtTheOriginalDeadlineBoundary() {
        Event atDeadline = closedEarly(NOW);
        Event oneSecondLate = closedEarly(NOW);

        EventStateTransition.Result atBoundary = EventStateTransition.apply(atDeadline, EventStateAction.OPEN_REG, NOW);
        EventStateTransition.Result late = EventStateTransition.apply(oneSecondLate, EventStateAction.OPEN_REG, NOW.plus(1, ChronoUnit.SECONDS));

        assertThat(atBoundary.changed()).isTrue();
        assertThat(atDeadline.isRegistrationClosedEarly()).isFalse();
        assertThat(late.changed()).isFalse();
        assertThat(late.rejection().reasonCode()).isEqualTo(ErrorCode.REGISTRATION_CLOSED.name());
        assertThat(oneSecondLate.isRegistrationClosedEarly()).isTrue();
    }

    @Test
    @DisplayName("CLOSE_ATT trong khung điểm danh chuyển sang CLOSED; lặp lại không đổi gì")
    void closeAttendanceInsideWindow() {
        Event event = publishedEvent(REGISTRATION_DEADLINE, ATTENDANCE_OPEN_AT, ATTENDANCE_CLOSE_AT);

        EventStateTransition.Result first = EventStateTransition.apply(event, EventStateAction.CLOSE_ATT, NOW);
        EventStateTransition.Result second = EventStateTransition.apply(event, EventStateAction.CLOSE_ATT, NOW);

        assertThat(event.getAttendanceManualState()).isEqualTo(AttendanceManualState.CLOSED);
        assertThat(first.changed()).isTrue();
        assertThat(first.from()).isEqualTo("AUTO");
        assertThat(first.to()).isEqualTo("CLOSED");
        assertThat(second.changed()).isFalse();
    }

    @Test
    @DisplayName("CLOSE_ATT ngoài khung điểm danh bị từ chối ATTENDANCE_NOT_OPEN, kể cả khi đã đóng từ trước")
    void closeAttendanceOutsideWindowIsRejected() {
        Event beforeWindow = publishedEvent(REGISTRATION_DEADLINE, NOW.plus(1, ChronoUnit.HOURS), NOW.plus(2, ChronoUnit.HOURS));
        Event afterWindow = publishedEvent(REGISTRATION_DEADLINE, NOW.minus(2, ChronoUnit.HOURS), NOW.minus(1, ChronoUnit.HOURS));
        // Đã đóng trong khung từ trước; giờ đã qua attendanceCloseAt nên không còn thao tác nào mở lại được
        EventStateTransition.apply(afterWindow, EventStateAction.CLOSE_ATT, NOW.minus(90, ChronoUnit.MINUTES));

        for (Event event : new Event[] {beforeWindow, afterWindow}) {
            EventStateTransition.Result result = EventStateTransition.apply(event, EventStateAction.CLOSE_ATT, NOW);

            assertThat(result.changed()).isFalse();
            assertThat(result.rejection().reasonCode()).isEqualTo(ErrorCode.ATTENDANCE_NOT_OPEN.name());
            assertThat(result.rejection().exception().getErrorCode()).isEqualTo(ErrorCode.ATTENDANCE_NOT_OPEN);
        }
        assertThat(beforeWindow.getAttendanceManualState()).isEqualTo(AttendanceManualState.AUTO);
        assertThat(afterWindow.getAttendanceManualState()).isEqualTo(AttendanceManualState.CLOSED);
    }

    @Test
    @DisplayName("Biên khung điểm danh: đúng attendanceOpenAt và attendanceCloseAt thì nhận, lệch 1 giây ra ngoài thì từ chối")
    void attendanceWindowBoundaries() {
        for (EventStateAction action : new EventStateAction[] {
                EventStateAction.OPEN_ATT, EventStateAction.AUTO_ATT, EventStateAction.CLOSE_ATT}) {
            Event atOpen = publishedEvent(REGISTRATION_DEADLINE, NOW, ATTENDANCE_CLOSE_AT);
            Event justBeforeOpen = publishedEvent(REGISTRATION_DEADLINE, NOW.plus(1, ChronoUnit.SECONDS), ATTENDANCE_CLOSE_AT);
            Event atClose = publishedEvent(REGISTRATION_DEADLINE, ATTENDANCE_OPEN_AT, NOW);
            Event justAfterClose = publishedEvent(REGISTRATION_DEADLINE, ATTENDANCE_OPEN_AT, NOW.minus(1, ChronoUnit.SECONDS));

            assertThat(EventStateTransition.apply(atOpen, action, NOW).rejection())
                    .as("%s đúng attendanceOpenAt không bị từ chối", action).isNull();
            assertThat(EventStateTransition.apply(justBeforeOpen, action, NOW).rejection().reasonCode())
                    .as("%s trước attendanceOpenAt 1 giây", action).isEqualTo(ErrorCode.ATTENDANCE_NOT_OPEN.name());
            assertThat(EventStateTransition.apply(atClose, action, NOW).rejection())
                    .as("%s đúng attendanceCloseAt không bị từ chối", action).isNull();
            assertThat(EventStateTransition.apply(justAfterClose, action, NOW).rejection().reasonCode())
                    .as("%s sau attendanceCloseAt 1 giây", action).isEqualTo(ErrorCode.ATTENDANCE_NOT_OPEN.name());

            assertThat(justBeforeOpen.getAttendanceManualState()).isEqualTo(AttendanceManualState.AUTO);
            assertThat(justAfterClose.getAttendanceManualState()).isEqualTo(AttendanceManualState.AUTO);
        }
    }

    @Test
    @DisplayName("OPEN_ATT và AUTO_ATT trong khung điểm danh đổi trạng thái; lặp lại không đổi gì")
    void attendanceReopenInsideWindow() {
        Event event = publishedEvent(REGISTRATION_DEADLINE, ATTENDANCE_OPEN_AT, ATTENDANCE_CLOSE_AT);

        EventStateTransition.Result auto = EventStateTransition.apply(event, EventStateAction.AUTO_ATT, NOW);
        assertThat(auto.changed()).isFalse();

        EventStateTransition.Result opened = EventStateTransition.apply(event, EventStateAction.OPEN_ATT, NOW);
        assertThat(opened.changed()).isTrue();
        assertThat(event.getAttendanceManualState()).isEqualTo(AttendanceManualState.OPEN);

        EventStateTransition.Result autoAgain = EventStateTransition.apply(event, EventStateAction.AUTO_ATT, NOW);
        assertThat(autoAgain.changed()).isTrue();
        assertThat(autoAgain.from()).isEqualTo("OPEN");
        assertThat(autoAgain.to()).isEqualTo("AUTO");
    }

    @Test
    @DisplayName("OPEN_ATT và AUTO_ATT ngoài khung điểm danh bị từ chối ATTENDANCE_NOT_OPEN")
    void attendanceReopenOutsideWindowIsRejected() {
        Instant deadline = NOW.plus(1, ChronoUnit.DAYS);
        Event beforeWindow = publishedEvent(deadline, NOW.plus(1, ChronoUnit.HOURS), NOW.plus(2, ChronoUnit.HOURS));
        Event afterWindow = publishedEvent(deadline, NOW.minus(2, ChronoUnit.HOURS), NOW.minus(1, ChronoUnit.HOURS));

        for (Event event : new Event[] {beforeWindow, afterWindow}) {
            for (EventStateAction action : new EventStateAction[] {EventStateAction.OPEN_ATT, EventStateAction.AUTO_ATT}) {
                EventStateTransition.Result result = EventStateTransition.apply(event, action, NOW);

                assertThat(result.changed()).isFalse();
                assertThat(result.rejection().reasonCode()).isEqualTo(ErrorCode.ATTENDANCE_NOT_OPEN.name());
                assertThat(event.getAttendanceManualState()).isEqualTo(AttendanceManualState.AUTO);
            }
        }
    }

    @Test
    @DisplayName("ApiException của lý do từ chối mang đúng mã lỗi")
    void rejectionCarriesAnApiExceptionWithMatchingCode() {
        Event event = publishedEvent(REGISTRATION_DEADLINE, NOW.plus(1, ChronoUnit.HOURS), NOW.plus(2, ChronoUnit.HOURS));

        ApiException exception = EventStateTransition.apply(event, EventStateAction.OPEN_ATT, NOW).rejection().exception();

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ATTENDANCE_NOT_OPEN);
    }

    private static Event closedEarly(Instant registrationDeadline) {
        Event event = publishedEvent(registrationDeadline, ATTENDANCE_OPEN_AT, ATTENDANCE_CLOSE_AT);
        EventStateTransition.apply(event, EventStateAction.CLOSE_REG, registrationDeadline.minus(1, ChronoUnit.MINUTES));
        return event;
    }

    private static Event publishedEvent(Instant registrationDeadline, Instant attendanceOpenAt, Instant attendanceCloseAt) {
        Event event = new Event(
                UUID.randomUUID(), UUID.randomUUID(), "Hội thảo QE-32", "Mô tả", "Hội trường B",
                attendanceCloseAt, attendanceCloseAt.plus(1, ChronoUnit.HOURS), registrationDeadline,
                attendanceOpenAt, attendanceCloseAt, AttendanceMethod.DYNAMIC_QR, 10, 3, 50,
                "Workshop", 5, Set.of(UUID.randomUUID()));
        event.setStatus(EventStatus.PUBLISHED);
        return event;
    }
}
