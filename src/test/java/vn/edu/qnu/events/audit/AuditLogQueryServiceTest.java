package vn.edu.qnu.events.audit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** QE-207 (góp ý review BE #102): lỗi ghi {@code AUDIT_LOG_SEARCHED} không làm hỏng kết quả tra cứu (A-QE42-04). */
class AuditLogQueryServiceTest {

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final AuditService auditService = mock(AuditService.class);
    private final AuditLogQueryService service =
            new AuditLogQueryService(jdbcTemplate, auditService, JsonMapper.builder().build());
    private final UUID adminId = UUID.randomUUID();

    @BeforeEach
    void authenticateAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                adminId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_SYSTEM_ADMIN"))));
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("AuditService ném lỗi khi ghi AUDIT_LOG_SEARCHED -> vẫn trả kết quả tra cứu, không ném lỗi ra ngoài")
    void auditFailureDoesNotBreakSearch() {
        when(auditService.record(any(), anyString(), anyString(), anyString(), isNull(), anyString(), isNull(),
                anyMap(), anyString())).thenThrow(new IllegalStateException("audit DB down"));

        assertThatCode(() -> {
            Page<AuditLogItem> page = service.search(null, PageRequest.of(0, 20), "req-qe207");
            assertThat(page.getTotalElements()).isZero();
            assertThat(page.getContent()).isEmpty();
        }).doesNotThrowAnyException();

        verify(auditService).record(eq(adminId), eq("SYSTEM_ADMIN"), eq(AuditLogQueryService.ACTION_AUDIT_LOG_SEARCHED),
                eq(AuditLogQueryService.TARGET_TYPE_AUDIT_LOG), isNull(), eq("SUCCESS"), isNull(), anyMap(),
                eq("req-qe207"));
    }

    @Test
    @DisplayName("redact che khóa nhạy cảm ở map lồng và danh sách, giữ tokenHash")
    void redactsNestedSensitiveKeys() {
        Map<String, Object> redacted = AuditLogQueryService.redact(Map.of(
                "Personal-Email", "a@b.c",
                "tokenHash", "abc",
                "nested", Map.of("refresh_token", "t", "ok", 1),
                "rows", List.of(Map.of("lng", 108.2), "plain")));

        assertThat(redacted).containsEntry("Personal-Email", AuditLogQueryService.REDACTED)
                .containsEntry("tokenHash", "abc");
        assertThat(redacted.get("nested")).isEqualTo(Map.of("refresh_token", AuditLogQueryService.REDACTED, "ok", 1));
        assertThat(redacted.get("rows")).isEqualTo(List.of(Map.of("lng", AuditLogQueryService.REDACTED), "plain"));
    }
}
