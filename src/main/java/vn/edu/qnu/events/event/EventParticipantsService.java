package vn.edu.qnu.events.event;

import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class EventParticipantsService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final List<String> HOLDING_A_SEAT =
            List.of(RegistrationStatus.REGISTERED.name(), RegistrationStatus.WAITING_LIST.name());

    // Mỗi sinh viên một dòng theo lần đăng ký mới nhất. Điểm danh lấy bản ACCEPTED nếu có, không thì bản mới nhất,
    // để minh chứng đang chờ không hiện như đã điểm danh.
    private static final String ROSTER_SOURCE = """
            FROM (
                SELECT DISTINCT ON (r.student_id)
                       r.id, r.student_id, r.status, r.pool_id, r.wait_order, r.created_at
                FROM registrations r
                WHERE r.event_id = :eventId
                ORDER BY r.student_id, r.created_at DESC, r.id DESC
            ) r
            JOIN app_user u ON u.id = r.student_id
            LEFT JOIN org_class c ON c.id = u.class_id
            LEFT JOIN LATERAL (
                SELECT a.status, a.method, a.recorded_at,
                       a.suspicious_flag, a.suspicious_reason,
                       a.checkin_distance_meters, a.gps_accuracy
                FROM attendances a
                WHERE a.event_id = :eventId AND a.student_id = r.student_id
                ORDER BY (a.status = 'ACCEPTED') DESC, a.recorded_at DESC, a.created_at DESC, a.id DESC
                LIMIT 1
            ) a ON TRUE
            WHERE 1 = 1
            """;

    private static final String ROSTER_ROWS = """
            SELECT r.student_id, u.student_code, u.full_name, c.name AS class_name, r.status, r.pool_id, r.wait_order,
                   COALESCE(a.status, 'NOT_CHECKED_IN') AS attendance_status, a.method AS attendance_method,
                   a.recorded_at AS attendance_at, r.created_at AS registered_at,
                   a.suspicious_flag, a.suspicious_reason,
                   a.checkin_distance_meters, a.gps_accuracy
            """;

    // Bộ đếm lấy từ cùng nguồn "lần đăng ký mới nhất" với danh sách nên luôn khớp totalElements của danh sách mặc định.
    private static final String COUNTERS = """
            SELECT
                COUNT(*) FILTER (WHERE s.status = 'REGISTERED') AS registered,
                COUNT(*) FILTER (WHERE s.status = 'WAITING_LIST') AS waiting_list,
                (SELECT COUNT(*) FROM attendances a
                    WHERE a.event_id = :eventId AND a.status = 'ACCEPTED') AS checked_in,
                (SELECT COUNT(*) FROM attendances a
                    WHERE a.event_id = :eventId AND a.status = 'PENDING') AS pending_evidence
            FROM (
                SELECT DISTINCT ON (r.student_id) r.status
                FROM registrations r
                WHERE r.event_id = :eventId
                ORDER BY r.student_id, r.created_at DESC, r.id DESC
            ) s
            """;

    private static final RowMapper<EventParticipantItem> ROW_MAPPER = (rs, rowNum) -> {
        String attendanceMethod = rs.getString("attendance_method");
        boolean isGps = "GPS".equals(attendanceMethod) || "OFFLINE_GPS".equals(attendanceMethod);
        Boolean rawSuspicious = rs.getObject("suspicious_flag", Boolean.class);
        // Chỉ trả thông tin cảnh báo GPS cho điểm danh GPS (hoặc khi có cờ nghi ngờ) để giữ gọn dòng QR/minh chứng.
        Boolean suspiciousFlag = (isGps || Boolean.TRUE.equals(rawSuspicious)) ? rawSuspicious : null;
        String suspiciousReason = suspiciousFlag != null ? rs.getString("suspicious_reason") : null;
        Double checkinDistanceMeters = isGps ? rs.getObject("checkin_distance_meters", Double.class) : null;
        Double gpsAccuracyMeters = isGps ? rs.getObject("gps_accuracy", Double.class) : null;
        return new EventParticipantItem(
                rs.getObject("student_id", UUID.class),
                rs.getString("student_code"),
                rs.getString("full_name"),
                rs.getString("class_name"),
                RegistrationStatus.valueOf(rs.getString("status")),
                rs.getObject("pool_id", UUID.class),
                rs.getObject("wait_order", Long.class),
                rs.getString("attendance_status"),
                attendanceMethod,
                toInstant(rs.getTimestamp("attendance_at")),
                toInstant(rs.getTimestamp("registered_at")),
                suspiciousFlag,
                suspiciousReason,
                checkinDistanceMeters,
                gpsAccuracyMeters);
    };

    private final JdbcClient jdbcClient;
    private final EventRepository eventRepository;

    public EventParticipantsService(JdbcClient jdbcClient, EventRepository eventRepository) {
        this.jdbcClient = jdbcClient;
        this.eventRepository = eventRepository;
    }

    @Transactional(readOnly = true)
    public EventParticipantsPage participants(
            UUID eventId,
            RegistrationStatus status,
            ParticipantAttendance attendance,
            String q,
            Pageable pageable) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("EVENT_OWNER")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        if (!eventRepository.existsByIdAndOwnerId(eventId, currentUser.userId())) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }

        Map<String, Object> params = new HashMap<>();
        params.put("eventId", eventId);
        StringBuilder where = new StringBuilder();
        if (status != null) {
            where.append(" AND r.status = :status");
            params.put("status", status.name());
        } else {
            where.append(" AND r.status IN (:holdingASeat)");
            params.put("holdingASeat", HOLDING_A_SEAT);
        }
        if (attendance != null) {
            where.append(" AND COALESCE(a.status, 'NOT_CHECKED_IN') = :attendance");
            params.put("attendance", attendance.name());
        }
        String keyword = q == null ? "" : q.trim();
        if (!keyword.isEmpty()) {
            String escaped = keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            where.append(" AND (u.student_code ILIKE :codePrefix ESCAPE '\\'")
                    .append(" OR u.full_name ILIKE :nameContains ESCAPE '\\')");
            params.put("codePrefix", escaped + "%");
            params.put("nameContains", "%" + escaped + "%");
        }

        long totalElements = jdbcClient.sql("SELECT COUNT(*) " + ROSTER_SOURCE + where)
                .params(params)
                .query(Long.class)
                .single();
        int size = Math.clamp(pageable.getPageSize(), 1, MAX_PAGE_SIZE);
        Map<String, Object> rowParams = new HashMap<>(params);
        rowParams.put("limit", size);
        rowParams.put("offset", (long) size * pageable.getPageNumber());
        List<EventParticipantItem> rows = jdbcClient.sql(ROSTER_ROWS + ROSTER_SOURCE + where
                        + " ORDER BY r.created_at DESC, r.id DESC LIMIT :limit OFFSET :offset")
                .params(rowParams)
                .query(ROW_MAPPER)
                .list();
        ParticipantCounters counters = jdbcClient.sql(COUNTERS)
                .param("eventId", eventId)
                .query((rs, rowNum) -> new ParticipantCounters(
                        rs.getLong("registered"),
                        rs.getLong("waiting_list"),
                        rs.getLong("checked_in"),
                        rs.getLong("pending_evidence")))
                .single();

        return new EventParticipantsPage(rows, totalElements, (int) ((totalElements + size - 1) / size), size,
                pageable.getPageNumber(), counters);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp != null ? timestamp.toInstant() : null;
    }
}
