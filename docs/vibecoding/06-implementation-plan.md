# 06 · Implementation Plan · QNU Events

> **Bộ tài liệu Vibe Coding (6/6):** [01 PRD](01-prd.md) · [02 TRD](02-trd.md) · [03 App Flow](03-app-flow.md) · [04 UI/UX Brief](04-ui-ux-design-brief.md) · [05 Backend Schema](05-backend-schema.md) · **06 Implementation Plan**
>
> **Phạm vi (đã chốt với người dùng):** mô tả đích đến là **toàn bộ MVP theo SRS v1.1**, nhưng **chỉ lập kế hoạch build cho phần CÒN LẠI** (Sprint 2–3). Phần Sprint 1 được đánh dấu `✅ DONE`, **không** xây lại.
>
> **Nguồn:** [`sprint1-scrum-ceremonies-and-dod.md`](../scrum/sprint1-scrum-ceremonies-and-dod.md) §5 (lịch Sprint 2/3, danh sách `QE-xx`), [`traceability-matrix.md`](../traceability-matrix.md) (UC ↔ QE), [`mvp-architecture-and-boundaries.md`](../architecture/mvp-architecture-and-boundaries.md) §3.2, [`quota-rules.md`](../Design/quota-rules.md) §9, [`decisions.md`](../decisions.md), `AGENTS.md`.
>
> **Tính trung thực (`R1`):** tài liệu **không** đưa ước lượng giờ/ngày tự bịa. Chỉ dùng mốc ngày, số item/SP **đã có trong Scrum doc**; ước lượng chi tiết thuộc buổi Sprint Planning. Mã `QE-xx` lấy từ `traceability-matrix.md`/Scrum doc (chưa đối chiếu với Jira trực tiếp trong phiên soạn — `R10`: phải chạy `help describe` & đọc trạng thái hiện tại trước khi chỉnh Jira).

---

## 1. Hiện trạng & điểm xuất phát

| Mục | Trạng thái |
|---|---|
| **Sprint 1** (đến 20/11/2026) | ✅ **DONE** — 41/41 item theo Scrum doc: auth JWT + `auth_session`, event draft→preview→publish (+filter, `audienceClasses`, `eligible`), đăng ký nguyên tử đơn quota, QR động HMAC + attempts + `Idempotency-Key` + `/attendance/me`, `/me/history`, `audit_logs` bất biến, `GlobalExceptionHandler`/`ApiError`, fail-fast secret |
| **Sprint 2** (`42`) | **23/11 → 06/12/2026** · 20 Stories · **89 SP** · *đang chuẩn hóa tiền Sprint 2 (30/11)* |
| **Sprint 3** (`43`) | **07/12 → 20/12/2026** · 18 Stories · **78 SP** |
| **Migration** | `db/migration/` chuẩn bị hợp nhất **`V2__sprint2_core_extensions.sql` duy nhất (`QE-101`, A0)** — là **cổng chặn đầu tiên** của Sprint 2 |
| **PR dở dang** | Các PR nháp cũ trước `30/11` (`BE #10/#11/#12/#53` và `QE-55`, `FE #20`) cần đóng hoặc làm mới trên `develop` sau khi `A0` (`QE-101`) hợp nhất `V2` (xóa mọi file `V2__*.sql` tự tạo vi phạm `R6`) |
| **Stub** | `evidence/`, `appeal/` BE chỉ có `package-info.java`; FE chưa có `features/{evidence,appeal,admin,importer}` |

---

## 2. Quy tắc làm việc bắt buộc (mọi task)

| # | Quy tắc | Nguồn |
|---|---|---|
| W-1 | **Một nhánh = một Jira key:** `feature/QE-xx-<ten>` hoặc `chore/QE-xx-<ten>`; không push `main`/`develop`; mọi thay đổi qua PR | `R3` |
| W-2 | Commit: `type(scope): mô tả ngắn [QE-xx]` (`feat|fix|test|docs|chore|refactor|ci`) | `R4` |
| W-3 | **Trước mỗi commit:** BE `.\mvnw.cmd -B -ntp verify` · FE `npm run lint && npm run test && npm run build` | `R5` |
| W-4 | **Cấm** `@Disabled`, xóa assertion, hạ ngưỡng, `-DskipTests`. Test fail **3 lần liên tiếp** ⇒ ghi `BLOCKERS.md`, **dừng, hỏi người** | `R2` |
| W-5 | **Không sửa migration đã merge;** chỉ **A0** tạo migration | `R6` |
| W-6 | Chỉ sửa file trong **phạm vi agent** (§3 TRD); cần chạm module khác ⇒ thảo luận trong PR | `R8` |
| W-7 | Bí mật chỉ qua biến môi trường; không in mật khẩu/JWT/QR token ra log | `R7` |
| W-8 | Server là nguồn sự thật; không tin `role/studentId/timestamp` từ client | `R9` |
| W-9 | Quyết định kỹ thuật chưa có trong SRS ⇒ ghi `decisions.md` là **Assumption (chưa duyệt)** | `R11` |
| W-10 | Thiếu quyền/thiếu thiết kế/thiếu remote ⇒ **dừng và hỏi**, không đi vòng cơ chế bảo mật | `R12` |
| W-11 | Jira (TWG): `help describe` → đọc trạng thái → cập nhật **lô ≤ 10** → đọc lại xác minh → ghi `docs/scrum/jira-change-log.md`; không dùng lệnh xóa | `R10` |
| W-12 | **Contract-first:** trước khi code endpoint mới, cập nhật hợp đồng API (vd. `docs/api/sprint2-contract.md` `[Đề xuất tên]`) + `error-codes.md`; lệch DTO BE↔FE là nguồn lỗi chính của Sprint 1 (retro) | Scrum retro |

---

## 3. Bản đồ phụ thuộc (thứ tự xây)

```mermaid
flowchart TD
    P0["PHASE 0 ✅ Baseline Sprint 1"]
    P1["PHASE 1 · CỔNG NỀN (A0)\nV2 migration + Outbox + EvidenceStoragePort\n+ contract v2 + design tokens FE"]
    P2["PHASE 2 · EVENT\npools · lifecycle · hủy · sửa sau publish · lịch"]
    P3["PHASE 3 · REGISTRATION\nWaiting List · hủy & đôn"]
    P4["PHASE 4 · ATTENDANCE S2\nhardening · GPS · Evidence · Proxy · BCS duyệt"]
    P5["PHASE 5 · APPEAL & HISTORY\nkhiếu nại 2 vòng · lịch sử mở rộng"]
    P6["PHASE 6 · DỮ LIỆU NỀN\nImport Khoa/Ngành/Lớp/SV"]
    P7["PHASE 7 · AUTH & ADMIN\nRefresh cookie · lockout · Google · quản trị quyền"]
    P8["PHASE 8 · OFFLINE & NO-SHOW\nStore-and-Forward 24h · job no-show"]
    P9["PHASE 9 · BÁO CÁO & VẬN HÀNH\nExport · Retention · Audit UI"]
    P10["PHASE 10 · CHẤT LƯỢNG & PHÁT HÀNH\ntải P1–P3 · bảo mật · staging CI/CD · UAT"]
    P0 --> P1 --> P2 --> P3
    P1 --> P4
    P1 --> P6
    P1 --> P7
    P2 --> P4
    P3 --> P8
    P4 --> P5
    P4 --> P8
    P6 --> P7
    P5 --> P9
    P8 --> P9
    P9 --> P10
    P7 --> P10
```

> Có thể **song song** sau PHASE 1: (P2→P3), P4, P6, P7 theo agent (xem §4). Phụ thuộc cứng: P3 cần `event_pools` (P2); P8 cần P3 (`REGISTERED` đã đôn/hủy) và P4 (attempts/Evidence); P5 cần P4 (Evidence/attendance bị từ chối làm `T0`); P9 cần P4–P8.

---

## 4. Kế hoạch theo Phase

> **Cột Agent** theo `AGENTS.md` §2 (A0 Cường · A1 Hoàng · A2 Dương · A3 Đan · A4 Khánh). Toàn bộ backlog Sprint 2 (`QE-101..104`, `QE-30`, `QE-60`) & Sprint 3 (`QE-48`, `QE-105`, `QE-23`...) đã đồng bộ 100% Story + Subtask trên Jira Board 4 (`30/11/2026`).

### PHASE 1 — Cổng nền (A0) · *Sprint 2 (`QE-101`), tuần đầu — **chặn mọi phase khác***

| ID | Việc | Agent | Phụ thuộc | Sản phẩm bàn giao | Tiêu chí hoàn thành |
|---|---|---|---|---|---|
| 1.1 | Tạo **một** `V2__sprint2_core_extensions.sql` theo [`v2-schema-blueprint.md`](../Design/v2-schema-blueprint.md) (đã chốt toàn bộ GAP-01..10: `notifications`, `activity_category` 8 seed, `credential_tokens`, `appeals.assigned_role`, `events.title varchar(255)`) | A0 | — | File migration + cập nhật `erd.md` | Chạy Flyway trên DB sạch **và** trên DB đã có dữ liệu demo V1; `ddl-auto: validate` xanh; `-Pintegration` xanh; **không** sửa V1 |
| 1.2 | Dọn PR nháp cũ (`#10/#11/#12/#53`, `QE-55`, FE `#20`): đóng hoặc làm lại sạch trên `develop` sau khi `QE-101` merge `V2`; xóa mọi `V2__*.sql` vi phạm `R6` | A0 phối hợp nhóm | 1.1 | Nhánh mới sạch trên `develop` | Build xanh, không còn migration trùng |
| 1.3 | `outbox/` + `notification/`: `OutboxPublisher`, `@Scheduled` `OutboxPoller` `SKIP LOCKED` + `DEAD_LETTER`, `NotificationOutboxHandler`, `GET/PATCH /api/v1/me/notifications*` | A0 | 1.1 | `outbox/`, `notification/`, Unit + IT | Test: lỗi worker không rollback nghiệp vụ; 2 poller không xử lý trùng; chỉ đọc/sửa thông báo của chính mình |
| 1.4 | `EvidenceStoragePort` + `LocalPrivateFsEvidenceStorage` (UUID key, ngoài web root, chống path traversal & symlink) | A0 | — | Port + adapter + test | Không ghi ra ngoài thư mục gốc; `put/get/delete/exists`; thay adapter không đổi nghiệp vụ |
| 1.5 | `ErrorCode` mở rộng đủ catalog [`error-codes.md`](../api/error-codes.md) (+ `GPS_NOT_CONFIGURED`) & `GlobalExceptionHandler` (`DataIntegrityViolationException`) | A0 | — | `common/ErrorCode.java` + test | Mỗi mã có test `ApiError` envelope; FE mirror |
| 1.6 | **Contract Sprint 2** — đã đóng băng tại [`docs/api/sprint2-contract.md`](../api/sprint2-contract.md) & mirror sang FE | A0 + nhóm | — | `docs/api/sprint2-contract.md` | Đồng bộ 100% BE ↔ FE trước khi mở PR tính năng |
| 1.7 | Vá P0 sẵn có & FE nền (`QE-101`): `AttendanceService` dùng `TransactionTemplate`; gỡ `/api/v1/test*` khỏi `SecurityConfiguration`; CORS trace headers & `SESSION_EXPIRED`; `@ConditionalOnProperty` trên `DemoDataSeeder`; FE `Field` (`useId`), `client.ts` (`VITE_API_URL`, safe `401`), `AuthContext` (không lưu JWT thô vào `localStorage`) | A0 | — | PR 2 (`QE-101`) | Full BE `-Pintegration` + FE `lint && typecheck && test && build` xanh; test mới chứng minh P0 |
| 1.8 | Cập nhật `.env.example` (Google allowlist, evidence dir, offline window) — **chỉ giá trị mẫu** | A0 | — | `.env.example` | Không bí mật thật |

### PHASE 2 — Sự kiện (A1) · *Sprint 2 (`QE-12`, `QE-32`, `QE-102`) & Sprint 3 (`QE-75`, `QE-105`)*

| ID | QE | Việc | Phụ thuộc | Tiêu chí hoàn thành / Test bắt buộc |
|---|---|---|---|---|
| 2.1 | QE-12, QE-38 | **Pools, danh mục & mở rộng DTO:** `GET /activity-categories`, CRUD `event_pools` trong `EventUpsert`, 4 trường tùy chọn `REQ-EVT-003`, nới validation `EventUpsert.title` `3–255` (+ `08-TC-EVT-007`), `EventDetail` trả pools | 1.1, 1.6 | IT: tạo/sửa pool hợp lệ & mọi nhánh lỗi `400 VALIDATION_FAILED`; unit validator |
| 2.2 | QE-12, UC013 | Mở rộng cấu hình điểm danh: `GPS` (tâm, bán kính 10–500, mặc định 50), `EVIDENCE` (`evidence_deadline ≥ close`, mặc định +24h), QR (10s/3s); publish **chặn cấu hình thiếu** | 2.1 | IT: publish thiếu tâm GPS/hạn Evidence bị từ chối; preview vô hiệu khi đổi |
| 2.3 | QE-32, UC008 | `PATCH /events/{id}/state` (`OPEN_REG/CLOSE_REG/OPEN_ATT/CLOSE_ATT/AUTO_ATT` với `OPEN_ATT`/`AUTO_ATT` chỉ hợp lệ trong `[attendance_open_at, attendance_close_at]`), `POST /events/{id}/cancel` (lý do 10–500, enqueue outbox, **không no-show**), idempotent, audit | 1.1, 1.3 | IT: lặp thao tác trả trạng thái hiện tại; chặn ngoài khung điểm danh; hủy giữ lịch sử; outbox có bản ghi; audit `before/after` |
| 2.4 | QE-102, UC005 | Sửa sau publish (`A-EVT-01`): chỉ `title`,`description`,`quota_total`/capacity (≥ used); cấm giờ/địa điểm/audience (`409 VERSION_CONFLICT`); tăng sức chứa ⇒ **auto-promote**; vá dual-role `EventService` (`EVENT_OWNER + STUDENT`) | 2.1, P3.2 | IT: tăng capacity có WL ⇒ đôn đúng thứ tự cùng giao dịch; giảm `< used` bị chặn; user 2 role không mất góc nhìn SV |
| 2.5 | QE-102, UC006 | Xóa **chỉ Draft** chưa đăng ký (xác nhận); `PUBLISHED` ⇒ hủy | — | IT: xóa lặp, sai trạng thái |
| 2.6 | QE-105, UC007 | `GET /events/calendar?view=WEEK|MONTH&from&to` + lọc theo phạm vi STUDENT/OWNER/CVHT; FE `/calendar` | — | IT: không trả sự kiện ngoài quyền kể cả gọi trực tiếp; sự kiện hủy được đánh dấu |
| 2.7 | FE Event | Form pools (`PoolEditor`/`QuotaMeter`), dropdown danh mục từ API, cấu hình GPS/Evidence, dashboard Owner (O-04), hủy sự kiện, khóa trường sau publish, cập nhật biên 255 ký tự | 2.1–2.5 | Vitest + Playwright luồng tạo→preview→publish→hủy; 320px |

### PHASE 3 — Đăng ký & Waiting List (A2, phối hợp A1) · *Sprint 2*

| ID | QE | Việc | Phụ thuộc | Tiêu chí / Test bắt buộc |
|---|---|---|---|---|
| 3.1 | QE-39, UC010/012 | **Phân bổ theo pool** (quota-rules A1–A9): `claimSeat` nguyên tử, overflow, mandatory dừng đúng pool, quota tổng đầy ⇒ **WAITING_LIST (không 409)**, `wait_order` từ `next_wait_order`, `reserved_until`; query lớp 1 lần trước vòng lặp; vá `BUG-02` audit ngoài TX | 2.1 | Test C1 (tranh suất cuối ⇒ 1 REG + 1 WL), C4, C5, C6; `used ≤ capacity` không bao giờ vi phạm |
| 3.2 | QE-40, UC011 | `DELETE /events/{id}/registrations/me`: `REGISTERED` chặn tại `now ≥ start−12h` (`409 CANCELLATION_CUTOFF_PASSED`), hoàn suất **đúng pool**; WL miễn mốc; **promote** `FOR UPDATE SKIP LOCKED` + re-check (ACTIVE/ban/scope), skip (`WAITLIST_PROMOTE_SKIPPED`) + promote (`WAITLIST_PROMOTED` + Outbox); đăng ký lại sau `CANCELLED` | 3.1 | Test C2 (2 hủy song song ⇒ 2 người chờ **khác nhau**), C3 (đúng mốc bị chặn), tiếp tục đôn sau `registration_deadline` miễn trước `start−12h`; audit **ngoài** giao dịch giữ khóa |
| 3.3 | UC012 | `GET …/registrations/me` trả `status`, `waitOrder`, `poolId`; FE khối đăng ký theo bảng trạng thái ([03 §4.3](03-app-flow.md)) | 3.1 | Vitest các nhánh nút; Playwright double-click/F5 |
| 3.4 | QE-14 | `GET /me/restrictions` (đọc) + banner FE (logic ban ghi ở P8) | P1 | Test hiển thị hạn |

### PHASE 4 — Điểm danh Sprint 2 (A3, đồng sở hữu `evidence/` với A4) · *Sprint 2*

| ID | QE | Việc | Phụ thuộc | Tiêu chí / Test bắt buộc |
|---|---|---|---|---|
| 4.1 | QE-54 | **Hardening attempts:** giữ `TransactionTemplate` (A0 vá tại P1.7), `CheckInResult`, test đồng thời; **`payload_hash`** ⇒ `400` khi tái dùng key sai payload; trần 3 dùng chung `DYNAMIC_QR/GPS/OFFLINE_*` | 1.1, 1.7 | Test attempts 0–4; 2 request cùng key ⇒ 1 kết quả; không connection lồng |
| 4.2 | QE-55, UC016 | `POST /events/{id}/attendance/gps`: Haversine, `409 GPS_NOT_CONFIGURED` nếu thiếu tọa độ, bán kính theo sự kiện (10–500m, mặc định 50m), `accuracyMeters > 100.0` ⇒ `suspicious_flag=true` (ẩn với SV, bỏ `isMocked` trên Web MVP); FE `GeoPermissionPrompt` | 2.2, 4.1 | Test GPS tại **biên bán kính**, thiếu tọa độ, `accuracy > 100m`, `422 GPS_OUT_OF_RANGE` `counted=true` |
| 4.3 | QE-42, UC017 | `POST …/attendance/evidence` (multipart): magic bytes JPEG/PNG, `<5MB` (`5.242.880`), lưu qua `EvidenceStoragePort` ⇒ `attendances.PENDING` + `attendance_evidences`; cổng nộp theo `evidence_deadline`; QR/GPS `ACCEPTED` ghi đè `PENDING` ⇒ `REJECTED(SUPERSEDED_BY_ACCEPTED)` | 1.4, 4.1 | Test: ảnh giả mạo (đổi đuôi), đúng 5MB, hạn nộp; không tạo Pending khi sai; không URL công khai |
| 4.4 | QE-19 | **Proxy:** A (được điểm danh), B (nộp), `is_proxy`, nhãn; luôn `PENDING`; cấm proxy qua QR/GPS | 4.3 | Test: không tự `ACCEPTED`; ghi đủ `submitted_by != student_id` |
| 4.5 | QE-43, UC020 | **BCS duyệt:** hàng chờ theo `bcs_class_assignment`; Approve/Reject (lý do 1–255); chỉ 1 quyết định thắng (đồng thời); phục vụ ảnh qua BE `Cache-Control: private, no-store` (`QE-24`); audit | 4.3, `QE-103` | Test **2 reviewer đồng thời**, ngoài lớp ⇒ 403, hồ sơ đã quyết không đổi (`REV-005`) |
| 4.6 | FE Attendance/Evidence | `AttendanceSlot` mở rộng (GPS/Evidence), `ImageUploader`, vá reuse `Idempotency-Key` & `EventQrPage`, màn BCS B-01/B-02, `AttemptCounter` | 4.2–4.5 | Vitest + Playwright; 320px; bàn phím; trạng thái `Pending` **không** xanh |

### PHASE 5 — Khiếu nại & Lịch sử (A4) · *Sprint 2*

| ID | QE | Việc | Phụ thuộc | Tiêu chí / Test bắt buộc |
|---|---|---|---|---|
| 5.1 | QE-41 | Công thức `T0`, `deadline_at` (R1: +5d; R2: +3d, trần 30d 23:59:59 GMT+7) + CHECK `status/category/assigned_role` từ `V2` | 1.1 | Unit test tính hạn tại biên (ngày, múi giờ) |
| 5.2 | QE-59, UC022/023 | `POST …/appeals` (R1 — phân luồng `assigned_role = 'CVHT'` hoặc `'EVENT_OWNER'` cho `NO_SHOW_WAIVER`), `POST /appeals/{id}/escalate` (R2, cấm escalate `NO_SHOW_WAIVER`); `GET /me/appeals` | 5.1, 4.x | IT: mọi nhánh từ chối của `REQ-REV-011/012` và biên `NO_SHOW_WAIVER` |
| 5.3 | QE-60, UC024 | Hàng & quyết định: CVHT (`assigned_role = 'CVHT'`, R1 lớp cố vấn), OWNER (`assigned_role = 'EVENT_OWNER'`, gồm R2 & `NO_SHOW_WAIVER` thẳng); CVHT chấp nhận ⇒ attendance→`ACCEPTED` + tự động gỡ `student_restrictions` sự kiện đó + thông báo `EVENT_OWNER` **trong một giao dịch** + audit before/after; lặp ⇒ kết quả cũ; quá SLA chỉ cảnh báo | 5.2, `advisor_class_assignment` | Test rollback khi lỗi giữa chừng (`REV-019`); quyết định đồng thời; System Admin ⇒ 403 |
| 5.4 | QE-58, QE-72, UC021 | Lịch sử mở rộng: Evidence `Pending/Rejected` + lý do, Appeal, sửa KPI bỏ đếm `CANCELLED` & Asia/Ho_Chi_Minh, **không** hiển thị Pending như Accepted; giữ phân trang/lọc | P4, 5.2 | Test projection; Vitest không crash khi reload/320px |
| 5.5 | FE Appeal | S-08, V-01/02, O-06, `Timeline`, `CountdownBadge` | 5.2–5.3 | Playwright luồng R1→R2 & `NO_SHOW_WAIVER` |

### PHASE 6 — Dữ liệu nền (A2 & A1) · *Sprint 2 (`QE-104`, `QE-62`, `QE-103`)*

| ID | QE | Việc | Tiêu chí / Test bắt buộc |
|---|---|---|---|
| 6.1 | QE-104, UC026 | `importer/` (`A2`): Khoa → Ngành → CTĐT → Lớp (CSV/Excel), chỉ SYSTEM_ADMIN, lỗi cấp tệp `FILE_*`/cấp dòng `ROW_*`, `ImportReport` (tạo/cập nhật/không đổi/lỗi), cha–con cùng tệp không phụ thuộc thứ tự (`DATA-009`) | Test theo [`import-contract/samples/*`](../import-contract/samples/) (valid/invalid mỗi loại) |
| 6.2 | QE-62 | Import **Sinh viên** (`A2`, profile QNU 45 cột & Template 12 cột): MSSV chuỗi (số 0 đầu), `allowClassTransfer=false`, email cá nhân → `student_profile.personal_email`, tự sinh email QNU `<ten-khong-dau><mssv>@st.qnu.edu.vn` (+ cột `QnuEmail` tùy chọn `A-DATA-01`) | Test import lại idempotent; tiếng Việt NFC; mã trùng/QnuEmail trùng; P3: 3.000 dòng ≤ 60s (đo thật) |
| 6.3 | QE-103, UC002 | Gán **BCS/CVHT theo lớp** (`A1` phối hợp `A0` — `bcs_/advisor_class_assignment`) — API + màn M-03 | Test chỉ `SYSTEM_ADMIN` gọi được; thu hồi (`revoked_at`) có hiệu lực ngay |
| 6.4 | FE importer | M-02 (`A2`: kéo-thả, tiến độ, `ImportReport`, tải báo cáo lỗi) | Vitest + Playwright |

### PHASE 7 — Xác thực & Quản trị tài khoản (A0 & A1) · *Sprint 2 (`QE-30` A0) & Sprint 3 (`QE-35/73` A1, `QE-74` A0)*

| ID | QE | Việc | Phụ thuộc | Tiêu chí / Test bắt buộc |
|---|---|---|---|---|
| 7.1 | QE-30 (`A0`, S2) | `AuthService`: BCrypt match **trước** xét `LOCKED` (`A-AUTH-03`); lockout 5 sai/15 phút (`failed_login_attempts`,`last_failed_at`,`locked_until`) + audit; Refresh Token 7d cookie `HttpOnly; Secure; SameSite=Lax` (lưu SHA-256), CSRF, tối đa 5 phiên, `auth_version`, `SESSION_EXPIRED` | 1.1, 1.5 | `AuthIT`: không thể dò tài khoản, phiên cũ bị từ chối sau khóa/đổi quyền; FE mở lại `"Lưu đăng nhập"` qua Refresh Cookie |
| 7.2 | QE-73 (`A1`, S3) | Cấp tài khoản SV từ import: activation/mật khẩu tạm (`credential_tokens`), đổi mật khẩu bắt buộc, quên/đặt lại mật khẩu qua email QNU (**không lộ plaintext trong log, `R7`**) | 6.2, 7.1 | Token dùng 1 lần, hết hạn, chỉ lưu hash |
| 7.3 | QE-35 (`A1`, S3), UC002 | Admin API: cấp/khóa/mở khóa/thu hồi 5 vai trò + `unit_id` + **lý do** + audit + thu hồi phiên tức thì (`auth_version + 1`) | 7.1 | Test: thao tác ngoài quyền/phạm vi sai ⇒ từ chối, không đổi; thu hồi không tự khôi phục |
| 7.4 | QE-74 (`A0`, S3), UC001 | Google OIDC: verify JWKS/`aud`/`exp`/`email_verified`; allowlist **khớp chính xác** `APP_GOOGLE_ALLOWED_DOMAINS`; map `email` + `google_sub`; `OAUTH_*` | 7.1; **`Q-AUTH-03` Open** (Client ID/Secret) | Test: miền con giả mạo (`evil.st.qnu.edu.vn`, `st.qnu.edu.vn.evil.com`) bị từ chối; chưa cấp ⇒ `OAUTH_ACCOUNT_NOT_PROVISIONED` |
| 7.5 | FE auth | Google SSO (`A0`), Quên/Đổi MK (`A1`), trang 403 `/unauthorized` (`A0`), RoleSwitcher (`A1`), logout mobile | 7.1–7.4 | Playwright; deep link `returnTo` |

### PHASE 8 — Offline & No-show (A3 / A2) · *Sprint 3*

| ID | QE | Việc | Phụ thuộc | Tiêu chí / Test bắt buộc |
|---|---|---|---|---|
| 8.1 | QE-33, QE-76, QE-77, QE-78, UC019 | **Server sync:** `POST /api/v1/events/{id}/attendance/offline-sync` (batch, idempotent); verify HMAC/epoch hoặc Haversine; `allow_offline_sync`; `is_offline_late_sync`; `422 OFFLINE_SYNC_WINDOW_EXPIRED` (>24h); method `OFFLINE_QR/OFFLINE_GPS`; Evidence offline ⇒ `PENDING` | P4 | Test: mục bị sửa, token sai/tương lai, lùi đồng hồ client, **sync lặp**, đúng mốc 24h, ngoài mốc; counted đúng |
| 8.2 | QE-33, QE-78 | **Client queue:** IndexedDB theo `userId`, ghi thành công mới hiện "Chờ đồng bộ", sync ≤ 10s khi online, **không prefetch**; `OfflineQueueBar`; xử lý mục bị từ chối | 8.1 | Vitest (fake-indexeddb) + Playwright offline/online; đóng–mở app còn mục; đổi tài khoản không lẫn |
| 8.3 | QE-14, UC014 | **Job no-show** (`@Scheduled`+outbox, dùng `events.noshow_processed`): điều kiện `MAX(close+24h, COALESCE(evidence_deadline, close))`; loại trừ (hủy sự kiện, WL, đã hủy, Evidence `PENDING`, Appeal R1 mở); ban `MAX(current, now+7d)` + `POST /restrictions/{id}/lift`; audit; **idempotent**; đăng ký bị ban ⇒ `403 STUDENT_PENALIZED` | P3, P5 | Test với dữ liệu có Pending/offline chưa giải quyết/Cancelled/WL (`NFR-SAFE-002`); chạy lại không nhân đôi ban |

### PHASE 9 — Báo cáo & Vận hành dữ liệu (A2 / A4 / A0) · *Sprint 3*

| ID | QE | Việc | Tiêu chí / Test bắt buộc |
|---|---|---|---|
| 9.1 | QE-63, UC027 | **Export** CSV (UTF-8)/Excel (`A2`): phạm vi quyền, lọc ở server, số dòng khớp, cột tối thiểu, chống **formula injection**, không ảnh/URL; tập rỗng theo chính sách (**`TBD-DATA-02` Open ⇒ hỏi người**) | Test payload `=cmd|…`, tiếng Việt, MSSV số 0 đầu, export ngoài phạm vi ⇒ 403; P3 ≤ 30s `[Đề xuất]` |
| 9.2 | QE-47, QE-24, QE-48, UC029 | **Retention & Backup** (`A4`): 150d từ `end_at`, loại trừ Appeal mở, backup + **đọc lại xác minh** trước xóa, lỗi ⇒ giữ nguyên + alert, idempotent; diễn tập Backup/Restore RPO ≤ 15p / RTO ≤ 4h | Test: backup thiếu/hỏng, job bị ngắt & chạy lại, Appeal mở |
| 9.3 | QE-23, QE-61, UC028 | API & UI tra cứu `audit_logs` (`A4`, `SYSTEM_ADMIN`): lọc, phân trang, `before/after` | Test: người khác ⇒ 403; không UPDATE/DELETE |
| 9.4 | QE-101 (`A0`, S2) | Thông báo trong ứng dụng đã sẵn sàng qua bảng `notifications` + `NotificationOutboxHandler` + API `/api/v1/me/notifications*` | IT chứng minh `Outbox` ghi `notifications` và user chỉ đọc/đánh dấu của mình |

### PHASE 10 — Chất lượng & Phát hành (A0 + cả nhóm) · *cuối Sprint 3*

| ID | QE | Việc | Tiêu chí |
|---|---|---|---|
| 10.1 | QE-46 | **Tải P1/P2/P3** (JMeter) trên ≥3.000 SV + ≥30.000 bản ghi mô phỏng; báo cáo nêu cỡ mẫu/thành công/thất bại/percentile, **không loại mẫu chậm** | Lỗi kỹ thuật ≤1%; p95 ≤2s, p99 ≤5s `[Đề xuất — chốt tại TBD-NFR-01/02 trước khi coi là "đạt"]`; **0 vi phạm bất biến** (quota, attendance trùng, Pending→Accepted) |
| 10.2 | NFR-SEC-015 | Rà soát bảo mật: auth, phân quyền phủ định, upload, phiên, export, quét phụ thuộc | Không còn Critical/High chưa xử lý `[Đề xuất]` |
| 10.3 | QE-84 | **Staging + CI/CD** (`.github/`), TLS, secret ngoài mã, backup DB + Evidence, hướng dẫn restore & **diễn tập** (RPO≤15', RTO≤4h `[Đề xuất]`) | Cài đặt từ hướng dẫn trên môi trường mới thành công (`OTH-OPS-001`) |
| 10.4 | QE-83 (RTM) | Cập nhật [`traceability-matrix.md`](../traceability-matrix.md) UC↔REQ↔test; cập nhật `README.md`, `api/*-contract.md` | Mỗi UC có test tham chiếu |
| 10.5 | UAT | Usability ≥10 SV: tìm→đăng ký→xem trạng thái→gửi Evidence ≤3 phút (≥90%) `[Đề xuất NFR-QUAL-005]` | Ghi tỉ lệ & lỗi thật |
| 10.6 | Pháp lý/dữ liệu | **Dừng và hỏi người** trước khi nhập dữ liệu cá nhân thật: `TBD-SEC-03` (Luật 91/2025/QH15, NĐ 356/2025/NĐ-CP), `TBD-SEC-04` | Có xác nhận bằng văn bản của đầu mối nhà trường |

---

## 5. Danh sách kiểm thử bắt buộc xuyên suốt (`NFR-QUAL-009`)

Mỗi mục là **cổng phát hành** — thiếu hoặc fail ⇒ không phát hành (`R2`):

1. **Phân quyền phủ định** theo từng vai trò × phạm vi × đường dẫn trực tiếp (0 trường hợp trái quyền).
2. **Quota biên:** tranh suất cuối; `used == capacity`; mandatory không fall-through; Σ capacity.
3. **Hủy tại mốc 12h** (đúng mốc, trước/sau 1 giây) + WL được miễn.
4. **Attempts 0–4:** lần 4 ⇒ `409`, `counted=false`; Evidence tách riêng.
5. **QR tại biên token:** epoch hiện tại, `E−1` trong/ngoài grace, tương lai, sai sự kiện, sai chữ ký.
6. **GPS tại biên bán kính** (đúng R, R+ε), từ chối quyền, `suspicious` không tự reject.
7. **Nộp Evidence tại hạn** (đúng `evidence_deadline`), 5MB − 1 / 5MB, magic bytes giả.
8. **Sync offline lặp** + mốc 24h + payload bị sửa.
9. **Hai reviewer đồng thời** (BCS; CVHT/Owner).
10. **Retention lỗi:** backup thiếu/hỏng, job bị ngắt, Appeal mở.
11. Idempotency: cùng key ⇒ cùng kết quả; khác payload ⇒ `400`.
12. Khôi phục sau restart: giao dịch đã commit không mất; hàng đợi offline còn.

Công cụ: JUnit/IT (`-Pintegration`, PostgreSQL 17), Bruno, Vitest, Playwright/Selenium, JMeter (xem [02 §10.3](02-trd.md)).

---

## 6. Rủi ro, điểm mở & quyết định cần người xác nhận

| # | Vấn đề | Loại | Hành động |
|---|---|---|---|
| R-1 | **Tiến độ V2 (`QE-101`)** | Rủi ro lịch | A0 hợp nhất `V2__sprint2_core_extensions.sql` thống nhất trước (`PR 2`); mọi PR nháp cũ làm mới trên `develop` sạch |
| R-2 | **`QE-30` (Auth hardening, 5 SP)** | Đã xử lý | Đã kéo `QE-30` vào **Sprint 2 (`42`)** làm tiền đề cho `QE-73/74/35` & FE Refresh Cookie |
| R-3 | **`UC005, UC006, UC007, UC026`** | Đã xử lý | Đã tạo đủ Stories **`QE-102`, `QE-103`, `QE-104`, `QE-105`** trên Jira Board 4 (`30/11/2026`) |
| R-4 | **`GAP-01..10` (`V2` blueprint)** | Đã đóng | Đã duyệt & đóng hoàn toàn trong [`v2-schema-blueprint.md`](../Design/v2-schema-blueprint.md) và [`decisions.md`](../decisions.md) (`30/11/2026`) |
| R-5 | `Q-AUTH-03` Google Cloud Console/Client ID chưa có | Hạ tầng | **Dừng & hỏi** trước 7.4 (`R12`) |
| R-6 | `TBD-NFR-05` kênh thông báo ngoài (Email/Push) chưa chốt | Quyết định | In-app notifications (`notifications` + `Outbox`) đã dựng ở `QE-101`; reset MK qua email chốt ở `QE-73` |
| R-7 | `TBD-ATT-03` tinh chỉnh vận tốc GPS suspicious (`accuracy > 100.0 m` đã chốt ở `A-QE55-02`); `TBD-DATA-02` cột export | Điều chỉnh thực địa | Đặt cấu hình qua `application.yml`, **không hard-code** |
| R-8 | `TBD-NFR-01..04` ngưỡng hiệu năng/uptime/ma trận thiết bị chưa phê duyệt | Nghiệm thu | Chỉ báo "đạt" sau khi chốt + có số đo thật |
| R-9 | `TBD-SEC-03/04` pháp lý dữ liệu cá nhân, MFA quản trị | Pháp lý | **Cổng chặn** trước khi dùng dữ liệu thật |
| R-10 | Độ dài tên sự kiện (`C-1`) | Đã đóng | Đã chốt **`3–255` ký tự** (`A-EVT-05`: `V2` mở cột ở `QE-101`, `EventUpsert`/FE mở ở `QE-12`) |
| R-11 | Figma chưa có thiết kế cho phần lớn màn S2–S3 (G-7) | Thiết kế | Người phụ trách UI bổ sung (`HX4313AoLQX4zNidDz2Ixo`); agent **không tự bịa Figma** |
| R-12 | Lỗi UI từng ghi nhận ở test evidence S1 (`TC-4.6-*`, `TC-4.3-23`) — đã xử lý trước mở rộng | Chất lượng | `HistoryPage` reload & responsive đã xanh `45/45` Vitest |
| R-13 | Tải đột biến P1: pool Hikari & `REQUIRES_NEW` lồng | Đã vá (`1.7`) | `AttendanceService` dùng `TransactionTemplate` ở `QE-101`; đo thêm tải bằng JMeter ở `QE-46` |
| R-14 | Phụ thuộc Google Fonts (mạng ngoài) trong hội trường | UX | Cân nhắc tự host font nếu cần offline UI |

---

## 7. Definition of Done (mỗi Story/PR)

- [ ] Nhánh/commit đúng `R3/R4`; PR liên kết `QE-xx`; **không** vượt phạm vi agent (`R8`).
- [ ] `R5` xanh: BE `verify` (+ `-Pintegration` khi chạm DB/đồng thời), FE `lint && test && build && typecheck`.
- [ ] Test **mới** cho mọi nhánh nghiệp vụ, kể cả nhánh từ chối; test đồng thời nếu chạm quota/attendance/duyệt; **không** `@Disabled`/hạ ngưỡng.
- [ ] Hợp đồng API & `error-codes.md` cập nhật; FE/BE khớp DTO (không lệch như Sprint 1).
- [ ] RBAC: có test phủ định (vai trò sai, phạm vi sai, gọi trực tiếp API).
- [ ] Audit đủ cho thao tác quan trọng (before/after); log không lộ bí mật.
- [ ] UI: 4 trạng thái loading/empty/error/success, a11y A-1…A-10, 320px ([04 §11](04-ui-ux-design-brief.md)).
- [ ] Tài liệu liên quan (README/RTM/decisions) cập nhật; giả định mới ghi `decisions.md` (`R11`).
- [ ] Không số liệu/bằng chứng bịa; kết quả test/tải đính kèm là **kết quả chạy thật** (`R1`).

---

## 8. Quy trình sử dụng bộ tài liệu với AI coding agent

**Thứ tự:** PRD → TRD → App Flow → UI/UX → Schema → Plan (đã hoàn tất) → đưa **cả 6 file** + `AGENTS.md` cho agent → build **từng phase**, mỗi phase một nhánh/PR. **Không** yêu cầu build toàn bộ một lần.

### 8.1 Prompt khởi động (không code ngay)

```text
Đọc kỹ AGENTS.md và 6 tài liệu trong docs/vibecoding/ (01-prd → 06-implementation-plan),
cùng docs/spec/QNU_Event_SRS.docx khi cần đối chiếu.
CHƯA ĐƯỢC CODE. Trước tiên hãy:
1) Tóm tắt những gì bạn hiểu (phạm vi MVP, vai trò, bất biến, hằng số nghiệp vụ);
2) Liệt kê thông tin còn thiếu / mâu thuẫn (đối chiếu mục "Giả định, mâu thuẫn" và GAP-01..10);
3) Đề xuất kế hoạch cho PHASE <N> thuộc phạm vi agent <A0..A4> của bạn (theo AGENTS.md bảng phân công).
Sau khi tôi duyệt, ta build từng phase. Không tự tạo migration, không tự đổi hằng số nghiệp vụ,
nếu thiếu thông tin hãy DỪNG và hỏi (R12).
```

### 8.2 Prompt thực thi cho một Task

```text
Thực hiện task <ID> (QE-xx) trong docs/vibecoding/06-implementation-plan.md.
- Tạo nhánh feature/QE-xx-<ten>; chỉ sửa file trong phạm vi của <Agent>.
- Viết test TRƯỚC cho mọi nhánh trong "Tiêu chí / Test bắt buộc" (gồm test đồng thời nếu có).
- Cập nhật hợp đồng API + error-codes.md trước khi code endpoint.
- Chạy: BE `.\mvnw.cmd -B -ntp verify` (và -Pintegration), FE `npm run lint && npm run test && npm run build`.
- Test fail 3 lần liên tiếp ⇒ ghi BLOCKERS.md và dừng.
- Commit: type(scope): mô tả [QE-xx]. Mở PR, không merge vào main/develop trực tiếp.
Báo cáo: file đã đổi, test đã chạy (kết quả thật), điểm chưa chắc chắn.
```
