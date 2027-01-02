# Biên bản Diễn tập Khôi phục — RPO/RTO (`QE-48` / `QE-206`)

> **Lần 1 — diễn tập cục bộ, `20/12/2026`** (§1–§6). **Lần 2 — VPS staging, `30/12/2026`** (§7). **Lần 3 — VPS live 2-store backup & non-destructive restore drill, `01/01/2027`** (§8).
> Mục tiêu `NFR-QUAL-004`: **RPO ≤ 15 phút**, **RTO ≤ 4 giờ**. Quy trình theo [`backup-restore-runbook.md`](backup-restore-runbook.md).
> Mọi mốc giờ là UTC, lấy từ log của chính các lệnh trong lần chạy (`R1`).

---

## 1. Kết quả

| Chỉ số | Mục tiêu | Đo được (lần 1, cục bộ) | Đánh giá |
|---|---|---|---|
| **RTO** (từ lúc sự cố tới khi hệ thống phục vụ lại và qua kiểm tra) | ≤ 4 giờ | **3 phút 15 giây** (`14:23:42` → `14:26:57`) | ✅ Đạt |
| **Dữ liệu mất thực tế** | ≤ 15 phút | **10 phút 24 giây** (10 bản ghi tạo từ `14:13:29` tới `14:22:33`) | ✅ Đạt |
| **RPO xấu nhất theo lịch cron hiện tại** | ≤ 15 phút | ≈ **15 phút + thời gian một lần backup** (lần chạy này `75`–`91` giây) ≈ **16,5 phút** | ⚠️ Vượt nhẹ — đề xuất `A-BKP-07` (§5, F2) |
| Toàn vẹn sau khôi phục | Không mất/hỏng dữ liệu ngoài khoảng RPO | `events`/`event_audience` thiếu đúng 10 dòng ứng với 10 bản ghi trong khoảng mất; `2.065/2.065` ảnh khớp SHA-256; kiểm tra chức năng đạt | ✅ Đạt |

## 2. Môi trường

| Thành phần | Giá trị |
|---|---|
| Máy | Windows 11, Docker Desktop (Docker `29.9.2`), Git Bash |
| Mã nguồn | BE `develop @ ac7f97b` + bản sửa `restore.sh` trong cùng PR (§5, F1) |
| CSDL | Compose project riêng `qe206drill`, `postgres:17-alpine`, cổng `127.0.0.1:55432` — **không** dùng DB dev |
| Backend | `mvnw spring-boot:run`, profile `dev`, cổng `18080`, thư mục ảnh riêng |
| Dữ liệu | Demo seed + `scripts/seed-qa-dataset.sql` (A2, áp trực tiếp bằng `psql`): `verify-qa-dataset.sql` **PASS** — `3.113` SV tổng hợp, `41.963` bản ghi nghiệp vụ, `5/5` vai trò, `0` vi phạm. Trước sự cố: `25` bảng, `51.829` dòng |
| Ảnh minh chứng | `2.065` dòng `attendance_evidences`. Bộ seed chỉ dùng `4` `storage_key` chung nên trong **DB diễn tập** mỗi dòng được đổi sang khóa riêng `ev_<id>.jpg|png` và tạo `2.065` tệp riêng (ảnh mẫu JPEG/PNG của `load-qa-dataset.ps1` + phần đệm ngẫu nhiên, `51.914` byte/tệp, tổng `106 MB`) |
| Lịch backup | `scripts/ops/backup.sh` mỗi `15` phút, `BACKUP_ROOT` riêng |
| Tải ghi | Mỗi `60` giây: đăng nhập `owner01` + `POST /api/v1/events` tạo sự kiện nháp có tiêu đề `[DRILL-nnn] <giờ UTC>` (bản ghi đánh dấu để đo dữ liệu mất) — `40/40` lần trả `201` |

## 3. Diễn biến

### 3.1. Pha sao lưu và ghi

| Giờ (UTC) | Sự kiện | Ghi chú |
|---|---|---|
| `13:43:18` | Bắt đầu ghi đánh dấu; backup #1 | Chép lần đầu `2.065` ảnh vào kho bản sao |
| `13:44:49` | Backup #1 `BACKUP_OK` | `91` giây; `db.dump` `1.114.311` byte; riêng bước `sha256sum -c` kho ảnh ≈ `62` giây |
| `13:58:21` → `13:59:37` | Backup #2 `BACKUP_OK` | `75` giây; ảnh mới `0` |
| `14:13:18` → `14:14:43` | Backup #3 `BACKUP_OK` | `84` giây; `db.dump` `1.118.631` byte — **bộ dùng để khôi phục** |
| `14:22:33` | Bản ghi đánh dấu cuối `[DRILL-040]` | |
| `14:23:20` | Dừng ghi | |

### 3.2. Sự cố và khôi phục

Sự cố mô phỏng **mất máy chủ dữ liệu**: dừng backend, `docker compose down -v` (xóa hẳn volume PostgreSQL), xóa thư mục ảnh online.

| Giờ (UTC) | Bước | Thời lượng |
|---|---|---|
| `14:23:42` | **T0** — sự cố xảy ra/được phát hiện | — |
| `14:23:49` → `14:23:53` | B1. Dựng lại PostgreSQL trống (`docker compose up -d --wait`) | `4` giây (+`7` giây thao tác) |
| `14:23:53` → `14:26:27` | B2. `restore.sh latest --replace-live --yes-i-understand --evidence-dir …` | `154` giây |
| | — kiểm `SHA256SUMS` + checksum kho bản sao | `5` giây |
| | — `pg_restore` vào DB tạm, kiểm bảng bắt buộc + Flyway `2` | `3` giây |
| | — chép `2.065` ảnh + `sha256sum -c` ở đích | `143` giây |
| | — hoán đổi DB (DB trống cũ đổi tên `…_pre_restore_…`) | `2` giây |
| `14:26:44` → `14:26:56` | B3. Khởi động backend tới khi `/actuator/health` = `UP` | `12` giây (+`17` giây thao tác) |
| `14:26:56` → `14:26:57` | B4. Kiểm tra chức năng | `1` giây |
| `14:26:57` | **Hệ thống phục vụ lại** | **RTO = 3 phút 15 giây** |

### 3.3. Kiểm tra sau khôi phục

| Kiểm tra | Kết quả |
|---|---|
| `GET /actuator/health` | `200 UP` |
| Đăng nhập `sv001` (STUDENT), `qa_owner04` (EVENT_OWNER) | `200`, `200` |
| `GET /api/v1/me/history` (`sv001`) | `200` |
| `GET /api/v1/review/evidences/{id}/file` (minh chứng thuộc sự kiện của `qa_owner04`) | `200`, `51.914` byte, **trùng từng byte** với tệp đã khôi phục |
| Đối chiếu độc lập khóa ảnh trong DB với tệp ở đích (`comm`) | `2.065` khóa / `2.065` tệp, thiếu `0` |
| Bản ghi đánh dấu còn lại | `[DRILL-001]` → `[DRILL-030]` (cuối: `14:12:29`, trước mốc dump `14:13:18`); mất `[DRILL-031]` → `[DRILL-040]` |
| Số dòng so với trước sự cố | `events` `85 → 75`, `event_audience` `2.602 → 2.592` (đúng 10 sự kiện mất). `auth_session`, `audit_logs` lệch do mất 10 lần đăng nhập trong khoảng RPO và có thêm các lần đăng nhập của bước kiểm tra. Các bảng khác khớp |

## 4. Đối chiếu RPO

- Dữ liệu của một bộ backup là trạng thái lúc `pg_dump` chạy (đầu mỗi lần backup), nhưng bộ đó chỉ dùng được khi đã ghi `BACKUP_OK`, sau khi kiểm chứng xong.
- Lần này sự cố xảy ra `10 phút 24 giây` sau mốc dump của bộ #3 nên mất 10 bản ghi trong khoảng đó.
- **Trường hợp xấu nhất:** sự cố xảy ra ngay trước khi lần backup kế tiếp ghi `BACKUP_OK`. Khi đó bộ hợp lệ gần nhất là bộ trước, dữ liệu mất ≈ `15` phút (chu kỳ cron) + thời gian một lần backup. Với kho ảnh `106 MB` thời gian đó là `75`–`91` giây; nó tăng theo kích thước kho ảnh vì mỗi lần backup kiểm lại checksum toàn bộ ảnh online (F3).

## 5. Phát hiện và xử lý

| Mã | Phát hiện | Xử lý |
|---|---|---|
| **F1** | `restore.sh` báo **sai** "`1.990` minh chứng không có file" dù đủ `2.065/2.065` tệp. Nguyên nhân: vòng kiểm dùng `printf … \| grep -q` dưới `set -o pipefail`; `grep -q` thoát sớm làm `printf` nhận `SIGPIPE` nên pipeline bị coi là "không tìm thấy" khi danh sách vượt bộ đệm pipe (~64 KB). Lần thử `QE-205` chỉ có vài tệp nên không lộ. Tái hiện với cùng dữ liệu: logic cũ + `pipefail` báo thiếu `1.843` (số thay đổi mỗi lần chạy); cùng logic không `pipefail` báo `0` — xác nhận nguyên nhân. | **Đã sửa trong PR này:** thêm `count_missing` (`sort` + `comm`, đọc hết đầu vào) ở `scripts/ops/lib.sh`, dùng trong `restore.sh`; kiểm bảng bắt buộc dùng here-string. Kiểm lại: khôi phục vào DB khác báo thiếu `0`; hàm với `2.065` mục báo `0`, xóa 1 tệp báo `1`, danh sách rỗng báo `0`. |
| **F2** | RPO xấu nhất ≈ `16,5` phút > `15` phút với cron `*/15` (`A-BKP-01`). | Đề xuất `A-BKP-07` (chưa duyệt): chạy backup mỗi `10` phút → xấu nhất ≈ `11,5` phút. Chưa đổi `backup.cron.example` khi chưa được duyệt. |
| **F3** | Thời gian backup và khôi phục tăng theo kích thước kho ảnh: kiểm checksum `106 MB` mất ≈ `62` giây mỗi lần backup; chép + kiểm `2.065` tệp khi khôi phục mất `143` giây (Docker Desktop trên Windows, bind mount). | Đo lại trên VPS (Linux, volume Docker) ở lần 2. Nếu kho ảnh thật làm một lần backup vượt vài phút thì cần tách lịch kiểm chứng ảnh (vd. chỉ kiểm ảnh mới mỗi lần, kiểm toàn bộ hằng ngày) — ghi nhận, chưa làm. |
| **F4** | `scripts/seed-qa-dataset.sql` dùng `4` `storage_key` chung cho `2.065` minh chứng, không phản ánh kho ảnh thật khi diễn tập/kiểm thử tải. | Ghi nhận cho A2 (`R8`); diễn tập này chỉ đổi khóa trong DB diễn tập. |

## 6. Giới hạn của lần 1

- Chạy trên máy cá nhân Windows + Docker Desktop, không phải VPS Linux; backend chạy bằng Maven thay vì container `compose.staging.yaml`; chưa có Caddy/TLS.
- Ảnh minh chứng là tệp tổng hợp `~50 KB`; ảnh thật có thể tới `< 5 MB`/tệp nên thời gian chép/kiểm sẽ lớn hơn.
- Chưa có bản sao ngoài máy chủ (`A-BKP-05`): nếu mất cả máy chứa `BACKUP_ROOT` thì không khôi phục được — lần 2 cần diễn tập khôi phục từ bản sao off-host.
- RTO tính từ lúc phát hiện sự cố; chưa tính thời gian cấp máy chủ mới khi mất hẳn VPS.

## 7. Lần 2 — VPS staging (`30/12/2026`)

### 7.1. Kết quả

| Chỉ số | Mục tiêu | Đo được (lần 2, VPS) | Lần 1 (cục bộ) | Đánh giá |
|---|---|---|---|---|
| **RTO** (dừng backend → backend `readiness` `UP`) | ≤ 4 giờ | **39,6 giây** (`14:37:26.0` → `14:38:05.7`) | 3 phút 15 giây | ✅ Đạt |
| **Dữ liệu mất thực tế** | ≤ 15 phút | **8 phút 01 giây** — mất đúng 7 bản ghi đánh dấu `[DRILL-024..030]` (`14:30:25` → `14:36:29`); `[DRILL-023]` (`14:29:25`) còn | 10 phút 24 giây | ✅ Đạt |
| **RPO xấu nhất** với cron `*/10` (`A-BKP-07`) | ≤ 15 phút | 10 phút + một lần backup (`12`–`17` giây) ≈ **10 phút 17 giây** | ≈ 16,5 phút (`*/15`) | ✅ Đạt |
| Toàn vẹn sau khôi phục | Không mất/hỏng ngoài khoảng RPO | `2.065/2.065` ảnh khớp SHA-256 với manifest; `0` khóa ảnh trong DB thiếu file; số dòng `app_user`/`registrations`/`attendances`/`attendance_evidences` không đổi | — | ✅ Đạt |

### 7.2. Môi trường

| Thành phần | Giá trị |
|---|---|
| Máy chủ | VPS Ubuntu 24.04.1, `2` vCPU, `3,8 GB` RAM, ổ `22 GB` (dùng chung với một dự án khác; không đụng tới container của dự án đó) |
| Docker | Engine `29.1.3`, Compose `2.40.3` |
| Ứng dụng | `main` `5e2a7df`, `deploy/staging/compose.staging.yaml` + overlay VPS (Caddy edge sau reverse proxy chung), Flyway `2` |
| Dữ liệu | 7 tài khoản nền như `DemoDataSeeder` + `scripts/seed-qa-dataset.sql` (A2): `verify-qa-dataset.sql` **PASS** — `3.113` SV tổng hợp, `41.963` bản ghi nghiệp vụ, `0` vi phạm; `0` PII thật |
| Mật khẩu tài khoản diễn tập | Mọi tài khoản QA/nền mang hash không dùng được (seed A2 sao chép hash `Demo@12345` của `sv001`, tránh mở ~3.000 tài khoản mật khẩu công khai trên staging); riêng `owner01` có mật khẩu ngẫu nhiên chỉ lưu trên VPS trong lúc diễn tập |
| Ảnh minh chứng | `2.065` dòng, mỗi dòng đổi sang khóa riêng `ev_<id>.jpg\|png` (F4) với tệp tổng hợp `51.914` byte; tổng `106 MB` trong volume `evidence_staging_data` |
| Sao lưu | Cron `*/10` tạm thời (`/etc/cron.d`), `BACKUP_ROOT` riêng cho diễn tập, `KEEP_DAYS=7` |
| Tải ghi | Mỗi `60` giây: đăng nhập `owner01` + `POST /api/v1/events` tạo nháp `[DRILL-nnn] <giờ UTC>` |

### 7.3. Diễn biến (UTC)

| Mốc | Sự kiện | Ghi chú |
|---|---|---|
| `14:06:21` | Backup trạng thái gốc của staging (S0) | Dùng để trả staging về như cũ sau diễn tập |
| `14:06:24` → `14:06:36` | Nạp dữ liệu, kiểm `verify-qa-dataset.sql`, tạo `2.065` tệp ảnh | |
| `14:07:10` | Bắt đầu ghi đánh dấu | `[DRILL-001]` → `201` |
| `14:20:01` → `14:20:18` | Backup cron #1 `BACKUP_OK` | **`17,1` giây**, chép lần đầu `2.065` ảnh vào kho bản sao |
| `14:30:01` → `14:30:14` | Backup cron #2 `BACKUP_OK` | **`13,3` giây**, ảnh mới `0` |
| `14:37:26.0` | **Sự cố** — dừng backend | `[DRILL-030]` (`14:36:29`) là bản ghi cuối trước sự cố |
| `14:37:26` → `14:37:37` | `restore.sh 20261230T143001Z --replace-live --yes-i-understand --evidence-volume …` | **`11` giây**: kiểm checksum bộ + kho bản sao `3` s, `pg_restore` `3` s, ảnh `4` s, hoán đổi DB `1` s |
| `14:38:05.7` | Backend `readiness` `UP` | Spring khởi động ≈ `28` giây |
| `14:38:30` | Ghi đánh dấu trả `201` trở lại | Lượt `14:37:29` không phục vụ được (đang khôi phục) |
| `14:38:29` → `14:38:44` | Khôi phục nguội: `restore.sh … --target-db <mới> --evidence-dir <thư mục rỗng>` | **`14,8` giây**, chép `2.065/2.065` ảnh, khớp manifest — mô phỏng mất kho ảnh online |
| `14:40:01` → `14:40:13` | Backup cron #3 trên DB đã khôi phục `BACKUP_OK` | `12,0` giây |
| `14:42:23` → `14:42:56` | Dọn dẹp: khôi phục S0 (`--skip-evidence`, xem F5), xóa DB/ảnh/backup/cron diễn tập | Staging về đúng trạng thái trước diễn tập |

Khôi phục `--replace-live` không xóa ảnh đang có nên ở bước sự cố `evidence_files_copied=0`; đường chép ảnh được kiểm riêng bằng lần khôi phục nguội ở trên. RAM đỉnh của mỗi lần `backup.sh`/`restore.sh` ≈ `52 MB`.

### 7.4. Phát hiện

| Mã | Phát hiện | Xử lý |
|---|---|---|
| **F3** (đo lại) | Trên VPS (volume Docker, Linux) một lần backup `12`–`17` giây và khôi phục nguội `14,8` giây cho `106 MB` ảnh — nhanh hơn lần 1 `5`–`10` lần. | Chưa cần tách lịch kiểm chứng ảnh ở quy mô này. |
| **F5** | `restore.sh` dừng với "Ảnh ở đích không khớp manifest" khi khôi phục bộ backup **0 ảnh** vào thư mục/volume: `sha256sum -c` trên manifest rỗng báo `no checksum lines found`. Phát hiện trên VPS cùng ngày khi khôi phục bộ backup trạng thái gốc của staging (0 ảnh), trước lần 2. Khi lỗi, DB tạm `qnu_events_restoring_*` còn lại. | **Đã sửa trong PR này:** chỉ kiểm manifest khi khác rỗng (giống `verify_set_files`). Kiểm lại cục bộ: bản cũ tái hiện lỗi (`rc=1`); bản mới khôi phục bộ 0 ảnh (`rc=0`), bộ 1 ảnh vẫn kiểm checksum (`rc=0`), ảnh đích bị sửa vẫn bị chặn (`rc=1`). DB tạm còn sót khi lỗi: thêm `trap EXIT` xóa DB vừa khôi phục nếu script thoát lỗi **trước** bước hoán đổi (từ lúc hoán đổi trở đi giữ nguyên mọi DB để quay lui thủ công). Kiểm lại cục bộ: lỗi ảnh ở đích → DB tạm bị xóa, cả với `--replace-live` (DB đang chạy không đổi); khôi phục thành công → DB được giữ. |
| **F6** | Staging chưa có cron backup và chưa có `BACKUP_ROOT`; cron dùng trong diễn tập là tạm thời và đã gỡ. | Cần cài cron `*/10` theo `backup.cron.example` (đã đổi sang `*/10` trong PR này) — phụ trách hạ tầng staging (A0). |
| **F7** | Kho lưu trữ của job retention (`evidence_archive_staging_data`, `QE-203`) không nằm trong `backup.sh`/`restore.sh`. Lúc diễn tập kho này rỗng. | Ghi nhận; cần bổ sung trước khi bật `app.retention.enabled` (G9). |
| **F8** | Cron coi `%` là xuống dòng; dòng cron có `%` không được escape sẽ chạy sai mà không ghi log (gặp ở cron tạm của diễn tập, không phải `backup.cron.example`). | Thêm lưu ý vào `backup.cron.example`. |

### 7.5. Giới hạn của lần 2

- Bản backup vẫn nằm trên chính VPS; **chưa diễn tập khôi phục từ bản sao ngoài máy chủ** (`A-BKP-05`).
- Ảnh là tệp tổng hợp `~50 KB`; ảnh thật có thể tới `< 5 MB`/tệp nên thời gian chép/kiểm sẽ lớn hơn.
- Sự cố mô phỏng là thay DB đang chạy (`--replace-live`), không xóa volume PostgreSQL; RTO chưa gồm thời gian phát hiện sự cố và quyết định khôi phục, cũng như cấp máy chủ mới khi mất hẳn VPS.

---

## 8. Lần 3 — VPS live 2-store backup & non-destructive restore drill (`01/01/2027`, `QE-223` / `QE-228`)

### 8.1. Kết quả

| Chỉ số | Mục tiêu | Đo được (lần 3, VPS live 2-store) | Đánh giá |
|---|---|---|---|
| **Bộ sao lưu 2-store (`backup.sh`)** | Ghi `BACKUP_OK` + kiểm `SHA256SUMS` cho DB, `evidence`, `evidence-archive` | Bộ `20270101T130449Z` (`2027-01-01T13:04:49Z` → `13:04:53Z`, **`4` giây**, `BACKUP_OK=2027-01-01T13:04:53Z`) | ✅ Đạt |
| **Kích thước dump & phiên bản lược đồ** | Hợp lệ, `flyway_version = 2` | `db_dump_bytes = 1.089.654` byte · `flyway_version = 2` | ✅ Đạt |
| **Khôi phục không phá hủy (`restore.sh`)** | `<= 4` giờ, không đụng DB live | `2027-01-01T13:04:59Z` vào `qnu_events_drill_20270101`: **`elapsed_seconds = 8` giây**, `flyway_version = 2`, **`25/25` bảng** khớp | ✅ Đạt |
| **RPO xấu nhất với cron `*/10` thực tế (`F6`)** | `<= 15` phút | `10` phút + thời gian backup (`4` giây hiện tại; `12`–`17` giây với `106 MB` ảnh ở Lần 2) ≈ **`10 phút 4–17 giây`** | ✅ Đạt (**Đóng `F6`**) |
| **Toàn vẹn 2 kho minh chứng (`F7`)** | `evidence.manifest` & `evidence-archive.manifest` trong `SHA256SUMS` | `evidence_files = 0` (`newly_copied = 0`, `missing = 0`), `evidence_archive_files = 0` (`newly_copied = 0`, `missing = 0`); `SHA256SUMS` xác minh `100%` | ✅ Đạt (**Đóng `F7`**) |

### 8.2. Bằng chứng kỹ thuật & Kiểm đếm bảng (`R1`)

- **Môi trường thực thi:** VPS Ubuntu 24.04.1 (`160.250.247.19`, `https://qnuevents.cuog-hub.me`, **không reboot**), BE `main @ 21980d1`, FE `main @ 9c20bbf`, cấu hình kiểm soát phiên bản `deploy/staging/compose.staging.yaml` + `deploy/vps/compose.vps-traefik.yaml` (`COMPOSE_ENV_FILE=/opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging`, quyền `600 root:root`).
- **Checksum `SHA256SUMS` bộ `20270101T130449Z`:**
  - `db.dump`: `d53d6ea6ca1c6b5e703ab0cbb654472b2d378b82898b08d279fd4f3ee051926f`
  - `evidence.manifest`: `e3b0c442...b855` *(manifest rỗng hợp lệ, xác minh sạch theo bản vá `F5`)*
  - `evidence-archive.manifest`: `e3b0c442...b855` *(manifest rỗng hợp lệ, bổ sung theo `QE-223`)*
- **Số dòng khôi phục vào `qnu_events_drill_20270101` (`25/25` bảng, `flyway_version = 2`):**
  - `app_user = 6.281`, `student_profile = 6.279`, `user_role = 6.281`, `org_class = 362`, `intake_program = 202`, `org_specialization = 106`, `org_department = 52`, `audit_logs = 31`, `auth_session = 11`, `activity_category = 8`, `flyway_schema_history = 2`, và `14` bảng vận hành còn lại = `0`.
- **Dọn dẹp hậu diễn tập:** Xóa DB tạm `qnu_events_drill_20270101` (xác nhận máy chủ chỉ còn `postgres` và `qnu_events`), xóa `/var/backups/qnu-events/restores`; giữ nguyên bộ sao lưu trước đó (`20261231T074111Z`) và stack dùng chung `soa-market` (`18/18` healthy).

### 8.3. Đóng phát hiện `F6`, `F7`, `G9` & Giới hạn còn giữ (`A-BKP-05`)

- **`F6` ĐÃ ĐÓNG:** Cài đặt vĩnh viễn crontab của `root` chạy mỗi `10` phút (`*/10 * * * *`, `SHELL=/bin/bash`) gọi `scripts/ops/backup.sh` 2-store (`COMPOSE_EXTRA_FILES=deploy/vps/compose.vps-traefik.yaml`, `COMPOSE_ENV_FILE=/opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging`, `EVIDENCE_VOLUME=qnu-events-staging_evidence_staging_data`, `EVIDENCE_ARCHIVE_VOLUME=qnu-events-staging_evidence_archive_staging_data`, `BACKUP_ROOT=/var/backups/qnu-events`, `KEEP_DAYS=7`), ghi log về `/var/log/qnu-events/backup.log` (thư mục quyền `700`) kèm `/etc/logrotate.d/qnu-events-backup` (`daily`, `rotate 7`, `compress`, `delaycompress`, `missingok`, `notifempty`, `copytruncate`; `logrotate -d` OK).
- **`F7` & `G9` ĐÃ ĐÓNG:** Sau khi diễn tập khôi phục 2-store thành công, đã bật `APP_RETENTION_ENABLED=true` trong `.env.staging`, recreate riêng container `backend` (`healthy`, `restarts = 0`, `0` lỗi retention trong 60 dòng log cuối).
- **Giới hạn `A-BKP-05` (ghi nhận trung thực):** Hook sao lưu ngoài máy chủ `BACKUP_OFFHOST_HOOK` (+ `BACKUP_OFFHOST_STRICT=0|1`) đã hoàn thiện trong mã nguồn (`QE-223`, BE PR `#169`), nhưng đích lưu trữ ngoài máy chủ bên thứ 3 (S3/R2/VPS phụ) **tạm hoãn (deferred)** ngoài phạm vi Sprint 4 cho tới khi cấp tài nguyên lưu trữ độc lập ngoài VPS.
