package vn.edu.qnu.events.event;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.qnu.events.admin.AdvisorClassAssignment;
import vn.edu.qnu.events.admin.AdvisorClassAssignmentRepository;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class EventCalendarService {

    private final EventRepository eventRepository;
    private final RegistrationRepository registrationRepository;
    private final AdvisorClassAssignmentRepository advisorClassAssignmentRepository;

    public EventCalendarService(
            EventRepository eventRepository,
            RegistrationRepository registrationRepository,
            AdvisorClassAssignmentRepository advisorClassAssignmentRepository
    ) {
        this.eventRepository = eventRepository;
        this.registrationRepository = registrationRepository;
        this.advisorClassAssignmentRepository = advisorClassAssignmentRepository;
    }

    @Transactional(readOnly = true)
    public List<CalendarEventItem> calendar(
            CalendarView view, Instant from, Instant to, CalendarPerspective perspective) {
        validateWindow(view, from, to);
        CurrentUser currentUser = CurrentUserProvider.require();
        CalendarPerspective effective = perspective != null ? perspective : CalendarPerspective.forUser(currentUser);
        if (!currentUser.hasRole(effective.role())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return switch (effective) {
            case OWNER -> toItems(eventRepository.findOwnedInWindow(currentUser.userId(), from, to), Map.of());
            case CVHT -> advisorCalendar(currentUser.userId(), from, to);
            case STUDENT -> studentCalendar(currentUser, from, to);
        };
    }

    // Hủy sự kiện không đổi trạng thái đăng ký, nên sinh viên chỉ thấy sự kiện đã hủy khi còn dòng đăng ký đang giữ suất.
    private List<CalendarEventItem> studentCalendar(CurrentUser student, Instant from, Instant to) {
        if (student.classId() == null) {
            return List.of();
        }
        List<CalendarEventRow> rows = eventRepository.findVisibleForClassesInWindow(List.of(student.classId()), from, to);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> registrationStatuses = registrationRepository
                .findActiveByStudentAndEventIds(student.userId(), rows.stream().map(CalendarEventRow::id).toList())
                .stream()
                .collect(Collectors.toMap(
                        Registration::getEventId, registration -> registration.getStatus().name(), (first, second) -> first));
        return rows.stream()
                .filter(row -> row.status() == EventStatus.PUBLISHED || registrationStatuses.containsKey(row.id()))
                .map(row -> CalendarEventItem.from(row, registrationStatuses.get(row.id())))
                .toList();
    }

    private List<CalendarEventItem> advisorCalendar(UUID advisorId, Instant from, Instant to) {
        List<UUID> classIds = advisorClassAssignmentRepository.findByUserIdAndRevokedAtIsNull(advisorId).stream()
                .map(AdvisorClassAssignment::getClassId)
                .distinct()
                .toList();
        if (classIds.isEmpty()) {
            return List.of();
        }
        return toItems(eventRepository.findVisibleForClassesInWindow(classIds, from, to), Map.of());
    }

    private static void validateWindow(CalendarView view, Instant from, Instant to) {
        if (!to.isAfter(from)) {
            throw invalidWindow("Thời điểm kết thúc phải sau thời điểm bắt đầu.");
        }
        if (Duration.between(from, to).compareTo(view.maxWindow()) > 0) {
            throw invalidWindow("Lịch " + view + " chỉ tra được tối đa " + view.maxWindow().toDays() + " ngày.");
        }
    }

    private static ApiException invalidWindow(String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, Map.of("fields", Map.of("to", message)));
    }

    private static List<CalendarEventItem> toItems(List<CalendarEventRow> rows, Map<UUID, String> registrationStatuses) {
        return rows.stream()
                .map(row -> CalendarEventItem.from(row, registrationStatuses.get(row.id())))
                .toList();
    }
}
