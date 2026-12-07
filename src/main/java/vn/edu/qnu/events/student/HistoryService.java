package vn.edu.qnu.events.student;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class HistoryService {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public HistoryService(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<HistoryItem> getStudentHistory(UUID studentId) {
        return getStudentHistory(studentId, HistoryFilter.empty(), Pageable.unpaged()).getContent();
    }

    @Transactional(readOnly = true)
    public Page<HistoryItem> getStudentHistory(UUID studentId, HistoryFilter filter, Pageable pageable) {
        if (filter == null) {
            filter = HistoryFilter.empty();
        }
        if (pageable == null) {
            pageable = Pageable.unpaged();
        }

        // Mỗi sự kiện chỉ lấy registration MỚI NHẤT của sinh viên (hủy rồi đăng ký lại tạo nhiều dòng),
        // khử trùng trước khi lọc/đếm/phân trang để totalElements và LIMIT/OFFSET tính theo số sự kiện.
        StringBuilder whereSql = new StringBuilder("""
            FROM (
                SELECT DISTINCT ON (reg.event_id)
                    reg.id, reg.event_id, reg.student_id, reg.status, reg.created_at
                FROM registrations reg
                WHERE reg.student_id = ?
                ORDER BY reg.event_id, reg.created_at DESC, reg.id DESC
            ) r
            JOIN events e ON r.event_id = e.id
            LEFT JOIN LATERAL (
                -- Ưu tiên bản ghi ACCEPTED (unique theo uq_attendances_valid); nếu chưa có thì lấy bản ghi
                -- PENDING/REJECTED mới nhất để Pending không bị hiển thị như đã điểm danh.
                SELECT att.id, att.status, att.recorded_at, att.method
                FROM attendances att
                WHERE att.event_id = r.event_id AND att.student_id = r.student_id
                ORDER BY (att.status = 'ACCEPTED') DESC, att.recorded_at DESC, att.created_at DESC, att.id DESC
                LIMIT 1
            ) a ON true
            LEFT JOIN LATERAL (
                -- Minh chứng mới nhất; bỏ qua bản bị hệ thống ghi đè khi QR/GPS hợp lệ (SUPERSEDED_BY_ACCEPTED)
                SELECT ev.id, ev.attendance_id, ev.reviewed_at, ev.rejection_reason
                FROM attendance_evidences ev
                WHERE ev.event_id = r.event_id AND ev.student_id = r.student_id
                  AND (ev.rejection_reason IS NULL OR ev.rejection_reason <> 'SUPERSEDED_BY_ACCEPTED')
                ORDER BY ev.created_at DESC, ev.id DESC
                LIMIT 1
            ) ev ON true
            LEFT JOIN LATERAL (
                -- Đơn khiếu nại mới nhất (Vòng 2 nếu đã phúc khảo, ngược lại Vòng 1)
                SELECT ap.status, ap.round
                FROM appeals ap
                WHERE ap.event_id = r.event_id AND ap.student_id = r.student_id
                ORDER BY ap.round DESC, ap.created_at DESC, ap.id DESC
                LIMIT 1
            ) ap ON true
            WHERE 1 = 1
        """);

        List<Object> params = new ArrayList<>();
        params.add(studentId);

        // 1. Lọc theo năm học và học kỳ
        DateRange dateRange = resolveDateRange(filter.academicYear(), filter.semester());
        if (dateRange != null) {
            whereSql.append(" AND e.start_at >= ? AND e.start_at <= ?");
            params.add(Timestamp.from(dateRange.from()));
            params.add(Timestamp.from(dateRange.to()));
        }

        // 2. Lọc theo trạng thái điểm danh
        if (filter.attendanceStatus() != null && !filter.attendanceStatus().isBlank()) {
            String status = filter.attendanceStatus().trim().toUpperCase();
            // Giá trị lọc khớp đúng attendanceStatus hiển thị trên item
            switch (status) {
                case "ACCEPTED", "PENDING", "REJECTED" -> {
                    whereSql.append(" AND a.status = ?");
                    params.add(status);
                }
                case "NOT_CHECKED_IN" -> whereSql.append(" AND a.id IS NULL");
                default -> {
                    // Giá trị không hỗ trợ: giữ hành vi cũ là bỏ qua bộ lọc
                }
            }
        }

        // 3. Lọc sự kiện sắp diễn ra / đã qua
        if (filter.upcoming() != null) {
            Instant now = Instant.now(clock);
            if (filter.upcoming()) {
                whereSql.append(" AND e.start_at > ?");
            } else {
                whereSql.append(" AND e.start_at <= ?");
            }
            params.add(Timestamp.from(now));
        }

        // 4. Lọc theo loại hoạt động
        if (filter.activityType() != null && !filter.activityType().isBlank()) {
            whereSql.append(" AND LOWER(e.activity_type) = LOWER(?)");
            params.add(filter.activityType().trim());
        }

        // Đếm tổng số bản ghi (cho phân trang)
        String countSql = "SELECT COUNT(*) " + whereSql;
        Long total = jdbcTemplate.queryForObject(countSql, Long.class, params.toArray());
        long totalElements = total != null ? total : 0L;

        // Truy vấn dữ liệu với thứ tự sắp xếp và giới hạn phân trang
        StringBuilder dataSql = new StringBuilder("""
            SELECT 
                e.id AS event_id,
                e.title AS title,
                e.start_at AS start_at,
                e.location AS location,
                r.status AS registration_status,
                r.created_at AS registered_at,
                COALESCE(a.status, 'NOT_CHECKED_IN') AS attendance_status,
                a.recorded_at AS attendance_at,
                -- Bản ghi điểm danh của minh chứng đang hiển thị (dùng khi khiếu nại EVIDENCE_REJECTED);
                -- không có minh chứng thì là bản ghi điểm danh đang hiển thị.
                COALESCE(ev.attendance_id, a.id) AS attendance_id,
                COALESCE(a.method, e.attendance_method) AS method,
                e.activity_type AS activity_type,
                e.activity_points AS activity_points,
                CASE
                    WHEN ev.id IS NULL THEN NULL
                    WHEN ev.reviewed_at IS NULL THEN 'PENDING'
                    WHEN ev.rejection_reason IS NOT NULL THEN 'REJECTED'
                    ELSE 'ACCEPTED'
                END AS evidence_status,
                ev.id AS evidence_id,
                CASE WHEN ev.reviewed_at IS NOT NULL THEN ev.rejection_reason END AS evidence_rejection_reason,
                ap.status AS appeal_status,
                ap.round AS appeal_round
        """);
        dataSql.append(whereSql);
        dataSql.append(buildOrderBy(pageable.getSort()));

        List<Object> dataParams = new ArrayList<>(params);
        if (pageable.isPaged()) {
            dataSql.append(" LIMIT ? OFFSET ?");
            dataParams.add(pageable.getPageSize());
            dataParams.add(pageable.getOffset());
        }

        List<HistoryItem> items = jdbcTemplate.query(dataSql.toString(), (rs, rowNum) -> {
            Timestamp startAtTs = rs.getTimestamp("start_at");
            Timestamp registeredAtTs = rs.getTimestamp("registered_at");
            Timestamp attendanceAtTs = rs.getTimestamp("attendance_at");

            return new HistoryItem(
                    rs.getObject("event_id", UUID.class),
                    rs.getString("title"),
                    startAtTs != null ? startAtTs.toInstant() : null,
                    rs.getString("location"),
                    rs.getString("registration_status"),
                    registeredAtTs != null ? registeredAtTs.toInstant() : null,
                    rs.getString("attendance_status"),
                    rs.getObject("attendance_id", UUID.class),
                    attendanceAtTs != null ? attendanceAtTs.toInstant() : null,
                    rs.getString("method"),
                    rs.getString("activity_type"),
                    rs.getInt("activity_points"),
                    rs.getString("evidence_status"),
                    rs.getObject("evidence_id", UUID.class),
                    rs.getString("evidence_rejection_reason"),
                    rs.getString("appeal_status"),
                    rs.getObject("appeal_round", Integer.class)
            );
        }, dataParams.toArray());

        return new PageImpl<>(items, pageable, totalElements);
    }

    /** Biên năm học/học kỳ tính theo giờ Việt Nam (GMT+7), không theo UTC (QE-58). */
    static final ZoneId ACADEMIC_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    static final int MIN_ACADEMIC_YEAR = 1900;
    static final int MAX_ACADEMIC_YEAR = 2200;

    DateRange resolveDateRange(String academicYear, Integer semester) {
        if (academicYear == null || academicYear.isBlank()) {
            return null;
        }
        String trimmed = academicYear.trim();
        int startYear;
        int endYear;
        if (trimmed.contains("-")) {
            String[] parts = trimmed.split("-", -1);
            if (parts.length != 2) {
                return null;
            }
            try {
                startYear = Integer.parseInt(parts[0].trim());
                endYear = Integer.parseInt(parts[1].trim());
            } catch (NumberFormatException e) {
                return null;
            }
        } else {
            try {
                startYear = Integer.parseInt(trimmed);
                endYear = startYear + 1;
            } catch (NumberFormatException e) {
                return null;
            }
        }

        if (startYear < MIN_ACADEMIC_YEAR || startYear > MAX_ACADEMIC_YEAR
                || endYear < MIN_ACADEMIC_YEAR || endYear > MAX_ACADEMIC_YEAR
                || endYear < startYear) {
            return null;
        }

        try {
            if (semester != null) {
                if (semester == 1) {
                    // Học kỳ 1: từ 01/09/startYear đến 31/01/endYear
                    Instant from = LocalDate.of(startYear, 9, 1).atStartOfDay(ACADEMIC_ZONE).toInstant();
                    Instant to = LocalDate.of(endYear, 1, 31).atTime(23, 59, 59, 999_999_999).atZone(ACADEMIC_ZONE).toInstant();
                    return new DateRange(from, to);
                } else if (semester == 2) {
                    // Học kỳ 2: từ 01/02/endYear đến 30/06/endYear
                    Instant from = LocalDate.of(endYear, 2, 1).atStartOfDay(ACADEMIC_ZONE).toInstant();
                    Instant to = LocalDate.of(endYear, 6, 30).atTime(23, 59, 59, 999_999_999).atZone(ACADEMIC_ZONE).toInstant();
                    return new DateRange(from, to);
                } else if (semester == 3) {
                    // Học kỳ 3 (Hè): từ 01/07/endYear đến 31/08/endYear
                    Instant from = LocalDate.of(endYear, 7, 1).atStartOfDay(ACADEMIC_ZONE).toInstant();
                    Instant to = LocalDate.of(endYear, 8, 31).atTime(23, 59, 59, 999_999_999).atZone(ACADEMIC_ZONE).toInstant();
                    return new DateRange(from, to);
                }
            }
            // Toàn bộ năm học: từ 01/09/startYear đến 31/08/endYear
            Instant from = LocalDate.of(startYear, 9, 1).atStartOfDay(ACADEMIC_ZONE).toInstant();
            Instant to = LocalDate.of(endYear, 8, 31).atTime(23, 59, 59, 999_999_999).atZone(ACADEMIC_ZONE).toInstant();
            return new DateRange(from, to);
        } catch (DateTimeException e) {
            return null;
        }
    }

    private String buildOrderBy(Sort sort) {
        if (sort == null || sort.isUnsorted()) {
            return " ORDER BY e.start_at DESC, r.created_at DESC, e.id ASC";
        }
        List<String> orders = new ArrayList<>();
        for (Sort.Order order : sort) {
            String property = order.getProperty();
            String column = switch (property) {
                case "startAt" -> "e.start_at";
                case "title" -> "e.title";
                case "registeredAt" -> "r.created_at";
                case "attendanceAt" -> "a.recorded_at";
                case "activityPoints" -> "e.activity_points";
                default -> null;
            };
            if (column != null) {
                orders.add(column + " " + (order.isAscending() ? "ASC" : "DESC"));
            }
        }
        if (orders.isEmpty()) {
            return " ORDER BY e.start_at DESC, r.created_at DESC, e.id ASC";
        }
        // Tie-breaker e.id để thứ tự ổn định giữa các trang khi giá trị sort trùng nhau
        return " ORDER BY " + String.join(", ", orders) + ", e.id ASC";
    }

    record DateRange(Instant from, Instant to) {
    }
}
