package vn.edu.qnu.events.event;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Quy tắc sửa sự kiện đã công bố có đăng ký (A-EVT-01, BR-QTA-10): chỉ tiêu đề, mô tả, tổng số chỗ và sức chứa pool
 * được đổi; trường khác phải trùng giá trị đang lưu, pool phải giữ nguyên phạm vi và cấu hình.
 */
final class PublishedEditPolicy {

    // Trường được ghi vào audit EVENT_UPDATE.changedFields, theo đúng thứ tự này.
    private static final List<String> TRACKED_FIELDS = List.of(
            "title", "description", "location", "startAt", "endAt", "registrationDeadline",
            "attendanceOpenAt", "attendanceCloseAt", "attendanceMethod", "gpsLat", "gpsLng", "allowedRadiusMeters",
            "evidenceDeadline", "quotaTotal", "activityType", "activityPoints", "audienceClassIds",
            "bannerUrl", "organizerUnit", "participationConditions", "participationFee", "allowOfflineSync",
            "pools", "status");
    private static final Map<String, Method> ACCESSORS = Arrays.stream(EventDetail.class.getRecordComponents())
            .collect(Collectors.toMap(RecordComponent::getName, RecordComponent::getAccessor));

    private PublishedEditPolicy() {
    }

    record PoolCapacityChange(UUID poolId, String field, int previousCapacity, int capacity, int used) {
        boolean isIncrease() {
            return capacity > previousCapacity;
        }
    }

    record Assessment(List<String> lockedFields, List<PoolCapacityChange> capacityChanges) {
        boolean hasCapacityIncrease() {
            return capacityChanges.stream().anyMatch(PoolCapacityChange::isIncrease);
        }
    }

    static Assessment assess(Event event, List<EventPool> pools, EventUpsert upsert) {
        List<String> locked = new ArrayList<>();
        List<PoolCapacityChange> capacityChanges = new ArrayList<>();

        changed(locked, "startAt", event.getStartAt(), upsert.startAt());
        changed(locked, "endAt", event.getEndAt(), upsert.endAt());
        changed(locked, "registrationDeadline", event.getRegistrationDeadline(), upsert.registrationDeadline());
        changed(locked, "attendanceOpenAt", event.getAttendanceOpenAt(), upsert.attendanceOpenAt());
        changed(locked, "attendanceCloseAt", event.getAttendanceCloseAt(), upsert.attendanceCloseAt());
        changed(locked, "location", event.getLocation(), upsert.location());
        changed(locked, "audienceClassIds", event.getAudienceClassIds(),
                upsert.audienceClassIds() == null ? Set.of() : upsert.audienceClassIds());
        changed(locked, "attendanceMethod", event.getAttendanceMethod(),
                upsert.attendanceMethod() != null ? upsert.attendanceMethod() : event.getAttendanceMethod());
        changed(locked, "gpsLat", event.getGpsLat(), upsert.gpsLat());
        changed(locked, "gpsLng", event.getGpsLng(), upsert.gpsLng());
        // Cùng cách tính với applyGpsConfiguration: sự kiện GPS không gửi bán kính thì giữ bán kính đang lưu.
        Integer requestedRadius = upsert.allowedRadiusMeters();
        changed(locked, "allowedRadiusMeters", event.getAllowedRadiusMeters(),
                event.getAttendanceMethod() == AttendanceMethod.GPS && requestedRadius == null
                        ? event.getAllowedRadiusMeters() : requestedRadius);
        changed(locked, "evidenceDeadline", event.getEvidenceDeadline(), upsert.evidenceDeadline());
        changed(locked, "activityType", event.getActivityType(), upsert.activityType());
        changed(locked, "activityPoints", event.getActivityPoints(), upsert.activityPoints());
        // Giá trị so sánh phải là giá trị sẽ được lưu sau khi chuẩn hóa (trim, chuỗi rỗng thành null).
        changed(locked, "bannerUrl", event.getBannerUrl(), EventValidator.normalizeSingleLine(upsert.bannerUrl()));
        changed(locked, "organizerUnit", event.getOrganizerUnit(), EventValidator.normalizeSingleLine(upsert.organizerUnit()));
        changed(locked, "participationConditions", event.getParticipationConditions(),
                upsert.participationConditions() == null || upsert.participationConditions().isBlank()
                        ? null : upsert.participationConditions());
        changed(locked, "participationFee", event.getParticipationFee(),
                EventValidator.normalizeSingleLine(upsert.participationFee()));
        changed(locked, "allowOfflineSync", event.isAllowOfflineSync(),
                upsert.allowOfflineSync() == null || upsert.allowOfflineSync());

        if (upsert.pools() != null) {
            assessPools(pools, upsert.pools(), locked, capacityChanges);
        }
        return new Assessment(List.copyOf(locked), List.copyOf(capacityChanges));
    }

    static Map<String, String> capacityErrors(int registeredCount, int quotaTotal, List<PoolCapacityChange> changes) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (PoolCapacityChange change : changes) {
            if (change.capacity() < change.used()) {
                errors.put(change.field(), "Sức chứa pool không được thấp hơn số suất đã cấp (" + change.used() + ").");
            }
        }
        if (quotaTotal < registeredCount) {
            errors.put("quotaTotal", "Tổng số chỗ không được thấp hơn số người đã đăng ký (" + registeredCount + ").");
        }
        return errors;
    }

    static List<String> changedFields(EventDetail before, EventDetail after) {
        List<String> changed = new ArrayList<>();
        for (String field : TRACKED_FIELDS) {
            if ("pools".equals(field)) {
                if (!poolContents(before.pools()).equals(poolContents(after.pools()))) {
                    changed.add(field);
                }
                continue;
            }
            try {
                Method accessor = ACCESSORS.get(field);
                if (!Objects.equals(accessor.invoke(before), accessor.invoke(after))) {
                    changed.add(field);
                }
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("Không đọc được trường " + field + " của EventDetail", ex);
            }
        }
        return changed;
    }

    // Lưu bản nháp tạo lại dòng pool nên id luôn khác; pool chỉ tính là đổi khi nội dung khác, không xét thứ tự.
    private static List<String> poolContents(List<EventPoolResponse> pools) {
        return pools.stream()
                .map(pool -> pool.scopeType() + "|" + pool.scopeRef() + "|" + pool.capacity() + "|" + pool.used()
                        + "|" + pool.priority() + "|" + pool.allowOverflow() + "|" + pool.isMandatory()
                        + "|" + pool.reservedUntil())
                .sorted()
                .toList();
    }

    private static void assessPools(
            List<EventPool> stored,
            List<EventPoolUpsert> requested,
            List<String> locked,
            List<PoolCapacityChange> capacityChanges
    ) {
        Map<String, EventPool> byScope = stored.stream()
                .collect(Collectors.toMap(PublishedEditPolicy::scopeKey, pool -> pool));
        Set<UUID> matched = new HashSet<>();
        for (int i = 0; i < requested.size(); i++) {
            EventPoolUpsert pool = requested.get(i);
            EventPool match = byScope.get(scopeKey(pool));
            if (match == null) {
                locked.add("pools");
                continue;
            }
            matched.add(match.getId());
            String prefix = "pools[" + i + "].";
            changed(locked, prefix + "priority", match.getPriority(), pool.priority());
            changed(locked, prefix + "allowOverflow", match.isAllowOverflow(), pool.overflow());
            changed(locked, prefix + "isMandatory", match.isMandatory(), pool.mandatory());
            changed(locked, prefix + "reservedUntil", match.getReservedUntil(), pool.reservedUntil());
            if (pool.capacity() != null && pool.capacity() != match.getCapacity()) {
                capacityChanges.add(new PoolCapacityChange(
                        match.getId(), prefix + "capacity", match.getCapacity(), pool.capacity(), match.getUsed()));
            }
        }
        if (matched.size() != stored.size() && !locked.contains("pools")) {
            locked.add("pools");
        }
    }

    // Cùng khóa phạm vi với EventValidator.validateScope; pool được ghép theo phạm vi chứ không theo vị trí.
    private static String scopeKey(EventPool pool) {
        return pool.getScopeType() == PoolScopeType.ALL
                ? PoolScopeType.ALL.name()
                : pool.getScopeType().name() + ":" + pool.getScopeRef().trim().toUpperCase(Locale.ROOT);
    }

    private static String scopeKey(EventPoolUpsert pool) {
        if (pool.scopeType() == null) {
            return "";
        }
        return pool.scopeType() == PoolScopeType.ALL
                ? PoolScopeType.ALL.name()
                : pool.scopeType().name() + ":"
                        + (pool.scopeRef() == null ? "" : pool.scopeRef().trim().toUpperCase(Locale.ROOT));
    }

    private static void changed(List<String> locked, String field, Object stored, Object requested) {
        if (!Objects.equals(stored, requested)) {
            locked.add(field);
        }
    }
}
