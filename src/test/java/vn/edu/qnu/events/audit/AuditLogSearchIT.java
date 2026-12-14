package vn.edu.qnu.events.audit;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-207 (UC028): {@code GET /api/v1/admin/audit-logs}.
 *
 * <p>{@code audit_logs} là append-only (trigger chặn DELETE) nên test không dọn dữ liệu; mỗi test dùng {@code action}
 * có hậu tố ngẫu nhiên để chỉ đọc lại đúng các dòng mình tạo.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AuditLogSearchIT {

    private static final String URL = "/api/v1/admin/audit-logs";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String adminToken;
    private UUID adminId;
    private UUID sv001Id;
    private UUID owner01Id;
    private String action;

    @BeforeEach
    void setUp() {
        adminToken = "Bearer " + authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
        sv001Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
        owner01Id = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        action = "QE207_TEST_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private UUID insert(Instant occurredAt, UUID actorId, String actorRole, String action, String targetType,
                        String targetId, String outcome, String reasonCode, String detailsJson, String requestId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO audit_logs (id, occurred_at, actor_id, actor_role, action, target_type, target_id,
                    outcome, reason_code, details, request_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                """, id, Timestamp.from(occurredAt), actorId, actorRole, action, targetType, targetId, outcome,
                reasonCode, detailsJson, requestId);
        return id;
    }

    @Test
    @DisplayName("1. Lọc theo action: chỉ trả dòng khớp, mới nhất trước, kèm tên đăng nhập/họ tên người thực hiện; actor hệ thống để trống")
    void filtersByActionNewestFirstWithActorInfo() throws Exception {
        Instant base = Instant.now().minus(1, ChronoUnit.HOURS);
        UUID oldest = insert(base, sv001Id, "STUDENT", action, "EVENT", "e-1", "SUCCESS", null, "{\"k\":1}", "req-1");
        UUID middle = insert(base.plusSeconds(60), owner01Id, "EVENT_OWNER", action, "EVENT", "e-2", "DENIED",
                "VERSION_CONFLICT", "{}", "req-2");
        UUID newest = insert(base.plusSeconds(120), null, "SYSTEM", action, "OUTBOX", null, "SUCCESS", null, "{}", null);
        insert(base.plusSeconds(30), sv001Id, "STUDENT", action + "_OTHER", "EVENT", "e-1", "SUCCESS", null, "{}", null);

        mockMvc.perform(get(URL).param("action", action.toLowerCase()).header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].id").value(newest.toString()))
                .andExpect(jsonPath("$.content[0].actorId").doesNotExist())
                .andExpect(jsonPath("$.content[0].actorLoginId").doesNotExist())
                .andExpect(jsonPath("$.content[0].actorRole").value("SYSTEM"))
                .andExpect(jsonPath("$.content[1].id").value(middle.toString()))
                .andExpect(jsonPath("$.content[1].actorLoginId").value("owner01"))
                .andExpect(jsonPath("$.content[1].outcome").value("DENIED"))
                .andExpect(jsonPath("$.content[1].reasonCode").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.content[2].id").value(oldest.toString()))
                .andExpect(jsonPath("$.content[2].actorId").value(sv001Id.toString()))
                .andExpect(jsonPath("$.content[2].actorLoginId").value("sv001"))
                .andExpect(jsonPath("$.content[2].actorFullName").value("Trần Sinh Viên 1"))
                .andExpect(jsonPath("$.content[2].targetType").value("EVENT"))
                .andExpect(jsonPath("$.content[2].targetId").value("e-1"))
                .andExpect(jsonPath("$.content[2].details.k").value(1))
                .andExpect(jsonPath("$.content[2].requestId").value("req-1"));
    }

    @Test
    @DisplayName("2. Các bộ lọc kết hợp AND: người thực hiện (id/login không phân biệt hoa thường), vai trò, đối tượng, kết quả, requestId, khoảng thời gian [from, to)")
    void combinesFilters() throws Exception {
        Instant base = Instant.parse("2026-01-10T00:00:00Z");
        UUID a = insert(base, sv001Id, "STUDENT", action, "APPEAL", "ap-1", "SUCCESS", null, "{}", "req-a");
        UUID b = insert(base.plus(1, ChronoUnit.DAYS), sv001Id, "STUDENT", action, "APPEAL", "ap-2", "REJECTED",
                "APPEAL_WINDOW_CLOSED", "{}", "req-b");
        UUID c = insert(base.plus(2, ChronoUnit.DAYS), owner01Id, "EVENT_OWNER", action, "EVENT", "ev-1", "SUCCESS",
                null, "{}", "req-c");

        assertIds(Map.of("actorLoginId", "SV001"), a, b);
        assertIds(Map.of("actorId", owner01Id.toString()), c);
        assertIds(Map.of("actorRole", "event_owner"), c);
        assertIds(Map.of("targetType", "appeal", "targetId", "ap-2"), b);
        assertIds(Map.of("outcome", "rejected"), b);
        assertIds(Map.of("requestId", "req-c"), c);
        // from tính cả mốc, to không tính mốc
        assertIds(Map.of("from", base.plus(1, ChronoUnit.DAYS).toString(),
                "to", base.plus(2, ChronoUnit.DAYS).toString()), b);
        assertIds(Map.of("from", base.toString()), a, b, c);
        assertIds(Map.of("actorLoginId", "sv001", "outcome", "SUCCESS"), a);
    }

    private void assertIds(Map<String, String> params, UUID... expectedNewestFirst) throws Exception {
        var request = get(URL).param("action", action).header("Authorization", adminToken);
        params.forEach(request::param);
        String body = mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(body, "$.content[*].id");
        List<String> expected = new java.util.ArrayList<>();
        for (int i = expectedNewestFirst.length - 1; i >= 0; i--) {
            expected.add(expectedNewestFirst[i].toString());
        }
        assertThat(ids).as("params %s", params).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("3. Phân trang: page/size đúng, totalElements theo bộ lọc; size vượt 100 bị giới hạn về 100; sort của client bị bỏ qua")
    void paginatesAndClampsPageSize() throws Exception {
        Instant base = Instant.now().minus(2, ChronoUnit.HOURS);
        UUID first = insert(base, sv001Id, "STUDENT", action, "EVENT", "p-1", "SUCCESS", null, "{}", null);
        UUID second = insert(base.plusSeconds(1), sv001Id, "STUDENT", action, "EVENT", "p-2", "SUCCESS", null, "{}", null);
        UUID third = insert(base.plusSeconds(2), sv001Id, "STUDENT", action, "EVENT", "p-3", "SUCCESS", null, "{}", null);

        mockMvc.perform(get(URL).param("action", action).param("size", "2").param("page", "0")
                        .param("sort", "occurredAt,asc").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].id").value(third.toString()))
                .andExpect(jsonPath("$.content[1].id").value(second.toString()))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));

        mockMvc.perform(get(URL).param("action", action).param("size", "2").param("page", "1")
                        .header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value(first.toString()));

        mockMvc.perform(get(URL).param("action", action).param("size", "500").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100));
    }

    @Test
    @DisplayName("4. details: che khóa nhạy cảm ở mọi cấp (mật khẩu, email cá nhân, CCCD, storageKey, tọa độ); giữ nguyên tokenHash và khóa thường")
    void redactsSensitiveDetailKeys() throws Exception {
        insert(Instant.now(), sv001Id, "STUDENT", action, "USER", "u-1", "SUCCESS", null, """
                {"password":"x","personal_email":"a@b.c","eventId":"e-9","tokenHash":"abc123",
                 "nested":{"storageKey":"evidence/1.jpg","latitude":13.7,"note":"ok"},
                 "rows":[{"idCard":"012345678901","row":2},"plain"]}
                """, null);

        mockMvc.perform(get(URL).param("action", action).header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].details.password").value(AuditLogQueryService.REDACTED))
                .andExpect(jsonPath("$.content[0].details.personal_email").value(AuditLogQueryService.REDACTED))
                .andExpect(jsonPath("$.content[0].details.eventId").value("e-9"))
                .andExpect(jsonPath("$.content[0].details.tokenHash").value("abc123"))
                .andExpect(jsonPath("$.content[0].details.nested.storageKey").value(AuditLogQueryService.REDACTED))
                .andExpect(jsonPath("$.content[0].details.nested.latitude").value(AuditLogQueryService.REDACTED))
                .andExpect(jsonPath("$.content[0].details.nested.note").value("ok"))
                .andExpect(jsonPath("$.content[0].details.rows[0].idCard").value(AuditLogQueryService.REDACTED))
                .andExpect(jsonPath("$.content[0].details.rows[0].row").value(2))
                .andExpect(jsonPath("$.content[0].details.rows[1]").value("plain"));

        // Che khi trả về, không sửa dữ liệu gốc (append-only)
        String stored = jdbcTemplate.queryForObject(
                "SELECT details->>'password' FROM audit_logs WHERE action = ?", String.class, action);
        assertThat(stored).isEqualTo("x");
    }

    @Test
    @DisplayName("5. Tham số sai -> 400 VALIDATION_FAILED: outcome lạ, from >= to, thời gian hoặc actorId sai định dạng")
    void invalidParametersReturn400() throws Exception {
        mockMvc.perform(get(URL).param("outcome", "FOO").header("Authorization", adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.outcome").exists());
        mockMvc.perform(get(URL).param("from", "2026-02-01T00:00:00Z").param("to", "2026-02-01T00:00:00Z")
                        .header("Authorization", adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.from").exists());
        mockMvc.perform(get(URL).param("from", "01/02/2026").header("Authorization", adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(get(URL).param("actorId", "not-a-uuid").header("Authorization", adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("6. Mỗi lần tra cứu ghi AUDIT_LOG_SEARCHED (actor admin, bộ lọc, requestId); /actions liệt kê action đã ghi theo thứ tự chữ cái")
    void searchIsAuditedAndActionsAreListed() throws Exception {
        insert(Instant.now(), sv001Id, "STUDENT", action, "EVENT", "x", "SUCCESS", null, "{}", null);
        String requestId = "qe207-" + UUID.randomUUID();

        mockMvc.perform(get(URL).param("action", action).param("outcome", "success")
                        .header("Authorization", adminToken).header("X-Request-Id", requestId))
                .andExpect(status().isOk());

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT actor_id, actor_role, target_type, outcome, details->'filters'->>'action' AS f_action,
                       details->'filters'->>'outcome' AS f_outcome, details->>'totalElements' AS total
                FROM audit_logs WHERE action = 'AUDIT_LOG_SEARCHED' AND request_id = ?
                """, requestId);
        assertThat(row.get("actor_id")).isEqualTo(adminId);
        assertThat(row.get("actor_role")).isEqualTo("SYSTEM_ADMIN");
        assertThat(row.get("target_type")).isEqualTo("AUDIT_LOG");
        assertThat(row.get("outcome")).isEqualTo("SUCCESS");
        assertThat(row.get("f_action")).isEqualTo(action);
        assertThat(row.get("f_outcome")).isEqualTo("SUCCESS");
        assertThat(row.get("total")).isEqualTo("1");

        String body = mockMvc.perform(get(URL + "/actions").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasItem(action)))
                .andExpect(jsonPath("$", hasItem("AUDIT_LOG_SEARCHED")))
                .andReturn().getResponse().getContentAsString();
        List<String> actions = JsonPath.read(body, "$");
        assertThat(actions).isSorted().doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("7. Chỉ đọc và chỉ SYSTEM_ADMIN: vai trò khác 403, khách 401, admin gọi POST/PUT/DELETE -> 403; không ghi AUDIT_LOG_SEARCHED khi bị chặn")
    void onlyAdminCanReadAndNoWriteMethods() throws Exception {
        long before = searchedCount();
        for (String login : List.of("sv001", "owner01", "cvht01")) {
            String token = "Bearer " + authService.login(new LoginRequest(login, "Demo@12345")).accessToken();
            mockMvc.perform(get(URL).header("Authorization", token)).andExpect(status().isForbidden());
            mockMvc.perform(get(URL + "/actions").header("Authorization", token)).andExpect(status().isForbidden());
        }
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());

        UUID id = insert(Instant.now(), sv001Id, "STUDENT", action, "EVENT", "x", "SUCCESS", null, "{}", null);
        mockMvc.perform(post(URL).header("Authorization", adminToken)).andExpect(status().isForbidden());
        mockMvc.perform(put(URL + "/" + id).header("Authorization", adminToken)).andExpect(status().isForbidden());
        mockMvc.perform(delete(URL + "/" + id).header("Authorization", adminToken)).andExpect(status().isForbidden());

        assertThat(searchedCount()).isEqualTo(before);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE id = ?", Long.class, id))
                .isEqualTo(1L);
    }

    private long searchedCount() {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'AUDIT_LOG_SEARCHED'", Long.class);
        return count != null ? count : 0L;
    }
}
