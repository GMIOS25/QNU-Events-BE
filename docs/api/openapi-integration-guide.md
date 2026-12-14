# Đặc tả OpenAPI Contract & Metadata Tích hợp Tương lai (`QE-84` / `QE-169`, `Subsumed QE-52`)

> **Trạng thái:** ✅ **Ban hành cùng `QE-84` (`14/12/2026`)** · **Tham chiếu:** [`OpenApiConfiguration.java`](../../src/main/java/vn/edu/qnu/events/config/OpenApiConfiguration.java), [`sprint2-contract.md`](sprint2-contract.md), [`error-codes.md`](error-codes.md), [`mvp-architecture-and-boundaries.md`](../architecture/mvp-architecture-and-boundaries.md).

---

## 1. Truy cập OpenAPI 3.x Spec & Bảo mật Documentation

| Môi trường | Cấu hình `SPRINGDOC_API_DOCS_ENABLED` | Endpoint Spec / UI | Quy tắc bảo mật |
|---|---|---|---|
| **Dev / Local** | `true` (hoặc truyền CLI `-Dspringdoc.api-docs.enabled=true`) | `/v3/api-docs`, `/v3/api-docs.yaml`, `/swagger-ui.html` | Chỉ mở khi chủ động bật ở dev/internal (`SecurityConfigurationTest.apiDocumentationIsPrivateByDefault`). |
| **Staging / Production** | **`false` (mặc định trong `application.yml`)** | Bị chặn `401`/`denyAll` ở runtime | Xuất artifact JSON từ bước build/test CI (`OpenApiSpecIT`) thay vì phơi Swagger UI ra Internet công cộng. |

- **Server URL cấu hình ngoài:** Đặt `APP_OPENAPI_SERVER_URL=https://<domain>` (`app.openapi.server-url`) để spec tự chèn server URL chính xác khi export cho đối tác.

---

## 2. Quy ước Hợp đồng Chung cho Khách hàng Tích hợp (`/api/v1`)

1. **Versioning:** Đường dẫn cố định tiền tố `/api/v1/...`. Các thay đổi không phá vỡ (*non-breaking*) bổ sung field tùy chọn mới vào response DTO; thay đổi phá vỡ sẽ mở `/api/v2/...`.
2. **Xác thực & CSRF:**
   - **Bearer JWT (`bearerAuth`):** `Authorization: Bearer <accessToken>` (HS256, `sub`, `sid`, `roles`, `classId`, `ver`, TTL mặc định `28800s`).
   - **Refresh Cookie (`refreshCookieAuth`):** Cookie `qnu_refresh` (`HttpOnly; Secure; SameSite=Lax; Path=/api/v1/auth`) + header bắt buộc `X-XSRF-TOKEN` khớp cookie `XSRF-TOKEN` khi gọi `POST /api/v1/auth/refresh`.
   - **Google OIDC (`QE-74`):** `POST /api/v1/auth/google` với `{ idToken, rememberMe }`, xác minh chữ ký RS256 Google JWKS và khớp chính xác domain `APP_GOOGLE_ALLOWED_DOMAINS=st.qnu.edu.vn,qnu.edu.vn`.
3. **Idempotency:** Các luồng nhạy cảm (`POST /registrations`, `DELETE /registrations/me`, `POST /attendance/{qr,gps,evidence,proxy}`) nhận header `Idempotency-Key` (`1..100` ký tự) và đối chiếu `payload_hash` SHA-256 (trùng key khác payload → `400 VALIDATION_FAILED`).
4. **Phân trang & Sắp xếp:** Chuẩn Spring Data `page` (0-indexed), `size` (kẹp trần tối đa `100` ở các truy vấn lớn như `audit-logs`), phản hồi `{ content, totalElements, totalPages, size, number }`.
5. **Chuẩn Thời gian:** Toàn bộ payload JSON dùng UTC ISO-8601 (`Z`); mọi quy tắc ngày/khung thời gian nghiệp vụ tính theo `Asia/Ho_Chi_Minh` (`GMT+7`).
6. **Envelope Lỗi Chuẩn (`ApiError`):**
   ```json
   {
     "code": "OAUTH_DOMAIN_NOT_ALLOWED",
     "message": "Email Google không thuộc tên miền được phép truy cập.",
     "details": {},
     "traceId": "c1f3...",
     "timestamp": "2026-12-14T05:30:00Z"
   }
   ```

---

## 3. Metadata & Điểm mở Tích hợp Tương lai (`Subsumed QE-52`)

Bảng dưới đây đóng băng các điểm mở kiến trúc đã chuẩn bị sẵn trong `V2` và codebase MVP để nối với hệ thống trường ở giai đoạn sau **mà không cần đập bỏ kiến trúc Modular Monolith**:

| Hạng mục tích hợp | Điểm neo sẵn trong MVP | Hợp đồng mở rộng đề xuất (Post-MVP) | Ràng buộc bắt buộc |
|---|---|---|---|
| **Cổng Đào tạo / Điểm rèn luyện (ĐRL)** | `me/history`, `events` (`activity_type`, `activity_points`), `audit_logs` | API/Webhook hoặc Batch Export chuẩn hóa theo `(student_code, semester_code, event_id, activity_type, activity_points, attendance_status, decided_at)` | Không xuất PII nhạy cảm (`personal_email`, `id_card`, `google_sub`, tọa độ GPS SV); có `audit_logs` cho mọi đợt đồng bộ ĐRL. |
| **QNU SSO / Google Workspace OIDC** | `NimbusGoogleIdTokenVerifier`, `GoogleDomainPolicy`, `app_user.google_sub`, `app_user.email` | Thay/bổ sung `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` hoặc OIDC `ClientRegistration` của trường khi chuyển từ GIS token sang Authorization Code + PKCE server-side | Giữ nguyên quy tắc không tự cấp quyền, không tự tạo tài khoản SV mới (`OAUTH_ACCOUNT_NOT_PROVISIONED`). |
| **Transactional Outbox → Email / Push / Webhook** | Bảng `outbox_events`, `OutboxPublisher`, `OutboxPoller` (`FOR UPDATE SKIP LOCKED`), `OutboxEventHandler` | Thêm `EmailOutboxHandler` / `WebhookOutboxHandler` triển khai `OutboxEventHandler` đăng ký các `event_type` mới (nhắc lịch, reset mật khẩu, thông báo ĐRL) | Giữ nguyên mẫu ghi Outbox trong cùng DB TX với nghiệp vụ và chạy I/O ngoài lock DB (`ARCH-A02`, `ARCH-A06`). |
| **Object Storage (MinIO / S3)** | `EvidenceStoragePort` + `LocalPrivateFsEvidenceStorage` | Thêm bean `S3EvidenceStorage implements EvidenceStoragePort` kích hoạt qua `@ConditionalOnProperty(name = "app.storage.type", havingValue = "s3")` | Tuyệt đối không cấp presigned URL công khai bỏ qua RBAC kiểm tra lớp nếu `EvidenceFileService` vẫn làm proxy kiểm phạm vi (`A-EVD-01..04`). |
