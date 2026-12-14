package vn.edu.qnu.events.audit;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Một dòng nhật ký kiểm toán trả cho SYSTEM_ADMIN (QE-23 / QE-207, sprint2-contract §7 {@code AuditLogDto}).
 *
 * @param actorId       {@code null} khi hành động do hệ thống thực hiện (job, outbox)
 * @param actorLoginId  tên đăng nhập của người thực hiện; {@code null} khi không có actor
 * @param actorFullName họ tên người thực hiện; {@code null} khi không có actor
 * @param details       nội dung {@code audit_logs.details}; khóa nhạy cảm bị che (A-AUD-04)
 */
public record AuditLogItem(
        UUID id,
        Instant occurredAt,
        UUID actorId,
        String actorLoginId,
        String actorFullName,
        String actorRole,
        String action,
        String targetType,
        String targetId,
        String outcome,
        String reasonCode,
        Map<String, Object> details,
        String requestId
) {
}
