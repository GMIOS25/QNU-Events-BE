# Báo cáo Kiểm thử Tải Cao JMeter Sprint 3 — Hồ sơ P1 (3.000 SV / 100 req/s), P2 & P3 (`QE-46`)

> **Dự án:** QNU-Events (Hệ thống Quản lý và Điểm danh Sự kiện Trường Đại học Quy Nhơn)  
> **User Story:** `QE-46` (`[NFR-PERF-001..005] Thực thi kiểm thử tải cao JMeter P1 (3.000 SV / 100 req/s), P2, P3`, Owner A2 `@YangKlee`)  
> **Chuẩn nghiệm thu đối chiếu:** [`docs/test/sprint2-performance-release-gate.md`](sprint2-performance-release-gate.md) (`A-QE85-01..04`, `TBD-NFR-01` / `TBD-NFR-02`) · `QNU_Event_SRS.docx` (`v1.2 §4.1`, `Bảng 4.1`, `NFR-PERF-001..010`, `NFR-QUAL-001`) · [`AGENTS.md`](../../AGENTS.md) (`R1`, `R2`, `R7`, `R8`)  
> **Thời điểm thực thi (`UTC+7`):** `20/12/2026` (`16:28 – 16:43 +07:00`)  
> **Nhánh & Commit SHA đo tải (Benchmark Base):** `test/QE-46-jmeter-load-test-p1-p2-p3` @ `ac7f97bfc107a7ccc55acb5619eef8256f3d43dc` *(0 thay đổi mã nguồn sản xuất `src/main/**`)*

---

## 1. Hồ sơ Môi trường Thực thi & Cấu hình Hệ thống (`R1`, `SRS §4.1.1`)

| Hạng mục | Giá trị thực tế ghi nhận |
|---|---|
| **Hệ điều hành** | Microsoft Windows 11 Home Single Language (`10.0.26300`, Build `26300`) |
| **CPU** | 12th Gen Intel(R) Core(TM) `i5-12450H` (`8` nhân vật lý / `12` luồng logic) |
| **RAM** | `15,70 GB` khả dụng vật lý (`1,35 GB` trống tại thời điểm đầu phiên trước khi dọn daemon) |
| **Docker & PostgreSQL** | Docker Engine `29.6.2` · Docker Compose `v5.3.1` · **`PostgreSQL 17.11`** (`postgres:17-alpine`, `x86_64-pc-linux-musl`, container `qnu-events-postgres-1`, `127.0.0.1:5432/qnu_events`) |
| **Backend Runtime** | Packaged JAR `target/qnu-events-0.0.1-SNAPSHOT.jar` (Spring Boot `4.1.2`, profile `dev`, không DevTools) chạy trên **JDK `21.0.12.1+1-LTS-4`** (`-Xms512m -Xmx2048m`) |
| **Load Generator** | Apache JMeter **`5.6.3`** (JDK `21.0.12.1`, `-Xms512m -Xmx2048m`, Groovy `3.0.20`, `HttpClient4`, `retrycount=0`, `use_keepalive=true`, UTF-8) |
| **Cấu hình `application.yml`** | HikariCP `maximum-pool-size: 30` (`connection-timeout: 10000 ms`) · Multipart `max-file-size: 10MB` / `max-request-size: 12MB` · QR `epoch-seconds: 10`, `grace-period-seconds: 3` · `open-in-view: false` · `hibernate.ddl-auto: validate` · `application-dev.yml` `noshow.enabled: false` |
| **Mô hình mạng** | Single-host loopback (`localhost:8080`, `127.0.0.1:5432`) — chưa gồm độ trễ mạng di động/4G, TLS reverse proxy hay CDN |

> [!NOTE]
> **Ghi chú minh bạch `twg` Jira (`R10`/`R12`):** Tài khoản `twg` hiện tại không có quyền đọc/cập nhật issue `QE-46` trên Jira (`TWG_TOOL_EXECUTION_FAILED: Issue does not exist or you do not have permission to see it`), do đó không thực hiện thao tác ghi nào lên Jira hoặc thêm dòng giả vào `docs/scrum/jira-change-log.md`.

---

## 2. Xác minh Bộ dữ liệu Nền Trước & Sau Đo tải (`SRS §4.1.1`)

Tất cả các phép đo được chạy trên PostgreSQL `17.11` sạch sau khi nạp bộ dữ liệu tổng hợp `0` PII thật qua `.\scripts\load-qa-dataset.ps1` và kiểm định bằng `scripts/verify-qa-dataset.sql` cả **trước** (`16:28`) và **sau** toàn bộ 8 hồ sơ đo (`16:43`).

| Nhóm | Bảng / Chỉ số (`verify-qa-dataset.sql`) | Trước đo tải | Sau đo tải | Ngưỡng SRS §4.1.1 |
|---|---|---:|---:|---|
| Danh mục | `org_department` / `org_specialization` / `intake_program` / `org_class` | `13` / `26` / `80` / `74` | `13` / `26` / `80` / `74` | Phủ cấu trúc QNU |
| Người dùng | `qa_students_total` (`STUDENT`, `a200%`) | **`3.113`** | **`3.113`** | `>= 3.000` SV |
| Người dùng | `qa_students_active_unrestricted` (`qa_sv_0001..3000`) | **`3.000`** | **`3.000`** | `>= 3.000` SV |
| Người dùng | `qa_students_locked` / `qa_students_penalized` (active restriction) | `50` / `50` | `50` / `50` | — |
| Phân công | `bcs_class_assignment` / `advisor_class_assignment` (active) | `75` / `75` | `75` / `75` | Đủ 5/5 vai trò |
| Vận hành | `events` / `event_audience` / `event_pools` (QA) | `45` / `2.562` / `81` | `45` / `2.562` / `81` | — |
| Vận hành | `registrations` / `attendances` / `attendance_attempts` (QA) | `14.710` / `7.160` / `8.640` | `14.710` / `7.160` / `8.640` | — |
| Vận hành | `attendance_evidences` / `appeals` / `student_restrictions` (QA) | `2.065` / `450` / `250` | `2.065` / `450` / `250` | — |
| Vận hành | `notifications` / `outbox_events` / `audit_logs` (QA) | `3.500` / `500` / `2.000` | `3.500` / `500` / `2.000` | — |
| **Tổng cộng** | **`TOTAL_QA_OPERATIONAL_RECORDS`** | **`41.963`** | **`41.963`** | **`>= 30.000` bản ghi** |
| Bất biến | `INV-REG-01`, `INV-POOL-01/02`, `INV-REG-02`, `INV-ATT-01`, `INV-EVD-01`, `INV-APP-01`, `INV-AUD-01`, `INV-OUT-01` | **`0` vi phạm** | **`0` vi phạm** | **`0` vi phạm** |

- **Kiểm tra dọn dẹp hậu tải (PostgreSQL):** `jmeter_events = 0`, `jmeter_users = 0` (`non_qa_audit_logs = 18.106`, do trigger bất biến `trg_audit_logs_immutable` giữ nguyên lịch sử kiểm toán).
- **Kiểm tra vệ sinh bí mật (`R7`):** Toàn bộ `5` tệp JWT/lịch tạm của P1 (`target/jmeter/fixtures/p1_*`) đã được xóa tự động ngay sau khi hoàn tất P1 GPS (`0` tệp còn sót).

---

## 3. Phương pháp Đo & Bảo đảm Toàn vẹn Thống kê (`SRS §4.1.1`, `R1`, `R2`)

1. **Không loại bỏ mẫu chậm hoặc timeout:**
   - Toàn bộ `8` kịch bản (`.jmx`) **không** chứa `<DurationAssertion>` trên từng mẫu HTTP.
   - `config/user.properties` cấu hình xuất đầy đủ CSV (`response_code`, `time`, `latency`, `connect_time`, `bytes`, `sent_bytes`, `aggregate_rpt_pct1=90`, `pct2=95`, `pct3=99`) và `run-jmeter.ps1` nạp **100%** dòng CSV gốc (không lọc ngoại lai, không cắt mẫu chậm).
2. **Công thức tính phân vị (Nearest-Rank Percentile):**
   - Với mảng độ trễ đã sắp xếp tăng dần `SortedValues` kích thước `N`, chỉ số phần tử tại phân vị `p` là: `idx = clamp(ceil(p * N) - 1, 0, N - 1)`.
3. **Tách bạch Lỗi kỹ thuật (`Tech%`) khỏi Từ chối nghiệp vụ (`B4xx`):**
   - `Tech%` tính các mã `5xx`, `429`, lỗi mạng/timeout (`Non HTTP response code`), và lỗi assertion bất biến trên `2xx`/`3xx`.
   - `B4xx` thống kê riêng các mã `4xx` khác `429` (nghiệp vụ hợp lệ hoặc assertion thất bại trên `4xx`).
4. **Thiết kế sóng tải P1 đúng SRS Bảng 4.1 (`03b-p1-full-3000-checkin-load.jmx`):**
   - Đăng nhập (`Phase A`) và đăng ký (`Phase C`) **3.000** sinh viên được thực hiện thật **bên ngoài** cửa sổ điểm danh `60s` để không trộn chi phí `BCrypt(12)` vào luồng điểm danh (*"3.000 sinh viên Registered khác nhau gửi một yêu cầu QR/GPS hợp lệ trong 60 giây; 3.000 tài khoản không đồng nghĩa 3.000 kết nối đồng thời"*). Cả số liệu `Phase A` và `Phase C` đều được báo cáo đầy đủ bên dưới.
   - Trong cửa sổ `60s`, `150` worker JMeter phát theo lịch **open-model** (`p1_checkin_schedule.csv`): **`40 req/s × 25s` (`1.000` lượt) → đỉnh `100 req/s × 10s` (`1.000` lượt) → `40 req/s × 25s` (`1.000` lượt)**, xen kẽ **`300` live idempotency replay** (`1` mỗi `10` sinh viên), song song **`100` phiên đọc** (`1 req / 5s` xoay vòng `/events`, `/events/{id}`, `/me/history`) và **`1` luồng Owner poll `/qr` mỗi `4s`** (chế độ QR).
   - Độ trễ ngủ điều tiết (`Thread.sleep`) nằm trong `JSR223PreProcessor` gắn trực tiếp trên sampler nên **không** cộng vào `elapsed`, và `usedQrToken` được chụp **ngay sau khi thức dậy** để luôn dùng mã QR sống trong cửa sổ xoay `10s + grace 3s`.
5. **Minh bạch lần chạy lỗi kịch bản đầu tiên (`03-full` QR `163049`):**
   - Lần chạy P1 QR đầu tiên (`16:30:49`) gặp lỗi kịch bản trong `.jmx`: (a) `JSR223PreProcessor` khởi tạo bộ đếm đặt ở phạm vi `SetupThreadGroup` đã chạy lặp lại trước sampler thứ 3 và xóa `p1f_live_qr_token` (khiến `45` request đầu gửi token rỗng → `422 QR_MALFORMED`, `4` replay kế theo nhận lỗi `422`), và (b) `WhileController` trong `TG1` gây `StackOverflowError` khi cờ dừng bật `true`; đồng thời `Invoke-P1FullDbVerify` gặp `exit=-1` do pipe `Select-Object -First 1` ngắt tiến trình `docker`. Đã sửa đúng phạm vi `Setup` PreProcessor, thay `WhileController` bằng `scheduler` duration `70s`, sửa capture mảng trong `run-jmeter.ps1`, và **chạy lại trọn vẹn** ở lượt `163612`. Toàn bộ số liệu cả lần lỗi kịch bản (`163049`) lẫn lần chạy sạch (`163612`) đều lưu trong `target/jmeter/results/`.
6. **Giới hạn phạm vi `NFR-PERF-003` (UI E2E `<= 3.000 ms`):**
   - Apache JMeter đo trực tiếp tầng **Backend REST API (`NFR-PERF-002`)** trên loopback; độ trễ dựng giao diện trình duyệt đầu-cuối trên thiết bị tham chiếu (`NFR-PERF-003`) nằm **ngoài phạm vi đo** của công cụ JMeter và được đánh dấu trung thực là `PARTIAL (API-layer only)` ở mục 7.

---

## 4. Bảng Tổng hợp Kết quả Thực thi Toàn bộ 8 Hồ sơ (`QE-46`)

| # | Hồ sơ / Kịch bản JMeter | Quy mô & Thời lượng | Tổng mẫu | Tech% | B4xx | Vi phạm SLA | Kết luận |
|---:|---|---|---:|---:|---:|---:|---|
| 1 | **`01` Baseline Auth & Read** | `20` VU riêng biệt + `2` QR poll, `60s` | `2.123` | `0,00%` | `0` | `0` | ✅ **PASS** |
| 2 | **`02` Registration Quota Burst (`QE-39`)** | `50` VU đồng loạt (`SyncTimer`) tranh `10` suất (`pool ALL`) | `106` | `0,00%` | `0` | **`1`** | ❌ **FAIL(P1)** *(p95 `2.002 ms` > `2.000 ms`; `INV-REG-01` PASS)* |
| 3 | **`03-full` P1 Dynamic QR** *(chạy sạch `163612`)* | **`3.000` SV / `60,02s`** (`40→100→40 req/s`) + `300` replay + `100` đọc + QR poll | `4.621` | `0,00%` | `0` | `0` | ✅ **PASS** *(DB verify `3.000/3.000`, `0` dup)* |
| 4 | **`03-full` P1 GPS** *(`163811`)* | **`3.000` SV / `60,00s`** (`40→100→40 req/s`) + `300` replay + `100` đọc | `4.603` | `0,00%` | `0` | `0` | ✅ **PASS** *(DB verify `3.000/3.000`, `0` dup)* |
| 5 | **`04` Stress & Spike (`100 req/s`)** | `60` VU @ `6.000 rpm` (`98,9 req/s` thực tế), `60s`, 5 API đọc V1+V2 | `6.055` | `0,00%` | `0` | `0` | ✅ **PASS** |
| 6 | **`05` P2 Evidence Upload (`NFR-PERF-004`)** | Cô lập: **`20 × 2 MiB JPEG`** (`2.097.152 B`) đồng loạt (`SyncTimer`) | `66` | `0,00%` | `0` | `0` | ✅ **PASS** *(`20/20` `201 PENDING`, `p95=1.078 ms`)* |
| 7 | **`06` P3-Import (`NFR-PERF-005`)** | Cô lập: **`3.000` dòng** CSV & XLSX (`dryRun=true/false`, `10` lỗi/tệp) | `6` | `0,00%` | `0` | `0` | ✅ **PASS** *(max `1.927 ms` << `60.000 ms`)* |
| 8 | **`07` P3-Export (`NFR-PERF-005` / `QE-63`)** | Cô lập: **`3.000` dòng** CSV & XLSX (3× không lọc + 1× có lọc `REGISTERED`) | `9` | `0,00%` | `0` | `0` | ✅ **PASS** *(max `1.855 ms` << `30.000 ms`)* |

---

## 5. Chi tiết Độ trễ & Thông lượng Theo Từng API (Không Loại Mẫu Chậm)

### 5.1. Plan `01` — Baseline Read & Auth (`20` VU, `60s`, `2.123` mẫu)

- **Tệp kết quả:** `target/jmeter/results/01-baseline-read-and-auth-load_20261220_162843_sla.json`

| API Label | N | Dur (s) | RPS | Min (ms) | Avg (ms) | p50 (ms) | p90 (ms) | p95 (ms) | p99 (ms) | Max (ms) | Tech% | B4xx | Gate |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `01 - POST /api/v1/auth/login` | 20 | 9,85 | 2,03 | 248 | 362,2 | 375 | 503 | **507** | **538** | 538 | 0% | 0 | PASS |
| `02 - GET /actuator/health` | 305 | 58,73 | 5,19 | 3 | 5,3 | 5 | 8 | **9** | **14** | 24 | 0% | 0 | PASS |
| `03 - GET /api/v1/auth/me` | 301 | 58,01 | 5,19 | 5 | 10,4 | 9 | 15 | **18** | **29** | 49 | 0% | 0 | PASS |
| `04 - GET /api/v1/events (List + Pagination)` | 300 | 57,72 | 5,20 | 13 | 29,4 | 24 | 46 | **57** | **90** | 107 | 0% | 0 | PASS |
| `05 - GET /api/v1/events?q=Hội thảo (Search)` | 297 | 57,03 | 5,21 | 7 | 14,3 | 12 | 22 | **30** | **41** | 56 | 0% | 0 | PASS |
| `06 - GET /api/v1/events/{id} (Detail)` | 294 | 56,53 | 5,20 | 8 | 19,1 | 16 | 29 | **37** | **64** | 87 | 0% | 0 | PASS |
| `07 - GET /api/v1/me/history` | 291 | 56,06 | 5,19 | 7 | 15,7 | 13 | 23 | **36** | **70** | 101 | 0% | 0 | PASS |
| `08 - GET /api/v1/me/notifications` | 288 | 55,50 | 5,19 | 5 | 11,8 | 10 | 18 | **22** | **33** | 44 | 0% | 0 | PASS |
| `09 - GET /api/v1/events/{id}/qr (Owner Poll)` | 22 | 50,85 | 0,43 | 16 | 27,5 | 25 | 32 | **34** | **64** | 64 | 0% | 0 | PASS |

*(5 request `[Setup]` đều `CTRL-OK`, `0%` lỗi.)*

### 5.2. Plan `02` — Registration Quota Burst & Waitlist FIFO (`50` VU / `10` suất, `106` mẫu)

- **Tệp kết quả:** `target/jmeter/results/02-registration-quota-burst_20261220_163019_sla.json`

| API Label | N | Dur (s) | RPS | Min (ms) | Avg (ms) | p50 (ms) | p90 (ms) | p95 (ms) | p99 (ms) | Max (ms) | Tech% | B4xx | Gate |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `01 - POST /api/v1/auth/login (Burst Student)` | 50 | 5,18 | 9,64 | 250 | 274,7 | 265 | 280 | **362** | **428** | 428 | 0% | 0 | PASS |
| `02 - POST /api/v1/events/{id}/registrations (BURST)` | 50 | 2,08 | 24,03 | 401 | 1.151,4 | 1.026 | 1.911 | **`2.002`** | **2.071** | 2.071 | 0% | 0 | **FAIL(P1)** |
| `[Verify] GET /api/v1/events/{id} (INV-REG-01)` | 1 | 1,00 | 1,00 | 50 | 50,0 | 50 | 50 | 50 | 50 | 50 | 0% | 0 | **CTRL-OK** |

> [!WARNING]
> **Ghi nhận trung thực vi phạm SLA (`R1`, `R2`):** Ở đợt đột biến **`50` VU đồng thời tuyệt đối qua `SyncTimer`** vào **cùng 1 sự kiện** tranh `10` suất (`event_pools` `ALL`):
> - **`p95 = 2.002 ms`** vượt ngưỡng `2.000 ms` **`+2 ms`** (bị gắn **`FAIL(P1)`** nguyên bản, không hạ ngưỡng và không chạy lại giảm `BurstUsers`).
> - **`Tech% = 0%`**, `0` deadlock, `0` lỗi assertion; bất biến **`INV-REG-01` đạt `100%`** (`registeredCount == 10`, `pool.used == 10`, `40` `WAITING_LIST` có `waitOrder` FIFO duy nhất, **`0` overbooking**).
> - **Nguyên nhân gốc:** `RegistrationService.executeRegisterTransaction` gọi `lockEventForRegistration` (`SELECT ... FROM events WHERE id = ? FOR UPDATE`) tuần tự hóa toàn bộ `50` giao dịch cùng sự kiện (~`41 ms/tx × 50 ≈ 2.080 ms`). Tham chiếu thêm `Phase C` bên dưới: ở mức `16` worker song song, thông lượng đạt **`98,98 – 111,58 req/s`** với `p95 = 802,6 – 1.002,6 ms`.

### 5.3. Tiền điều kiện Thực thi P1 (`Phase A` Login Warmup & `Phase C` 3.000 Pre-Registrations)

Mặc dù chạy ngoài cửa sổ điểm danh `60s`, toàn bộ số liệu đo thật của bước đăng nhập `3.000` SV (`BCrypt(12)`) và đăng ký `3.000` SV đều được ghi nhận đầy đủ:

| Giai đoạn (`prepare-p1-full-scale.ps1`) | Workers | N | Thành công | Lỗi | Wall (s) | RPS | Min (ms) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Max (ms) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| **Phase A — Login Warmup (`163049`)** | 12 | 3.000 | 3.000 | 0 | 171,87 | **17,45** | 390,6 | 685,5 | 638,7 | 1.071,9 | 1.497,5 | 2.124,9 |
| **Phase C — Pre-Reg QR (`163049`, trước sửa JMX)** | 16 | 3.000 | 3.000 | 0 | 27,24 | 110,13 | 20,3 | 144,4 | 40,7 | 587,2 | 2.726,3 | 5.329,2 |
| **Phase C — Pre-Reg QR (`163612`, lượt sạch)** | 16 | 3.000 | 3.000 | 0 | 26,89 | **111,58** | 18,7 | 142,1 | 40,2 | 802,6 | 2.168,7 | 4.160,9 |
| **Phase C — Pre-Reg GPS (`163811`)** | 16 | 3.000 | 3.000 | 0 | 30,31 | **98,98** | 20,4 | 160,4 | 43,3 | 1.002,6 | 2.005,8 | 3.062,2 |

*(Tệp JSON: `p1_login_warmup_20261220_163049.json`, `p1_prereg_qr_20261220_163049.json`, `p1_prereg_qr_20261220_163612.json`, `p1_prereg_gps_20261220_163811.json`.)*

### 5.4. Plan `03-full` — P1 Dynamic QR (`3.000` SV / `60,02s` / `100 req/s` Peak, `4.621` mẫu)

- **Tệp kết quả:** `target/jmeter/results/03b-p1-full-3000-checkin-load_qr_20261220_163612_sla.json` & `_db_verify.json`
- **Bằng chứng sóng tải (`p1WaveMetrics`):** `N=3.000` trong **`60,02s`** · Avg **`49,98 req/s`** · Peak 1s trượt **`102 req/s`** · **Peak 10s trượt `100,00 req/s` (`1.000 / 10s`)** · W1 (`0–25s`): `40,08 rps` (`1.002` lượt) · W2 (`25–35s`): **`99,90 rps`** (`999` lượt) · W3 (`35s+`, `24,96s`): `40,02 rps` (`999` lượt).

| API Label | N | Dur (s) | RPS | Min (ms) | Avg (ms) | p50 (ms) | p90 (ms) | p95 (ms) | p99 (ms) | Max (ms) | Tech% | B4xx | Gate |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `P1-03 - POST .../attendance/qr (First Check-in)` | 3.000 | 60,02 | 49,98 | 18 | 39,8 | 34 | 55 | **74** | **137** | 214 | 0% | 0 | PASS |
| `P1-04 - POST .../attendance/qr (Idempotency Replay)` | 300 | 59,76 | 5,02 | 4 | 10,3 | 9 | 14 | **17** | **33** | 44 | 0% | 0 | PASS |
| `P1-QR - GET .../events/{id}/qr (Refresh Live Token)` | 17 | 64,24 | 0,26 | 7 | 10,7 | 10 | 15 | **28** | **28** | 28 | 0% | 0 | PASS |
| `P1-Read-01 - GET /api/v1/events` | 433 | 63,08 | 6,86 | 18 | 40,7 | 34 | 57 | **84** | **223** | 269 | 0% | 0 | PASS |
| `P1-Read-02 - GET /api/v1/events/{id}` | 434 | 63,09 | 6,88 | 11 | 26,2 | 21 | 36 | **52** | **182** | 213 | 0% | 0 | PASS |
| `P1-Read-03 - GET /api/v1/me/history` | 433 | 63,07 | 6,87 | 8 | 19,9 | 15 | 29 | **42** | **150** | 167 | 0% | 0 | PASS |
| `[Verify] GET /api/v1/events/{id}` | 1 | 1,00 | 1,00 | 15 | 15,0 | 15 | 15 | 15 | 15 | 15 | 0% | 0 | CTRL-OK |

- **Đối chiếu trực tiếp PostgreSQL (`eventId = c5b613c0-e8fa-4528-8261-ea2b28f83890`):** `registeredCount = 3.000 / 3.600`, `acceptedRows = 3.000`, `acceptedDistinct = 3.000`, **`duplicateAccepted = 0`**, `attemptRows = 3.000` (`attemptAcceptedRows = 3.000`), **`overbooking = false`**.

*(Tham chiếu minh bạch lượt `163049` trước khi sửa lỗi phạm vi `Init` PreProcessor trong `.jmx`: `P1-03` `N=3.000` có `p95=62 ms`, `p99=103 ms`, `max=383 ms`, `0%` TechErr, `45` lỗi `422 QR_MALFORMED` đầu tiên do `p1f_live_qr_token` bị xóa về `null`, `2.955` dòng `ACCEPTED` duy nhất trong DB; `P1-04` `N=300` có `4` lỗi replay tương ứng. Lượt `163612` là kết quả chuẩn sau khi sửa kịch bản.)*

### 5.5. Plan `03-full` — P1 GPS (`3.000` SV / `60,00s` / `100,1 req/s` Peak, `4.603` mẫu)

- **Tệp kết quả:** `target/jmeter/results/03b-p1-full-3000-checkin-load_gps_20261220_163811_sla.json` & `_db_verify.json`
- **Bằng chứng sóng tải (`p1WaveMetrics`):** `N=3.000` trong **`60,00s`** · Avg **`50,00 req/s`** · Peak 1s trượt **`102 req/s`** · **Peak 10s trượt `100,10 req/s` (`1.001 / 10s`)** · W1 (`0–25s`): `40,08 rps` (`1.002` lượt) · W2 (`25–35s`): **`99,90 rps`** (`999` lượt) · W3 (`35s+`, `24,96s`): `40,02 rps` (`999` lượt).

| API Label | N | Dur (s) | RPS | Min (ms) | Avg (ms) | p50 (ms) | p90 (ms) | p95 (ms) | p99 (ms) | Max (ms) | Tech% | B4xx | Gate |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `P1-03-GPS - POST .../attendance/gps (First Check-in)` | 3.000 | 60,00 | 50,00 | 20 | 45,2 | 35 | 75 | **113** | **169** | 223 | 0% | 0 | PASS |
| `P1-04-GPS - POST .../attendance/gps (Idempotency Replay)` | 300 | 59,75 | 5,02 | 5 | 12,1 | 9 | 19 | **34** | **48** | 71 | 0% | 0 | PASS |
| `P1-Read-01 - GET /api/v1/events` | 433 | 63,08 | 6,86 | 19 | 39,1 | 30 | 70 | **104** | **151** | 179 | 0% | 0 | PASS |
| `P1-Read-02 - GET /api/v1/events/{id}` | 434 | 63,10 | 6,88 | 12 | 24,6 | 19 | 44 | **62** | **87** | 114 | 0% | 0 | PASS |
| `P1-Read-03 - GET /api/v1/me/history` | 433 | 63,07 | 6,87 | 8 | 18,0 | 14 | 31 | **43** | **67** | 103 | 0% | 0 | PASS |
| `[Verify] GET /api/v1/events/{id}` | 1 | 1,00 | 1,00 | 12 | 12,0 | 12 | 12 | 12 | 12 | 12 | 0% | 0 | CTRL-OK |

- **Bảo mật & Đối chiếu trực tiếp PostgreSQL (`eventId = 81f13de0-04f4-4df2-a65f-61db5e1957dc`):** `0` phản hồi lộ `suspiciousFlag`/`suspicious_flag`; `registeredCount = 3.000 / 3.600`, `acceptedRows = 3.000`, `acceptedDistinct = 3.000`, **`duplicateAccepted = 0`**, `attemptRows = 3.000` (`attemptAcceptedRows = 3.000`), **`overbooking = false`**.

### 5.6. Plan `04` — Stress & Spike (`60` VU @ `6.000 rpm = 100 req/s`, `60s`, `6.055` mẫu)

- **Tệp kết quả:** `target/jmeter/results/04-stress-and-spike-test_20261220_164022_sla.json`

| API Label | N | Dur (s) | RPS | Min (ms) | Avg (ms) | p50 (ms) | p90 (ms) | p95 (ms) | p99 (ms) | Max (ms) | Tech% | B4xx | Gate |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `Stress-01 - GET /api/v1/auth/me` | 1.232 | 60,01 | 20,53 | 4 | 9,6 | 9 | 13 | **15** | **25** | 51 | 0% | 0 | PASS |
| `Stress-02 - GET /api/v1/activity-categories` | 1.224 | 59,94 | 20,42 | 4 | 8,7 | 8 | 11 | **14** | **30** | 47 | 0% | 0 | PASS |
| `Stress-03 - GET /api/v1/events` | 1.213 | 60,02 | 20,21 | 19 | 41,9 | 39 | 57 | **67** | **104** | 136 | 0% | 0 | PASS |
| `Stress-04 - GET /api/v1/me/history` | 1.201 | 59,96 | 20,03 | 5 | 12,9 | 12 | 17 | **20** | **37** | 67 | 0% | 0 | PASS |
| `Stress-05 - GET /api/v1/me/notifications` | 1.184 | 59,90 | 19,77 | 5 | 11,2 | 10 | 15 | **17** | **35** | 54 | 0% | 0 | PASS |

*(Thông lượng tổng hợp thực tế: `98,9 req/s`, `0` lỗi trên `6.055` mẫu; `[Setup] login`: `329 ms`, `CTRL-OK`.)*

### 5.7. Plan `05` — P2 Evidence Upload (`20 × 2 MiB JPEG` đồng thời cô lập, `NFR-PERF-004`, `66` mẫu)

- **Tệp kết quả:** `target/jmeter/results/05-p2-evidence-upload-load_20261220_164149_sla.json`
- **Fixture:** `p2-evidence-2mb.jpg` (`2.097.152 bytes` = đúng `2,00 MiB`, JPEG hợp chuẩn `ImageIO` `1200×900`, `0` PII)

| API Label | N | Dur (s) | RPS | Min (ms) | Avg (ms) | p50 (ms) | p90 (ms) | p95 (ms) | p99 (ms) | Max (ms) | Tech% | B4xx | Gate |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `P2-01 - POST /api/v1/auth/login` | 20 | 4,18 | 4,78 | 363 | 431,4 | 417 | 486 | **519** | **527** | 527 | 0% | 0 | PASS |
| `P2-02 - POST /api/v1/events/{id}/registrations` | 20 | 3,70 | 5,41 | 20 | 28,6 | 28 | 32 | **37** | **40** | 40 | 0% | 0 | PASS |
| `P2-03 - POST .../attendance/evidence (2MB)` | 20 | 1,08 | 18,48 | 1.059 | 1.067,0 | 1.065 | 1.075 | **`1.078`** | **1.082** | 1.082 | 0% | 0 | **PASS** |

- **Phân tách thời gian truyền vs xử lý máy chủ (`NFR-PERF-004`):** `Avg Total = 1.067,0 ms` · **`Server TTFB / Latency = 1.066,9 ms`** · `Connect = 0,0 ms` · `Read / Transfer Delta = 0,1 ms` *(trên loopback không giới hạn băng thông; trong mạng thật client `10 Mbps` / server `100 Mbps`, thời gian upload `2 MiB` lý thuyết sẽ cộng thêm `~1,7–2,5 s/client` tùy tải đồng thời)*.
- **Bất biến:** **`20 / 20` (`100%`)** trả `201 PENDING` trong `<= 1.082 ms` (ngưỡng `>= 95% <= 15.000 ms`), **`0` tự động `ACCEPTED`**, **`0` lỗi `5xx`**. `20` tệp ảnh tạm trong `data/evidence/` đã được dọn sạch.

### 5.8. Plan `06` — P3-Import `3.000` Sinh viên CSV & XLSX (`NFR-PERF-005`, `NFR-QUAL-012`, `NFR-SEC-009`)

- **Tệp kết quả:** `target/jmeter/results/06-p3-student-import-load_20261220_164218_sla.json`
- **Fixture tổng hợp (`0` PII thật, 14 cột, tiếng Việt NFC, `100` MSSV + CCCD giữ số `0` đầu, `10` dòng lỗi gồm `2` Formula Injection):**
  - `p3-students-3000.csv`: `552.125 bytes` (`total=3.000, valid=2.990, errors=10`)
  - `p3-students-3000.xlsx`: `198.015 bytes` (`total=3.000, valid=2.990, errors=10`)

| API Label | N | Dur (s) | Thời gian (ms) | Server Lat (ms) | Connect (ms) | Xfer Delta (ms) | Tech% | B4xx | Gate (`<= 60.000 ms`) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `P3-01 - POST /admin/imports/students (CSV dryRun=true)` | 1 | 1,00 | **`596`** | 578 | 12 | 18 | 0% | 0 | **PASS** |
| `P3-02 - POST /admin/imports/students (CSV dryRun=false)` | 1 | 1,42 | **`1.421`** | 1.416 | 0 | 5 | 0% | 0 | **PASS** |
| `P3-03 - POST /admin/imports/students (XLSX dryRun=true)` | 1 | 1,93 | **`1.927`** | 1.918 | 0 | 9 | 0% | 0 | **PASS** |
| `P3-04 - POST /admin/imports/students (XLSX dryRun=false)` | 1 | 1,52 | **`1.523`** | 1.519 | 0 | 4 | 0% | 0 | **PASS** |

- **Khớp báo cáo & bảo mật:** Cả `4/4` lượt đạt `0` lỗi assertion (`ImportReport` khớp chính xác `total=3.000`, `valid=2.990`, `errorCount=10`, chặn `ROW_FORMULA_INJECTION_DETECTED`). Hậu kiểm xóa đúng `5.980` sinh viên tổng hợp (`2.990` CSV + `2.990` XLSX) khỏi PostgreSQL.

### 5.9. Plan `07` — P3-Export `3.000` Bản ghi Điểm danh CSV & XLSX (`NFR-PERF-005` / `QE-63`)

- **Tệp kết quả:** `target/jmeter/results/07-p3-attendance-export-load_20261220_164242_sla.json` & `.csv`
- **Sự kiện mục tiêu:** `[QA-P1-SCALE]` (`a2001000-0000-4000-8000-000000000044`, `3.000` bản ghi `REGISTERED`, `15` cột duyệt).
- **Kích thước HTTP response (gồm header):** CSV = **`1.015.782 bytes`** · XLSX = **`223.372 bytes`**.

| API Label | N | Dur (s) | Min (ms) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Max (ms) | Tech% | B4xx | Gate (`<= 30.000 ms`) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `P3-Export-01 - GET .../export?format=csv (3000 rows)` | 3 | 1,00 | 101 | 137,7 | 120 | **192** | **192** | **192** | 0% | 0 | **PASS** |
| `P3-Export-02 - GET .../export?format=xlsx (3000 rows)` | 3 | 2,75 | 334 | 887,7 | 474 | **1.855** | **1.855** | **1.855** | 0% | 0 | **PASS** |
| `P3-Export-03 - GET .../export?format=csv&status=REGISTERED` | 1 | 1,00 | 71 | 71,0 | 71 | **71** | **71** | **71** | 0% | 0 | **PASS** |
| `P3-Export-04 - GET .../export?format=xlsx&status=REGISTERED` | 1 | 1,00 | 307 | 307,0 | 307 | **307** | **307** | **307** | 0% | 0 | **PASS** |

*(Mẫu đầu của `P3-Export-02` = `1.855 ms` phản ánh chi phí khởi tạo nóng `SXSSFWorkbook` / Apache POI; hai mẫu tiếp theo giảm còn `474 ms` và `334 ms`. Tất cả `8/8` lượt qua kiểm tra `X-Export-Row-Count: 3000`, `Cache-Control: private, no-store`, UTF-8 BOM `EF BB BF` cho CSV, ZIP magic `50 4B 03 04` cho XLSX, không lộ `storageKey`.)*

---

## 6. Mức Sử dụng Tài nguyên Hệ thống (`NFR-PERF-010`)

Số liệu thu thập qua background telemetry job (`telemetry_*_summary.json`, chu kỳ ~2–10s tùy chi phí `docker stats`/`psql` trong thời gian chạy):

| Hồ sơ | Số mẫu | Host CPU Avg / Peak (%) | BE JVM RAM Avg / Peak (MB) | PG CPU Avg / Peak (%) | PG RAM Avg / Peak (MB) | PG Active Avg / Peak | PG Total Peak (`pool=30`) |
|---|---:|---:|---:|---:|---:|---:|---:|
| **`01` Baseline** | 9 | `25,3%` / `48,3%` | `715,3` / `743,0` | `6,5%` / `12,8%` | `139,7` / `146,1` | `1,0` / `1` | `31` |
| **`02` Quota Burst** | 1 | `29,8%` / `29,8%` | `748,2` / `748,2` | `0,0%` / `0,0%` | `145,7` / `145,7` | `2,0` / `2` | `31` |
| **`03-full` P1 QR (`163612`)** | 6 | `39,8%` / **`66,1%`** | `618,1` / `723,6` | `43,9%` / **`124,8%`** | `249,8` / `254,3` | `1,3` / `3` | `31` |
| **`03-full` P1 GPS (`163811`)** | 6 | `56,7%` / **`95,0%`** | `719,0` / `724,6` | `38,7%` / **`127,5%`** | `255,4` / `258,0` | `2,0` / `6` | `31` |
| **`04` Stress `100 rps`** | 5 | `48,1%` / `68,7%` | `543,7` / `548,1` | `21,5%` / `29,4%` | `259,3` / `260,4` | `1,2` / `2` | `31` |
| **`05` P2 `20×2 MiB`** | 1 | `52,1%` / `52,1%` | `515,1` / `515,1` | `2,8%` / `2,8%` | `259,9` / `259,9` | `2,0` / `2` | `31` |
| **`06` P3-Import `3.000`** | 1 | `36,2%` / `36,2%` | `699,1` / `699,1` | `0,2%` / `0,2%` | `261,1` / `261,1` | `1,0` / `1` | `31` |
| **`07` P3-Export `3.000`** | — | *Chưa kịp ghi mẫu (thời lượng chạy `6,28s`)* | — | — | — | — | — |

*(Giải thích `PG Total Peak = 31`: `30` kết nối HikariCP pool tối đa + `1` kết nối `psql` của chính job telemetry. Không có hiện tượng cạn kiệt connection pool hay tăng heap bất thường — `BE_RAM` ổn định `515 – 748 MB`, thấp hơn nhiều giới hạn `-Xmx2048m`.)*

---

## 7. Ma trận Tuân thủ `NFR-PERF-001..005`, `010`, `NFR-QUAL-001` & Phân tích Điểm nghẽn

| Mã NFR | Ngưỡng SRS / Gate (`A-QE85-01`) | Bằng chứng đo thực tế (`20/12/2026`) | Kết luận |
|---|---|---|---|
| **`NFR-PERF-001`** | P1 `3.000` SV / `60s` (`100 req/s` đỉnh 10s), lỗi kỹ thuật `<= 1,0%` | QR: `3.000/3.000`, `100,0 rps` đỉnh 10s, **`0,00%`** · GPS: `3.000/3.000`, `100,1 rps` đỉnh 10s, **`0,00%`** | ✅ **PASS** |
| **`NFR-PERF-002`** | Từng API tương tác `p95 <= 2.000 ms`, `p99 <= 5.000 ms` | Toàn bộ API ở `01`, `03-full QR`, `03-full GPS`, `04` đạt `p95 <= 113 ms`, `p99 <= 223 ms` *(trừ `login` `p95 <= 519 ms`)*; **RIÊNG `02` Quota Burst `50` VU `SyncTimer`:** **`p95 = 2.002 ms` (`+2 ms`), `p99 = 2.071 ms`** | ⚠️ **PARTIAL / 1 SLA BREACH (`Plan 02`)** |
| **`NFR-PERF-003`** | Giao diện đầu-cuối `>= 95% <= 3.000 ms` | JMeter đo tầng Backend API loopback (`p99 <= 223 ms` dưới P1), chưa đo độ trễ render trình duyệt trên thiết bị thật | ⏭️ **PARTIAL (API-layer only)** |
| **`NFR-PERF-004`** | P2 `20 × 2 MiB` đồng thời: `>= 95%` `201 PENDING <= 15.000 ms`, `0` `5xx` | **`20/20` (`100%`) `201 PENDING`**, `p95 = 1.078 ms`, `max = 1.082 ms`, `0` `ACCEPTED`, `0` `5xx` | ✅ **PASS** *(loopback; cần đo thêm trên mạng `10/100 Mbps`)* |
| **`NFR-PERF-005`** | P3-Import `3.000` dòng `<= 60s` · P3-Export `3.000` dòng `<= 30s` | Import CSV: `596 ms` / `1.421 ms`; XLSX: `1.927 ms` / `1.523 ms` · Export CSV: `71–192 ms`; XLSX: `307–1.855 ms` | ✅ **PASS** |
| **`NFR-PERF-010`** | Chống lặp idempotency, telemetry, không tạo attendance/quota trùng | `300/300` live replay QR (`p95=17 ms`) & `300/300` GPS (`p95=34 ms`) đồng nhất `acceptedAt`; có đủ telemetry CPU/RAM/DB | ✅ **PASS** |
| **`NFR-QUAL-001`** | `0` overbooking, `0` `ACCEPTED` trùng, `pool.used == registeredCount`, `0` vi phạm DB | Plan `02` (`10/10` + `40` FIFO), QR (`3.000/3.000` distinct, `0` dup), GPS (`3.000/3.000` distinct, `0` dup), `verify-qa-dataset.sql` sau tải **`0` vi phạm** | ✅ **PASS** |

### Phân tích Điểm nghẽn & Khuyến nghị (Phân định phạm vi `R8`)

1. **Độ trễ tranh suất nóng trên 1 sự kiện (`Plan 02` `p95 = 2.002 ms`, `Phase C` `p99 = 2.005,8 – 2.726,3 ms`) — Owner: `A2` (`registration/`) + `A0` (DB):**
   - `RegistrationService.executeRegisterTransaction` giữ khóa dòng bi quan `SELECT ... FROM events WHERE id = ? FOR UPDATE` cho toàn bộ bước kiểm tra/cấp pool/cập nhật `registered_count`, tạo bảo đảm tuyệt đối `0` overbooking và `waitOrder` FIFO nhưng tuần tự hóa mọi đăng ký đồng thời vào cùng 1 sự kiện (~`100–112 req/s` ở `16` worker, `2.002 ms` `p95` khi `50` thread xả đồng loạt tại 1 mili-giây).
   - **Đề xuất:** Ở quy mô thực tế `<= 30` req/s cùng 1 sự kiện hoặc đã có rate-limit/queue nhẹ ở biên, cơ chế hiện tại an toàn; nếu trường mở đăng ký flash-sale `>= 50–100` SV ấn đúng cùng 1 giây, cân nhắc thu hẹp thời gian giữ khóa `FOR UPDATE` (đẩy đọc không cần lock ra trước `lockEventForRegistration` hoặc tách kiểm tra restriction/profile khỏi vùng găng) và/hoặc đo kiểm lại trên môi trường staging có đĩa SSD NVMe thật.
2. **Trần thông lượng đăng nhập `BCrypt(12)` (`Phase A`: `17,45 req/s`, `avg = 685,5 ms` ở `12` worker) — Owner: `A0` (`auth/`):**
   - Chi phí tính toán `BCrypt(12)` là chủ đích bảo mật (`NFR-SEC-003`). Do đó, trong kịch bản sự kiện thực tế `3.000` SV, cần khuyến cáo sinh viên đăng nhập trước hoặc duy trì phiên (`rememberMe` refresh token) thay vì để `3.000` SV cùng gõ mật khẩu lúc mở cổng điểm danh.
3. **Độ trễ CPU đột biến trên P1 GPS (`HostCPU peak = 95,0%`, `PG_CPU peak = 127,5%` ở 1 container Docker) — Owner: `A0` / Ops:**
   - Do BE JVM, PostgreSQL Docker (WSL2) và JMeter cùng chia sẻ 1 laptop `8` nhân (`15,7 GB` RAM). Trên hạ tầng triển khai tách BE và PostgreSQL riêng, cần chạy lại `03-full` để xác minh margin thực tế qua mạng LAN/TLS và theo dõi `pg_stat_activity`.
4. **Giới hạn đo mạng `P2` và `NFR-PERF-003` — Owner: `A2` / `A3` / QA:**
   - Số đo `P2` (`Transfer Delta = 0,1 ms`) phản ánh loopback; trên môi trường staging (`client 10 Mbps / server 100 Mbps`), thời gian truyền `2 MiB` sẽ chi phối phần lớn độ trễ đầu-cuối (dự kiến vẫn dư địa lớn dưới ngưỡng `15.000 ms`). Cần bổ sung lượt đo Playwright/Selenium thời gian hiển thị UI thực tế để hoàn tất `NFR-PERF-003`.
5. **Khởi động nóng `SXSSFWorkbook` trên `P3-Export` (`1.855 ms` lần đầu → `334–474 ms` lần sau) — Owner: `A2` (`importer/export/`):**
   - Chi phí hoàn toàn nằm sâu dưới ngưỡng `30.000 ms`; tuy nhiên `EventAttendanceExportController` trả `byte[]` gom trên heap (`1,02 MB` CSV / `223 KB` XLSX cho `3.000` dòng). Nếu tương lai mở rộng tới trần `50.000` dòng × nhiều admin xuất đồng thời, nên cân nhắc streaming thẳng qua `StreamingResponseBody`.

---

## 8. Lệnh Tái lập & Đường dẫn Bằng chứng (`target/jmeter/`)

```powershell
# 1. Nạp & kiểm định dữ liệu QA tổng hợp (3.113 SV / 41.963 bản ghi)
cd D:\QNU-EVENT\QNU-Events-BE
.\scripts\load-qa-dataset.ps1
.\scripts\load-qa-dataset.ps1 -VerifyOnly

# 2. Thực thi tuần tự 8 hồ sơ đo tải QE-46
cd D:\QNU-EVENT\QNU-Events-BE\src\test\AutomationTest\JMeterTest\scripts
.\run-jmeter.ps1 -Plan 01 -Threads 20 -Duration 60 -CollectTelemetry -CleanupAfterRun
.\run-jmeter.ps1 -Plan 02 -BurstUsers 50 -QuotaTotal 10 -CollectTelemetry -CleanupAfterRun
.\run-jmeter.ps1 -Plan 03-full -P1Mode qr -P1CheckInUsers 3000 -P1ReadUsers 100 -P1Workers 150 -KeepP1Tokens -CollectTelemetry
# (Chạy cleanup-perf-data.sql giữa QR và GPS)
.\run-jmeter.ps1 -Plan 03-full -P1Mode gps -P1CheckInUsers 3000 -P1ReadUsers 100 -P1Workers 150 -CollectTelemetry -CleanupAfterRun
.\run-jmeter.ps1 -Plan 04 -StressThreads 60 -TargetRpm 6000 -Duration 60 -CollectTelemetry
.\run-jmeter.ps1 -Plan 05 -P2Users 20 -CollectTelemetry -CleanupAfterRun
.\run-jmeter.ps1 -Plan 06 -P3RowCount 3000 -CollectTelemetry
.\run-jmeter.ps1 -Plan 07 -P3ExportExpectedRows 3000 -P3ExportLoops 3 -CollectTelemetry

# 3. Hậu kiểm bất biến DB
cd D:\QNU-EVENT\QNU-Events-BE
.\scripts\load-qa-dataset.ps1 -VerifyOnly
```

- **HTML Dashboards (`target/jmeter/reports/`):**
  - `01-baseline-read-and-auth-load_20261220_162843/index.html`
  - `02-registration-quota-burst_20261220_163019/index.html`
  - `03b-p1-full-3000-checkin-load_qr_20261220_163612/index.html` *(lượt sạch; lượt trước sửa JMX: `..._163049/index.html`)*
  - `03b-p1-full-3000-checkin-load_gps_20261220_163811/index.html`
  - `04-stress-and-spike-test_20261220_164022/index.html`
  - `05-p2-evidence-upload-load_20261220_164149/index.html`
  - `06-p3-student-import-load_20261220_164218/index.html`
  - `07-p3-attendance-export-load_20261220_164242/index.html`
- **Raw CSV, SLA JSON, DB Verify & Telemetry (`target/jmeter/results/`):** Các tệp cùng tiền tố timestamp `*_sla.json`, `*_db_verify.json`, `p1_login_warmup_20261220_163049.json`, `p1_prereg_*_20261220_*.json`, `telemetry_*_summary.json` và `*.csv` gốc giữ nguyên 100% mẫu.

---

## 9. Phụ lục Sprint 4 (`01/01/2027`) — Đóng Cổng Phát hành `G6` cho Plan `02` (`QE-224`, PR `#170`)

> **Mục tiêu:** Giải quyết duy nhất vi phạm SLA còn lại từ đợt đo Sprint 3 (`Plan 02` Quota Burst `p95 = 2.002 ms > 2.000 ms`) mà **không sửa kịch bản JMeter** (`02-registration-quota-burst.jmx` giữ nguyên bản `100%` — `R2`), **không tạo Flyway `V3`** (`R6`) và giữ **1 đường khóa duy nhất `events FOR UPDATE`** bảo toàn tuyệt đối `0` overbooking.  
> **Jira & PR:** `QE-224` · BE PR [`#170`](https://github.com/GMIOS25/QNU-Events-BE/pull/170) (commit `33ae572`, merge `fc45b3c`, CI run [`53126966425`](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/53126966425): `verify` PASS `562s` với `625/625` ITs trên `PostgreSQL 17` sạch, `docker-build` PASS `94s`).

### 9.1. Tóm tắt Tối ưu Vùng găng (`RegistrationService` & `RegistrationAllocationStore`)
1. **Đọc tiền điều kiện trước khóa (`findPreconditionContext` + preload `StudentScopeProfile`):** Kiểm tra trạng thái sự kiện, `EXISTS event_audience`, `EXISTS event_pools`, `LEFT JOIN LATERAL` chế tài đang hiệu lực và nạp trước hồ sơ phạm vi SV (khi `hasPools = true`, có fallback trong khóa) trước khi vào giao dịch giữ khóa.
2. **Giữ 1 đường khóa `events FOR UPDATE` + tránh lỗi EPQ (`findInLockContext`):** Khóa `events FOR UPDATE` và tách `findInLockContext` không khóa ngay sau đó để có snapshot Read Committed mới (tránh hiện tượng EvalPlanQual đọc cũ trên `LEFT JOIN LATERAL`/`EXISTS`), bỏ qua `lockEventPools()` khi `!hasPools`.
3. **PostgreSQL writable CTE nguyên tử (`claimSeatWithPoolAtomic`, `claimSeatWithoutPoolAtomic`, `enqueueWaitlistWithPoolAtomic`, `enqueueWaitlistWithoutPoolAtomic`):** Gộp cập nhật `events`, `event_pools` và chèn `registrations` vào **1 round-trip** nguyên tử, kiểm tra đồng thời `registered_count < quota_total` và `used < capacity` nên giảm tổng số round-trip dưới khóa từ **`9 → 4`** (nhánh có pool) và **`8 → 3`** (nhánh không pool), đồng thời khóa cứng bất biến qua `RegistrationConcurrencyIT.pooledQuotaTotalLessThanSumOfPoolCapacitiesHasZeroDrift()`.

### 9.2. Kết quả Đo lại Thực tế Plan `02` Nguyên bản (`01/01/2027`, `R1`)

- **Kịch bản:** `02-registration-quota-burst.jmx` **không chỉnh sửa** (`N = 50` VU đồng loạt qua `SyncTimer`, `10` suất, `event_pools` `ALL`, JAR build mới `-Xms512m -Xmx2048m`, bộ dữ liệu QA `3.113` SV / `41.963` bản ghi).
- **Minh bạch môi trường đo (`R1`):** Thực thi trên máy Windows 11 CPU **`Intel(R) Core(TM) 5 210H`** + **`PostgreSQL 16.4`** (WSL2 Docker) — khác phần cứng so với máy nền `20/12/2026` (`i5-12450H` + `PostgreSQL 17.11`). Mẫu đối chứng `01 - POST /api/v1/auth/login` (`BCrypt(12)`) trên cùng đợt chạy cho thấy tốc độ xử lý CPU tương đương rất sát (`avg = 284,6 ms` so với mốc `274,7 ms` ngày `20/12/2026`), khẳng định mức giảm độ trễ `2,82×` ở `p95` xuất phát từ tối ưu vùng găng SQL. Toàn bộ suite tích hợp (`625/625`) của commit `33ae572` đồng thời đã được xác minh xanh trên `PostgreSQL 17` sạch trong CI run `53126966425`.

| API Label (`02-registration-quota-burst.jmx`) | N | RPS | Min (ms) | Avg (ms) | p50 (ms) | p90 (ms) | p95 (ms) | p99 (ms) | Max (ms) | Tech% | B4xx | Kết luận |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `01 - POST /api/v1/auth/login (Burst Student)` | 50 | 9,66 | 270 | 284,6 | 284 | 292 | **295** | **299** | 299 | 0% | 0 | **PASS** *(baseline avg `274,7 ms`)* |
| `02 - POST /api/v1/events/{id}/registrations (BURST)` | 50 | 50,00 | **355** | **526,9** | **512** | **689** | **`709`** | **`721`** | **721** | **0%** | **0** | **PASS** *(baseline `2.002 ms`, nhanh hơn `2,82×`)* |

- **Đối chiếu bất biến PostgreSQL sau tải (`0` vi phạm):**
  - `quota_total = 10` · `registered_count = 10` · `pool_used_sum = 10` · `reg_rows = 10` · `wl_rows = 40` · `next_wait_order = 40` · `unique_wait = 40` · `assertionFailures = 0` (**`0` overbooking**, FIFO `wait_order` chính xác, **`0` pool drift**).
- **Trạng thái cổng `G6` / `NFR-PERF-002` sau Sprint 4:** **`PASS` (Đã đóng tại `QE-224` — `p95 = 709 ms << 2.000 ms`, `p99 = 721 ms << 5.000 ms`, `Tech% = 0%`).**
