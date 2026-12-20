# Báo cáo Lỗi Chuẩn QA (Tách riêng Bug Backend & Bug Frontend) — QNU-Events (`QE-51` / Sprint 1–3 E2E)

> **Dự án:** QNU-Events — Hệ thống Quản lý và Điểm danh Sự kiện Trường Đại học Quy Nhơn  
> **User Story liên quan:** `QE-51` (`[NFR-QUAL-009]` Kiểm thử tích hợp End-to-End & Phủ định phân quyền 5 vai trò toàn hệ thống)  
> **Người lập:** Đội ngũ QA / A2 (`@YangKlee`)  
> **Ngày báo cáo (`UTC+7`):** `20/12/2026`  
> **Môi trường kiểm thử chuẩn:** Windows 11 (`Build 26300`), Java `25.0.4`, PostgreSQL `17.11`, Chrome `159.0.8154.108`, BE branch `test/QE-51-e2e-integration-and-rbac-negative` (base `43029ef`), FE branch `develop` (`8a07a855`).  
> **Bằng chứng gốc:** [`docs/Test_Evidence/E2E_QE51/`](../Test_Evidence/E2E_QE51/README.md) · [`docs/Test_Evidence/RBAC_QE50/`](../Test_Evidence/RBAC_QE50/README.md)  
> **Báo cáo nghiệm thu:** [`docs/test/sprint3-e2e-acceptance-test-report.md`](sprint3-e2e-acceptance-test-report.md)

---

## Tổng quan Điều hành (Executive Summary)

| Phân hệ | Critical | High | Medium | Low | Tổng lỗi mở |
|---|---:|---:|---:|---:|---:|
| **Phần A — Bug Backend (`BUG-BE-*`)** | 0 | 2 | 1 | 2 | **5** |
| **Phần B — Bug Frontend (`BUG-FE-*`)** | 0 | 1 | 3 | 2 | **6** |
| **Tổng toàn hệ thống** | **0** | **3** | **4** | **4** | **11** |

> [!WARNING]
> **Cổng chặn phát hành (Release Blockers):** Đề xuất khắc phục bắt buộc **`BUG-BE-01`**, **`BUG-BE-02`**, và **`BUG-FE-05`** trước khi đưa hệ thống vào môi trường Production hoặc public network.

---

# Phần A — Bug Backend (`BUG-BE-01` .. `BUG-BE-05`)

## `BUG-BE-01` — Tài khoản kép `STUDENT + CLASS_REPRESENTATIVE` có thể tự phê duyệt minh chứng của chính mình (Vi phạm SoD)

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-BE-01` *(tham chiếu cũ `OBS-RBAC-01` ở `QE-50`)* |
| **Tiêu đề (Summary)** | Dual-role `STUDENT + CLASS_REPRESENTATIVE` tự duyệt `ACCEPTED` ảnh minh chứng của chính mình |
| **Thành phần (Component)** | Backend · Evidence Review (`vn.edu.qnu.events.evidence.EvidenceReviewService`) |
| **Mức độ nghiêm trọng (Severity)** | **High** (lỗ hổng toàn vẹn nghiệp vụ / Separation of Duties) |
| **Độ ưu tiên (Priority)** | **P1** (khắc phục trước go-live) |
| **Trạng thái (Status)** | Open / Confirmed |
| **Người phụ trách đề xuất (Owner)** | A3 (Evidence & Review) |
| **Môi trường & Commit SHA** | BE `43029ef` · PG `17.11` · `http://127.0.0.1:8080` |

- **Điều kiện tiên quyết (Preconditions):** Tài khoản có đồng thời hai vai trò `STUDENT` và `CLASS_REPRESENTATIVE`, được phân công `bcs_class_assignment` còn hiệu lực trên lớp `K49CNTT1`; tồn tại sự kiện `PUBLISHED` hỗ trợ nộp minh chứng (`EVIDENCE`).
- **Các bước tái hiện (Steps to Reproduce):**
  1. Đăng nhập bằng tài khoản kép `STUDENT + CLASS_REPRESENTATIVE`.
  2. Đăng ký sự kiện (`POST /api/v1/events/{id}/registrations`).
  3. Tự nộp ảnh minh chứng (`POST /api/v1/events/{id}/attendance/evidence`, nhận `evidenceId`, trạng thái `PENDING`).
  4. Dùng chính JWT của tài khoản này gọi `POST /api/v1/review/evidences/{evidenceId}/approve`.
- **Kết quả thực tế (Actual Result):** Máy chủ trả về **`HTTP 200 OK`**, trạng thái minh chứng/điểm danh chuyển sang **`ACCEPTED`** với `studentId` trùng khớp người duyệt (`evidenceId=2b6b1821-4a34-4e74-a133-660c2cae92c5`, `studentId=648e5c5c-4833-4a83-b26b-acf7b67c8cdd`).
- **Kết quả kỳ vọng (Expected Result):** Máy chủ phải từ chối với **`HTTP 403 FORBIDDEN`** (ví dụ mã lỗi `SELF_APPROVAL_NOT_ALLOWED`), ghi nhật ký kiểm toán `outcome=DENIED`, và giữ trạng thái minh chứng là `PENDING` để một BCS khác hoặc BTC phê duyệt.
- **Nguyên nhân gốc (Root Cause):** `EvidenceReviewService.decide` ([`src/main/java/vn/edu/qnu/events/evidence/EvidenceReviewService.java:94-130`](../../src/main/java/vn/edu/qnu/events/evidence/EvidenceReviewService.java)) chỉ kiểm tra `reviewRepository.hasActiveBcsAssignment(bcs.userId(), initial.classId())`, không kiểm tra `bcs.userId().equals(initial.studentId())`.
- **Đề xuất khắc phục (Recommended Fix):** Bổ sung điều kiện chặn `if (bcs.userId().equals(initial.studentId()))` ngay trước `executeDecisionTransaction(...)` (và cả bên trong giao dịch khóa để tránh race), ghi audit `DENIED` và ném `ApiException(ErrorCode.FORBIDDEN, ...)`; kèm IT test xác nhận bị chặn `403`.
- **Bằng chứng (Evidence):** [`06_live_bug_reproduction_probe_log.txt`](../Test_Evidence/E2E_QE51/06_live_bug_reproduction_probe_log.txt) (`[BUG-BE-01]`) và [`05_live_api_negative_probe_log.txt`](../Test_Evidence/RBAC_QE50/05_live_api_negative_probe_log.txt).

---

## `BUG-BE-02` — Cờ `must_change_password = true` chưa bị chặn ở tầng Backend (`R9` Auth Hardening)

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-BE-02` *(tham chiếu cũ `OBS-RBAC-02` ở `QE-50`)* |
| **Tiêu đề (Summary)** | Người dùng bị ép đổi mật khẩu (`must_change_password = true`) vẫn gọi trực tiếp được các API bảo vệ (`/auth/me`, `/events`) |
| **Thành phần (Component)** | Backend · Auth / Security Filter Chain (`SecurityConfiguration` / JWT validator) |
| **Mức độ nghiêm trọng (Severity)** | **High** (bảo mật xác thực — vi phạm nguyên tắc server-authoritative `R9`) |
| **Độ ưu tiên (Priority)** | **P1** (khắc phục trước go-live) |
| **Trạng thái (Status)** | Open / Confirmed |
| **Người phụ trách đề xuất (Owner)** | A0 / A1 (Auth & Security) |
| **Môi trường & Commit SHA** | BE `43029ef` · PG `17.11` · `http://127.0.0.1:8080` |

- **Điều kiện tiên quyết (Preconditions):** Tài khoản `STUDENT` ở trạng thái `ACTIVE` có cờ `must_change_password = true` trong bảng `app_user`.
- **Các bước tái hiện (Steps to Reproduce):**
  1. Gọi `POST /api/v1/auth/login` bằng tài khoản có `must_change_password = true`.
  2. Lấy `accessToken` từ phản hồi (dù `user.mustChangePassword = true`).
  3. Gọi trực tiếp `GET /api/v1/auth/me` và `GET /api/v1/events` kèm `Authorization: Bearer <token>`.
- **Kết quả thực tế (Actual Result):**
  - `POST /api/v1/auth/login` trả **`HTTP 200`** (`mustChangePassword=true`).
  - `GET /api/v1/auth/me` trả **`HTTP 200`**.
  - `GET /api/v1/events` trả **`HTTP 200`** (`totalElements=1`).
  Chỉ có Frontend `RequireRole` điều hướng trình duyệt sang `/change-password`.
- **Kết quả kỳ vọng (Expected Result):** Khi `must_change_password = true`, Backend chỉ cho phép các endpoint tối thiểu (`GET /api/v1/auth/me`, `POST /api/v1/auth/change-password`, `POST /api/v1/auth/logout`, `POST /api/v1/auth/logout-all`) và từ chối mọi API nghiệp vụ khác (như `/api/v1/events`) bằng **`HTTP 403 PASSWORD_CHANGE_REQUIRED`**.
- **Nguyên nhân gốc (Root Cause):** Chuỗi filter/interceptor JWT phía BE chưa kiểm tra cờ `must_change_password` từ bản ghi người dùng/phiên để chặn truy cập API nghiệp vụ.
- **Đề xuất khắc phục (Recommended Fix):** Thêm kiểm tra `mustChangePassword` trong filter sau bước xác thực JWT (whitelist 4 endpoint auth nêu trên) và trả `403 PASSWORD_CHANGE_REQUIRED` dạng JSON chuẩn `ApiError`.
- **Bằng chứng (Evidence):** [`06_live_bug_reproduction_probe_log.txt`](../Test_Evidence/E2E_QE51/06_live_bug_reproduction_probe_log.txt) (`[BUG-BE-02]`) và [`05_live_api_negative_probe_log.txt`](../Test_Evidence/RBAC_QE50/05_live_api_negative_probe_log.txt).

---

## `BUG-BE-03` — `CVHT` (và `CLASS_REPRESENTATIVE` thuần) được phép gọi `GET /api/v1/events` nhưng luôn nhận danh sách rỗng và `404` ở chi tiết

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-BE-03` |
| **Tiêu đề (Summary)** | Bất đồng bộ quyền truy cập giữa `SecurityConfiguration`, `EventCalendarService` và `EventService` đối với `CVHT` / pure `BCS` |
| **Thành phần (Component)** | Backend · Events (`SecurityConfiguration.java`, `EventService.java`) |
| **Mức độ nghiêm trọng (Severity)** | **Medium** |
| **Độ ưu tiên (Priority)** | **P2** |
| **Trạng thái (Status)** | Open / Confirmed |
| **Người phụ trách đề xuất (Owner)** | A1 (Events) |
| **Môi trường & Commit SHA** | BE `43029ef` · PG `17.11` · `http://127.0.0.1:8080` |

- **Điều kiện tiên quyết (Preconditions):** Tài khoản `CVHT` được phân công `advisor_class_assignment` cho lớp `K49CNTT1`; lớp này có ít nhất 1 sự kiện `PUBLISHED` trong tuần hiện tại.
- **Các bước tái hiện (Steps to Reproduce):**
  1. Đăng nhập tài khoản `CVHT` được gán `K49CNTT1`.
  2. Gọi `GET /api/v1/events/calendar?view=WEEK&from=<now-1h>&to=<now+6d>`.
  3. Gọi `GET /api/v1/events?page=0&size=50`.
  4. Gọi `GET /api/v1/events/{eventId}` (ID sự kiện vừa thấy trong kết quả lịch).
- **Kết quả thực tế (Actual Result):**
  - `GET /api/v1/events/calendar` → **`HTTP 200`**, trả `count=2`, có chứa sự kiện probe (`containsProbeEvent=true`).
  - `GET /api/v1/events` → **`HTTP 200`**, nhưng `totalElements=0` (mảng rỗng).
  - `GET /api/v1/events/{id}` → **`HTTP 404 NOT_FOUND`**.
- **Kết quả kỳ vọng (Expected Result):** Hợp đồng quyền phải nhất quán: hoặc `EventService` trả danh sách/chi tiết sự kiện `PUBLISHED` của các lớp được phân công cho `CVHT` (chế độ chỉ đọc), hoặc nếu theo thiết kế `CVHT` không được dùng `/events` thì cần gỡ `CVHT` / pure `CLASS_REPRESENTATIVE` khỏi `SecurityConfiguration.java:145` và đồng bộ ẩn menu FE (`BUG-FE-02`).
- **Nguyên nhân gốc (Root Cause):** `SecurityConfiguration.java:145` mở quyền `hasAnyRole("STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "EVENT_OWNER")` cho `GET /api/v1/events` và `/events/{id}`, nhưng `EventService.java:357-420` chỉ xử lý 2 nhánh `viewsAsOwner(...)` và `currentUser.isStudent()`, còn nhánh `else` trả `Page.empty(pageable)` và ném `NOT_FOUND`.
- **Đề xuất khắc phục (Recommended Fix):** Thống nhất quyết định kiến trúc với PO/Tech Lead; khuyến nghị an toàn ngắn hạn là giữ nguyên phạm vi chỉ xem trên `/calendar` hoặc bổ sung nhánh `advisorClassAssignmentRepository` read-only cho `CVHT` trong `EventService` và đồng bộ `BUG-FE-02`.
- **Bằng chứng (Evidence):** [`06_live_bug_reproduction_probe_log.txt`](../Test_Evidence/E2E_QE51/06_live_bug_reproduction_probe_log.txt) (`[BUG-BE-03]`) và [`BUG-FE-02_CvhtEventsEmptyMisleadingText.png`](../Test_Evidence/E2E_QE51/screenshots/BUG-FE-02_CvhtEventsEmptyMisleadingText.png).

---

## `BUG-BE-04` — DTO `EventSummary` thiếu trường `registrationDeadline`, làm thẻ danh sách hiển thị sai trạng thái khi đầy suất

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-BE-04` |
| **Tiêu đề (Summary)** | `GET /api/v1/events` không trả `registrationDeadline`, khiến FE hiển thị `"Đã đóng đăng ký"` dù sự kiện vẫn mở hàng chờ (`WAITLIST`) |
| **Thành phần (Component)** | Backend · Events DTO (`EventSummary.java`, `EventService.toSummary`) |
| **Mức độ nghiêm trọng (Severity)** | **Low** |
| **Độ ưu tiên (Priority)** | **P3** |
| **Trạng thái (Status)** | Open / Confirmed |
| **Người phụ trách đề xuất (Owner)** | A1 (Events) |
| **Môi trường & Commit SHA** | BE `43029ef` · FE `8a07a855` · PG `17.11` |

- **Điều kiện tiên quyết (Preconditions):** Sự kiện `PUBLISHED` có `quotaTotal = 1`, `startAt < now < registrationDeadline` (đang diễn ra nhưng vẫn còn hạn đăng ký), và đã có 1 sinh viên đăng ký (`remainingQuota = 0`).
- **Các bước tái hiện (Steps to Reproduce):**
  1. Sinh viên `sv002` gọi `GET /api/v1/events?q=<keyword>` và `GET /api/v1/events/{id}`.
  2. Mở FE `/events` tìm sự kiện đó, sau đó bấm vào `/events/{id}`.
- **Kết quả thực tế (Actual Result):**
  - `GET /api/v1/events` thiếu trường `registrationDeadline` (`hasOwnProperty=false`), `registrationOpen=false`, `remainingQuota=0`.
  - `GET /api/v1/events/{id}` có `registrationDeadline="2026-12-20T12:56:55Z"`.
  - Trên UI: thẻ `/events` hiển thị **`"Đã đóng đăng ký"`**, còn trang chi tiết `/events/{id}` lại hiển thị nút **`"Đăng ký danh sách chờ"`**.
- **Kết quả kỳ vọng (Expected Result):** `EventSummary` trả đầy đủ `registrationDeadline` (hoặc cờ `waitlistOpen`) để trạng thái trên danh sách và trang chi tiết đồng nhất: **`"Hết suất · Mở hàng chờ"`**.
- **Nguyên nhân gốc (Root Cause):** `EventSummary` ([`src/main/java/vn/edu/qnu/events/event/EventSummary.java:6-23`](../../src/main/java/vn/edu/qnu/events/event/EventSummary.java)) bỏ sót `Instant registrationDeadline`, dẫn tới `EventsPage.tsx:43-51` rơi vào fallback `!isPastTimestamp(evt.startAt)` (trả `false` khi sự kiện đã bắt đầu).
- **Đề xuất khắc phục (Recommended Fix):** Thêm trường `Instant registrationDeadline` vào record `EventSummary` và ánh xạ trong `EventService.toSummary(...)` (cập nhật contract test liên quan).
- **Bằng chứng (Evidence):** [`06_live_bug_reproduction_probe_log.txt`](../Test_Evidence/E2E_QE51/06_live_bug_reproduction_probe_log.txt) (`[BUG-BE-04]`).

---

## `BUG-BE-05` — Mã lỗi HTTP không nhất quán (`403 FORBIDDEN` vs `404 NOT_FOUND`) khi `EVENT_OWNER` truy cập sự kiện của đơn vị khác

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-BE-05` |
| **Tiêu đề (Summary)** | Truy cập chéo sự kiện giữa hai `EVENT_OWNER` trả lẫn lộn `403 FORBIDDEN` và `404 NOT_FOUND` |
| **Thành phần (Component)** | Backend · Events / Participants / Export Controllers |
| **Mức độ nghiêm trọng (Severity)** | **Low** (nhất quán hợp đồng API & giảm rủi ro rò rỉ tồn tại ID tài nguyên) |
| **Độ ưu tiên (Priority)** | **P3** |
| **Trạng thái (Status)** | Open / Confirmed |
| **Người phụ trách đề xuất (Owner)** | A1 / A3 / A4 |
| **Môi trường & Commit SHA** | BE `43029ef` · PG `17.11` |

- **Điều kiện tiên quyết (Preconditions):** `owner01` sở hữu một sự kiện `PUBLISHED`; `owner02` là `EVENT_OWNER` khác không sở hữu sự kiện này.
- **Các bước tái hiện (Steps to Reproduce):**
  1. Dùng token `owner02` gọi `PUT /api/v1/events/{owner01EventId}`.
  2. Dùng token `owner02` gọi lần lượt `GET /api/v1/events/{id}`, `GET /api/v1/events/{id}/participants`, và `GET /api/v1/events/{id}/export?format=csv`.
- **Kết quả thực tế (Actual Result):**
  - `PUT /api/v1/events/{id}` → **`HTTP 403 FORBIDDEN`**.
  - `GET /api/v1/events/{id}` → **`HTTP 404 NOT_FOUND`**.
  - `GET /api/v1/events/{id}/participants` → **`HTTP 404 NOT_FOUND`**.
  - `GET /api/v1/events/{id}/export?format=csv` → **`HTTP 404 NOT_FOUND`**.
- **Kết quả kỳ vọng (Expected Result):** Một chính sách nhất quán toàn API (khuyến nghị `404 NOT_FOUND` cho tài nguyên ngoài phạm vi để tránh enumeration/existence leak, hoặc tài liệu hóa rõ ràng lý do ngoại lệ trên OpenAPI).
- **Nguyên nhân gốc (Root Cause):** Các module khác nhau (`EventEditService`, `EventService`, `EventParticipantsService`, `EventAttendanceExportService`, `EvidenceReviewService`, `StudentRestrictionService`) chọn khác nhau giữa `ErrorCode.FORBIDDEN` và `ErrorCode.NOT_FOUND`.
- **Đề xuất khắc phục (Recommended Fix):** Chuẩn hóa quy ước mã lỗi out-of-scope trong tài liệu kiến trúc và đồng bộ các service; cập nhật test tương ứng.
- **Bằng chứng (Evidence):** [`06_live_bug_reproduction_probe_log.txt`](../Test_Evidence/E2E_QE51/06_live_bug_reproduction_probe_log.txt) (`[BUG-BE-05]`) và `RBAC-NEG-06` (`02b_rbac_five_role_negative_it_rerun.txt`).

---

# Phần B — Bug Frontend (`BUG-FE-01` .. `BUG-FE-06`)

## `BUG-FE-01` — Chủ sự kiện `GPS` hoặc `EVIDENCE` không có lối vào UI để mở bảng `EventParticipantsMonitor`

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-FE-01` |
| **Tiêu đề (Summary)** | Không có nút/trang mở `EventParticipantsMonitor` cho các sự kiện có phương thức điểm danh `GPS` hoặc `EVIDENCE` |
| **Thành phần (Component)** | Frontend · Events (`EventDetailPage.tsx`, `EventQrPage.tsx`, `EventParticipantsMonitor.tsx`) |
| **Mức độ nghiêm trọng (Severity)** | **Medium** (thiếu chức năng giám sát theo thời gian thực cho 2/3 phương thức điểm danh) |
| **Độ ưu tiên (Priority)** | **P2** |
| **Trạng thái (Status)** | Open / Confirmed |
| **Người phụ trách đề xuất (Owner)** | A1 (Frontend Events) |
| **Môi trường & Commit SHA** | FE `8a07a855` · BE `43029ef` · Chrome/Playwright `1440×900` |

- **Điều kiện tiên quyết (Preconditions):** `owner01` tạo và công bố sự kiện sử dụng `attendanceMethod = GPS` (hoặc `EVIDENCE`).
- **Các bước tái hiện (Steps to Reproduce):**
  1. Gọi `GET /api/v1/events/{gpsEventId}/participants` bằng token `owner01` → kiểm chứng BE hỗ trợ.
  2. Đăng nhập FE bằng `owner01` và mở `/events/{gpsEventId}`.
- **Kết quả thực tế (Actual Result):** Backend trả **`HTTP 200`**, nhưng trên giao diện `/events/{gpsEventId}` không có nút `"Màn hình chiếu QR"` (`hasQrScreenButton=false`) và không có nút `"Theo dõi người tham gia"` (`hasMonitorButton=false`).
- **Kết quả kỳ vọng (Expected Result):** Chủ sự kiện có thể mở bảng `EventParticipantsMonitor` (và nút xuất báo cáo đi kèm filter roster) cho **tất cả** sự kiện thuộc quyền sở hữu (`DYNAMIC_QR`, `GPS`, `EVIDENCE`), ví dụ qua nút/tab ngay trên `EventDetailPage` hoặc route `/events/:id/participants`.
- **Nguyên nhân gốc (Root Cause):** `EventParticipantsMonitor` chỉ được gắn duy nhất trong `EventQrPage.tsx:138` (`/events/:id/qr`), trong khi `EventDetailPage.tsx:275` ẩn nút `"Màn hình chiếu QR"` khi `event.attendanceMethod !== 'DYNAMIC_QR'`.
- **Đề xuất khắc phục (Recommended Fix):** Tách `EventParticipantsMonitor` thành panel/drawer hoặc route riêng `/events/:id/participants` và hiển thị nút `"Theo dõi người tham gia"` cho Owner trên mọi sự kiện `PUBLISHED` (giữ nguyên nhúng trong `EventQrPage`).
- **Bằng chứng (Evidence):** [`BUG-FE-01_GpsEventNoParticipantsMonitorEntry.png`](../Test_Evidence/E2E_QE51/screenshots/BUG-FE-01_GpsEventNoParticipantsMonitorEntry.png) và [`06_live_bug_reproduction_probe_log.txt`](../Test_Evidence/E2E_QE51/06_live_bug_reproduction_probe_log.txt).

---

## `BUG-FE-02` — Sidebar hiển thị mục `"Sự kiện"` (`/events`) cho `CVHT`/pure `BCS` nhưng nội dung hiển thị thông điệp sai ngữ cảnh vai trò

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-FE-02` |
| **Tiêu đề (Summary)** | `CVHT` (và `CLASS_REPRESENTATIVE` thuần) truy cập `/events` từ sidebar thấy tiêu đề `"Khám phá sự kiện"` và trạng thái rỗng gây hiểu nhầm |
| **Thành phần (Component)** | Frontend · Navigation & Events (`src/app/Layout.tsx`, `src/features/events/EventsPage.tsx`) |
| **Mức độ nghiêm trọng (Severity)** | **Medium** (gây hiểu nhầm nghiêm trọng rằng lớp không có sự kiện nào) |
| **Độ ưu tiên (Priority)** | **P2** |
| **Trạng thái (Status)** | Open / Confirmed *(liên kết `BUG-BE-03`)* |
| **Người phụ trách đề xuất (Owner)** | A1 / A0 (Frontend Navigation & Events) |
| **Môi trường & Commit SHA** | FE `8a07a855` · BE `43029ef` · Chrome/Playwright `1440×900` |

- **Điều kiện tiên quyết (Preconditions):** Tài khoản `CVHT` được phân công cố vấn lớp `K49CNTT1`; lớp này đang có sự kiện `PUBLISHED` (hiển thị bình thường trên `/calendar`).
- **Các bước tái hiện (Steps to Reproduce):**
  1. Đăng nhập FE bằng tài khoản `CVHT`.
  2. Quan sát mục **`Sự kiện`** trong sidebar bên trái (`aside`).
  3. Bấm vào **`Sự kiện`** (`/events`).
- **Kết quả thực tế (Actual Result):** Sidebar hiển thị mục **`Sự kiện`** và đánh dấu active; vùng nội dung chính hiển thị tiêu đề **`"Khám phá sự kiện"`**, phụ đề *"Danh sách các sự kiện học thuật, phong trào dành riêng cho lớp của bạn"*, và trạng thái rỗng **`"Chưa có sự kiện dành cho lớp bạn — Hiện tại chưa có sự kiện nào mở đăng ký cho lớp của bạn. Hãy quay lại sau nhé!"`**, trong khi `/calendar` và `GET /api/v1/events/calendar` có trả `2` sự kiện.
- **Kết quả kỳ vọng (Expected Result):** Đồng bộ với quyết định của `BUG-BE-03`: nếu `CVHT`/pure `BCS` chỉ xem lịch trên `/calendar`, ẩn mục `/events` khỏi sidebar (và chuyển hướng hoặc hiển thị ghi chú rõ ràng); nếu cho xem danh sách sự kiện lớp, hiển thị đúng dữ liệu cùng nhãn phù hợp vai trò.
- **Nguyên nhân gốc (Root Cause):** `src/app/Layout.tsx:122-131` luôn render `<Link to="/events">` khi `(isOwner || isStudent || isBcs || isCvht)`, và `src/features/events/EventsPage.tsx:117-122, 352-358` mặc định nhánh `!isOwner` là giao diện sinh viên.
- **Đề xuất khắc phục (Recommended Fix):** Ẩn link `/events` khỏi sidebar đối với `CVHT` và `BCS` thuần (khi không kiêm `STUDENT`/`EVENT_OWNER`) nếu BE tiếp tục trả rỗng, hoặc bổ sung chế độ xem chỉ đọc cho `CVHT`/`BCS`.
- **Bằng chứng (Evidence):** [`BUG-FE-02_CvhtEventsEmptyMisleadingText.png`](../Test_Evidence/E2E_QE51/screenshots/BUG-FE-02_CvhtEventsEmptyMisleadingText.png) *(xác nhận trực quan sidebar có `Sự kiện` active + text sai ngữ cảnh; xem ghi chú timing trong `README.md` cho dòng log `06`)*.

---

## `BUG-FE-03` — Tab Import Danh mục tổ chức không vô hiệu hóa bản xem trước (Dry Run) khi đổi `importMode` hoặc `allowHierarchyChange`

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-FE-03` |
| **Tiêu đề (Summary)** | `OrganizationCatalogImportTab` giữ nguyên nút `"Xác nhận nhập dữ liệu"` ở trạng thái bật sau khi người dùng đổi tham số import mà chưa chạy lại Dry Run |
| **Thành phần (Component)** | Frontend · Importer (`src/features/importer/OrganizationCatalogImportTab.tsx`) |
| **Mức độ nghiêm trọng (Severity)** | **Medium** (rủi ro toàn vẹn dữ liệu khi Commit với chế độ khác kết quả preview) |
| **Độ ưu tiên (Priority)** | **P2** |
| **Trạng thái (Status)** | Open / Confirmed |
| **Người phụ trách đề xuất (Owner)** | A2 (Data Importer FE) |
| **Môi trường & Commit SHA** | FE `8a07a855` · BE `43029ef` · Chrome/Playwright `1440×900` |

- **Điều kiện tiên quyết (Preconditions):** Đăng nhập `SYSTEM_ADMIN` (`admin01`), mở `/admin/imports` (tab mặc định `Danh mục tổ chức`, Bước 1: `Khoa`).
- **Các bước tái hiện (Steps to Reproduce):**
  1. Tải lên tệp CSV Khoa hợp lệ (`dept-stale-probe.csv`, 1 dòng tổng hợp).
  2. Giữ `importMode = UPSERT`, bấm **`Kiểm tra & Xem trước (Dry Run)`** và chờ báo cáo `1/1 dòng hợp lệ, 0 lỗi` (nút `Xác nhận nhập dữ liệu` được bật).
  3. Đổi dropdown **`Chế độ xử lý bản ghi trùng (importMode)`** từ `UPSERT` sang **`CREATE_ONLY`** (không bấm lại Dry Run).
- **Kết quả thực tế (Actual Result):** Báo cáo bên dưới vẫn ghi **`Chế độ: Cập nhật & thêm mới (UPSERT)`**, không có cảnh báo preview đã cũ (`hasStaleWarning=false`), nhưng nút **`Xác nhận nhập dữ liệu`** vẫn **`enabled` (`commitButtonStillEnabled=true`)** — nếu bấm sẽ gửi `dryRun=false&importMode=CREATE_ONLY` chưa từng được xem trước.
- **Kết quả kỳ vọng (Expected Result):** Tương tự **`StudentImportTab.tsx:70-76`**, khi `importMode` hoặc `allowHierarchyChange` thay đổi so với chữ ký lần Dry Run gần nhất (`lastPreviewSignature`), phải đánh dấu stale preview, hiện cảnh báo yêu cầu kiểm tra lại, và **vô hiệu hóa** nút `"Xác nhận nhập dữ liệu"` cho tới khi chạy Dry Run mới.
- **Nguyên nhân gốc (Root Cause):** `OrganizationCatalogImportTab.tsx:200-205` tính `canCommitPreview` chỉ dựa vào `selectedFile && currentReport && currentReport.dryRun`, và `onChange` tại dòng `406` (`importMode`) / dòng `434` (`allowHierarchyChange`) không reset hay so khớp signature của `currentReport`.
- **Đề xuất khắc phục (Recommended Fix):** Tái sử dụng pattern `buildPreviewSignature` + `isPreviewStale` từ `StudentImportTab.tsx:70-76` cho từng bước danh mục trong `OrganizationCatalogImportTab.tsx`.
- **Bằng chứng (Evidence):** [`BUG-FE-03_CatalogImportStalePreviewNotInvalidated.png`](../Test_Evidence/E2E_QE51/screenshots/BUG-FE-03_CatalogImportStalePreviewNotInvalidated.png) và [`06_live_bug_reproduction_probe_log.txt`](../Test_Evidence/E2E_QE51/06_live_bug_reproduction_probe_log.txt).

---

## `BUG-FE-04` — Gọi `setLastLoaded(...)` trực tiếp trong render phase tại `EventParticipantsMonitor.tsx`

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-FE-04` |
| **Tiêu đề (Summary)** | Anti-pattern React: gọi `setState` đồng bộ trong thân render của `EventParticipantsMonitor` mỗi chu kỳ polling |
| **Thành phần (Component)** | Frontend · Events (`src/features/events/EventParticipantsMonitor.tsx:573-575`) |
| **Mức độ nghiêm trọng (Severity)** | **Low** (nợ kỹ thuật / nguy cơ re-render kép khi polling 5 giây) |
| **Độ ưu tiên (Priority)** | **P3** |
| **Trạng thái (Status)** | Open / Verified by Source Inspection |
| **Người phụ trách đề xuất (Owner)** | A1 (Frontend Events) |
| **Môi trường & Commit SHA** | FE `8a07a855` |

- **Điều kiện tiên quyết (Preconditions):** Mở màn hình `/events/:id/qr` (có nhúng `EventParticipantsMonitor`).
- **Các bước tái hiện (Steps to Reproduce):**
  1. Kiểm tra mã nguồn `src/features/events/EventParticipantsMonitor.tsx` dòng `571-575`.
  2. Chạy `/events/:id/qr` ở chế độ dev theo chu kỳ `refetchInterval`.
- **Kết quả thực tế (Actual Result):** Thân component thực hiện gọi thẳng `setLastLoaded({ eventId, data: loadedNow, updatedAt: participants.dataUpdatedAt })` trong quá trình render khi `dataUpdatedAt` đổi (ghi chú: trong lần probe 6s bằng Playwright trên sự kiện chưa mở cửa sổ QR, console chỉ ghi nhận lỗi HTTP `409 Conflict` của API `/qr` mà chưa kích hoạt cảnh báo render-phase; tuy nhiên dòng code `if (loadedNow && ...) setLastLoaded(...)` xác nhận trực tiếp anti-pattern).
- **Kết quả kỳ vọng (Expected Result):** Không gọi `setState` trong thân render; giữ dữ liệu thành công gần nhất qua `useEffect` hoặc `useRef` (hoặc lưu snapshot trong `queryFn` / `select`).
- **Nguyên nhân gốc (Root Cause):** `src/features/events/EventParticipantsMonitor.tsx:573-575`.
- **Đề xuất khắc phục (Recommended Fix):** Chuyển cập nhật `lastLoaded` vào `useEffect` phụ thuộc `[eventId, loadedNow, participants.dataUpdatedAt]`.
- **Bằng chứng (Evidence):** Mã nguồn `QNU-Events-FE/src/features/events/EventParticipantsMonitor.tsx:573-575` và [`06_live_bug_reproduction_probe_log.txt`](../Test_Evidence/E2E_QE51/06_live_bug_reproduction_probe_log.txt).

---

## `BUG-FE-05` — Lỗ hổng bảo mật Critical trên dev dependency `vite@8.3.6` (`GHSA-p4f5-76q4-ffq7` / `SEC3-01`)

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-FE-05` *(đối chiếu `SEC3-01` trong `docs/security/sprint3-security-audit.md`)* |
| **Tiêu đề (Summary)** | `vite@8.3.6` dính lỗ hổng Critical Remote Code Execution trên dev server, khuếch đại bởi `server.host: true` và `allowedHosts` |
| **Thành phần (Component)** | Frontend · Build/Dev Tooling (`package-lock.json`, `vite.config.ts:11-13`) |
| **Mức độ nghiêm trọng (Severity)** | **High** *(advisory mức Critical ở dev server; runtime production `--omit=dev` đạt `0` lỗ hổng)* |
| **Độ ưu tiên (Priority)** | **P1** (trước khi demo công khai hoặc triển khai CI/CD dùng dev server) |
| **Trạng thái (Status)** | Open / Confirmed via `npm audit` |
| **Người phụ trách đề xuất (Owner)** | A0 (DevOps / FE Lead) |
| **Môi trường & Commit SHA** | FE `8a07a855` · Node `v24.18.0` · npm `11.16.0` |

- **Điều kiện tiên quyết (Preconditions):** Workspace `QNU-Events-FE` cài đặt `vite@8.3.6` và chạy `npm run dev` trên mạng LAN hoặc qua tunnel (`trycloudflare.com` / `loca.lt`).
- **Các bước tái hiện (Steps to Reproduce):**
  1. Tại `QNU-Events-FE`, chạy `npm audit --package-lock-only`.
  2. So sánh với `npm audit --package-lock-only --omit=dev`.
  3. Kiểm tra `vite.config.ts:11-13`.
- **Kết quả thực tế (Actual Result):**
  - `npm audit --package-lock-only` thoát mã `1`: **`vite 8.3.0 - 8.3.6` — Severity: `critical` — `GHSA-p4f5-76q4-ffq7` (*Vite: Network-exposed development server permits remote code execution*)**.
  - `vite.config.ts:12-13` mở `host: true` và `allowedHosts: ['.trycloudflare.com', '.loca.lt']`, phơi bày dev server ra mạng ngoài.
  - `npm audit --package-lock-only --omit=dev`: `found 0 vulnerabilities` (gói build tĩnh production không bị ảnh hưởng trực tiếp).
- **Kết quả kỳ vọng (Expected Result):** `npm audit` không còn lỗ hổng Critical/High; dev server không mặc định bind `0.0.0.0` kèm wildcard tunnel hosts.
- **Nguyên nhân gốc (Root Cause):** Phiên bản `vite@8.3.6` chưa vá trong `package-lock.json` kết hợp cấu hình `server.host: true` / `allowedHosts` tại `vite.config.ts:12-13`.
- **Đề xuất khắc phục (Recommended Fix):** Nâng cấp `vite` lên bản vá qua `npm audit fix` (kiểm tra lại `lint`/`typecheck`/`vitest`/`build`/`e2e`), đồng thời giới hạn `host: '127.0.0.1'` mặc định (chỉ mở tunnel qua env opt-in).
- **Bằng chứng (Evidence):** [`03_fe_readonly_gates_and_playwright_e2e.txt`](../Test_Evidence/E2E_QE51/03_fe_readonly_gates_and_playwright_e2e.txt) (`npm audit --package-lock-only`).

---

## `BUG-FE-06` — Toast notification (`fixed bottom-4 right-4 z-50`) che khuất thao tác click trên các bảng và form dưới bên phải

| Trường | Giá trị |
|---|---|
| **Bug ID** | `BUG-FE-06` *(phát hiện mới trong Full Selenium Regression)* |
| **Tiêu đề (Summary)** | Hộp Toast `role="status"` giữ `pointer-events-auto` trong 4 giây ở góc dưới phải đè lên nút `"Thu hồi"` và ô `"Tìm kiếm lỗi và cảnh báo"` |
| **Thành phần (Component)** | Frontend · Shared UI (`src/components/Toast.tsx:46-54`) |
| **Mức độ nghiêm trọng (Severity)** | **Low** (cản trở thao tác nhanh & gây lỗi flaky/interception cho automation E2E) |
| **Độ ưu tiên (Priority)** | **P3** |
| **Trạng thái (Status)** | Open / Confirmed in Full Selenium Regression |
| **Người phụ trách đề xuất (Owner)** | A0 / Frontend Shared UI |
| **Môi trường & Commit SHA** | FE `8a07a855` · Chrome `159.0.8154.108` (`1440×900`) |

- **Điều kiện tiên quyết (Preconditions):** Đăng nhập `SYSTEM_ADMIN` (`admin01`), viewport desktop `1440×900`.
- **Các bước tái hiện (Steps to Reproduce):**
  1. *(Kịch bản 1 — `/admin/assignments`)* Phân công một BCS/CVHT mới → Toast thành công màu xanh hiện lên ở góc dưới phải → bấm ngay nút `"Thu hồi"` ở hàng bảng phía dưới bên phải.
  2. *(Kịch bản 2 — `/admin/imports`)* Chạy Dry Run → Toast `"Xem trước hoàn tất..."` hiện lên góc dưới phải → bấm ngay vào ô tìm kiếm `"Tìm kiếm lỗi và cảnh báo"` ở panel báo cáo.
- **Kết quả thực tế (Actual Result):** Selenium báo **`ElementClickInterceptedException`** ở cả 2 ca (`AdminAssignmentsAndImportSeleniumTest.s2Adm01:93` tại `(1312, 607)` và `s2Adm02:179` tại `(1100, 499)`), xác nhận phần tử chặn click là `<div role="status" class="pointer-events-auto ...">` của `Toast`. Ngoài ra ảnh [`BUG-FE-03_CatalogImportStalePreviewNotInvalidated.png`](../Test_Evidence/E2E_QE51/screenshots/BUG-FE-03_CatalogImportStalePreviewNotInvalidated.png) cũng ghi lại trực tiếp Toast đè lên khu vực báo cáo Dry Run.
- **Kết quả kỳ vọng (Expected Result):** Toast không chặn click vào nút/input thao tác chính (ví dụ đặt ở `top-right` dưới header, hoặc đặt `pointer-events-none` lên nội dung Toast và chỉ giữ `pointer-events-auto` trên nút đóng `×`, hoặc thêm padding đáy trang đủ lớn).
- **Nguyên nhân gốc (Root Cause):** `src/components/Toast.tsx:48-54` cố định `fixed bottom-4 right-4 z-50` và gắn `pointer-events-auto` trên toàn bộ thẻ Toast trong `4000 ms`.
- **Đề xuất khắc phục (Recommended Fix):** Chuyển vị trí Toast lên góc trên phải (tránh cột hành động bảng & input báo cáo) hoặc đổi container thành `pointer-events-none` (chỉ nút đóng nhận click) kèm rút ngắn thời gian hiển thị hoặc tùy chọn nhấn Escape/đóng nhanh.
- **Bằng chứng (Evidence):** [`05_selenium_full_regression_sprint1_to_3.txt`](../Test_Evidence/E2E_QE51/05_selenium_full_regression_sprint1_to_3.txt) (`s2Adm01`, `s2Adm02`) và [`BUG-FE-03_CatalogImportStalePreviewNotInvalidated.png`](../Test_Evidence/E2E_QE51/screenshots/BUG-FE-03_CatalogImportStalePreviewNotInvalidated.png).

---

# Phần C — Bảng Truy vết Tổng hợp (`Bug ↔ User Story / NFR / Bằng chứng`)

| Bug ID | Phân hệ | Severity | Priority | Liên quan Story / NFR | Tệp bằng chứng chính |
|---|---|---|---|---|---|
| `BUG-BE-01` | BE | High | P1 | `QE-43`, `QE-103`, `QE-50`, `NFR-QUAL-009` | `06_live_bug_reproduction_probe_log.txt`, `RBAC_QE50/05_...txt` |
| `BUG-BE-02` | BE | High | P1 | `QE-73`, `R9`, `QE-50`, `NFR-QUAL-009` | `06_live_bug_reproduction_probe_log.txt`, `RBAC_QE50/05_...txt` |
| `BUG-BE-03` | BE | Medium | P2 | `QE-105`, `QE-51`, `NFR-QUAL-009` | `06_live_bug_reproduction_probe_log.txt`, `BUG-FE-02_...png` |
| `BUG-BE-04` | BE | Low | P3 | `QE-29`, `QE-31`, `QE-51` | `06_live_bug_reproduction_probe_log.txt` |
| `BUG-BE-05` | BE | Low | P3 | `QE-50`, `QE-51`, `NFR-QUAL-009` | `06_live_bug_reproduction_probe_log.txt`, `RBAC_QE50/02b_...txt` |
| `BUG-FE-01` | FE | Medium | P2 | `QE-55`, `QE-75`, `QE-51` | `BUG-FE-01_GpsEventNoParticipantsMonitorEntry.png` |
| `BUG-FE-02` | FE | Medium | P2 | `QE-105`, `QE-51` | `BUG-FE-02_CvhtEventsEmptyMisleadingText.png` |
| `BUG-FE-03` | FE | Medium | P2 | `QE-104`, `QE-62`, `QE-51` | `BUG-FE-03_CatalogImportStalePreviewNotInvalidated.png` |
| `BUG-FE-04` | FE | Low | P3 | `QE-75`, `QE-51` | `EventParticipantsMonitor.tsx:573-575`, `06_...txt` |
| `BUG-FE-05` | FE | High | P1 | `SEC3-01`, `NFR-QUAL-009` | `03_fe_readonly_gates_and_playwright_e2e.txt` |
| `BUG-FE-06` | FE | Low | P3 | `QE-62`, `QE-104`, `QE-103`, `QE-51` | `05_selenium_full_regression_sprint1_to_3.txt`, `BUG-FE-03_...png` |

---

## Phụ lục: Hạng mục bảo trì test (KHÔNG tính là bug sản phẩm)

- **`EventManagementSeleniumTest.tcEvt018_019_020_023_previewModalCancelCheckboxGatingAndPublish:249`**: Assert cũ từ Sprint 1 kỳ vọng nút `"Chỉnh sửa"` bị ẩn trên sự kiện `PUBLISHED`. Thực tế từ Sprint 3 **`QE-102`**, hệ thống chủ đích cho phép `EVENT_OWNER` sửa trường an toàn của sự kiện `PUBLISHED`. Đề xuất cập nhật test Selenium Sprint 1 theo hợp đồng `QE-102` trong PR bảo trì test tiếp theo.
