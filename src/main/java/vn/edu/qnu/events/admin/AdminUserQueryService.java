package vn.edu.qnu.events.admin;

import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.qnu.events.auth.UserStatus;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Mô hình đọc danh sách tài khoản cho màn quản trị; luôn đọc đúng hai câu SQL cho danh sách và một câu cho chi tiết. */
@Service
public class AdminUserQueryService {

    private static final int MAX_PAGE_SIZE = 100;

    // Câu đếm chỉ cần bảng tài khoản: các bảng tra cứu (lớp, đơn vị, audit) nối một-một nên không làm đổi số dòng.
    private static final String FILTER_SOURCE = " FROM app_user u\n";

    private static final String LOOKUP_JOINS = """
            LEFT JOIN org_class c ON c.id = u.class_id
            LEFT JOIN org_department d ON d.id = u.unit_id
            LEFT JOIN LATERAL (
                SELECT a.action, a.occurred_at, a.actor_id
                FROM audit_logs a
                WHERE a.target_type = 'USER'
                  AND a.target_id = CAST(u.id AS varchar)
                  AND a.action IN ('GRANT_ROLE', 'REVOKE_ROLE', 'LOCK', 'UNLOCK')
                  AND a.outcome = 'SUCCESS'
                ORDER BY a.occurred_at DESC, a.id DESC
                LIMIT 1
            ) lc ON TRUE
            LEFT JOIN app_user actor ON actor.id = lc.actor_id
            """;

    private static final String ACCOUNT_COLUMNS = """
            SELECT u.id, u.login_id, u.full_name, u.student_code, u.email, u.class_id, c.name AS class_name,
                   COALESCE((SELECT string_agg(r.role, ',' ORDER BY r.role) FROM user_role r
                             WHERE r.user_id = u.id), '') AS roles,
                   u.status, u.unit_id, d.name AS unit_name, u.updated_at,
                   lc.action AS change_action, lc.occurred_at AS change_at, lc.actor_id AS change_actor_id,
                   actor.login_id AS change_actor_login_id, actor.full_name AS change_actor_full_name
            """;

    private static final RowMapper<AdminUserDto> ACCOUNT_MAPPER = (rs, rowNum) -> new AdminUserDto(
            rs.getObject("id", UUID.class),
            rs.getString("login_id"),
            rs.getString("full_name"),
            rs.getString("student_code"),
            rs.getString("email"),
            rs.getObject("class_id", UUID.class),
            rs.getString("class_name"),
            splitRoles(rs.getString("roles")),
            rs.getString("status"),
            rs.getObject("unit_id", UUID.class),
            rs.getString("unit_name"),
            toInstant(rs.getTimestamp("updated_at")),
            lastChange(rs)
    );

    private final JdbcClient jdbcClient;

    public AdminUserQueryService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Transactional(readOnly = true)
    public AdminUserPageResponse list(String keyword, AdminRole role, UserStatus status, Pageable pageable) {
        List<String> conditions = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        String searched = keyword == null ? "" : keyword.strip();
        if (!searched.isEmpty()) {
            String escaped = escapeLike(searched);
            conditions.add(" (u.student_code ILIKE :codePrefix ESCAPE '\\'"
                    + " OR u.login_id ILIKE :codePrefix ESCAPE '\\'"
                    + " OR u.full_name ILIKE :textContains ESCAPE '\\'"
                    + " OR u.email ILIKE :textContains ESCAPE '\\')");
            params.put("codePrefix", escaped + "%");
            params.put("textContains", "%" + escaped + "%");
        }
        if (role != null) {
            conditions.add(" EXISTS (SELECT 1 FROM user_role r WHERE r.user_id = u.id AND r.role = :role)");
            params.put("role", role.name());
        }
        if (status != null) {
            conditions.add(" u.status = :status");
            params.put("status", status.name());
        }
        String where = conditions.isEmpty() ? "" : " WHERE" + String.join(" AND", conditions);

        long total = jdbcClient.sql("SELECT COUNT(*)" + FILTER_SOURCE + where)
                .params(params)
                .query(Long.class)
                .single();
        int size = Math.clamp(pageable.getPageSize(), 1, MAX_PAGE_SIZE);
        List<AdminUserDto> rows = jdbcClient.sql(ACCOUNT_COLUMNS + FILTER_SOURCE + LOOKUP_JOINS + where
                        + " ORDER BY u.login_id LIMIT :limit OFFSET :offset")
                .params(params)
                .param("limit", size)
                .param("offset", (long) pageable.getPageNumber() * size)
                .query(ACCOUNT_MAPPER)
                .list();

        return new AdminUserPageResponse(rows, total, (int) ((total + size - 1) / size), size, pageable.getPageNumber());
    }

    @Transactional(readOnly = true)
    public AdminUserDto detail(UUID userId) {
        return jdbcClient.sql(ACCOUNT_COLUMNS + FILTER_SOURCE + LOOKUP_JOINS + " WHERE u.id = :userId")
                .param("userId", userId)
                .query(ACCOUNT_MAPPER)
                .optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng."));
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static List<String> splitRoles(String joined) {
        return joined == null || joined.isEmpty() ? List.of() : List.of(joined.split(","));
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static AdminUserDto.LastChange lastChange(ResultSet rs) throws SQLException {
        String action = rs.getString("change_action");
        if (action == null) {
            return null;
        }
        return new AdminUserDto.LastChange(
                action,
                toInstant(rs.getTimestamp("change_at")),
                rs.getObject("change_actor_id", UUID.class),
                rs.getString("change_actor_login_id"),
                rs.getString("change_actor_full_name")
        );
    }
}
