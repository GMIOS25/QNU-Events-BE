# Runbook Sao lưu & Khôi phục — CSDL + Kho Minh chứng (`QE-48` / `QE-205`)

> Mục tiêu `NFR-QUAL-004`: **RPO ≤ 15 phút**, **RTO ≤ 4 giờ**. Diễn tập đo RPO/RTO trên staging thuộc `QE-206`.
> Script: [`scripts/ops/backup.sh`](../../scripts/ops/backup.sh), [`scripts/ops/restore.sh`](../../scripts/ops/restore.sh), [`scripts/ops/lib.sh`](../../scripts/ops/lib.sh), [`scripts/ops/backup.cron.example`](../../scripts/ops/backup.cron.example).
> Giả định liên quan: [`docs/decisions.md`](../decisions.md) Nhóm 20 (`A-BKP-01..07`).
> Diễn tập RPO/RTO (`QE-206`): [`restore-drill-record.md`](restore-drill-record.md).

---

## 1. Sao lưu những gì

| Thành phần | Cách sao lưu | Ghi chú |
|---|---|---|
| PostgreSQL 17 | `pg_dump -Fc --no-owner --no-acl` chạy **bên trong** container `postgres` | Không cần mật khẩu trên máy chạy script, không in bí mật ra log. |
| Ảnh minh chứng online (`EvidenceStoragePort`, adapter local) | Chép file mới vào **kho bản sao chỉ-thêm** `evidence/` + ghi `evidence.manifest` (sha256) cho từng bộ backup | Ảnh bất biến (`ev_<uuid>.jpg|png`, chỉ thêm hoặc xóa) nên mỗi file chỉ chép một lần. Kho bản sao **không bao giờ bị prune** (nền cho `QE-47`). |
| Ảnh minh chứng lưu trữ (`EvidenceArchivePort`, `QE-47` / `QE-223`) | Khi cấu hình `EVIDENCE_ARCHIVE_DIR` hoặc `EVIDENCE_ARCHIVE_VOLUME`, chép file mới vào **kho bản sao chỉ-thêm** `evidence-archive/` + ghi `evidence-archive.manifest` (sha256) | Tùy chọn để tương thích ngược với bộ backup 1-store cũ. Kho rỗng vẫn sinh manifest rỗng nằm trong `SHA256SUMS`. |

Cấu trúc `BACKUP_ROOT` (mặc định `~/qnu-events-backups`, staging đề xuất `/var/backups/qnu-events`, quyền `700`, file `600`):

```
BACKUP_ROOT/
├── evidence/                      kho bản sao ảnh online, chỉ thêm
├── evidence-archive/              kho bản sao ảnh archive (khi cấu hình 2-store), chỉ thêm
└── sets/<UTC yyyymmddTHHMMSSZ>/
    ├── db.dump                    bản dump custom format
    ├── evidence.manifest          "sha256  storage_key" của mọi ảnh online lúc backup
    ├── evidence-archive.manifest  "sha256  storage_key" của mọi ảnh archive lúc backup (2-store)
    ├── SHA256SUMS                 checksum db.dump + các manifest hiện có
    ├── backup.info                tóm tắt: Flyway version, số ảnh online/archive, thời gian chạy…
    └── BACKUP_OK                  chỉ có khi mọi bước kiểm chứng đạt
```

## 2. Kiểm chứng đọc lại (mỗi lần backup)

`backup.sh` chỉ ghi `BACKUP_OK` và đổi tên thư mục tạm `.tmp-*` thành bộ chính thức khi **tất cả** các bước sau đạt; sai bất kỳ bước nào thì mã thoát `≠ 0` và không để lại bộ dở dang:

1. `pg_restore --list` đọc được `db.dump` và mục lục có dữ liệu của các bảng bắt buộc (`REQUIRED_TABLES`).
2. `sha256sum -c` toàn bộ ảnh trong kho bản sao online theo `evidence.manifest`, và (khi có `evidence-archive.manifest` khác rỗng) toàn bộ ảnh trong kho bản sao `evidence-archive/` theo `evidence-archive.manifest`.
3. Đối chiếu khóa ảnh mà CSDL đang tham chiếu (`attendance_evidences.deleted_at IS NULL`) với manifest/kho bản sao online; khi cấu hình 2-store, đối chiếu thêm `attendance_evidences.archived_at IS NOT NULL` (`ARCHIVED_EVIDENCE_KEYS_SQL`) với manifest/kho bản sao `evidence-archive/`. Khóa thiếu file được ghi `evidence_referenced_but_missing` và `evidence_archive_referenced_but_missing` trong `backup.info` + cảnh báo (file đã thiếu từ phía nguồn, backup không tự sửa được).

Script **không ghi** vào CSDL ứng dụng (chỉ đọc). Cột `attendance_evidences.backup_verified_at` do job `QE-47` cập nhật.

## 3. Lịch chạy & xoay vòng

- Cron mỗi `10` phút ([`backup.cron.example`](../../scripts/ops/backup.cron.example), `A-BKP-07`) → RPO tối đa ≈ `10` phút + thời gian một lần chạy (diễn tập VPS `30/12/2026`: `12`–`17` giây ⇒ ≈ `10` phút `17` giây; xem [biên bản](restore-drill-record.md) §7).
- Khóa `BACKUP_ROOT/.lock` chặn hai phiên chạy chồng; khóa của phiên đã chết được tự gỡ.
- Xoay vòng: xóa bộ trong `sets/` cũ hơn `KEEP_DAYS` (mặc định `7`) nhưng luôn giữ ít nhất `MIN_KEEP_SETS` (mặc định `3`) bộ mới nhất. Kho `evidence/` không bị xóa.
- Dung lượng: số bộ giữ lại ≈ `KEEP_DAYS × 96`; mỗi bộ ≈ kích thước `db.dump` (dev hiện ≈ `0,8 MB`) + manifest. Theo dõi `df` trên ổ chứa `BACKUP_ROOT`.

## 4. Biến cấu hình

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `COMPOSE_FILE` | `compose.yaml` của repo | File compose gốc chứa service PostgreSQL. |
| `COMPOSE_EXTRA_FILES` | (trống) | Các file compose overlay bổ sung, phân tách bằng dấu `:` (vd. VPS: `deploy/vps/compose.vps-traefik.yaml`). |
| `COMPOSE_PROJECT_NAME` | (trống) | Ghi đè tên project Compose (`-p`) khi cần tách biệt môi trường. |
| `COMPOSE_ENV_FILE` | (trống) | `--env-file` cho compose (staging: `deploy/staging/.env.staging` hoặc `/opt/qnu-events/.env.staging`). |
| `PG_SERVICE` | `postgres` | Tên service PostgreSQL. |
| `EVIDENCE_DIR` / `EVIDENCE_VOLUME` | — (bắt buộc một trong hai khi backup) | Dev: thư mục `APP_STORAGE_EVIDENCE_DIR` (vd. `./data/evidence`). Staging: volume `qnu-events-staging_evidence_staging_data`. |
| `EVIDENCE_ARCHIVE_DIR` / `EVIDENCE_ARCHIVE_VOLUME` | (tùy chọn, loại trừ lẫn nhau) | Nguồn kho ảnh lưu trữ (`APP_RETENTION_ARCHIVE_DIR`). Staging: volume `qnu-events-staging_evidence_archive_staging_data`. |
| `BACKUP_ROOT` | `~/qnu-events-backups` | Nơi chứa backup — **đặt ngoài repo** (`data/` không nằm trong `.gitignore`). |
| `KEEP_DAYS`, `MIN_KEEP_SETS` | `7`, `3` | Xoay vòng (chỉ xóa `sets/`, không đụng `evidence/` hay `evidence-archive/`). |
| `HELPER_IMAGE` | `postgres:17-alpine` | Container phụ (`--network none`) để đọc/ghi volume, tính sha256. |
| `BACKUP_OFFHOST_HOOK` | (trống = bỏ qua) | Đường dẫn script thực thi được gọi sau khi ghi `BACKUP_OK`, nhận 2 tham số: `<set_dir> <backup_root>`. |
| `BACKUP_OFFHOST_STRICT` | `0` | `0`: hook lỗi chỉ ghi cảnh báo ra stderr và trả mã `0`. `1`: hook lỗi trả mã thoát khác `0` (vẫn giữ nguyên bộ backup cục bộ hợp lệ). |

## 5. Khôi phục

```bash
# Liệt kê bộ backup hợp lệ
ls "$BACKUP_ROOT"/sets/*/BACKUP_OK

# (a) Mặc định an toàn — khôi phục vào DB mới + thư mục ảnh mới để kiểm tra/diễn tập
scripts/ops/restore.sh latest
scripts/ops/restore.sh 20261214T092026Z --target-db qnu_events_drill --evidence-dir /tmp/drill-evidence

# (b) Sự cố thật trên staging (2-store) — thay DB đang chạy
docker compose --env-file /opt/qnu-events/.env.staging -f deploy/staging/compose.staging.yaml -f deploy/vps/compose.vps-traefik.yaml stop backend
COMPOSE_FILE=deploy/staging/compose.staging.yaml COMPOSE_EXTRA_FILES=deploy/vps/compose.vps-traefik.yaml \
  COMPOSE_ENV_FILE=/opt/qnu-events/.env.staging BACKUP_ROOT=/var/backups/qnu-events \
  scripts/ops/restore.sh latest --replace-live --yes-i-understand \
  --evidence-volume qnu-events-staging_evidence_staging_data \
  --evidence-archive-volume qnu-events-staging_evidence_archive_staging_data
docker compose --env-file /opt/qnu-events/.env.staging -f deploy/staging/compose.staging.yaml -f deploy/vps/compose.vps-traefik.yaml start backend
```

Lưu ý tương thích ngược:
- Bộ backup **1-store cũ** (không có `evidence-archive.manifest`) vẫn được kiểm chứng và khôi phục bình thường (`rc=0`), tự động bỏ qua phần kho lưu trữ.
- Bộ backup **2-store với 0 ảnh archive** (`evidence-archive.manifest` rỗng, có mặt trong `SHA256SUMS`) bỏ qua `sha256sum -c` cho manifest rỗng và khôi phục bình thường (`rc=0`).
- Tham số `--evidence-archive-dir` và `--evidence-archive-volume` loại trừ lẫn nhau và bị bỏ qua khi dùng `--skip-evidence`. Mặc định khi bộ backup có `evidence-archive.manifest` sẽ khôi phục vào `$BACKUP_ROOT/restores/<UTC>/evidence-archive`.

Trình tự `restore.sh`:

1. Chọn bộ (`latest` = bộ mới nhất có `BACKUP_OK`), kiểm `SHA256SUMS` và checksum ảnh trong kho bản sao online (và `evidence-archive/` nếu có `evidence-archive.manifest` khác rỗng) **trước** khi tạo bất kỳ DB nào.
2. `createdb` + `pg_restore --exit-on-error` vào DB mới; lỗi thì xóa DB tạm (kể cả khi lỗi xảy ra ở bước kiểm bảng/Flyway/ảnh nhờ `trap EXIT`).
3. Kiểm DB khôi phục: đủ bảng bắt buộc, Flyway version trùng lúc backup, in số dòng từng bảng.
4. Chép ảnh trong manifest online (và archive nếu bộ có `evidence-archive.manifest`) vào đích (thư mục hoặc volume), file đã có phải trùng checksum; chủ sở hữu theo chủ thư mục đích (vd. `appuser` của backend). Đếm minh chứng trong DB khôi phục không có file ở từng kho.
5. Chỉ với `--replace-live`: chặn nếu service `backend` đang chạy; ngắt kết nối, đổi tên DB đang chạy thành `<db>_pre_restore_<UTC>` (giữ lại để quay lui) rồi đổi DB khôi phục thành tên chính. **Không có bước xóa DB cũ** — xóa thủ công sau khi xác nhận.
6. In `elapsed_seconds` để ghi nhận RTO.

Quay lui sau `--replace-live`: dừng backend, đổi tên ngược hai DB bằng `ALTER DATABASE … RENAME TO …` (kết nối DB `postgres`).

## 6. Bảo mật & Hợp đồng `BACKUP_OFFHOST_HOOK`

- Backup chứa **dữ liệu cá nhân** (MSSV, họ tên, ảnh minh chứng): `umask 077`, `BACKUP_ROOT` quyền `700`, chạy bằng user vận hành (hoặc `root` trên VPS khi `.env.staging` quyền `0600` thuộc `root`), không đặt trong repo hoặc thư mục web.
- Script không đọc `.env.staging` để lấy mật khẩu; lệnh PostgreSQL dùng biến môi trường trong container.
- **Hợp đồng sao lưu ngoài máy chủ (`BACKUP_OFFHOST_HOOK`):**
  - Kho lưu trữ off-host (S3/R2/VPS phụ) và mã hóa khi lưu trữ là bắt buộc cho môi trường thật (`A-BKP-05`), được tích hợp qua hook để không gắn chặt vào một nhà cung cấp hay lưu bí mật trong repo.
  - `backup.sh` chỉ gọi hook **sau khi** đã kiểm chứng và ghi `BACKUP_OK` thành công, với đúng 2 tham số: `"$set_dir" "$backup_root"`.
  - Mặc định `BACKUP_OFFHOST_HOOK` rỗng = bỏ qua (no-op).
  - Nếu hook thất bại (mã thoát `≠ 0`): **không bao giờ xóa** bộ backup cục bộ đã hợp lệ (`BACKUP_OK`).
    - `BACKUP_OFFHOST_STRICT=0` (mặc định): ghi cảnh báo rõ ràng ra stderr và trả mã `0`.
    - `BACKUP_OFFHOST_STRICT=1`: ghi lỗi ra stderr và trả mã thoát của hook để cron/giám sát phát cảnh báo.
  - Ví dụ mẫu hook ngoài repo (chỉnh remote/key bằng cấu hình cục bộ, **không commit bí mật**):
    ```bash
    #!/usr/bin/env bash
    # /usr/local/bin/qnu-offhost.sh — chmod 700
    set -euo pipefail
    SET_DIR="$1"
    BACKUP_ROOT="$2"
    # Cách 1: rclone (credentials đọc từ ~/.config/rclone/rclone.conf quyền 600)
    rclone copy "$SET_DIR" "offhost:qnu-events/sets/$(basename "$SET_DIR")"
    rclone copy "$BACKUP_ROOT/evidence" "offhost:qnu-events/evidence"
    [ -d "$BACKUP_ROOT/evidence-archive" ] && rclone copy "$BACKUP_ROOT/evidence-archive" "offhost:qnu-events/evidence-archive"
    # Cách 2: rsync qua SSH key riêng (chmod 600)
    # rsync -a --chmod=F600,D700 "$SET_DIR" backup-user@offhost.example:/backups/qnu-events/sets/
    # rsync -a "$BACKUP_ROOT/evidence" backup-user@offhost.example:/backups/qnu-events/
    # [ -d "$BACKUP_ROOT/evidence-archive" ] && rsync -a "$BACKUP_ROOT/evidence-archive" backup-user@offhost.example:/backups/qnu-events/
    ```

## 7. Bằng chứng chạy thật (`14/12/2026`, Docker Desktop + Git Bash trên Windows, PostgreSQL `17-alpine`)

| Ca | Kết quả |
|---|---|
| Backup DB dev (Flyway `2`) + 3 ảnh thử | `BACKUP_OK`, `db.dump` `837.916` byte, `3` giây |
| Khôi phục vào DB mới, so số dòng với DB gốc | Khớp `25/25` bảng, tổng `13.083` dòng; `3/3` ảnh; `4` giây |
| Backup lần 2 sau khi thêm 1 ảnh | `4` ảnh trong manifest, chỉ chép mới `1` |
| Sửa 1 byte một ảnh trong kho bản sao | `restore.sh` dừng ở bước checksum, không tạo DB; `backup.sh` kế tiếp thất bại, không tạo bộ mới |
| Sửa 1 byte `db.dump` | `restore.sh` dừng: `SHA256SUMS` không khớp |
| `--replace-live` thiếu `--yes-i-understand` | Bị từ chối |
| Nguồn ảnh là volume Docker (chủ `70:70`, quyền `600`) + 2 dòng minh chứng trong DB (1 thiếu file) | Backup cảnh báo `evidence_referenced_but_missing=1`; `--replace-live` vào volume mới: DB cũ đổi tên `…_pre_restore_…`, DB mới có `2` dòng minh chứng, `4` ảnh khôi phục giữ chủ `70:70`; `6` giây |
| `--replace-live` khi service `backend` đang chạy | Bị từ chối trước khi tạo DB (danh sách DB không đổi) |
| Khóa chạy chồng / khóa cũ / xoay vòng `KEEP_DAYS=0 MIN_KEEP_SETS=2` | Từ chối khi phiên khác đang chạy; tự gỡ khóa của tiến trình đã chết; xóa bộ cũ nhất, giữ 2, kho ảnh nguyên `4` file |

Các ca thử `--replace-live`, nguồn volume và chặn khi `backend` chạy đều chạy trên compose project tạm riêng (đã gỡ), không đụng DB dev. **Chưa** chạy trên staging thật (chờ VPS) — diễn tập đo RPO/RTO thuộc `QE-206`.
