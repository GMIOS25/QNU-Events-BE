# Tiêu chí Pass/Fail Hiệu năng P1/P2/P3 & Cổng Phát hành Sprint 2–3 (Release Gate Specification)

- **User Story / Task:** `QE-85` (`[NFR-QUAL-009]` Enabler Story, Sprint 2 / `Sprint 42`, Epic `QE-80`, Owner A2 `@YangKlee`) — Subsumed **`QE-53`** (`Chốt tiêu chí pass/fail hiệu năng P1/P2/P3 & release gate`)
- **Chặn / Mở khóa (Blocks):** `QE-46` (Tối ưu & đo tải đầy đủ P1/P2/P3 Sprint 3), `QE-10` (Cổng kiểm tra bảo mật & Go/No-Go trước phát hành)
- **Đóng các mục mở SRS:** **`TBD-NFR-01`** (Chốt ngưỡng P1/P2/P3 & phương pháp đo), **`TBD-NFR-02`** (Chốt tiêu chí Release Gate) — ghi nhận chính thức tại [`docs/decisions.md`](../decisions.md) (**Nhóm 18**, `A-QE85-01..04`); không chỉnh sửa trực tiếp tệp nhị phân [`docs/spec/QNU_Event_SRS.docx`](../spec/QNU_Event_SRS.docx)
- **Tài liệu đối chiếu:**
  - `docs/spec/QNU_Event_SRS.docx` (`v1.2`: §4.1 `NFR-PERF-001..010`, §4.3 `NFR-SEC-001..015`, §4.4 `NFR-QUAL-001..012`, Phụ lục C `TBD-NFR-01..05`)
  - [`docs/api/error-codes.md`](../api/error-codes.md), [`docs/security/sprint2-role-negative-checklist.md`](../security/sprint2-role-negative-checklist.md) (`QE-165`), [`docs/security/sprint2-dto-pii-review.md`](../security/sprint2-dto-pii-review.md) (`QE-164`)
  - [`docs/test/sprint2-seed-data-and-scenarios.md`](sprint2-seed-data-and-scenarios.md) (`Subsumed QE-27`), [`AGENTS.md`](../../AGENTS.md) (`R1`, `R2`, `R7`, `R8`, `R11`)
- **Trạng thái:** ✅ **APPROVED & FROZEN CHO SPRINT 2–3 (`2026-12-07`, `A-QE85-01..04`)**

---

## 1. Mục tiêu & Phạm vi

Tài liệu này đóng khung bộ tiêu chí **Pass / Fail** định lượng cho:
1. **3 Hồ sơ tải hiệu năng chuẩn SRS (`P1`, `P2`, `P3`)** cùng các kịch bản nền/đột biến hỗ trợ (`01`–`06` trong `src/test/AutomationTest/JMeterTest/`).
2. **Cổng Phát hành (Release Gate)** theo `NFR-QUAL-009`, `NFR-SEC-015` và quy tắc bằng chứng thực thi thật `R1`/`R2`/`R8` cho cuối Sprint 2 (`QE-85`) và bàn giao làm chuẩn nghiệm thu cho Sprint 3 (`QE-46`, `QE-10`).
3. **Danh mục hạng mục chuyển sang Sprint 3 (`Deferred to Sprint 3`)** nhằm tách rõ hạng mục chặn Sprint 2 với hạng mục chưa thuộc phạm vi hợp nhất trên `develop` hiện hành.

---

## 2. Tiêu chí Pass/Fail Hiệu năng P1 / P2 / P3 (`TBD-NFR-01`, `SRS v1.2 §4.1`)

### 2.1. Điều kiện nền dữ liệu bắt buộc trước khi đo tải (`SRS §4.1.1`)

Mọi phép đo tải chính thức (đặc biệt `P1` và `QE-46`) phải thực hiện trên cơ sở dữ liệu PostgreSQL 17 đã nạp bộ dữ liệu QA tổng hợp không chứa PII thật (`Subsumed QE-27`, `scripts/load-qa-dataset.ps1`):
- Tối thiểu **`3.000` tài khoản sinh viên** tổng hợp (`qa_sv_0001..3000`, `0` PII thật) và **`>= 30.000` bản ghi vận hành** phủ đủ bảng `events`, `event_audience`, `event_pools`, `registrations`, `attendances`, `attendance_attempts`, `attendance_evidences`, `appeals`, `notifications`, `outbox_events`, `audit_logs`.
- Xác minh `0` vi phạm bất biến dữ liệu qua `scripts/verify-qa-dataset.sql` cả **trước** và **sau** phiên đo.

### 2.2. Bảng Ngưỡng Pass/Fail Chính thức

| Hồ sơ | Mã SRS | Mô tả tải mục tiêu (Target Workload) | Chỉ số đo (Metric) | Ngưỡng **PASS** | Điều kiện **FAIL** | Kịch bản JMeter | Phạm vi Sprint |
|---|---|---|---|---|---|---|---|
| **P1 — Điểm danh tập trung & Đọc đồng thời** | `NFR-PERF-001`, `002`, `003`, `008`, `010`, `NFR-QUAL-001` | `3.000` sinh viên `REGISTERED` khác nhau gửi 1 lượt điểm danh hợp lệ (`DYNAMIC_QR` hoặc `GPS`) trong `60s` (trung bình **`50 req/s`**, đỉnh **`100 req/s`** trong `10s`) + **`100` phiên đọc đồng thời** (`1 req / 5s` vào `/events`, `/events/{id}`, `/me/history`) + Owner poll `/qr` mỗi `5s` | Tỷ lệ lỗi kỹ thuật (`5xx`, timeout, `429` quá tải) | **`<= 1,0%`** | `> 1,0%` | `03-p1-dynamic-qr-checkin-load.jmx` (`-Jp1Mode=qr\|gps`) | Smoke/Baseline tại `QE-85`; Full `3.000` VU tại **`QE-46`** |
| **P1 — Độ trễ API tương tác** | `NFR-PERF-002` | Đo riêng từng API (`login`, `GET /events`, `GET /events/{id}`, `GET /me/history`, `POST /registrations`, `POST /attendance/qr\|gps`, `GET /qr`) dưới tải `P1` | **`p95`** theo từng API<br>**`p99`** theo từng API | **`p95 <= 2.000 ms`**<br>**`p99 <= 5.000 ms`** | Bất kỳ API tương tác nào có `p95 > 2.000 ms` hoặc `p99 > 5.000 ms` | `01`, `02`, `03`, `04` | Smoke/Baseline tại `QE-85`; Full `3.000` VU tại **`QE-46`** |
| **P1 — Độ trễ UI đầu-cuối** | `NFR-PERF-003` | Phản hồi thao tác tương tác chính trên giao diện người dùng (danh sách sự kiện, đăng ký, điểm danh, lịch sử) dưới tải nền | Tỷ lệ lượt thao tác hoàn tất trong ngưỡng | **`>= 95%` lượt `<= 3.000 ms`** | `< 95%` lượt `<= 3.000 ms` | Selenium/Playwright + BE P1 | Baseline tại `QE-85`; Full tại **`QE-46`** |
| **P1 — Bất biến nghiệp vụ & Idempotency** | `NFR-QUAL-001`, `NFR-PERF-010` | Tranh suất đăng ký đồng thời (`02`) & Retry cùng `Idempotency-Key` khi xoay mã QR (`03`) | Overbooking (`registered_count > quota_total` hoặc `pool.used > capacity`), điểm danh `ACCEPTED` trùng, `PENDING` hiển thị nhầm `ACCEPTED` | **`0` vi phạm** (`overbooking == 0`, `duplicate ACCEPTED == 0`, `PENDING != ACCEPTED`, replay cùng payload trả `200` nhất quán) | Bất kỳ `>= 1` vi phạm bất biến hoặc `5xx` deadlock | `02-registration-quota-burst.jmx`, `03-p1-dynamic-qr-checkin-load.jmx` | **Bắt buộc PASS ngay tại `QE-85`** |
| **P2 — Tải ảnh minh chứng** | `NFR-PERF-004` | **Cô lập khỏi P1:** `20` sinh viên `REGISTERED` đồng thời tải ảnh hợp lệ dung lượng **`2 MB`** (JPEG/PNG hợp chuẩn `ImageIO`) lên `POST /api/v1/events/{id}/attendance/evidence` kèm `Idempotency-Key` riêng | Tỷ lệ chấp nhận `201 PENDING`, độ trễ tổng (`p95`), lỗi kỹ thuật `5xx`, tách thời gian truyền vs thời gian xử lý server | **`>= 95%` lượt trả `201` với `status == "PENDING"`** (không bao giờ trả `ACCEPTED`) trong **`<= 15.000 ms`** (`p95 <= 15.000 ms`), `0` lỗi `5xx` | `< 95%` đạt `PENDING <= 15.000 ms`, hoặc có `ACCEPTED` tự động, hoặc `5xx > 0` | `05-p2-evidence-upload-load.jmx` | Smoke/Baseline tại `QE-85`; Full tuning tại **`QE-46`** |
| **P3-Import — Nhập 3.000 sinh viên** | `NFR-PERF-005`, `NFR-QUAL-012`, `NFR-SEC-009` | `SYSTEM_ADMIN` tải tệp tổng hợp **`3.000` dòng** (đo riêng **CSV** và **XLSX**, có dấu tiếng Việt UTF-8, `IDCard`/MSSV giữ số `0` đầu, dòng lỗi kiểm soát) lên `POST /api/v1/admin/imports/students` (`dryRun=true` & `dryRun=false`) | Tổng thời gian xử lý + trả `ImportReport`, tỷ lệ lỗi kỹ thuật `5xx`, toàn vẹn số `0` đầu & chặn Formula Injection | Hoàn tất mỗi tệp `3.000` dòng kèm báo cáo lỗi trong **`<= 60.000 ms` (`<= 60s`)**, `0` lỗi `5xx`, `0` mất số `0` đầu, chặn `100%` Formula Injection | Thời gian `> 60.000 ms`, `5xx > 0`, sai đếm `ImportReport`, hoặc mất số `0` đầu | `06-p3-student-import-load.jmx` | Smoke/Baseline tại `QE-85`; Full tuning tại **`QE-46`** |
| **P3-Export — Xuất 3.000 bản ghi** | `NFR-PERF-005` | Xuất báo cáo CSV/XLSX `3.000` bản ghi tham gia/lịch sử | Tổng thời gian xuất tệp | **`<= 30.000 ms` (`<= 30s`)** | `> 30.000 ms` hoặc `5xx > 0` | Bổ sung sau khi merge `QE-63` | **Deferred to Sprint 3 (`QE-63`)** |

---

## 3. Phương pháp Đo & Quy tắc Đánh giá Thống kê (`SRS §4.1.1`, `R1`, `R2`)

1. **Tuyệt đối không loại bỏ mẫu chậm hoặc timeout:**
   - Toàn bộ mẫu phản hồi (kể cả mẫu chậm `> 2.000 ms` và timeout) **bắt buộc** được giữ nguyên trong tập CSV/JTL để tính `p95`, `p99`, `avg` và `Technical Error%`.
   - Cấu hình JMeter `config/user.properties` bắt buộc đặt `aggregate_rpt_pct1=90`, `aggregate_rpt_pct2=95`, `aggregate_rpt_pct3=99` để HTML Dashboard xuất đầy đủ cả **`p95`** và **`p99`**.
2. **Tách bạch Lỗi Kỹ thuật (Technical Error) khỏi Từ chối Nghiệp vụ (Business Rejection `4xx`):**
   - **Lỗi kỹ thuật** tính vào ngưỡng `NFR-PERF-001 (<= 1%)`: HTTP `5xx`, HTTP `429` do quá tải, lỗi mạng / timeout / connection reset / `Non HTTP response code`, hoặc lỗi assertion bất biến (`OVERBOOKING`, `DUPLICATE_ACCEPTED`, `PENDING` bị trả nhầm `ACCEPTED`).
   - **Từ chối nghiệp vụ hợp lệ (`4xx`)**: ví dụ `403 NOT_IN_AUDIENCE`, `409 ATTEMPT_LIMIT_REACHED`, `409 CANCELLATION_CUTOFF_PASSED`, `422 GPS_OUT_OF_RANGE`, `422 INVALID_EVIDENCE_FILE` (được ghi nhận riêng cột `Biz 4xx` trong bộ đánh giá `run-jmeter.ps1`).
   - **Cấm dùng `DurationAssertion` trên từng mẫu HTTP** trong `.jmx`: một mẫu `200 OK` mất `2.100 ms` vẫn là phản hồi thành công (không phải lỗi kỹ thuật) và phải được đánh giá qua **`p95`/`p99` thống kê theo từng API** trong `run-jmeter.ps1`.
3. **Tách thời gian truyền tải và thời gian xử lý server cho `P2`:**
   - Báo cáo `P2` phải hiển thị đồng thời `elapsed` (tổng thời gian đầu-cuối gồm upload 2 MB + đọc response), `connect` + `sent/transfer` (ước lượng `elapsed - latency` hoặc `latency - connect`), và `server/TTFB` (`latency`), bảo đảm phân biệt nút thắt băng thông mạng với nút thắt lưu trữ/giải mã ảnh (`ImageIO`) ở server.
4. **Hồ sơ môi trường bắt buộc đi kèm mọi báo cáo (`R1`):**
   - Ngày giờ chạy (`UTC+7`), nhánh & commit SHA của `QNU-Events-BE` và `QNU-Events-FE`, thông số phần cứng (OS, CPU model/core, RAM), phiên bản JVM/Java, PostgreSQL 17, cấu hình HikariCP/Tomcat (`application.yml`), số lượng bản ghi DB trước/sau chạy, lệnh thực thi chính xác và đường dẫn log/HTML Dashboard.
5. **Phân định phạm vi thực thi giữa `QE-85` (Sprint 2) và `QE-46` (Sprint 3):**
   - Tại **`QE-85` (Sprint 2)**: Hoàn thiện toàn bộ kịch bản `01`–`06`, fixture generator, bộ chấm SLA theo từng API, và thực thi **baseline/smoke** thật trên môi trường cục bộ PostgreSQL 17 + BE `dev` để chứng minh tất cả kịch bản `01`–`06` hoạt động chính xác, `0` lỗi kỹ thuật giả (`QE-30` session cap, `A-QE8-02` payload mismatch, `QE-39` waitlist), và `0` vi phạm bất biến.
   - Tại **`QE-46` (Sprint 3)**: Sử dụng nguyên bộ tiêu chí và kịch bản đã đóng băng này để chạy tải toàn phần **`3.000` VU P1 / `20 x 2 MB` P2 / `3.000` dòng P3** trên môi trường chuẩn hóa, tối ưu chỉ mục/connection pool/JVM nếu cần và chốt biên bản đạt chuẩn hiệu năng phát hành.

---

## 4. Cổng Phát hành Sprint 2 (`TBD-NFR-02`, `NFR-QUAL-009`, `NFR-SEC-015`, `R1`/`R2`)

Một bản phát hành cuối Sprint 2 chỉ đạt **GO (PASS)** khi thỏa mãn **100%** các cổng bắt buộc sau:

### 4.1. Cổng Chức năng, Tự động hóa & An toàn Bất biến (`NFR-QUAL-009`)

| # | Hạng mục `NFR-QUAL-009` | Bộ kiểm thử chịu trách nhiệm | Ngưỡng **PASS** Sprint 2 | Trạng thái áp dụng Sprint 2 |
|---:|---|---|---|---|
| 1 | **BE Unit & Integration Tests (`verify -Pintegration`)** | Maven Surefire + Failsafe trên PostgreSQL 17 thật (bao gồm `MigrationIT`, `EventIT`, `EventStateIT`, `EventCancelIT`, `EventDeleteIT`, `RegistrationIT`, `AttendanceIT`, `GpsAttendanceIT`, `EvidenceAttendanceIT`, `ProxyAttendanceIT`, `EvidenceReviewIT`, `EvidenceFileIT`, `AppealIT`, `AppealReviewIT`, `ClassAssignmentIT`, `StudentImportIT`, `AcademicCatalogImportIT`, `NotificationIT`, `HistoryIT`) | **100% PASS**, `0` fail, `0` error, `0` `@Disabled`/`-DskipTests` (`R2`) | **Bắt buộc (Blocking)** |
| 2 | **Kiểm soát truy cập 5 vai trò & Phân tách dữ liệu (`NFR-SEC-015`)** | `RoleMatrixTest` (**330 ca = 55 endpoints × 6 trạng thái** + `matrixCoversEveryRegisteredEndpoint`) & `DataScopeNegativeIT` (đối chiếu [`sprint2-role-negative-checklist.md`](../security/sprint2-role-negative-checklist.md) S-01..S-17) | **100% PASS**, `0` rò rỉ dữ liệu chéo vai trò/lớp/chủ sở hữu | **Bắt buộc (Blocking)** |
| 3 | **Kiểm tra DTO, Header bảo mật & Zero PII (`QE-164`, `R7`)** | [`sprint2-dto-pii-review.md`](../security/sprint2-dto-pii-review.md) + kiểm tra `Cache-Control: private, no-store` trên `/review/evidences/{id}/file`, không rò `storageKey`/`suspiciousFlag`/stack trace/secret | `0` lỗ hổng rò rỉ PII, `0` secret thật trong git/log | **Bắt buộc (Blocking)** |
| 4 | **Bruno API Automation Suite (`55 / 55` live BE endpoints)** | `ApiTest/scripts/run-bruno.ps1 -Mode full -CleanupDb` (14 thư mục `01`–`14`, phủ đủ `55/55` endpoint sống trên `develop`, gồm positive, boundary, idempotency, negative RBAC, Formula Injection, file 4xx) | **100% PASS** (`55/55` endpoint phủ, `0` failed assertion) | **Bắt buộc (Blocking)** |
| 5 | **FE Read-Only Gates (`QNU-Events-FE @ develop`)** | `npm run lint`, `npm run typecheck`, `npm run test -- --run`, `npm run build`, `npm run e2e` chạy nguyên bản trên `QNU-Events-FE` (read-only) | **100% PASS**, `git status --short` của FE bất biến trước & sau | **Bắt buộc (Blocking)** |
| 6 | **Selenium Full-Stack E2E (5 vai trò trên live BE + FE)** | `.\mvnw.cmd -B -ntp test -Pselenium-test` (6 suite Sprint 1 đã cập nhật + 7 suite Sprint 2 cho `STUDENT`, `CLASS_REPRESENTATIVE`, `EVENT_OWNER`, `CVHT`, `SYSTEM_ADMIN`) | **100% PASS** (hoặc ghi nhận rõ bug production ngoài phạm vi A2 theo `R8` nếu tồn tại) | **Bắt buộc (Blocking)** |
| 7 | **Bộ dữ liệu QA tổng hợp & Bất biến DB (`Subsumed QE-27`)** | `scripts/load-qa-dataset.ps1` + `scripts/verify-qa-dataset.sql` (chạy lặp 2 lần idempotent + kiểm tra sau automation) | `>= 3.000` SV tổng hợp (`0` PII thật), `>= 30.000` bản ghi, `0` vi phạm bất biến | **Bắt buộc (Blocking)** |
| 8 | **Hiệu năng JMeter `01`–`06` (`Subsumed QE-53`)** | `JMeterTest/scripts/run-jmeter.ps1 -Plan all -SmokeMode` (Sprint 2 baseline/smoke); full-scale `3.000` VU tại `QE-46` | `0` lỗi kỹ thuật vượt ngưỡng, `0` vi phạm bất biến (`02`/`03`), P2 `PENDING`, P3 `ImportReport` khớp | **Bắt buộc Baseline (Sprint 2) / Full SLA (`QE-46`)** |
| 9 | **Đồng bộ Offline & Giới hạn cửa sổ 24h (`NFR-QUAL-009` #8)** | Thuộc bộ story `QE-33`, `QE-76`, `QE-77`, `QE-78` | Kiểm chứng ở Sprint 3 khi hoàn thiện offline sync | **Deferred to Sprint 3** |
| 10 | **Chính sách lưu trữ 12/18 tháng & Sao lưu (`NFR-QUAL-009` #10)** | Thuộc `QE-47`, `QE-48` | Kiểm chứng ở Sprint 3 khi hoàn thiện retention/backup job | **Deferred to Sprint 3** |

### 4.2. Cổng Quản trị Lỗi & Bằng chứng (`R1`, `R2`, `R8`)

- **Ngưỡng tồn đọng lỗi (Defect Gate):**
  - **`Blocker` / `Critical`:** **`0`** lỗi mở (mọi lỗi bảo mật/RBAC, overbooking, mất dữ liệu, `5xx` lặp lại, rò PII đều là **NO-GO**).
  - **`Major`:** **`0`** lỗi mở trên luồng chính; nếu còn tồn đọng ngoài phạm vi sở hữu module (`R8`), bắt buộc ghi nhật ký tái hiện đầy đủ trong `sprint2-test-execution-report.md`, gắn chủ module xử lý và xin quyết định PO/Tech Lead (không âm thầm sửa ngoài phạm vi `R8`).
  - **`Minor` / `Cosmetic`:** Được phép chuyển backlog Sprint 3 nếu đã ghi nhận đầy đủ mã lỗi và bước tái hiện.
- **Quy tắc bằng chứng thật (`R1`, `R2`):**
  - Mọi số liệu PASS/FAIL/SKIP, thời lượng, `p95`/`p99`, commit SHA trong `sprint2-test-execution-report.md` phải xuất từ lệnh chạy thật trong cùng phiên; **tuyệt đối không** ước lượng, suy diễn, bỏ qua test bằng `@Disabled`/`-DskipTests`, hay nới lỏng assertion để ép xanh.

---

## 5. Danh mục Hạng mục Chuyển sang Sprint 3 (`Deferred to Sprint 3`)

Các hạng mục sau **không chặn** Release Gate cuối Sprint 2 (`QE-85`) và sẽ tự động chuyển sang trạng thái **Blocking** tại Sprint 3 Release Gate (`QE-46` & `QE-10`):

| Jira Key | Hạng mục / Tính năng | Lý do chuyển sang Sprint 3 | Ảnh hưởng tới Sprint 2 Gate |
|---|---|---|---|
| **`QE-14`** | Scheduled Job đánh dấu `NO_SHOW` & áp lệnh hạn chế đăng ký 7 ngày (`student_restrictions`) | Thuộc kế hoạch Sprint 3 (hiện mới có bảng `student_restrictions` ở `V2` & seed mô phỏng) | Non-blocking Sprint 2; kiểm tra trực tiếp trên dữ liệu seed `student_restrictions` |
| **`QE-33`, `QE-76`, `QE-77`, `QE-78`** | Điểm danh Offline Queue, đồng bộ trễ 24h (`OFFLINE_SYNC_WINDOW_EXPIRED`), xử lý xung đột (`NFR-QUAL-009` #8) | Thuộc Sprint 3 | Non-blocking Sprint 2 (`Deferred to Sprint 3`) |
| **`QE-47`, `QE-48`** | Job lưu trữ/xóa minh chứng theo vòng đời 12–18 tháng & xác minh sao lưu (`NFR-QUAL-009` #10) | Thuộc Sprint 3 | Non-blocking Sprint 2 (`Deferred to Sprint 3`) |
| **`QE-63`** | Xuất báo cáo CSV/XLSX danh sách tham gia & lịch sử (**P3-Export `<= 30s`**) | Chưa merge lên `develop` | Non-blocking Sprint 2; bổ sung vào `RoleMatrixTest` + JMeter P3-Export khi merge |
| **`QE-73`, `QE-74`, `QE-35`, `QE-23`, `QE-105`, `QE-75`** | Luồng cấp phát/kích hoạt tài khoản 1 lần, Google OAuth2 QNU, CRUD người dùng Admin, Dashboard CVHT/Owner | Thuộc Sprint 3 | Non-blocking Sprint 2 |
| **`QE-102 FE` (`QE-120`)** | Nút giao diện xóa sự kiện `DRAFT` & sửa sự kiện `PUBLISHED` trên `QNU-Events-FE` | BE `QE-102` đã merge (`develop`), nhưng FE `develop @ 5241cd4` chưa có giao diện tương ứng | BE `QE-102` **bắt buộc PASS** qua IT + Bruno; Selenium E2E cho nút UI này chuyển Sprint 3 |
| **`QE-46`** | Chạy tải đầy đủ **`3.000` VU P1 / `20 x 2 MB` P2 / `3.000` dòng P3** & tối ưu hiệu năng toàn hệ thống | Tách riêng khỏi `QE-85` (Sprint 2 chỉ hoàn thiện kịch bản & chạy smoke/baseline cục bộ) | Chuyển giao nguyên bộ tiêu chí §2 + JMeter `01`–`06` làm đầu vào cho `QE-46` |

---

## 6. Giao ước Bàn giao cho Sprint 3 (`QE-46` & `QE-10`)

1. **Đầu vào cho `QE-46` (Performance Tuning & Full Load Verification):**
   - Nạp bộ dữ liệu chuẩn bằng `scripts/load-qa-dataset.ps1` (`>= 3.000` SV, `>= 30.000` bản ghi, tự động đồng bộ `JMeterTest/data/perf_students.csv`).
   - Thực thi đủ 6 kịch bản `01`–`06` với tham số đầy tải (`-P1CheckInUsers 3000 -P1ReadUsers 100 -Duration 60`, `-P2Users 20`, P3 `3.000` dòng CSV & XLSX).
   - Mọi chỉnh sửa tối ưu DB index / HikariCP / Tomcat / JVM trong `QE-46` phải tái xác minh `0` lỗi kỹ thuật vượt `<= 1%`, `p95 <= 2.000 ms`, `p99 <= 5.000 ms`, `P2 <= 15.000 ms`, `P3 Import <= 60s`, `P3 Export <= 30s` (sau khi merge `QE-63`), và `0` vi phạm `verify-qa-dataset.sql`.
2. **Đầu vào cho `QE-10` (Security & Pre-Release Go/No-Go Gate):**
   - Chạy toàn bộ cổng §4.1 kèm kiểm tra thủ công staging trong [`sprint2-role-negative-checklist.md`](../security/sprint2-role-negative-checklist.md) §5 (HTTPS/HSTS, cookie `Secure`, CORS, proxy headers, mở rộng ma trận cho `QE-63` & các endpoint Sprint 3 mới).
