package vn.edu.qnu.events.importer.export;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.event.EventStatus;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Read-only JDBC store for event attendance export (UC027 / QE-63).
 * Excludes all sensitive PII, GPS coordinates, and evidence storage keys/URLs.
 */
@Repository
public class EventAttendanceExportStore {

    public static final int DEFAULT_ADMIN_EVENTS_PAGE_SIZE = 20;
    public static final int MAX_ADMIN_EVENTS_PAGE_SIZE = 100;
    private static final int FETCH_SIZE = 500;

    private static final String BASE_QUERY = """
            SELECT u.student_code,
                   u.full_name,
                   c.code AS class_code,
                   c.name AS class_name,
                   COALESCE(d.name, c.faculty_name) AS department_name,
                   r.status AS registration_status,
                   r.created_at AS registered_at,
                   COALESCE(a.status, 'NOT_CHECKED_IN') AS attendance_status,
                   a.method AS attendance_method,
                   a.recorded_at AS attendance_at
            FROM (
                SELECT DISTINCT ON (reg.student_id)
                       reg.id, reg.student_id, reg.status, reg.created_at
                FROM registrations reg
                WHERE reg.event_id = ?
                ORDER BY reg.student_id, reg.created_at DESC, reg.id DESC
            ) r
            JOIN app_user u ON u.id = r.student_id
            LEFT JOIN org_class c ON c.id = u.class_id
            LEFT JOIN org_department d ON d.id = c.department_id
            LEFT JOIN (
                SELECT DISTINCT ON (att.student_id)
                       att.student_id, att.status, att.method, att.recorded_at
                FROM attendances att
                WHERE att.event_id = ?
                ORDER BY att.student_id, (att.status = 'ACCEPTED') DESC, att.recorded_at DESC, att.created_at DESC, att.id DESC
            ) a ON a.student_id = r.student_id
            WHERE 1 = 1
            """;

    public record EventExportHeader(
            UUID id,
            UUID ownerId,
            String title,
            String status,
            String activityType,
            int activityPoints
    ) {
    }

    private final JdbcTemplate jdbcTemplate;

    public EventAttendanceExportStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<EventExportHeader> findEventHeader(UUID eventId) {
        List<EventExportHeader> results = jdbcTemplate.query(
                "SELECT id, owner_id, title, status, activity_type, activity_points FROM events WHERE id = ?",
                (rs, rowNum) -> new EventExportHeader(
                        rs.getObject("id", UUID.class),
                        rs.getObject("owner_id", UUID.class),
                        rs.getString("title"),
                        rs.getString("status"),
                        rs.getString("activity_type"),
                        rs.getInt("activity_points")
                ),
                eventId
        );
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    /**
     * Streams filtered attendance rows in deterministic order within the current read-only transaction.
     */
    public long streamRows(
            UUID eventId,
            EventAttendanceExportFilter filter,
            int maxRows,
            Consumer<EventAttendanceExportRow> rowConsumer
    ) {
        StringBuilder sql = new StringBuilder(BASE_QUERY);
        List<Object> params = new ArrayList<>();
        params.add(eventId);
        params.add(eventId);

        if (filter.status() != null) {
            sql.append(" AND r.status = ?");
            params.add(filter.status().name());
        }
        if (filter.attendance() != null) {
            sql.append(" AND COALESCE(a.status, 'NOT_CHECKED_IN') = ?");
            params.add(filter.attendance().name());
        }
        if (filter.method() != null) {
            sql.append(" AND a.method = ?");
            params.add(filter.method().name());
        }
        if (filter.classId() != null) {
            sql.append(" AND u.class_id = ?");
            params.add(filter.classId());
        }
        if (filter.departmentId() != null) {
            sql.append(" AND c.department_id = ?");
            params.add(filter.departmentId());
        }
        if (filter.keyword() != null) {
            String escaped = escapeLikePattern(filter.keyword());
            sql.append(" AND (u.student_code ILIKE ? ESCAPE '\\' OR u.full_name ILIKE ? ESCAPE '\\')");
            params.add(escaped + "%");
            params.add("%" + escaped + "%");
        }

        sql.append(" ORDER BY u.student_code ASC NULLS LAST, u.full_name ASC, r.created_at ASC, r.id ASC");

        long[] count = {0L};
        jdbcTemplate.query(
                connection -> {
                    PreparedStatement ps = connection.prepareStatement(
                            sql.toString(),
                            ResultSet.TYPE_FORWARD_ONLY,
                            ResultSet.CONCUR_READ_ONLY
                    );
                    ps.setFetchSize(FETCH_SIZE);
                    for (int i = 0; i < params.size(); i++) {
                        Object value = params.get(i);
                        if (value instanceof UUID uuid) {
                            ps.setObject(i + 1, uuid);
                        } else {
                            ps.setString(i + 1, (String) value);
                        }
                    }
                    return ps;
                },
                rs -> {
                    count[0]++;
                    if (count[0] > maxRows) {
                        throw new ApiException(
                                ErrorCode.VALIDATION_FAILED,
                                "Số lượng bản ghi xuất vượt quá giới hạn cho phép (" + maxRows + " dòng). Vui lòng thu hẹp bộ lọc.",
                                Map.of("maxRows", maxRows)
                        );
                    }
                    Timestamp registeredAtTs = rs.getTimestamp("registered_at");
                    Timestamp attendanceAtTs = rs.getTimestamp("attendance_at");
                    EventAttendanceExportRow row = new EventAttendanceExportRow(
                            rs.getString("student_code"),
                            rs.getString("full_name"),
                            rs.getString("class_code"),
                            rs.getString("class_name"),
                            rs.getString("department_name"),
                            rs.getString("registration_status"),
                            registeredAtTs != null ? registeredAtTs.toInstant() : null,
                            rs.getString("attendance_status"),
                            rs.getString("attendance_method"),
                            attendanceAtTs != null ? attendanceAtTs.toInstant() : null
                    );
                    rowConsumer.accept(row);
                }
        );

        return count[0];
    }

    /**
     * Lists non-sensitive event summaries across all owners/statuses for SYSTEM_ADMIN export selection.
     */
    public Page<ExportableEventItem> findExportableEvents(String keyword, EventStatus status, Pageable pageable) {
        Pageable page = normalizeAdminEventsPage(pageable);
        StringBuilder where = new StringBuilder(" FROM events WHERE 1 = 1");
        List<Object> params = new ArrayList<>();

        if (status != null) {
            where.append(" AND status = ?");
            params.add(status.name());
        }
        if (keyword != null) {
            where.append(" AND title ILIKE ? ESCAPE '\\'");
            params.add("%" + escapeLikePattern(keyword) + "%");
        }

        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*)" + where, Long.class, params.toArray());
        long totalElements = total != null ? total : 0L;
        if (totalElements == 0L) {
            return new PageImpl<>(List.of(), page, 0L);
        }

        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(page.getPageSize());
        dataParams.add(page.getOffset());

        List<ExportableEventItem> items = jdbcTemplate.query(
                """
                SELECT id, title, status, start_at, end_at, location, activity_type,
                       activity_points, quota_total, registered_count
                """ + where + " ORDER BY start_at DESC, created_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, rowNum) -> {
                    Timestamp startAtTs = rs.getTimestamp("start_at");
                    Timestamp endAtTs = rs.getTimestamp("end_at");
                    return new ExportableEventItem(
                            rs.getObject("id", UUID.class),
                            rs.getString("title"),
                            rs.getString("status"),
                            startAtTs != null ? startAtTs.toInstant() : null,
                            endAtTs != null ? endAtTs.toInstant() : null,
                            rs.getString("location"),
                            rs.getString("activity_type"),
                            rs.getInt("activity_points"),
                            rs.getInt("quota_total"),
                            rs.getInt("registered_count")
                    );
                },
                dataParams.toArray()
        );

        return new PageImpl<>(items, page, totalElements);
    }

    /**
     * Lists non-sensitive organization departments ordered alphabetically for export filtering.
     */
    public List<ExportDepartmentOption> listDepartments() {
        return jdbcTemplate.query(
                "SELECT id, code, name FROM org_department ORDER BY name ASC, code ASC, id ASC",
                (rs, rowNum) -> new ExportDepartmentOption(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name")
                )
        );
    }

    private static Pageable normalizeAdminEventsPage(Pageable pageable) {
        if (pageable == null || pageable.isUnpaged()) {
            return PageRequest.of(0, DEFAULT_ADMIN_EVENTS_PAGE_SIZE);
        }
        int pageNumber = Math.max(0, pageable.getPageNumber());
        int pageSize = Math.clamp(pageable.getPageSize(), 1, MAX_ADMIN_EVENTS_PAGE_SIZE);
        return PageRequest.of(pageNumber, pageSize);
    }

    private static String escapeLikePattern(String raw) {
        return raw.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
