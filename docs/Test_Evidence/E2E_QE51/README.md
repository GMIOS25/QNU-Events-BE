# Hồ sơ Bằng chứng Kiểm thử E2E Toàn luồng Sprint 1–3 (`QE-51` / `NFR-QUAL-009`)

> **User Story:** `QE-51` — `[NFR-QUAL-009]` Kiểm thử tích hợp End-to-End & Phủ định phân quyền 5 vai trò toàn hệ thống (*In Progress*)  
> **Task hiện tại:** `[QA-E2E]` Kiểm thử E2E Selenium/Playwright toàn luồng Sprint 1–3 & báo cáo nghiệm thu  
> **Owner QA:** Đội ngũ QA / A2 (`@YangKlee`)  
> **Ngày thu thập (`UTC+7`):** `20/12/2026`  
> **Báo cáo nghiệm thu:** [`docs/test/sprint3-e2e-acceptance-test-report.md`](../../test/sprint3-e2e-acceptance-test-report.md)  
> **Báo cáo lỗi (tách riêng Bug BE / Bug FE):** [`docs/test/sprint3-e2e-bug-report.md`](../../test/sprint3-e2e-bug-report.md)  
> **Bằng chứng subtask `QE-50` đã hoàn thành:** [`docs/Test_Evidence/RBAC_QE50/`](../RBAC_QE50/README.md)

---

## 1. Môi trường & Commit SHA xác minh (`R1`)

| Hạng mục | Giá trị thực tế |
|---|---|
| **Backend (`QNU-Events-BE`)** | nhánh `test/QE-51-e2e-integration-and-rbac-negative` · base trước QE-51 E2E: `43029ef929846e4a5ef07e15a12d325a74d5ba17` (`ac7f97b` gốc + 3 commit `QE-50`) |
| **Frontend (`QNU-Events-FE`, READ-ONLY)** | nhánh `develop` @ `8a07a8551da2442fb963fece6cd8257dd487c67e` (`git status --short`: `?? PR_DESCRIPTION.md`) |
| **OS / Phần cứng** | Windows 11 Home Single Language (`10.0.26300`, Build `26300`) · Intel Core `i5-12450H` (`8C/12T`) · `15,70 GB` RAM |
| **Java / Maven / Node** | Java `25.0.4` LTS (bytecode `21`) · Maven `3.9.16` · Node `v24.18.0` · npm `11.16.0` |
| **Docker / Database** | Docker Engine `29.6.2` · PostgreSQL `17.11` (`postgres:17-alpine`, `127.0.0.1:5432/qnu_events`) |
| **Browser** | Google Chrome `159.0.8154.108` · Playwright Chromium · Vite `8.3.6` (`http://localhost:5173`) |

---

## 2. Danh mục Tệp Log (UTF-8 không BOM)

| Tệp | Nội dung chính | Kết quả tóm tắt |
|---|---|---|
| [`01_backend_e2e_full_lifecycle_it.txt`](01_backend_e2e_full_lifecycle_it.txt) | Chạy riêng `Sprint1To3FullLifecycleE2EIT` (`E2E-01..E2E-06`) trên PG `17.11` | **6/6 PASS** (`0` fail, `0` error, `0` skip) · `BUILD SUCCESS` |
| [`02_full_backend_verify_integration.txt`](02_full_backend_verify_integration.txt) | Tóm tắt toàn bộ `.\mvnw.cmd -B -ntp verify -Pintegration` (cấu hình Hikari CI) | **1.201/1.201 Unit + 615/615 IT = 1.816/1.816 PASS** · `0` Selenium · `BUILD SUCCESS` (`14:36 min`) |
| [`03_fe_readonly_gates_and_playwright_e2e.txt`](03_fe_readonly_gates_and_playwright_e2e.txt) | Kết quả read-only FE: `oxlint`, `tsc`, `vitest`, `vite build`, `npm audit`, `npm run e2e` (12 specs) | Lint `0/0`, Typecheck `0`, Vitest **1.022/1.022**, Build `0`, Playwright **86/86**, `npm audit`: **1 Critical (`vite@8.3.6`)**, `--omit=dev`: `0` |
| [`04_selenium_sprint1_to_3_full_lifecycle.txt`](04_selenium_sprint1_to_3_full_lifecycle.txt) | Chạy riêng `Sprint1To3FullLifecycleSeleniumTest` trên live BE `:8080` + FE `:5173` + PG `17.11` | **5/5 PASS** (`0` fail, `0` error, `0` skip) · `BUILD SUCCESS` (`95.79 s`) |
| [`05_selenium_full_regression_sprint1_to_3.txt`](05_selenium_full_regression_sprint1_to_3.txt) | Hồi quy toàn bộ `.\mvnw.cmd -B -ntp test -Pselenium-test` (15 class / 60 test) | **57/60 PASS**, `1` fail (assert cũ Sprint 1 vs `QE-102`), `2` error (`Toast.tsx` che click — `BUG-FE-06`) |
| [`06_live_bug_reproduction_probe_log.txt`](06_live_bug_reproduction_probe_log.txt) | Probe HTTP/Playwright trực tiếp tái hiện `BUG-BE-01..05` và `BUG-FE-01..05` + dọn dẹp fixture | Xác nhận thực nghiệm `BUG-BE-01..05`, `BUG-FE-01`, `BUG-FE-03`, `BUG-FE-05`; ghi chú `BUG-FE-02` & `BUG-FE-04` |

> **Ghi chú trung thực (`R1`) cho dòng `BUG-FE-02` trong log `06`:** Script probe kiểm tra `aside a[href="/events"]` ngay khi rời `/login` trước khi thanh bên hoàn tất hydrate nên in `has /events=false`; ảnh chụp thực tế [`BUG-FE-02_CvhtEventsEmptyMisleadingText.png`](screenshots/BUG-FE-02_CvhtEventsEmptyMisleadingText.png) xác nhận trực quan mục **`Sự kiện`** **CÓ** hiển thị ở sidebar của `CVHT` và màn hình chính hiển thị *"Khám phá sự kiện"* / *"Chưa có sự kiện dành cho lớp bạn"*.

---

## 3. Danh mục Ảnh chụp Màn hình (`screenshots/` — 18 PNG)

### 3.1 Luồng Nghiệm thu Toàn trình E2E (`E2E-UI-01..15`)

| Tệp ảnh | Hành trình / Xác minh |
|---|---|
| [`E2E-UI-01_EventCreatedPublished.png`](screenshots/E2E-UI-01_EventCreatedPublished.png) | Owner tạo mới & công bố sự kiện `DYNAMIC_QR` (`PUBLISHED`, hiện nút `Màn hình chiếu QR`) |
| [`E2E-UI-02_StudentQrCheckInAccepted.png`](screenshots/E2E-UI-02_StudentQrCheckInAccepted.png) | Sinh viên 1 đăng ký và điểm danh thành công bằng token Dynamic QR thật |
| [`E2E-UI-03_BcsReviewSecureBlobAndReject.png`](screenshots/E2E-UI-03_BcsReviewSecureBlobAndReject.png) | Ban cán sự xem ảnh minh chứng qua `blob:` bảo mật trên `/review` và từ chối kèm lý do |
| [`E2E-UI-04_StudentRound1AppealTimeline.png`](screenshots/E2E-UI-04_StudentRound1AppealTimeline.png) | Sinh viên 2 gửi khiếu nại Vòng 1 (`EVIDENCE_REJECTED`) và hiển thị timeline trên `/history` |
| [`E2E-UI-05_OwnerParticipantsMonitor.png`](screenshots/E2E-UI-05_OwnerParticipantsMonitor.png) | Owner mở bảng `Theo dõi người tham gia` trên `/events/:id/qr` hiển thị cả SV1 & SV2 |
| [`E2E-UI-06_OwnerExportModalCsvSuccess.png`](screenshots/E2E-UI-06_OwnerExportModalCsvSuccess.png) | Modal `Xuất báo cáo` tải xuống tệp `.csv` thật qua CDP (UTF-8 BOM, 15 cột, 2 dòng `ACCEPTED`) |
| [`E2E-UI-07_AdminExportsXlsxSuccess.png`](screenshots/E2E-UI-07_AdminExportsXlsxSuccess.png) | Admin `/admin/exports` tìm sự kiện và tải xuống tệp `.xlsx` thật qua CDP (`PK\x03\x04`) |
| [`E2E-UI-08_StudentRestrictionBlockedRegister.png`](screenshots/E2E-UI-08_StudentRestrictionBlockedRegister.png) | Sinh viên bị chặn đăng ký `403 STUDENT_PENALIZED` + `penalized-details-strip` |
| [`E2E-UI-09_StudentRestrictionPausedBanner.png`](screenshots/E2E-UI-09_StudentRestrictionPausedBanner.png) | Banner `PAUSED` màu vàng sau khi sinh viên gửi đơn `NO_SHOW_WAIVER` |
| [`E2E-UI-10_OwnerRestrictionLiftSuccess.png`](screenshots/E2E-UI-10_OwnerRestrictionLiftSuccess.png) | Owner gỡ chế tài thủ công trên `/owner/restrictions` thành công (`LIFTED` trong DB) |
| [`E2E-UI-11_CalendarOwnerWeekMonth.png`](screenshots/E2E-UI-11_CalendarOwnerWeekMonth.png) | `/calendar` góc nhìn `EVENT_OWNER` (Tuần/Tháng) hiển thị đủ `PUBLISHED`, `DRAFT`, `CANCELLED` kèm lý do |
| [`E2E-UI-12_OfflineQrQueuedPending.png`](screenshots/E2E-UI-12_OfflineQrQueuedPending.png) | CDP offline mode: lượt quét QR được đưa vào hàng đợi `Chờ đồng bộ` |
| [`E2E-UI-13_OfflineQrSyncedAccepted.png`](screenshots/E2E-UI-13_OfflineQrSyncedAccepted.png) | Kết nối mạng lại: đồng bộ thành công và ghi nhận `ACCEPTED` |
| [`E2E-UI-14_AdminIssuedResetLinkDialog.png`](screenshots/E2E-UI-14_AdminIssuedResetLinkDialog.png) | Admin `/admin/users` phát liên kết đặt lại mật khẩu (`PASSWORD_RESET`) một lần |
| [`E2E-UI-15_AuditLogDetailDrawer.png`](screenshots/E2E-UI-15_AuditLogDetailDrawer.png) | Admin `/admin/audit-logs` deep-link theo `targetId` và mở drawer chi tiết JSON |

### 3.2 Bằng chứng Tái hiện Lỗi Frontend (`BUG-FE-01..03`, kèm bằng chứng `BUG-FE-06`)

| Tệp ảnh | Bug ID | Điểm nổi bật trên ảnh |
|---|---|---|
| [`BUG-FE-01_GpsEventNoParticipantsMonitorEntry.png`](screenshots/BUG-FE-01_GpsEventNoParticipantsMonitorEntry.png) | `BUG-FE-01` | Sự kiện `GPS` đã công bố: không có `Màn hình chiếu QR`, không có nút mở `EventParticipantsMonitor` |
| [`BUG-FE-02_CvhtEventsEmptyMisleadingText.png`](screenshots/BUG-FE-02_CvhtEventsEmptyMisleadingText.png) | `BUG-FE-02` | Sidebar `CVHT` có mục `Sự kiện` active; nội dung hiển thị *"Khám phá sự kiện"* / *"Chưa có sự kiện dành cho lớp bạn"* dù `/calendar` có sự kiện |
| [`BUG-FE-03_CatalogImportStalePreviewNotInvalidated.png`](screenshots/BUG-FE-03_CatalogImportStalePreviewNotInvalidated.png) | `BUG-FE-03` (+ `BUG-FE-06`) | Dropdown đã đổi sang `CREATE_ONLY`, báo cáo vẫn ghi `UPSERT`, nút `Xác nhận nhập dữ liệu` vẫn bật; Toast góc dưới phải đè lên khu vực báo cáo |

---

## 4. Lệnh Tái hiện (Reproduction Commands)

```powershell
# 1. Reset sạch PostgreSQL 17
Set-Location "d:\QNU-EVENT\QNU-Events-BE"
docker compose down -v; docker compose up -d

# 2. Backend E2E suite riêng
$env:DB_POOL_SIZE="12"; $env:SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE="1"; $env:SPRING_DATASOURCE_HIKARI_IDLE_TIMEOUT="10000"
.\mvnw.cmd -B -ntp verify -Pintegration "-Dtest=NO_UNIT_TESTS" "-Dsurefire.failIfNoSpecifiedTests=false" "-DfailIfNoTests=false" "-Dit.test=Sprint1To3FullLifecycleE2EIT"

# 3. Full Backend verify -Pintegration
.\mvnw.cmd -B -ntp verify -Pintegration

# 4. Frontend read-only gates & Playwright E2E
Set-Location "d:\QNU-EVENT\QNU-Events-FE"
npm run lint; npm run typecheck; npm run test -- --run; npm run build; npm run e2e
npm audit --package-lock-only; npm audit --package-lock-only --omit=dev

# 5. Live Full-Stack Selenium E2E & Regression (khi BE :8080 và FE :5173 đang chạy)
Set-Location "d:\QNU-EVENT\QNU-Events-BE"
.\mvnw.cmd -B -ntp test -Pselenium-test "-Dtest=Sprint1To3FullLifecycleSeleniumTest" "-De2e.evidence.dir=docs/Test_Evidence/E2E_QE51/screenshots"
.\mvnw.cmd -B -ntp test -Pselenium-test
```

---

## 5. Kiểm tra Bảo mật & Rà soát Che dữ liệu (`R7`)

- Toàn bộ 6 tệp log được ghi chuẩn **UTF-8 không BOM**, không chứa byte `NUL` (UTF-16).
- Mọi chuỗi JWT (bắt đầu bằng `eyJhbGci...`) trong log được thay thế bằng `<REDACTED_JWT>`.
- Toàn bộ tài khoản, MSSV (`4997xxxxxx`, `4998xxxxxx`, `4999xxxxxx`), email (`@example.invalid`, `@example.test`), và dữ liệu import trong test đều là dữ liệu tổng hợp (**0 PII sinh viên thật**).
