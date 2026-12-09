package vn.edu.qnu.events.event;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vn.edu.qnu.events.event.PublishedEditPolicy.PoolCapacityChange;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class PublishedEditPolicyTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID OWNER_ID = UUID.randomUUID();
    private static final UUID CLASS_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Instant START = Instant.parse("2026-12-20T01:00:00Z");

    @Test
    void changingOnlyTitleDescriptionAndQuotaLocksNothing() {
        Event event = event(AttendanceMethod.DYNAMIC_QR);
        Request request = new Request(event);
        request.title = "Tiêu đề mới";
        request.description = "Mô tả mới";
        request.quotaTotal = 60;

        PublishedEditPolicy.Assessment assessment = PublishedEditPolicy.assess(event, List.of(), request.build());

        assertThat(assessment.lockedFields()).isEmpty();
        assertThat(assessment.capacityChanges()).isEmpty();
        assertThat(assessment.hasCapacityIncrease()).isFalse();
    }

    @Test
    void timeLocationAudienceAndConfigurationAreLocked() {
        Event event = event(AttendanceMethod.DYNAMIC_QR);
        Request request = new Request(event);
        request.startAt = START.plusSeconds(600);
        request.location = "Hội trường C";
        request.audienceClassIds = Set.of(UUID.randomUUID());
        request.activityPoints = 10;

        PublishedEditPolicy.Assessment assessment = PublishedEditPolicy.assess(event, List.of(), request.build());

        assertThat(assessment.lockedFields())
                .containsExactly("startAt", "location", "audienceClassIds", "activityPoints");
    }

    @Test
    void missingRadiusOnGpsEventKeepsTheStoredRadius() {
        Event event = event(AttendanceMethod.GPS);
        event.setGpsLat(13.7589);
        event.setGpsLng(109.2183);
        event.setAllowedRadiusMeters(50);
        Request request = new Request(event);
        request.allowedRadiusMeters = null;

        assertThat(PublishedEditPolicy.assess(event, List.of(), request.build()).lockedFields()).isEmpty();
    }

    @Test
    void radiusAndCoordinatesAreLockedOnceSet() {
        Event event = event(AttendanceMethod.GPS);
        event.setGpsLat(13.7589);
        event.setGpsLng(109.2183);
        event.setAllowedRadiusMeters(50);
        Request request = new Request(event);
        request.allowedRadiusMeters = 80;
        request.gpsLat = 13.0;

        assertThat(PublishedEditPolicy.assess(event, List.of(), request.build()).lockedFields())
                .containsExactly("gpsLat", "allowedRadiusMeters");
    }

    @Test
    void metadataIsComparedAfterTrimming() {
        Event event = event(AttendanceMethod.DYNAMIC_QR);
        Request trimmed = new Request(event);
        trimmed.bannerUrl = "  https://example.com/banner.png  ";
        trimmed.organizerUnit = "  Phòng Đào tạo ";
        assertThat(PublishedEditPolicy.assess(event, List.of(), trimmed.build()).lockedFields()).isEmpty();

        Request emptied = new Request(event);
        emptied.bannerUrl = "   ";
        assertThat(PublishedEditPolicy.assess(event, List.of(), emptied.build()).lockedFields())
                .containsExactly("bannerUrl");
    }

    @Test
    void poolsAreMatchedByScopeNotByPosition() {
        Event event = event(AttendanceMethod.DYNAMIC_QR);
        EventPool classPool = storedPool(PoolScopeType.LOP, "K49CNTT1", 5, 1, true);
        EventPool allPool = storedPool(PoolScopeType.ALL, "ALL", 20, 2, false);
        Request request = new Request(event);
        request.quotaTotal = 60;
        request.pools = List.of(
                pool(PoolScopeType.ALL, null, 25, 2, false, false),
                pool(PoolScopeType.LOP, " k49cntt1 ", 8, 1, true, false));

        PublishedEditPolicy.Assessment assessment = PublishedEditPolicy.assess(event, List.of(classPool, allPool),
                request.build());

        assertThat(assessment.lockedFields()).isEmpty();
        assertThat(assessment.capacityChanges()).extracting(PoolCapacityChange::field, PoolCapacityChange::previousCapacity,
                        PoolCapacityChange::capacity)
                .containsExactly(
                        tuple("pools[0].capacity", 20, 25),
                        tuple("pools[1].capacity", 5, 8));
        assertThat(assessment.hasCapacityIncrease()).isTrue();
    }

    @Test
    void poolConfigurationChangesAreLockedWithTheirRequestIndex() {
        Event event = event(AttendanceMethod.DYNAMIC_QR);
        EventPool classPool = storedPool(PoolScopeType.LOP, "K49CNTT1", 5, 1, true);
        Request request = new Request(event);
        request.pools = List.of(pool(PoolScopeType.LOP, "K49CNTT1", 5, 2, false, true));

        assertThat(PublishedEditPolicy.assess(event, List.of(classPool), request.build()).lockedFields())
                .containsExactly("pools[0].priority", "pools[0].allowOverflow", "pools[0].isMandatory");

        Request poolAdded = new Request(event);
        poolAdded.pools = List.of(pool(PoolScopeType.LOP, "K49CNTT1", 5, 1, true, false),
                pool(PoolScopeType.KHOA, "CNTT", 5, 2, false, false));
        assertThat(PublishedEditPolicy.assess(event, List.of(classPool), poolAdded.build()).lockedFields())
                .containsExactly("pools");

        Request poolRemoved = new Request(event);
        poolRemoved.pools = List.of();
        assertThat(PublishedEditPolicy.assess(event, List.of(classPool), poolRemoved.build()).lockedFields())
                .containsExactly("pools");

        Request poolsOmitted = new Request(event);
        poolsOmitted.pools = null;
        assertThat(PublishedEditPolicy.assess(event, List.of(classPool), poolsOmitted.build()).lockedFields()).isEmpty();
    }

    @Test
    void capacityBelowUsedAndQuotaBelowRegisteredCountAreFieldErrors() {
        List<PoolCapacityChange> changes = List.of(
                new PoolCapacityChange(UUID.randomUUID(), "pools[0].capacity", 5, 4, 3),
                new PoolCapacityChange(UUID.randomUUID(), "pools[1].capacity", 5, 2, 3));

        assertThat(PublishedEditPolicy.capacityErrors(4, 2, changes))
                .containsOnlyKeys("pools[1].capacity", "quotaTotal");
        assertThat(PublishedEditPolicy.capacityErrors(4, 4, changes)).containsOnlyKeys("pools[1].capacity");

        List<PoolCapacityChange> validChanges = List.of(
                new PoolCapacityChange(UUID.randomUUID(), "pools[0].capacity", 5, 4, 3),
                new PoolCapacityChange(UUID.randomUUID(), "pools[1].capacity", 5, 3, 3));
        assertThat(PublishedEditPolicy.capacityErrors(3, 3, validChanges)).isEmpty();
    }

    private static EventPool storedPool(PoolScopeType scopeType, String scopeRef, int capacity, int priority,
                                        boolean allowOverflow) {
        EventPool pool = new EventPool(EVENT_ID, scopeType, scopeRef, capacity, priority, allowOverflow, false, null);
        // id do DB sinh khi lưu; pool đã lưu luôn có id
        ReflectionTestUtils.setField(pool, "id", UUID.randomUUID());
        return pool;
    }

    private static Event event(AttendanceMethod attendanceMethod) {
        Event event = new Event(EVENT_ID, OWNER_ID, "Hội thảo QE-102", "Mô tả", "Hội trường B",
                START, START.plusSeconds(2 * 3600), START.minusSeconds(2 * 3600), START.minusSeconds(900),
                START.plusSeconds(2 * 3600 + 1800), attendanceMethod, 10, 3, 50, "Workshop", 5,
                new HashSet<>(Set.of(CLASS_ID)));
        event.setBannerUrl("https://example.com/banner.png");
        event.setOrganizerUnit("Phòng Đào tạo");
        event.setParticipationConditions("Sinh viên toàn trường");
        event.setParticipationFee("Miễn phí");
        return event;
    }

    private static EventPoolUpsert pool(PoolScopeType scopeType, String scopeRef, int capacity, int priority,
                                        boolean allowOverflow, boolean isMandatory) {
        return new EventPoolUpsert(scopeType, scopeRef, capacity, priority, allowOverflow, isMandatory, null);
    }

    // Yêu cầu mang nguyên giá trị đang lưu; test chỉ đổi vài trường rồi xem trường nào bị khóa.
    private static final class Request {
        private String title;
        private String description;
        private String location;
        private Instant startAt;
        private Instant endAt;
        private Instant registrationDeadline;
        private Instant attendanceOpenAt;
        private Instant attendanceCloseAt;
        private AttendanceMethod attendanceMethod;
        private Integer quotaTotal;
        private Set<UUID> audienceClassIds;
        private String activityType;
        private Integer activityPoints;
        private final Integer version = 0;
        private Double gpsLat;
        private Double gpsLng;
        private Integer allowedRadiusMeters;
        private Instant evidenceDeadline;
        private String bannerUrl;
        private String organizerUnit;
        private String participationConditions;
        private String participationFee;
        private Boolean allowOfflineSync;
        private List<EventPoolUpsert> pools = new ArrayList<>();

        Request(Event event) {
            title = event.getTitle();
            description = event.getDescription();
            location = event.getLocation();
            startAt = event.getStartAt();
            endAt = event.getEndAt();
            registrationDeadline = event.getRegistrationDeadline();
            attendanceOpenAt = event.getAttendanceOpenAt();
            attendanceCloseAt = event.getAttendanceCloseAt();
            attendanceMethod = event.getAttendanceMethod();
            quotaTotal = event.getQuotaTotal();
            audienceClassIds = new HashSet<>(event.getAudienceClassIds());
            activityType = event.getActivityType();
            activityPoints = event.getActivityPoints();
            gpsLat = event.getGpsLat();
            gpsLng = event.getGpsLng();
            allowedRadiusMeters = event.getAllowedRadiusMeters();
            evidenceDeadline = event.getEvidenceDeadline();
            bannerUrl = event.getBannerUrl();
            organizerUnit = event.getOrganizerUnit();
            participationConditions = event.getParticipationConditions();
            participationFee = event.getParticipationFee();
            allowOfflineSync = event.isAllowOfflineSync();
        }

        EventUpsert build() {
            return new EventUpsert(title, description, location, startAt, endAt, registrationDeadline,
                    attendanceOpenAt, attendanceCloseAt, attendanceMethod, quotaTotal, audienceClassIds, activityType,
                    activityPoints, version, gpsLat, gpsLng, allowedRadiusMeters, evidenceDeadline, bannerUrl,
                    organizerUnit, participationConditions, participationFee, allowOfflineSync, pools);
        }
    }
}
