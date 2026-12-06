package vn.edu.qnu.events.event;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EventServiceAndValidatorTest {

    private OrgClassRepository orgClassRepository;
    private EventValidator eventValidator;
    private EventRepository eventRepository;
    private EventPoolRepository eventPoolRepository;
    private EventService eventService;

    @BeforeEach
    void setUp() {
        orgClassRepository = mock(OrgClassRepository.class);
        eventValidator = new EventValidator(orgClassRepository);
        eventRepository = mock(EventRepository.class);
        eventPoolRepository = mock(EventPoolRepository.class);
        eventService = new EventService(
                eventRepository,
                eventValidator,
                mock(AuditService.class),
                Clock.fixed(Instant.parse("2026-11-24T12:00:00Z"), ZoneOffset.UTC),
                mock(RegistrationRepository.class),
                orgClassRepository,
                eventPoolRepository
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("EventValidator từ chối audienceClassIds chứa phần tử null -> 400 VALIDATION_FAILED (BUG-05)")
    void validatorRejectsNullElementInAudienceClassIds() {
        Set<UUID> classIds = new HashSet<>();
        classIds.add(null);
        Instant start = Instant.parse("2026-12-01T08:00:00Z");
        EventUpsert upsert = new EventUpsert(
                "Hội thảo Test", "Mô tả", "Hội trường A",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), start.plusSeconds(4200),
                AttendanceMethod.DYNAMIC_QR, 50, classIds, "Workshop", 5, null
        );

        assertThatThrownBy(() -> eventValidator.validate(upsert))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("EventValidator từ chối activityType dài hơn 50 ký tự -> 400 VALIDATION_FAILED (BUG-05)")
    void validatorRejectsOverlongActivityType() {
        UUID classId = UUID.randomUUID();
        when(orgClassRepository.existsById(classId)).thenReturn(true);
        Instant start = Instant.parse("2026-12-01T08:00:00Z");
        EventUpsert upsert = new EventUpsert(
                "Hội thảo Test", "Mô tả", "Hội trường A",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), start.plusSeconds(4200),
                AttendanceMethod.DYNAMIC_QR, 50, Set.of(classId), "A".repeat(51), 5, null
        );

        assertThatThrownBy(() -> eventValidator.validate(upsert))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("escapeLikePattern escape ký tự %, _, ! an toàn (BUG-12)")
    void escapeLikePatternEscapesWildcards() {
        assertThat(EventService.escapeLikePattern(null)).isNull();
        assertThat(EventService.escapeLikePattern("   ")).isNull();
        assertThat(EventService.escapeLikePattern("100% AI_Workshop!"))
                .isEqualTo("100!% AI!_Workshop!!");
    }

    @Test
    @DisplayName("preview() và publish() từ chối sự kiện đã CANCELLED -> 409 VERSION_CONFLICT (BUG-03)")
    void previewAndPublishRejectCancelledEvent() {
        UUID ownerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T12:00:00Z");

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(ownerId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        Event cancelledEvent = new Event(
                eventId, ownerId, "Sự kiện đã hủy", "Mô tả", "Hội trường A",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.DYNAMIC_QR, 10, 3, 50, "Workshop", 5, Set.of(UUID.randomUUID())
        );
        cancelledEvent.setStatus(EventStatus.CANCELLED);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(cancelledEvent));

        assertThatThrownBy(() -> eventService.preview(eventId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VERSION_CONFLICT);

        assertThatThrownBy(() -> eventService.publish(eventId, new PublishRequest(true, 0)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VERSION_CONFLICT);
    }

    @Test
    @DisplayName("update() trên sự kiện GPS khi request bỏ qua attendanceMethod (null) và thiếu tọa độ -> 400 VALIDATION_FAILED, không làm mất tọa độ cũ (QE-55 P1)")
    void updateGpsEventOmittingAttendanceMethodRequiresGpsCoordinates() {
        UUID ownerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        when(orgClassRepository.existsById(classId)).thenReturn(true);

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(ownerId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        Event existingGpsEvent = new Event(
                eventId, ownerId, "Sự kiện GPS", "Mô tả", "Sân vận động QNU",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.GPS, 10, 3, 50, "Workshop", 5, Set.of(classId)
        );
        existingGpsEvent.setVersion(0);
        existingGpsEvent.setGpsLat(13.7589);
        existingGpsEvent.setGpsLng(109.2183);
        existingGpsEvent.setAllowedRadiusMeters(60);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(existingGpsEvent));

        // Request update bỏ qua attendanceMethod (null) và bỏ qua gpsLat/gpsLng (null)
        EventUpsert upsertWithoutMethodAndCoords = new EventUpsert(
                "Sự kiện GPS (đã sửa tên)", "Mô tả mới", "Sân vận động QNU",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                null, 50, Set.of(classId), "Workshop", 5, 0,
                null, null, null
        );

        assertThatThrownBy(() -> eventService.update(eventId, upsertWithoutMethodAndCoords))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        // Đảm bảo tọa độ cũ trên entity không bị ghi đè thành null
        assertThat(existingGpsEvent.getGpsLat()).isEqualTo(13.7589);
        assertThat(existingGpsEvent.getGpsLng()).isEqualTo(109.2183);
        assertThat(existingGpsEvent.getAllowedRadiusMeters()).isEqualTo(60);
    }

    @Test
    @DisplayName("publish() chặn công bố sự kiện GPS nếu thiếu cấu hình tọa độ tâm hoặc bán kính -> 409 GPS_NOT_CONFIGURED (QE-55 P1)")
    void publishRejectsGpsEventMissingCoordinates() {
        UUID ownerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T12:00:00Z");

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(ownerId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        Event unconfiguredGpsDraft = new Event(
                eventId, ownerId, "Sự kiện GPS thiếu tọa độ", "Mô tả", "Hội trường A",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.GPS, 10, 3, 50, "Workshop", 5, Set.of(UUID.randomUUID())
        );
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(unconfiguredGpsDraft));

        assertThatThrownBy(() -> eventService.publish(eventId, new PublishRequest(true, 0)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.GPS_NOT_CONFIGURED);

        assertThat(unconfiguredGpsDraft.getStatus()).isEqualTo(EventStatus.DRAFT);
    }

    @Test
    @DisplayName("EventValidator từ chối tọa độ GPS không hợp lệ hoặc bán kính ngoài [10, 500] (QE-55 / A-QE8-06)")
    void validatorRejectsInvalidGpsCoordinatesAndRadiusBounds() {
        UUID classId = UUID.randomUUID();
        when(orgClassRepository.existsById(classId)).thenReturn(true);
        Instant start = Instant.parse("2026-12-01T08:00:00Z");

        EventUpsert badLat = new EventUpsert(
                "Sự kiện GPS", "Mô tả", "QNU",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), start.plusSeconds(4200),
                AttendanceMethod.GPS, 50, Set.of(classId), "Thể thao", 5, null,
                95.0, 109.2183, 50
        );
        EventUpsert nanLng = new EventUpsert(
                "Sự kiện GPS", "Mô tả", "QNU",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), start.plusSeconds(4200),
                AttendanceMethod.GPS, 50, Set.of(classId), "Thể thao", 5, null,
                13.7589, Double.NaN, 50
        );
        EventUpsert radiusTooSmall = new EventUpsert(
                "Sự kiện GPS", "Mô tả", "QNU",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), start.plusSeconds(4200),
                AttendanceMethod.GPS, 50, Set.of(classId), "Thể thao", 5, null,
                13.7589, 109.2183, 9
        );
        EventUpsert radiusTooLarge = new EventUpsert(
                "Sự kiện GPS", "Mô tả", "QNU",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), start.plusSeconds(4200),
                AttendanceMethod.GPS, 50, Set.of(classId), "Thể thao", 5, null,
                13.7589, 109.2183, 501
        );

        for (EventUpsert invalid : List.of(badLat, nanLng, radiusTooSmall, radiusTooLarge)) {
            assertThatThrownBy(() -> eventValidator.validate(invalid))
                    .isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).getErrorCode())
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
    }

    @Test
    @DisplayName("EventValidator chấp nhận bán kính GPS tại đúng hai biên 10m và 500m (QE-55 / A-QE8-06)")
    void validatorAcceptsGpsRadiusExactBoundaries10And500() {
        UUID classId = UUID.randomUUID();
        when(orgClassRepository.existsById(classId)).thenReturn(true);
        Instant start = Instant.parse("2026-12-01T08:00:00Z");

        EventUpsert minRadius = new EventUpsert(
                "Sự kiện GPS 10m", "Mô tả", "QNU",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), start.plusSeconds(4200),
                AttendanceMethod.GPS, 50, Set.of(classId), "Thể thao", 5, null,
                13.7589, 109.2183, 10
        );
        EventUpsert maxRadius = new EventUpsert(
                "Sự kiện GPS 500m", "Mô tả", "QNU",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), start.plusSeconds(4200),
                AttendanceMethod.GPS, 50, Set.of(classId), "Thể thao", 5, null,
                13.7589, 109.2183, 500
        );

        assertThatCode(() -> eventValidator.validate(minRadius)).doesNotThrowAnyException();
        assertThatCode(() -> eventValidator.validate(maxRadius)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({"9, 50", "10, 10", "50, 50", "500, 500", "501, 50"})
    @DisplayName("create() dùng bán kính cấu hình hợp lệ hoặc mặc định 50 m (QE-55)")
    void createGpsEventWithNullRadiusAppliesConfiguredDefault(int configuredRadius, int expectedRadius) {
        eventService = new EventService(
                eventRepository,
                eventValidator,
                mock(AuditService.class),
                Clock.fixed(Instant.parse("2026-11-24T12:00:00Z"), ZoneOffset.UTC),
                mock(RegistrationRepository.class),
                orgClassRepository,
                mock(EventPoolRepository.class),
                configuredRadius
        );
        UUID ownerId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        Instant start = Instant.parse("2026-12-01T08:00:00Z");
        when(orgClassRepository.existsById(classId)).thenReturn(true);
        when(orgClassRepository.findAllById(any())).thenReturn(List.of());
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(ownerId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        EventUpsert upsert = new EventUpsert(
                "Giải chạy QNU", "Mô tả", "Sân vận động",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), start.plusSeconds(4200),
                AttendanceMethod.GPS, 100, Set.of(classId), "Thể thao", 5, null,
                13.7589, 109.2183, null
        );

        EventDetail created = eventService.create(upsert);

        assertThat(created.attendanceMethod()).isEqualTo(AttendanceMethod.GPS);
        assertThat(created.gpsLat()).isEqualTo(13.7589);
        assertThat(created.gpsLng()).isEqualTo(109.2183);
        assertThat(created.allowedRadiusMeters()).isEqualTo(expectedRadius);
    }

    @Test
    @DisplayName("toDetail() chỉ trả tọa độ tâm GPS cho đúng chủ sự kiện hoặc system admin (QE-55)")
    void toDetailRestrictsGpsCenterToOwnerOrSystemAdmin() {
        UUID ownerId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        when(orgClassRepository.findAllById(any())).thenReturn(List.of());

        Event gpsEvent = new Event(
                UUID.randomUUID(), ownerId, "Sự kiện GPS", "Mô tả", "Sân vận động",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.GPS, 10, 3, 50, "Thể thao", 5, Set.of(classId)
        );
        gpsEvent.setGpsLat(13.7589);
        gpsEvent.setGpsLng(109.2183);
        gpsEvent.setAllowedRadiusMeters(50);

        List<CurrentUser> unauthorizedViewers = List.of(
                new CurrentUser(studentId, null, List.of("STUDENT"), classId),
                new CurrentUser(studentId, null, List.of("ROLE_STUDENT"), classId),
                new CurrentUser(studentId, null, List.of("CVHT"), classId),
                new CurrentUser(studentId, null, List.of("CLASS_REPRESENTATIVE"), classId),
                new CurrentUser(studentId, null, List.of("EVENT_OWNER", "STUDENT"), classId),
                new CurrentUser(ownerId, null, null, classId)
        );
        for (CurrentUser viewer : unauthorizedViewers) {
            EventDetail detail = eventService.toDetail(gpsEvent, null, viewer);
            assertThat(detail.gpsLat()).as("viewer roles %s", viewer.roles()).isNull();
            assertThat(detail.gpsLng()).as("viewer roles %s", viewer.roles()).isNull();
            assertThat(detail.allowedRadiusMeters()).isEqualTo(50);
        }

        EventDetail withoutViewer = eventService.toDetail(gpsEvent);
        assertThat(withoutViewer.gpsLat()).isNull();
        assertThat(withoutViewer.gpsLng()).isNull();

        List<CurrentUser> authorizedViewers = List.of(
                new CurrentUser(ownerId, null, List.of("EVENT_OWNER"), null),
                new CurrentUser(studentId, null, List.of("SYSTEM_ADMIN"), null)
        );
        for (CurrentUser viewer : authorizedViewers) {
            EventDetail detail = eventService.toDetail(gpsEvent, null, viewer);
            assertThat(detail.gpsLat()).isEqualTo(13.7589);
            assertThat(detail.gpsLng()).isEqualTo(109.2183);
            assertThat(detail.allowedRadiusMeters()).isEqualTo(50);
        }
    }

    @Test
    @DisplayName("update() chuyển từ DYNAMIC_QR sang GPS nhưng thiếu tọa độ bị từ chối 400 VALIDATION_FAILED (QE-55)")
    void updateSwitchingQrToGpsWithoutCoordinatesIsRejected() {
        UUID ownerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        when(orgClassRepository.existsById(classId)).thenReturn(true);

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(ownerId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        Event qrDraft = new Event(
                eventId, ownerId, "Sự kiện QR", "Mô tả", "Hội trường A",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.DYNAMIC_QR, 10, 3, 50, "Workshop", 5, Set.of(classId)
        );
        qrDraft.setVersion(0);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(qrDraft));

        EventUpsert switchToGpsWithoutCoords = new EventUpsert(
                "Sự kiện chuyển GPS", "Mô tả", "Sân vận động",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.GPS, 50, Set.of(classId), "Workshop", 5, 0,
                null, null, 60
        );

        assertThatThrownBy(() -> eventService.update(eventId, switchToGpsWithoutCoords))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("update() chuyển từ GPS sang DYNAMIC_QR hợp lệ không bắt buộc tọa độ GPS (QE-55)")
    void updateSwitchingGpsBackToDynamicQrSucceeds() {
        UUID ownerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        when(orgClassRepository.existsById(classId)).thenReturn(true);
        when(orgClassRepository.findAllById(any())).thenReturn(List.of());
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(ownerId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        Event gpsDraft = new Event(
                eventId, ownerId, "Sự kiện GPS", "Mô tả", "Sân vận động",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.GPS, 10, 3, 50, "Workshop", 5, Set.of(classId)
        );
        gpsDraft.setVersion(0);
        gpsDraft.setGpsLat(13.7589);
        gpsDraft.setGpsLng(109.2183);
        gpsDraft.setAllowedRadiusMeters(60);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(gpsDraft));

        EventUpsert switchToQr = new EventUpsert(
                "Sự kiện chuyển QR", "Mô tả", "Hội trường A",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.DYNAMIC_QR, 50, Set.of(classId), "Workshop", 5, 0,
                null, null, null
        );

        EventDetail updated = eventService.update(eventId, switchToQr);

        assertThat(updated.attendanceMethod()).isEqualTo(AttendanceMethod.DYNAMIC_QR);
        assertThat(updated.gpsLat()).isNull();
        assertThat(updated.gpsLng()).isNull();
        assertThat(updated.allowedRadiusMeters()).isNull();
    }

    @Test
    @DisplayName("update() sự kiện GPS khi allowedRadiusMeters=null giữ nguyên bán kính cũ thay vì ghi đè về mặc định 50m (QE-55)")
    void updateGpsEventWithNullRadiusPreservesExistingRadius() {
        UUID ownerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        when(orgClassRepository.existsById(classId)).thenReturn(true);
        when(orgClassRepository.findAllById(any())).thenReturn(List.of());
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(ownerId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        Event gpsDraft = new Event(
                eventId, ownerId, "Sự kiện GPS 120m", "Mô tả", "Sân vận động",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.GPS, 10, 3, 50, "Workshop", 5, Set.of(classId)
        );
        gpsDraft.setVersion(0);
        gpsDraft.setGpsLat(13.7589);
        gpsDraft.setGpsLng(109.2183);
        gpsDraft.setAllowedRadiusMeters(120);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(gpsDraft));

        EventUpsert updateKeepingRadius = new EventUpsert(
                "Sự kiện GPS 120m (sửa tiêu đề)", "Mô tả mới", "Sân vận động",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.GPS, 50, Set.of(classId), "Workshop", 5, 0,
                13.7590, 109.2184, null
        );

        EventDetail updated = eventService.update(eventId, updateKeepingRadius);

        assertThat(updated.gpsLat()).isEqualTo(13.7590);
        assertThat(updated.gpsLng()).isEqualTo(109.2184);
        assertThat(updated.allowedRadiusMeters()).isEqualTo(120);
    }

    @Test
    @DisplayName("create() áp dụng defaultQrEpochSeconds/defaultQrGraceSeconds từ cấu hình và fallback khi ngoài biên (QE-42)")
    void createUsesConfiguredDefaultQrEpochAndGraceSeconds() {
        UUID ownerId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        when(orgClassRepository.existsById(classId)).thenReturn(true);
        when(orgClassRepository.findAllById(any())).thenReturn(List.of());
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(ownerId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        EventUpsert upsert = new EventUpsert(
                "Hội thảo QR Custom", "Mô tả", "Hội trường A",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.DYNAMIC_QR, 50, Set.of(classId), "Workshop", 5, null
        );

        EventService configuredService = new EventService(
                eventRepository, eventValidator, mock(AuditService.class),
                Clock.fixed(now, ZoneOffset.UTC), mock(RegistrationRepository.class), orgClassRepository,
                mock(EventPoolRepository.class), 50, 15, 4
        );
        EventDetail customDetail = configuredService.create(upsert);
        assertThat(customDetail.qrRotationSeconds()).isEqualTo(15);
        assertThat(customDetail.qrGraceSeconds()).isEqualTo(4);

        EventService invalidConfigService = new EventService(
                eventRepository, eventValidator, mock(AuditService.class),
                Clock.fixed(now, ZoneOffset.UTC), mock(RegistrationRepository.class), orgClassRepository,
                mock(EventPoolRepository.class), 50, 2, 99
        );
        EventDetail fallbackDetail = invalidConfigService.create(upsert);
        assertThat(fallbackDetail.qrRotationSeconds()).isEqualTo(10);
        assertThat(fallbackDetail.qrGraceSeconds()).isEqualTo(3);
    }

    @Test
    @DisplayName("toDetail() trả về đúng evidenceDeadline khi sự kiện đặt hạn nộp minh chứng riêng (QE-42)")
    void toDetailExposesEvidenceDeadline() {
        UUID ownerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        Instant customEvidenceDeadline = now.plusSeconds(48L * 3600L);
        when(orgClassRepository.findAllById(any())).thenReturn(List.of());

        Event event = new Event(
                eventId, ownerId, "Hội thảo có evidenceDeadline", "Mô tả", "Hội trường B",
                now.plusSeconds(3600), now.plusSeconds(7200),
                now.plusSeconds(1800), now.plusSeconds(3000), now.plusSeconds(7800),
                AttendanceMethod.DYNAMIC_QR, 10, 3, 50, "Workshop", 5, Set.of(classId)
        );
        event.setEvidenceDeadline(customEvidenceDeadline);

        EventDetail detail = eventService.toDetail(event);
        assertThat(detail.evidenceDeadline()).isEqualTo(customEvidenceDeadline);
    }

    @Test
    @DisplayName("EventValidator từ chối evidenceDeadline sớm hơn attendanceCloseAt -> 400 VALIDATION_FAILED (QE-42)")
    void validatorRejectsEvidenceDeadlineBeforeAttendanceCloseAt() {
        UUID classId = UUID.randomUUID();
        when(orgClassRepository.existsById(classId)).thenReturn(true);
        Instant start = Instant.parse("2026-12-01T08:00:00Z");
        Instant attClose = start.plusSeconds(4200);
        EventUpsert invalid = new EventUpsert(
                "Hội thảo hạn minh chứng sai", "Mô tả", "Hội trường A",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), attClose,
                AttendanceMethod.EVIDENCE, 50, Set.of(classId), "Workshop", 5, null,
                null, null, null, attClose.minusSeconds(1),
                null, null, null, null, null, null
        );

        assertThatThrownBy(() -> eventValidator.validate(invalid))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(apiEx.getDetails()).containsKey("fields");
                    assertThat(apiEx.getDetails().get("fields").toString()).contains("evidenceDeadline");
                });
    }

    @Test
    @DisplayName("create() và update() lưu và trả về đúng evidenceDeadline qua EventUpsert (QE-42)")
    void createAndUpdatePersistEvidenceDeadline() {
        UUID ownerId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        Instant attClose = now.plusSeconds(15000);
        Instant initialDeadline = attClose.plusSeconds(36L * 3600L);
        Instant updatedDeadline = attClose.plusSeconds(72L * 3600L);
        when(orgClassRepository.existsById(classId)).thenReturn(true);
        when(orgClassRepository.findAllById(any())).thenReturn(List.of());
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(ownerId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        EventUpsert createReq = new EventUpsert(
                "Hội thảo Evidence API", "Mô tả", "Hội trường A",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), attClose,
                AttendanceMethod.EVIDENCE, 50, Set.of(classId), "Workshop", 5, null,
                null, null, null, initialDeadline,
                null, null, null, null, null, null
        );
        EventDetail created = eventService.create(createReq);
        assertThat(created.evidenceDeadline()).isEqualTo(initialDeadline);

        Event draft = new Event(
                created.id(), ownerId, created.title(), created.description(), created.location(),
                created.startAt(), created.endAt(), created.registrationDeadline(),
                created.attendanceOpenAt(), created.attendanceCloseAt(),
                AttendanceMethod.EVIDENCE, 10, 3, 50, "Workshop", 5, Set.of(classId)
        );
        draft.setVersion(0);
        draft.setEvidenceDeadline(initialDeadline);
        when(eventRepository.findById(created.id())).thenReturn(Optional.of(draft));

        EventUpsert updateReq = new EventUpsert(
                "Hội thảo Evidence API (đã sửa hạn)", "Mô tả", "Hội trường A",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), attClose,
                AttendanceMethod.EVIDENCE, 50, Set.of(classId), "Workshop", 5, 0,
                null, null, null, updatedDeadline,
                null, null, null, null, null, null
        );
        EventDetail updated = eventService.update(created.id(), updateReq);
        assertThat(updated.evidenceDeadline()).isEqualTo(updatedDeadline);
    }

    @Test
    @DisplayName("update() tăng version khi chỉ đổi pool mà dòng sự kiện không có gì thay đổi (QE-12)")
    void updateForcesVersionIncrementWhenOnlyPoolsChange() {
        UUID eventId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        givenDraftEvent(UUID.randomUUID(), eventId, classId);

        eventService.update(eventId, upsertWithPools(classId, 0,
                List.of(new EventPoolUpsert(PoolScopeType.ALL, null, 20, 1, true, false, null))));

        verify(eventRepository).forceIncrementVersion(eventId);
    }

    @Test
    @DisplayName("update() không tăng version thêm khi dòng sự kiện đã được cập nhật (QE-12)")
    void updateDoesNotForceVersionIncrementWhenEventRowChanged() {
        UUID eventId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        givenDraftEvent(ownerId, eventId, classId);
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(inv -> {
            Event event = inv.getArgument(0);
            event.setVersion(event.getVersion() + 1);
            return event;
        });

        eventService.update(eventId, upsertWithPools(classId, 0,
                List.of(new EventPoolUpsert(PoolScopeType.ALL, null, 20, 1, true, false, null))));

        verify(eventRepository, never()).forceIncrementVersion(any());
    }

    @Test
    @DisplayName("update() không đổi pool và không đổi dữ liệu thì không tăng version (QE-12)")
    void updateWithoutAnyChangeKeepsVersion() {
        UUID eventId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        givenDraftEvent(ownerId, eventId, classId);

        eventService.update(eventId, upsertWithPools(classId, 0, null));

        verify(eventRepository, never()).forceIncrementVersion(any());
    }

    @Test
    @DisplayName("update() từ chối thay danh sách pool khi đã có pool được cấp suất -> 409 VERSION_CONFLICT (QE-12)")
    void updateRejectsReplacingPoolsWithGrantedSeats() {
        UUID eventId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        givenDraftEvent(ownerId, eventId, classId);
        EventPool granted = mock(EventPool.class);
        when(granted.getUsed()).thenReturn(1);
        when(eventPoolRepository.findByEventIdOrderByPriorityAscIdAsc(eventId)).thenReturn(List.of(granted));

        assertThatThrownBy(() -> eventService.update(eventId, upsertWithPools(classId, 0,
                        List.of(new EventPoolUpsert(PoolScopeType.ALL, null, 20, 1, true, false, null)))))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getErrorCode())
                .isEqualTo(ErrorCode.VERSION_CONFLICT);
        verify(eventRepository, never()).saveAndFlush(any());
        verify(eventPoolRepository, never()).deleteByEventId(any());
    }

    private Event givenDraftEvent(UUID ownerId, UUID eventId, UUID classId) {
        when(orgClassRepository.existsById(classId)).thenReturn(true);
        when(orgClassRepository.findAllById(any())).thenReturn(List.of());
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(ownerId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", List.of("EVENT_OWNER"))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER")))
        );

        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        Event draft = new Event(
                eventId, ownerId, "Hội thảo QE-12", "Mô tả", "Hội trường A",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.DYNAMIC_QR, 10, 3, 50, "Workshop", 5, Set.of(classId)
        );
        draft.setVersion(0);
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(draft));
        return draft;
    }

    private static EventUpsert upsertWithPools(UUID classId, int version, List<EventPoolUpsert> pools) {
        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        return new EventUpsert(
                "Hội thảo QE-12", "Mô tả", "Hội trường A",
                now.plusSeconds(7200), now.plusSeconds(14400),
                now.plusSeconds(3600), now.plusSeconds(7000), now.plusSeconds(15000),
                AttendanceMethod.DYNAMIC_QR, 50, Set.of(classId), "Workshop", 5, version,
                null, null, null, null, null, null, null, null, null, pools
        );
    }
}
