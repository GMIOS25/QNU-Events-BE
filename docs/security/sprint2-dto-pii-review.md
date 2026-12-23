# Rà soát DTO, header bảo mật & PII — Sprint 2 (QE-164)

> Story: QE-49 (NFR-SEC). Rà trên `origin/develop` sau khi merge BE #81, #84, #85; cập nhật sau BE #82 (QE-40), #91 (QE-104), #94 (QE-102).
> Phạm vi: mọi endpoint REST đã merge, bao gồm xuất báo cáo điểm danh QE-63 (`GET /api/v1/events/{id}/export`).

## 1. Tiêu chí

Theo AC của QE-49:

- Không response hay export nào chứa `password_hash`, `refresh_token_hash`, `google_sub`, `personal_email`, đường dẫn lưu trữ minh chứng (`storage_key`), `response_body` thô của idempotency, hay tọa độ GPS của sinh viên.
- Mọi endpoint mới của Sprint 2 có header bảo mật chuẩn.

Ngoài danh sách trên, PII cá nhân từ import (CCCD, ngày sinh, giới tính) cũng được coi là nhạy cảm.

## 2. Kiểm tra tự động

| Test | Nội dung |
|---|---|
| `security/SensitiveDataExposureTest` (unit) | Quét kiểu trả về của mọi `@RestController`/`@RestControllerAdvice`, bóc `ResponseEntity`/`Page`/`List`/`Set` và đệ quy vào record lồng nhau. 4 endpoint điểm danh trả `String` (body JSON lưu sẵn để replay idempotency) nên test khai báo tường minh 4 kiểu được tuần tự hóa vào body đó. Fail nếu có trường thuộc danh sách cấm (§1, so khớp không phân biệt hoa thường và `_`), nếu trả thẳng `@Entity`, hoặc nếu xuất hiện trường `Map` tự do chưa rà (§4). Controller/DTO mới được kiểm tự động. |
| `security/SecurityHeadersIT` | Header chuẩn trên 200/400/401/403/404: `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Cache-Control: no-store…`, `Pragma: no-cache`. HSTS chỉ gửi trên HTTPS. Body lỗi không có tên lớp, stack trace hay thông báo SQL. |
| `evidence/EvidenceFileIT` (QE-161) | File minh chứng: `Cache-Control: private, no-store`, `nosniff`, không lộ đường dẫn lưu trữ trong header/body. |
| `auth/AuthIT` | Cookie refresh có `HttpOnly`. Code (`AuthCookieHelper`) đặt thêm `SameSite=Lax` và `Secure` theo `app.security.cookie-secure` (mặc định `true`, profile dev `false`); hai thuộc tính này chưa có assertion. |

Đã thử thêm tạm `personalEmail` vào `ClassResponse`: `SensitiveDataExposureTest` fail với `ClassResponse.personalEmail`. Đã hoàn tác.

## 3. Bảng endpoint

Cột "Trường cần lưu ý" chỉ liệt kê trường có thể gây thắc mắc; mọi trường khác là dữ liệu nghiệp vụ không nhạy cảm.

| Endpoint | Vai trò | DTO trả về | Trường cần lưu ý | Kết luận |
|---|---|---|---|---|
| `POST /auth/login`, `/auth/google`, `/auth/refresh` | Công khai | `LoginResponse` | `accessToken` (thiết kế); refresh token chỉ nằm trong cookie HttpOnly; không lộ `google_sub` hay `email` trong `UserInfo` | Đạt |
| `GET /auth/me` | Đã đăng nhập | `UserInfo` | `loginId`, `studentCode`, `classId` của chính mình | Đạt |
| `GET /me/notifications`, `PATCH …/read`, `…/read-all` | Đã đăng nhập | `NotificationPageResponse`, `NotificationResponse` | `payload` là Map tự do (§4.2) | Đạt, có khuyến nghị |
| `GET /activity-categories` | Đã đăng nhập | `ActivityCategoryItem` | – | Đạt |
| `GET /events`, `/events/{id}` | SV, Owner (`QE-214`: BCS thuần, CVHT nhận `403`) | `EventSummary`, `EventDetail` | `gpsLat/gpsLng` là **tâm sự kiện** (SV cần để điểm danh GPS), không phải vị trí SV; `ownerId` là UUID nội bộ | Đạt |
| `POST/PUT /events`, `preview`, `publish`, `state`, `cancel` | Owner | `EventDetail`, `PreviewResponse` | Như trên | Đạt |
| `DELETE /events/{id}` (QE-102, chỉ bản nháp) | Owner | Không có body | – | Đạt |
| `GET /events/{id}/qr` | Owner | `EventQrResponse` | `token` QR (thiết kế, chỉ Owner); không có log in token | Đạt |
| `GET /classes` | Owner, Admin | `ClassResponse` | – | Đạt |
| `GET/POST/DELETE /admin/class-assignments…` | Admin | `ClassAssignmentResponse` | `userId`, `classId` (UUID nội bộ) | Đạt |
| `GET /admin/users`, `/admin/users/{id}`, `POST …/grant-role`, `…/revoke-role`, `…/lock`, `…/unlock` (QE-35) | Admin | `AdminUserPage`, `AdminUserDto`, `AdminUserChangeResponse` | Có `email` định danh của tài khoản (`app_user.email`) để tìm theo email (`A-QE35-03`); không có `password_hash`, `google_sub` hay thư cá nhân. `audit_logs.details` chỉ chứa lý do, vai trò, đơn vị và trạng thái trước/sau | Đạt |
| `POST /auth/change-password`, `/auth/forgot-password`, `/auth/reset-password`, `/auth/activate`, `POST /admin/users/{id}/activation-link`, `…/reset-link` (QE-73) | Đã đăng nhập / Công khai / Admin | `204`, `202 { message }`, `AdminCredentialLinkResponse` | `link` của admin chứa token dùng một lần (30 phút với đặt lại mật khẩu, 72 giờ với kích hoạt), chỉ trả một lần cho `SYSTEM_ADMIN` và nằm trong thư gửi chủ tài khoản. `credential_tokens` chỉ lưu hash SHA-256; token và mật khẩu không vào log, audit (`details` chỉ có `purpose`, `expiresAt`, `reason`, `firstPassword`) hay outbox | Đạt |
| `GET /admin/departments` (QE-73) | Admin | `AdminDepartmentDto[]` | Danh mục khoa/đơn vị (`id`, `code`, `name`, `parentId`, `isAcademicFaculty`), không có dữ liệu cá nhân | Đạt |
| `POST /admin/imports/students` | Admin | `ImportReport` | `ImportRowError.rejectedValue`/`message` và `ImportRowWarning.value` chứa **giá trị gốc** của ô lỗi, gồm email cá nhân và số CMND/CCCD (§4.1) | Đạt có điều kiện |
| `GET /admin/imports/students/template` | Admin | File mẫu (`byte[]`) | Không chứa dữ liệu thật | Đạt |
| `POST /admin/imports/{departments,specializations,intake-programs,classes}` (QE-104) | Admin | `ImportReport` | `rejectedValue`/`message` chỉ chứa dữ liệu danh mục (mã/tên khoa, ngành, CTĐT, lớp), không có PII cá nhân | Đạt |
| `GET /admin/imports/{departments,specializations,intake-programs,classes}/template` (QE-104) | Admin | File mẫu (`byte[]`) | Không chứa dữ liệu thật | Đạt |
| `GET /admin/audit-logs`, `/admin/audit-logs/actions` (QE-207) | Admin | `AuditLogItem`, `string[]` | `details` là Map tự do: khóa nhạy cảm bị che `[REDACTED]` (A-AUD-04); có MSSV/họ tên người thực hiện, mỗi lần tra cứu ghi `AUDIT_LOG_SEARCHED` (A-AUD-03) | Đạt |
| `POST /events/{id}/registrations`, `GET …/me` | SV | `RegistrationResponse`, `MyRegistrationResponse` | – | Đạt |
| `DELETE /events/{id}/registrations/me` (QE-40) | SV | `CancelRegistrationResponse` (`id`, `status`) | Chỉ đăng ký của chính mình | Đạt |
| `POST /events/{id}/attendance/qr`, `gps`, `evidence`, `proxy` | SV | JSON tự tuần tự hóa từ `CheckInResponse`, `GpsCheckInResponse`, `EvidenceCheckInResponse`, `ProxyEvidenceCheckInResponse` | GPS chỉ trả `distanceMeters`/`allowedRadiusMeters`, không trả lại tọa độ SV gửi lên | Đạt |
| `GET /events/{id}/attendance/me` | SV | `MyAttendanceResponse` | `evidenceId` của chính mình | Đạt |
| `GET /me/history` | SV | `HistoryItem` | Dữ liệu của chính mình | Đạt |
| `GET /review/evidences`, `approve`, `reject` | BCS | `EvidenceReviewItem` | MSSV, họ tên SV trong lớp BCS phụ trách; `studentId`, `submittedById`, `reviewedById` là UUID nội bộ; **không** có `storageKey` | Đạt |
| `GET /review/evidences/{id}/file` | SV, BCS, CVHT, Owner (kiểm phạm vi từng yêu cầu, A-EVD-01..04) | Ảnh (`byte[]`) | Tên file `evidence-<id>.<ext>`, không lộ đường dẫn | Đạt |
| `POST /events/{id}/appeals`, `/appeals/{id}/escalate`, `GET /me/appeals` | SV | `AppealDto` | Khối `student`, `evidenceId`, `parent*` chỉ trả cho người xử lý | Đạt |
| `GET/POST /advisor/appeals…`, `/owner/appeals…` | CVHT, Owner (theo phạm vi lớp/sự kiện) | `AppealDto` | `student.studentCode`, `student.fullName` | Đạt |
| `GET /events/{id}/export` (`QE-63`) | Owner (sự kiện mình), Admin | File CSV (UTF-8 BOM) / XLSX (`byte[]`) | 15 cột đã duyệt (`MSSV`, họ tên, lớp, khoa, trạng thái, thời gian GMT+7, điểm); chống Formula Injection; không `personal_email`/CCCD/GPS/URL ảnh Evidence; tên file theo UUID (`event-{id}-attendance.{csv\|xlsx}`), `Cache-Control: no-store, private`, `nosniff` | Đạt |
| `GET /admin/exports/events`, `/exports/departments` (`QE-63`) | Admin (`/admin/exports/events`), Owner & Admin (`/exports/departments`) | `ExportableEventItem`, `ExportDepartmentOption` | Chỉ trả metadata sự kiện/khoa công khai nội bộ, không chứa PII, email hay tọa độ GPS | Đạt |
| Mọi lỗi | – | `ApiError` | `details` là Map tự do (§4.2); lỗi 500 và lỗi ràng buộc DB chỉ trả thông báo chung | Đạt |

## 4. Phát hiện và khuyến nghị

Không có phát hiện nào làm lộ trường cấm ở §1 qua response. Các mục dưới đây là khuyến nghị gửi chủ phạm vi (R8); QE-164 không sửa code của module khác.

### 4.1. Báo cáo import trả lại giá trị gốc của ô lỗi — A2 (`importer/`)

- `StudentRowValidator` đưa nguyên giá trị sai vào `rejectedValue` và `message`, ví dụ `"Số CMND/CCCD '…' phải gồm đúng 9 hoặc 12 chữ số."` và `"Địa chỉ email '…' không đúng định dạng chuẩn."`.
- Hiện chỉ trả cho Admin, người vừa tải chính file đó lên, và báo cáo không được lưu vào DB, nên rủi ro thấp.
- Riêng log: `StudentImportService` ghi `mostSpecificMessage` khi commit theo lô bị xung đột ràng buộc. Thông báo này có thể chứa giá trị gây trùng (xem §4.3).
- **Khuyến nghị:** che giá trị với các cột `IDCard`, `PersonalEmail`, `BirthDate` (ví dụ `0791****1234`, `ng***@gmail.com`) trước khi báo cáo được lưu, xuất file hoặc gửi qua thông báo.

### 4.2. Trường Map tự do trong response — A0 (`notification/`, `common/`) — ✅ ĐÃ XỬ LÝ (`QE-49`)

- `NotificationResponse.payload` lấy toàn bộ khóa của payload outbox trừ `userId`, `userIds`, `title`, `body`. Các payload hiện có (`APPEAL_DECIDED`, `EVENT_CANCELLED`) chỉ gồm id, vòng, quyết định, tên và lý do hủy sự kiện, nên đạt.
- **Đã triển khai (`NotificationOutboxHandler`):** áp dụng whitelist khóa theo từng `eventType` (`ALLOWED_METADATA_KEYS`: `EVENT_CANCELLED` -> `eventId`, `eventTitle`, `reason`; `APPEAL_DECIDED` -> `appealId`, `eventId`, `round`, `decision`) thay cho cơ chế blacklist, ngăn module mới vô tình đưa PII vào payload thông báo.
- `SensitiveDataExposureTest.opaqueMapFieldsAreReviewed` buộc rà lại khi xuất hiện trường Map mới trong response.
- `AuditLogItem.details` (QE-207) đã rà và thêm vào danh sách: giá trị khóa nhạy cảm bị che khi trả về (A-AUD-04).

### 4.3. Log lỗi ràng buộc DB có thể chứa PII — A0 (`common/GlobalExceptionHandler`), A2 (`importer/StudentImportService`) — ✅ A0 ĐÃ XỬ LÝ (`QE-49`)

- `GlobalExceptionHandler.handleDataIntegrityViolation` trước đây ghi `mostSpecificCause.getMessage()`; `StudentImportService` cũng ghi thông báo này khi chuyển từ commit theo lô sang commit từng dòng. Với lỗi unique, PostgreSQL đưa giá trị vào thông báo (`Key (email)=(…) already exists`), nên log có thể chứa email hoặc mã SV.
- Response đã trả thông báo chung.
- **Đã triển khai tại A0 (`GlobalExceptionHandler.describeDataIntegrityViolation`):** chỉ ghi `sqlState`, `constraintName` và `exceptionClass`, loại bỏ hoàn toàn `detail` / chuỗi giá trị vi phạm khỏi log (phạm vi `importer/StudentImportService` giữ cho A2 xử lý theo R8).

### 4.4. Header bổ sung — A0 (`config/SecurityConfiguration`) — ✅ ĐÃ XỬ LÝ (`QE-49`)

- Đã bổ sung vào `SecurityConfiguration` và xác minh trong `SecurityHeadersIT.assertStandardHeaders`:
  - `Referrer-Policy: no-referrer`
  - `Permissions-Policy: camera=(), microphone=(), geolocation=()` (API không cần các quyền này; FE tự khai báo quyền camera/vị trí ở phía mình).
  - `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'` cho các endpoint API `/api/**` và `/actuator/**` (JSON và ảnh minh chứng không cần tải tài nguyên khác).

## 5. Còn lại

- Checklist phủ định đủ 5 vai trò (401/403/404 theo từng endpoint ở §3): QE-165, xem [`sprint2-role-negative-checklist.md`](sprint2-role-negative-checklist.md).
