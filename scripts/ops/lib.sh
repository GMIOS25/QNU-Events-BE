#!/usr/bin/env bash
# Thư viện dùng chung cho backup.sh / restore.sh / verify-backup.sh (QE-48 / QE-205).
# Không chứa bí mật: lệnh PostgreSQL chạy bên trong container qua `docker compose exec`
# và dùng biến môi trường POSTGRES_USER / POSTGRES_DB sẵn có của container.

set -euo pipefail

OPS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$OPS_DIR/../.." && pwd)"

# ---------------------------------------------------------------- cấu hình (ghi đè bằng biến môi trường)
COMPOSE_FILE="${COMPOSE_FILE:-$REPO_ROOT/compose.yaml}"
COMPOSE_EXTRA_FILES="${COMPOSE_EXTRA_FILES:-}"
COMPOSE_PROJECT_NAME="${COMPOSE_PROJECT_NAME:-}"
COMPOSE_ENV_FILE="${COMPOSE_ENV_FILE:-}"
PG_SERVICE="${PG_SERVICE:-postgres}"
# Nguồn ảnh minh chứng online: thư mục trên máy (dev) HOẶC tên volume Docker (staging). Đặt đúng một trong hai.
EVIDENCE_DIR="${EVIDENCE_DIR:-}"
EVIDENCE_VOLUME="${EVIDENCE_VOLUME:-}"
# Nguồn ảnh minh chứng lưu trữ (archive, QE-47): tùy chọn, nhưng chỉ đặt đúng một trong hai.
EVIDENCE_ARCHIVE_DIR="${EVIDENCE_ARCHIVE_DIR:-}"
EVIDENCE_ARCHIVE_VOLUME="${EVIDENCE_ARCHIVE_VOLUME:-}"
# Mặc định đặt ngoài repo để không lỡ commit dữ liệu cá nhân.
BACKUP_ROOT="${BACKUP_ROOT:-$HOME/qnu-events-backups}"
KEEP_DAYS="${KEEP_DAYS:-7}"
MIN_KEEP_SETS="${MIN_KEEP_SETS:-3}"
HELPER_IMAGE="${HELPER_IMAGE:-postgres:17-alpine}"
# Hook sao lưu ngoài máy chủ chạy sau khi ghi BACKUP_OK (<set_dir> <backup_root>); rỗng = bỏ qua.
BACKUP_OFFHOST_HOOK="${BACKUP_OFFHOST_HOOK:-}"
BACKUP_OFFHOST_STRICT="${BACKUP_OFFHOST_STRICT:-0}"
# Bảng nghiệp vụ bắt buộc phải có trong bản dump (kiểm chứng đọc lại).
REQUIRED_TABLES="${REQUIRED_TABLES:-app_user events registrations attendances attendance_evidences appeals audit_logs flyway_schema_history}"

export MSYS_NO_PATHCONV=1   # Git Bash trên Windows: không tự đổi đường dẫn /src, /mirror trong lệnh docker

log()  { printf '[%s] %s\n' "$(date -u +%H:%M:%S)" "$*" >&2; }
die()  { log "ERROR: $*"; exit 1; }
now_epoch() { date -u +%s; }
utc_stamp() { date -u +%Y%m%dT%H%M%SZ; }

require_cmd() { command -v "$1" >/dev/null 2>&1 || die "Thiếu lệnh '$1' trên máy chạy script."; }

compose() {
  local args=() extra
  local -a extras=()
  [ -n "$COMPOSE_PROJECT_NAME" ] && args+=(-p "$COMPOSE_PROJECT_NAME")
  args+=(-f "$(docker_host_path "$COMPOSE_FILE")")
  if [ -n "$COMPOSE_EXTRA_FILES" ]; then
    IFS=':' read -r -a extras <<< "$COMPOSE_EXTRA_FILES"
    for extra in "${extras[@]}"; do
      [ -n "$extra" ] && args+=(-f "$(docker_host_path "$extra")")
    done
  fi
  [ -n "$COMPOSE_ENV_FILE" ] && args+=(--env-file "$(docker_host_path "$COMPOSE_ENV_FILE")")
  docker compose "${args[@]}" "$@"
}

# Chạy lệnh sh trong container PostgreSQL (stdin được chuyển tiếp).
pg_exec() { compose exec -T "$PG_SERVICE" sh -c "$1"; }

# psql trả về giá trị thô (không header) trên DB chỉ định; DB mặc định là POSTGRES_DB của container.
pg_query() {
  local sql="$1" db="${2:-}"
  local target='"$POSTGRES_DB"'
  [ -n "$db" ] && target="'$db'"
  printf '%s\n' "$sql" | pg_exec "psql -X -q -At -v ON_ERROR_STOP=1 -U \"\$POSTGRES_USER\" -d $target"
}

# Đường dẫn trên máy -> dạng Docker Desktop hiểu được (Git Bash: C:/...).
docker_host_path() {
  if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi
}

# Tham số -v cho một kho ảnh (online hoặc archive).
_storage_mount() {
  local label="$1" dir_var="$2" dir_val="$3" vol_var="$4" vol_val="$5" mode="$6" target="$7"
  if [ -n "$vol_val" ] && [ -n "$dir_val" ]; then
    die "Chỉ đặt một trong $dir_var hoặc $vol_var."
  elif [ -n "$vol_val" ]; then
    docker volume inspect "$vol_val" >/dev/null 2>&1 || die "Không thấy volume '$vol_val' ($label)."
    printf '%s' "$vol_val:$target:$mode"
  elif [ -n "$dir_val" ]; then
    [ -d "$dir_val" ] || die "Không thấy thư mục $label '$dir_val'."
    printf '%s' "$(docker_host_path "$(cd "$dir_val" && pwd)"):$target:$mode"
  else
    die "Cần đặt $dir_var (dev) hoặc $vol_var (staging)."
  fi
}

# Tham số -v cho nguồn ảnh minh chứng online.
evidence_mount() {
  _storage_mount "ảnh" EVIDENCE_DIR "$EVIDENCE_DIR" EVIDENCE_VOLUME "$EVIDENCE_VOLUME" "$1" "$2"
}

# Tham số -v cho nguồn ảnh minh chứng lưu trữ (archive).
evidence_archive_mount() {
  _storage_mount "ảnh lưu trữ" EVIDENCE_ARCHIVE_DIR "$EVIDENCE_ARCHIVE_DIR" EVIDENCE_ARCHIVE_VOLUME "$EVIDENCE_ARCHIVE_VOLUME" "$1" "$2"
}

archive_source_configured() {
  [ -n "$EVIDENCE_ARCHIVE_DIR" ] || [ -n "$EVIDENCE_ARCHIVE_VOLUME" ]
}

# Chạy script sh trong container phụ (busybox: tar, sha256sum, cp) với các mount cho trước.
helper() {
  local script="$1"; shift
  docker run --rm --network none --entrypoint sh "$@" "$HELPER_IMAGE" -c "$script"
}

# Đếm chính xác số dòng mọi bảng trong schema public: "bảng|số dòng", sắp theo tên bảng.
COUNT_ROWS_SQL="SELECT table_name || '|' || (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM public.%I', table_name), false, true, '')))[1]::text
FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE' ORDER BY table_name;"

FLYWAY_VERSION_SQL="SELECT COALESCE(max(version), '') FROM flyway_schema_history WHERE success;"

# Khóa storage_key của minh chứng còn bản online (deleted_at IS NULL).
LIVE_EVIDENCE_KEYS_SQL="SELECT storage_key FROM attendance_evidences WHERE deleted_at IS NULL ORDER BY storage_key;"

# Khóa storage_key của minh chứng đã chuyển sang kho lưu trữ (archived_at IS NOT NULL).
ARCHIVED_EVIDENCE_KEYS_SQL="SELECT storage_key FROM attendance_evidences WHERE archived_at IS NOT NULL ORDER BY storage_key;"

# Khôi phục bản dump (stdin) vào DB mới tên $1 trong cùng container.
restore_dump_into() {
  local db="$1"
  pg_exec "set -e
    createdb -U \"\$POSTGRES_USER\" '$db'
    pg_restore -U \"\$POSTGRES_USER\" -d '$db' --no-owner --no-acl --exit-on-error"
}

drop_db_if_exists() {
  pg_exec "dropdb -U \"\$POSTGRES_USER\" --if-exists --force '$1'" >/dev/null
}

db_exists() {
  [ "$(pg_query "SELECT 1 FROM pg_database WHERE datname = '$1';" postgres)" = "1" ]
}

# Kiểm chứng một DB đã khôi phục: đủ bảng bắt buộc, có phiên bản Flyway; in bảng đếm ra stdout.
check_restored_db() {
  local db="$1" table
  local tables
  tables="$(pg_query "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public';" "$db")"
  for table in $REQUIRED_TABLES; do
    grep -qx "$table" <<< "$tables" || die "DB '$db' thiếu bảng bắt buộc '$table'."
  done
  [ -n "$(pg_query "$FLYWAY_VERSION_SQL" "$db")" ] || die "DB '$db' không có migration Flyway thành công."
  pg_query "$COUNT_ROWS_SQL" "$db"
}

# Số mục của danh sách $1 không có trong danh sách $2 (mỗi dòng một mục).
# Dùng sort + comm (đọc hết đầu vào) thay vì `printf | grep -q`: với `pipefail`, grep -q thoát sớm làm printf
# nhận SIGPIPE và cả pipeline bị coi là thất bại khi danh sách lớn hơn bộ đệm pipe (lỗi phát hiện ở QE-206).
count_missing() {
  comm -23 <(printf '%s\n' "$1" | tr -d '\r' | sed '/^$/d' | sort -u) \
           <(printf '%s\n' "$2" | tr -d '\r' | sed '/^$/d' | sort -u) | wc -l | tr -d ' '
}

resolve_set_dir() {
  local name="$1"
  if [ "$name" = "latest" ]; then
    name="$(find "$BACKUP_ROOT/sets" -mindepth 1 -maxdepth 1 -type d ! -name '.*' -exec test -f '{}/BACKUP_OK' ';' -print 2>/dev/null \
      | xargs -r -n1 basename | sort | tail -n 1)"
    [ -n "$name" ] || die "Không có bộ backup hợp lệ (BACKUP_OK) trong $BACKUP_ROOT/sets."
  fi
  local dir="$BACKUP_ROOT/sets/$name"
  [ -d "$dir" ] || die "Không thấy bộ backup '$dir'."
  [ -f "$dir/BACKUP_OK" ] || die "Bộ backup '$name' chưa hoàn tất hoặc kiểm chứng thất bại (thiếu BACKUP_OK)."
  printf '%s' "$dir"
}

# Kiểm tra checksum của bộ backup và của các file ảnh trong kho bản sao theo manifest.
# Tương thích ngược: bộ 1-store cũ (không có evidence-archive.manifest) và manifest rỗng đều qua sạch.
verify_set_files() {
  local set_dir="$1"
  local -a mounts=(
    -v "$(docker_host_path "$set_dir"):/set:ro"
    -v "$(docker_host_path "$BACKUP_ROOT/evidence"):/mirror:ro"
  )
  if [ -s "$set_dir/evidence-archive.manifest" ]; then
    [ -d "$BACKUP_ROOT/evidence-archive" ] || die "Thiếu kho bản sao ảnh lưu trữ '$BACKUP_ROOT/evidence-archive'."
    mounts+=(-v "$(docker_host_path "$BACKUP_ROOT/evidence-archive"):/archive_mirror:ro")
  fi
  helper 'set -e
    cd /set && sha256sum -c -s SHA256SUMS || { echo "SHA256SUMS của bộ backup không khớp" >&2; exit 1; }
    if [ -s /set/evidence.manifest ]; then
      cd /mirror && sha256sum -c -s /set/evidence.manifest || { echo "Ảnh trong kho bản sao không khớp manifest" >&2; exit 1; }
    fi
    if [ -s /set/evidence-archive.manifest ]; then
      cd /archive_mirror && sha256sum -c -s /set/evidence-archive.manifest || { echo "Ảnh trong kho bản sao lưu trữ không khớp manifest" >&2; exit 1; }
    fi' "${mounts[@]}"
}

info_get() {
  local line
  line="$(grep -m1 "^$2=" "$1/backup.info" || true)"
  printf '%s' "${line#*=}"
}
