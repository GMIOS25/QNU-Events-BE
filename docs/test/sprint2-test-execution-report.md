# Báo cáo Thực thi Kiểm thử Sprint 2 — QNU-Events (`QE-85`)

> **Dự án:** QNU-Events (Hệ thống Quản lý và Điểm danh Sự kiện Đại học Quy Nhơn)  
> **User Story / Phạm vi:** `QE-85` (`[NFR-QUAL-009]` Enabler Story, Sprint 2 / `Sprint 42`, `3 SP`, Epic `QE-80`, Owner A2 `@YangKlee`) — bao gồm `[QA-Seed / Subsumed QE-27]`, `[QA-Gate / Subsumed QE-53]` và `[QA-Auto]`  
> **Thời điểm thực thi xác minh (`UTC+7`):** `07/12/2026` (`18:19 – 20:16 +07:00`)  
> **Nhánh & Commit SHA xác minh:**
> - **Backend (`QNU-Events-BE`):** nhánh `test/qe-85-sprint2-seed-regression-automation` (nền `origin/develop @ 9217750`, đã hợp nhất PR #91/#92/#94/#95; gồm `14` commit Sub-task `1.1..4.4`: `c58f617..fa74d93` + commit báo cáo Sub-task `5.1`)
> - **Frontend (`QNU-Events-FE` — strictly READ-ONLY):** nhánh `develop @ 5241cd43f415cb63a2245bf9f4f704d532392974` (`git status --short` bất biến trước & sau: chỉ còn tệp `?? PR_DESCRIPTION.md` có sẵn từ `2026-12-06 16:00:17`, `0` thay đổi)
> **Môi trường & Phần cứng thực thi (`R1`):**
> - **Hệ điều hành & Phần cứng:** Microsoft Windows 11 Home Single Language (`10.0.26300`, Build `26300`) · CPU 12th Gen Intel Core `i5-12450H` (`8` nhân vật lý / `12` luồng) · RAM `15,70 GB` khả dụng (`16 GB` lắp đặt)
> - **Cơ sở dữ liệu & Docker:** PostgreSQL **`17.11`** (`postgres:17-alpine`, container `qnu-events-postgres-1`, `127.0.0.1:5432/qnu_events`) · Docker `29.6.2` (`build dfc4efb`) · Docker Compose `v5.3.1`
> - **Runtime & Công cụ:** Java **`25.0.4` LTS** (BE runtime & Maven, target Java `21`) · JDK **`21.0.12.1` LTS** (cho JMeter `5.6.3` / Groovy `3.0.20`) · Apache Maven `3.9.16` · Spring Boot `4.1.2` · Node.js `v24.18.0` · npm `11.16.0` · Vite `8.3.6` · Vitest `5.1.0` · Playwright `1.65.0` · Bruno CLI · Google Chrome `158.0.8127.108`

---

## 1. Tổng quan Kết quả Thực thi Toàn Hệ thống (`R1` / `R2`)

Toàn bộ các tầng kiểm thử được chạy trực tiếp trên hạ tầng thật (PostgreSQL `17.11` + Backend `dev` `:8080` + Frontend read-only `:5173`) theo đúng thứ tự chống xung đột (`REQ-019`): chạy Maven `verify -Pintegration` trước trên PostgreSQL 17 sạch, sau đó nạp bộ QA seed `3.113` sinh viên / `41.963` bản ghi vận hành và thực thi tuần tự JMeter, Bruno, Selenium cùng xác minh lại bất biến dữ liệu sau mỗi tầng.

| # | Tầng kiểm thử | Công cụ & Môi trường thực thi | Quy mô chạy | Đạt (Pass) | Lỗi (Fail/Err) | Bỏ qua (Skip) | Thời lượng | Tỷ lệ |
|---:|---|---|---:|---:|---:|---:|---:|---:|
| 0 | **Bộ dữ liệu QA tổng hợp (`QE-27`)** | `scripts/load-qa-dataset.ps1` + `verify-qa-dataset.sql` (PG `17.11` + HTTP `:8080`) | `3.113` SV · `41.963` bản ghi · `9` bất biến | **100%** (idempotent + reset + post-run verify) | 0 | 0 | `0,84s` (final verify) | **100%** |
| 1 | **BE Unit Tests (`*Test`)** | Maven Surefire · JUnit 5 (`40` lớp, gồm `RoleMatrixTest` `332/332`) | **794** | **794** | 0 | 0 | `17,59s` (suite sum) | **100%** |
| 2 | **BE Integration Tests (`*IT`)** | Maven Failsafe · Spring Boot Test + PG `17.11` thật (`45` lớp, gồm `DataScopeNegativeIT` & `MigrationIT`) | **427** | **427** | 0 | 0 | `465,50s` (`08:09 min` tổng `verify`) | **100%** |
| 3 | **FE Static, Unit & Build (Read-Only)** | `oxlint` (`108` files) · `tsc` · Vitest `5.1.0` (`44` files) · Vite `8.3.6` (`2.291` modules) | **483** tests + 3 gates | **483** + 3/3 gates | 0 | 0 | `29,28s` tổng 4 cổng | **100%** |
| 4 | **FE E2E (Playwright Mocked API)\*** | Playwright `1.65.0` Chromium (`4` specs, API giả lập qua `page.route()`) | **19** | **19** | 0 | 0 | `17,1s` (`18,33s` wall) | **100%\*** |
| 5 | **Bruno API Automation (`55/55` endpoints)** | Bruno CLI trên live BE `:8080` + QA-seeded PG `17.11` (`14` thư mục) | **`500`** req / **`562`** tests (`full`)<br>**`411`** req / **`469`** tests (`core`) | **500/500** (`562/562`)<br>**411/411** (`469/469`) | 0 | 0 | `114,61s` (`full`)<br>`94,83s` (`core`) | **100%** |
| 6 | **Selenium Full-Stack E2E (5 vai trò)** | Selenium + Chrome `158` nối trực tiếp live BE `:8080` + FE `:5173` + PG `17.11` (`13` lớp) | **51** `@Test` | **51** | 0 | 0 | `05:50 min` (`352,67s` wall) | **100%** |
| 7 | **JMeter Performance Suite (`01`–`06` + `03-GPS`)\*\*** | Apache JMeter `5.6.3` (JDK 21) trên live BE `:8080` + QA-seeded PG `17.11` (`-SmokeMode`) | **7** kịch bản (`1.361` mẫu) | **7/7 PASS** (`0%` TechErr, `0` vi phạm SLA) | 0 | 0 | `~145s` tổng 7 lần chạy | **100%\*\*** |

> [!IMPORTANT]
> - **Tuân thủ nghiêm `R1`, `R2`, `R7`, `R8` (`AGENTS.md`):**
>   - **`0`** annotation `@Disabled` trong toàn bộ `src/test/**`; **`0`** lần dùng `-DskipTests` (kể cả trong `run-jmeter.ps1`).
>   - **`0`** secret thật / JWT thật / email cá nhân thật (`SECRET_HITS=0`, `PERSONAL_EMAIL_HITS=0`) trong toàn bộ `git diff origin/develop..HEAD`; **`0 / 6.335`** trùng lặp PII thật giữa bộ seed QA và thư mục dữ liệu nguồn.
>   - **(\*) Phân định phạm vi FE Playwright vs Full-Stack Selenium/Bruno:** Bộ Playwright của `QNU-Events-FE` (`19/19`) sử dụng `page.route()` để giả lập API (chạy nguyên bản không sửa FE theo `REQ-018`). Toàn bộ luồng tích hợp thật **FE ↔ BE ↔ PostgreSQL 17** trên cả 5 vai trò được kiểm chứng trực tiếp qua **Selenium Full-Stack E2E (`51/51`)** và **Bruno Live API (`500/500` requests trên `55/55` endpoint)**.
>   - **(\*\*) Phân định phạm vi JMeter `QE-85` vs `QE-46` (`A-QE85-03`):** Trong Sprint 2 (`QE-85`), tất cả `6` kịch bản (`01`–`06`, gồm cả `03` chế độ `qr` và `gps`) đã được hoàn thiện, xác minh thật ở mức **smoke/baseline** trên PostgreSQL 17 cục bộ với `0` lỗi kỹ thuật và `0` vi phạm bất biến. Việc đo tải toàn phần **`3.000` VU P1 / `20 × 2 MB` P2 / `3.000` dòng P3** và tối ưu hiệu năng sâu thuộc phạm vi Sprint 3 **`QE-46`**.

---

## 2. Kết quả Xác minh Bộ dữ liệu QA Tổng hợp (`Subsumed QE-27`)

- **Tài liệu đặc tả:** [`docs/test/sprint2-seed-data-and-scenarios.md`](sprint2-seed-data-and-scenarios.md)
- **Script triển khai:** `scripts/seed-qa-dataset.sql`, `scripts/reset-qa-dataset.sql`, `scripts/verify-qa-dataset.sql`, `scripts/load-qa-dataset.ps1`

### 2.1. Chu trình Xác minh Idempotency, Reset & Tái nạp trên PostgreSQL `17.11`

| Bước kiểm chứng | Lệnh thực thi | Kết quả | Thời lượng | Ghi chú xác minh |
|---|---|---|---:|---|
| 1. Nạp lần đầu | `.\scripts\load-qa-dataset.ps1` | **PASS (`exit 0`)** | `4,33s` | Tạo đủ `3.113` SV + `41.963` bản ghi, `4` ảnh stub JPEG/PNG trong `./data/evidence`, xuất `3.000` dòng `perf_students.csv` |
| 2. Nạp lặp lần 2 (Idempotency) | `.\scripts\load-qa-dataset.ps1` | **PASS (`exit 0`)** | `2,23s` | `0` lỗi, `0` bản ghi bị thêm trùng, số liệu khớp tuyệt đối |
| 3. Xóa sạch QA seed (V2-safe Reset) | `.\scripts\load-qa-dataset.ps1 -ResetOnly` | **PASS (`exit 0`)** | `3,79s` | `remaining_qa_users = 0`, bảo toàn `7/7` tài khoản `DemoDataSeeder` & `2/2` lớp nền, không đụng `audit_logs` |
| 4. Tái nạp sau traffic có `audit_logs` | `.\scripts\load-qa-dataset.ps1 -Reset` | **PASS (`exit 0`)** | `8,66s` | Guard `id NOT IN (SELECT actor_id FROM audit_logs ...)` bảo vệ FK an toàn, tái nạp trọn vẹn |
| 5. Kiểm tra hậu kiểm sau JMeter, Bruno & Selenium | `.\scripts\load-qa-dataset.ps1 -VerifyOnly` | **PASS (`exit 0`)** | `0,84s` | **`3.113` SV, `41.963` bản ghi, `5/5` vai trò, `4/4` stub JPEG/PNG hợp lệ, `3.000` dòng `perf_students.csv`, `0` vi phạm bất biến** |

### 2.2. Phân bổ Dữ liệu Xác minh & Live HTTP Smoke Check (`http://localhost:8080`)

- **Danh mục học vụ:** `13` `org_department` (gốc `000` + `12` khoa), `26` `org_specialization`, `80` `intake_program`, `74` `org_class` (`72` QA + `K49CNTT1`/`K49CNTT2`).
- **Tài khoản & 5 vai trò:** `3.113` `STUDENT` tổng hợp (`3.000` active không hạn chế `qa_sv_0001..3000`, `50` `LOCKED`, `50` đang bị `student_restrictions`, `11` BCS kiêm `STUDENT`, `2` biên) + `12` tài khoản quản trị/GV/BCS thuần; `75` `bcs_class_assignment` active; `75` `advisor_class_assignment` active.
- **Bản ghi vận hành (`41.963` tổng):** `45` `events`, `2.562` `event_audience`, `81` `event_pools`, `14.710` `registrations`, `7.160` `attendances`, `8.640` `attendance_attempts`, `2.065` `attendance_evidences`, `450` `appeals`, `250` `student_restrictions`, `3.500` `notifications`, `500` `outbox_events` (`PROCESSED`), `2.000` `audit_logs` (`actor_id = NULL` hoặc baseline `DemoDataSeeder`).
- **Kiểm tra HTTP sống trên `:8080`:**
  - `bcs01`: `GET /api/v1/review/evidences?status=PENDING&size=5` → `200` (`totalElements=170`); `GET /api/v1/review/evidences/{id}/file` → `200`, `image/jpeg`, `714 B` (magic `FF D8 FF`), `Cache-Control: no-store, private`.
  - `cvht01`: `GET /api/v1/advisor/appeals?status=PENDING&size=5` → `200` (`totalElements=2`).
  - `qa_sv_0001`: `GET /api/v1/auth/me` → `200` (`studentCode=4951056001`, `roles=[STUDENT]`).
  - `qa_bcs_only01` (vai trò thuần `CLASS_REPRESENTATIVE`): `GET /api/v1/me/history` → `403 FORBIDDEN`; `GET /api/v1/events?size=5` → `200` (`totalElements=0`).

---

## 3. Chi tiết Bộ Kiểm thử Backend (`1.221 / 1.221` PASS — `794` Unit + `427` Integration)

- **Lệnh xác minh:** `.\mvnw.cmd -B -ntp verify -Pintegration` trên PostgreSQL `17.11` sạch (`docker compose down -v; docker compose up -d`).
- **Kết quả:** `BUILD SUCCESS` (`exit 0`), tổng thời gian Maven **`08:09 min`** (`491,95s` wall), **`0`** fail, **`0`** error, **`0`** skip, **`0`** Selenium test chạy nhầm.
- **Xác minh lại bộ Unit mặc định sau Task 4:** `.\mvnw.cmd -B -ntp test` → **`794/794` PASS** (`30,58s`, `0` Selenium executed).

### 3.1. Backend Unit Tests — Maven Surefire (`40` lớp · `794/794` PASS · `17,59s` suite sum)

| Nhóm module | Các lớp `*Test` | Số test | Đạt | Ghi chú nổi bật |
|---|---|---:|---:|---|
| **Security & RBAC Matrix** | `RoleMatrixTest` (`332`), `SecurityConfigurationTest` (`66`), `SensitiveDataExposureTest` (`4`), `SessionJwtValidatorTest` (`4`), `AuthServiceTest` (`6`) | **412** | **412** | Phủ trọn `55` endpoints × `6` trạng thái vai trò + `matrixCoversEveryRegisteredEndpoint` |
| **Attendance & Evidence** | `GpsVerificationServiceTest` (`35`), `EvidenceAttendanceServiceTest` (`18`), `AttendanceServiceTest` (`17`), `ProxyAttendanceServiceTest` (`17`), `QrTokenServiceTest` (`17`), `EvidenceReviewServiceTest` (`16`), `EvidenceFileValidatorTest` (`13`), `EvidenceReviewControllerTest` (`4`), `AttendanceControllerTest` (`2`), `LocalPrivateFsEvidenceStorageTest` (`2`) | **141** | **141** | Xác thực Haversine GPS, magic bytes + `ImageIO` anti-bomb, proxy, Dynamic QR & duyệt BCS |
| **Importer (Catalog & Students)** | `StudentImportControllerTest` (`25`), `StudentFileParserTest` (`18`), `AcademicCatalogImportControllerTest` (`16`), `StudentRowValidatorTest` (`12`), `DepartmentImportValidatorTest` (`6`), `QnuEmailGeneratorTest` (`6`), `AcademicCatalogImportServiceTest` (`4`), `ClassImportValidatorTest` (`4`), `DeterministicUuidV5Test` (`4`), `SpecializationImportValidatorTest` (`4`), `IntakeProgramImportValidatorTest` (`3`), `StudentImportServiceTest` (`3`), `UnmatchablePasswordHashGeneratorTest` (`3`) | **108** | **108** | CSV/XLSX parser không chạy công thức Excel, bảo toàn số `0` đầu, chặn Formula Injection |
| **Events & Pools** | `EventServiceAndValidatorTest` (`25`), `EventPoolValidatorTest` (`19`), `EventStateTransitionTest` (`10`), `PublishedEditPolicyTest` (`8`), `EventLifecycleServiceTest` (`4`) | **66** | **66** | Quy tắc `event_pools`, đóng/mở/hủy sự kiện (`QE-32`), chính sách sửa sau công bố (`QE-102`) |
| **Registration & Waitlist** | `RegistrationServiceTest` (`35`), `RegistrationAllocationStoreTest` (`10`), `RegistrationIdempotencyCacheTest` (`5`) | **50** | **50** | Phân bổ pool ưu tiên, FIFO waitlist (`QE-39`), mốc hủy 12h & auto-promote (`QE-40`) |
| **Common, Appeals & History** | `GlobalExceptionHandlerTest` (`8`), `AppealDeadlinesTest` (`5`), `HistoryServiceTest` (`3`), `ErrorCodeTest` (`1`) | **17** | **17** | Khung lỗi `ApiError` RFC 7807, mốc hạn khiếu nại 5/3/30 ngày, đối chiếu `ErrorCode` |

### 3.2. Backend Integration Tests — Maven Failsafe (`45` lớp · `427/427` PASS · `465,50s` suite sum)

| Nhóm module | Các lớp `*IT` (số test) | Số test | Đạt | Ghi chú xác minh trên PG `17.11` |
|---|---|---:|---:|---|
| **Events & Lifecycle** | `EventEditIT` (`23`), `EventIT` (`21`), `EventMetadataIT` (`12`), `EventStateIT` (`11`), `EventPerspectiveIT` (`9`), `EventPoolIT` (`9`), `EventDeleteIT` (`8`), `EventCancelIT` (`7`), `ActivityCategoryIT` (`4`), `EventPoolPersistenceIT` (`2`) | **106** | **106** | Toàn bộ vòng đời `DRAFT`/`PUBLISHED`/`CANCELLED`, `as=OWNER\|STUDENT`, pool & metadata |
| **Attendance & Evidence Review** | `AttendanceIT` (`25`), `GpsAttendanceIT` (`15`), `EvidenceFileIT` (`14`), `EvidenceAttendanceIT` (`12`), `ProxyAttendanceIT` (`7`), `EvidenceReviewIT` (`6`), `AttendanceServicePoolIT` (`1`) | **80** | **80** | QR/GPS/Evidence/Proxy, khóa đồng thời `pg_advisory_xact_lock`, file proxy `Cache-Control: private, no-store` |
| **Registration & Concurrency** | `RegistrationIT` (`29`), `RegistrationConcurrencyIT` (`18`), `RegistrationCutoffBoundaryIT` (`2`), `RegistrationCancelRollbackIT` (`1`) | **50** | **50** | Tranh suất đa luồng `0` overbooking, waitlist FIFO, hủy `>12h`/`<12h` & rollback an toàn |
| **Appeals (2 Vòng)** | `AppealReviewIT` (`21`), `AppealIT` (`16`), `AppealReviewRollbackIT` (`4`) | **41** | **41** | Vòng 1 `CVHT`, phúc khảo Vòng 2 `EVENT_OWNER`, `NO_SHOW_WAIVER` trực tiếp Owner |
| **History & State Matrix** | `HistoryIT` (`28`), `BusinessStateTransitionIT` (`11`) | **39** | **39** | Phân tách dữ liệu sinh viên, bộ lọc đa tiêu chí, ma trận chuyển trạng thái (`QE-25`) |
| **Admin Class Assignments** | `ClassAssignmentIT` (`28`), `ClassAssignmentAuditTransactionIT` (`1`) | **29** | **29** | Gán/thu hồi BCS & CVHT, cô lập phạm vi tức thì, audit giao dịch |
| **Data Importer (CSV/XLSX)** | `StudentImportIT` (`8`), `StudentImportContractEdgeCasesIT` (`6`), `StudentImportSamplesOrderIT` (`5`), `AcademicCatalogImportHierarchyAndSecurityIT` (`4`), `AcademicCatalogImportSamplesIT` (`2`), `StudentImportMultipartLimitIT` (`1`) | **26** | **26** | Import danh mục & sinh viên UTF-8/XLSX, kiểm tra thứ tự cha-con & giới hạn multipart |
| **Auth, Security & Infra** | `AuthIT` (`12`), `SharedKernelSecurityIT` (`8`), `MigrationIT` (`7`), `SecurityHeadersIT` (`6`), `V2SchemaValidationIT` (`5`), `ApplicationIT` (`4`), `OutboxServiceIT` (`4`), `AuditIT` (`3`), `DataScopeNegativeIT` (`3`), `NotificationIT` (`3`), `DemoDataSeederConditionIT` (`1`) | **56** | **56** | Flyway `V1+V2`, `trg_audit_logs_immutable`, brute-force/refresh `QE-30`, `DataScopeNegativeIT` S-01..S-17 |

---

## 4. Chi tiết Kết quả Xác minh Frontend Read-Only (`QNU-Events-FE @ 5241cd4`)

Toàn bộ `5/5` cổng tự động chạy nguyên bản trên `D:\QNU-EVENT\QNU-Events-FE` (không chỉnh sửa bất kỳ tệp nào; chứng minh bất biến `git status --short` trước và sau chỉ gồm `?? PR_DESCRIPTION.md`, `git diff --stat` trống):

| # | Cổng FE | Lệnh thực thi | Kết quả | Thời lượng | Chi tiết thực tế (`R1`) |
|---:|---|---|---|---:|---|
| 1 | **Lint** | `npm run lint` (`oxlint`) | **PASS (`exit 0`)** | `0,70s` (`116ms` tool) | **0 errors, 0 warnings** (`108` files, `115` rules) |
| 2 | **Typecheck** | `npm run typecheck` (`tsc -b --noEmit`) | **PASS (`exit 0`)** | `1,55s` | **0 errors** |
| 3 | **Unit / Component** | `npm run test -- --run` (`vitest 5.1.0`) | **PASS (`exit 0`)** | `23,98s` (`21,55s` tool) | **`44 / 44` test files**, **`483 / 483` tests passed**, `0` failed, `0` skipped |
| 4 | **Production Build** | `npm run build` (`tsc -b && vite build`) | **PASS (`exit 0`)** | `3,05s` (`1,41s` build) | `2.291` modules transformed (`dist/assets/index-Dkd9Q1Er.js` `1.162,54 kB` / gzip `336,27 kB`) |
| 5 | **Playwright E2E\*** | `npm run e2e` (`playwright 1.65.0`, Chromium, 6 workers) | **PASS (`exit 0`)** | `18,33s` (`17,1s` tool) | **`19 / 19` passed** (`0` failed, `0` skipped) qua 4 specs: `auth-and-routes` (`4`), `cancel-registration` (`4`), `owner-flow` (`6`), `student-import` (`5`) — *(dùng API giả lập `page.route()`)* |

---

## 5. Chi tiết Bộ Kiểm thử API Tự động Bruno (`55 / 55` Live Endpoints — `500 / 500` PASS)

- **Chạy đầy đủ (`-Mode full -CleanupDb`):** **`500 / 500` requests**, **`562 / 562` tests PASS**, `0` failed, **`114.610 ms`** (`exit 0`), dọn sạch toàn bộ fixture `bruno_*` & `[BRU-*]`.
- **Chạy lõi (`-Mode core`, loại trừ tag `db-fixture`):** **`411 / 411` requests**, **`469 / 469` tests PASS**, `0` failed, **`94.828 ms`** (`exit 0`), xác nhận các case brute-force lockout `01-Auth/20..25` & DB fixture không làm hỏng chế độ core.
- **Độ phủ endpoint đối chiếu `RoleMatrixTest.java`:** **`55 / 55` (`100%`)** endpoint sống trên BE `develop`.
- **Hậu kiểm QA seed:** `load-qa-dataset.ps1 -VerifyOnly` → **PASS (`0,94s`)**, `0` vi phạm bất biến.

| Thư mục Bruno | Phạm vi kiểm thử | Số request | Kết quả (`full`) |
|---|---|---:|---|
| `01-Auth` | Login/logout, `auth/me`, brute-force lockout `bruno_lockout01` (`QE-30`, `db-fixture`) | 52 | **52/52 PASS** |
| `02-Events-Management` | Tạo/sửa/xem trước/công bố sự kiện, sửa sau publish không có đăng ký về `DRAFT` (`QE-102`) | 60 | **60/60 PASS** |
| `03-Event-List` | Danh sách/tìm kiếm/chi tiết, `DELETE` sự kiện `PUBLISHED` trả `409 VERSION_CONFLICT` | 39 | **39/39 PASS** |
| `04-Registration` | Đăng ký giữ chỗ, hết chỗ chuyển `201 WAITING_LIST` (`QE-39`), biên đối tượng | 40 | **40/40 PASS** |
| `05-Dynamic-QR-Attendance` | QR động (`QR_EPOCH_SECONDS=15`), 3 lượt sai (`ATTEMPT_LIMIT_REACHED`), idempotency replay | 87 | **87/87 PASS** |
| `06-History` | Lịch sử tham gia, phân trang, lọc học kỳ/trạng thái, cô lập dữ liệu | 42 | **42/42 PASS** |
| `07-DB-Fixture-Cases` | `LOCKED` sai pass `401` (`A-AUTH-03`), `401 SESSION_EXPIRED`, BCS thuần `200 []` `/events` & `403` `/history`, `REJECTED` history | 30 | **30/30 PASS** |
| `08-Sprint2-Auth-Notifications-Categories` | `/auth/refresh` (CSRF + rotation), `/auth/logout-all`, `/activity-categories`, `/me/notifications` | 18 | **18/18 PASS** |
| `09-Sprint2-Event-Lifecycle-Pools` | `pools[]`, metadata, `DELETE` DRAFT, sửa PUBLISHED đã có đăng ký + tăng suất auto-promote, `?as=`, `PATCH /state`, `POST /cancel` | 25 | **25/25 PASS** |
| `10-Sprint2-Registration-Waitlist-Cancel` | `Idempotency-Key`, FIFO waitlist, `DELETE /registrations/me` (`>12h` hoàn chỗ + đôn hàng chờ, `<12h` chặn `REGISTERED` / miễn `WAITING_LIST`) | 17 | **17/17 PASS** |
| `11-Sprint2-Attendance-GPS-Evidence-Proxy` | GPS (trong/ngoài bán kính, 3 lượt sai, không lộ `suspiciousFlag`, `409 GPS_NOT_CONFIGURED`), Evidence JPEG/PNG, Proxy, `/attendance/me` | 27 | **27/27 PASS** |
| `12-Sprint2-Evidence-Review-And-File` | Hàng đợi BCS, `/file` (`Cache-Control: private, no-store`, cô lập chéo), approve/reject & `409` xung đột | 16 | **16/16 PASS** |
| `13-Sprint2-Appeals-2Round-Review` | Khiếu nại Vòng 1 `CVHT`, phúc khảo Vòng 2 `EVENT_OWNER`, `NO_SHOW_WAIVER` trực tiếp Owner, idempotency quyết định | 20 | **20/20 PASS** |
| `14-Sprint2-Admin-Assignments-Imports` | Gán/thu hồi BCS & CVHT, tải mẫu CSV/XLSX (`5` loại), import danh mục & SV (`dryRun`/`commit`, Formula Injection, `400`/`415`/`403`) | 27 | **27/27 PASS** |
| **TỔNG CỘNG (`14` thư mục)** | **Phủ `55 / 55` live BE endpoints** | **500** | **500/500 PASS (`562/562` tests)** |

---

## 6. Chi tiết Bộ Kiểm thử Selenium Full-Stack E2E (`13` lớp · `51 / 51` PASS — 5 Vai trò)

- **Lệnh thực thi:** `.\mvnw.cmd -B -ntp test -Pselenium-test` nối trực tiếp Chrome `158` ↔ Read-Only FE `:5173` ↔ Live BE `:8080` ↔ QA-seeded PG `17.11`.
- **Kết quả:** **`51 / 51` PASS** (`0` fail, `0` error, `0` skip), **`05:50 min`** (`352,67s` wall, `exit 0`).
- **Hậu kiểm QA seed & FE:** `load-qa-dataset.ps1 -VerifyOnly` → **PASS (`1,15s`)**, `QNU-Events-FE` `git status --short` bất biến (`?? PR_DESCRIPTION.md`).

| Nhóm | Lớp kiểm thử Selenium (`@Tag("selenium")`) | Vai trò phủ | Số `@Test` | Kết quả | Thời lượng |
|---|---|---|---:|---|---:|
| **Sprint 1 (6 lớp · `35/35`)** | `AuthSeleniumTest` | Student, Owner, Admin | 11 | **11/11 PASS** | `32,33s` |
| | `EventManagementSeleniumTest` | Event Owner | 6 | **6/6 PASS** | `35,24s` |
| | `EventListSeleniumTest` | Student, Owner (kể cả `Hết suất · Mở hàng chờ`) | 5 | **5/5 PASS** | `39,23s` |
| | `RegistrationSeleniumTest` | Student (đã cập nhật `tcReg04` cho `WAITING_LIST` `#1`) | 5 | **5/5 PASS** | `22,51s` |
| | `DynamicQrAttendanceSeleniumTest` | Owner + Student (`QR_EPOCH_SECONDS=15`, CDP offline) | 5 | **5/5 PASS** | `44,81s` |
| | `HistorySeleniumTest` | Student + guard `/unauthorized` | 3 | **3/3 PASS** | `14,12s` |
| **Sprint 2 (7 lớp · `16/16`)** | `AuthHardeningAndRbacSeleniumTest` | Đủ **5 vai trò** (sidebar, `/unauthorized`, `rememberMe`, logout-all) | 3 | **3/3 PASS** | `34,13s` |
| | `EventSprint2LifecycleSeleniumTest` | Event Owner + Student (danh mục, metadata, GPS, `PoolEditor`, `EventControlPanel`, hủy sự kiện) | 3 | **3/3 PASS** | `23,54s` |
| | `RegistrationWaitlistCancelSeleniumTest` | Student (pool, `WAITING_LIST`, hủy `>12h` auto-promote, mốc `<12h` vs miễn hàng chờ) | 2 | **2/2 PASS** | `17,34s` |
| | `AttendanceSprint2SeleniumTest` | Student + Dual-role BCS (CDP GPS, Evidence JPEG thật/giả, Proxy upload) | 3 | **3/3 PASS** | `18,51s` |
| | `EvidenceReviewAndHistorySeleniumTest` | BCS + Student (`/review`, blob viewer bảo mật, approve/reject, `/history` + `MyEvidenceDialog`) | 1 | **1/1 PASS** | `11,05s` |
| | `AppealsWorkflowSeleniumTest` | Student + CVHT + Event Owner (2 vòng R1→R2 & `NO_SHOW_WAIVER` trực tiếp Owner) | 2 | **2/2 PASS** | `26,32s` |
| | `AdminAssignmentsAndImportSeleniumTest` | System Admin (`/admin/assignments` BCS/CVHT + `/admin/imports` template/dry-run/commit 0 PII) | 2 | **2/2 PASS** | `17,71s` |
| **TỔNG CỘNG (`13` lớp)** | **Full-Stack Live BE `:8080` + Read-Only FE `:5173` + PG `17.11`** | **5 / 5 vai trò** | **51** | **51/51 PASS** | **`05:50 min`** |

---

## 7. Chi tiết Kiểm thử Hiệu năng JMeter (`01`–`06` + `03-GPS` — Smoke/Baseline `QE-85`)

- **Cấu hình thực thi:** Apache JMeter `5.6.3` chạy bằng JDK `21.0.12.1` (tự động chọn bởi `run-jmeter.ps1` trên máy cài JDK `25.0.4`), `user.properties` cấu hình `p90`/`p95`/`p99`, `0` `<DurationAssertion>` từng mẫu, giữ nguyên `100%` mẫu trong CSV để tính thống kê `p95`/`p99` và tách bạch `TechErr%` khỏi `Biz4xx`.
- **Lệnh thực thi:**
  1. `.\src\test\AutomationTest\JMeterTest\scripts\run-jmeter.ps1 -Plan all -SmokeMode -CleanupAfterRun` → **PASS (`exit 0`)**
  2. `.\src\test\AutomationTest\JMeterTest\scripts\run-jmeter.ps1 -Plan 03 -SmokeMode -P1Mode gps -CleanupAfterRun` → **PASS (`exit 0`)**
- **Hậu kiểm QA seed:** `load-qa-dataset.ps1 -VerifyOnly` → **PASS (`3,07s`)**, `0` vi phạm bất biến, `5` tệp ảnh P2 tạm & `580` sinh viên tổng hợp `p3_*` được dọn sạch hoàn toàn.

| Kịch bản | Cấu hình Smoke (`QE-85`) | Tổng mẫu | API chính & Độ trễ thực tế (`Avg` / `p95` / `p99`) | TechErr% | Biz4xx | Bất biến & Kết luận |
|---|---|---:|---|---:|---:|---|
| **`01` Baseline Read/Auth** | `10` VU riêng biệt (`perf_students.csv`), `20s` + Owner QR poll | 294 | `login`: `295,9 / 308 / 308 ms` · `GET /events`: `43,6 / 57 / 145 ms` · `GET /events/{id}`: `27 / 41 / 44 ms` · `/me/history`: `20 / 29 / 43 ms` · `/me/notifications`: `16,9 / 24 / 43 ms` · `/qr`: `26,5 / 33 / 33 ms` | **0,00%** | 0 | **PASS** (`0` `SESSION_REVOKED`) |
| **`02` Quota Burst & Waitlist (`QE-39`)** | `15` VU đồng loạt qua `SyncTimer` tranh `quota=5` (`event_pools` `ALL`) | 36 | `POST /registrations (BURST)`: `15` mẫu, `249,8 / 395 / 395 ms` (`15 req/s`) · `login`: `294,9 / 322 / 322 ms` | **0,00%** | 0 | **PASS** (`registeredCount == 5`, `pool.used == 5`, `10` `WAITING_LIST` FIFO duy nhất, `0` overbooking) |
| **`03-QR` P1 Dynamic QR + Read** | `15` SV điểm danh + replay + `10` phiên đọc (`tail` CSV) + QR poller `5s`, `20s` | 95 | `P1-03 QR`: `54,8 / 106 / 106 ms` · `P1-04 Replay`: `12,9 / 17 / 17 ms` · `P1-Read /events`: `46,2 / 56 / 56 ms` · `P1-Read /history`: `33,4 / 36 / 36 ms` | **0,00%** | 0 | **PASS** (`INV-ATT-01` `CTRL-OK`, `0` payload mismatch, `0` duplicate `ACCEPTED`) |
| **`03-GPS` P1 GPS + Read** | `-P1Mode gps`: `15` SV GPS Haversine + replay + `10` phiên đọc, `20s` | 91 | `P1-03-GPS`: `140,1 / 356 / 356 ms` · `P1-04-GPS Replay`: `45,9 / 171 / 171 ms` · `P1-Read /events`: `86,9 / 276 / 276 ms` · `P1-Read /history`: `34,4 / 41 / 41 ms` | **0,00%** | 0 | **PASS** (`INV-ATT-01` `CTRL-OK`, `0` rò rỉ `suspiciousFlag`) |
| **`04` Stress & Spike** | `20` VU @ `2.400 rpm`, `20s` (`39,1 req/s` thực tế) trên 5 API đọc V1+V2 | 818 | `/auth/me`: `9,9 / 13 / 19 ms` · `/activity-categories`: `9 / 12 / 18 ms` · `/events`: `36,1 / 55 / 71 ms` · `/me/history`: `12,6 / 16 / 23 ms` · `/me/notifications`: `10,9 / 15 / 18 ms` | **0,00%** | 0 | **PASS** (`p95 <= 55ms`, `p99 <= 71ms`) |
| **`05` P2 Evidence Upload (`NFR-PERF-004`)** | `5` upload đồng thời qua `SyncTimer` ảnh JPEG hợp chuẩn `ImageIO` **`2.097.152 B` (2 MiB)** | 21 | `P2-03 Upload`: `5/5` `201 PENDING` (`0` `ACCEPTED`), **`Avg 747 ms / p95 755 ms / p99 755 ms`** (`Server TTFB 746,8 ms` · `Connect 0 ms` · `Transfer Delta 0,2 ms`) | **0,00%** | 0 | **PASS** (`100%` `PENDING <= 15s`, `0` `5xx`, đã dọn `5` tệp tạm) |
| **`06` P3 Student Import (`NFR-PERF-005`)** | `300` dòng tổng hợp `0` PII (có tiếng Việt NFC, số `0` đầu, `10` lỗi gồm Formula Injection) | 6 | CSV `dryRun=true`: **`243 ms`** · CSV `commit`: **`297 ms`** · XLSX `dryRun=true`: **`2.058 ms`** · XLSX `commit`: **`527 ms`** | **0,00%** | 0 | **PASS** (`<= 60s`, chặn Formula Injection, đã dọn `580` user `p3_*` qua `psql`) |

---

## 8. Đánh giá Cổng Phát hành Sprint 2 (`NFR-QUAL-009` / `QE-53` Release Gate Verdict)

Đối chiếu trực tiếp bảng cổng phát hành đã đóng băng tại [`docs/test/sprint2-performance-release-gate.md`](sprint2-performance-release-gate.md) (§4 & §5):

| # | Tiêu chí Cổng Phát hành Sprint 2 | Kết quả thực tế (`07/12/2026`) | Trạng thái |
|---:|---|---|---|
| 1 | BE Unit & Integration Tests (`verify -Pintegration`, `0` `@Disabled`/`-DskipTests`) | **`1.221 / 1.221` PASS** (`794` Unit + `427` IT, `0` fail/err/skip) | ✅ **PASS** |
| 2 | Phân quyền 5 vai trò & Cô lập dữ liệu (`NFR-SEC-015`, `QE-165`) | `RoleMatrixTest` **`332/332` PASS** + `DataScopeNegativeIT` **`3/3` PASS** + `SecurityHeadersIT` **`6/6` PASS** | ✅ **PASS** |
| 3 | Kiểm soát DTO, Header bảo mật & Zero PII/Secret (`QE-164`, `R7`) | `SensitiveDataExposureTest` **`4/4` PASS**, `Cache-Control: no-store, private` xác minh sống, `0` secret/PII trong diff & seed | ✅ **PASS** |
| 4 | Bruno Live API Automation (`55 / 55` live BE endpoints) | `-Mode full`: **`500/500`** (`562/562` tests) · `-Mode core`: **`411/411`** (`469/469` tests) | ✅ **PASS** |
| 5 | Frontend Read-Only Gates (`QNU-Events-FE @ 5241cd4`) | `lint`/`typecheck`/`vitest 483/483`/`build`/`e2e 19/19` **5/5 PASS**, FE git bất biến | ✅ **PASS** |
| 6 | Selenium Full-Stack E2E (5 vai trò trên live BE + FE + PG17) | **`51 / 51` PASS** qua `13` lớp (`0` fail/err/skip) | ✅ **PASS** |
| 7 | Bộ dữ liệu QA tổng hợp & Bất biến DB (`Subsumed QE-27`) | `3.113` SV, `41.963` bản ghi, `0` PII thật, `0` vi phạm bất biến (trước & sau toàn bộ automation) | ✅ **PASS** |
| 8 | JMeter `01`–`06` Baseline/Smoke + Đóng băng SLA `P1`/`P2`/`P3` (`Subsumed QE-53`) | **`7/7` PASS** (`01`–`06` + `03-GPS`), `Nhóm 18` (`A-QE85-01..04`) đóng `TBD-NFR-01`/`02` | ✅ **PASS** (Full `3.000`-VU bàn giao **`QE-46`**) |
| 9 | Lỗi tồn đọng Blocker / Critical / Major (`R8`) | **`0` Blocker**, **`0` Critical**, **`0` Major** (`4` ghi nhận không chặn mức Minor/Docs bên dưới) | ✅ **PASS** |
| 10 | Hạng mục thuộc Sprint 3 (`QE-14`, `QE-33/76..78` #8 offline, `QE-47/48` #10 retention, `QE-63` P3-Export, `QE-73/74/35/23/105/75`, `QE-102 FE`) | Được phân loại rõ ràng, không chặn Sprint 2 | ⏭️ **Deferred to Sprint 3** |

### Kết luận Cổng Phát hành Sprint 2: ✅ **GO (ĐẠT CỔNG PHÁT HÀNH SPRINT 2)**

Toàn bộ các cổng bắt buộc của Sprint 2 (`QE-85`, `Subsumed QE-27`, `Subsumed QE-53`) đều đạt **`100%` PASS** với bằng chứng thực thi thật (`R1`/`R2`), đủ điều kiện khép `QE-85` và mở khóa đầu vào chính thức cho Sprint 3 **`QE-46`** (chạy tải toàn phần `3.000` VU & tối ưu hiệu năng) và **`QE-10`** (cổng bảo mật & Go/No-Go phát hành cuối).

---

## 9. Nhật ký Lỗi Sản xuất & Ghi nhận QA Không chặn (`R8`)

- **Lỗi sản xuất mức `Blocker` / `Critical` / `Major` phát hiện trong quá trình chạy toàn bộ 7 tầng kiểm thử Sprint 2:** **`0` lỗi**.
- **Các ghi nhận QA không chặn (Minor / Docs / Test Harness)** được phát hiện trong quá trình kiểm chứng thật — tuân thủ tuyệt đối quy tắc **`R8`** (không âm thầm sửa mã sản xuất ngoài phạm vi A2 hoặc sửa `QNU-Events-FE` đang ở chế độ read-only):

| Mã | Mức độ | Phạm vi & Vị trí | Mô tả thực tế phát hiện | Khuyến nghị bàn giao (Owner) |
|---|---|---|---|---|
| **OBS-01** | `Minor` (Docs) | BE `docs/api/sprint2-contract.md` §1 ↔ `auth/AuthController.java` | Endpoint `POST /api/v1/auth/logout-all` đã triển khai sống trên BE (có trong `RoleMatrixTest` 55 endpoints & đã được Bruno `08` + Selenium `AuthHardeningAndRbacSeleniumTest` kiểm chứng PASS) nhưng chưa được liệt kê trong `docs/api/sprint2-contract.md` §1. | A0 bổ sung dòng mô tả `POST /api/v1/auth/logout-all` vào `sprint2-contract.md` §1. |
| **OBS-02** | `Minor` (Test Hygiene) | BE `src/test/java/vn/edu/qnu/events/db/MigrationIT.java` (L44–49) | `MigrationIT.cleanUp()` bỏ qua các dòng `app_user` đang bị ghim bởi `audit_logs.actor_id` (bất biến), nhưng câu lệnh L49 lại chạy `DELETE FROM org_class WHERE code NOT IN ('K49CNTT1','K49CNTT2')` mà không kiểm tra `id NOT IN (SELECT class_id FROM app_user WHERE class_id IS NOT NULL)`. Trên DB bẩn còn sót người dùng IT cũ thuộc lớp `K49CNTT3`, `@AfterEach` gặp lỗi FK `app_user_class_id_fkey` (trên DB sạch chạy `7/7` PASS). | A0 bổ sung điều kiện lọc `id NOT IN (SELECT class_id FROM app_user WHERE class_id IS NOT NULL)` tại `MigrationIT.java:49` để IT bền vững ngay cả trên DB không sạch. |
| **OBS-03** | `Minor` (UX / DTO) | BE `event/EventSummary.java` ↔ FE `src/features/events/EventsPage.tsx` | `EventSummary` chưa trả trường `registrationDeadline`; với sự kiện hết suất nhưng đang trong khung `startAt < now < registrationDeadline`, thẻ danh sách trên FE fallback so sánh `startAt` và hiển thị `"Đã đóng đăng ký"` trong khi trang chi tiết (`EventDetail`) hiển thị đúng `"Đăng ký danh sách chờ"`. | A1 cân nhắc bổ sung `registrationDeadline` (hoặc dùng `registrationOpen` nhất quán) trong `EventSummary` ở Sprint 3. |
| **OBS-04** | `Minor` (FE UX) | FE `src/features/admin/OrganizationCatalogImportTab.tsx` | Trên màn hình Import danh mục tổ chức, khi quản trị viên đổi tùy chọn checkbox sau khi đã chạy Preview (`dryRun=true`), trạng thái kết quả Preview cũ không tự động bị vô hiệu hóa cho tới khi tải lại/chạy lại Preview. | Owner FE cân nhắc reset preview state khi thay đổi tùy chọn ở Sprint 3. |

---

## 10. Phụ lục Lệnh Tái lập & Bảng Truy vết 15 Commit (`QE-85`)

### 10.1. Chuỗi Lệnh Tái lập Toàn bộ Xác minh (`D:\QNU-EVENT`)

```powershell
# 1. PostgreSQL 17 sạch + BE Unit & Integration Tests (1.221/1.221)
cd D:\QNU-EVENT\QNU-Events-BE
docker compose down -v; docker compose up -d
.\mvnw.cmd -B -ntp verify -Pintegration

# 2. Khởi động lại PG17 sạch + chạy BE dev (:8080) & Read-Only FE (:5173)
docker compose down -v; docker compose up -d
.\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=dev
# (Cửa sổ khác) cd D:\QNU-EVENT\QNU-Events-FE; npm run dev -- --host 127.0.0.1 --port 5173

# 3. Read-Only FE Gates (trong D:\QNU-EVENT\QNU-Events-FE)
npm run lint; npm run typecheck; npm run test -- --run; npm run build; npm run e2e

# 4. Nạp & Xác minh Bộ dữ liệu QA tổng hợp 3.113 SV / 41.963 bản ghi (trong QNU-Events-BE)
.\scripts\load-qa-dataset.ps1
.\scripts\load-qa-dataset.ps1 -VerifyOnly

# 5. JMeter 01-06 + 03-GPS Smoke/Baseline (trong QNU-Events-BE)
.\src\test\AutomationTest\JMeterTest\scripts\run-jmeter.ps1 -Plan all -SmokeMode -CleanupAfterRun
.\src\test\AutomationTest\JMeterTest\scripts\run-jmeter.ps1 -Plan 03 -SmokeMode -P1Mode gps -CleanupAfterRun

# 6. Bruno API Automation 55/55 endpoints (trong QNU-Events-BE)
.\src\test\AutomationTest\ApiTest\scripts\run-bruno.ps1 -Mode full -CleanupDb
.\src\test\AutomationTest\ApiTest\scripts\run-bruno.ps1 -Mode core

# 7. Selenium Full-Stack E2E 5 vai trò & Hậu kiểm cuối (trong QNU-Events-BE)
.\mvnw.cmd -B -ntp test -Pselenium-test
.\mvnw.cmd -B -ntp test
.\scripts\load-qa-dataset.ps1 -VerifyOnly
```

### 10.2. Bảng Truy vết 15 Commit Nguyên tử (`QNU-Events-BE` · `test/qe-85-sprint2-seed-regression-automation`)

| Sub-task | REQ IDs | Commit SHA | Tóm tắt commit (`1 sub-task = 1 commit`) |
|---|---|---|---|
| **1.1** | `REQ-001..004, 020` | `c58f617` | `test(seed): add idempotent 3000-student and 30000-record QA seed and reset SQL scripts [QE-85]` |
| **1.2** | `REQ-003..005, 020` | `eff8170` | `test(seed): add QA dataset verification SQL, evidence stub provisioning, and PowerShell loader [QE-85]` |
| **1.3** | `REQ-001, 005, 020` | `76a2428` | `docs(test): document Sprint 2 synthetic QA seed dataset and scenario catalog [QE-85]` |
| **2.1** | `REQ-006, 007, 020` | `fd8e0c0` | `docs(qa): freeze Sprint 2-3 P1/P2/P3 performance criteria and release gate [QE-85]` |
| **2.2** | `REQ-008, 020` | `de1286b` | `test(perf): fix Sprint 2 session, payload-hash, waitlist, and p99 metrics in JMeter plans 01-04 [QE-85]` |
| **2.3** | `REQ-009, 010, 020` | `1fc4e87` | `test(perf): add JMeter P2 evidence and P3 student-import plans with per-API SLA evaluator [QE-85]` |
| **3.1** | `REQ-011, 020` | `8de2b66` | `test(api): upgrade Bruno V2 fixtures and fix Sprint 1-to-2 regression assertions [QE-85]` |
| **3.2** | `REQ-012, 020` | `bf0eeb5` | `test(api): add Bruno Sprint 2 suites for auth, notifications, events, pools, and waitlist [QE-85]` |
| **3.3** | `REQ-013, 020` | `5d3702d` | `test(api): add Bruno Sprint 2 suites for GPS, evidence, proxy, BCS review, and appeals [QE-85]` |
| **3.4** | `REQ-014, 020` | `ae708cf` | `test(api): add Bruno Sprint 2 admin assignment and import suites completing 55/55 endpoint coverage [QE-85]` |
| **4.1** | `REQ-015, 020` | `8d80e0b` | `test(e2e): upgrade Selenium V2 helpers, fix waitlist regression, and add Sprint 2 page objects [QE-85]` |
| **4.2** | `REQ-016, 020` | `74e596c` | `test(e2e): add Selenium Sprint 2 suites for 5-role RBAC, event lifecycle, and waitlist cancel [QE-85]` |
| **4.3** | `REQ-017, 020` | `cee272c` | `test(e2e): add Selenium Sprint 2 suites for GPS, evidence review, history, and 2-round appeals [QE-85]` |
| **4.4** | `REQ-017, 020` | `fa74d93` | `test(e2e): add Selenium admin assignments and import suite with AutomationTest READMEs [QE-85]` |
| **5.1** | `REQ-018..020` | *(commit Sub-task 5.1)* | `docs(test): publish Sprint 2 test execution report with verified R1 evidence [QE-85]` |
