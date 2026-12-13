package vn.edu.qnu.events.audit;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.common.GlobalExceptionHandler;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Tra cứu nhật ký kiểm toán cho SYSTEM_ADMIN (UC028, QE-23 / QE-207, sprint2-contract §7). */
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
public class AuditLogController {

    private final AuditLogQueryService auditLogQueryService;

    public AuditLogController(AuditLogQueryService auditLogQueryService) {
        this.auditLogQueryService = auditLogQueryService;
    }

    @GetMapping
    public Page<AuditLogItem> search(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) UUID actorId,
            @RequestParam(required = false) String actorLoginId,
            @RequestParam(required = false) String actorRole,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) String targetId,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) String requestId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @PageableDefault(size = AuditLogQueryService.DEFAULT_PAGE_SIZE) Pageable pageable,
            HttpServletRequest request
    ) {
        AuditLogFilter filter = new AuditLogFilter(action, actorId, actorLoginId, actorRole, targetType, targetId,
                outcome, requestId, from, to);
        return auditLogQueryService.search(filter, pageable, GlobalExceptionHandler.resolveTraceId(request));
    }

    @GetMapping("/actions")
    public List<String> actions() {
        return auditLogQueryService.listActions();
    }
}
