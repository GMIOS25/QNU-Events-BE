package vn.edu.qnu.events.event;

import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events")
public class EventController {

    private final EventService eventService;
    private final EventLifecycleService eventLifecycleService;
    private final EventEditService eventEditService;
    private final EventCalendarService eventCalendarService;
    private final EventParticipantsService eventParticipantsService;

    public EventController(
            EventService eventService,
            EventLifecycleService eventLifecycleService,
            EventEditService eventEditService,
            EventCalendarService eventCalendarService,
            EventParticipantsService eventParticipantsService
    ) {
        this.eventService = eventService;
        this.eventLifecycleService = eventLifecycleService;
        this.eventEditService = eventEditService;
        this.eventCalendarService = eventCalendarService;
        this.eventParticipantsService = eventParticipantsService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EventDetail create(@Valid @RequestBody EventUpsert upsert) {
        return eventService.create(upsert);
    }

    @PutMapping("/{id}")
    public EventDetail update(@PathVariable UUID id, @Valid @RequestBody EventUpsert upsert) {
        return eventEditService.update(id, upsert);
    }

    @GetMapping("/{id}/preview")
    public PreviewResponse preview(@PathVariable UUID id) {
        return eventService.preview(id);
    }

    @PostMapping("/{id}/publish")
    public EventDetail publish(@PathVariable UUID id, @Valid @RequestBody PublishRequest request) {
        return eventService.publish(id, request);
    }

    @PatchMapping("/{id}/state")
    public EventDetail updateState(@PathVariable UUID id, @Valid @RequestBody EventStateRequest request) {
        return eventLifecycleService.updateState(id, request.action());
    }

    @PostMapping("/{id}/cancel")
    public EventDetail cancel(@PathVariable UUID id, @RequestBody CancelEventRequest request) {
        return eventLifecycleService.cancel(id, request.reason());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        eventEditService.delete(id);
    }

    @GetMapping
    public Page<EventSummary> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String activityType,
            @RequestParam(name = "as", required = false) EventPerspective perspective,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        return eventService.listEvents(q, activityType, perspective, pageable);
    }

    @GetMapping("/calendar")
    public List<CalendarEventItem> calendar(
            @RequestParam CalendarView view,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(name = "as", required = false) CalendarPerspective perspective
    ) {
        return eventCalendarService.calendar(view, from, to, perspective);
    }

    @GetMapping("/{id}/participants")
    public EventParticipantsPage participants(
            @PathVariable UUID id,
            @RequestParam(required = false) RegistrationStatus status,
            @RequestParam(required = false) ParticipantAttendance attendance,
            @RequestParam(required = false) String q,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        return eventParticipantsService.participants(id, status, attendance, q, pageable);
    }

    @GetMapping("/{id}")
    public EventDetail getById(
            @PathVariable UUID id,
            @RequestParam(name = "as", required = false) EventPerspective perspective
    ) {
        return eventService.getEventDetail(id, perspective);
    }
}

