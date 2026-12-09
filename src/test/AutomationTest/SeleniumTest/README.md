# QNU-Events Selenium 4 Full-Stack UI/E2E Automation Suite (Sprint 1 + Sprint 2)

Bộ kiểm thử giao diện người dùng (UI/E2E) toàn hệ thống (`QNU-Events-FE` + `QNU-Events-BE` + PostgreSQL 17) sử dụng **Java + Selenium 4 (Selenium Manager + CDP) + JUnit Jupiter** theo mô hình **Page Object Model (POM)**.

Tất cả các lớp kiểm thử đều kế thừa `BaseSeleniumTest` (gắn `@Tag("selenium")`) và **không chạy mặc định** khi thực thi `mvnw test` (chỉ chạy qua Maven profile `-Pselenium-test`).

---

## 1. Kiến trúc thư mục

```text
src/test/AutomationTest/SeleniumTest/
├── config/
│   ├── SeleniumConfig.java                     # Cấu hình FE/BE URL, browser, headless, timeout, APP_STORAGE_EVIDENCE_DIR, DB JDBC
│   ├── BaseSeleniumTest.java                   # WebDriver (Chrome/Edge), CDP viewport/offline/geolocation, JDK HttpClient fixture & teardown
│   ├── SeleniumDbHelper.java                   # JDBC helper V2-safe (reverse FK cleanup, bảo vệ DemoDataSeeder & qa_*, tôn trọng audit_logs immutable)
│   └── SeleniumTestDataFactory.java            # Builder payload Sprint 1/2, ImageIO JPEG/PNG hợp lệ, mã SV/Khoa tổng hợp 0-PII
├── pages/                                      # 11 Page Object Model (POM) bám sát QNU-Events-FE
│   ├── LoginPage.java                          # /login (hỗ trợ rememberMe)
│   ├── LayoutComponent.java                    # Sidebar 5 vai trò, Header, ConfirmDialog (role='dialog' h3), Logout & Logout All
│   ├── EventsPage.java                         # /events (lọc, tìm kiếm, phân trang, trạng thái chờ/hết suất)
│   ├── EventFormPage.java                      # /events/new, /events/:id/edit (Activity Categories, Metadata, GPS, PoolEditor)
│   ├── EventDetailPage.java                    # /events/:id (Control Panel, Pools, Waitlist/Cancel, QR/GPS/Evidence/Proxy, OwnEvidenceToggle)
│   ├── EventQrPage.java                        # /events/:id/qr (QR động 10s, trạng thái hoạt động/tạm dừng)
│   ├── HistoryPage.java                        # /history (KPI, bộ lọc trạng thái/sắp tới, MyEvidenceDialog blob viewer, hủy nhanh, mở khiếu nại)
│   ├── ReviewEvidencePage.java                 # /review (Hàng đợi duyệt minh chứng BCS/Owner, blob viewer, duyệt/từ chối kèm lý do)
│   ├── AppealsPage.java                        # AppealModal/Timeline (SV), /advisor/appeals (CVHT R1), /owner/appeals (Owner R2/NO_SHOW)
│   ├── AdminAssignmentsPage.java               # /admin/assignments (Gán, lọc theo lớp & thu hồi BCS/CVHT)
│   └── AdminImporterPage.java                  # /admin/imports (Danh mục tổ chức 4 bước & Nhập Sinh viên Dry-Run/Commit/R7 Notice)
├── AuthSeleniumTest.java                       # [Sprint 1 — 11 tests] Đăng nhập, F5, Logout, Deep-link, Route RBAC (/unauthorized)
├── EventManagementSeleniumTest.java            # [Sprint 1 — 6 tests]  Tạo/Sửa DRAFT, Validation, Optimistic Locking 2 tab, Preview-Publish
├── EventListSeleniumTest.java                  # [Sprint 1 — 5 tests]  Danh sách theo vai trò/lớp, Search debounce, 404, A11y & 375px
├── RegistrationSeleniumTest.java               # [Sprint 1 — 5 tests]  Đăng ký, F5, Waitlist khi full quota, Closed/Owner mode, 320px
├── DynamicQrAttendanceSeleniumTest.java        # [Sprint 1 — 5 tests]  Chiếu QR 10s, Copy token, Camera fallback, 0/3 -> 3/3 khóa UI, Offline
├── HistorySeleniumTest.java                    # [Sprint 1 — 3 tests]  EmptyState, KPI, cập nhật sau QR check-in, RBAC & 320px
├── AuthHardeningAndRbacSeleniumTest.java       # [Sprint 2 — 3 tests]  Sidebar 5 vai trò, Ma trận chặn route 5 vai trò, RememberMe Cookie + Logout All
├── EventSprint2LifecycleSeleniumTest.java      # [Sprint 2 — 3 tests]  Categories/Metadata/GPS/Pools, EventControlPanel, Hủy sự kiện & CancelNotice
├── RegistrationWaitlistCancelSeleniumTest.java # [Sprint 2 — 2 tests]  Pool + Waitlist + Hủy >12h tự đôn hạng #2, Khóa hủy <12h (miễn waitlist)
├── AttendanceSprint2SeleniumTest.java          # [Sprint 2 — 3 tests]  CDP GPS ngoài/trong bán kính, Fake JPEG guard + Evidence upload + OwnViewer, Proxy
├── EvidenceReviewAndHistorySeleniumTest.java   # [Sprint 2 — 1 test]   BCS duyệt minh chứng tự nộp & từ chối nộp thay (blob + reason), SV xem /history
├── AppealsWorkflowSeleniumTest.java            # [Sprint 2 — 2 tests]  Khiếu nại 2 vòng (SV R1 -> CVHT reject -> SV R2 -> Owner accept) & NO_SHOW_WAIVER
├── AdminAssignmentsAndImportSeleniumTest.java  # [Sprint 2 — 2 tests]  Phân công/Thu hồi BCS & CVHT, Tải mẫu + Dry-Run + Commit Khoa & SV 0-PII
└── README.md
```

**Tổng cộng:** **13 lớp kiểm thử** (`6` Sprint 1 + `7` Sprint 2) · **51 phương thức `@Test`** (`35` Sprint 1 + `16` Sprint 2) · **11 POM** · **4 lớp cấu hình/helper**.

---

## 2. Yêu cầu môi trường (Prerequisites)

1. **PostgreSQL 17** đang chạy (`docker compose up -d` tại `QNU-Events-BE`), schema đã migrate đủ Flyway `V1` + `V2`.
2. **Backend (`QNU-Events-BE`)** đang chạy với profile `dev` trên `http://localhost:8080` (`cookie-secure: false` cho localhost HTTP, `APP_STORAGE_EVIDENCE_DIR=./data/evidence`):
   ```powershell
   .\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=dev
   ```
3. **Frontend (`QNU-Events-FE`)** đang chạy trên `http://localhost:5173`:
   ```powershell
   npm run dev
   ```
4. **Google Chrome** hoặc **Microsoft Edge** đã cài đặt sẵn (Selenium 4 *Selenium Manager* tự động quản lý WebDriver).

---

## 3. Lệnh chạy kiểm thử (Maven CLI)

Thực thi tại thư mục gốc `QNU-Events-BE`:

```powershell
# 1. Kiểm tra biên dịch toàn bộ test sources (không mở trình duyệt)
.\mvnw.cmd -B -ntp test-compile

# 2. Chạy toàn bộ 13 lớp Selenium UI/E2E (mặc định Headless Chrome)
.\mvnw.cmd -B -ntp test -Pselenium-test

# 3. Chạy chỉ 7 lớp Sprint 2 mới
.\mvnw.cmd -B -ntp test -Pselenium-test -Dtest="AuthHardeningAndRbacSeleniumTest,EventSprint2LifecycleSeleniumTest,RegistrationWaitlistCancelSeleniumTest,AttendanceSprint2SeleniumTest,EvidenceReviewAndHistorySeleniumTest,AppealsWorkflowSeleniumTest,AdminAssignmentsAndImportSeleniumTest"

# 4. Chạy riêng 1 lớp hoặc 1 test case với trình duyệt hiển thị trực tiếp
.\mvnw.cmd -B -ntp test -Pselenium-test -Dselenium.headless=false -Dtest=AppealsWorkflowSeleniumTest
.\mvnw.cmd -B -ntp test -Pselenium-test -Dselenium.headless=false -Dtest=AttendanceSprint2SeleniumTest#s2Att01_gpsAttendanceOutOfRangeThenInsideRadiusAccepted

# 5. Chạy bằng Microsoft Edge
.\mvnw.cmd -B -ntp test -Pselenium-test -Dselenium.browser=edge
```

### Tùy chọn cấu hình (`-D...` / biến môi trường / `.env`)

| System Property | Biến môi trường | Mặc định | Ý nghĩa |
|---|---|---|---|
| `-Dfe.baseUrl` | `FE_BASE_URL` | `http://localhost:5173` | URL Frontend |
| `-Dapi.baseUrl` | `API_BASE_URL` | `http://localhost:8080` | URL Backend API |
| `-Dselenium.browser` | `SELENIUM_BROWSER` | `chrome` | Trình duyệt (`chrome` hoặc `edge`) |
| `-Dselenium.headless` | `SELENIUM_HEADLESS` | `true` | Chạy nền không cửa sổ (`true` / `false`) |
| `-Dselenium.timeoutSeconds` | `SELENIUM_TIMEOUT_SECONDS` | `15` | Timeout tường minh cho `WebDriverWait` (giây) |
| `-Dapp.storage.evidenceDir` | `APP_STORAGE_EVIDENCE_DIR` | `./data/evidence` | Thư mục lưu tệp ảnh minh chứng stub/upload |
| `-Ddb.enabled` | `DB_TEST_ENABLED` | `true` | Bật JDBC fixture setup & V2-safe teardown |
| `-Ddb.url` / `-Ddb.username` / `-Ddb.password` | `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/qnu_events` | Thông số kết nối PostgreSQL |

---

## 4. Kỹ thuật kiểm thử Sprint 2 & An toàn dữ liệu

- **Chrome DevTools Protocol (CDP):**
  - `Browser.grantPermissions` + `Emulation.setGeolocationOverride` cho phép giả lập tọa độ GPS chính xác (ngoài bán kính → tăng số lần thử `1/3`, trong bán kính QNU → `ACCEPTED`) không cần tương tác hộp thoại trình duyệt.
  - `Emulation.setDeviceMetricsOverride` kiểm thử responsive `320px` / `375px` không tràn ngang.
  - `Network.emulateNetworkConditions` giả lập mất mạng cho luồng điểm danh QR offline.
- **Tệp ảnh & CSV tổng hợp 100% 0-PII:**
  - `SeleniumTestDataFactory` tạo ảnh JPEG/PNG thật bằng `BufferedImage` + `ImageIO` (đạt kiểm tra magic bytes & decode của `EvidenceFileValidator`) và ảnh giả `.jpg` chứa text để kiểm thử negative upload.
  - Tệp CSV nhập Khoa (`SELD*`) và Sinh viên (`4999xxxxxx`) được sinh động hoàn toàn tổng hợp, không dùng dữ liệu sinh viên thật.
- **Dọn dẹp V2-safe & Bất biến Audit (`@AfterEach`):**
  - `SeleniumDbHelper.cleanupEvent` xóa bảng con theo thứ tự ngược khóa ngoại V2 (`student_restrictions` → ngắt self-FK `appeals.parent_appeal_id` → `appeals` → `attendance_evidences` → `attendance_attempts` → `attendances` → `registrations` → `event_pools` → `event_audience` → `notifications` → `events`) và xóa các tệp minh chứng tương ứng trong `APP_STORAGE_EVIDENCE_DIR`.
  - `SeleniumDbHelper.deleteTemporaryUser` tuyệt đối bảo vệ tài khoản `DemoDataSeeder` (`owner01`, `owner02`, `sv001`–`sv003`, `admin01`, `cvht01`, `bcs01`) và mọi tài khoản `qa_*`; đồng thời tôn trọng trigger `trg_audit_logs_immutable` (nếu user tạm đã phát sinh bản ghi `audit_logs`, chuyển `status = 'LOCKED'` thay vì vi phạm FK).

---

## 5. Ma trận bao phủ chức năng Sprint 2

| Lớp kiểm thử | Mã Test | Nghiệp vụ Sprint 2 bao phủ | Vai trò tham gia |
|---|---|---|---|
| `AuthHardeningAndRbacSeleniumTest` | `S2-AUTH-01..03` | Sidebar 5 vai trò, ma trận chặn route `/unauthorized`, `rememberMe` HTTP-only refresh cookie + CSRF + `Đăng xuất mọi thiết bị` | `STUDENT`, `BCS`, `CVHT`, `EVENT_OWNER`, `SYSTEM_ADMIN` |
| `EventSprint2LifecycleSeleniumTest` | `S2-EVT-01..03` | Danh mục hoạt động, Metadata mở rộng, cấu hình GPS, `PoolEditor`, `EventControlPanel` (`CLOSE_REG`/`OPEN_REG`/`CLOSE_ATT`/`AUTO_ATT`), Hủy sự kiện (`EventCancelNotice`) | `EVENT_OWNER`, `STUDENT` |
| `RegistrationWaitlistCancelSeleniumTest` | `S2-REG-01..02` | `Pool` giữ chỗ + `WAITING_LIST` + hủy >12h tự động đôn hạng `#2` sang `REGISTERED`; khóa hủy `<12h` đối với `REGISTERED` nhưng vẫn cho phép rời hàng chờ | `EVENT_OWNER`, `STUDENT` |
| `AttendanceSprint2SeleniumTest` | `S2-ATT-01..03` | Điểm danh `GPS` qua CDP (ngoài bán kính → trong bán kính), nộp minh chứng ảnh (`fake JPEG` bị chặn, `real JPEG` → `PENDING` + `OwnEvidenceToggle` blob viewer), `BCS` nộp minh chứng thay (`isProxy` + badge `Điểm danh thay`) | `STUDENT`, `BCS` |
| `EvidenceReviewAndHistorySeleniumTest` | `S2-REV-01` | `BCS` mở `/review`, xem ảnh bảo mật (blob), duyệt minh chứng tự nộp & kiểm tra bắt buộc nhập lý do khi từ chối minh chứng nộp thay; SV1/SV2 kiểm tra bộ lọc, KPI & `MyEvidenceDialog` tại `/history` | `BCS`, `STUDENT` |
| `AppealsWorkflowSeleniumTest` | `S2-APP-01..02` | Luồng khiếu nại 2 vòng đầy đủ (`SV` gửi Vòng 1 → `CVHT` từ chối `/advisor/appeals` → `SV` leo thang Vòng 2 → `Owner` chấp nhận `/owner/appeals` → `/history` cập nhật `ACCEPTED` + điểm); `NO_SHOW_WAIVER` chuyển thẳng `Owner`, không cho leo thang Vòng 2 | `STUDENT`, `CVHT`, `EVENT_OWNER` |
| `AdminAssignmentsAndImportSeleniumTest` | `S2-ADM-01..02` | `/admin/assignments` gán/lọc/thu hồi `BCS` và `CVHT`; `/admin/imports` tải mẫu CSV, Dry-Run & Commit Khoa tổng hợp + Partial Import Sinh viên 0-PII (lọc/tìm `ROW_INVALID_STUDENT_ID_FORMAT`, `ConfirmDialog`, `post-commit-security-notice` R7) | `SYSTEM_ADMIN` |
