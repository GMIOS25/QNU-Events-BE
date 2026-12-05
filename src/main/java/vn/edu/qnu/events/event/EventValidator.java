package vn.edu.qnu.events.event;

import org.springframework.stereotype.Component;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.student.OrgClass;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class EventValidator {

    private static final int MIN_GPS_RADIUS_METERS = 10;
    private static final int MAX_GPS_RADIUS_METERS = 500;
    private static final int MAX_BANNER_URL_LENGTH = 500;
    private static final int MAX_SHORT_TEXT_LENGTH = 150;
    private static final int MAX_SCOPE_REF_LENGTH = 100;
    private static final int MIN_POOL_CAPACITY = 1;
    private static final int MIN_POOL_PRIORITY = 1;

    private final OrgClassRepository orgClassRepository;

    public EventValidator(OrgClassRepository orgClassRepository) {
        this.orgClassRepository = orgClassRepository;
    }

    public void validate(EventUpsert upsert) {
        AttendanceMethod effectiveMethod = upsert.attendanceMethod() != null
                ? upsert.attendanceMethod()
                : AttendanceMethod.DYNAMIC_QR;
        validate(upsert, effectiveMethod);
    }

    public void validate(EventUpsert upsert, AttendanceMethod effectiveMethod) {
        Map<String, String> fieldErrors = new HashMap<>();

        if (upsert.startAt() != null && upsert.endAt() != null) {
            if (!upsert.endAt().isAfter(upsert.startAt())) {
                fieldErrors.put("endAt", "Thời gian kết thúc phải sau thời gian bắt đầu.");
            }
        }

        if (upsert.attendanceOpenAt() != null && upsert.attendanceCloseAt() != null) {
            if (!upsert.attendanceCloseAt().isAfter(upsert.attendanceOpenAt())) {
                fieldErrors.put("attendanceCloseAt", "Thời gian đóng điểm danh phải sau thời gian mở điểm danh.");
            }
        }

        if (upsert.registrationDeadline() != null && upsert.attendanceCloseAt() != null) {
            if (upsert.registrationDeadline().isAfter(upsert.attendanceCloseAt())) {
                fieldErrors.put("registrationDeadline", "Hạn chót đăng ký phải trước hoặc bằng thời gian đóng điểm danh.");
            }
        }

        if (upsert.evidenceDeadline() != null && upsert.attendanceCloseAt() != null) {
            if (upsert.evidenceDeadline().isBefore(upsert.attendanceCloseAt())) {
                fieldErrors.put("evidenceDeadline", "Hạn nộp minh chứng phải lớn hơn hoặc bằng thời gian đóng điểm danh.");
            }
        }

        if (upsert.quotaTotal() == null || upsert.quotaTotal() < 1) {
            fieldErrors.put("quotaTotal", "Số lượng chỗ tối thiểu là 1.");
        }

        if (upsert.activityPoints() == null || upsert.activityPoints() < 0) {
            fieldErrors.put("activityPoints", "Điểm rèn luyện phải lớn hơn hoặc bằng 0.");
        }

        if (upsert.activityType() != null && upsert.activityType().length() > 50) {
            fieldErrors.put("activityType", "Loại hoạt động không vượt quá 50 ký tự.");
        }

        populateGpsFieldErrors(
                effectiveMethod,
                upsert.gpsLat(),
                upsert.gpsLng(),
                upsert.allowedRadiusMeters(),
                false,
                fieldErrors
        );

        if (upsert.audienceClassIds() == null || upsert.audienceClassIds().isEmpty()) {
            fieldErrors.put("audienceClassIds", "Phải chọn ít nhất một lớp đối tượng tham gia.");
        } else {
            for (UUID classId : upsert.audienceClassIds()) {
                if (classId == null) {
                    fieldErrors.put("audienceClassIds", "Danh sách lớp đối tượng chứa giá trị rỗng không hợp lệ.");
                    break;
                }
                if (!orgClassRepository.existsById(classId)) {
                    fieldErrors.put("audienceClassIds", "Lớp học có ID " + classId + " không tồn tại.");
                    break;
                }
            }
        }

        validateOptionalMetadata(upsert, fieldErrors);
        validatePools(upsert, fieldErrors);

        if (!fieldErrors.isEmpty()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Thông tin sự kiện không hợp lệ.",
                    Map.of("fields", fieldErrors)
            );
        }
    }

    public void validateGpsConfiguration(Event event) {
        Map<String, String> fieldErrors = new HashMap<>();
        populateGpsFieldErrors(
                event.getAttendanceMethod(),
                event.getGpsLat(),
                event.getGpsLng(),
                event.getAllowedRadiusMeters(),
                true,
                fieldErrors
        );
        if (!fieldErrors.isEmpty()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Thông tin sự kiện không hợp lệ.",
                    Map.of("fields", fieldErrors)
            );
        }
    }

    public boolean hasValidGpsConfiguration(Event event) {
        if (event.getAttendanceMethod() != AttendanceMethod.GPS) {
            return true;
        }
        Map<String, String> fieldErrors = new HashMap<>();
        populateGpsFieldErrors(
                event.getAttendanceMethod(),
                event.getGpsLat(),
                event.getGpsLng(),
                event.getAllowedRadiusMeters(),
                true,
                fieldErrors
        );
        return fieldErrors.isEmpty();
    }

    static boolean isValidGpsRadius(int radiusMeters) {
        return radiusMeters >= MIN_GPS_RADIUS_METERS && radiusMeters <= MAX_GPS_RADIUS_METERS;
    }

    private static void validateOptionalMetadata(EventUpsert upsert, Map<String, String> fieldErrors) {
        String bannerUrl = normalizeSingleLine(upsert.bannerUrl());
        if (bannerUrl != null) {
            if (bannerUrl.length() > MAX_BANNER_URL_LENGTH) {
                fieldErrors.put("bannerUrl", "Đường dẫn banner không vượt quá 500 ký tự.");
            } else if (!isHttpUrl(bannerUrl)) {
                fieldErrors.put("bannerUrl", "Đường dẫn banner phải là địa chỉ http:// hoặc https://.");
            }
        }
        String organizerUnit = normalizeSingleLine(upsert.organizerUnit());
        if (organizerUnit != null && organizerUnit.length() > MAX_SHORT_TEXT_LENGTH) {
            fieldErrors.put("organizerUnit", "Đơn vị tổ chức không vượt quá 150 ký tự.");
        }
        String participationFee = normalizeSingleLine(upsert.participationFee());
        if (participationFee != null && participationFee.length() > MAX_SHORT_TEXT_LENGTH) {
            fieldErrors.put("participationFee", "Phí tham gia không vượt quá 150 ký tự.");
        }
    }

    static String normalizeSingleLine(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean isHttpUrl(String value) {
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            return uri.getHost() != null
                    && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private void validatePools(EventUpsert upsert, Map<String, String> fieldErrors) {
        List<EventPoolUpsert> pools = upsert.pools();
        if (pools == null || pools.isEmpty()) {
            return;
        }
        Set<String> audienceClassCodes = loadAudienceClassCodes(pools, upsert.audienceClassIds());
        long totalCapacity = 0L;
        Set<String> seenScopes = new HashSet<>();
        for (int i = 0; i < pools.size(); i++) {
            EventPoolUpsert pool = pools.get(i);
            String fieldPrefix = "pools[" + i + "].";
            if (pool == null) {
                fieldErrors.put("pools[" + i + "]", "Pool không được rỗng.");
                continue;
            }
            String scopeKey = validateScope(pool, audienceClassCodes, fieldErrors, fieldPrefix);
            if (scopeKey != null && !seenScopes.add(scopeKey)) {
                fieldErrors.put(fieldPrefix + "scopeRef", "Trùng phạm vi với một pool khác trong cùng sự kiện.");
            }
            if (pool.capacity() == null || pool.capacity() < MIN_POOL_CAPACITY) {
                fieldErrors.put(fieldPrefix + "capacity", "Sức chứa pool tối thiểu là 1.");
            } else {
                totalCapacity += pool.capacity();
            }
            if (pool.priority() == null || pool.priority() < MIN_POOL_PRIORITY) {
                fieldErrors.put(fieldPrefix + "priority", "Thứ tự ưu tiên pool tối thiểu là 1.");
            }
            if (pool.mandatory() && pool.overflow()) {
                fieldErrors.put(fieldPrefix + "isMandatory",
                        "Pool bắt buộc không được đồng thời cho phép mượn chỗ (allowOverflow).");
            }
        }
        if (upsert.quotaTotal() != null && totalCapacity > upsert.quotaTotal()) {
            fieldErrors.put("pools", "Tổng sức chứa các pool (" + totalCapacity
                    + ") không được vượt tổng số chỗ (" + upsert.quotaTotal() + ").");
        }
    }

    private Set<String> loadAudienceClassCodes(List<EventPoolUpsert> pools, Set<UUID> audienceClassIds) {
        boolean hasClassPool = pools.stream().anyMatch(pool -> pool != null && pool.scopeType() == PoolScopeType.LOP);
        if (!hasClassPool || audienceClassIds == null || audienceClassIds.isEmpty()
                || audienceClassIds.stream().anyMatch(Objects::isNull)) {
            return Set.of();
        }
        return orgClassRepository.findAllById(audienceClassIds).stream()
                .map(OrgClass::getCode)
                .collect(Collectors.toSet());
    }

    private String validateScope(EventPoolUpsert pool, Set<String> audienceClassCodes,
                                 Map<String, String> fieldErrors, String fieldPrefix) {
        if (pool.scopeType() == null) {
            fieldErrors.put(fieldPrefix + "scopeType", "Loại phạm vi pool là bắt buộc.");
            return null;
        }
        if (pool.scopeType() == PoolScopeType.ALL) {
            return PoolScopeType.ALL.name();
        }
        String scopeRef = pool.scopeRef() == null ? "" : pool.scopeRef().trim();
        if (scopeRef.isEmpty()) {
            fieldErrors.put(fieldPrefix + "scopeRef", "Phạm vi pool là bắt buộc.");
            return null;
        }
        if (scopeRef.length() > MAX_SCOPE_REF_LENGTH) {
            fieldErrors.put(fieldPrefix + "scopeRef", "Phạm vi pool không vượt quá 100 ký tự.");
            return null;
        }
        if (pool.scopeType() == PoolScopeType.LOP && !audienceClassCodes.contains(scopeRef)) {
            fieldErrors.put(fieldPrefix + "scopeRef",
                    "Mã lớp " + scopeRef + " không nằm trong danh sách lớp đối tượng của sự kiện.");
            return null;
        }
        return pool.scopeType().name() + ":" + scopeRef.toUpperCase(Locale.ROOT);
    }

    private void populateGpsFieldErrors(
            AttendanceMethod method,
            Double gpsLat,
            Double gpsLng,
            Integer allowedRadiusMeters,
            boolean requireRadiusForGps,
            Map<String, String> fieldErrors
    ) {
        if (method == AttendanceMethod.GPS) {
            if (gpsLat == null || !Double.isFinite(gpsLat)
                    || gpsLat < -90.0 || gpsLat > 90.0) {
                fieldErrors.put("gpsLat", "Vĩ độ tâm sự kiện (gpsLat) phải là số hữu hạn trong khoảng [-90, 90].");
            }
            if (gpsLng == null || !Double.isFinite(gpsLng)
                    || gpsLng < -180.0 || gpsLng > 180.0) {
                fieldErrors.put("gpsLng", "Kinh độ tâm sự kiện (gpsLng) phải là số hữu hạn trong khoảng [-180, 180].");
            }
            if ((requireRadiusForGps && allowedRadiusMeters == null)
                    || (allowedRadiusMeters != null && !isValidGpsRadius(allowedRadiusMeters))) {
                fieldErrors.put("allowedRadiusMeters", "Bán kính điểm danh GPS phải nằm trong khoảng từ 10 đến 500 mét.");
            }
        } else {
            if (gpsLat != null && (!Double.isFinite(gpsLat)
                    || gpsLat < -90.0 || gpsLat > 90.0)) {
                fieldErrors.put("gpsLat", "Vĩ độ tâm sự kiện (gpsLat) phải nằm trong khoảng [-90, 90].");
            }
            if (gpsLng != null && (!Double.isFinite(gpsLng)
                    || gpsLng < -180.0 || gpsLng > 180.0)) {
                fieldErrors.put("gpsLng", "Kinh độ tâm sự kiện (gpsLng) phải nằm trong khoảng [-180, 180].");
            }
            if (allowedRadiusMeters != null && !isValidGpsRadius(allowedRadiusMeters)) {
                fieldErrors.put("allowedRadiusMeters", "Bán kính điểm danh GPS phải nằm trong khoảng từ 10 đến 500 mét.");
            }
        }
    }
}

