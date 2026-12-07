package vn.edu.qnu.events.event;

import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.WaitingListPromotionService;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class EventEditService {

    static final String ACTION_UPDATED = "EVENT_UPDATE";
    static final String ACTION_DELETED = "EVENT_DELETE";
    static final String REASON_LOCKED_FIELD_CHANGED = "LOCKED_FIELD_CHANGED";
    static final String REASON_VERSION_CONFLICT = "VERSION_CONFLICT";
    static final String REASON_EVENT_CANCELLED = "EVENT_CANCELLED";
    static final String REASON_EVENT_NOT_DRAFT = "EVENT_NOT_DRAFT";
    static final String REASON_HAS_REGISTRATIONS = "HAS_REGISTRATIONS";

    private static final String ACTOR_ROLE = "EVENT_OWNER";
    private static final String AUDIT_TARGET_TYPE = "EVENT";
    private static final Logger log = LoggerFactory.getLogger(EventEditService.class);

    private final EventRepository eventRepository;
    private final EventPoolRepository eventPoolRepository;
    private final RegistrationRepository registrationRepository;
    private final EventService eventService;
    private final EventValidator eventValidator;
    private final WaitingListPromotionService waitlistPromotion;
    private final AuditService auditService;
    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public EventEditService(
            EventRepository eventRepository,
            EventPoolRepository eventPoolRepository,
            RegistrationRepository registrationRepository,
            EventService eventService,
            EventValidator eventValidator,
            WaitingListPromotionService waitlistPromotion,
            AuditService auditService,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.eventRepository = eventRepository;
        this.eventPoolRepository = eventPoolRepository;
        this.registrationRepository = registrationRepository;
        this.eventService = eventService;
        this.eventValidator = eventValidator;
        this.waitlistPromotion = waitlistPromotion;
        this.auditService = auditService;
        this.entityManager = entityManager;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public EventDetail update(UUID id, EventUpsert upsert) {
        CurrentUser currentUser = CurrentUserProvider.require();
        EventStatus status = eventRepository.findById(id).map(Event::getStatus)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (status == EventStatus.DRAFT) {
            return updateDraft(id, upsert, currentUser);
        }

        UpdateOutcome outcome = transactionTemplate.execute(tx -> updateNonDraft(id, upsert, currentUser));
        if (outcome == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        if (outcome.rejection() != null) {
            recordAuditSafely(id, () -> audit(currentUser, ACTION_UPDATED, id, "DENIED",
                    outcome.rejection().reasonCode(), outcome.rejection().exception().getDetails()));
            throw outcome.rejection().exception();
        }
        recordAuditSafely(id, () -> audit(currentUser, ACTION_UPDATED, id, "SUCCESS", null,
                updateSuccessDetails(outcome)));
        return outcome.after();
    }

    public void delete(UUID id) {
        CurrentUser currentUser = CurrentUserProvider.require();
        DeleteOutcome outcome = transactionTemplate.execute(status -> deleteWithinTransaction(id, currentUser.userId()));
        if (outcome == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        if (outcome.rejection() != null) {
            recordAuditSafely(id, () -> audit(currentUser, ACTION_DELETED, id, "DENIED",
                    outcome.rejection().reasonCode(), outcome.rejection().exception().getDetails()));
            throw outcome.rejection().exception();
        }
        recordAuditSafely(id, () -> audit(currentUser, ACTION_DELETED, id, "SUCCESS", null,
                Map.of("title", outcome.title(), "version", outcome.version())));
    }

    // Bản nháp sửa theo đường sẵn có của EventService; ở đây chỉ thêm audit với các trường đã đổi.
    private EventDetail updateDraft(UUID id, EventUpsert upsert, CurrentUser currentUser) {
        EventDetail before = eventRepository.findById(id)
                .map(event -> eventService.toDetail(event, null, currentUser))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        EventDetail after;
        try {
            after = eventService.update(id, upsert);
        } catch (ApiException ex) {
            if (ex.getErrorCode() == ErrorCode.VERSION_CONFLICT) {
                recordAuditSafely(id, () -> audit(currentUser, ACTION_UPDATED, id, "DENIED", REASON_VERSION_CONFLICT,
                        Map.of()));
            }
            throw ex;
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("changedFields", PublishedEditPolicy.changedFields(before, after));
        details.put("version", after.version());
        recordAuditSafely(id, () -> audit(currentUser, ACTION_UPDATED, id, "SUCCESS", null, details));
        return after;
    }

    // Khóa dòng events trước khi đọc, cùng khóa với đường dẫn đăng ký, để registered_count và pool không đổi giữa chừng.
    private UpdateOutcome updateNonDraft(UUID id, EventUpsert upsert, CurrentUser currentUser) {
        Event event = eventRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (!event.getOwnerId().equals(currentUser.userId())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        if (upsert.version() == null) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Cần truyền version hiện tại của sự kiện khi chỉnh sửa.",
                    Map.of("fields", Map.of("version", "Trường version là bắt buộc khi cập nhật sự kiện."))
            );
        }
        if (!upsert.version().equals(event.getVersion())) {
            return UpdateOutcome.rejected(new ApiException(ErrorCode.VERSION_CONFLICT), REASON_VERSION_CONFLICT);
        }
        if (event.getStatus() == EventStatus.CANCELLED) {
            return UpdateOutcome.rejected(new ApiException(ErrorCode.VERSION_CONFLICT, "Không thể chỉnh sửa sự kiện đã hủy.",
                    Map.of("status", EventStatus.CANCELLED.name())), REASON_EVENT_CANCELLED);
        }

        EventDetail before = eventService.toDetail(event, null, currentUser);
        AttendanceMethod effectiveMethod = upsert.attendanceMethod() != null
                ? upsert.attendanceMethod()
                : event.getAttendanceMethod();
        eventValidator.validate(upsert, effectiveMethod);

        if (registrationRepository.countByEventId(id) == 0) {
            // Chưa có đăng ký: sửa toàn bộ, nhưng bản sửa chỉ có hiệu lực sau khi xem trước và công bố lại (A-EVT-01).
            event.setStatus(EventStatus.DRAFT);
            event.setPublishedAt(null);
            event.setPublishedBy(null);
            event.setPreviewedVersion(null);
            return UpdateOutcome.updated(before, eventService.applyFullUpdate(event, upsert, currentUser), 0);
        }

        // Đã có đăng ký: chỉ tiêu đề, mô tả, tổng số chỗ và sức chứa pool được đổi (A-EVT-01).
        List<EventPool> pools = eventPoolRepository.findByEventIdOrderByPriorityAscIdAsc(id);
        PublishedEditPolicy.Assessment assessment = PublishedEditPolicy.assess(event, pools, upsert);
        if (!assessment.lockedFields().isEmpty()) {
            return UpdateOutcome.rejected(new ApiException(ErrorCode.VERSION_CONFLICT,
                    "Sự kiện đã có đăng ký nên chỉ sửa được tiêu đề, mô tả và sức chứa; không đổi được giờ, địa điểm, "
                            + "lớp đối tượng và các cấu hình khác.",
                    Map.of("fields", assessment.lockedFields())), REASON_LOCKED_FIELD_CHANGED);
        }
        Map<String, String> fieldErrors = PublishedEditPolicy.capacityErrors(
                event.getRegisteredCount(), upsert.quotaTotal(), assessment.capacityChanges());
        if (!fieldErrors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Thông tin sự kiện không hợp lệ.",
                    Map.of("fields", fieldErrors));
        }

        boolean seatsAdded = upsert.quotaTotal() > event.getQuotaTotal() || assessment.hasCapacityIncrease();
        event.setTitle(upsert.title());
        event.setDescription(upsert.description());
        event.setQuotaTotal(upsert.quotaTotal());
        event.setUpdatedAt(Instant.now(clock));
        eventRepository.saveAndFlush(event);
        for (PublishedEditPolicy.PoolCapacityChange change : assessment.capacityChanges()) {
            eventPoolRepository.updateCapacity(change.poolId(), change.capacity());
        }

        int promoted = seatsAdded
                ? waitlistPromotion.promoteAfterCapacityIncrease(id, currentUser.userId())
                : 0;

        // Đôn hàng chờ ghi bằng JDBC nên entity trong persistence context đã cũ; đọc lại để phản hồi đúng trị số.
        // Outbox vừa ghi chưa flush nên phải flush trước khi xoá context.
        entityManager.flush();
        entityManager.clear();
        Event reloaded = eventRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        return UpdateOutcome.updated(before, eventService.toDetail(reloaded, null, currentUser), promoted);
    }

    private DeleteOutcome deleteWithinTransaction(UUID id, UUID actorId) {
        Event event = eventRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (!event.getOwnerId().equals(actorId)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        if (event.getStatus() != EventStatus.DRAFT) {
            return DeleteOutcome.rejected(new ApiException(ErrorCode.VERSION_CONFLICT,
                    "Chỉ có thể xóa sự kiện ở trạng thái bản nháp; sự kiện đã công bố phải hủy thay vì xóa.",
                    Map.of("status", event.getStatus().name())), REASON_EVENT_NOT_DRAFT);
        }
        if (registrationRepository.countByEventId(id) > 0) {
            return DeleteOutcome.rejected(new ApiException(ErrorCode.VERSION_CONFLICT,
                    "Sự kiện đã có đăng ký nên không thể xóa để giữ lịch sử.",
                    Map.of("status", event.getStatus().name())), REASON_HAS_REGISTRATIONS);
        }
        DeleteOutcome deleted = new DeleteOutcome(event.getTitle(), event.getVersion(), null);
        // event_pools không có ON DELETE CASCADE nên phải xóa trước dòng sự kiện
        eventPoolRepository.deleteByEventId(id);
        eventRepository.delete(event);
        eventRepository.flush();
        return deleted;
    }

    private static Map<String, Object> updateSuccessDetails(UpdateOutcome outcome) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("changedFields", PublishedEditPolicy.changedFields(outcome.before(), outcome.after()));
        if (outcome.before().status() != outcome.after().status()) {
            details.put("statusFrom", outcome.before().status().name());
            details.put("statusTo", outcome.after().status().name());
        }
        if (!Objects.equals(outcome.before().quotaTotal(), outcome.after().quotaTotal())) {
            details.put("quotaTotalFrom", outcome.before().quotaTotal());
            details.put("quotaTotalTo", outcome.after().quotaTotal());
        }
        if (outcome.promotedStudents() > 0) {
            details.put("promotedStudents", outcome.promotedStudents());
        }
        details.put("version", outcome.after().version());
        return details;
    }

    private void audit(CurrentUser user, String action, UUID eventId, String outcome, String reasonCode,
                       Map<String, Object> details) {
        auditService.record(user.userId(), ACTOR_ROLE, action, AUDIT_TARGET_TYPE, eventId.toString(),
                outcome, reasonCode, details);
    }

    // Giao dịch chính đã kết thúc: lỗi ghi audit không được trả 500 lệch với dữ liệu đã lưu (A-QE8-01).
    private void recordAuditSafely(UUID eventId, Runnable auditWrite) {
        try {
            auditWrite.run();
        } catch (RuntimeException ex) {
            log.error("Không thể ghi audit sau khi giao dịch sửa/xóa sự kiện đã kết thúc [eventId={}]: {}",
                    eventId, ex.getMessage());
        }
    }

    private record UpdateOutcome(EventDetail before, EventDetail after, int promotedStudents, Rejection rejection) {
        static UpdateOutcome updated(EventDetail before, EventDetail after, int promotedStudents) {
            return new UpdateOutcome(before, after, promotedStudents, null);
        }

        static UpdateOutcome rejected(ApiException exception, String reasonCode) {
            return new UpdateOutcome(null, null, 0, new Rejection(exception, reasonCode));
        }
    }

    private record DeleteOutcome(String title, Integer version, Rejection rejection) {
        static DeleteOutcome rejected(ApiException exception, String reasonCode) {
            return new DeleteOutcome(null, null, new Rejection(exception, reasonCode));
        }
    }

    // details của exception vừa trả cho client vừa ghi vào audit, để hai chỗ không lệch nhau.
    private record Rejection(ApiException exception, String reasonCode) {
    }
}
