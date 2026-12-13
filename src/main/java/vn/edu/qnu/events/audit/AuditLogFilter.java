package vn.edu.qnu.events.audit;

import java.time.Instant;
import java.util.UUID;

/**
 * Bộ lọc tra cứu nhật ký kiểm toán. Mọi trường đều tùy chọn và kết hợp theo AND.
 *
 * @param action       khớp chính xác, không phân biệt hoa thường
 * @param actorLoginId khớp chính xác tên đăng nhập, không phân biệt hoa thường
 * @param from         mốc bắt đầu, tính cả mốc ({@code occurred_at >= from})
 * @param to           mốc kết thúc, không tính mốc ({@code occurred_at < to})
 */
public record AuditLogFilter(
        String action,
        UUID actorId,
        String actorLoginId,
        String actorRole,
        String targetType,
        String targetId,
        String outcome,
        String requestId,
        Instant from,
        Instant to
) {
}
