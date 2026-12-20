# Kiểm thử Hiệu năng QNU-Events với Apache JMeter 5.6.3 (Sprint 2–3 · QE-85 / QE-53 / QE-46)

Bộ kịch bản kiểm thử hiệu năng (Baseline, Burst/Concurrency, P1 Concentrated Attendance, Stress/Spike, P2 Evidence Upload, P3 3,000-Row Student Import) cho Backend **QNU-Events** xây dựng bằng **Apache JMeter 5.6.3**, đối chiếu trực tiếp với **Mục 4.1 (`NFR-PERF-001..010`, `NFR-QUAL-001`)** trong `docs/spec/QNU_Event_SRS.docx` (`v1.2`) và đặc tả cổng phát hành chính thức tại [`docs/test/sprint2-performance-release-gate.md`](../../../../docs/test/sprint2-performance-release-gate.md).

---

## 1. Chỉ tiêu SLA mục tiêu & Phân bổ Kịch bản (`A-QE85-01`)

| Hồ sơ / Mã SRS | Hạng mục đo | Ngưỡng đạt (SLA) | Kịch bản JMeter phủ |
|---|---|---|---|
| **P1 — `NFR-PERF-001`** | Tỷ lệ lỗi kỹ thuật (`5xx`, timeout, `429`) dưới tải P1 (tách biệt với `4xx` nghiệp vụ) | **`<= 1,0%`** | `01`, `02`, `03`, `04` |
| **P1 — `NFR-PERF-002`** | Độ trễ từng API tương tác (giữ nguyên 100% mẫu chậm/timeout; không dùng `DurationAssertion` từng mẫu) | **`p95 <= 2.000 ms`**, **`p99 <= 5.000 ms`** | `01`, `02`, `03`, `04` |
| **P1 — `NFR-PERF-008` / `010`** | Xoay vòng mã Dynamic QR (10s + grace 3s), GPS Haversine (`-Jp1Mode=gps`) & Idempotency Replay cùng payload (`A-QE8-02`) | Replay cùng `Idempotency-Key` & cùng payload trả `200 ACCEPTED` đồng nhất `acceptedAt` | `03` |
| **`NFR-QUAL-001`** | Bất biến tranh chấp đồng thời (`INV-REG-01`, `event_pools`, `WAITING_LIST` FIFO `QE-39`, `INV-ATT-01`) | **`0` overbooking**, `pool.used == registeredCount`, `waitOrder` duy nhất, **`0` điểm danh `ACCEPTED` trùng** | `02`, `03` |
| **P2 — `NFR-PERF-004`** | `20` sinh viên đồng thời tải ảnh JPEG hợp lệ **`2 MB`** lên `/attendance/evidence` (cô lập khỏi P1) | **`>= 95%` trả `201 PENDING`** (không bao giờ `ACCEPTED`) trong **`<= 15.000 ms`**, `0` lỗi `5xx`, tách thời gian truyền vs server | `05` |
| **P3-Import — `NFR-PERF-005`** | `SYSTEM_ADMIN` nhập tệp tổng hợp **`3.000` dòng** (CSV & XLSX riêng biệt, tiếng Việt UTF-8, giữ số `0` đầu, 10 dòng lỗi gồm Formula Injection) | Hoàn tất mỗi tệp kèm `ImportReport` khớp trong **`<= 60.000 ms` (`<= 60s`)**, `0` lỗi `5xx` | `06` |
| **P3-Export — `NFR-PERF-005`** | Xuất báo cáo điểm danh `3.000` bản ghi CSV & XLSX (có/không lọc, `QE-63`) | Hoàn tất mỗi tệp trong **`<= 30.000 ms` (`<= 30s`)**, `0` lỗi `5xx`, `X-Export-Row-Count == 3000`, `Cache-Control: private, no-store` | `07` |

---

## 2. Cấu trúc thư mục `src/test/AutomationTest/JMeterTest/`

```text
src/test/AutomationTest/JMeterTest/
├── plans/
│   ├── 01-baseline-read-and-auth-load.jmx          # Tải nền V1+V2 (mỗi VU dùng tài khoản riêng từ perf_students.csv, tránh giới hạn 5 phiên QE-30)
│   ├── 02-registration-quota-burst.jmx             # Đột biến tranh suất Pool (QE-39: 201 REGISTERED + 201 WAITING_LIST FIFO + 0 overbooking)
│   ├── 03-p1-dynamic-qr-checkin-load.jmx           # Hồ sơ P1 smoke/scaled: hỗ trợ -Jp1Mode=qr|gps, snapshot usedQrToken, TG3 đọc từ tail CSV, kiểm chứng INV-ATT-01
│   ├── 03b-p1-full-3000-checkin-load.jmx           # Hồ sơ P1 toàn tải QE-46: 3.000 SV / 60s (40 -> đỉnh 100 req/s x 10s -> 40 req/s) + 100 phiên đọc + 300 replay
│   ├── 04-stress-and-spike-test.jmx                # Stress & Spike vượt tải (Constant Throughput Timer 100 req/s trên 5 read APIs V1+V2)
│   ├── 05-p2-evidence-upload-load.jmx              # Hồ sơ P2 SRS: 20 x 2MB JPEG multipart upload -> 201 PENDING (<= 15s, tách transfer vs server)
│   ├── 06-p3-student-import-load.jmx               # Hồ sơ P3-Import SRS: Import 3.000 SV CSV & XLSX (dryRun=true & dryRun=false, <= 60s)
│   └── 07-p3-attendance-export-load.jmx            # Hồ sơ P3-Export SRS (QE-63): Export 3.000 bản ghi CSV & XLSX không lọc/có lọc (<= 30s)
├── data/
│   ├── demo_users.csv                              # 3 SV nền DemoDataSeeder (sv001..sv003)
│   └── perf_students.csv                           # Đồng bộ 3.000 SV QA tổng hợp từ scripts/load-qa-dataset.ps1 (loginId,password,classId)
├── config/
│   └── user.properties                             # Percentiles p90/p95/p99, UTF-8, timestamp ms, lưu đầy đủ CSV không lọc mẫu chậm/timeout
└── scripts/
    ├── prepare-perf-data.sql                       # Dự phòng seed độc lập N SV perf_sv_* tương thích V2 (app_user.email + student_profile)
    ├── prepare-p1-full-scale.ps1                   # Chuẩn bị tiền điều kiện P1 toàn tải: pre-auth 3.000 SV, tạo/công bố event, đăng ký thật & sinh lịch open-model
    ├── cleanup-perf-data.sql                       # Dọn [JMETER-*], perf_sv_* và p3_* trên đủ bảng V1+V2 (tôn trọng trg_audit_logs_immutable)
    ├── generate-p2-p3-fixtures.ps1                 # Sinh deterministic ảnh 2MB JPEG hợp chuẩn ImageIO + CSV/XLSX 3.000 dòng (0 PII) vào target/jmeter/fixtures/
    └── run-jmeter.ps1                              # Runner 1-click + telemetry + chấm SLA từng API + DB verify + dọn p3_* & token tạm (R7)
```

---

## 3. Hướng dẫn Chuẩn bị & Thực thi

### Bước 1: Khởi động PostgreSQL 17, Backend (`dev`) và nạp Bộ dữ liệu QA 3.000 SV
```powershell
cd D:\QNU-EVENT\QNU-Events-BE
docker compose up -d
.\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=dev
```
Trong cửa sổ PowerShell thứ hai, nạp bộ QA seed 3.000 sinh viên (tự động đồng bộ `src\test\AutomationTest\JMeterTest\data\perf_students.csv`):
```powershell
.\scripts\load-qa-dataset.ps1
```
*(Nếu chạy độc lập không dùng QA seed, có thể dùng phương án dự phòng: `docker compose exec -T postgres psql -U qnu_events -d qnu_events -v student_count=100 < src\test\AutomationTest\JMeterTest\scripts\prepare-perf-data.sql` và thêm cờ `-GenerateCsvCount 100` khi chạy `run-jmeter.ps1`.)*

### Bước 2: Chạy Smoke / Baseline Sprint 2 (`QE-85`) bằng `run-jmeter.ps1`
`run-jmeter.ps1` tự động phát hiện `jmeter` trên PATH hoặc tự giải nén Apache JMeter 5.6.3 qua `.\mvnw.cmd -B -ntp jmeter:configure -Pjmeter-test` (không dùng `-DskipTests`), tự sinh fixture P2/P3 vào `target/jmeter/fixtures/`, chạy kịch bản, in bảng SLA theo từng API, xuất HTML Dashboard + JSON tóm tắt và tự dọn bản ghi `p3_*` sau Plan `06`:

```powershell
cd D:\QNU-EVENT\QNU-Events-BE\src\test\AutomationTest\JMeterTest\scripts

# Chạy smoke nhanh toàn bộ 6 kịch bản (01..06) cho Sprint 2 QE-85 và dọn dữ liệu tạm sau chạy
.\run-jmeter.ps1 -Plan all -SmokeMode -CleanupAfterRun

# Chạy riêng P1 ở chế độ GPS (-P1Mode gps)
.\run-jmeter.ps1 -Plan 03 -SmokeMode -P1Mode gps -CleanupAfterRun

# Chạy riêng P2 (20 upload đồng thời 2MB JPEG)
.\run-jmeter.ps1 -Plan 05 -P2Users 20 -CleanupAfterRun

# Chạy riêng P3 (3.000 dòng CSV & XLSX dryRun + commit, tự dọn p3_* qua psql)
.\run-jmeter.ps1 -Plan 06 -P3RowCount 3000
```

### Bước 3: Chạy Toàn tải Hồ sơ P1/P2/P3 cho Sprint 3 (`QE-46`)
> **Lưu ý:** Chạy toàn tải `3.000` VU yêu cầu đã nạp đủ 3.000 SV trong `perf_students.csv` (`load-qa-dataset.ps1`) và chuẩn hóa cấu hình môi trường đo theo `docs/test/sprint2-performance-release-gate.md` §3 & §6. Tệp JWT tạm (`target/jmeter/fixtures/p1_tokens.csv`) được tự động xóa ngay sau khi kết thúc (`R7`).

```powershell
cd D:\QNU-EVENT\QNU-Events-BE\src\test\AutomationTest\JMeterTest\scripts

# P1 toàn tải QR: 3.000 SV / 60s (40 -> đỉnh 100 req/s x 10s -> 40 req/s) + 100 phiên đọc + 300 replay
.\run-jmeter.ps1 -Plan 03-full -P1Mode qr -P1CheckInUsers 3000 -P1ReadUsers 100 -P1Workers 150 -KeepP1Tokens -CollectTelemetry

# P1 toàn tải GPS (tái sử dụng p1_tokens.csv và tự xóa token sau khi hoàn tất)
.\run-jmeter.ps1 -Plan 03-full -P1Mode gps -P1CheckInUsers 3000 -P1ReadUsers 100 -P1Workers 150 -CollectTelemetry -CleanupAfterRun

# Stress & Spike 100 req/s (60 VU @ 6.000 rpm, 60s)
.\run-jmeter.ps1 -Plan 04 -StressThreads 60 -TargetRpm 6000 -Duration 60 -CollectTelemetry

# P2 toàn tải: 20 x 2 MiB JPEG đồng thời (cô lập khỏi P1)
.\run-jmeter.ps1 -Plan 05 -P2Users 20 -CollectTelemetry -CleanupAfterRun

# P3-Import toàn tải: 3.000 dòng CSV & XLSX
.\run-jmeter.ps1 -Plan 06 -P3RowCount 3000 -CollectTelemetry

# P3-Export toàn tải: 3.000 bản ghi CSV & XLSX (QE-63, sự kiện [QA-P1-SCALE])
.\run-jmeter.ps1 -Plan 07 -P3ExportExpectedRows 3000 -P3ExportLoops 3 -CollectTelemetry
```

### Bước 4: Chạy trực tiếp qua Maven Plugin (`-Pjmeter-test`)
Maven profile `-Pjmeter-test` chạy từ thư mục `src/test/AutomationTest/JMeterTest/plans/` (mặc định dùng `config/user.properties` có `p90`/`p95`/`p99`):
```powershell
cd D:\QNU-EVENT\QNU-Events-BE

# Chuẩn bị fixture P2/P3 trước khi chạy Plan 05 hoặc 06
.\src\test\AutomationTest\JMeterTest\scripts\generate-p2-p3-fixtures.ps1

# Chạy riêng một kịch bản thông qua jmeter-maven-plugin (không bỏ qua unit test bằng -DskipTests)
.\mvnw.cmd -B -ntp jmeter:configure jmeter:jmeter jmeter:results -Pjmeter-test -Djmeter.testFile=01-baseline-read-and-auth-load.jmx
```

### Bước 5: Dọn dẹp thủ công & Xác minh bất biến sau chạy
```powershell
cd D:\QNU-EVENT\QNU-Events-BE
Get-Content -Raw src\test\AutomationTest\JMeterTest\scripts\cleanup-perf-data.sql | docker compose exec -T postgres psql -U qnu_events -d qnu_events
Get-Content -Raw scripts\verify-qa-dataset.sql | docker compose exec -T postgres psql -U qnu_events -d qnu_events
```
