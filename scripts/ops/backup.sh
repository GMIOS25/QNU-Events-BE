#!/usr/bin/env bash
# QE-48 / QE-205 — Sao lưu PostgreSQL + ảnh minh chứng, có kiểm chứng đọc lại.
#
# Kết quả trong $BACKUP_ROOT (mặc định ~/qnu-events-backups, quyền 700):
#   sets/<UTC-timestamp>/db.dump                    pg_dump định dạng custom (-Fc)
#   sets/<UTC-timestamp>/evidence.manifest          sha256 + storage_key của mọi ảnh online tại thời điểm backup
#   sets/<UTC-timestamp>/evidence-archive.manifest  (khi cấu hình kho archive) sha256 + storage_key của mọi ảnh archive
#   sets/<UTC-timestamp>/SHA256SUMS                 checksum db.dump + các manifest
#   sets/<UTC-timestamp>/backup.info                thông tin tóm tắt (không chứa bí mật)
#   sets/<UTC-timestamp>/BACKUP_OK                  chỉ được ghi khi mọi bước kiểm chứng đạt
#   evidence/<storage_key>                          kho bản sao ảnh online chỉ-thêm (append-only), không bao giờ bị prune
#   evidence-archive/<storage_key>                  kho bản sao ảnh archive chỉ-thêm (append-only), không bao giờ bị prune
#
# Ví dụ:
#   EVIDENCE_DIR=./data/evidence scripts/ops/backup.sh                                     # dev (1-store)
#   EVIDENCE_DIR=./data/evidence EVIDENCE_ARCHIVE_DIR=./data/evidence-archive \
#     scripts/ops/backup.sh                                                                # dev (2-store)
#   COMPOSE_FILE=deploy/staging/compose.staging.yaml \
#     COMPOSE_EXTRA_FILES=deploy/vps/compose.vps-traefik.yaml \
#     COMPOSE_ENV_FILE=deploy/staging/.env.staging \
#     EVIDENCE_VOLUME=qnu-events-staging_evidence_staging_data \
#     EVIDENCE_ARCHIVE_VOLUME=qnu-events-staging_evidence_archive_staging_data \
#     scripts/ops/backup.sh                                                                # staging (2-store)
#
# Sau khi ghi BACKUP_OK, nếu BACKUP_OFFHOST_HOOK khác rỗng sẽ gọi: "$BACKUP_OFFHOST_HOOK" "$set_dir" "$BACKUP_ROOT".
# Mã thoát khác 0 nghĩa là backup KHÔNG hợp lệ (không có BACKUP_OK) hoặc BACKUP_OFFHOST_STRICT=1 và hook thất bại.

source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

require_cmd docker
umask 077
START="$(now_epoch)"
STAMP="$(utc_stamp)"

mkdir -p "$BACKUP_ROOT/sets" "$BACKUP_ROOT/evidence"
chmod 700 "$BACKUP_ROOT" 2>/dev/null || true

# ---------------------------------------------------------------- khóa chống chạy chồng (cron 10 phút)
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
LOCAL_BACKUP_OK=0
cleanup() {
  local rc=$?
  [ -d "$WORK" ] && rm -rf "$WORK"
  rm -rf "$LOCK_DIR"
  if [ "$rc" -ne 0 ]; then
    if [ "$LOCAL_BACKUP_OK" -eq 1 ]; then
      log "Backup cục bộ hợp lệ (BACKUP_OK), nhưng off-host hook thất bại (mã $rc)."
    else
      log "Backup THẤT BẠI (mã $rc) — không tạo bộ backup hợp lệ."
    fi
  fi
  exit "$rc"
}
trap cleanup EXIT

# Kiểm tra nguồn ảnh sớm trước khi dump CSDL.
SRC_ONLINE_MOUNT="$(evidence_mount ro /src)"
HAS_ARCHIVE=0
SRC_ARCHIVE_MOUNT=""
if archive_source_configured; then
  SRC_ARCHIVE_MOUNT="$(evidence_archive_mount ro /src)"
  HAS_ARCHIVE=1
  mkdir -p "$BACKUP_ROOT/evidence-archive"
fi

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
HOST_OWNER=""
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) ;; *) HOST_OWNER="$(id -u):$(id -g)" ;; esac

mirror_store() {
  local src_mount="$1" mirror_dir="$2" manifest_name="$3" copied_file="$4"
  helper 'set -e
    cd /src
    : > "/set/$MANIFEST_NAME"
    copied=0
    for f in $(find . -maxdepth 1 -type f ! -name ".*" | sed "s|^\./||" | sort); do
      case "$f" in *[!A-Za-z0-9._-]*) echo "Tên file lạ, bỏ qua: (độ dài ${#f})" >&2; continue ;; esac
      if [ ! -f "/mirror/$f" ]; then
        cp "$f" "/mirror/.part-$f"
        mv "/mirror/.part-$f" "/mirror/$f"
        [ -n "$HOST_OWNER" ] && chown "$HOST_OWNER" "/mirror/$f"
        copied=$((copied + 1))
      fi
      sha256sum "$f" >> "/set/$MANIFEST_NAME"
    done
    [ -n "$HOST_OWNER" ] && chown "$HOST_OWNER" "/set/$MANIFEST_NAME"
    echo "$copied" > "/set/$COPIED_FILE"' \
    -e HOST_OWNER="$HOST_OWNER" \
    -e MANIFEST_NAME="$manifest_name" \
    -e COPIED_FILE="$copied_file" \
    -v "$src_mount" \
    -v "$(docker_host_path "$mirror_dir"):/mirror" \
    -v "$(docker_host_path "$WORK"):/set"
}

count_missing_in_store() {
  local sql="$1" manifest="$2" mirror_dir="$3"
  local referenced present
  referenced="$(pg_query "$sql")"
  present="$( { sed 's/^[^ ]*  //' "$manifest"; ls -1 "$mirror_dir" 2>/dev/null; } || true )"
  count_missing "$referenced" "$present"
}

log "Sao chép ảnh minh chứng mới vào kho bản sao…"
mirror_store "$SRC_ONLINE_MOUNT" "$BACKUP_ROOT/evidence" "evidence.manifest" ".copied"
EVIDENCE_COUNT="$(wc -l < "$WORK/evidence.manifest" | tr -d ' ')"
COPIED="$(cat "$WORK/.copied")"; rm -f "$WORK/.copied"

SUM_FILES=(db.dump evidence.manifest)
ARCHIVE_COUNT=0
ARCHIVE_COPIED=0
if [ "$HAS_ARCHIVE" -eq 1 ]; then
  log "Sao chép ảnh minh chứng lưu trữ (archive) mới vào kho bản sao…"
  mirror_store "$SRC_ARCHIVE_MOUNT" "$BACKUP_ROOT/evidence-archive" "evidence-archive.manifest" ".copied_archive"
  ARCHIVE_COUNT="$(wc -l < "$WORK/evidence-archive.manifest" | tr -d ' ')"
  ARCHIVE_COPIED="$(cat "$WORK/.copied_archive")"; rm -f "$WORK/.copied_archive"
  SUM_FILES+=(evidence-archive.manifest)
fi

# ---------------------------------------------------------------- 3. kiểm chứng đọc lại
log "Kiểm chứng bản dump (pg_restore --list)…"
TOC="$(pg_exec 'pg_restore --list' < "$WORK/db.dump")" || die "pg_restore không đọc được db.dump."
for table in $REQUIRED_TABLES; do
  printf '%s\n' "$TOC" | grep -Eq "TABLE DATA public $table " || die "Bản dump thiếu dữ liệu bảng '$table'."
done

log "Kiểm chứng ảnh trong kho bản sao theo manifest…"
( cd "$WORK" && sha256sum "${SUM_FILES[@]}" > SHA256SUMS )
verify_set_files "$WORK"

# Khóa ảnh mà CSDL đang tham chiếu nhưng không có trong bộ backup (thiếu file từ trước).
MISSING="$(count_missing_in_store "$LIVE_EVIDENCE_KEYS_SQL" "$WORK/evidence.manifest" "$BACKUP_ROOT/evidence")"
[ "$MISSING" -gt 0 ] && log "CẢNH BÁO: $MISSING ảnh được CSDL tham chiếu nhưng không có file (đã thiếu từ trước khi backup)."

ARCHIVE_MISSING=0
if [ "$HAS_ARCHIVE" -eq 1 ]; then
  ARCHIVE_MISSING="$(count_missing_in_store "$ARCHIVED_EVIDENCE_KEYS_SQL" "$WORK/evidence-archive.manifest" "$BACKUP_ROOT/evidence-archive")"
  [ "$ARCHIVE_MISSING" -gt 0 ] && log "CẢNH BÁO: $ARCHIVE_MISSING ảnh lưu trữ (archive) được CSDL tham chiếu nhưng không có file."
fi

FLYWAY_VERSION="$(pg_query "$FLYWAY_VERSION_SQL")"
{
  echo "created_at_utc=$STAMP"
  echo "compose_file=$(basename "$COMPOSE_FILE")"
  echo "flyway_version=$FLYWAY_VERSION"
  echo "db_dump_bytes=$(wc -c < "$WORK/db.dump" | tr -d ' ')"
  echo "evidence_files=$EVIDENCE_COUNT"
  echo "evidence_newly_copied=$COPIED"
  echo "evidence_referenced_but_missing=$MISSING"
  if [ "$HAS_ARCHIVE" -eq 1 ]; then
    echo "evidence_archive_files=$ARCHIVE_COUNT"
    echo "evidence_archive_newly_copied=$ARCHIVE_COPIED"
    echo "evidence_archive_referenced_but_missing=$ARCHIVE_MISSING"
  fi
  echo "duration_seconds=$(( $(now_epoch) - START ))"
} > "$WORK/backup.info"

date -u +%Y-%m-%dT%H:%M:%SZ > "$WORK/BACKUP_OK"
FINAL_SET="$BACKUP_ROOT/sets/$STAMP"
mv "$WORK" "$FINAL_SET"
LOCAL_BACKUP_OK=1
if [ "$HAS_ARCHIVE" -eq 1 ]; then
  log "Backup OK: $FINAL_SET (Flyway $FLYWAY_VERSION, online $EVIDENCE_COUNT/mới $COPIED, archive $ARCHIVE_COUNT/mới $ARCHIVE_COPIED)."
else
  log "Backup OK: $FINAL_SET (Flyway $FLYWAY_VERSION, $EVIDENCE_COUNT ảnh, mới $COPIED)."
fi

# ---------------------------------------------------------------- 3b. hook sao lưu ngoài máy chủ (tùy chọn)
HOOK_RC=0
if [ -n "$BACKUP_OFFHOST_HOOK" ]; then
  log "Chạy off-host hook: $BACKUP_OFFHOST_HOOK"
  if "$BACKUP_OFFHOST_HOOK" "$FINAL_SET" "$BACKUP_ROOT"; then
    log "Off-host hook thành công."
  else
    hook_status=$?
    if [ "$BACKUP_OFFHOST_STRICT" = "1" ]; then
      log "ERROR: Off-host hook thất bại (mã $hook_status, BACKUP_OFFHOST_STRICT=1); giữ nguyên bộ backup cục bộ hợp lệ."
      HOOK_RC="$hook_status"
    else
      log "CẢNH BÁO: Off-host hook thất bại (mã $hook_status, BACKUP_OFFHOST_STRICT=${BACKUP_OFFHOST_STRICT}); giữ nguyên bộ backup cục bộ hợp lệ."
    fi
  fi
fi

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

exit "$HOOK_RC"
