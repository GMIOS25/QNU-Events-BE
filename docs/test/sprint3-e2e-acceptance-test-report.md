# Báo cáo Nghiệm thu Kiểm thử Tích hợp End-to-End Sprint 1–3 — QNU-Events (`QE-51` / `NFR-QUAL-009`)

> **Dự án:** QNU-Events — Hệ thống Quản lý và Điểm danh Sự kiện Trường Đại học Quy Nhơn  
> **User Story:** `QE-51` (`[NFR-QUAL-009]` Kiểm thử tích hợp End-to-End & Phủ định phân quyền 5 vai trò toàn hệ thống, *In Progress*)  
> **Phạm vi hoàn thành:**  
> - `[QA-RBAC/Subsumed QE-50]` — Đã xong ([`sprint3-rbac-negative-test-report.md`](sprint3-rbac-negative-test-report.md), commit `b016b1c`, `7268049`, `43029ef`)  
> - `[QA-E2E]` — Kiểm thử E2E Selenium/Playwright toàn luồng Sprint 1–3 & báo cáo nghiệm thu (tài liệu này)  
> **QA Owner:** Đội ngũ QA / A2 (`@YangKlee`)  
> **Ngày thực thi (`UTC+7`):** `20/12/2026`  
> **Thư mục bằng chứng:** [`docs/Test_Evidence/E2E_QE51/`](../Test_Evidence/E2E_QE51/README.md)  
> **Báo cáo lỗi chuẩn (tách Bug BE & Bug FE):** [`docs/test/sprint3-e2e-bug-report.md`](sprint3-e2e-bug-report.md)

---

## 1. Kết luận Nghiệm thu (Acceptance Verdict)

> **KẾT LUẬN: ĐẠT CÓ ĐIỀU KIỆN (`PASS WITH CONDITIONS`)**
>
> Toàn bộ các hành trình nghiệp vụ cốt lõi End-to-End Sprint 1–3 (Tạo/Sửa/Công bố sự kiện → Đăng ký/Waitlist/Hủy → Điểm danh QR/GPS/Evidence/Proxy/Offline Sync → Duyệt minh chứng BCS & Secure Viewer → Khiếu nại 2 vòng CVHT/Owner → No-show/Phạt 7 ngày/Waiver/Gỡ thủ công → Lịch 3 góc nhìn → Theo dõi người tham gia → Export CSV/XLSX thật → Quản trị tài khoản/Reset Password/Audit Logs → Import Danh mục & Sinh viên) đều **đạt 100%** trên tầng Backend Unit/IT (`1.816/1.816`), Frontend Unit/Lint/Typecheck/Build (`1.022/1.022`), Playwright mocked E2E (`86/86`), RBAC Selenium (`4/4`), và Selenium E2E toàn luồng mới (`5/5`).
>
> Tuy nhiên, **chưa khuyến nghị go-live Production** cho tới khi khắc phục **3 lỗi mức High** đang mở (chi tiết tại [`sprint3-e2e-bug-report.md`](sprint3-e2e-bug-report.md)):
> 1. **`BUG-BE-01` (High — SoD):** Tài khoản kép `STUDENT + CLASS_REPRESENTATIVE` tự duyệt minh chứng của chính mình (`HTTP 200`, `ACCEPTED`).
> 2. **`BUG-BE-02` (High — `R9` Hardening):** Tài khoản `must_change_password = true` vẫn gọi trực tiếp được API nghiệp vụ (`GET /api/v1/auth/me`, `GET /api/v1/events` trả `HTTP 200`).
> 3. **`BUG-FE-05` (High — Dev Security / `SEC3-01`):** `vite@8.3.6` tồn tại lỗ hổng Critical `GHSA-p4f5-76q4-ffq7` kết hợp `server.host: true` trong `vite.config.ts` (runtime production `--omit=dev`: `0` lỗ hổng).

---

## 2. Hồ sơ Môi trường & Commit SHA (`R1`)

| Hạng mục | Giá trị thực tế |
|---|---|
| **Backend (`QNU-Events-BE`)** | nhánh `test/QE-51-e2e-integration-and-rbac-negative`, base `43029ef929846e4a5ef07e15a12d325a74d5ba17` (`ac7f97b` gốc; **`0` tệp sửa trong `src/main/**`**) |
| **Frontend (`QNU-Events-FE`, READ-ONLY)** | nhánh `develop` @ `8a07a8551da2442fb963fece6cd8257dd487c67e` (`git status --short` bất biến: `?? PR_DESCRIPTION.md`) |
| **Hệ điều hành / Phần cứng** | Microsoft Windows 11 Home Single Language (`10.0.26300`, Build `26300`) · Intel Core `i5-12450H` (`8C/12T`) · `15,70 GB` RAM |
| **Java / Maven / Node** | Java `25.0.4` LTS (target bytecode `21`) · Spring Boot `4.1.2` · Maven `3.9.16` · Node `v24.18.0` · npm `11.16.0` |
| **Docker / PostgreSQL** | Docker Engine `29.6.2` · **`PostgreSQL 17.11`** (`postgres:17-alpine`, `127.0.0.1:5432/qnu_events`) |
| **Trình duyệt & Dev Server** | Google Chrome `159.0.8154.108` · Playwright Chromium · Vite `8.3.6` (`http://localhost:5173`) |
| **Biến Hikari CI (`QE-84`)** | `DB_POOL_SIZE=12`, `SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE=1`, `SPRING_DATASOURCE_HIKARI_IDLE_TIMEOUT=10000` |

> [!NOTE]
> **Ghi chú minh bạch `twg` Jira (`R10` / `R12`):** Tài khoản `twg` hiện tại không có quyền truy cập `QE-51` / `QE-50`, nên toàn bộ báo cáo, test evidence và bug report được lưu/commit trong `QNU-Events-BE` và không chỉnh sửa `docs/scrum/jira-change-log.md`.

---

## 3. Tổng hợp Kết quả Thực thi Đa tầng (`R1` / `R2`)

| # | Tầng kiểm thử | Bộ test / Phạm vi | Tổng | Đạt | Fail | Error | Skip | Thời lượng | Bằng chứng |
|---:|---|---|---:|---:|---:|---:|---:|---:|---|
| 1 | **QE-50 (Subtask hoàn thành)** | `RoleMatrixTest` (`476/476`), `RbacFiveRoleNegativeIT` (`10/10`), `RbacFiveRoleNegativeSeleniumTest` (`4/4`), `AuthHardeningAndRbacSeleniumTest` (`3/3`), `35` HTTP probes | — | **100%** | 0 | 0 | 0 | — | [`sprint3-rbac-negative-test-report.md`](sprint3-rbac-negative-test-report.md) |
| 2 | **BE Full-Lifecycle E2E IT (Mới)** | `Sprint1To3FullLifecycleE2EIT` (`E2E-01..E2E-06`) trên PG `17.11` | **6** | **6** | 0 | 0 | 0 | `81.69 s` | [`01_backend_e2e_full_lifecycle_it.txt`](../Test_Evidence/E2E_QE51/01_backend_e2e_full_lifecycle_it.txt) |
| 3 | **BE Full `verify -Pintegration`** | Surefire Unit (`1.201`) + Failsafe IT (`615`, gồm `RbacFiveRoleNegativeIT` `10` + `Sprint1To3FullLifecycleE2EIT` `6`, `0` Selenium) | **1.816** | **1.816** | 0 | 0 | 0 | `14:36 min` | [`02_full_backend_verify_integration.txt`](../Test_Evidence/E2E_QE51/02_full_backend_verify_integration.txt) |
| 4 | **FE Lint (`oxlint`)** | `202` tệp nguồn, `115` quy tắc | — | **0 warn / 0 err** | 0 | 0 | 0 | `205 ms` | [`03_fe_readonly_gates_and_playwright_e2e.txt`](../Test_Evidence/E2E_QE51/03_fe_readonly_gates_and_playwright_e2e.txt) |
| 5 | **FE Typecheck & Build** | `tsc -b --noEmit` & `tsc -b && vite build` | — | **EXIT 0** | 0 | 0 | 0 | `1.97 s` *(build)* | [`03_fe_readonly_gates_and_playwright_e2e.txt`](../Test_Evidence/E2E_QE51/03_fe_readonly_gates_and_playwright_e2e.txt) |
| 6 | **FE Unit/Component (`vitest`)** | `92` file test React/API/Utils | **1.022** | **1.022** | 0 | 0 | 0 | `93.69 s` | [`03_fe_readonly_gates_and_playwright_e2e.txt`](../Test_Evidence/E2E_QE51/03_fe_readonly_gates_and_playwright_e2e.txt) |
| 7 | **FE Playwright E2E (mocked API)** | `12` file spec Chromium (`admin-users`, `audit-logs`, `auth-and-routes`, `calendar`, `calendar-layout`, `cancel-registration`, `event-export`, `event-participants`, `no-show-restriction`, `owner-flow`, `password`, `student-import`) | **86** | **86** | 0 | 0 | 0 | `1.7 m` | [`03_fe_readonly_gates_and_playwright_e2e.txt`](../Test_Evidence/E2E_QE51/03_fe_readonly_gates_and_playwright_e2e.txt) |
| 8 | **FE Dependency Audit** | `npm audit --package-lock-only` vs `--omit=dev` | — | `--omit=dev`: **0** | **1 Crit** *(dev)* | 0 | 0 | — | [`03_fe_readonly_gates_and_playwright_e2e.txt`](../Test_Evidence/E2E_QE51/03_fe_readonly_gates_and_playwright_e2e.txt) |
| 9 | **Live Selenium E2E Suite (Mới)** | `Sprint1To3FullLifecycleSeleniumTest` trên BE `:8080` + FE `:5173` + PG `17.11` | **5** | **5** | 0 | 0 | 0 | `95.79 s` | [`04_selenium_sprint1_to_3_full_lifecycle.txt`](../Test_Evidence/E2E_QE51/04_selenium_sprint1_to_3_full_lifecycle.txt) + `15` PNG |
| 10 | **Full Selenium Regression** | Toàn bộ `15` class Selenium (`-Pselenium-test`) | **60** | **57** | **1** *(drift)* | **2** *(Toast)* | 0 | `08:11 min` | [`05_selenium_full_regression_sprint1_to_3.txt`](../Test_Evidence/E2E_QE51/05_selenium_full_regression_sprint1_to_3.txt) |
| 11 | **Live Bug Repro Probes** | Tái hiện thực nghiệm `BUG-BE-01..05` & `BUG-FE-01..05` | **10** | — | — | — | — | `31 s` | [`06_live_bug_reproduction_probe_log.txt`](../Test_Evidence/E2E_QE51/06_live_bug_reproduction_probe_log.txt) + `3` PNG |

### Phân tích trung thực 3 ca chưa xanh ở Full Selenium Regression (`R1` / `R2`)

1. **`EventManagementSeleniumTest.tcEvt018_019_020_023_previewModalCancelCheckboxGatingAndPublish:249` (1 Failure — QA Test Drift, KHÔNG phải bug sản phẩm):**
   - *Lỗi ghi nhận:* `Sự kiện PUBLISHED không được hiển thị nút Chỉnh sửa ==> expected: <false> but was: <true>`.
   - *Nguyên nhân:* Assertion này viết từ Sprint 1. Sang Sprint 3, tính năng **`QE-102`** (`EventFormPublishedEdit.test.tsx`) chủ đích cho phép `EVENT_OWNER` chỉnh sửa sự kiện `PUBLISHED` (chỉ sửa trường an toàn nếu đã có đăng ký, hoặc cảnh báo quay về `DRAFT` nếu 0 đăng ký). Cần cập nhật test Sprint 1 cho khớp đặc tả `QE-102` (không hạ chuẩn assertion tùy tiện trong phạm vi `QE-51`).
2. **`AdminAssignmentsAndImportSeleniumTest.s2Adm01` & `s2Adm02` (2 Errors — `ElementClickInterceptedException`):**
   - *Lỗi ghi nhận:* Toast notification góc dưới phải (`Toast.tsx:48-54`, `fixed bottom-4 right-4 z-50 pointer-events-auto`, tự ẩn sau 4 giây) che nút `"Thu hồi"` trong `/admin/assignments` (`point 1312, 607`) và che ô `"Tìm kiếm lỗi và cảnh báo"` trong `/admin/imports` (`point 1100, 499`).
   - *Phân loại:* Ghi nhận là lỗi UX/Overlay thực tế **`BUG-FE-06`** (Low) tại [`sprint3-e2e-bug-report.md`](sprint3-e2e-bug-report.md).

---

## 4. Ma trận Truy vết Hành trình End-to-End (`E2E-01` → `E2E-16`)

| Mã | Hành trình nghiệp vụ Sprint 1–3 | BE IT (`Sprint1To3FullLifecycleE2EIT`) | Live Selenium (`Sprint1To3FullLifecycleSeleniumTest`) | Playwright FE (mocked) | Kết quả |
|---|---|---|---|---|---|
| `E2E-01` | Tạo sự kiện `DYNAMIC_QR` → Sửa → Preview & Công bố (`PUBLISHED`) | `e2e01` | `e2eUi01` (`E2E-UI-01`) | `owner-flow.spec.ts` | **PASS** |
| `E2E-02` | Đăng ký giữ chỗ, Quota Pool, Waitlist FIFO, hủy trước mốc 12h & tự động đôn Waitlist | `e2e01` | `e2eUi01` *(đăng ký)* | `cancel-registration.spec.ts` | **PASS** |
| `E2E-03` | Điểm danh Dynamic QR trực tiếp & giới hạn lượt thử | `e2e01` | `e2eUi01` (`E2E-UI-02`) | — | **PASS** |
| `E2E-04` | Điểm danh GPS (ngoài biên từ chối / trong biên `ACCEPTED`) | `e2e02` | `AttendanceSprint2SeleniumTest` | — | **PASS** |
| `E2E-05` | Nộp ảnh minh chứng → BCS xem ảnh `blob:` bảo mật & duyệt/từ chối | `e2e01` | `e2eUi01` (`E2E-UI-03`) | — | **PASS** |
| `E2E-06` | Điểm danh hộ (`Proxy`) bị BCS từ chối → Khiếu nại Vòng 1 → CVHT chấp nhận | `e2e03` | `AttendanceSprint2SeleniumTest` | — | **PASS** |
| `E2E-07` | Khiếu nại 2 vòng (`EVIDENCE_REJECTED` → CVHT bác → Phúc khảo Vòng 2 → Owner chấp nhận → `/history` cập nhật điểm) | `e2e01` | `e2eUi01` (`E2E-UI-04`) | — | **PASS** |
| `E2E-08` | `EventParticipantsMonitor` & Export CSV (UTF-8 BOM, 15 cột) / XLSX (`PK\x03\x04`) thật từ `/events/:id/qr` và `/admin/exports` | `e2e01`, `e2e02` | `e2eUi01` (`E2E-UI-05..07`) | `event-participants.spec.ts`, `event-export.spec.ts` | **PASS** *(trừ `BUG-FE-01` với GPS/EVIDENCE)* |
| `E2E-09` | Chế tài No-show 7 ngày (`ACTIVE`) → Banner + chặn đăng ký `403 STUDENT_PENALIZED` | `e2e01` | `e2eUi02` (`E2E-UI-08`) | `no-show-restriction.spec.ts` | **PASS** |
| `E2E-10` | Đơn `NO_SHOW_WAIVER` → `PAUSED` banner → Chấp nhận chỉ gỡ phạt, KHÔNG cộng điểm danh/điểm | `e2e04` | `e2eUi02` (`E2E-UI-09`) | `no-show-restriction.spec.ts` | **PASS** |
| `E2E-11` | Owner từ chối Waiver & gỡ chế tài thủ công trên `/owner/restrictions` → DB `LIFTED` → đăng ký lại OK | `e2e01` | `e2eUi02` (`E2E-UI-10`) | `no-show-restriction.spec.ts` | **PASS** |
| `E2E-12` | Lịch sự kiện `/calendar` chế độ Tuần/Tháng cho 3 góc nhìn `STUDENT`, `CVHT`, `EVENT_OWNER` (`DRAFT` + `CANCELLED` reason) | `e2e01` *(API)* | `e2eUi03` (`E2E-UI-11`) | `calendar.spec.ts`, `calendar-layout.spec.ts` | **PASS** |
| `E2E-13` | Hàng đợi điểm danh QR ngoại tuyến (CDP offline → `offline-queue-bar` & `event-offline-queue-panel` `Chờ đồng bộ`) | `e2e01`, `e2e02` | `e2eUi04` (`E2E-UI-12`) | — | **PASS** |
| `E2E-14` | Tự động/thủ công đồng bộ khi kết nối mạng lại → `ACCEPTED` | `e2e01`, `e2e02` | `e2eUi04` (`E2E-UI-13`) | — | **PASS** |
| `E2E-15` | Admin `/admin/users`: cấp role `EVENT_OWNER`, phát reset-link → `/set-password` → đổi MK → khóa/mở khóa → thu hồi JWT cũ → tra cứu Audit Logs | `e2e05` | `e2eUi05` (`E2E-UI-14..15`) | `admin-users.spec.ts`, `password.spec.ts`, `audit-logs.spec.ts` | **PASS** |
| `E2E-16` | Import danh mục 4 bước (Khoa→Ngành→CTĐT→Lớp) & sinh viên tổng hợp (0 PII) → Công bố/Hủy → Export rỗng 0 dòng | `e2e06` | `AdminAssignmentsAndImportSeleniumTest` *(bị Toast che click — `BUG-FE-06`)* | `student-import.spec.ts` | **PASS BE/PW** *(`BUG-FE-03`, `BUG-FE-06` mở)* |

---

## 5. Tổng quan Lỗi Phát hiện (Tách riêng BE & FE)

Chi tiết đầy đủ theo chuẩn QA Bug Report xem tại [`docs/test/sprint3-e2e-bug-report.md`](sprint3-e2e-bug-report.md):

| Phân hệ | Critical | High | Medium | Low | Tổng | ID chính |
|---|---:|---:|---:|---:|---:|---|
| **Backend (`BUG-BE-*`)** | 0 | **2** | 1 | 2 | **5** | `BUG-BE-01` (SoD), `BUG-BE-02` (`must_change_password`), `BUG-BE-03` (`CVHT` `/events`), `BUG-BE-04` (`EventSummary`), `BUG-BE-05` (`403/404`) |
| **Frontend (`BUG-FE-*`)** | 0 | **1** | 3 | 2 | **6** | `BUG-FE-01` (GPS monitor), `BUG-FE-02` (`CVHT` `/events` UX), `BUG-FE-03` (Stale preview), `BUG-FE-04` (render `setState`), `BUG-FE-05` (`vite@8.3.6` CVE), `BUG-FE-06` (Toast overlay) |
| **Tổng cộng** | **0** | **3** | **4** | **4** | **11** | — |

---

## 6. Rà soát Tuân thủ Quy định (`R1–R8`)

- **`R1` (Trung thực dữ liệu):** Mọi số liệu, log, ảnh chụp đều xuất phát trực tiếp từ lần chạy thực trên PostgreSQL `17.11` & Chrome `159`; giữ nguyên kết quả 57/60 của full Selenium regression và ghi chú rõtiming nuance của probe `BUG-FE-02`.
- **`R2` (Chất lượng test):** `0` `@Disabled`, `0` `-DskipTests`, `0` hạ chuẩn assertion; xử lý lỗi test fixture (`e2e03`, `e2e05`, `e2e06`, `e2eUi04`) đúng nguyên nhân gốc.
- **`R3` / `R4` (Branch & Commit):** 1 nhánh `test/QE-51-e2e-integration-and-rbac-negative` = 1 Jira key `QE-51`; commit atomic theo Conventional Commits kết thúc bằng `[QE-51]`.
- **`R5` (Build Gate):** Đã xác minh mặc định `.\mvnw.cmd -B -ntp verify` xanh (`BUILD SUCCESS`, `0` Selenium) trước khi commit.
- **`R7` (Bảo mật & PII):** `0` JWT thô trong bằng chứng (`<REDACTED_JWT>`), `0` bí mật thật, `0` PII sinh viên thật (dữ liệu tổng hợp `@example.invalid`, `000000000000`, `4997/4998/4999xxxxxx`), UTF-8 không BOM.
- **`R8` (Phạm vi):** `0` tệp sửa trong `QNU-Events-BE/src/main/**` hoặc `docs/security/**`; `QNU-Events-FE` hoàn toàn read-only (`?? PR_DESCRIPTION.md`). Không stage thư mục untracked `data/` và không push khi chưa được yêu cầu.

---

## 7. Danh sách Commit trên `QNU-Events-BE` (`test/QE-51-e2e-integration-and-rbac-negative`)

| Thứ tự | Phạm vi commit | Thông điệp commit |
|---:|---|---|
| QE-50 (có sẵn) | `b016b1c` | `test(e2e): add 5-role RBAC and data-scope negative integration suite (QE-50) [QE-51]` |
| QE-50 (có sẵn) | `7268049` | `test(e2e): add Sprint 3 5-role RBAC negative Selenium UI suite (QE-50) [QE-51]` |
| QE-50 (có sẵn) | `43029ef` | `docs(test): add QE-50 5-role RBAC negative test evidence and report [QE-51]` |
| QE-51 E2E (1) | `Sprint1To3FullLifecycleE2EIT.java` | `test(e2e): add Sprint 1-3 full-lifecycle backend E2E integration suite [QE-51]` |
| QE-51 E2E (2) | `BaseSeleniumTest.java`, `SeleniumDbHelper.java`, `Sprint1To3FullLifecycleSeleniumTest.java` | `test(e2e): add Sprint 1-3 full-lifecycle Selenium UI E2E suite [QE-51]` |
| QE-51 E2E (3) | `docs/Test_Evidence/E2E_QE51/**`, `docs/test/sprint3-e2e-acceptance-test-report.md`, `docs/test/sprint3-e2e-bug-report.md` | `docs(test): add QE-51 Sprint 1-3 E2E test evidence, acceptance report, and FE/BE bug report [QE-51]` |
