#!/usr/bin/env bash
# QE-48 / QE-205 — Sao lưu PostgreSQL + ảnh minh chứng, có kiểm chứng đọc lại.
#
# Kết quả trong $BACKUP_ROOT (mặc định ~/qnu-events-backups, quyền 700):
#   sets/<UTC-timestamp>/db.dump           pg_dump định dạng custom (-Fc)
#   sets/<UTC-timestamp>/evidence.manifest sha256 + storage_key của mọi ảnh online tại thời điểm backup
#   sets/<UTC-timestamp>/SHA256SUMS        checksum db.dump + evidence.manifest
#   sets/<UTC-timestamp>/backup.info       thông tin tóm tắt (không chứa bí mật)
#   sets/<UTC-timestamp>/BACKUP_OK         chỉ được ghi khi mọi bước kiểm chứng đạt
#   evidence/<storage_key>                 kho bản sao ảnh chỉ-thêm (append-only), không bao giờ bị prune
#
# Ví dụ:
#   EVIDENCE_DIR=./data/evidence scripts/ops/backup.sh                                     # dev
#   COMPOSE_FILE=deploy/staging/compose.staging.yaml COMPOSE_ENV_FILE=deploy/staging/.env.staging \
#     EVIDENCE_VOLUME=qnu-events-staging_evidence_staging_data scripts/ops/backup.sh       # staging
#
# Mã thoát khác 0 nghĩa là backup KHÔNG hợp lệ (không có BACKUP_OK) — cron cần cảnh báo.

source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

require_cmd docker
umask 077
START="$(now_epoch)"
STAMP="$(utc_stamp)"

mkdir -p "$BACKUP_ROOT/sets" "$BACKUP_ROOT/evidence"
chmod 700 "$BACKUP_ROOT" 2>/dev/null || true

# ---------------------------------------------------------------- khóa chống chạy chồng (cron 15 phút)
LOCK_DIR="$BACKUP_ROOT/.lock"
if ! mkdir "$LOCK_DIR" 2>/dev/null; then
  old_pid="$(cat "$LOCK_DIR/pid" 2>/dev/null || true)"
  if [ -n "$old_pid" ] && kill -0 "$old_pid" 2>/dev/null; then
    die "Một phiên backup khác đang chạy (pid $old_pid)."
  fi
  log "Gỡ khóa cũ của phiên đã dừng (pid ${old_pid:-?})."
  rm -rf "$LOCK_DIR"
  mkdir "$LOCK_DIR"
fi
echo $$ > "$LOCK_DIR/pid"

WORK="$BACKUP_ROOT/sets/.tmp-$STAMP"
cleanup() {
  local rc=$?
  [ -d "$WORK" ] && rm -rf "$WORK"
  rm -rf "$LOCK_DIR"
  [ "$rc" -ne 0 ] && log "Backup THẤT BẠI (mã $rc) — không tạo bộ backup hợp lệ."
  exit "$rc"
}
trap cleanup EXIT

# Thư mục tạm của các phiên trước bị dừng giữa chừng.
find "$BACKUP_ROOT/sets" -mindepth 1 -maxdepth 1 -type d -name '.tmp-*' ! -name ".tmp-$STAMP" -exec rm -rf {} +
mkdir -p "$WORK"

# ---------------------------------------------------------------- 1. dump CSDL
compose ps --status running --services 2>/dev/null | grep -qx "$PG_SERVICE" \
  || die "Service '$PG_SERVICE' không chạy trong $COMPOSE_FILE."
log "Dump PostgreSQL (pg_dump -Fc)…"
pg_exec 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc --no-owner --no-acl' > "$WORK/db.dump"
[ -s "$WORK/db.dump" ] || die "db.dump rỗng."

# ---------------------------------------------------------------- 2. ảnh minh chứng -> kho bản sao chỉ-thêm
# Chạy SAU khi dump: ảnh tải lên trong khoảng giữa chỉ thành file thừa, không gây thiếu file cho bản dump.
log "Sao chép ảnh minh chứng mới vào kho bản sao…"
HOST_OWNER=""
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) ;; *) HOST_OWNER="$(id -u):$(id -g)" ;; esac
helper 'set -e
  cd /src
  : > /set/evidence.manifest
  copied=0
  for f in $(find . -maxdepth 1 -type f ! -name ".*" | sed "s|^\./||" | sort); do
    case "$f" in *[!A-Za-z0-9._-]*) echo "Tên file lạ, bỏ qua: (độ dài ${#f})" >&2; continue ;; esac
    if [ ! -f "/mirror/$f" ]; then
      cp "$f" "/mirror/.part-$f"
      mv "/mirror/.part-$f" "/mirror/$f"
      [ -n "$HOST_OWNER" ] && chown "$HOST_OWNER" "/mirror/$f"
      copied=$((copied + 1))
    fi
    sha256sum "$f" >> /set/evidence.manifest
  done
  [ -n "$HOST_OWNER" ] && chown "$HOST_OWNER" /set/evidence.manifest
  echo "$copied" > /set/.copied' \
  -e HOST_OWNER="$HOST_OWNER" \
  -v "$(evidence_mount ro /src)" \
  -v "$(docker_host_path "$BACKUP_ROOT/evidence"):/mirror" \
  -v "$(docker_host_path "$WORK"):/set"
EVIDENCE_COUNT="$(wc -l < "$WORK/evidence.manifest" | tr -d ' ')"
COPIED="$(cat "$WORK/.copied")"; rm -f "$WORK/.copied"

# ---------------------------------------------------------------- 3. kiểm chứng đọc lại
log "Kiểm chứng bản dump (pg_restore --list)…"
TOC="$(pg_exec 'pg_restore --list' < "$WORK/db.dump")" || die "pg_restore không đọc được db.dump."
for table in $REQUIRED_TABLES; do
  printf '%s\n' "$TOC" | grep -Eq "TABLE DATA public $table " || die "Bản dump thiếu dữ liệu bảng '$table'."
done

log "Kiểm chứng ảnh trong kho bản sao theo manifest…"
( cd "$WORK" && sha256sum db.dump evidence.manifest > SHA256SUMS )
verify_set_files "$WORK"

# Khóa ảnh mà CSDL đang tham chiếu nhưng không có trong bộ backup (thiếu file online từ trước).
MISSING=0
while IFS= read -r key; do
  [ -z "$key" ] && continue
  grep -q "  $key\$" "$WORK/evidence.manifest" || [ -f "$BACKUP_ROOT/evidence/$key" ] || MISSING=$((MISSING + 1))
done < <(pg_query "$LIVE_EVIDENCE_KEYS_SQL")
[ "$MISSING" -gt 0 ] && log "CẢNH BÁO: $MISSING ảnh được CSDL tham chiếu nhưng không có file (đã thiếu từ trước khi backup)."

FLYWAY_VERSION="$(pg_query "$FLYWAY_VERSION_SQL")"
{
  echo "created_at_utc=$STAMP"
  echo "compose_file=$(basename "$COMPOSE_FILE")"
  echo "flyway_version=$FLYWAY_VERSION"
  echo "db_dump_bytes=$(wc -c < "$WORK/db.dump" | tr -d ' ')"
  echo "evidence_files=$EVIDENCE_COUNT"
  echo "evidence_newly_copied=$COPIED"
  echo "evidence_referenced_but_missing=$MISSING"
  echo "duration_seconds=$(( $(now_epoch) - START ))"
} > "$WORK/backup.info"

date -u +%Y-%m-%dT%H:%M:%SZ > "$WORK/BACKUP_OK"
mv "$WORK" "$BACKUP_ROOT/sets/$STAMP"
log "Backup OK: $BACKUP_ROOT/sets/$STAMP (Flyway $FLYWAY_VERSION, $EVIDENCE_COUNT ảnh, mới $COPIED)."

# ---------------------------------------------------------------- 4. xoay vòng (không đụng kho ảnh)
CUTOFF="$(date -u -d "@$(( $(now_epoch) - KEEP_DAYS * 86400 ))" +%Y%m%dT%H%M%SZ)"
mapfile -t ALL_SETS < <(find "$BACKUP_ROOT/sets" -mindepth 1 -maxdepth 1 -type d ! -name '.*' | xargs -r -n1 basename | sort)
PRUNABLE=$(( ${#ALL_SETS[@]} - MIN_KEEP_SETS ))
for name in "${ALL_SETS[@]}"; do
  [ "$PRUNABLE" -le 0 ] && break
  if [[ "$name" < "$CUTOFF" ]]; then
    rm -rf "${BACKUP_ROOT:?}/sets/$name"
    PRUNABLE=$((PRUNABLE - 1))
    log "Đã xóa bộ backup cũ $name (> $KEEP_DAYS ngày)."
  fi
done
