package vn.edu.qnu.events.event;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class EventService {

    public static final int DEFAULT_GPS_RADIUS_METERS = 50;
    public static final int DEFAULT_QR_EPOCH_SECONDS = 10;
    public static final int DEFAULT_QR_GRACE_SECONDS = 3;

    private final EventRepository eventRepository;
    private final EventValidator eventValidator;
    private final AuditService auditService;
    private final Clock clock;
    private final RegistrationRepository registrationRepository;
    private final OrgClassRepository orgClassRepository;
    private final EventPoolRepository eventPoolRepository;
    private final int defaultGpsRadiusMeters;
    private final int defaultQrEpochSeconds;
    private final int defaultQrGraceSeconds;

    public EventService(
            EventRepository eventRepository,
            EventValidator eventValidator,
            AuditService auditService,
            Clock clock,
            RegistrationRepository registrationRepository,
            OrgClassRepository orgClassRepository,
            EventPoolRepository eventPoolRepository
    ) {
        this(
                eventRepository,
                eventValidator,
                auditService,
                clock,
                registrationRepository,
                orgClassRepository,
                eventPoolRepository,
                DEFAULT_GPS_RADIUS_METERS,
                DEFAULT_QR_EPOCH_SECONDS,
                DEFAULT_QR_GRACE_SECONDS
        );
    }

    public EventService(
            EventRepository eventRepository,
            EventValidator eventValidator,
            AuditService auditService,
            Clock clock,
            RegistrationRepository registrationRepository,
            OrgClassRepository orgClassRepository,
            EventPoolRepository eventPoolRepository,
            int defaultGpsRadiusMeters
    ) {
        this(
                eventRepository,
                eventValidator,
                auditService,
                clock,
                registrationRepository,
                orgClassRepository,
                eventPoolRepository,
                defaultGpsRadiusMeters,
                DEFAULT_QR_EPOCH_SECONDS,
                DEFAULT_QR_GRACE_SECONDS
        );
    }

    @org.springframework.beans.factory.annotation.Autowired
    public EventService(
            EventRepository eventRepository,
            EventValidator eventValidator,
            AuditService auditService,
            Clock clock,
            RegistrationRepository registrationRepository,
            OrgClassRepository orgClassRepository,
            EventPoolRepository eventPoolRepository,
            @org.springframework.beans.factory.annotation.Value("${app.gps.default-radius-meters:50}") int defaultGpsRadiusMeters,
            @org.springframework.beans.factory.annotation.Value("${app.qr.epoch-seconds:10}") int defaultQrEpochSeconds,
            @org.springframework.beans.factory.annotation.Value("${app.qr.grace-period-seconds:3}") int defaultQrGraceSeconds
    ) {
        this.eventRepository = eventRepository;
        this.eventValidator = eventValidator;
        this.auditService = auditService;
        this.clock = clock;
        this.registrationRepository = registrationRepository;
        this.orgClassRepository = orgClassRepository;
        this.eventPoolRepository = eventPoolRepository;
        this.defaultGpsRadiusMeters = EventValidator.isValidGpsRadius(defaultGpsRadiusMeters)
                ? defaultGpsRadiusMeters
                : DEFAULT_GPS_RADIUS_METERS;
        this.defaultQrEpochSeconds = (defaultQrEpochSeconds >= 5 && defaultQrEpochSeconds <= 120)
                ? defaultQrEpochSeconds
                : DEFAULT_QR_EPOCH_SECONDS;
        this.defaultQrGraceSeconds = (defaultQrGraceSeconds >= 0 && defaultQrGraceSeconds <= 10)
                ? defaultQrGraceSeconds
                : DEFAULT_QR_GRACE_SECONDS;
    }

    @Transactional
    public EventDetail create(EventUpsert upsert) {
        CurrentUser currentUser = CurrentUserProvider.require();
        AttendanceMethod effectiveMethod = upsert.attendanceMethod() != null
                ? upsert.attendanceMethod()
                : AttendanceMethod.DYNAMIC_QR;
        eventValidator.validate(upsert, effectiveMethod);

        Event event = new Event(
                UUID.randomUUID(),
                currentUser.userId(),
                upsert.title(),
                upsert.description(),
                upsert.location(),
                upsert.startAt(),
                upsert.endAt(),
                upsert.registrationDeadline(),
                upsert.attendanceOpenAt(),
                upsert.attendanceCloseAt(),
                effectiveMethod,
                defaultQrEpochSeconds,
                defaultQrGraceSeconds,
                upsert.quotaTotal(),
                upsert.activityType(),
                upsert.activityPoints(),
                upsert.audienceClassIds()
        );
        applyGpsConfiguration(event, upsert);
        event.setEvidenceDeadline(upsert.evidenceDeadline());
        eventValidator.validateGpsConfiguration(event);
        applyMetadata(event, upsert);

        Event saved = eventRepository.saveAndFlush(event);
        savePools(saved.getId(), upsert.pools());
        return toDetail(saved, null, currentUser);
    }

    @Transactional
    public EventDetail update(UUID id, EventUpsert upsert) {
        CurrentUser currentUser = CurrentUserProvider.require();
        Event event = eventRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        if (!event.getOwnerId().equals(currentUser.userId())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        if (event.getStatus() != EventStatus.DRAFT) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT, "Chỉ có thể chỉnh sửa sự kiện ở trạng thái bản nháp.");
        }

        if (upsert.version() == null) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Cần truyền version hiện tại của sự kiện khi chỉnh sửa.",
                    Map.of("fields", Map.of("version", "Trường version là bắt buộc khi cập nhật sự kiện."))
            );
        }

        if (!upsert.version().equals(event.getVersion())) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        return applyFullUpdate(event, upsert, currentUser);
    }

    // Lưu một lần sửa toàn bộ: bản nháp, hoặc sự kiện đã công bố chưa có đăng ký vừa trở về nháp (A-EVT-01).
    EventDetail applyFullUpdate(Event event, EventUpsert upsert, CurrentUser currentUser) {
        UUID id = event.getId();
        AttendanceMethod effectiveMethod = upsert.attendanceMethod() != null
                ? upsert.attendanceMethod()
                : event.getAttendanceMethod();
        eventValidator.validate(upsert, effectiveMethod);

        if (upsert.pools() != null && eventPoolRepository.findByEventIdOrderByPriorityAscIdAsc(id).stream()
                .anyMatch(pool -> pool.getUsed() > 0)) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT,
                    "Sự kiện đã có pool được cấp suất nên không thể thay đổi danh sách pool.");
        }

        event.setTitle(upsert.title());
        event.setDescription(upsert.description());
        event.setLocation(upsert.location());
        event.setStartAt(upsert.startAt());
        event.setEndAt(upsert.endAt());
        event.setRegistrationDeadline(upsert.registrationDeadline());
        event.setAttendanceOpenAt(upsert.attendanceOpenAt());
        event.setAttendanceCloseAt(upsert.attendanceCloseAt());
        event.setAttendanceMethod(effectiveMethod);
        applyGpsConfiguration(event, upsert);
        event.setEvidenceDeadline(upsert.evidenceDeadline());
        eventValidator.validateGpsConfiguration(event);
        event.setQuotaTotal(upsert.quotaTotal());
        event.setActivityType(upsert.activityType());
        event.setActivityPoints(upsert.activityPoints());
        applyMetadata(event, upsert);
        event.getAudienceClassIds().clear();
        if (upsert.audienceClassIds() != null) {
            event.getAudienceClassIds().addAll(upsert.audienceClassIds());
        }
        Integer versionBefore = event.getVersion();
        event.setUpdatedAt(Instant.now(clock));

        eventRepository.saveAndFlush(event);
        if (upsert.pools() != null && versionBefore.equals(event.getVersion())) {
            event = forceNewVersion(id);
        }
        eventPoolRepository.deleteByEventId(id);
        savePools(id, upsert.pools());
        return toDetail(event, null, currentUser);
    }

    // Pool nằm ở bảng riêng nên đổi pool không khiến dòng events được ghi lại; version vẫn phải tăng
    // để preview dựa trên version cũ hết hiệu lực.
    private Event forceNewVersion(UUID id) {
        eventRepository.forceIncrementVersion(id);
        return eventRepository.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    @Transactional
    public PreviewResponse preview(UUID id) {
        CurrentUser currentUser = CurrentUserProvider.require();
        Event event = eventRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        if (!event.getOwnerId().equals(currentUser.userId())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        if (event.getStatus() != EventStatus.DRAFT) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT, "Chỉ có thể xem trước sự kiện ở trạng thái bản nháp.");
        }

        eventRepository.updatePreviewedVersion(id);
        Event reloaded = eventRepository.findById(id).orElseThrow();

        return new PreviewResponse(toDetail(reloaded, null, currentUser), reloaded.getVersion());
    }

    @Transactional
    public EventDetail publish(UUID id, PublishRequest request) {
        CurrentUser currentUser = CurrentUserProvider.require();
        Event event = eventRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        if (!event.getOwnerId().equals(currentUser.userId())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        // Idempotent: already published -> return current state without re-auditing
        if (event.getStatus() == EventStatus.PUBLISHED) {
            return toDetail(event, null, currentUser);
        }

        if (event.getStatus() != EventStatus.DRAFT) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT, "Chỉ có thể công bố sự kiện ở trạng thái bản nháp.");
        }

        if (!request.confirm()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Cần xác nhận trước khi công bố sự kiện.");
        }

        if (event.getAttendanceMethod() == AttendanceMethod.GPS && !eventValidator.hasValidGpsConfiguration(event)) {
            auditService.record(
                    currentUser.userId(),
                    "EVENT_OWNER",
                    "EVENT_PUBLISH_DENIED",
                    "EVENT",
                    event.getId().toString(),
                    "DENIED",
                    "GPS_NOT_CONFIGURED",
                    Map.of(
                            "title", event.getTitle(),
                            "version", event.getVersion() != null ? event.getVersion() : 0
                    ),
                    UUID.randomUUID().toString()
            );
            throw new ApiException(ErrorCode.GPS_NOT_CONFIGURED);
        }

        if (event.getPreviewedVersion() == null) {
            auditService.record(
                    currentUser.userId(),
                    "EVENT_OWNER",
                    "EVENT_PUBLISH_DENIED",
                    "EVENT",
                    event.getId().toString(),
                    "DENIED",
                    "PREVIEW_REQUIRED",
                    Map.of("title", event.getTitle(), "version", event.getVersion()),
                    UUID.randomUUID().toString()
            );
            throw new ApiException(ErrorCode.PREVIEW_REQUIRED);
        }

        if (!event.getPreviewedVersion().equals(event.getVersion())
                || (request.previewVersion() != null && !request.previewVersion().equals(event.getVersion()))) {
            auditService.record(
                    currentUser.userId(),
                    "EVENT_OWNER",
                    "EVENT_PUBLISH_DENIED",
                    "EVENT",
                    event.getId().toString(),
                    "DENIED",
                    "PREVIEW_OUTDATED",
                    Map.of("title", event.getTitle(), "version", event.getVersion()),
                    UUID.randomUUID().toString()
            );
            throw new ApiException(ErrorCode.PREVIEW_OUTDATED);
        }

        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(Instant.now(clock));
        event.setPublishedBy(currentUser.userId());
        event.setUpdatedAt(Instant.now(clock));
        // Flush để phản hồi trả version mới: client dùng version này cho lần sửa kế tiếp (A-EVT-01).
        eventRepository.saveAndFlush(event);

        auditService.record(
                currentUser.userId(),
                "EVENT_OWNER",
                "EVENT_PUBLISH",
                "EVENT",
                event.getId().toString(),
                "SUCCESS",
                null,
                Map.of("title", event.getTitle(), "version", event.getVersion()),
                UUID.randomUUID().toString()
        );

        return toDetail(event, null, currentUser);
    }

    @Transactional(readOnly = true)
    public EventDetail getEventDetail(UUID id) {
        return getEventDetail(id, null);
    }

    @Transactional(readOnly = true)
    public EventDetail getEventDetail(UUID id, EventPerspective perspective) {
        CurrentUser currentUser = CurrentUserProvider.require();
        Event event;
        String myRegistrationStatus = null;
        boolean ownerView = viewsAsOwner(currentUser, perspective, id);

        if (ownerView) {
            event = eventRepository.findById(id)
                    .filter(e -> e.getOwnerId().equals(currentUser.userId()))
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        } else if (currentUser.isStudent()) {
            if (currentUser.classId() == null) {
                throw new ApiException(ErrorCode.NOT_FOUND);
            }
            event = eventRepository.findPublishedByIdAndClass(id, currentUser.classId())
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

            myRegistrationStatus = registrationRepository
                    .findLatestByEventAndStudent(id, currentUser.userId())
                    .map(r -> r.getStatus().name())
                    .orElse(null);
        } else {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }

        return toDetail(event, myRegistrationStatus, currentUser, ownerView);
    }

    @Transactional(readOnly = true)
    public Page<EventSummary> listEvents(String q, String activityType, Pageable pageable) {
        return listEvents(q, activityType, null, pageable);
    }

    @Transactional(readOnly = true)
    public Page<EventSummary> listEvents(String q, String activityType, EventPerspective perspective, Pageable pageable) {
        CurrentUser currentUser = CurrentUserProvider.require();
        String escapedQuery = escapeLikePattern(q);

        if (viewsAsOwner(currentUser, perspective, null)) {
            return eventRepository.findByOwnerId(currentUser.userId(), escapedQuery, activityType, pageable)
                    .map(this::toSummary);
        } else if (currentUser.isStudent()) {
            if (currentUser.classId() == null) {
                return Page.empty(pageable);
            }
            Page<Event> page = eventRepository.findPublishedForClass(currentUser.classId(), escapedQuery, activityType, pageable);
            if (page.isEmpty()) {
                return Page.empty(pageable);
            }

            List<UUID> eventIds = page.getContent().stream().map(Event::getId).toList();
            Map<UUID, String> statusMap = registrationRepository.findActiveByStudentAndEventIds(currentUser.userId(), eventIds)
                    .stream()
                    .collect(Collectors.toMap(
                            Registration::getEventId,
                            r -> r.getStatus().name(),
                            (existing, replacement) -> existing
                    ));

            return page.map(e -> toSummary(e, statusMap.get(e.getId())));
        } else {
            return Page.empty(pageable);
        }
    }

    static String escapeLikePattern(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim()
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }

    // Không gửi `as`: chủ sự kiện xem sự kiện của mình theo góc nhìn chủ sự kiện; sự kiện của người khác
    // thì xem theo góc nhìn sinh viên nếu có vai trò đó, để người hai vai trò không mất góc nhìn sinh viên (QE-102).
    private boolean viewsAsOwner(CurrentUser currentUser, EventPerspective perspective, UUID eventId) {
        if (perspective == EventPerspective.OWNER) {
            requireRole(currentUser, "EVENT_OWNER");
            return true;
        }
        if (perspective == EventPerspective.STUDENT) {
            requireRole(currentUser, "STUDENT");
            return false;
        }
        if (!currentUser.isEventOwner()) {
            return false;
        }
        return eventId == null
                || eventRepository.findById(eventId).map(e -> e.getOwnerId().equals(currentUser.userId())).orElse(false);
    }

    private static void requireRole(CurrentUser currentUser, String role) {
        if (!currentUser.hasRole(role)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
    }

    @Transactional(readOnly = true)
    public Page<EventSummary> listEvents(String q, Pageable pageable) {
        return listEvents(q, null, pageable);
    }

    public EventDetail toDetail(Event e) {
        return toDetail(e, null, null);
    }

    public EventDetail toDetail(Event e, String myRegistrationStatus) {
        return toDetail(e, myRegistrationStatus, null);
    }

    public EventDetail toDetail(Event e, String myRegistrationStatus, CurrentUser currentUser) {
        return toDetail(e, myRegistrationStatus, currentUser, currentUser != null && currentUser.isEventOwner());
    }

    // ownerPerspective: người xem đang đứng ở góc nhìn chủ sự kiện; người hai vai trò chọn as=STUDENT thì được đối xử như sinh viên (QE-102).
    public EventDetail toDetail(Event e, String myRegistrationStatus, CurrentUser currentUser, boolean ownerPerspective) {
        Instant now = Instant.now(clock);
        int remainingQuota = Math.max(0, e.getQuotaTotal() - e.getRegisteredCount());
        boolean registrationOpen = e.isRegistrationOpenAt(now) && remainingQuota > 0;
        boolean attendanceOpen = e.isAttendanceOpenAt(now);

        // QE-37: eligibility do server tính (R9) — sinh viên thuộc audience mới được đăng ký
        boolean eligible = true;
        if (currentUser != null && currentUser.isStudent() && !ownerPerspective) {
            eligible = currentUser.classId() != null && e.getAudienceClassIds().contains(currentUser.classId());
        }

        // QE-37: điều kiện tham gia hiển thị được — mã/tên lớp thay vì chỉ UUID
        List<EventDetail.EventAudienceClass> audienceClasses = orgClassRepository
                .findAllById(e.getAudienceClassIds())
                .stream()
                .map(c -> new EventDetail.EventAudienceClass(c.getId(), c.getCode(), c.getName()))
                .toList();

        List<EventPoolResponse> pools = eventPoolRepository.findByEventIdOrderByPriorityAscIdAsc(e.getId()).stream()
                .map(EventPoolResponse::from)
                .toList();

        boolean exposeExactGpsCoordinates = currentUser != null
                && (currentUser.isSystemAdmin()
                    || (ownerPerspective && currentUser.userId() != null
                        && currentUser.userId().equals(e.getOwnerId())));

        return new EventDetail(
                e.getId(),
                e.getTitle(),
                e.getDescription(),
                e.getLocation(),
                e.getStartAt(),
                e.getEndAt(),
                e.getRegistrationDeadline(),
                e.getAttendanceOpenAt(),
                e.getAttendanceCloseAt(),
                e.getAttendanceMethod(),
                e.getQrRotationSeconds(),
                e.getQrGraceSeconds(),
                e.getQuotaTotal(),
                e.getRegisteredCount(),
                remainingQuota,
                registrationOpen,
                attendanceOpen,
                e.getAttendanceManualState(),
                e.isRegistrationClosedEarly(),
                myRegistrationStatus,
                e.getStatus(),
                e.getActivityType(),
                e.getActivityPoints(),
                e.getOwnerId(),
                e.getAudienceClassIds(),
                e.getVersion(),
                e.getPreviewedVersion(),
                e.getPublishedAt(),
                audienceClasses,
                eligible,
                exposeExactGpsCoordinates ? e.getGpsLat() : null,
                exposeExactGpsCoordinates ? e.getGpsLng() : null,
                e.getAllowedRadiusMeters(),
                e.getEvidenceDeadline(),
                e.getBannerUrl(),
                e.getOrganizerUnit(),
                e.getParticipationConditions(),
                e.getParticipationFee(),
                e.isAllowOfflineSync(),
                pools,
                e.getCancelReason(),
                e.getCancelledAt(),
                // Cờ cho giao diện biết sự kiện đã công bố chỉ còn sửa được trường an toàn (A-EVT-01)
                registrationRepository.countByEventId(e.getId()) > 0
        );
    }

    private void savePools(UUID eventId, List<EventPoolUpsert> pools) {
        if (pools == null || pools.isEmpty()) {
            return;
        }
        List<EventPool> rows = pools.stream()
                .map(pool -> new EventPool(
                        eventId,
                        pool.scopeType(),
                        pool.scopeType() == PoolScopeType.ALL ? PoolScopeType.ALL.name() : pool.scopeRef().trim(),
                        pool.capacity(),
                        pool.priority(),
                        pool.overflow(),
                        pool.mandatory(),
                        pool.reservedUntil()
                ))
                .toList();
        eventPoolRepository.saveAll(rows);
    }

    private static void applyMetadata(Event event, EventUpsert upsert) {
        event.setBannerUrl(EventValidator.normalizeSingleLine(upsert.bannerUrl()));
        event.setOrganizerUnit(EventValidator.normalizeSingleLine(upsert.organizerUnit()));
        event.setParticipationConditions(blankToNull(upsert.participationConditions()));
        event.setParticipationFee(EventValidator.normalizeSingleLine(upsert.participationFee()));
        event.setAllowOfflineSync(upsert.allowOfflineSync() == null || upsert.allowOfflineSync());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private void applyGpsConfiguration(Event event, EventUpsert upsert) {
        if (event.getAttendanceMethod() == AttendanceMethod.GPS) {
            event.setGpsLat(upsert.gpsLat());
            event.setGpsLng(upsert.gpsLng());
            if (upsert.allowedRadiusMeters() != null) {
                event.setAllowedRadiusMeters(upsert.allowedRadiusMeters());
            } else if (event.getAllowedRadiusMeters() == null) {
                event.setAllowedRadiusMeters(defaultGpsRadiusMeters);
            }
        } else {
            event.setGpsLat(upsert.gpsLat());
            event.setGpsLng(upsert.gpsLng());
            event.setAllowedRadiusMeters(upsert.allowedRadiusMeters());
        }
    }

    public EventSummary toSummary(Event e) {
        return toSummary(e, null);
    }

    public EventSummary toSummary(Event e, String myRegistrationStatus) {
        Instant now = Instant.now(clock);
        int remainingQuota = Math.max(0, e.getQuotaTotal() - e.getRegisteredCount());
        boolean registrationOpen = e.isRegistrationOpenAt(now) && remainingQuota > 0;
        boolean attendanceOpen = e.isAttendanceOpenAt(now);

        return new EventSummary(
                e.getId(),
                e.getTitle(),
                e.getLocation(),
                e.getStartAt(),
                e.getEndAt(),
                e.getRegistrationDeadline(),
                e.getQuotaTotal(),
                e.getRegisteredCount(),
                remainingQuota,
                registrationOpen,
                attendanceOpen,
                e.getAttendanceManualState(),
                e.isRegistrationClosedEarly(),
                myRegistrationStatus,
                e.getStatus(),
                e.getActivityType(),
                e.getActivityPoints()
        );
    }
}

