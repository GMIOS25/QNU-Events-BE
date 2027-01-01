# Hợp đồng API Sprint 2–3 (Frozen Contract - v2)

> **Trạng thái:** ✅ **APPROVED (30/11/2026 — Đồng bộ `SRS v1.2`, `docs/decisions.md`, `docs/Design/v2-schema-blueprint.md` và [`error-codes.md`](error-codes.md))**
> **Mục tiêu:** Đóng băng method, đường dẫn REST, header bắt buộc, payload JSON, quy tắc phân quyền 5 vai trò và mã lỗi cho toàn bộ tính năng Sprint 2–3 để Backend và Frontend phát triển song song không lệch chuẩn.
> **Quy ước chung:** Mọi lỗi HTTP ≥ 400 tuân theo envelope `ApiError` trong [`error-codes.md`](error-codes.md) kèm `X-Request-Id` / `X-Trace-Id`. Các endpoint điểm danh tự động/nộp minh chứng bắt buộc header `Idempotency-Key`.

---

## 1. Xác thực, Phiên làm việc, Tài khoản & Phân công Lớp (`QE-30`, `QE-74`, `QE-73`, `QE-35`, `QE-103`)

| Method | Endpoint | Quyền hạn | Request | Response thành công | Mã lỗi đặc thù |
|---|---|---|---|---|---|
| `POST` | `/api/v1/auth/login` | Public | `{ loginId, password, rememberMe?: boolean }` | `200 { accessToken, expiresAt, user }` (+ Cookie `HttpOnly; Secure; SameSite=Lax` `qnu_refresh` nếu `rememberMe=true`, `mustChangePassword` nếu bật) | `401 INVALID_CREDENTIALS` *(luôn BCrypt trước kiểm tra `LOCKED`)*, `403 FORBIDDEN` *(tạm khóa 15p sau 5 lần sai hoặc khóa quản trị)* |
| `POST` | `/api/v1/auth/refresh` | Cookie + CSRF | Cookie `qnu_refresh` + Header `X-XSRF-TOKEN` | `200 { accessToken, expiresAt, user }` *(xoay Refresh Token mới)* | `401 SESSION_EXPIRED`, `401 SESSION_REVOKED`, `403 FORBIDDEN` |
| `POST` | `/api/v1/auth/logout-all` | Authenticated | — | `204 No Content` *(tăng `auth_version`, thu hồi toàn bộ `refresh_tokens` của user và xóa cookie `qnu_refresh` / `XSRF-TOKEN`)* | `401 UNAUTHENTICATED` |
| `POST` | `/api/v1/auth/google` | Public | `{ idToken, rememberMe?: boolean }` | `200 { accessToken, expiresAt, user }` *(cấp Cookie `qnu_refresh` + `XSRF-TOKEN` nếu `rememberMe=true`, liên kết nguyên tử `google_sub`)* | `401 UNAUTHENTICATED`, `403 OAUTH_DOMAIN_NOT_ALLOWED`, `403 OAUTH_ACCOUNT_NOT_PROVISIONED`, `403 OAUTH_IDENTITY_MISMATCH`, `403 FORBIDDEN` |
| `POST` | `/api/v1/auth/change-password` | Authenticated | `{ currentPassword?, newPassword }` (`currentPassword` bắt buộc khi tài khoản đã có mật khẩu; `newPassword` 8–64 ký tự) | `204 No Content` *(xóa `mustChangePassword`, nâng `auth_version`, thu hồi mọi phiên)* | `400 VALIDATION_FAILED` (`fields.currentPassword`, `fields.newPassword`, `details.reason = PASSWORD_UNCHANGED`), `401 UNAUTHENTICATED` |
| `POST` | `/api/v1/auth/forgot-password` | Public | `{ email }` | `202 { message }` *(cùng một phản hồi kể cả khi email không tồn tại, tài khoản bị khóa hay yêu cầu bị chặn)* | `400 VALIDATION_FAILED` (`fields.email`) |
| `POST` | `/api/v1/auth/reset-password` | Public | `{ token, newPassword }` | `204 No Content` *(tiêu thụ `credential_tokens` 1 lần)* | `400 VALIDATION_FAILED` (`fields.newPassword`; token không tồn tại, hết hạn, đã dùng hay sai mục đích đều trả cùng một thông báo) |
| `POST` | `/api/v1/auth/activate` | Public | `{ token, newPassword }` | `204 No Content` *(như đặt lại mật khẩu nhưng chỉ nhận token `ACTIVATION`)* | `400 VALIDATION_FAILED` |
| `GET` | `/api/v1/admin/class-assignments` | `SYSTEM_ADMIN` | Query: `type` (bắt buộc, `BCS` \| `ADVISOR`), `userId?`, `classId?`, `page?` (mặc định 0), `size?` (mặc định 20, tối đa 100; giá trị ngoài khoảng bị kẹp về hợp lệ) | `200 { content: [{ id, userId, classId, assignedAt }], totalElements, totalPages, size, number }` *(chỉ bản ghi còn hiệu lực, sắp `assignedAt` giảm dần)* | `403 FORBIDDEN`, `400 VALIDATION_FAILED` |
| `POST` | `/api/v1/admin/class-assignments/bcs` | `SYSTEM_ADMIN` | `{ userId, classId }` | `201 { id, userId, classId, assignedAt }` | `403 FORBIDDEN`, `404 NOT_FOUND`, `409 VERSION_CONFLICT` |
| `DELETE` | `/api/v1/admin/class-assignments/bcs/{id}` | `SYSTEM_ADMIN` | — | `204 No Content` *(gán `revoked_at = now()`)* | `403 FORBIDDEN`, `404 NOT_FOUND` |
| `POST` | `/api/v1/admin/class-assignments/advisor` | `SYSTEM_ADMIN` | `{ userId, classId }` | `201 { id, userId, classId, assignedAt }` | `403 FORBIDDEN`, `404 NOT_FOUND`, `409 VERSION_CONFLICT` |
| `DELETE` | `/api/v1/admin/class-assignments/advisor/{id}` | `SYSTEM_ADMIN` | — | `204 No Content` *(gán `revoked_at = now()`)* | `403 FORBIDDEN`, `404 NOT_FOUND` |
| `GET` | `/api/v1/admin/users` | `SYSTEM_ADMIN` | Query: `q?` (tiền tố MSSV hoặc tên đăng nhập, hoặc đoạn chứa trong họ tên/email), `role?` (`STUDENT` \| `CLASS_REPRESENTATIVE` \| `EVENT_OWNER` \| `CVHT` \| `SYSTEM_ADMIN`), `status?` (`ACTIVE` \| `LOCKED`), `page?` (mặc định 0), `size?` (mặc định 20, tối đa 100) | `200 AdminUserPage` *(sắp theo `loginId`)* | `403 FORBIDDEN`, `400 VALIDATION_FAILED` |
| `GET` | `/api/v1/admin/users/{id}` | `SYSTEM_ADMIN` | — | `200 AdminUserDto` | `403 FORBIDDEN`, `400 VALIDATION_FAILED`, `404 NOT_FOUND` |
| `POST` | `/api/v1/admin/users/{id}/grant-role` | `SYSTEM_ADMIN` | `{ role, unitId?, reason }` (`reason` 1–500 ký tự; `unitId` bắt buộc khi `role = EVENT_OWNER`) | `200 AdminUserChangeResponse` | `403 FORBIDDEN`, `400 VALIDATION_FAILED` (`fields.unitId`), `404 NOT_FOUND` |
| `POST` | `/api/v1/admin/users/{id}/revoke-role` | `SYSTEM_ADMIN` | `{ role, reason }` | `200 AdminUserChangeResponse` | `403 FORBIDDEN` (tự gỡ `SYSTEM_ADMIN`, admin cuối cùng), `400 VALIDATION_FAILED` (vai trò cuối cùng), `404 NOT_FOUND` |
| `POST` | `/api/v1/admin/users/{id}/lock` | `SYSTEM_ADMIN` | `{ reason }` | `200 AdminUserChangeResponse` | `403 FORBIDDEN` (tự khóa), `400 VALIDATION_FAILED`, `404 NOT_FOUND` |
| `POST` | `/api/v1/admin/users/{id}/unlock` | `SYSTEM_ADMIN` | `{ reason }` | `200 AdminUserChangeResponse` | `403 FORBIDDEN`, `400 VALIDATION_FAILED`, `404 NOT_FOUND` |
| `POST` | `/api/v1/admin/users/{id}/activation-link` | `SYSTEM_ADMIN` | — | `200 AdminCredentialLinkResponse` *(chỉ khi tài khoản chưa có mật khẩu; liên kết có hiệu lực 72 giờ)* | `400 VALIDATION_FAILED` (`details.reason = PASSWORD_ALREADY_SET` \| `USER_LOCKED`), `403 FORBIDDEN`, `404 NOT_FOUND` |
| `POST` | `/api/v1/admin/users/{id}/reset-link` | `SYSTEM_ADMIN` | — | `200 AdminCredentialLinkResponse` *(liên kết đặt lại mật khẩu có hiệu lực 30 phút)* | `400 VALIDATION_FAILED` (`details.reason = USER_LOCKED`), `403 FORBIDDEN`, `404 NOT_FOUND` |
| `GET` | `/api/v1/admin/departments` | `SYSTEM_ADMIN` | — | `200 AdminDepartmentDto[]` *(toàn bộ khoa/đơn vị, sắp theo `code`)* | `403 FORBIDDEN` |

Quản trị tài khoản cho các endpoint `/api/v1/admin/users/**` (`QE-35`, `UC002`; các điểm chưa có trong SRS ghi tại `A-QE35-01..A-QE35-08` trong [`decisions.md`](../decisions.md)):
- Chỉ `SYSTEM_ADMIN`; các vai trò khác nhận `403 FORBIDDEN` ở tầng bảo mật. Phạm vi story này là tra cứu, cấp/gỡ vai trò trong năm vai trò và khóa/mở khóa tài khoản; tạo tài khoản hoặc mời chủ sự kiện mới thuộc `QE-73`. Không dùng `PATCH` và không trả `409 VERSION_CONFLICT`.
- `q` không phân biệt hoa thường, có phân biệt dấu; `%`, `_`, `\` trong từ khóa là ký tự thường. `role` và `status` phân biệt hoa thường; giá trị ngoài danh mục trả `400 VALIDATION_FAILED`.
- Cấp `EVENT_OWNER` phải kèm `unitId` của một khoa/đơn vị đang tồn tại (`org_department`); thiếu hoặc sai trả `400 VALIDATION_FAILED` và không đổi gì. Các vai trò khác không cần `unitId`. Cấp lại `EVENT_OWNER` với `unitId` khác là đổi phạm vi.
- `LOCK`, `GRANT_ROLE`, `REVOKE_ROLE` (kể cả đổi phạm vi) tăng `auth_version` và thu hồi mọi phiên đang mở của tài khoản trong cùng giao dịch (`A-AUTH-02`): JWT cũ trả `401 SESSION_REVOKED`, phải đăng nhập lại để nhận quyền mới. `UNLOCK` chỉ đổi trạng thái, không khôi phục các phiên đã thu hồi.
- Thao tác đưa tài khoản về trạng thái đã có (khóa tài khoản đã khóa, mở khóa tài khoản đang mở, cấp vai trò đang có cùng phạm vi, gỡ vai trò tài khoản không có) trả `200` với `changed = false`, `revokedSessions = 0`; không đổi dữ liệu và không ghi audit.
- Ba quy tắc bảo vệ, vi phạm thì không đổi dữ liệu và vẫn ghi audit `DENIED`: không tự khóa (`403`, `details.reason = SELF_LOCK`); không tự gỡ `SYSTEM_ADMIN` của mình (`403`, `SELF_ADMIN_REVOKE`) và không gỡ `SYSTEM_ADMIN` của admin cuối cùng (`403`, `LAST_SYSTEM_ADMIN`); không gỡ vai trò cuối cùng của tài khoản (`400 VALIDATION_FAILED`, `fields.role`).
- Audit ghi `action` ∈ `GRANT_ROLE` \| `REVOKE_ROLE` \| `LOCK` \| `UNLOCK` với `target_type = USER`, `details` gồm `reason`, `role`, `unitId` (khi đổi), `revokedSessions` và trạng thái `before`/`after`.
- `AdminUserDto` có `email` định danh của tài khoản (`app_user.email`) để tìm theo email; không có mật khẩu băm, Google subject hay thư cá nhân. Danh sách đọc đúng hai câu SQL, chi tiết một câu.
    ```typescript
    interface AdminUserDto {
      id: string;
      loginId: string;
      fullName: string;
      studentCode: string | null;
      email: string | null;      // thư điện tử định danh do trường cấp
      classId: string | null;
      className: string | null;
      roles: ("STUDENT" | "CLASS_REPRESENTATIVE" | "EVENT_OWNER" | "CVHT" | "SYSTEM_ADMIN")[]; // sắp theo thứ tự chữ cái
      status: "ACTIVE" | "LOCKED";
      unitId: string | null;     // phạm vi đơn vị của EVENT_OWNER
      unitName: string | null;
      updatedAt: string;
      lastChange: {              // thao tác quản trị thành công gần nhất; null nếu chưa có
        action: "GRANT_ROLE" | "REVOKE_ROLE" | "LOCK" | "UNLOCK";
        at: string;
        actorId: string;
        actorLoginId: string;
        actorFullName: string;
      } | null;
    }

    interface AdminUserPage {
      content: AdminUserDto[];
      totalElements: number;
      totalPages: number;
      size: number;
      number: number;
    }

    interface AdminUserChangeResponse {
      user: AdminUserDto;        // đã phản ánh thay đổi và audit vừa ghi
      changed: boolean;
      revokedSessions: number;   // số phiên đã thu hồi; giao diện hiện "Đã thu hồi N phiên"
    }
    ```

Đổi mật khẩu, quên/đặt lại mật khẩu và kích hoạt tài khoản (`QE-73`, `UC002`; các điểm chưa có trong SRS ghi tại `A-QE73-01..A-QE73-09` trong [`decisions.md`](../decisions.md)):
- `newPassword` dài 8–64 ký tự ở mọi endpoint (`REQ-AUTH-014`). Mỗi lần đặt mật khẩu thành công (đổi, đặt lại, kích hoạt) xóa `mustChangePassword`, tăng `auth_version` và thu hồi mọi phiên (`A-AUTH-02`): access token cũ trả `401 SESSION_REVOKED`, frontend đưa người về trang đăng nhập.
- `POST /auth/change-password`: tài khoản đã có mật khẩu phải gửi `currentPassword`; thiếu hoặc sai trả `400` với `details.fields.currentPassword` (không dùng `401`, vì frontend coi 401 là hết phiên). Tài khoản `mustChangePassword = true` chỉ cần `newPassword`. `newPassword` trùng mật khẩu hiện tại trả `400` với `details.reason = PASSWORD_UNCHANGED`.
- `POST /auth/forgot-password`: luôn trả `202 { message }` với cùng một nội dung. Liên kết chỉ được gửi khi email khớp một tài khoản đang hoạt động và chưa có yêu cầu nào trong 60 giây trước; mỗi địa chỉ IP tối đa 20 yêu cầu mỗi 15 phút, vượt thì bỏ qua lặng lẽ.
- `POST /auth/reset-password` và `POST /auth/activate`: tiêu thụ token một lần. Token không tồn tại, hết hạn, đã dùng, sai mục đích hay tài khoản đã bị khóa đều trả cùng một `400 VALIDATION_FAILED`; mật khẩu yếu trả `400 fields.newPassword` và **không** tiêu thụ token.
- Sau khi mật khẩu được đặt bằng bất kỳ đường nào (đổi, đặt lại, kích hoạt), mọi liên kết đã phát trước đó còn chưa dùng đều mất hiệu lực. `activate` chỉ nhận token khi tài khoản chưa có mật khẩu.
- Liên kết gửi cho người dùng có dạng `{APP_AUTH_CLIENT_BASE_URL}/set-password?token=<token>&purpose=<ACTIVATION | PASSWORD_RESET>`; frontend gọi `activate` hay `reset-password` theo `purpose`.
- Admin phát link: liên kết hiện một lần trong phản hồi và được gửi tới `app_user.email` của tài khoản; tài khoản không có email thì chỉ có trong phản hồi. Phát link mới làm link cùng mục đích còn chưa dùng mất hiệu lực. Phát link không thu hồi phiên.
- `GET /admin/departments` phục vụ màn chọn `unitId` khi cấp `EVENT_OWNER` (`A-QE35-04`).
- Audit: `PASSWORD_CHANGE`, `PASSWORD_RESET`, `ACCOUNT_ACTIVATED` do người dùng tự thực hiện; `ACTIVATION_LINK_ISSUED`, `PASSWORD_RESET_LINK_ISSUED` do `SYSTEM_ADMIN`. Token và mật khẩu không bao giờ nằm trong log, audit hay outbox.
    ```typescript
    interface ForgotPasswordResponse {
      message: string;
    }

    interface AdminCredentialLinkResponse {
      userId: string;
      purpose: "ACTIVATION" | "PASSWORD_RESET";
      link: string;              // chỉ trả một lần ở phản hồi này
      expiresAt: string;
      email: string | null;      // email định danh của tài khoản; null khi tài khoản không có email (lúc đó không gửi thư)
    }

    interface AdminDepartmentDto {
      id: string;
      code: string;
      name: string;
      parentId: string | null;
      isAcademicFaculty: boolean;
    }
    ```

---

## 2. Danh mục, Sự kiện, Trạng thái, Hủy & Lịch (`QE-12`, `QE-32`, `QE-102`, `QE-105`, `QE-75`)

### Danh mục & Mở rộng `EventUpsert` / `EventDetail`
- `GET /api/v1/activity-categories` (`Authenticated`): trả `200 ActivityCategoryItem[]` gồm 08 danh mục chuẩn đang bật từ bảng `activity_category`:
  ```typescript
  interface ActivityCategoryItem {
    code: string;          // vd: "SCIENCE_SEMINAR", "WORKSHOP", ...
    name: string;          // vd: "Hội thảo khoa học"
    defaultPoints: number; // mặc định 5
  }
  ```
- Mở rộng DTO sự kiện từ `QE-12`:
  - `title`: nới từ `3–200` lên **`3–255` ký tự** ở `QE-12` *(cột DB `varchar(255)` mở sẵn từ `V2` ở `QE-101`)*.
  - Trường tùy chọn `REQ-EVT-003`: `bannerUrl?`, `organizerUnit?`, `participationConditions?`, `participationFee?`.
  - Trường GPS & Offline & Evidence: `gpsLat?`, `gpsLng?`, `allowedRadiusMeters?` (`10..500`, mặc định `50`), `allowOfflineSync?: boolean` (mặc định `true`), `evidenceDeadline?: string` (ISO-8601 `>= attendanceCloseAt`).
  - `pools?: EventPoolUpsert[]` (`scopeType: 'LOP'|'KHOA'|'KHOI'|'CLB'|'ALL'`, `scopeRef`, `capacity >= 1`, `priority`, `allowOverflow`, `isMandatory`, `reservedUntil?`; ràng buộc `!(isMandatory && allowOverflow)` và $\sum \text{capacity} \le \text{quotaTotal}$).
  - Quy tắc lưu pool & trường tùy chọn (`QE-12`): `PUT /api/v1/events/{id}` mang `pools` (kể cả `[]`) trả `409 VERSION_CONFLICT` khi sự kiện đã có pool với `used > 0` (áp dụng cho lần sửa toàn bộ của bản nháp; sự kiện đã công bố có đăng ký chỉ đổi được `pools[].capacity`, xem quy tắc `QE-102` bên dưới); mỗi lần thay pool đều làm tăng `version` (preview cũ trả `409 PREVIEW_OUTDATED`). `bannerUrl`, `organizerUnit`, `participationFee` được `trim` trước khi kiểm tra độ dài và lưu; sau `trim` còn rỗng thì lưu `NULL`.
  - `EventSummary` / `EventDetail` bổ sung `attendanceManualState: "AUTO" | "OPEN" | "CLOSED"`, `registrationClosedEarly: boolean`, `attendanceOpen = status === "PUBLISHED" && attendanceManualState !== "CLOSED" && attendanceOpenAt <= now <= attendanceCloseAt`.
  - `EventDetail` bổ sung `hasRegistrations: boolean` (`QE-102`, chỉ có trong phản hồi): `true` khi sự kiện đã có dòng đăng ký. Giao diện dùng cờ này để chọn hình thức sửa sự kiện đã công bố (sửa toàn bộ hay chỉ sửa trường an toàn).
  - `EventSummary` bổ sung `registrationDeadline: string` (ISO-8601; `QE-215`, `BUG-BE-04`, `A-QE215-01`): `GET /api/v1/events` trả hạn đăng ký của mỗi sự kiện ở cả góc nhìn `STUDENT` và `EVENT_OWNER`, cùng giá trị với `registrationDeadline` của `GET /api/v1/events/{id}`. `registrationOpen` giữ nguyên nghĩa (cổng đăng ký mở **và** còn chỗ), nên sự kiện đã đủ suất nhưng chưa quá hạn đăng ký có `registrationOpen = false`, `remainingQuota = 0` và `registrationDeadline` ở tương lai; giao diện dựa vào `registrationDeadline` để hiện "Hết suất · Mở hàng chờ" thay cho "Đã đóng đăng ký".
  - Quy tắc sửa sự kiện theo trạng thái của `PUT /api/v1/events/{id}` (`QE-102`, theo `A-EVT-01`, `A-EVT-02`; các điểm triển khai chưa có trong SRS ghi tại `A-QE102-01..A-QE102-08` trong [`decisions.md`](../decisions.md)):
    - `DRAFT`: sửa toàn bộ theo quy tắc `QE-12` ở trên.
    - `PUBLISHED` **chưa có registration** (`hasRegistrations = false`): sửa toàn bộ; sau khi lưu, sự kiện **trở về `DRAFT`** (`status: "DRAFT"`, `previewedVersion` và `publishedAt` là `null`). Sinh viên không thấy bản sửa cho tới khi chủ sự kiện xem trước và công bố lại.
    - `PUBLISHED` **đã có registration** (`hasRegistrations = true`): chỉ sửa được `title`, `description`, `quotaTotal` và `pools[].capacity`. Trường khác phải gửi đúng giá trị đang lưu; đổi trường nào thì trả `409 VERSION_CONFLICT` kèm `details.fields` liệt kê trường bị khóa (ví dụ `["location"]`, `["pools[0].priority"]`; thêm hoặc bớt pool trả `["pools"]`). Không gửi `pools` thì giữ nguyên danh sách pool; pool được ghép theo `scopeType` + `scopeRef`, không theo vị trí. `capacity < used` hoặc `quotaTotal < registeredCount` trả `400 VALIDATION_FAILED` kèm `details.fields`. Tăng sức chứa thì tự động đôn `WAITING_LIST` FIFO trong cùng giao dịch và gửi `NOTIFY_WAITLIST_PROMOTED` (quy ước như `QE-40`); không đôn sau `startAt − 12h`.
    - `CANCELLED`: `409 VERSION_CONFLICT` kèm `details.status: "CANCELLED"`.
    - Mọi trạng thái: `version` bắt buộc (thiếu trả `400 VALIDATION_FAILED`), lệch `version` trả `409 VERSION_CONFLICT`.
  - Quy tắc chi tiết vòng đời (`QE-32`): hai endpoint chỉ nhận sự kiện `PUBLISHED` và do chủ sự kiện gọi (khác `PUBLISHED` trả `409 EVENT_NOT_PUBLISHED`); lặp lại thao tác đã đạt trạng thái hoặc hủy lần hai trả trạng thái hiện tại (trừ `CLOSE_ATT`/`OPEN_ATT`/`AUTO_ATT` gọi ngoài khung). `OPEN_REG` sau `registrationDeadline` trả `409 REGISTRATION_CLOSED`. `CLOSE_ATT`, `OPEN_ATT`, `AUTO_ATT` chỉ hợp lệ trong `attendanceOpenAt <= now <= attendanceCloseAt` (ngoài khung trả `409 ATTENDANCE_NOT_OPEN`). Khi `attendanceManualState === "CLOSED"`: lấy mã QR, điểm danh QR và GPS trả `409 ATTENDANCE_NOT_OPEN`; nộp minh chứng và nộp hộ cũng trả `409 ATTENDANCE_NOT_OPEN` nhưng chỉ tới hết `attendanceCloseAt`, sau đó hai phương thức này chạy theo hạn minh chứng (`evidenceDeadline`, mặc định `attendanceCloseAt + 24h`). Thông báo hủy gửi cho sinh viên đang `REGISTERED`/`WAITING_LIST`, nội dung gồm tên sự kiện và lý do; `reason` tính 10–500 ký tự sau khi `trim`. `EventDetail` bổ sung `cancelReason?: string | null`, `cancelledAt?: string | null`.
- Lịch sự kiện theo vai trò cho `GET /api/v1/events/calendar` (`QE-105`, `UC007`; các điểm chưa có trong SRS ghi tại `A-QE105-01..A-QE105-06` trong [`decisions.md`](../decisions.md)):
  - Tham số bắt buộc `view` (`WEEK` \| `MONTH`), `from`, `to` (thời điểm ISO-8601) và `to > from`. Cửa sổ tối đa 7 ngày với `WEEK`, 42 ngày (lưới 6 tuần) với `MONTH`. Trả về sự kiện giao với `[from, to)` (`startAt < to` và `endAt > from`), sắp `startAt` tăng dần rồi `title`, `id`. Thiếu tham số, sai định dạng, `to <= from` hoặc vượt giới hạn trả `400 VALIDATION_FAILED`.
  - Phạm vi dữ liệu theo vai trò (`A-03`):

    | Góc nhìn | Sự kiện được trả về |
    |---|---|
    | `EVENT_OWNER` | Mọi sự kiện do mình tạo trong cửa sổ, gồm `DRAFT`, `PUBLISHED`, `CANCELLED`. |
    | `STUDENT` | `PUBLISHED` có lớp của mình trong `audienceClassIds`; cộng `CANCELLED` của lớp mình khi mình còn dòng đăng ký `REGISTERED`/`WAITING_LIST`. Sinh viên chưa có lớp nhận `[]`. |
    | `CVHT` | `PUBLISHED` và `CANCELLED` của các lớp đang được phân công (`advisor_class_assignment` còn hiệu lực). CVHT chưa được phân công nhận `[]`. |

  - `as` cho người có nhiều vai trò: `OWNER` \| `STUDENT` \| `CVHT`. Bỏ qua `as` thì theo thứ tự `EVENT_OWNER` → `CVHT` → `STUDENT`. Gọi `as` với vai trò mà tài khoản không có trả `403 FORBIDDEN`; giá trị khác trả `400 VALIDATION_FAILED`.
  - Ở góc nhìn `CVHT`, mục lịch không mở được trang chi tiết: `GET /api/v1/events` và `GET /api/v1/events/{id}` chỉ phục vụ `STUDENT` và `EVENT_OWNER`; tài khoản chỉ có `CVHT` hoặc `CLASS_REPRESENTATIVE` (không kiêm hai vai trò đó) nhận `403 FORBIDDEN`, `CVHT` xem sự kiện của lớp được phân công qua lịch (`A-QE105-06`, `A-QE214-01`). Giao diện vì vậy không gắn liên kết chi tiết cho mục lịch ở góc nhìn này.
  - `CalendarEventItem`: không phân trang, không có mô tả dài hay tọa độ GPS; chi tiết lấy qua `GET /api/v1/events/{id}`.
    ```typescript
    interface CalendarEventItem {
      id: string;
      title: string;
      location: string;
      startAt: string;
      endAt: string;
      status: "DRAFT" | "PUBLISHED" | "CANCELLED";
      activityType: string;
      activityPoints: number;
      cancelReason: string | null;                              // chỉ có giá trị khi status === "CANCELLED"
      myRegistrationStatus: "REGISTERED" | "WAITING_LIST" | null; // chỉ có ở góc nhìn STUDENT
    }
    ```
- Danh sách người tham gia cho chủ sự kiện cho `GET /api/v1/events/{id}/participants` (`QE-75`, `UC008`/`UC021`; các điểm chưa có trong SRS ghi tại `A-QE75-01..A-QE75-06` trong [`decisions.md`](../decisions.md)):
  - Chỉ `EVENT_OWNER` và chỉ với sự kiện do mình tạo; sự kiện của chủ sự kiện khác hoặc không tồn tại trả `404 NOT_FOUND`. Tra được ở mọi trạng thái của sự kiện (`DRAFT` trả danh sách rỗng).
  - Mỗi sinh viên một dòng theo lần đăng ký mới nhất. Bỏ qua `status` thì chỉ trả người đang giữ suất (`REGISTERED`, `WAITING_LIST`); `status` nhận `REGISTERED` \| `WAITING_LIST` \| `CANCELLED` \| `NO_SHOW`.
  - `attendance` lọc theo trạng thái điểm danh của dòng: `ACCEPTED` \| `PENDING` \| `REJECTED` \| `NOT_CHECKED_IN`; kết hợp AND với `status` và `q`. `status` hoặc `attendance` nhận giá trị ngoài danh mục trả `400 VALIDATION_FAILED`.
  - `q` khớp tiền tố MSSV hoặc đoạn chứa trong họ tên, không phân biệt hoa thường, có phân biệt dấu; bỏ qua khi rỗng. Sắp theo `registeredAt` giảm dần rồi `id`; tham số `sort` của client bị bỏ qua. Mặc định 20 dòng mỗi trang, `size` tối đa 100 (lớn hơn bị giới hạn về 100).
  - `counters` tính trên toàn sự kiện, không đổi theo bộ lọc, và luôn tính lại ở mỗi yêu cầu: giao diện hỏi định kỳ khi màn hình đang mở, không dùng WebSocket hay SSE. `registered` và `waitingList` đếm theo lần đăng ký mới nhất của từng sinh viên, nên tổng hai số bằng `totalElements` của danh sách mặc định.
  - Trạng thái điểm danh của dòng: `ACCEPTED` nếu sinh viên có bản ghi điểm danh được chấp nhận, không thì trạng thái của bản ghi mới nhất, không có bản ghi thì `NOT_CHECKED_IN`; `PENDING` (chờ duyệt minh chứng) không được hiển thị như đã điểm danh.
  - Dòng dữ liệu gồm MSSV, họ tên và lớp của sinh viên trong phạm vi sự kiện của chủ sự kiện; không có email, số CCCD, ngày sinh hay tọa độ GPS của sinh viên.
    ```typescript
    interface EventParticipantItem {
      studentId: string;
      studentCode: string | null;
      fullName: string;
      className: string | null;
      status: "REGISTERED" | "WAITING_LIST" | "CANCELLED" | "NO_SHOW";
      poolId?: string;        // chỉ có khi lần đăng ký được xếp vào pool
      waitOrder?: number;     // chỉ có khi status === "WAITING_LIST"
      attendanceStatus: "NOT_CHECKED_IN" | "ACCEPTED" | "PENDING" | "REJECTED";
      attendanceMethod?: "DYNAMIC_QR" | "GPS" | "EVIDENCE" | "PROXY_EVIDENCE" | "OFFLINE_QR" | "OFFLINE_GPS"; // vắng mặt khi chưa điểm danh
      attendanceAt?: string;  // vắng mặt khi chưa điểm danh
      registeredAt: string;
      // Chỉ có ở endpoint EVENT_OWNER khi điểm danh GPS/OFFLINE_GPS (hoặc có cờ nghi ngờ); ẩn tuyệt đối khỏi endpoint STUDENT (A-QE55-03, QE-226):
      suspiciousFlag?: boolean;
      suspiciousReason?: string;
      checkinDistanceMeters?: number;
      gpsAccuracyMeters?: number;
    }

    interface ParticipantCounters {
      registered: number;      // đang có suất (REGISTERED)
      waitingList: number;     // đang trong danh sách chờ
      checkedIn: number;       // điểm danh đã được chấp nhận
      pendingEvidence: number; // minh chứng đang chờ duyệt
    }

    interface EventParticipantsPage {
      content: EventParticipantItem[];
      totalElements: number;
      totalPages: number;
      size: number;
      number: number;
      counters: ParticipantCounters;
    }
    ```

### Vòng đời Trạng thái, Hủy, Xóa & Theo dõi
| Method | Endpoint | Quyền hạn | Request | Response thành công | Quy tắc & Lỗi |
|---|---|---|---|---|---|
| `PATCH` | `/api/v1/events/{id}/state` | `EVENT_OWNER` | `{ action: "OPEN_REG" \| "CLOSE_REG" \| "OPEN_ATT" \| "CLOSE_ATT" \| "AUTO_ATT" }` | `200 EventDetail` | `OPEN_ATT`/`AUTO_ATT` **bắt buộc** `attendanceOpenAt <= now <= attendanceCloseAt` (ngoài khung trả `409 ATTENDANCE_NOT_OPEN`). Idempotent khi trạng thái mục tiêu đã đạt. Sự kiện của chủ sự kiện khác trả `403 FORBIDDEN` (quy tắc chung ngay dưới bảng). |
| `POST` | `/api/v1/events/{id}/cancel` | `EVENT_OWNER` | `{ reason: string }` (`10–500` ký tự) | `200 EventDetail` (`status: "CANCELLED"`) | Đẩy `NOTIFY_EVENT_CANCELLED` vào `outbox_events`. Sự kiện của chủ sự kiện khác trả `403 FORBIDDEN`, kiểm trước khi kiểm `reason` (`A-QE32-04`). |
| `DELETE` | `/api/v1/events/{id}` | `EVENT_OWNER` (chủ sự kiện) | — | `204 No Content` | Chỉ xóa cứng `DRAFT` chưa có registration (`QE-102`, `A-EVT-02`). Khác `DRAFT` hoặc đã có registration trả `409 VERSION_CONFLICT` kèm `details.status`; gọi lại sau khi đã xóa trả `404 NOT_FOUND`. Người không phải chủ sự kiện nhận `403 FORBIDDEN` (`A-QE102-03`). |
| `GET` | `/api/v1/events` | `EVENT_OWNER` / `STUDENT` | Query: `q?`, `activityType?`, `as?` (`OWNER` \| `STUDENT`), `page?`, `size?` | `200 Page<EventSummary>` | `as` chọn góc nhìn cho người có cả hai vai trò (`QE-102`). Bỏ qua `as`: giữ hành vi cũ, `EVENT_OWNER` nhận sự kiện của mình. `as=STUDENT`: nhận sự kiện `PUBLISHED` cho lớp mình kèm `myRegistrationStatus`. Thiếu vai trò tương ứng trả `403 FORBIDDEN`; giá trị khác trả `400 VALIDATION_FAILED`. |
| `GET` | `/api/v1/events/{id}` | `EVENT_OWNER` (chủ sự kiện) / `STUDENT` | Query: `as?` (`OWNER` \| `STUDENT`) | `200 EventDetail` | Bỏ qua `as`: chủ sự kiện xem sự kiện của mình theo góc nhìn chủ sự kiện; người có thêm `STUDENT` xem sự kiện của người khác theo góc nhìn sinh viên. `as=STUDENT` luôn theo góc nhìn sinh viên (ẩn tọa độ GPS, không thấy `DRAFT`); `as=OWNER` chỉ thấy sự kiện của mình (sự kiện của người khác trả `404 NOT_FOUND`). |
| `GET` | `/api/v1/events/calendar` | `STUDENT` / `EVENT_OWNER` / `CVHT` | Query: `view=WEEK\|MONTH`, `from`, `to` (ISO-8601), `as?` (`OWNER` \| `STUDENT` \| `CVHT`) | `200 CalendarEventItem[]` | Lọc phạm vi theo vai trò (`QE-105`), bao gồm sự kiện `CANCELLED` để hiển thị trạng thái. Quy tắc chi tiết ở phần "Lịch sự kiện theo vai trò" bên trên bảng (`A-QE105-01..06`). |
| `GET` | `/api/v1/events/{id}/participants` | `EVENT_OWNER` (chủ sự kiện) | Query: `status?`, `attendance?`, `q?`, `page?`, `size?` | `200 EventParticipantsPage` | Danh sách SV + live counter điểm danh (`QE-75`). Quy tắc chi tiết ở phần "Danh sách người tham gia cho chủ sự kiện" bên trên bảng (`A-QE75-01..06`). Sự kiện của chủ sự kiện khác trả `404 NOT_FOUND`. |

> **Quy tắc mã lỗi khi `EVENT_OWNER` gọi trên sự kiện của chủ sự kiện khác (`QE-216` / `BUG-BE-05`, `A-QE216-01`).** Mã trả về phụ thuộc vào loại endpoint. Đây là hành vi có chủ đích, đã được duyệt riêng ở từng phần (tham chiếu trong ngoặc):
> - **Đường đọc dữ liệu sự kiện trả `404 NOT_FOUND`**, không phân biệt với sự kiện không tồn tại, để không lộ sự kiện của người khác: `GET /api/v1/events/{id}` (`A-QE105-06`), `GET /api/v1/events/{id}/participants` (`A-QE75-01`), `GET /api/v1/events/{id}/export` (`A-QE63-01`). Ở góc nhìn chủ sự kiện, `GET /api/v1/events` và `GET /api/v1/events/calendar` chỉ trả sự kiện của chính mình. Tệp minh chứng theo cùng nguyên tắc (`A-EVD-02`).
> - **Đường thao tác trên sự kiện trả `403 FORBIDDEN`**: `PUT /api/v1/events/{id}`, `GET /api/v1/events/{id}/preview`, `POST /api/v1/events/{id}/publish`, `PATCH /api/v1/events/{id}/state`, `POST /api/v1/events/{id}/cancel` (`A-QE32-04`), `DELETE /api/v1/events/{id}` (`A-QE102-03`), `GET /api/v1/events/{id}/qr`, `POST /api/v1/restrictions/{id}/lift` (`A-QE14-03`). Sự kiện không tồn tại trả `404 NOT_FOUND`.
> - **Quyết định khiếu nại ngoài phạm vi xử lý** (`POST /api/v1/owner/appeals/{id}/decide`, `POST /api/v1/advisor/appeals/{id}/decide`) trả `404 NOT_FOUND` như khi khiếu nại không tồn tại.
> - **Sai vai trò** (ví dụ `STUDENT` gọi endpoint của `EVENT_OWNER`) trả `403 FORBIDDEN`.

---

## 3. Thông báo In-App (`GET/PATCH /api/v1/me/notifications*` — `QE-101` A0)

| Method | Endpoint | Quyền hạn | Query / Request | Response thành công | Ghi chú |
|---|---|---|---|---|---|
| `GET` | `/api/v1/me/notifications` | `Authenticated` (mọi vai trò) | `unreadOnly?: boolean`, `page?: number`, `size?: number` | `200 NotificationPageResponse` | Chỉ trả thông báo thuộc `currentUser.userId()`, sắp `createdAt DESC`. |
| `PATCH` | `/api/v1/me/notifications/{id}/read` | `Authenticated` | — | `200 NotificationItem` | Đọc/đánh dấu của user khác hoặc không tồn tại trả **`404 NOT_FOUND`** (không lộ ID tồn tại). Idempotent nếu đã đọc. |
| `PATCH` | `/api/v1/me/notifications/read-all` | `Authenticated` | — | `200 { updatedCount: number }` | Chỉ cập nhật bản ghi `read_at IS NULL` của `currentUser.userId()`. |

```typescript
interface NotificationItem {
  id: string;
  type: "NOTIFY_EVENT_CANCELLED" | "NOTIFY_WAITLIST_PROMOTED" | "NOTIFY_APPEAL_DECIDED" | "NOTIFY_NO_SHOW_RESTRICTED" | string;
  title: string;
  body: string;
  payload: Record<string, unknown>;
  readAt?: string | null;
  createdAt: string;
}

interface NotificationPageResponse {
  content: NotificationItem[];
  totalElements: number;
  totalPages: number;
  size: number;
  number: number;
  unreadCount: number;
}
```

---

## 4. Đăng ký, Waiting List, Hủy & Chế tài No-Show (`QE-39`, `QE-40`, `QE-14`)

| Method | Endpoint | Quyền hạn | Request | Response | Mã lỗi |
|---|---|---|---|---|---|
| `POST` | `/api/v1/events/{id}/registrations` | `STUDENT` | Header tùy chọn: `Idempotency-Key` (`1–100` ký tự) | `201/200 { id, status: "REGISTERED"\|"WAITING_LIST", poolId?, waitOrder?, waitPosition?, alreadyRegistered }` | `400 VALIDATION_FAILED`, `403 NOT_IN_AUDIENCE`, `403 STUDENT_PENALIZED` *(kèm `details: { restrictionId, sourceEventId, bannedUntil }`)*, `409 EVENT_NOT_PUBLISHED`, `409 REGISTRATION_CLOSED` |
| `GET` | `/api/v1/events/{id}/registrations/me` | `STUDENT` | — | `200 { id, status, poolId?, waitOrder?, waitPosition?, waitingAt?, registeredAt }` | `403 FORBIDDEN`, `404 NOT_FOUND` |
| `DELETE` | `/api/v1/events/{id}/registrations/me` | `STUDENT` | Header tùy chọn: `Idempotency-Key` (`1–100` ký tự) | `200 { id, status: "CANCELLED" }` | `400 VALIDATION_FAILED`, `403 FORBIDDEN`, `404 NOT_FOUND`, `409 ALREADY_CHECKED_IN`, `409 VERSION_CONFLICT` *(khi `NO_SHOW` hoặc đang có điểm danh `PENDING`)*, `409 CANCELLATION_CUTOFF_PASSED` *(khi `REGISTERED` và `now >= startAt - 12h`)* |
| `GET` | `/api/v1/me/restrictions` | `STUDENT` | — | `200 StudentRestrictionDto[]` | `401 UNAUTHENTICATED`, `403 FORBIDDEN` *(trả bản ghi `ACTIVE`/`PAUSED` của chính SV theo `Clock` server, sắp `ACTIVE` trước `PAUSED`, `bannedUntil DESC`, không có trả `[]`)* |
| `GET` | `/api/v1/owner/restrictions` | `EVENT_OWNER` *(chủ `sourceEventId`)* | Query: `status?` (`ACTIVE_OR_PAUSED` mặc định \| `ALL` \| `ACTIVE` \| `PAUSED` \| `LIFTED` \| `EXPIRED`), `q?` (tìm `student_code`, `full_name`, `events.title`, escape wildcard `\`, `%`, `_`), `page?` (mặc định `0`), `size?` (mặc định `20`, tối đa `100`) | `200 Page<OwnerRestrictionItem>` | `400 VALIDATION_FAILED` *(sai `status`)*, `401 UNAUTHENTICATED`, `403 FORBIDDEN` *(sai vai trò)*; chỉ trả chế tài thuộc sự kiện `events.owner_id = currentUser.userId()` (`QE-226`). |
| `POST` | `/api/v1/restrictions/{id}/lift` | `EVENT_OWNER` *(chủ `sourceEventId`)* | `{ reason: string }` *(bắt buộc `1–500` ký tự sau `trim`)* | `200 StudentRestrictionDto` | `400 VALIDATION_FAILED`, `403 FORBIDDEN` *(sai vai trò, hoặc sai chủ sở hữu `sourceEventId`; kiểm trước khi kiểm `reason` — `A-QE14-03`)*, `404 NOT_FOUND` *(chế tài không tồn tại)*, `409 VERSION_CONFLICT` *(khi chế tài đã `LIFTED` hoặc `EXPIRED`)* |

### `StudentRestrictionDto` & `OwnerRestrictionItem` (`QE-14`, `QE-226`)

```typescript
interface StudentRestrictionDto {
  id: string;
  studentId: string;
  sourceEventId: string;
  sourceEventTitle: string;
  bannedUntil: string;
  status: "ACTIVE" | "PAUSED" | "LIFTED" | "EXPIRED";
  pausedByAppealId?: string | null;
  liftedBy?: string | null;
  liftedReason?: string | null;
  liftedAt?: string | null;
  createdAt: string;
}

interface OwnerRestrictionItem {
  id: string;
  studentId: string;
  studentCode: string | null;
  studentFullName: string;
  className: string | null;
  sourceEventId: string;
  sourceEventTitle: string;
  bannedUntil: string;
  status: "ACTIVE" | "PAUSED" | "LIFTED" | "EXPIRED";
  pausedByAppealId: string | null;
  liftedBy: string | null;
  liftedReason: string | null;
  liftedAt: string | null;
  createdAt: string;
}
```

> Job tự động `NoShowRestrictionJob` quét sự kiện `PUBLISHED` chưa xử lý (`noshow_processed = false`) sau mốc `MAX(attendance_close_at + 24h, COALESCE(evidence_deadline, attendance_close_at))`, loại trừ đăng ký `WAITING_LIST`/`CANCELLED`, điểm danh `ACCEPTED`/`PENDING`, minh chứng `reviewed_at IS NULL` và khiếu nại `PENDING`/`ACCEPTED`; ban chồng nhau lấy `MAX(current_active_banned_until, now + 7d)` và phát `NOTIFY_NO_SHOW_RESTRICTED` qua `outbox_events`. Gỡ chế tài bằng `POST /api/v1/restrictions/{id}/lift` giữ lại lịch sử (`lifted_at`, `lifted_by`, `lifted_reason`) và xóa `paused_by_appeal_id` nếu đang tạm dừng bởi khiếu nại. Phía sinh viên tra cứu trực tiếp qua `GET /api/v1/me/restrictions` làm nguồn sự thật duy nhất (`R9`).

---

## 5. Điểm danh GPS, Evidence, Proxy, Xem File, BCS Duyệt & Offline Sync (`QE-55`, `QE-42`, `QE-19`, `QE-43`, `QE-24`, `QE-33`, `QE-76..78`)

| Method | Endpoint | Quyền hạn | Request / Header | Response | Mã lỗi & Lưu ý |
|---|---|---|---|---|---|
| `POST` | `/api/v1/events/{id}/attendance/gps` | `STUDENT` | `{ latitude: number, longitude: number, accuracyMeters: number }` + `Idempotency-Key` | `200 { status: "ACCEPTED", acceptedAt }` | **Không** gửi `isMocked`. Chưa cấu hình tọa độ → `409 GPS_NOT_CONFIGURED` (`counted=false`). Ngoài bán kính → `422 GPS_OUT_OF_RANGE` (`counted=true`, tính chung 3 lượt với QR). `accuracyMeters > 100.0` → ghi `suspicious_flag=true` (ẩn với SV). |
| `POST` | `/api/v1/events/{id}/attendance/evidence` | `STUDENT` | `multipart/form-data`: `file` (JPEG/PNG magic bytes `< 5MB`) + `Idempotency-Key` | `201/200 { attendanceId, evidenceId, status: "PENDING" }` | Cho phép trong `[attendanceOpenAt, COALESCE(evidenceDeadline, attendanceCloseAt + 24h)]`. Lỗi file trả `422 INVALID_EVIDENCE_FILE` (`counted=false`, không trừ 3 lượt tự động). |
| `POST` | `/api/v1/events/{id}/attendance/proxy` | `STUDENT` | `multipart/form-data`: `targetStudentId` (hoặc `studentCode`), `file` + `Idempotency-Key` *(không hỗ trợ `reason` ở `V2`; gửi `reason` không rỗng trả `400 VALIDATION_FAILED`)* | `201/200 { attendanceId, evidenceId, status: "PENDING", isProxy: true }` | Bắt buộc người nộp `REGISTERED` trước khi tra MSSV; `submittedBy != targetStudentId`; mục tiêu không tồn tại / ngoài phạm vi `REGISTERED` sự kiện trả thống nhất `404 NOT_FOUND`; luôn tạo trạng thái `PENDING` chờ BCS duyệt. |
| `GET` | `/api/v1/review/evidences` | `CLASS_REPRESENTATIVE` | Query: `eventId?`, `status?`, `page`, `size` | `200 Page<EvidenceReviewItem>` | Lọc theo `bcs_class_assignment WHERE revoked_at IS NULL`. |
| `GET` | `/api/v1/review/evidences/events` | `CLASS_REPRESENTATIVE` | — | `200 ReviewEventOption[]` | Danh sách sự kiện distinct có minh chứng của SV thuộc lớp đang được gán cho BCS hiện tại (`bcs_class_assignment WHERE revoked_at IS NULL`), sắp `start_at DESC, title ASC` (`QE-226`). |
| `GET` | `/api/v1/review/evidences/{id}/file` | `CLASS_REPRESENTATIVE` / `CVHT` / `EVENT_OWNER` / `STUDENT` *(chính chủ)* | — | `200` stream ảnh gốc (`image/jpeg`/`image/png`, `Content-Disposition: inline`) + `Cache-Control: private, no-store` | Không bao giờ trả public filesystem path hay URL công khai. Phạm vi xem theo `A-EVD-01`/`A-EVD-03`; ngoài phạm vi, không tồn tại, đã xóa hoặc mất tệp → `404` (`A-EVD-02`); `SYSTEM_ADMIN` → `403`. Người xử lý xem thì ghi audit `EVIDENCE_FILE_VIEWED` (`A-EVD-04`). |
| `POST` | `/api/v1/review/evidences/{id}/approve` | `CLASS_REPRESENTATIVE` | `{ note?: string }` | `200 EvidenceReviewItem` (`ACCEPTED`) | Khóa đồng thời; đã duyệt/từ chối trả `409 VERSION_CONFLICT`. |
| `POST` | `/api/v1/review/evidences/{id}/reject` | `CLASS_REPRESENTATIVE` | `{ reason: string }` | `200 EvidenceReviewItem` (`REJECTED`) | `reason` bắt buộc (`1–255` ký tự); ghi `reviewed_at` làm mốc `T0` cho Appeal. |
| `POST` | `/api/v1/events/{id}/attendance/offline-sync` | `STUDENT` | Batch item (`multipart` hoặc JSON + ref file): `{ items: [{ clientAttemptId, payloadSha256, method: "OFFLINE_QR"\|"OFFLINE_GPS"\|"EVIDENCE", capturedAt, token?, latitude?, longitude?, accuracyMeters? }] }` + `Idempotency-Key` | `200 { results: [{ clientAttemptId, outcome, attendanceStatus, reasonCode?, isOfflineLateSync }] }` | **Đường dẫn duy nhất** cho Sprint 3 Offline Sync. Quá `attendanceCloseAt + 24h` trả `422 OFFLINE_SYNC_WINDOW_EXPIRED`. Kiểm tra HMAC QR + Haversine hoàn toàn trên server. |

### `EvidenceReviewItem` & `ReviewEventOption` (`QE-43`, `A-QE43-01`, `QE-226`)

```typescript
interface ReviewEventOption {
  id: string;
  title: string;
}

interface EvidenceReviewItem {
  id: string;                        // attendance_evidences.id
  attendanceId: string;              // attendances.id
  eventId: string;
  eventTitle: string;
  studentId: string;
  studentCode: string | null;
  studentFullName: string;
  classId: string | null;
  classCode: string | null;
  className: string | null;
  submittedById: string;
  submittedByStudentCode: string | null;
  submittedByFullName: string;
  isProxy: boolean;
  method: "EVIDENCE" | "PROXY_EVIDENCE";
  status: "PENDING" | "ACCEPTED" | "REJECTED";
  mimeType: string;
  fileSizeBytes: number;
  submittedAt: string;
  reviewedById: string | null;
  reviewedByFullName: string | null;
  reviewedAt: string | null;         // Mốc T0 cho Appeal khi REJECTED
  rejectionReason: string | null;
}
```

> Không bao giờ trả `storageKey`, đường dẫn filesystem, URL công khai hay email cá nhân trong `EvidenceReviewItem`. Ảnh gốc phục vụ riêng qua `GET /api/v1/review/evidences/{id}/file` (`QE-24`).

### Chi tiết Hợp đồng `POST /api/v1/events/{id}/attendance/offline-sync` (`QE-33`, `A-QE33-01..06`)

- **Content-Type:** `application/json` (cho `OFFLINE_QR` / `OFFLINE_GPS`) hoặc `multipart/form-data` (part `payload` = JSON `OfflineSyncBatchRequest`; các tệp ảnh `EVIDENCE` gắn part theo `item.fileRef` hoặc mặc định `file_<clientAttemptId>`).
- **Header bắt buộc:** `Idempotency-Key` (`1..100` ký tự, kiểm tra ở cấp request). Cơ chế chống trùng lặp (idempotency & replay) chạy **theo từng mục bằng `items[*].clientAttemptId`** trên `attendance_attempts(event_id, student_id, idempotency_key)` để hỗ trợ retry toàn phần hoặc một phần batch an toàn (`A-QE33-06`). Giới hạn batch `1..20` mục, cấm trùng `clientAttemptId` trong cùng request (`400 VALIDATION_FAILED`).
- **Tài liệu thiết kế đầy đủ:** [`docs/architecture/offline-sync-specification.md`](../architecture/offline-sync-specification.md).

```typescript
interface OfflineSyncItemRequest {
  clientAttemptId: string;                              // UUID v4 sinh lúc ghi nhận offline (1..100 ký tự)
  payloadSha256: string;                                // 64 hex SHA-256 chuẩn hóa (A-QE33-03)
  method: "OFFLINE_QR" | "OFFLINE_GPS" | "EVIDENCE";
  capturedAt: string;                                   // ISO-8601 lúc thiết bị ghi nhận (không tin thay server — R9)
  token?: string;                                       // Bắt buộc khi method = OFFLINE_QR
  latitude?: number;                                    // Bắt buộc khi method = OFFLINE_GPS
  longitude?: number;                                   // Bắt buộc khi method = OFFLINE_GPS
  accuracyMeters?: number;                              // Bắt buộc khi method = OFFLINE_GPS
  fileRef?: string;                                     // Tên part multipart khi method = EVIDENCE (mặc định file_<clientAttemptId>)
}

interface OfflineSyncBatchRequest {
  items: OfflineSyncItemRequest[];
}

interface OfflineSyncItemResult {
  clientAttemptId: string;
  outcome: "ACCEPTED" | "PENDING" | "REJECTED";
  attendanceStatus: "ACCEPTED" | "PENDING" | "NOT_CHECKED_IN";
  reasonCode?: string | null;                           // vd: OFFLINE_SYNC_WINDOW_EXPIRED, QR_BAD_SIGNATURE, GPS_OUT_OF_RANGE...
  detailReason?: string | null;                         // mã chi tiết phụ (vd: PAYLOAD_INTEGRITY_MISMATCH, OFFLINE_SYNC_DISABLED, IDEMPOTENCY_PAYLOAD_MISMATCH)
  message?: string | null;
  isOfflineLateSync: boolean;                           // true nếu serverNow > attendanceCloseAt
  httpStatus: number;                                   // 200 / 201 / 400 / 403 / 409 / 422
  replayed: boolean;                                    // true khi replay từ attendance_attempts
  attendanceId?: string | null;
  evidenceId?: string | null;
  acceptedAt?: string | null;
  submittedAt?: string | null;
  syncDeadlineAt?: string | null;                       // mốc hạn đồng bộ khi trả OFFLINE_SYNC_WINDOW_EXPIRED
  distanceMeters?: number | null;
  allowedRadiusMeters?: number | null;
  attemptCount?: number | null;
  maxAttempts?: number | null;
  remainingAttempts?: number | null;
  canRetry?: boolean | null;
}

interface OfflineSyncBatchResponse {
  results: OfflineSyncItemResult[];
}
```

---

## 6. Khiếu nại 2 Vòng & Tuyến thẳng `NO_SHOW_WAIVER` (`QE-59`, `QE-60`)

> **Cập nhật 03/12/2026 (`QE-59`, `A-REV-03..A-REV-12`, chờ duyệt qua PR):** bổ sung `GET /api/v1/me/appeals`, định nghĩa `AppealDto`, ma trận điều kiện nộp đơn và mã lỗi. Chế tài No-show tạm dừng khi nộp Vòng 1 hợp lệ, kể cả `NO_SHOW_WAIVER` (giữ nguyên `A-REV-01`, xem `A-REV-05`). Sprint 2 **chưa** nhận `attachments` (`A-REV-08`).

| Method | Endpoint | Quyền hạn | Request | Response | Quy tắc định tuyến & Thời hạn |
|---|---|---|---|---|---|
| `POST` | `/api/v1/events/{id}/appeals` | `STUDENT` | `{ category: "ATTENDANCE_MISSING"\|"EVIDENCE_REJECTED"\|"GPS_OR_QR_ERROR"\|"NO_SHOW_WAIVER"\|"OTHER", attendanceId?, reason }` | `201 AppealDto` | Tối đa 01 đơn Vòng 1 trong **5 ngày lịch** từ `T0` (`23:59:59` GMT+7). Nếu `category === "NO_SHOW_WAIVER"`, server gán `assignedRole = "EVENT_OWNER"` (`round = 1`, bỏ qua CVHT); các category khác gán `assignedRole = "CVHT"`. Nộp hợp lệ thì tạm dừng chế tài No-show của sự kiện đó (`student_restrictions.paused_by_appeal_id`, `A-REV-05`). Điều kiện nộp và mã lỗi: xem bảng bên dưới. |
| `POST` | `/api/v1/appeals/{id}/escalate` | `STUDENT` | `{ reason }` | `201 AppealDto` (`round = 2`, `assignedRole = "EVENT_OWNER"`) | Chỉ cho phép khi đơn Vòng 1 đã `REJECTED` bởi `CVHT`, trong **3 ngày lịch** từ kết quả Vòng 1 và **<= 30 ngày** từ `T0`. **Cấm** escalate với `NO_SHOW_WAIVER` (`409 VERSION_CONFLICT`). Chế tài đã tạm dừng từ Vòng 1 tiếp tục giữ tới khi có quyết định cuối. |
| `GET` | `/api/v1/me/appeals` | `STUDENT` | Query: `eventId?`, `status?`, `page`, `size` | `200 Page<AppealDto>` | Chỉ trả đơn của `currentUser.userId()`, sắp `createdAt DESC`. |
| `GET` | `/api/v1/advisor/appeals` | `CVHT` | Query: `status?`, `eventId?`, `page`, `size` | `200 Page<AppealDto>` | Lọc `assigned_role = 'CVHT'` & lớp trong `advisor_class_assignment WHERE revoked_at IS NULL`. |
| `POST` | `/api/v1/advisor/appeals/{id}/decide` | `CVHT` | `{ decision: "ACCEPTED"\|"REJECTED", note: string }` | `200 AppealDto` | Trong 1 TX: nếu `ACCEPTED` → cập nhật `attendances.status = 'ACCEPTED'`, tự động gỡ `student_restrictions` sự kiện đó, ghi `audit_logs` before/after + `NOTIFY_APPEAL_DECIDED` (gửi SV & `EVENT_OWNER`). |
| `GET` | `/api/v1/owner/appeals` | `EVENT_OWNER` | Query: `status?`, `eventId?`, `page`, `size` | `200 Page<AppealDto>` | Trả đơn thuộc sự kiện của Owner có `assigned_role = 'EVENT_OWNER'` (gồm Vòng 2 phúc khảo VÀ `NO_SHOW_WAIVER` Vòng 1). |
| `POST` | `/api/v1/owner/appeals/{id}/decide` | `EVENT_OWNER` | `{ decision: "ACCEPTED"\|"REJECTED", note: string }` | `200 AppealDto` | Quyết định cuối; nếu `ACCEPTED` xử lý cập nhật/gỡ phạt + `audit_logs` + `NOTIFY_APPEAL_DECIDED`. |

> **Quy tắc ra quyết định (`QE-60`, `A-REV-13..A-REV-17`, chờ duyệt qua PR):** `note` bắt buộc khi `REJECTED` (`1..2000` ký tự), tùy chọn khi `ACCEPTED`. `ACCEPTED` đơn chứng minh có tham gia: cập nhật `attendance_id` của đơn thành `ACCEPTED`, hoặc tạo bản ghi mới với `method = events.attendance_method` nếu đơn không có `attendance_id`; gỡ chế tài của sự kiện. `REJECTED` ở mọi vòng: bỏ tạm dừng chế tài đang bị tạm dừng bởi đơn đó và cộng khoảng đã tạm dừng (`decided_at − created_at` của đơn) vào `banned_until`. Gửi lặp đúng quyết định đã có → `200` kết quả cũ; quyết định khác khi đơn đã xử lý → `409 VERSION_CONFLICT`.

### `AppealDto` (`A-REV-07`)

```typescript
interface AppealDto {
  id: string;
  eventId: string;
  eventTitle: string;
  attendanceId?: string;
  round: 1 | 2;
  parentAppealId?: string;          // Vòng 2 trỏ về đơn Vòng 1
  category: "ATTENDANCE_MISSING" | "EVIDENCE_REJECTED" | "GPS_OR_QR_ERROR" | "NO_SHOW_WAIVER" | "OTHER";
  assignedRole: "CVHT" | "EVENT_OWNER";
  status: "PENDING" | "ACCEPTED" | "REJECTED" | "EXPIRED";
  reason: string;
  t0At: string;                     // appeals.t0_anchor_at
  deadlineAt: string;               // Hạn nộp của vòng này (appeals.deadline_at)
  createdAt: string;
  decidedAt?: string;
  decidedRole?: "CVHT" | "EVENT_OWNER";
  decisionNote?: string;
  // Server tính (R9), phục vụ timeline đếm ngược phía FE:
  canEscalate: boolean;             // round = 1, status = REJECTED, decidedRole = CVHT, chưa có Vòng 2, còn hạn
  escalateDeadlineAt?: string;      // min(decidedAt + 3 ngày, t0At + 30 ngày), kết thúc 23:59:59 GMT+7
  // Chỉ trả cho người xử lý (GET /advisor/appeals, GET /owner/appeals); không có email cá nhân:
  student?: { studentCode: string; fullName: string };
  // Minh chứng mới nhất còn bản online của SV cho sự kiện (nếu đơn có attendanceId thì theo bản ghi đó;
  // bỏ qua bản SUPERSEDED_BY_ACCEPTED). Dùng để mở GET /api/v1/review/evidences/{id}/file (A-EVD-01/03):
  evidenceId?: string;
  // Tóm tắt Vòng 1, chỉ có ở đơn Vòng 2 (Owner không thấy đơn Vòng 1 trong hàng chờ của mình):
  parentReason?: string;            // Lý do SV nộp ở Vòng 1
  parentDecisionNote?: string;      // Ghi chú CVHT khi từ chối Vòng 1
  parentDecidedAt?: string;         // Thời điểm CVHT ra quyết định Vòng 1
}
```

> Không trả `decidedBy` (ID người xử lý). Trường tùy chọn vắng mặt trong JSON khi không có dữ liệu.

### Điều kiện nộp Vòng 1 & Mốc `T0` (`A-REV-03`, `A-REV-04`)

| `category` | Điều kiện (server kiểm tra) | `T0` |
|---|---|---|
| `EVIDENCE_REJECTED` | Có minh chứng bị BCS từ chối; `attendanceId` **bắt buộc** và phải thuộc đúng SV + sự kiện (FE lấy từ `HistoryItem.attendanceId` khi `evidenceStatus = "REJECTED"`) | `reviewed_at` của minh chứng |
| `ATTENDANCE_MISSING`, `GPS_OR_QR_ERROR`, `OTHER` | Đăng ký `REGISTERED` hoặc `NO_SHOW` (job No-show chạy sau mốc `MAX(attendanceCloseAt + 24h, COALESCE(evidenceDeadline, attendanceCloseAt))`, có thể rơi vào trong cửa sổ 5 ngày); `now > attendanceCloseAt`; chưa có điểm danh `ACCEPTED` | `attendanceCloseAt` |
| `NO_SHOW_WAIVER` | Đăng ký ở trạng thái `NO_SHOW` | `events.noshow_processed_at` (thời điểm job chốt `NO_SHOW`; `NULL` → `409 APPEAL_NOT_ELIGIBLE`) |

`reason` bắt buộc, `10..2000` ký tự (`A-REV-09`). Sự kiện đã hủy không hiển thị với SV (`A-EVT-02`) nên trả `404 NOT_FOUND`.

### Mã lỗi (`A-REV-06`, [`error-codes.md`](error-codes.md))

| Tình huống | Mã lỗi |
|---|---|
| Chưa đăng nhập | `401 UNAUTHENTICATED` |
| Không phải `STUDENT` | `403 FORBIDDEN` |
| Sự kiện/đơn không tồn tại, không được xem, hoặc `attendanceId`/đơn không thuộc SV | `404 NOT_FOUND` |
| Không có đăng ký hợp lệ cho sự kiện (kể cả `CANCELLED`) | `403 NOT_REGISTERED` |
| Đã điểm danh `ACCEPTED` mà vẫn nộp đơn chứng minh có tham gia | `409 ALREADY_CHECKED_IN` |
| Sai `category`, thiếu/sai độ dài `reason`, thiếu `attendanceId` khi `EVIDENCE_REJECTED` | `400 VALIDATION_FAILED` |
| Không đủ điều kiện theo bảng trên (vd. chưa đóng điểm danh, không có minh chứng bị từ chối, không ở `NO_SHOW`) | `409 APPEAL_NOT_ELIGIBLE` `{ category, reason }` |
| Quá hạn Vòng 1 / Vòng 2 / trần 30 ngày | `409 APPEAL_WINDOW_CLOSED` `{ round, deadlineAt }` |
| Đã có đơn ở vòng này (kể cả 2 request đồng thời vướng `UNIQUE (event_id, student_id, round)`) | `409 APPEAL_ALREADY_SUBMITTED` `{ appealId, round }` |
| Escalate đơn `NO_SHOW_WAIVER`; escalate khi Vòng 1 còn `PENDING` hoặc đã `ACCEPTED` | `409 VERSION_CONFLICT` |

---

## 7. Import CSV/Excel, Export & Audit Logs (`QE-104`, `QE-62`, `QE-63`, `QE-23`)

| Method | Endpoint | Quyền hạn | Request / Query | Response | Tham chiếu |
|---|---|---|---|---|---|
| `POST` | `/api/v1/admin/imports/departments` | `SYSTEM_ADMIN` | `multipart/form-data`: `file`; Query: `importMode?` (`UPSERT`\|`CREATE_ONLY`\|`SKIP_EXISTING`), `dryRun?` (`boolean`) | `200 ImportReport` | `QNU-Events-BE/docs/import-contract/department-import-contract.md` |
| `POST` | `/api/v1/admin/imports/specializations` | `SYSTEM_ADMIN` | `multipart/form-data`: `file`; Query: `importMode?`, `dryRun?`, `allowHierarchyChange?` (`boolean`, mặc định `false`) | `200 ImportReport` | `QNU-Events-BE/docs/import-contract/specialization-import-contract.md` |
| `POST` | `/api/v1/admin/imports/intake-programs` | `SYSTEM_ADMIN` | `multipart/form-data`: `file`; Query: `importMode?`, `dryRun?` | `200 ImportReport` | `QNU-Events-BE/docs/import-contract/intake-program-import-contract.md` |
| `POST` | `/api/v1/admin/imports/classes` | `SYSTEM_ADMIN` | `multipart/form-data`: `file`; Query: `importMode?`, `dryRun?`, `allowHierarchyChange?` (`boolean`, mặc định `false`) | `200 ImportReport` | `QNU-Events-BE/docs/import-contract/class-import-contract.md` |
| `GET` | `/api/v1/admin/imports/{departments\|specializations\|intake-programs\|classes}/template` | `SYSTEM_ADMIN` | Query: `format=csv\|xlsx` (mặc định `csv`) | File stream (`text/csv;charset=UTF-8` có BOM / `.xlsx` cột mã định dạng Text) | Trả `400 VALIDATION_FAILED` nếu `format` ngoài `csv\|xlsx`. |
| `POST` | `/api/v1/admin/imports/students` | `SYSTEM_ADMIN` | `multipart/form-data`: `file`; Query: `importMode?` (`UPSERT` \| `CREATE_ONLY` \| `SKIP_EXISTING`), `dryRun?` (`boolean`, mặc định `false`), `allowClassTransfer?` (`boolean`, mặc định `false`) | `200 ImportReport` | `QNU-Events-BE/docs/import-contract/student-import-contract.md` |
| `GET` | `/api/v1/admin/imports/students/template` | `SYSTEM_ADMIN` | Query: `format=csv\|xlsx` (mặc định `csv`) | File stream (`text/csv;charset=UTF-8` có BOM / `.xlsx` cột mã định dạng Text) | Trả `400 VALIDATION_FAILED` nếu `format` ngoài `csv\|xlsx`. CORS chỉ expose `X-Request-Id`/`X-Trace-Id` (không expose `Content-Disposition`) nên FE đặt tên tệp `qnu-students-template.{csv\|xlsx}`. |
| `GET` | `/api/v1/events/{id}/export` | `EVENT_OWNER` *(sự kiện của mình)* / `SYSTEM_ADMIN` | Query: `format?` (`csv`\|`xlsx`, mặc định `csv`), `status?`, `attendance?`, `method?`, `classId?`, `departmentId?`, `q?` | File stream (`text/csv;charset=UTF-8` có BOM / `.xlsx`), kèm header `Content-Disposition`, `X-Export-Row-Count`, `Cache-Control: no-store, private` | Chống Formula Injection (`=`, `+`, `-`, `@`, `\t`, `\r`, `\n`), **không** xuất PII/GPS/Evidence (`QE-63`). Chi tiết ở mục bên dưới. |
| `GET` | `/api/v1/admin/exports/events` | `SYSTEM_ADMIN` | Query: `q?` (tối đa `200` ký tự), `status?` (`DRAFT`\|`PUBLISHED`\|`CANCELLED`), `page`, `size` (tối đa `100`) | `200 Page<ExportableEventItem>` | Danh sách sự kiện mọi chủ sở hữu/trạng thái phục vụ màn `/admin/exports` của Admin (`QE-63`, `A-QE63-07`). |
| `GET` | `/api/v1/exports/departments` | `EVENT_OWNER` / `SYSTEM_ADMIN` | – | `200 ExportDepartmentOption[]` | Danh mục khoa (`id`, `code`, `name`) sắp theo tên phục vụ bộ lọc `departmentId` (`QE-63`, `A-QE63-07`). |
| `GET` | `/api/v1/admin/audit-logs` | `SYSTEM_ADMIN` | Query: `action?`, `actorId?`, `actorLoginId?`, `actorRole?`, `targetType?`, `targetId?`, `outcome?` (`SUCCESS`\|`REJECTED`\|`DENIED`), `requestId?`, `from?`, `to?` (ISO-8601, ví dụ `2026-12-01T00:00:00Z`), `page`, `size` | `200 Page<AuditLogDto>` | Lọc đa tiêu chí kết hợp AND, mới nhất trước (`QE-23` / `QE-207`, `A-AUD-01..05`). Chi tiết ở mục `AuditLogDto` bên dưới. |
| `GET` | `/api/v1/admin/audit-logs/actions` | `SYSTEM_ADMIN` | – | `200 string[]` | Danh sách `action` đã từng ghi, theo thứ tự chữ cái; dùng cho bộ lọc trên giao diện (`QE-207`). |

### `AuditLogDto` & quy tắc tra cứu nhật ký (`QE-23`, `QE-207`)

```typescript
interface AuditLogDto {
  id: string;
  occurredAt: string;
  actorId: string | null;        // null khi hệ thống thực hiện (job, outbox)
  actorLoginId: string | null;
  actorFullName: string | null;
  actorRole: string | null;      // STUDENT | CLASS_REPRESENTATIVE | EVENT_OWNER | CVHT | SYSTEM_ADMIN | SYSTEM
  action: string;                // ví dụ EVENT_UPDATE, APPEAL_DECIDED, EVIDENCE_FILE_VIEWED, AUDIT_LOG_SEARCHED
  targetType: string;
  targetId: string | null;
  outcome: "SUCCESS" | "REJECTED" | "DENIED";
  reasonCode: string | null;
  details: Record<string, unknown>; // khóa nhạy cảm bị thay bằng "[REDACTED]"
  requestId: string | null;
}
```

- **Lọc:** mọi tham số tùy chọn, kết hợp AND, khớp chính xác.
  - `action`, `actorRole`, `targetType`, `outcome` không phân biệt hoa thường; `actorLoginId` cũng không phân biệt hoa thường.
  - `from` tính cả mốc, `to` không tính mốc (`occurredAt ∈ [from, to)`).
- **Sắp xếp:** luôn `occurredAt` giảm dần rồi `id` giảm dần; tham số `sort` của client bị bỏ qua.
- **Phân trang:** `size` mặc định `20`, tối đa `100` (lớn hơn thì tự giới hạn về `100`).
- **Lỗi:** `outcome` ngoài 3 giá trị, `from >= to`, thời gian hoặc `actorId` sai định dạng → `400 VALIDATION_FAILED`.
- **Chỉ đọc:** không có API tạo/sửa/xóa nhật ký; `POST`/`PUT`/`DELETE` trả `403`. Bảng `audit_logs` có trigger chặn `UPDATE`/`DELETE`.
- **Ghi vết tra cứu:** mỗi lần gọi danh sách ghi `AUDIT_LOG_SEARCHED` (`targetType = AUDIT_LOG`, `details` gồm bộ lọc, `page`, `size`, `totalElements`; `requestId` lấy từ header `X-Request-Id`). `/actions` không ghi.

### Xuất báo cáo điểm danh (`GET /api/v1/events/{id}/export` — `QE-63`, `A-QE63-01..06`)

- **Phân quyền & phạm vi:**
  - Chỉ `EVENT_OWNER` (sự kiện do mình tạo) và `SYSTEM_ADMIN` (mọi sự kiện). Vai trò khác (`STUDENT`, `CLASS_REPRESENTATIVE`, `CVHT`) nhận `403 FORBIDDEN`; chưa đăng nhập nhận `401 UNAUTHENTICATED`.
  - `EVENT_OWNER` truy cập sự kiện của chủ sự kiện khác hoặc sự kiện không tồn tại nhận `404 NOT_FOUND` (kèm ghi audit `EVENT_EXPORT_DENIED` khi sự kiện tồn tại nhưng khác chủ sở hữu; kiểm tra phạm vi trước khi kiểm tra tham số lọc). Xuất được ở mọi trạng thái sự kiện (`DRAFT`, `PUBLISHED`, `CANCELLED`).
- **Bộ lọc máy chủ (kết hợp AND):**
  - `format`: `csv` (mặc định khi bỏ qua) \| `xlsx`; chuỗi rỗng hoặc ngoài danh mục trả `400 VALIDATION_FAILED`.
  - `status`: `REGISTERED` \| `WAITING_LIST` \| `CANCELLED` \| `NO_SHOW` (bỏ qua trả mọi lần đăng ký mới nhất của từng sinh viên trong sự kiện).
  - `attendance`: `ACCEPTED` \| `PENDING` \| `REJECTED` \| `NOT_CHECKED_IN` (ưu tiên bản ghi `ACCEPTED`, nếu không lấy bản ghi mới nhất, khớp `QE-75` / `QE-58`).
  - `method`: `DYNAMIC_QR` \| `GPS` \| `EVIDENCE` \| `PROXY_EVIDENCE` \| `OFFLINE_QR` \| `OFFLINE_GPS`.
  - `classId`, `departmentId`: UUID hợp lệ.
  - `q`: khớp tiền tố MSSV hoặc đoạn chứa trong họ tên (`ILIKE`, không phân biệt hoa thường, escape `\`, `%`, `_`; tối đa `200` ký tự sau `trim`).
- **15 cột được phê duyệt theo thứ tự cố định:** `STT`, `Mã sự kiện`, `Tên sự kiện`, `Loại hoạt động`, `MSSV`, `Họ và tên`, `Mã lớp`, `Tên lớp`, `Khoa`, `Trạng thái đăng ký`, `Thời gian đăng ký (GMT+7)`, `Trạng thái điểm danh`, `Phương thức điểm danh`, `Thời gian điểm danh (GMT+7)`, `Điểm hoạt động` (`event.activityPoints` khi `attendanceStatus === "ACCEPTED"` và sự kiện khác `CANCELLED`, ngược lại `0`).
- **An toàn dữ liệu & định dạng:**
  - CSV dùng UTF-8 có BOM (`\uFEFF`) và `RFC4180`; XLSX dùng `SXSSFWorkbook(100)` với định dạng văn bản (`@`) cho các cột mã/chuỗi để giữ nguyên số `0` đầu MSSV và **0** ô kiểu `FORMULA`.
  - Trung hòa Formula Injection bằng tiền tố `'` cho mọi ô văn bản bắt đầu bằng `=`, `+`, `-`, `@`, `\t`, `\r`, `\n` (kể cả sau khoảng trắng/NBSP đầu chuỗi).
  - Tuyệt đối không xuất `personal_email`, `email`, CCCD, ngày sinh, tọa độ GPS sinh viên, cờ nghi ngờ GPS, `storage_key`/URL ảnh Evidence, `response_body` hay `password_hash`.
- **Tập rỗng, giới hạn dòng & header tải về:**
  - Tập rỗng vẫn trả `200 OK` kèm tệp hợp lệ chỉ gồm dòng tiêu đề 15 cột và `X-Export-Row-Count: 0`.
  - Trần mặc định `app.export.max-rows = 50000` (vượt ngưỡng trả `400 VALIDATION_FAILED`).
  - Header phản hồi gồm `Content-Disposition: attachment; filename="event-{id}-attendance.{csv|xlsx}"`, `X-Export-Row-Count`, `Cache-Control: no-store, private`, `Pragma: no-cache`, `X-Content-Type-Options: nosniff` (CORS expose `Content-Disposition` và `X-Export-Row-Count`).
  - Ghi audit hậu giao dịch: `EVENT_EXPORT` (`format`, `rowCount`, `filters` không chứa từ khóa thô) và `EVENT_EXPORT_DENIED`.
- **Tra cứu phụ trợ UI (`A-QE63-07`):** `GET /api/v1/admin/exports/events` cấp danh sách sự kiện chỉ đọc toàn hệ thống riêng cho `SYSTEM_ADMIN` (giữ nguyên quy tắc phân quyền của `GET /api/v1/events`); `GET /api/v1/exports/departments` cấp danh sách khoa cho bộ lọc `departmentId` của cả `EVENT_OWNER` và `SYSTEM_ADMIN`.

### `ImportReport` & Mã lỗi Cấp Tệp (`QE-104`, `QE-62`)

```typescript
interface ImportReport {
  entityType: "DEPARTMENT" | "SPECIALIZATION" | "INTAKE_PROGRAM" | "CLASS" | "STUDENT" | string;
  fileName: string;
  dryRun: boolean;
  importMode: "UPSERT" | "CREATE_ONLY" | "SKIP_EXISTING";
  processedAt: string;
  durationMs: number;
  summary: {
    totalRows: number;
    validRows: number;
    createdCount: number;
    updatedCount: number;
    unchangedCount: number;
    errorCount: number;
    warningCount: number;
  };
  errors: Array<{
    rowNumber: number;
    identifier: string | null;
    field: string | null;
    errorCode: string;
    rejectedValue: string | null;
    message: string;
  }>;
  warnings: Array<{
    rowNumber: number;
    identifier: string | null;
    field: string | null;
    warningCode: string;
    value: string | null;
    message: string;
  }>;
}
```

- **Lỗi cấp tệp (`ApiError`, từ chối toàn bộ tệp — All-or-Nothing):** `400 FILE_EMPTY`, `400 FILE_INVALID_ENCODING`, `400 FILE_MALFORMED_CSV`, `400 FILE_CORRUPTED`, `400 FILE_MISSING_REQUIRED_COLUMNS` (`details.missingColumns`), `400 VALIDATION_FAILED` (`details.fields`), `413 FILE_TOO_LARGE` (`> 10 MB`), `415 FILE_UNSUPPORTED_MEDIA_TYPE`, `422 FILE_ROW_LIMIT_EXCEEDED` (`> 10.000` dòng), `401 UNAUTHENTICATED` / `SESSION_EXPIRED` / `SESSION_REVOKED`, `403 FORBIDDEN`.
