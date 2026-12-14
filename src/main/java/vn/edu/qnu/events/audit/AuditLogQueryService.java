package vn.edu.qnu.events.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Tra cứu {@code audit_logs} cho SYSTEM_ADMIN (QE-23 / QE-207). Chỉ đọc: bảng có trigger chặn UPDATE/DELETE và
 * module không có API ghi, sửa hay xóa nhật ký.
 */
@Service
public class AuditLogQueryService {

    private static final Logger log = LoggerFactory.getLogger(AuditLogQueryService.class);

    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 100;
    static final String ACTION_AUDIT_LOG_SEARCHED = "AUDIT_LOG_SEARCHED";
    static final String TARGET_TYPE_AUDIT_LOG = "AUDIT_LOG";
    static final String REDACTED = "[REDACTED]";

    private static final Set<String> OUTCOMES = Set.of("SUCCESS", "REJECTED", "DENIED");

    /**
     * Khóa trong {@code details} bị che giá trị (A-AUD-04), so khớp sau khi bỏ {@code _}/{@code -} và viết thường.
     * Không che {@code tokenHash} (dấu vân tay QR, không đảo ngược được, cần cho truy vết).
     */
    private static final Set<String> SENSITIVE_DETAIL_KEYS = Set.of(
            "password", "passwordhash", "secret", "rawtoken", "accesstoken", "refreshtoken", "refreshtokenhash",
            "googlesub", "personalemail", "idcard", "citizenid", "birthdate", "dateofbirth", "phone",
            "phonenumber", "storagekey", "storagepath", "responsebody", "latitude", "longitude", "lat", "lng");

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private static final String FROM_CLAUSE = """
             FROM audit_logs al
             LEFT JOIN app_user au ON au.id = al.actor_id
            """;

    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    /** {@code objectMapper}: bean Jackson 3 do Spring Boot cấu hình, dùng chung với tầng HTTP. */
    public AuditLogQueryService(JdbcTemplate jdbcTemplate, AuditService auditService, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /**
     * Tìm nhật ký theo bộ lọc, mới nhất trước ({@code occurred_at DESC, id DESC}); bỏ qua tham số {@code sort}
     * của client. Mỗi lần tra cứu ghi một dòng {@code AUDIT_LOG_SEARCHED} (A-AUD-03); ghi lỗi thì vẫn trả kết quả
     * và ghi log, theo quy tắc ghi audit ngoài giao dịch chính (A-QE42-04).
     */
    public Page<AuditLogItem> search(AuditLogFilter filter, Pageable pageable, String requestId) {
        CurrentUser admin = CurrentUserProvider.require();
        if (!admin.hasRole("SYSTEM_ADMIN")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        AuditLogFilter normalized = normalize(filter);
        Pageable page = clamp(pageable);

        Page<AuditLogItem> result = query(normalized, page);

        try {
            auditService.record(admin.userId(), "SYSTEM_ADMIN", ACTION_AUDIT_LOG_SEARCHED, TARGET_TYPE_AUDIT_LOG,
                    null, "SUCCESS", null, searchDetails(normalized, page, result.getTotalElements()), requestId);
        } catch (RuntimeException ex) {
            // Không ghi bộ lọc vào log (có thể chứa login/requestId); chỉ đủ để tra theo requestId.
            log.error("Không thể ghi audit {} [actorId={}, requestId={}]: {}",
                    ACTION_AUDIT_LOG_SEARCHED, admin.userId(), requestId, ex.getClass().getSimpleName());
        }
        return result;
    }

    /** Danh sách {@code action} đã từng ghi, phục vụ bộ lọc trên giao diện. */
    @Transactional(readOnly = true)
    public List<String> listActions() {
        CurrentUser admin = CurrentUserProvider.require();
        if (!admin.hasRole("SYSTEM_ADMIN")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return jdbcTemplate.queryForList("SELECT DISTINCT action FROM audit_logs ORDER BY action", String.class);
    }

    private Page<AuditLogItem> query(AuditLogFilter filter, Pageable page) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> params = new ArrayList<>();
        if (filter.action() != null) {
            where.append(" AND al.action = ?");
            params.add(filter.action());
        }
        if (filter.actorId() != null) {
            where.append(" AND al.actor_id = ?");
            params.add(filter.actorId());
        }
        if (filter.actorLoginId() != null) {
            where.append(" AND LOWER(au.login_id) = LOWER(?)");
            params.add(filter.actorLoginId());
        }
        if (filter.actorRole() != null) {
            where.append(" AND al.actor_role = ?");
            params.add(filter.actorRole());
        }
        if (filter.targetType() != null) {
            where.append(" AND al.target_type = ?");
            params.add(filter.targetType());
        }
        if (filter.targetId() != null) {
            where.append(" AND al.target_id = ?");
            params.add(filter.targetId());
        }
        if (filter.outcome() != null) {
            where.append(" AND al.outcome = ?");
            params.add(filter.outcome());
        }
        if (filter.requestId() != null) {
            where.append(" AND al.request_id = ?");
            params.add(filter.requestId());
        }
        if (filter.from() != null) {
            where.append(" AND al.occurred_at >= ?");
            params.add(Timestamp.from(filter.from()));
        }
        if (filter.to() != null) {
            where.append(" AND al.occurred_at < ?");
            params.add(Timestamp.from(filter.to()));
        }

        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*)" + FROM_CLAUSE + where, Long.class, params.toArray());
        long totalElements = total != null ? total : 0L;
        if (totalElements == 0) {
            return new PageImpl<>(List.of(), page, 0);
        }

        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(page.getPageSize());
        dataParams.add(page.getOffset());
        List<AuditLogItem> items = jdbcTemplate.query("""
                SELECT al.id, al.occurred_at, al.actor_id, au.login_id, au.full_name, al.actor_role, al.action,
                       al.target_type, al.target_id, al.outcome, al.reason_code, al.details::text AS details,
                       al.request_id
                """ + FROM_CLAUSE + where + " ORDER BY al.occurred_at DESC, al.id DESC LIMIT ? OFFSET ?",
                (rs, rowNum) -> map(rs), dataParams.toArray());
        return new PageImpl<>(items, page, totalElements);
    }

    private AuditLogItem map(ResultSet rs) throws SQLException {
        Timestamp occurredAt = rs.getTimestamp("occurred_at");
        return new AuditLogItem(
                rs.getObject("id", UUID.class),
                occurredAt != null ? occurredAt.toInstant() : null,
                rs.getObject("actor_id", UUID.class),
                rs.getString("login_id"),
                rs.getString("full_name"),
                rs.getString("actor_role"),
                rs.getString("action"),
                rs.getString("target_type"),
                rs.getString("target_id"),
                rs.getString("outcome"),
                rs.getString("reason_code"),
                redact(parseDetails(rs.getString("details"))),
                rs.getString("request_id"));
    }

    private Map<String, Object> parseDetails(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (JacksonException ex) {
            // details luôn là jsonb object theo schema; phòng dữ liệu lạ thì trả rỗng thay vì 500.
            return Collections.emptyMap();
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> redact(Map<String, Object> details) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : details.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key != null && SENSITIVE_DETAIL_KEYS.contains(normalizeKey(key))) {
                result.put(key, REDACTED);
            } else if (value instanceof Map<?, ?> nested) {
                result.put(key, redact((Map<String, Object>) nested));
            } else if (value instanceof List<?> list) {
                result.put(key, redactList(list));
            } else {
                result.put(key, value);
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> redactList(List<?> list) {
        List<Object> result = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof Map<?, ?> nested) {
                result.add(redact((Map<String, Object>) nested));
            } else if (item instanceof List<?> inner) {
                result.add(redactList(inner));
            } else {
                result.add(item);
            }
        }
        return result;
    }

    private static String normalizeKey(String key) {
        return key.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
    }

    private static AuditLogFilter normalize(AuditLogFilter filter) {
        if (filter == null) {
            filter = new AuditLogFilter(null, null, null, null, null, null, null, null, null, null);
        }
        String outcome = upper(filter.outcome());
        if (outcome != null && !OUTCOMES.contains(outcome)) {
            throw validation("outcome", "outcome phải là SUCCESS, REJECTED hoặc DENIED.");
        }
        if (filter.from() != null && filter.to() != null && !filter.from().isBefore(filter.to())) {
            throw validation("from", "from phải trước to.");
        }
        return new AuditLogFilter(
                upper(filter.action()),
                filter.actorId(),
                trim(filter.actorLoginId()),
                upper(filter.actorRole()),
                upper(filter.targetType()),
                trim(filter.targetId()),
                outcome,
                trim(filter.requestId()),
                filter.from(),
                filter.to());
    }

    private static Pageable clamp(Pageable pageable) {
        if (pageable == null || pageable.isUnpaged()) {
            return PageRequest.of(0, DEFAULT_PAGE_SIZE);
        }
        int size = Math.min(Math.max(pageable.getPageSize(), 1), MAX_PAGE_SIZE);
        return PageRequest.of(pageable.getPageNumber(), size);
    }

    private static Map<String, Object> searchDetails(AuditLogFilter filter, Pageable page, long totalElements) {
        Map<String, Object> filters = new LinkedHashMap<>();
        putIfPresent(filters, "action", filter.action());
        putIfPresent(filters, "actorId", filter.actorId() != null ? filter.actorId().toString() : null);
        putIfPresent(filters, "actorLoginId", filter.actorLoginId());
        putIfPresent(filters, "actorRole", filter.actorRole());
        putIfPresent(filters, "targetType", filter.targetType());
        putIfPresent(filters, "targetId", filter.targetId());
        putIfPresent(filters, "outcome", filter.outcome());
        putIfPresent(filters, "requestId", filter.requestId());
        putIfPresent(filters, "from", filter.from() != null ? filter.from().toString() : null);
        putIfPresent(filters, "to", filter.to() != null ? filter.to().toString() : null);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("filters", filters);
        details.put("page", page.getPageNumber());
        details.put("size", page.getPageSize());
        details.put("totalElements", totalElements);
        return details;
    }

    private static void putIfPresent(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    private static String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String upper(String value) {
        String trimmed = trim(value);
        return trimmed != null ? trimmed.toUpperCase(Locale.ROOT) : null;
    }

    private static ApiException validation(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, Map.of("fields", Map.of(field, message)));
    }
}
