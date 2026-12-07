# QNU-Events Automation Test Suite (Bruno API + Java Selenium 4 + Apache JMeter 5.6.3)

Bộ kiểm thử tự động toàn diện cho **Sprint 1 & Sprint 2** của hệ thống QNU-Events, bao phủ đầy đủ API Contract (`55/55` endpoints), Giao diện E2E toàn ngăn xếp (5 vai trò: `STUDENT`, `CLASS_REPRESENTATIVE`/BCS, `CVHT`, `EVENT_OWNER`, `SYSTEM_ADMIN`) và Kiểm thử Hiệu năng / Tải (`P1`–`P3`).

## 1. Cấu trúc thư mục

```text
src/test/AutomationTest/
├── ApiTest/                                       # Bruno API Automation Collection (Sprint 1 + Sprint 2, 55/55 endpoints)
│   ├── bruno.json                                 # Khai báo Bruno Collection
│   ├── collection.bru                             # Pre-request động (ISO-8601 UTC, academicYear, freshIdemKey, runSuffix)
│   ├── environments/local.bru                     # Biến môi trường dev & vars:secret (jwtSecret, qrSigningSecret)
│   ├── 01-Auth/                                   # 4.1 Xác thực, JWT HS256, Phiên, Logout, RBAC, CORS, TraceId
│   ├── 02-Events-Management/                      # 4.2 CRUD Sự kiện, Validation EP/BVA, Locking, Preview-Publish
│   ├── 03-Event-List/                             # 4.3 Danh sách theo role/lớp, DISTINCT đa lớp, Tìm kiếm, Phân trang
│   ├── 04-Registration/                           # 4.4 Đăng ký giữ suất, Idempotent, Rollback Quota, Anti-IDOR
│   ├── 05-Dynamic-QR-Attendance/                  # 4.5 Dynamic QR, Grace Period, Expired, Malformed, Limit 3, Replay
│   ├── 06-History/                                # 4.6 Lịch sử DTO, @JsonInclude, Sort/Tie-breaker, Lọc QE-72, IDOR
│   ├── 07-DB-Fixture-Cases/                       # Các ca API cần fixture DB đặc thù (LOCKED, bcs01, CANCELLED, ...)
│   ├── 08-Sprint2-Auth-Notifications-Categories/  # Sprint 2: Cookie Refresh/CSRF, Logout-All, Notifications, Activity Categories
│   ├── 09-Sprint2-Event-Lifecycle-Pools/          # Sprint 2: Metadata, GPS, EventControlPanel, Cancel Event, Event Pools
│   ├── 10-Sprint2-Registration-Waitlist-Cancel/   # Sprint 2: Waitlist FIFO, Hủy >12h Auto-Promote, Khóa hủy <12h
│   ├── 11-Sprint2-Attendance-GPS-Evidence-Proxy/  # Sprint 2: GPS Haversine, Evidence Upload (magic-bytes), BCS Proxy Upload
│   ├── 12-Sprint2-Evidence-Review-And-File/       # Sprint 2: Review Queue, Approve/Reject Evidence, Secure File Download
│   ├── 13-Sprint2-Appeals-2Round-Review/          # Sprint 2: Appeals 2 vòng (CVHT R1 -> Owner R2) & NO_SHOW_WAIVER
│   ├── 14-Sprint2-Admin-Assignments-And-Import/   # Sprint 2: Admin BCS/CVHT Assignments, Org Catalog & Student Importer (0-PII)
│   ├── fixtures/                                  # Tệp ảnh mẫu & CSV tổng hợp 0-PII cho multipart API tests
│   ├── scripts/                                   # prepare-bruno-data.sql, cleanup-bruno-data.sql, run-bruno.ps1
│   └── README.md                                  # Hướng dẫn chạy Bruno & Ma trận truy vết Endpoint
├── SeleniumTest/                                  # Java + Selenium 4 (POM + CDP) + JUnit Jupiter (13 lớp / 51 tests)
│   ├── config/
│   │   ├── SeleniumConfig.java                    # Cấu hình FE/BE URL, browser (chrome/edge), headless, timeout, evidenceDir
│   │   ├── BaseSeleniumTest.java                  # WebDriver (Selenium Manager), CDP viewport/offline/geolocation, JDK HttpClient
│   │   ├── SeleniumDbHelper.java                  # JDBC PostgreSQL helper V2-safe (cleanup & bảo vệ seed/audit_logs)
│   │   └── SeleniumTestDataFactory.java           # Factory dữ liệu Sprint 1/2, ảnh JPEG/PNG thật, mã SV/Khoa tổng hợp 0-PII
│   ├── pages/                                     # 11 Page Object Model (POM) bám sát QNU-Events-FE
│   │   ├── LoginPage.java
│   │   ├── LayoutComponent.java
│   │   ├── EventsPage.java
│   │   ├── EventFormPage.java
│   │   ├── EventDetailPage.java
│   │   ├── EventQrPage.java
│   │   ├── HistoryPage.java
│   │   ├── ReviewEvidencePage.java                # Sprint 2: /review
│   │   ├── AppealsPage.java                       # Sprint 2: AppealModal/Timeline, /advisor/appeals, /owner/appeals
│   │   ├── AdminAssignmentsPage.java              # Sprint 2: /admin/assignments
│   │   └── AdminImporterPage.java                 # Sprint 2: /admin/imports
│   ├── AuthSeleniumTest.java                      # [Sprint 1] 4.1 Đăng nhập, F5, Logout, Deep-link & Route RBAC
│   ├── EventManagementSeleniumTest.java           # [Sprint 1] 4.2 Tạo/Sửa DRAFT, Validation, Optimistic Locking, Publish
│   ├── EventListSeleniumTest.java                 # [Sprint 1] 4.3 Danh sách theo role/lớp, Search debounce, 404, A11y & 375px
│   ├── RegistrationSeleniumTest.java              # [Sprint 1] 4.4 Đăng ký giữ chỗ, Waitlist khi full quota, Closed/Owner, 320px
│   ├── DynamicQrAttendanceSeleniumTest.java       # [Sprint 1] 4.5 Chiếu QR 10s, Chép mã, Camera fallback, 0/3 -> 3/3, Offline
│   ├── HistorySeleniumTest.java                   # [Sprint 1] 4.6 Lịch sử, EmptyState, KPI, cập nhật sau QR check-in, 320px
│   ├── AuthHardeningAndRbacSeleniumTest.java      # [Sprint 2] Sidebar 5 vai trò, Ma trận route guard, RememberMe & Logout All
│   ├── EventSprint2LifecycleSeleniumTest.java     # [Sprint 2] Categories, Metadata, GPS, Pools, Control Panel, Cancel Event
│   ├── RegistrationWaitlistCancelSeleniumTest.java# [Sprint 2] Pool + Waitlist + Auto-promote (>12h) & Khóa hủy (<12h)
│   ├── AttendanceSprint2SeleniumTest.java         # [Sprint 2] CDP GPS, Evidence Upload + OwnViewer, BCS Proxy Upload
│   ├── EvidenceReviewAndHistorySeleniumTest.java  # [Sprint 2] BCS duyệt/từ chối minh chứng (blob + reason) & SV /history
│   ├── AppealsWorkflowSeleniumTest.java           # [Sprint 2] Khiếu nại 2 vòng (SV -> CVHT -> Owner) & NO_SHOW_WAIVER
│   ├── AdminAssignmentsAndImportSeleniumTest.java # [Sprint 2] Phân công BCS/CVHT & Import Khoa/Sinh viên 0-PII
│   └── README.md                                  # Hướng dẫn chi tiết Selenium Suite & Ma trận Sprint 2
└── JMeterTest/                                    # Apache JMeter 5.6.3 Performance / Load / Burst / Stress Suite (P1–P3)
    ├── plans/                                     # 6 kịch bản .jmx (01 Baseline, 02 Quota Burst, 03 P1 QR, 04 Stress, 05 P2 Evidence, 06 P3 Import)
    ├── data/                                      # CSV tổng hợp 0-PII cho kịch bản tải
    ├── config/user.properties                     # p50/p90/p95/p99, APDEX (500ms/2000ms), UTF-8
    └── scripts/                                   # prepare-perf-data.sql, cleanup-perf-data.sql, run-jmeter.ps1
```

Bộ dữ liệu kiểm thử QA tổng hợp (0-PII, ~460 sinh viên, đầy đủ 5 vai trò và trạng thái Sprint 1–2) được quản lý tại `scripts/seed-qa-dataset.sql` và script nạp idempotent `scripts/load-qa-dataset.ps1`.

## 2. Điều kiện tiên quyết để chạy

1. **PostgreSQL 17** đang chạy (`docker compose up -d` trong `QNU-Events-BE`).
2. **Backend** đang chạy ở profile `dev` (`http://localhost:8080`):
   ```powershell
   .\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=dev
   ```
3. **Node.js (v18+)** để chạy Bruno CLI (`npx --yes @usebruno/cli`) hoặc cài **Bruno Desktop** (cho `ApiTest`).
4. **Frontend (`QNU-Events-FE`)** đang chạy (`http://localhost:5173`) — chỉ cần cho `SeleniumTest`:
   ```powershell
   npm run dev
   ```
5. **Trình duyệt Google Chrome hoặc Microsoft Edge** đã cài trên máy (Selenium 4 tích hợp sẵn *Selenium Manager* tự tải driver khớp phiên bản trình duyệt).

## 3. Lệnh chạy nhanh

### A. API Automation Tests (Bruno — `ApiTest/`)
```powershell
# 1. Chạy toàn bộ API Tests chuẩn (không cần nạp DB fixture)
.\src\test\AutomationTest\ApiTest\scripts\run-bruno.ps1 -Mode core

# 2. Chạy FULL 100% (tự nạp DB fixture + chạy toàn bộ Sprint 1 & Sprint 2 + dọn dẹp)
.\src\test\AutomationTest\ApiTest\scripts\run-bruno.ps1 -Mode full -CleanupDb

# 3. Chạy trực tiếp bằng Bruno CLI (tại thư mục ApiTest/)
npx --yes @usebruno/cli run -r --env local --exclude-tags db-fixture --reporter-skip-headers Authorization
```
Chi tiết xem thêm tại [`ApiTest/README.md`](ApiTest/README.md).

### B. Unit, Integration & Selenium UI Tests (Maven — `QNU-Events-BE`)
```powershell
# 1. Biên dịch & chạy Unit tests mặc định (không cần server)
.\mvnw.cmd -B -ntp test

# 2. Chạy toàn bộ Unit + Spring Boot Integration Tests (cần PostgreSQL 17)
.\mvnw.cmd -B -ntp verify -Pintegration

# 3. Chạy toàn bộ 13 lớp Selenium UI/E2E (mặc định headless Chrome)
.\mvnw.cmd -B -ntp test -Pselenium-test

# 4. Chạy Selenium có giao diện trình duyệt (quan sát trực tiếp)
.\mvnw.cmd -B -ntp test -Pselenium-test -Dselenium.headless=false

# 5. Chạy Selenium bằng Microsoft Edge hoặc chạy riêng 1 lớp test
.\mvnw.cmd -B -ntp test -Pselenium-test -Dselenium.browser=edge
.\mvnw.cmd -B -ntp test -Pselenium-test -Dtest=AppealsWorkflowSeleniumTest
```
Chi tiết xem thêm tại [`SeleniumTest/README.md`](SeleniumTest/README.md).

### C. Performance / Load / Stress Tests (JMeter — `JMeterTest/`)
```powershell
# Chạy từng kịch bản qua script tiện ích (hỗ trợ -Plan 01..06|all, -SmokeMode, -CleanupAfterRun)
.\src\test\AutomationTest\JMeterTest\scripts\run-jmeter.ps1 -Plan 01
.\src\test\AutomationTest\JMeterTest\scripts\run-jmeter.ps1 -Plan 05
.\src\test\AutomationTest\JMeterTest\scripts\run-jmeter.ps1 -Plan 06
.\src\test\AutomationTest\JMeterTest\scripts\run-jmeter.ps1 -Plan all -CleanupAfterRun
```
Chi tiết xem thêm tại [`JMeterTest/README.md`](JMeterTest/README.md).

### Tùy chọn cấu hình Selenium qua System Properties (`-D...`)

| Tham số | Mặc định | Ý nghĩa |
|---|---|---|
| `-Dapi.baseUrl` | `http://localhost:8080` | Base URL của Backend API |
| `-Dfe.baseUrl` | `http://localhost:5173` | Base URL của Frontend |
| `-Dselenium.browser` | `chrome` | Trình duyệt (`chrome` hoặc `edge`) |
| `-Dselenium.headless` | `true` | Chạy không hiện cửa sổ (`true` / `false`) |
| `-Dselenium.timeoutSeconds` | `15` | Thời gian chờ tường minh `WebDriverWait` (giây) |
| `-Dapp.storage.evidenceDir` | `./data/evidence` | Thư mục lưu tệp ảnh minh chứng stub/upload |
| `-Ddb.enabled` | `true` | Cho phép kết nối PostgreSQL JDBC cho các ca cần tạo/dọn dữ liệu DB |
| `-Ddb.url` / `-Ddb.username` / `-Ddb.password` | `jdbc:postgresql://localhost:5432/qnu_events` | Chuỗi kết nối PostgreSQL (tự động đọc từ `.env` nếu có) |

## 4. Ma trận Ánh xạ Nghiệp vụ (Sprint 1 & Sprint 2)

| Phạm vi / Tài liệu | Bruno API Test Suite (`ApiTest/`) | Selenium UI Test Suite (`SeleniumTest/`) | JUnit / JMeter Bổ trợ |
|---|---|---|---|
| `4.1` Xác thực & Phiên (Sprint 1) | `01-Auth/` + `07-DB-Fixture-Cases/` | `AuthSeleniumTest.java` | `AuthIT`, `SecurityConfigurationTest` |
| `4.2` Quản lý & Công bố Sự kiện (Sprint 1) | `02-Events-Management/` + `07-DB-Fixture-Cases/` | `EventManagementSeleniumTest.java` | `EventIT`, `AuditIT`, `MigrationIT` |
| `4.3` Danh sách Sự kiện (Sprint 1) | `03-Event-List/` + `07-DB-Fixture-Cases/` | `EventListSeleniumTest.java` | `EventIT`, `JMeter 01` |
| `4.4` Đăng ký Sự kiện (Sprint 1) | `04-Registration/` + `07-DB-Fixture-Cases/` | `RegistrationSeleniumTest.java` | `RegistrationIT`, `AuditIT`, `JMeter 02` |
| `4.5` Điểm danh Dynamic QR (Sprint 1) | `05-Dynamic-QR-Attendance/` + `07-DB-Fixture-Cases/` | `DynamicQrAttendanceSeleniumTest.java` | `AttendanceIT`, `QrTokenServiceTest`, `JMeter 03/04` |
| `4.6` Lịch sử Tham gia (Sprint 1) | `06-History/` + `07-DB-Fixture-Cases/` | `HistorySeleniumTest.java` | `HistoryIT`, `MigrationIT` |
| Sprint 2 — Auth Hardening, RBAC 5 Role, Notifications & Categories | `08-Sprint2-Auth-Notifications-Categories/` | `AuthHardeningAndRbacSeleniumTest.java` | `AuthHardeningIT`, `NotificationIT`, `ActivityCategoryIT` |
| Sprint 2 — Event Metadata, GPS, Pools, Control Panel & Cancel | `09-Sprint2-Event-Lifecycle-Pools/` | `EventSprint2LifecycleSeleniumTest.java` | `EventIT`, `EventControlPanelIT`, `EventPoolIT` |
| Sprint 2 — Waitlist FIFO & Hủy đăng ký 12h Auto-Promote | `10-Sprint2-Registration-Waitlist-Cancel/` | `RegistrationWaitlistCancelSeleniumTest.java` | `WaitlistIT`, `RegistrationCancellationIT` |
| Sprint 2 — Điểm danh GPS, Evidence Upload & BCS Proxy | `11-Sprint2-Attendance-GPS-Evidence-Proxy/` | `AttendanceSprint2SeleniumTest.java` | `GpsAttendanceIT`, `EvidenceAttendanceIT`, `JMeter 05` |
| Sprint 2 — Duyệt Minh chứng (`/review`) & File Bảo mật | `12-Sprint2-Evidence-Review-And-File/` | `EvidenceReviewAndHistorySeleniumTest.java` | `EvidenceReviewIT`, `EvidenceFileIT` |
| Sprint 2 — Khiếu nại 2 vòng (SV → CVHT → Owner) & No-Show | `13-Sprint2-Appeals-2Round-Review/` | `AppealsWorkflowSeleniumTest.java` | `AppealIT`, `AppealWorkflowIT` |
| Sprint 2 — Phân công BCS/CVHT & Import Khoa/Sinh viên (0-PII) | `14-Sprint2-Admin-Assignments-And-Import/` | `AdminAssignmentsAndImportSeleniumTest.java` | `ClassAssignmentIT`, `StudentImportIT`, `JMeter 06` |
