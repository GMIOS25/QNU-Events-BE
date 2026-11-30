# 03 · App Flow Document · QNU Events

> **Bộ tài liệu Vibe Coding (6/6):** [01 PRD](01-prd.md) · [02 TRD](02-trd.md) · **03 App Flow** · [04 UI/UX Brief](04-ui-ux-design-brief.md) · [05 Backend Schema](05-backend-schema.md) · [06 Implementation Plan](06-implementation-plan.md)
>
> **Nguồn:** SRS v1.1 §3 (Stimulus/Response, Use Case Specifications UC001–UC029), `src/app/router.tsx` & `Layout.tsx` (FE hiện có — đã đọc trực tiếp), [`mvp-architecture-and-boundaries.md`](../architecture/mvp-architecture-and-boundaries.md) §3.3 & §6 (khoảng trống Figma).
>
> **Nhãn:** `✅` màn đã có trong FE (Sprint 1) · `🔲S2/S3` chưa có · `[Đề xuất]` route/tên màn do tài liệu này đặt — chưa có trong Figma/Router, cần chốt với người phụ trách UI · `[Assumption]` chưa duyệt (`R11`).
>
> **Mục đích:** đủ chi tiết để AI coding agent dựng màn hình, điều hướng, hành vi nút và mọi trạng thái (rỗng/lỗi/thành công) **mà không phải đoán**. Chi tiết hình thức: [04](04-ui-ux-design-brief.md). Mã lỗi: [02 §5.2](02-trd.md).

---

## 1. Nguyên tắc luồng chung

| # | Quy tắc | Áp dụng |
|---|---|---|
| F-1 | **Không báo thành công trước khi server xác nhận** (`NFR-SAFE-001`, `NFR-PERF-003`) | Nút chuyển trạng thái *đang xử lý* (`loading`, vô hiệu hóa chống bấm đúp) cho tới khi có phản hồi |
| F-2 | Mọi thao tác POST quan trọng sinh **`Idempotency-Key` mới cho mỗi *ý định* của người dùng** (tái sử dụng khi *retry cùng ý định* do lỗi mạng) | `src/lib/idempotency.ts` |
| F-3 | Dữ liệu hiển thị lấy từ server mỗi khi vào màn/refocus (react-query); **không** dùng quota/trạng thái cũ để xác nhận suất | UC009 A4 |
| F-4 | Phân biệt 6 trạng thái bằng **nhãn + biểu tượng + màu** (không chỉ màu): `Đã đăng ký`, `Danh sách chờ`, `Chờ đồng bộ`, `Chờ duyệt (Pending)`, `Đã ghi nhận (Accepted)`, `Bị từ chối (Rejected)` | `NFR-QUAL-006` |
| F-5 | Ẩn nút ≠ bảo mật: UI ẩn theo vai trò nhưng **server vẫn kiểm** | `REQ-AUTH-006` |
| F-6 | Lỗi từ server hiển thị `message` tiếng Việt trong `ErrorBanner`/field; ánh xạ theo `code` (xem §11); luôn có hành động tiếp theo (Thử lại / Quay lại) | `ApiErrorException` |
| F-7 | Khi nhận `401 SESSION_REVOKED | SESSION_EXPIRED | UNAUTHENTICATED`: xóa trạng thái phiên cục bộ → `/login` kèm `returnTo`; sau đăng nhập quay về đúng trang (deep link) | Từng ghi nhận ở test evidence `TC-4.6-16` (deep link sau login) — cần xác nhận không tái diễn |
| F-8 | Thao tác hủy/xóa/hủy sự kiện/dọn dữ liệu bắt buộc qua `ConfirmDialog` nêu rõ đối tượng & hậu quả | `NFR-SAFE-003` |
| F-9 | Mọi giờ hiển thị theo `Asia/Ho_Chi_Minh` (`src/lib/time.ts`); so hạn bằng **thời gian server** | `OTH-I18N-002` |

---

## 2. Bản đồ màn hình (Screen Inventory)

### 2.1 Tổng hợp theo vai trò

| # | Màn hình | Route | Vai trò | Trạng thái | UC |
|---|---|---|---|---|---|
| A-01 | Đăng nhập | `/login` | Public | ✅ (thiếu Google, Quên MK, Lưu đăng nhập thật → S3/S2) | UC001 |
| A-02 | Đổi mật khẩu bắt buộc lần đầu | `/account/change-password` `[Đề xuất]` | Auth (`must_change_password`) | 🔲S3 | UC001 |
| A-03 | Quên / Đặt lại mật khẩu | `/forgot-password`, `/reset-password` `[Đề xuất]` | Public | 🔲S3 | `A-AUTH-08` |
| A-04 | Hồ sơ của tôi | `/me` `[Đề xuất]` | Auth | 🔲 (Figma có nav nhưng chưa có frame) | — |
| S-01 | Danh sách sự kiện (SV) | `/events` | STUDENT | ✅ | UC009 |
| S-02 | Chi tiết sự kiện + khối Đăng ký + khối Điểm danh | `/events/:id` | STUDENT | ✅ (mở rộng pools/waitlist/GPS/Evidence ở S2) | UC009–012, 015–017 |
| S-03 | Quét QR (modal/khối trong S-02) | `/events/:id` (khối `AttendanceSlot`) | STUDENT | ✅ | UC015 |
| S-04 | Điểm danh GPS | khối trong S-02 | STUDENT | 🔲S2 | UC016 |
| S-05 | Nộp minh chứng / điểm danh thay | `/events/:id/evidence` `[Đề xuất]` | STUDENT | 🔲S2 | UC017 |
| S-06 | Hàng đợi offline ("Chờ đồng bộ") | thanh/ngăn trong shell `[Đề xuất]` | STUDENT | 🔲S3 | UC019 |
| S-07 | Lịch sử điểm danh | `/history` | STUDENT | ✅ (+Evidence/Appeal ở S2) | UC021 |
| S-08 | Chi tiết hồ sơ & khiếu nại | `/history/:eventId` hoặc drawer `[Đề xuất]` | STUDENT | 🔲S2 | UC022/023 |
| S-09 | Lịch sự kiện tuần/tháng | `/calendar` `[Đề xuất, AS-03]` | Mọi vai trò đã đăng nhập | 🔲S2 | UC007 |
| S-10 | Trạng thái hạn chế đăng ký (no-show) | banner trong S-01/S-02 + `/me` | STUDENT | 🔲S3 | REQ-REG-019 |
| B-01 | Hàng chờ duyệt Evidence | `/review` `[Đề xuất]` | BCS | 🔲S2 | UC020 |
| B-02 | Chi tiết duyệt Evidence | `/review/:evidenceId` `[Đề xuất]` | BCS | 🔲S2 | UC020 |
| V-01 | Hàng khiếu nại vòng 1 | `/advisor/appeals` `[Đề xuất]` | CVHT | 🔲S2 | UC022/024 |
| V-02 | Chi tiết & quyết định khiếu nại | `/advisor/appeals/:id` `[Đề xuất]` | CVHT | 🔲S2 | UC024 |
| O-01 | Sự kiện của tôi | `/events` (cùng route, hiển thị theo vai trò) | EVENT_OWNER | ✅ | UC004 |
| O-02 | Tạo / Sửa sự kiện (form + cấu hình audience/pools/điểm danh) | `/events/new`, `/events/:id/edit` | EVENT_OWNER | ✅ (pools, GPS, Evidence ở S2) | UC004/005/013 |
| O-03 | Xem trước (Preview) | trong form hoặc `/events/:id/preview` `[Đề xuất]` | EVENT_OWNER | ✅ (API) | UC004 |
| O-04 | Bảng điều khiển sự kiện (mở/đóng cổng, hủy, danh sách đăng ký) | `/events/:id` (chế độ quản lý) | EVENT_OWNER | 🔲S2 (đã có "owner management mode" cơ bản) | UC008 |
| O-05 | Màn hình QR cho máy chiếu | `/events/:id/qr` (ngoài Layout) | EVENT_OWNER | ✅ | UC015 |
| O-06 | Hàng phúc khảo vòng 2 | `/owner/appeals` `[Đề xuất]` | EVENT_OWNER | 🔲S2 | UC023/024 |
| O-07 | Xuất dữ liệu | `/events/:id/export` `[Đề xuất]` | EVENT_OWNER, SYSTEM_ADMIN | 🔲S3 | UC027 |
| M-01 | Quản trị tài khoản & quyền | `/admin/users` `[Đề xuất]` | SYSTEM_ADMIN | 🔲S3 | UC002 |
| M-02 | Import dữ liệu nền (Khoa/Ngành/CTĐT/Lớp/SV) | `/admin/imports` `[Đề xuất]` | SYSTEM_ADMIN | 🔲S2 | UC025/026 |
| M-03 | Quản lý phân công BCS / CVHT theo lớp | `/admin/assignments` `[Đề xuất]` | SYSTEM_ADMIN | 🔲 | `bcs_class_assignment`, `advisor_class_assignment` |
| M-04 | Tra cứu nhật ký kiểm toán | `/admin/audit` `[Đề xuất]` | SYSTEM_ADMIN | 🔲S3 | UC028 |
| M-05 | Cấu hình hệ thống | `/admin/settings` `[Đề xuất]` | SYSTEM_ADMIN | 🔲 (Figma có nav, chưa có frame) | NFR-QUAL-011 |
| G-01 | 404 / Không có quyền | `*` → hiện `Navigate to "/"`; **S2:** trang 403/404 rõ ràng `[Đề xuất]` | — | ✅/🔲 | — |

> **Lưu ý khoảng trống Figma** (đã ghi nhận trong repo): Figma chưa có nút Google SSO, "Quên mật khẩu?", màn Logout/Session timeout, chuyển vai trò, `Hồ sơ của tôi`, `Xuất dữ liệu`, `Cấu hình hệ thống`; cụm CRUD Khoa/Ngành/Lớp + Import SV cần chuyển từ nhánh Owner sang **SYSTEM_ADMIN** (`D-3`). Cần người phụ trách UI cập nhật tay Figma.

### 2.2 Điều hướng chính (Sidebar — `Layout.tsx`)

Cấu trúc hiện có: thẻ vai trò (Ban tổ chức / Sinh viên) + nhóm **SỰ KIỆN** (`Sự kiện` / `Sự kiện của tôi`, `Tạo sự kiện mới` cho Owner) + nhóm **CÁ NHÂN** (`Lịch sử điểm danh` cho SV). Nhãn vai trò: `Sinh viên`, `Ban tổ chức`, `Ban cán sự`, `Quản trị hệ thống` (cần thêm `Cố vấn học tập`).

Mục tiêu sau S2–S3 (`[Đề xuất]`):

| Nhóm | Mục | Hiển thị khi có vai trò |
|---|---|---|
| SỰ KIỆN | Sự kiện · Lịch · (Owner) Sự kiện của tôi, Tạo sự kiện | STUDENT, EVENT_OWNER (Lịch: tất cả) |
| CÁ NHÂN | Lịch sử điểm danh · Khiếu nại của tôi · Hồ sơ của tôi | STUDENT |
| DUYỆT | Duyệt minh chứng | BCS |
| KHIẾU NẠI | Khiếu nại vòng 1 | CVHT · Phúc khảo vòng 2: EVENT_OWNER |
| BÁO CÁO | Xuất dữ liệu | EVENT_OWNER, SYSTEM_ADMIN |
| QUẢN TRỊ | Tài khoản & quyền · Import dữ liệu · Phân công lớp · Nhật ký kiểm toán · Cấu hình | SYSTEM_ADMIN |

- **Người nhiều vai trò** `[Assumption AS-04]`: bộ chuyển vai trò ở đầu sidebar; vai trò đang chọn quyết định menu nhưng **không** nới quyền server.
- **Mobile (< 640 px):** sidebar thành drawer (đã có, đóng bằng `Esc`); nút **Đăng xuất** phải có trong drawer (Figma còn thiếu — `D-10`).
- Route guard: `RequireRole` (đã có) ⇒ chưa đăng nhập về `/login`; sai vai trò ⇒ về `/` (hoặc 403 ở S2).

---

## 3. Luồng xác thực (UC001–003)

```mermaid
flowchart TD
    START([Mở app / vào trang cần đăng nhập]) --> HAS{Có phiên hợp lệ?}
    HAS -- Có --> HOME[Vào /events]
    HAS -- Không --> LOGIN[/login/]
    LOGIN --> CH{Chọn cách đăng nhập}
    CH -- "MSSV/username + mật khẩu" --> VAL{"Validate client\n5–50 ký tự [A-Za-z0-9._], MK 8–64"}
    VAL -- Sai --> FERR[Lỗi tại field, không gọi API]
    VAL -- Đúng --> API1["POST /auth/login"]
    API1 -- 200 --> MC{"must_change_password?"}
    MC -- Có --> CHG[/account/change-password/] --> HOME
    MC -- Không --> HOME
    API1 -- "401 INVALID_CREDENTIALS" --> GEN["Thông báo chung: Mã đăng nhập và/hoặc mật khẩu chưa đúng"]
    API1 -- "403 FORBIDDEN (khóa quản trị)" --> LOCKED["Tài khoản đã bị vô hiệu hóa — liên hệ quản trị"]
    API1 -- "Khóa 15 phút (5 sai)" --> TEMP["Thông báo chung: tạm khóa — thử lại sau; KHÔNG tiết lộ tài khoản tồn tại"]
    CH -- "Đăng nhập Google QNU (S3)" --> GOO[Chuyển sang Google OAuth] --> GOK{Kết quả}
    GOK -- Hủy/đóng cửa sổ/mất kết nối --> LOGIN2["Quay lại /login, thông báo: xác thực bị hủy"]
    GOK -- "Email ngoài domain" --> E1["OAUTH_DOMAIN_NOT_ALLOWED: chỉ chấp nhận email do Trường cấp"]
    GOK -- "Chưa được cấp tài khoản" --> E2["OAUTH_ACCOUNT_NOT_PROVISIONED"]
    GOK -- "Xung đột google_sub" --> E3["OAUTH_IDENTITY_MISMATCH"]
    GOK -- OK --> HOME
    HOME --> LOGOUT{Bấm Đăng xuất?}
    LOGOUT -- Có --> CF[ConfirmDialog] --> API2["POST /auth/logout (204)"] --> LOGIN
```

**Quy tắc & hành vi nút (`/login`):**

| Phần tử | Hành vi |
|---|---|
| Ô *Mã đăng nhập* | trim khoảng trắng; lỗi định dạng hiện dưới field |
| Ô *Mật khẩu* | nút hiện/ẩn; không autofill lộ ra log |
| Checkbox *Lưu đăng nhập* | **S1:** phiên 8h trong `sessionStorage`; **S2/S3:** bật ⇒ Refresh Cookie 7 ngày (HttpOnly) |
| Nút **Đăng nhập** | `loading` + khóa form trong lúc chờ; thành công ⇒ `returnTo` hoặc `/events` |
| Nút **Đăng nhập với Google (Email QNU)** 🔲S3 | chuyển hướng OAuth; sau callback nhận phiên |
| Liên kết **Quên mật khẩu?** 🔲S3 | → `/forgot-password` (gửi liên kết qua email QNU) |

**Không có đăng ký tự do (sign-up).** Tài khoản do **SYSTEM_ADMIN cấp**: sinh viên qua Import CSV (mật khẩu tạm/activation token 1 lần + `must_change_password`), quản trị qua màn M-01. Màn *login* **không** có liên kết "Đăng ký".

**Hết phiên:** `401` ⇒ banner/Toast "Phiên đã hết hạn — vui lòng đăng nhập lại" (`SESSION_EXPIRED`) hoặc "Phiên đã bị thu hồi" (`SESSION_REVOKED`) ⇒ `/login?returnTo=…`.

**Đăng xuất mất mạng (UC003 A2):** xóa trạng thái cục bộ, báo "Chưa xác nhận việc kết thúc phiên trên máy chủ" — không tuyên bố thu hồi thành công.

---

## 4. Hành trình Sinh viên (Student)

### 4.1 Tổng quan hành trình

```mermaid
flowchart LR
    A[Đăng nhập] --> B[Danh sách sự kiện]
    B --> C[Chi tiết sự kiện]
    C --> D{Đăng ký}
    D -- "còn suất" --> E[Registered]
    D -- "hết suất" --> F[Waiting List]
    F -- "có suất giải phóng (tự đôn)" --> E
    E --> G{Đến cửa sổ điểm danh}
    G --> H[Điểm danh QR / GPS / Evidence]
    H -- ACCEPTED --> I[Lịch sử: Đã ghi nhận]
    H -- "Evidence: Pending" --> J[BCS duyệt] --> I
    H -- "Bị từ chối / vắng" --> K[Khiếu nại vòng 1 → vòng 2]
    E -- "Không tham gia" --> L[No-show: cấm đăng ký 7 ngày]
    L --> K
    K -- "Chấp nhận" --> I
```

### 4.2 Danh sách & tìm kiếm sự kiện (S-01 `/events`) ✅

| Phần tử | Hành vi |
|---|---|
| Ô tìm kiếm `q` | debounce; gọi `GET /events?q=` |
| Bộ lọc `activityType`, `page` | cập nhật query-string (deep link được) |
| Thẻ sự kiện | tên, thời gian, địa điểm, `remainingQuota`, badge trạng thái đăng ký; bấm ⇒ `/events/:id` |
| **Trạng thái rỗng** | "Không có sự kiện phù hợp" (`REQ-REG-003`) + nút *Xóa bộ lọc* |
| **Đang tải** | skeleton/placeholder; **không** nhấp nháy dữ liệu cũ |
| **Lỗi** | `ErrorBanner` + nút *Thử lại* (test evidence `TC-4.3-23` từng ghi nhận thiếu phân trang/500 — phải kiểm tra lại, không giả định đã sửa) |
| Banner ban no-show 🔲S3 | "Bạn đang bị hạn chế đăng ký đến {thời điểm}" (`REG-006/019`) kèm liên kết khiếu nại |

### 4.3 Chi tiết sự kiện & Đăng ký (S-02 `/events/:id`) ✅ → mở rộng S2

Hiển thị: tên, mô tả, thời gian, địa điểm, **audience** (`audienceClasses`), điều kiện, hạn đăng ký, trạng thái sự kiện, quota (`remainingQuota`), phí/đơn vị tổ chức (nếu có), `eligible`, trạng thái cá nhân.

**Khối Đăng ký (`RegistrationSlot`) — bảng trạng thái nút:**

| Điều kiện (server tính) | Nút chính | Ghi chú / nhãn |
|---|---|---|
| Chưa đăng ký, `registrationOpen`, `eligible`, còn suất | **Đăng ký** | Bấm ⇒ `POST /registrations` (loading, khóa nút) |
| Chưa đăng ký, hết suất ở pool, còn mở đăng ký | **Đăng ký vào danh sách chờ** 🔲S2 | Có chú thích "Bạn chưa có suất chính thức" |
| `REGISTERED`, trước `startAt − 12h` | **Hủy đăng ký** (outline/danger) | → ConfirmDialog |
| `REGISTERED`, tại/sau `startAt − 12h` | Nút hủy **vô hiệu + giải thích** "Đã quá hạn hủy (trước giờ bắt đầu 12 giờ)" | Server vẫn chặn `409 CANCELLATION_CUTOFF_PASSED` |
| `WAITING_LIST` | Hiển thị **"Thứ tự chờ #n"** + nút **Rút khỏi danh sách chờ** | Miễn mốc 12h (`D-5`) |
| `CANCELLED`, còn hạn & không ban | **Đăng ký lại** | `D-5` |
| Ngoài audience | Nút vô hiệu + "Sự kiện không dành cho lớp của bạn" | `403 NOT_IN_AUDIENCE` nếu gọi tay |
| Hết hạn / đóng sớm | "Đã đóng đăng ký" | `REGISTRATION_CLOSED` |
| Sự kiện `CANCELLED` | Banner "Sự kiện đã hủy — {lý do}", **không** có thao tác đăng ký | `UC007 A3` |
| Đang bị ban no-show | Nút vô hiệu + hạn ban | `STUDENT_PENALIZED` |

**Luồng đăng ký:**

```mermaid
sequenceDiagram
    actor SV as Sinh viên
    participant FE
    participant BE
    SV->>FE: Bấm Đăng ký
    FE->>FE: Sinh Idempotency-Key, khóa nút, hiện loading
    FE->>BE: POST /events/{id}/registrations
    alt Hợp lệ & còn suất mọi pool
        BE-->>FE: 201 {status: REGISTERED}
        FE-->>SV: Toast "Đăng ký thành công" + badge Đã đăng ký
    else Hết suất nhưng đủ điều kiện
        BE-->>FE: 201 {status: WAITING_LIST, waitOrder}
        FE-->>SV: "Bạn đang trong danh sách chờ #n — CHƯA có suất chính thức"
    else Đã đăng ký/đang chờ (double-click, F5)
        BE-->>FE: 200 {alreadyRegistered: true}
        FE-->>SV: Hiện trạng thái hiện tại, không thông báo lỗi
    else Từ chối
        BE-->>FE: 403 NOT_IN_AUDIENCE / STUDENT_PENALIZED · 409 REGISTRATION_CLOSED / EVENT_NOT_PUBLISHED
        FE-->>SV: ErrorBanner với lý do + hành động
    end
```

### 4.4 Điểm danh (khối `AttendanceSlot` trong S-02) ✅ QR → mở rộng S2/S3

Phương thức do sự kiện cấu hình (`attendanceMethod`); khối chỉ hiện **một** cơ chế chính.

**Điều kiện hiển thị khối:** `attendanceOpen` (server tính) ∧ trạng thái `REGISTERED`. Trước/sau cửa sổ ⇒ thông báo "Chưa mở điểm danh" / "Đã đóng điểm danh" (`ATTENDANCE_NOT_OPEN`). Chưa đăng ký ⇒ "Bạn chưa có suất chính thức" (`NOT_REGISTERED`).

```mermaid
flowchart TD
    S([Mở khối điểm danh]) --> R["GET /attendance/me\n(khôi phục: status, attemptCount, remainingAttempts, canRetry)"]
    R --> ST{status}
    ST -- ACCEPTED --> OKV["Hiện 'Đã điểm danh lúc hh:mm' — không còn nút quét"]
    ST -- "canRetry = false (hết 3 lượt)" --> LIM["Hiện 'Đã hết lượt thử' + gợi ý nộp ảnh minh chứng / liên hệ BTC"]
    ST -- "chưa / còn lượt" --> M{Cơ chế}
    M -- DYNAMIC_QR --> Q1[Bấm 'Quét mã QR'] --> Q2[Xin quyền camera] --> Q3[Quét → token] --> Q4["POST /attendance/qr + Idempotency-Key"]
    M -- GPS --> G1[Bấm 'Điểm danh bằng vị trí'] --> G2["Giải thích mục đích & phạm vi dữ liệu"] --> G3[Xin quyền vị trí] --> G4["POST /attendance/gps {lat,lng,accuracy}"]
    M -- EVIDENCE --> E1[Mở màn nộp minh chứng S-05]
    Q4 --> RES
    G4 --> RES
    RES{Kết quả}
    RES -- 200 ACCEPTED --> OKV
    RES -- "422 QR_* / GPS_OUT_OF_RANGE (counted)" --> RE["Hiện lý do + 'Lượt gửi xác nhận: n/3' + nút Quét lại nếu canRetry"]
    RES -- "409 ATTEMPT_LIMIT_REACHED" --> LIM
    RES -- "409 ALREADY_CHECKED_IN" --> OKV
    RES -- "mất mạng (QR/GPS)" --> OFF["Lưu hàng đợi offline → 'Chờ đồng bộ' (S3)"]
```

**Hành vi nút/trạng thái điểm danh QR:**

| Tình huống | UI |
|---|---|
| Từ chối quyền camera | Thông báo cách bật lại + nút *Thử lại*; **không** tính lượt |
| Quét thành công, đang gửi | Khóa nút quét, spinner; giữ **cùng `Idempotency-Key`** nếu retry do lỗi mạng |
| `QR_EXPIRED` | "Mã đã hết hạn — hãy quét lại mã đang hiển thị" + đếm lượt |
| `QR_WRONG_EVENT` | "Mã không thuộc sự kiện này" |
| `QR_BAD_SIGNATURE`/`QR_MALFORMED`/`QR_FROM_FUTURE` | Thông báo chung "Mã QR không hợp lệ" (không lộ chi tiết kỹ thuật) |
| Lỗi tiền điều kiện (`EVENT_NOT_PUBLISHED`, `ATTENDANCE_NOT_OPEN`, `NOT_REGISTERED`) | Thông báo rõ, `details` rỗng, **không** trừ lượt |
| Tải lại trang (F5) | Gọi `GET /attendance/me` để khôi phục (đã sửa ở `QE-98`) |
| Cho phép dừng | Luôn có nút *Dừng quét / Quay lại* (`NFR-SAFE-007`) |

**Điểm danh GPS 🔲S2:** trước khi xin quyền, hiển thị mục đích, ai được xem, thời hạn lưu (`NFR-SEC-011`). Trạng thái: *Đang lấy vị trí…* → *Đang xác thực…* → kết quả. Từ chối quyền/không lấy được GPS ⇒ thông báo + hướng dẫn, không ghi Accepted, không ép chia sẻ liên tục. Ngoài bán kính ⇒ "Bạn đang cách địa điểm khoảng X m (cho phép Y m)" — `[Assumption]` hiển thị khoảng cách chỉ khi server trả trong `details`; **không** điều hướng SV tới vị trí nguy hiểm.

### 4.5 Nộp minh chứng & điểm danh thay (S-05) 🔲S2

```mermaid
flowchart TD
    A[Mở 'Nộp minh chứng'] --> B{Loại}
    B -- "Cho chính tôi" --> C[Chọn/chụp ảnh]
    B -- "Điểm danh thay cho bạn (Proxy)" --> P1["Nhập MSSV người được điểm danh (A)"] --> P2["Ảnh phải thể hiện khuôn mặt CẢ HAI"] --> C
    C --> V{"Validate client: JPEG/PNG, < 5 MB"}
    V -- Sai --> VE["Báo lỗi tại field, không upload"]
    V -- Đúng --> N["Hiện thông báo quyền riêng tư (mục đích, ai xem, thời hạn lưu)"] --> U["POST multipart + Idempotency-Key"]
    U -- 201/200 --> PD["Trạng thái PENDING: 'Đã nộp — chờ Ban cán sự duyệt' (KHÔNG phải Accepted)"]
    U -- "422 INVALID_EVIDENCE_FILE" --> IE["Ảnh không hợp lệ (sai định dạng/quá 5 MB/lỗi) — không tạo Pending, không trừ lượt"]
    U -- "Quá evidence_deadline" --> DL["Đã quá hạn nộp minh chứng"]
    U -- "mất mạng" --> OFF["Lưu hàng đợi offline 'Chờ đồng bộ' (S3)"]
    PD --> RV{BCS quyết định}
    RV -- Approve --> ACC[ACCEPTED]
    RV -- "Reject (lý do ≤255)" --> REJ["REJECTED — hiện lý do; cho phép Khiếu nại"]
    PD -.->|"nếu sau đó QR/GPS ACCEPTED"| SUP["REJECTED (SUPERSEDED_BY_ACCEPTED)"]
```

Màn hiển thị trạng thái Evidence của chính SV + lý do bị từ chối (`REQ-ATT-011`); yêu cầu xem ảnh người khác ⇒ `403/404`.

### 4.6 Hàng đợi offline (S-06) 🔲S3

```mermaid
stateDiagram-v2
    [*] --> SAVING : Mất mạng khi điểm danh
    SAVING --> PENDING_SYNC : ghi IndexedDB thành công
    SAVING --> FAILED_LOCAL : ghi thất bại (ATT-020)
    FAILED_LOCAL --> [*] : "Chưa lưu thành công" — KHÔNG hiện Chờ đồng bộ
    PENDING_SYNC --> SYNCING : online + phiên hợp lệ (bắt đầu ≤10s)
    SYNCING --> SYNCED : server ACCEPTED (OFFLINE_QR/OFFLINE_GPS)
    SYNCING --> SYNCED_PENDING : Evidence → PENDING
    SYNCING --> REJECTED_SERVER : sửa đổi / token sai / quá 24h (422 OFFLINE_SYNC_WINDOW_EXPIRED)
    REJECTED_SERVER --> [*] : hiện lý do, lưu kết quả
    SYNCED --> [*]
    SYNCED_PENDING --> [*]
```

- Thanh trạng thái trong shell: "Có **n** mục chờ đồng bộ" + nút *Đồng bộ ngay*; mỗi mục hiện sự kiện, phương thức, trạng thái.
- Hàng đợi **gắn theo tài khoản**; đăng xuất/đổi tài khoản không lẫn mục của người khác.
- Hiển thị "Chờ đồng bộ" **không** đồng nghĩa Accepted (`NFR-SAFE-001`). Mục bị từ chối ⇒ nêu lý do, **không** báo thành công.
- **Không** có chức năng "tải trước mã QR" (`D-6`).

### 4.7 Lịch sử & Khiếu nại (S-07, S-08) ✅ → mở rộng S2

**Lịch sử `/history`:** bảng/thẻ có bộ lọc `academicYear`, `semester`, `attendanceStatus`, `upcoming`, `activityType`; phân trang; mỗi dòng hiển thị **hai badge riêng**: *Trạng thái đăng ký* và *Trạng thái điểm danh* (`NOT_CHECKED_IN`, `PENDING`, `ACCEPTED`, `REJECTED`, `Chờ đồng bộ`), phương thức, thời điểm ghi nhận/nộp, lý do từ chối.

| Trạng thái màn | Hiển thị |
|---|---|
| Rỗng | "Bạn chưa có hoạt động nào" (`REV-008`) |
| Lỗi tải | `ErrorBanner` + **nút Thử lại** *(test evidence `TC-4.6-06` từng ghi nhận thiếu nút retry)* |
| Tải lại trang | Phải **không crash** *(test evidence `TC-4.6-01/02/05` từng ghi nhận `HistoryPage TypeError` khi reload; `TC-4.6-13` crash ở 320 px — xác nhận đã sửa trước khi mở rộng)* |

**Khiếu nại:**

```mermaid
stateDiagram-v2
    [*] --> R1_PENDING : SV gửi khiếu nại vòng 1 (≤5 ngày từ T0; chứng minh tham gia → CVHT)
    [*] --> OWNER_DIRECT : SV gửi NO_SHOW_WAIVER (tuyến thẳng 1 vòng → EVENT_OWNER)
    R1_PENDING --> R1_ACCEPTED : CVHT chấp nhận (tự gỡ No-show + báo Owner)
    R1_PENDING --> R1_REJECTED : CVHT bác (kèm lý do)
    R1_ACCEPTED --> [*]
    R1_REJECTED --> R2_PENDING : SV gửi phúc khảo (≤3 ngày từ R1, ≤30 ngày từ T0)
    R2_PENDING --> R2_ACCEPTED : EVENT_OWNER chấp nhận (quyết định cuối)
    R2_PENDING --> R2_REJECTED : EVENT_OWNER bác (quyết định cuối)
    OWNER_DIRECT --> R2_ACCEPTED : EVENT_OWNER chấp nhận miễn phạt
    OWNER_DIRECT --> R2_REJECTED : EVENT_OWNER từ chối miễn phạt
    R1_PENDING --> EXPIRED : quá hạn
    R1_REJECTED --> EXPIRED : quá hạn vòng 2 / trần 30 ngày
    OWNER_DIRECT --> EXPIRED : quá hạn
    R2_ACCEPTED --> [*]
    R2_REJECTED --> [*]
    EXPIRED --> [*]
```

| Nút | Điều kiện hiển thị | Hành vi |
|---|---|---|
| **Gửi khiếu nại** | Dòng lịch sử đủ điều kiện (`ATTENDANCE_MISSING`/`EVIDENCE_REJECTED`/`GPS_OR_QR_ERROR`/`NO_SHOW_WAIVER`/`OTHER`) ∧ còn hạn ∧ chưa có vòng 1 | Form: loại đơn (`category`), lý do (bắt buộc), tệp bổ sung tùy chọn → `POST /events/{id}/appeals` |
| **Phúc khảo (vòng 2)** | Vòng 1 thuộc nhóm chứng minh có tham gia đã do CVHT `REJECTED` ∧ chưa có vòng 2 ∧ còn hạn (`NO_SHOW_WAIVER` không có vòng 2) | `POST /appeals/{id}/escalate` |
| Theo dõi | Luôn | Hiện vòng, lý do đã gửi, thời điểm, trạng thái, quyết định & lý do công bố, **hạn còn lại** |
| Lỗi | Thiếu lý do / quá hạn / ngoài điều kiện | `VALIDATION_FAILED` hoặc thông báo hạn; **không** cho gửi |

### 4.8 Lịch (S-09) 🔲S2

Chọn **Tuần/Tháng** + khoảng thời gian; hiển thị tên, giờ, địa điểm, badge; bấm ⇒ chi tiết (`UC009`). Rỗng ⇒ "Không có sự kiện trong khoảng này"; khoảng ngày sai (`from > to`) ⇒ yêu cầu chỉnh; sự kiện `CANCELLED` có dấu hiệu rõ, không có nút đăng ký. Phạm vi theo vai trò (PRD US-15).

---

## 5. Hành trình Ban tổ chức (EVENT_OWNER)

### 5.1 Vòng đời sự kiện

```mermaid
stateDiagram-v2
    [*] --> DRAFT : POST /events (kiểm tra hợp lệ)
    DRAFT --> DRAFT : PUT /events/{id} (kèm version; đổi nội dung ⇒ hủy xác nhận preview)
    DRAFT --> PREVIEWED : GET /preview (previewed_version = version)
    PREVIEWED --> DRAFT : sửa nội dung ⇒ PREVIEW_OUTDATED
    PREVIEWED --> PUBLISHED : POST /publish {confirm, previewVersion}
    DRAFT --> [*] : Xóa Draft (ConfirmDialog)
    PUBLISHED --> PUBLISHED : sửa theo chính sách (title/description/quota)
    PUBLISHED --> CANCELLED : POST /cancel (lý do 10–500)
    CANCELLED --> [*]
    note right of PUBLISHED
      Hai cổng độc lập (không phải trạng thái sự kiện):
      reg_status OPEN/CLOSED, att_status OPEN/CLOSED
      điều khiển bằng PATCH /state
    end note
```

### 5.2 Tạo / sửa sự kiện (O-02) ✅ → S2

Form nhiều khối (nên chia bước/section, lưu nháp được):

| Khối | Trường | Kiểm tra (client **và** server) |
|---|---|---|
| Thông tin cơ bản | Tên, mô tả, địa điểm, loại hoạt động, điểm | Tên theo §10.2 PRD (C-1); địa điểm ≤ 300; `activityPoints ≥ 0` |
| Thời gian | `startAt`, `endAt`, `registrationDeadline`, `attendanceOpenAt`, `attendanceCloseAt` | `startAt < endAt`; `attendanceOpenAt < attendanceCloseAt`; `registrationDeadline ≤ attendanceCloseAt` |
| Đối tượng & quota | Audience (lớp/khoa/khóa), `quotaTotal`, bảng **pools** (scope, capacity, priority, allow_overflow, is_mandatory, reserved_until) 🔲S2 | `capacity ≥ 1`; `Σ capacity ≤ quotaTotal`; mandatory ⇒ `allow_overflow=false`; `scopeRef` LOP ∈ audience; lỗi hiện **tại đúng dòng pool** |
| Điểm danh | Cơ chế (QR / GPS / Evidence) | QR: 10s/3s mặc định; GPS 🔲S2: tâm (nhập tay hoặc chọn trên bản đồ `[Assumption]`), bán kính 10–500 (mặc định 50), cửa sổ; Evidence 🔲S2: `evidence_deadline ≥ attendanceCloseAt` (gợi ý +24h) |
| Tùy chọn | Banner, đơn vị hiển thị, điều kiện, phí | Có thể trống; giá trị nhập phải hợp lệ |

| Nút | Hành vi |
|---|---|
| **Lưu nháp** | `POST`/`PUT` (kèm `version`); lỗi `VERSION_CONFLICT` ⇒ hộp thoại "Sự kiện đã được người khác cập nhật" + *Tải bản mới* (không ghi đè) |
| **Xem trước** | `GET /preview`; hiển thị đúng góc nhìn SV, **đánh dấu rõ "Bản xem trước"**, chỉ ra cấu hình thiếu; rời trang mà không xuất bản ⇒ giữ Draft |
| **Xuất bản** | ConfirmDialog; `POST /publish`; `PREVIEW_REQUIRED/OUTDATED` ⇒ yêu cầu xem trước lại; lặp ⇒ trả trạng thái hiện tại; thành công ⇒ Toast + sang chi tiết |
| **Xóa nháp** | Chỉ Draft chưa đăng ký; ConfirmDialog; không xác nhận ⇒ giữ nguyên |

**Sửa sau khi publish** (`A-EVT-01`): các trường bị khóa (giờ/địa điểm/audience) ở trạng thái **chỉ đọc kèm chú thích lý do** khi đã có đăng ký; chỉ cho sửa `title`, `description`, `quota_total`/capacity (≥ `used`). Giảm dưới `used` ⇒ lỗi tại field. Tăng sức chứa ⇒ thông báo "Hệ thống sẽ tự đôn danh sách chờ".

### 5.3 Bảng điều khiển sự kiện (O-04) 🔲S2

| Nút / Khu vực | Hành vi |
|---|---|
| **Mở đăng ký / Đóng đăng ký** | `PATCH /state {action: OPEN_REG|CLOSE_REG}`; kiểm trạng thái & thời gian; đóng **giữ** hồ sơ Registered/Waiting List |
| **Mở điểm danh / Đóng điểm danh** | `OPEN_ATT\|CLOSE_ATT\|AUTO_ATT` (`OPEN_ATT`/`AUTO_ATT` chỉ hợp lệ trong `[attendance_open_at, attendance_close_at]`); đóng giữ Accepted/Pending; offline xử lý theo cửa sổ 24h (`A-EVT-04`) |
| **Hiển thị QR** | Mở `/events/:id/qr` (tab mới/toàn màn hình) |
| **Hủy sự kiện** | Form lý do 10–500 ký tự (đếm ký tự) + ConfirmDialog nêu "sẽ thông báo tới N sinh viên"; `POST /cancel`; thành công ⇒ trạng thái `CANCELLED` |
| **Danh sách đăng ký / chờ / điểm danh** | Bảng có tìm kiếm, tổng quan quota theo từng **pool** (used/capacity) |
| **Xuất dữ liệu** 🔲S3 | → O-07 |

Lặp lại một thao tác đã thành công ⇒ giao diện hiển thị trạng thái hiện tại, **không** lỗi.

### 5.4 Màn QR (O-05 `/events/:id/qr`) ✅

Toàn màn hình, mã QR lớn tự đổi mỗi 10 s theo `GET /qr` (`serverTime`, `validUntil`), đếm ngược; chỉ Owner; ngoài khung cửa sổ điểm danh ⇒ thông báo. Mất mạng ⇒ giữ mã cuối + cảnh báo "Mất kết nối — mã có thể hết hạn".

### 5.5 Phúc khảo vòng 2 & `NO_SHOW_WAIVER` (O-06) 🔲S2

Hàng đợi hồ sơ thuộc sự kiện của mình (`assigned_role = 'EVENT_OWNER'`), bao gồm **phúc khảo Vòng 2** (chứng minh tham gia) và **đơn `NO_SHOW_WAIVER` Vòng 1 tuyến thẳng** (`A-REV-02`); xem chi tiết đầy đủ (sự kiện, đăng ký, điểm danh, minh chứng, lịch sử vòng 1 nếu có, **hạn còn lại**); nút **Chấp nhận / Bác** + ô lý do bắt buộc; chấp nhận ⇒ cập nhật attendance & gỡ/điều chỉnh `student_restrictions` trong một giao dịch; đã quyết ⇒ hiển thị kết quả, không cho đổi.

---

## 6. Hành trình BCS & CVHT

### 6.1 BCS — Duyệt minh chứng (B-01/B-02) 🔲S2

```mermaid
flowchart TD
    L["B-01: Danh sách hồ sơ PENDING của lớp được giao\n(lọc theo sự kiện / SV)"] --> D["B-02: Chi tiết"]
    D --> I["Hiển thị: họ tên SV, sự kiện, ảnh, thời điểm nộp,\nnhãn Proxy (SV A được điểm danh · SV B nộp thay)"]
    I --> ACT{Quyết định}
    ACT -- Approve --> AP["POST approve → ACCEPTED; SV thấy kết quả mới"]
    ACT -- Reject --> RJ["Bắt buộc lý do (1–255 ký tự)"] --> RP["POST reject → REJECTED; công bố lý do cho SV"]
    AP --> DONE
    RP --> DONE
    ACT -- "Đã có người quyết định" --> CF["Hiển thị kết quả đã có / thông báo xung đột (REV-006)"]
    DONE([Quay lại danh sách])
```

- Ảnh tải qua BE có kiểm quyền; không có URL công khai; không cho phép tải về/ cache (`Cache-Control: private, no-store`).
- Hồ sơ đã `ACCEPTED/REJECTED` ⇒ nút duyệt **bị ẩn/vô hiệu**; thử gọi tay ⇒ từ chối (state machine, `REV-005`).
- Rỗng ⇒ "Không còn hồ sơ chờ duyệt". Lớp ngoài phạm vi ⇒ `403`.

### 6.2 CVHT — Khiếu nại vòng 1 (V-01/V-02) 🔲S2

Danh sách khiếu nại Vòng 1 thuộc **lớp cố vấn** (`assigned_role = 'CVHT'`, không bao gồm `NO_SHOW_WAIVER`), sắp theo hạn gần nhất, hiển thị **hạn còn lại**; chi tiết như O-06; **Chấp nhận / Bác** + lý do bắt buộc. Nếu **Chấp nhận**, hệ thống tự động cập nhật `attendances`→`ACCEPTED`, gỡ `student_restrictions` của sự kiện đó kèm audit và thông báo `EVENT_OWNER` (`A-REV-02`). Quá SLA nội bộ ⇒ **chỉ cảnh báo** (badge "Sắp/đã quá hạn"), **không** tự duyệt/từ chối.

---

## 7. Hành trình Quản trị hệ thống (SYSTEM_ADMIN)

### 7.1 Quản trị tài khoản & quyền (M-01) 🔲S3

| Thao tác | Luồng |
|---|---|
| Tìm tài khoản | Ô tìm theo MSSV/email/tên → bảng: trạng thái, vai trò, phạm vi, người & thời điểm thay đổi gần nhất (`REQ-AUTH-012`) |
| **Cấp quyền Admin/Event Owner** | Chọn `GRANT_ADMIN` + `unit_id` (bắt buộc) + **lý do** → ConfirmDialog → áp dụng; thiếu/sai phạm vi ⇒ từ chối, không đổi |
| **Khóa / Mở khóa** | `LOCK`/`UNLOCK` + lý do; hiệu lực **tức thì** kể cả phiên cũ; hiển thị "Đã thu hồi N phiên" |
| **Thu hồi quyền** | `REVOKE_ADMIN` + lý do; không tự khôi phục khi đăng nhập lại |
| Kết quả | Thành công ⇒ cập nhật trạng thái + ghi `audit_logs` (ai, đích, hành động, phạm vi, lúc, kết quả); bị từ chối cũng ghi audit |

### 7.2 Import dữ liệu nền (M-02) 🔲S2

```mermaid
flowchart TD
    A["Chọn loại dữ liệu\n(Khoa · Ngành · CTĐT · Lớp · Sinh viên)"] --> B[Tải tệp mẫu / chọn tệp CSV-Excel]
    B --> C{"Kiểm tra cấp tệp\n(định dạng, kích thước, cột tối thiểu)"}
    C -- "Lỗi" --> CE["Từ chối CẢ TỆP — hiện lỗi cấp tệp (FILE_*), dữ liệu cũ giữ nguyên"]
    C -- OK --> D["Gửi + hiển thị tiến độ"]
    D --> E["Báo cáo: tổng dòng · tạo mới · cập nhật · không đổi · lỗi"]
    E --> F["Bảng lỗi từng dòng: số dòng, trường, lý do (ROW_*) + nút Tải báo cáo lỗi"]
    E --> G["Dòng hợp lệ ĐÃ được nhập; dòng lỗi bị bỏ qua"]
```

- Thứ tự import nên là **Khoa → Ngành → CTĐT → Lớp → Sinh viên** (quan hệ cha–con); nhưng cha/con cùng tệp thì thứ tự dòng **không** gây lỗi (`DATA-009`).
- Tùy chọn **`allowClassTransfer`** mặc định **tắt**; bật phải xác nhận rõ + audit.
- Sau import sinh viên: hiển thị cách cấp mật khẩu tạm/activation token (không in mật khẩu ra log/UI công khai — `R7`).
- Tác vụ dài (3.000 dòng ≤ 60 s `[Đề xuất]`): hiển thị trạng thái/tiến độ, không treo màn.

### 7.3 Nhật ký kiểm toán (M-04) 🔲S3

Bộ lọc: thời gian, người thực hiện, hành động, đối tượng, kết quả (`SUCCESS|REJECTED|DENIED`); bảng phân trang; chi tiết hiển thị `before/after`; **chỉ đọc** (không sửa/xóa). Rỗng ⇒ "Không có bản ghi phù hợp".

### 7.4 Xuất dữ liệu (O-07) 🔲S3

Chọn sự kiện (trong phạm vi) → bộ lọc → định dạng **CSV (UTF-8) / Excel** → *Tạo tệp*. Tập rỗng ⇒ thông báo rõ theo chính sách (`TBD-DATA-02` còn Open). Không chứa ảnh/URL Evidence. Tệp trên 3.000 dòng hiển thị tiến độ.

---

## 8. Bản đồ chuyển trạng thái (nguồn cho UI badge)

| Trục | Giá trị | Badge hiện có (`StatusBadge`) |
|---|---|---|
| **Event** | `DRAFT` · `PUBLISHED` · `CANCELLED` | Bản nháp · Đã công bố · Đã hủy ✅ |
| **Registration** | `REGISTERED` · `WAITING_LIST` · `CANCELLED` · `NO_SHOW` | Đã đăng ký · Danh sách chờ · (Đã hủy) · Vắng mặt (no-show) ✅ |
| **Attendance** | `PENDING` · `ACCEPTED` · `REJECTED` (+ `NOT_CHECKED_IN` ở view lịch sử) | `ACCEPTED`, `NOT_CHECKED_IN` ✅; **cần thêm `PENDING`, `REJECTED`, `Chờ đồng bộ`, `Appealed` 🔲S2** |
| **Account** | `ACTIVE` · `LOCKED` | ✅ |
| **Appeal** | `PENDING` · `ACCEPTED` · `REJECTED` · `EXPIRED` theo vòng | 🔲S2 |
| **Offline item** | `PENDING_SYNC` · `SYNCED` · `REJECTED_SERVER` | 🔲S3 |

> `Registered` ≠ `Accepted`; `Pending` ≠ `Chờ đồng bộ`; `Appealed` **không** đồng nghĩa `Accepted` (OTH-DATA-002).

---

## 9. Thông báo (Notification)

| Sự kiện | Người nhận | Nội dung chính | Kênh |
|---|---|---|---|
| Sự kiện bị hủy | SV `REGISTERED`/`WAITING_LIST` | Tiêu đề sự kiện + lý do hủy | Trong ứng dụng `[Assumption AS-02]` |
| Được đôn từ Waiting List | SV được đôn | "Bạn đã có suất chính thức" | Trong ứng dụng |
| Evidence được duyệt/từ chối | SV | Kết quả + lý do | Trong ứng dụng |
| Khiếu nại có quyết định | SV | Quyết định + lý do công bố (chỉ thông tin trong quyền xem) | Trong ứng dụng |
| Bị áp chế tài no-show | SV | Hạn đến khi nào + cách khiếu nại | Trong ứng dụng |
| Sắp đến hạn khiếu nại | CVHT / Owner | Cảnh báo SLA | Trong ứng dụng |

> Kênh ngoài ứng dụng (email/Zalo) & SLA: `TBD-NFR-05` còn **Open** — không tự thêm.

---

## 10. Trạng thái chung của giao diện (Empty / Loading / Error / Success)

| Loại | Mẫu chuẩn | Thành phần FE |
|---|---|---|
| **Loading** | Skeleton cho danh sách; spinner trên nút (`Button loading`); khóa form; giữ bố cục để không nhảy | `Button`, skeleton |
| **Empty** | Icon + tiêu đề + mô tả + (tùy chọn) hành động | `EmptyState` |
| **Error (tải dữ liệu)** | Banner đỏ nhẹ + `message` server + nút **Thử lại** | `ErrorBanner` |
| **Error (field)** | Văn bản lỗi gắn đúng trường (`aria-describedby`) | `Field` |
| **Success (thao tác)** | Toast tự tắt (~4 s) + cập nhật UI tại chỗ | `Toast` |
| **Xác nhận** | Hộp thoại có tiêu đề hành động, đối tượng, hậu quả; nút hủy mặc định focus | `ConfirmDialog` |
| **Offline (mạng)** | Banner "Không có kết nối" khi `navigator.onLine=false` (đã có ở Đăng ký — `TC-REG-24`) | `ErrorBanner` |
| **Quyền** | `403`: "Bạn không có quyền thực hiện"; `404`: "Không tìm thấy" (cả khi ngoài quyền xem) | trang 403/404 🔲 |

---

## 11. Ánh xạ mã lỗi → thông điệp & hành động UI

| Mã | Thông điệp gợi ý (tiếng Việt) | Hành động |
|---|---|---|
| `VALIDATION_FAILED` | Đặt lỗi vào đúng field theo `details.fields` | Sửa & gửi lại |
| `UNAUTHENTICATED` / `SESSION_EXPIRED` | "Phiên đăng nhập đã hết hạn" | → `/login?returnTo` |
| `SESSION_REVOKED` | "Phiên đã bị thu hồi (đăng xuất/khóa/đổi quyền)" | → `/login` |
| `INVALID_CREDENTIALS` | "Mã đăng nhập và/hoặc mật khẩu chưa đúng" (**không** nói tài khoản có tồn tại) | Nhập lại |
| `FORBIDDEN` | "Bạn không có quyền thực hiện thao tác này" | Quay lại |
| `NOT_IN_AUDIENCE` | "Sự kiện không dành cho lớp/đối tượng của bạn" | — |
| `NOT_REGISTERED` | "Bạn chưa có suất chính thức nên chưa thể điểm danh" | Về trang đăng ký |
| `STUDENT_PENALIZED` | "Bạn đang bị hạn chế đăng ký đến {…}" | Xem/khiếu nại |
| `NOT_FOUND` | "Không tìm thấy nội dung" | Về danh sách |
| `EVENT_NOT_PUBLISHED` / `REGISTRATION_CLOSED` | "Sự kiện chưa công bố" / "Đã đóng đăng ký" | — |
| `CAPACITY_FULL` | (Chỉ S1) "Đã hết suất" → **từ S2 sẽ chuyển sang Waiting List** | — |
| `PREVIEW_REQUIRED` / `PREVIEW_OUTDATED` | "Cần xem trước phiên bản hiện tại trước khi xuất bản" | Mở preview |
| `VERSION_CONFLICT` | "Dữ liệu vừa được người khác cập nhật" | Tải lại bản mới |
| `CANCELLATION_CUTOFF_PASSED` | "Đã quá hạn hủy đăng ký (trước giờ bắt đầu 12 giờ)" | — |
| `ATTENDANCE_NOT_OPEN` | "Chưa/đã hết thời gian điểm danh" | — |
| `ALREADY_CHECKED_IN` | "Bạn đã điểm danh sự kiện này" | Hiện trạng thái |
| `ATTEMPT_LIMIT_REACHED` | "Bạn đã hết 3 lượt thử" + hướng dẫn nộp minh chứng/liên hệ BTC | Mở S-05 |
| `QR_*` | Xem §4.4 | Quét lại (nếu `canRetry`) |
| `GPS_OUT_OF_RANGE` | "Bạn đang ngoài phạm vi điểm danh" | Thử lại/ liên hệ BTC |
| `INVALID_EVIDENCE_FILE` | "Ảnh không hợp lệ (JPEG/PNG, dưới 5 MB)" | Chọn lại |
| `OFFLINE_SYNC_WINDOW_EXPIRED` | "Đã quá 24 giờ sau khi đóng điểm danh — không thể đồng bộ" | Liên hệ BTC/khiếu nại |
| `OAUTH_*` | Xem §3 | Đăng nhập bằng mật khẩu/ liên hệ quản trị |
| `INTERNAL_ERROR` | "Có lỗi hệ thống, vui lòng thử lại" (kèm `traceId` rút gọn để báo lỗi) | Thử lại |

---

## 12. Thanh toán / nâng cấp

**Không áp dụng.** Hệ thống không có thanh toán, gói đăng ký hay nâng cấp. Trường *phí tham gia* của sự kiện chỉ là **thông tin hiển thị** (`REQ-EVT-003`).
