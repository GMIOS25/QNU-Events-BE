package vn.edu.qnu.events.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.outbox.OutboxPublisher;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class EventLifecycleService {

    static final String ACTION_STATE_CHANGED = "EVENT_STATE_CHANGED";
    static final String ACTION_CANCELLED = "EVENT_CANCELLED";
    static final int MIN_CANCEL_REASON_LENGTH = 10;
    static final int MAX_CANCEL_REASON_LENGTH = 500;

    private static final String ACTOR_ROLE = "EVENT_OWNER";
    private static final String AUDIT_TARGET_TYPE = "EVENT";
    private static final String NOTIFY_EVENT_CANCELLED = "NOTIFY_EVENT_CANCELLED";
    private static final Logger log = LoggerFactory.getLogger(EventLifecycleService.class);

    private final EventRepository eventRepository;
    private final EventService eventService;
    private final OutboxPublisher outboxPublisher;
    private final AuditService auditService;
    private final JdbcClient jdbcClient;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public EventLifecycleService(
            EventRepository eventRepository,
            EventService eventService,
            OutboxPublisher outboxPublisher,
            AuditService auditService,
            JdbcClient jdbcClient,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.eventRepository = eventRepository;
        this.eventService = eventService;
        this.outboxPublisher = outboxPublisher;
        this.auditService = auditService;
        this.jdbcClient = jdbcClient;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    // DB chạy trong TransactionTemplate để giải phóng kết nối trước khi auditService.record (REQUIRES_NEW)
    public EventDetail updateState(UUID id, EventStateAction action) {
        CurrentUser currentUser = CurrentUserProvider.require();
        StateOutcome outcome = transactionTemplate.execute(status -> changeState(id, action, currentUser.userId()));

        if (outcome.rejection() != null) {
            recordAuditSafely(id, () -> audit(currentUser, id, ACTION_STATE_CHANGED, "DENIED",
                    outcome.rejection().reasonCode(), Map.of("action", action.name())));
            throw outcome.rejection().exception();
        }
        if (outcome.changed()) {
            recordAuditSafely(id, () -> audit(currentUser, id, ACTION_STATE_CHANGED, "SUCCESS", null,
                    Map.of("action", action.name(), "from", outcome.from(), "to", outcome.to())));
        }
        return eventService.toDetail(outcome.event(), null, currentUser);
    }

    public EventDetail cancel(UUID id, String reason) {
        CurrentUser currentUser = CurrentUserProvider.require();
        // Kiểm quyền trước lý do để người không phải chủ sự kiện nhận 403, sự kiện không có nhận 404.
        requireOwnedEvent(id, currentUser.userId());
        String normalizedReason = normalizeCancelReason(reason);
        CancelOutcome outcome = transactionTemplate.execute(
                status -> cancelWithinTransaction(id, normalizedReason, currentUser.userId()));

        if (outcome.rejection() != null) {
            recordAuditSafely(id, () -> audit(currentUser, id, ACTION_CANCELLED, "DENIED",
                    outcome.rejection().reasonCode(), Map.of()));
            throw outcome.rejection().exception();
        }
        if (outcome.changed()) {
            recordAuditSafely(id, () -> audit(currentUser, id, ACTION_CANCELLED, "SUCCESS", null, Map.of(
                    "from", EventStatus.PUBLISHED.name(),
                    "to", EventStatus.CANCELLED.name(),
                    "reason", normalizedReason,
                    "notifiedStudents", outcome.notifiedStudents())));
        }
        return eventService.toDetail(outcome.event(), null, currentUser);
    }

    private StateOutcome changeState(UUID id, EventStateAction action, UUID actorId) {
        Event event = requireOwnedEvent(id, actorId);
        if (event.getStatus() != EventStatus.PUBLISHED) {
            return StateOutcome.rejected(event, new ApiException(ErrorCode.EVENT_NOT_PUBLISHED),
                    ErrorCode.EVENT_NOT_PUBLISHED.name());
        }
        EventStateTransition.Result result = EventStateTransition.apply(event, action, Instant.now(clock));
        if (result.rejection() != null) {
            return StateOutcome.rejected(event, result.rejection().exception(), result.rejection().reasonCode());
        }
        if (result.changed()) {
            event.setUpdatedAt(Instant.now(clock));
            event = eventRepository.saveAndFlush(event);
        }
        return new StateOutcome(event, result.changed(), result.from(), result.to(), null);
    }

    private CancelOutcome cancelWithinTransaction(UUID id, String reason, UUID actorId) {
        Instant now = Instant.now(clock);
        Event event = requireOwnedEvent(id, actorId);
        if (event.getStatus() == EventStatus.CANCELLED) {
            return new CancelOutcome(event, false, 0, null);
        }
        if (event.getStatus() != EventStatus.PUBLISHED) {
            return CancelOutcome.rejected(event, new ApiException(ErrorCode.EVENT_NOT_PUBLISHED),
                    ErrorCode.EVENT_NOT_PUBLISHED.name());
        }

        event.setStatus(EventStatus.CANCELLED);
        event.setCancelReason(reason);
        event.setCancelledAt(now);
        event.setCancelledBy(actorId);
        event.setUpdatedAt(now);
        Event saved = eventRepository.saveAndFlush(event);

        List<String> recipients = jdbcClient.sql("""
                        SELECT student_id FROM registrations
                        WHERE event_id = :id AND status IN ('REGISTERED', 'WAITING_LIST')
                        ORDER BY student_id
                        """)
                .param("id", id)
                .query(UUID.class)
                .list()
                .stream()
                .map(UUID::toString)
                .toList();
        // Outbox rỗng người nhận sẽ rơi vào DEAD_LETTER, nên không phát khi chưa có ai đăng ký
        if (!recipients.isEmpty()) {
            outboxPublisher.publish(NOTIFY_EVENT_CANCELLED, cancellationNotification(event, reason, recipients));
        }
        return new CancelOutcome(saved, true, recipients.size(), null);
    }

    private static Map<String, Object> cancellationNotification(Event event, String reason, List<String> recipients) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userIds", recipients);
        payload.put("title", "Sự kiện đã bị hủy");
        payload.put("body", "Sự kiện \"" + event.getTitle() + "\" đã bị hủy. Lý do: " + reason);
        payload.put("eventId", event.getId().toString());
        payload.put("eventTitle", event.getTitle());
        payload.put("reason", reason);
        return payload;
    }

    static String normalizeCancelReason(String reason) {
        String normalized = reason == null ? "" : reason.trim();
        String message = "Lý do hủy sự kiện phải từ " + MIN_CANCEL_REASON_LENGTH + " đến " + MAX_CANCEL_REASON_LENGTH + " ký tự.";
        if (normalized.length() < MIN_CANCEL_REASON_LENGTH || normalized.length() > MAX_CANCEL_REASON_LENGTH) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, message, Map.of("fields", Map.of("reason", message)));
        }
        return normalized;
    }

    private Event requireOwnedEvent(UUID id, UUID actorId) {
        Event event = eventRepository.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (!event.getOwnerId().equals(actorId)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return event;
    }

    private void audit(CurrentUser user, UUID eventId, String action, String outcome, String reasonCode,
                       Map<String, Object> details) {
        auditService.record(
                user.userId(),
                ACTOR_ROLE,
                action,
                AUDIT_TARGET_TYPE,
                eventId.toString(),
                outcome,
                reasonCode,
                details
        );
    }

    // Giao dịch chính đã commit: lỗi ghi audit không được trả 500 lệch với dữ liệu đã lưu (A-QE8-01).
    private void recordAuditSafely(UUID eventId, Runnable auditWrite) {
        try {
            auditWrite.run();
        } catch (RuntimeException ex) {
            log.error("Không thể ghi audit sau khi giao dịch vòng đời sự kiện đã commit [eventId={}]: {}",
                    eventId, ex.getMessage());
        }
    }

    private record StateOutcome(Event event, boolean changed, String from, String to,
                                EventStateTransition.Rejection rejection) {
        static StateOutcome rejected(Event event, ApiException exception, String reasonCode) {
            return new StateOutcome(event, false, null, null, new EventStateTransition.Rejection(exception, reasonCode));
        }
    }

    private record CancelOutcome(Event event, boolean changed, int notifiedStudents,
                                 EventStateTransition.Rejection rejection) {
        static CancelOutcome rejected(Event event, ApiException exception, String reasonCode) {
            return new CancelOutcome(event, false, 0, new EventStateTransition.Rejection(exception, reasonCode));
        }
    }
}
