package vn.edu.qnu.events.admin;

import java.time.Instant;
import java.util.UUID;

/** Liên kết mới phát cho một tài khoản; `link` chỉ xuất hiện một lần trong phản hồi này và trong thư gửi chủ tài khoản. */
public record AdminCredentialLinkResponse(
        UUID userId,
        String purpose,
        String link,
        Instant expiresAt,
        String email
) {}
