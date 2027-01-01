#!/usr/bin/env bash
# QE-48 / QE-205 — Khôi phục một bộ backup do backup.sh tạo ra.
#
# Cách dùng:
#   scripts/ops/restore.sh <set|latest> [tùy chọn]
#
# Tùy chọn:
#   --target-db NAME         DB đích (mặc định qnu_events_restore_<UTC>; phải chưa tồn tại)
#   --replace-live           Thay DB đang chạy bằng bản khôi phục. DB cũ KHÔNG bị xóa mà đổi tên thành
#                            <db>_pre_restore_<UTC> để quay lui. Bắt buộc kèm --yes-i-understand và phải
#                            dừng backend trước (docker compose stop backend).
#   --evidence-dir DIR               Thư mục nhận ảnh khôi phục (mặc định $BACKUP_ROOT/restores/<UTC>/evidence)
#   --evidence-volume VOL            Hoặc volume Docker nhận ảnh (staging: volume evidence của backend)
#   --evidence-archive-dir DIR       Thư mục nhận ảnh archive (mặc định $BACKUP_ROOT/restores/<UTC>/evidence-archive khi bộ có manifest)
#   --evidence-archive-volume VOL    Hoặc volume Docker nhận ảnh archive (staging: volume evidence-archive của backend)
#   --skip-evidence                  Chỉ khôi phục CSDL (bỏ qua cả online lẫn archive)
#
# Mặc định an toàn: chỉ tạo DB mới + thư mục ảnh mới, không chạm dữ liệu đang chạy.
# Script in tổng thời gian chạy để đối chiếu RTO ≤ 4 giờ.

source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

require_cmd docker
umask 077
START="$(now_epoch)"
STAMP="$(utc_stamp)"

SET_NAME="${1:-}"
[ -n "$SET_NAME" ] && [ "${SET_NAME#-}" = "$SET_NAME" ] || die "Cần chỉ định bộ backup (tên thư mục trong sets/ hoặc 'latest')."
shift

TARGET_DB=""
REPLACE_LIVE=0
CONFIRMED=0
SKIP_EVIDENCE=0
TARGET_EVIDENCE_DIR=""
TARGET_EVIDENCE_VOLUME=""
TARGET_EVIDENCE_ARCHIVE_DIR=""
TARGET_EVIDENCE_ARCHIVE_VOLUME=""
while [ $# -gt 0 ]; do
  case "$1" in
    --target-db)               TARGET_DB="${2:?thiếu giá trị}"; shift 2 ;;
    --replace-live)            REPLACE_LIVE=1; shift ;;
    --yes-i-understand)        CONFIRMED=1; shift ;;
    --evidence-dir)            TARGET_EVIDENCE_DIR="${2:?thiếu giá trị}"; shift 2 ;;
    --evidence-volume)         TARGET_EVIDENCE_VOLUME="${2:?thiếu giá trị}"; shift 2 ;;
    --evidence-archive-dir)    TARGET_EVIDENCE_ARCHIVE_DIR="${2:?thiếu giá trị}"; shift 2 ;;
    --evidence-archive-volume) TARGET_EVIDENCE_ARCHIVE_VOLUME="${2:?thiếu giá trị}"; shift 2 ;;
    --skip-evidence)           SKIP_EVIDENCE=1; shift ;;
    *) die "Tùy chọn không hợp lệ: $1" ;;
  esac
done

[ "$REPLACE_LIVE" -eq 1 ] && [ "$CONFIRMED" -ne 1 ] && die "--replace-live cần kèm --yes-i-understand."
[ "$REPLACE_LIVE" -eq 1 ] && [ -n "$TARGET_DB" ] && die "--replace-live và --target-db không dùng chung."
[ -n "$TARGET_EVIDENCE_DIR" ] && [ -n "$TARGET_EVIDENCE_VOLUME" ] && die "Chỉ chọn một trong --evidence-dir / --evidence-volume."
[ -n "$TARGET_EVIDENCE_ARCHIVE_DIR" ] && [ -n "$TARGET_EVIDENCE_ARCHIVE_VOLUME" ] && die "Chỉ chọn một trong --evidence-archive-dir / --evidence-archive-volume."

SET_DIR="$(resolve_set_dir "$SET_NAME")"
log "Bộ backup: $SET_DIR (tạo lúc $(info_get "$SET_DIR" created_at_utc), Flyway $(info_get "$SET_DIR" flyway_version))"

# ---------------------------------------------------------------- 1. kiểm checksum trước khi làm gì
log "Kiểm checksum bộ backup và ảnh trong kho bản sao…"
verify_set_files "$SET_DIR"

compose ps --status running --services 2>/dev/null | grep -qx "$PG_SERVICE" \
  || die "Service '$PG_SERVICE' không chạy trong $COMPOSE_FILE."
LIVE_DB="$(pg_exec 'printf %s "$POSTGRES_DB"')"

if [ "$REPLACE_LIVE" -eq 1 ]; then
  if compose ps --status running --services 2>/dev/null | grep -qx backend; then
    die "Backend đang chạy. Dừng trước: docker compose -f $COMPOSE_FILE stop backend"
  fi
  TARGET_DB="${LIVE_DB}_restoring_${STAMP,,}"
else
  TARGET_DB="${TARGET_DB:-qnu_events_restore_${STAMP,,}}"
fi
[[ "$TARGET_DB" =~ ^[a-z_][a-z0-9_]{0,62}$ ]] || die "Tên DB đích không hợp lệ: $TARGET_DB"
[ "$TARGET_DB" = "$LIVE_DB" ] && die "Không khôi phục đè trực tiếp lên DB đang chạy; dùng --replace-live."
db_exists "$TARGET_DB" && die "DB '$TARGET_DB' đã tồn tại."

# ---------------------------------------------------------------- 2. khôi phục CSDL vào DB mới
log "Khôi phục CSDL vào '$TARGET_DB'…"
if ! restore_dump_into "$TARGET_DB" < "$SET_DIR/db.dump"; then
  drop_db_if_exists "$TARGET_DB"
  die "pg_restore thất bại; đã xóa DB tạm '$TARGET_DB'."
fi
# Lỗi ở các bước kiểm sau (Flyway, bảng, ảnh) thì xóa DB vừa khôi phục, không để sót DB dở dang.
# Bỏ đánh dấu ngay trước khi hoán đổi: từ đó mọi DB phải còn nguyên để quay lui thủ công.
CLEANUP_DB="$TARGET_DB"
cleanup_failed_restore() {
  local rc=$?
  if [ "$rc" -ne 0 ] && [ -n "$CLEANUP_DB" ]; then
    drop_db_if_exists "$CLEANUP_DB" && log "Khôi phục thất bại; đã xóa DB tạm '$CLEANUP_DB'."
  fi
  exit "$rc"
}
trap cleanup_failed_restore EXIT
COUNTS="$(check_restored_db "$TARGET_DB")"
RESTORED_FLYWAY="$(pg_query "$FLYWAY_VERSION_SQL" "$TARGET_DB")"
[ "$RESTORED_FLYWAY" = "$(info_get "$SET_DIR" flyway_version)" ] \
  || die "Phiên bản Flyway sau khôi phục ($RESTORED_FLYWAY) khác lúc backup."

# ---------------------------------------------------------------- 3. khôi phục ảnh minh chứng (online + archive nếu có)
resolve_dst_mount() {
  local target_vol="$1" target_dir="$2" default_dir="$3"
  if [ -n "$target_vol" ]; then
    docker volume inspect "$target_vol" >/dev/null 2>&1 || die "Không thấy volume '$target_vol'."
    printf '%s|%s' "$target_vol:/dst" "volume $target_vol"
  else
    local dir="${target_dir:-$default_dir}"
    mkdir -p "$dir"
    printf '%s|%s' "$(docker_host_path "$(cd "$dir" && pwd)"):/dst" "$dir"
  fi
}

# File đã có ở đích phải trùng checksum (ảnh bất biến); file thiếu được chép từ kho bản sao.
# Quyền sở hữu theo chủ thư mục đích (vd. appuser trong volume của backend).
restore_store() {
  local manifest_name="$1" mirror_dir="$2" dst_mount="$3"
  local -a mounts=(
    -v "$(docker_host_path "$SET_DIR"):/set:ro"
    -v "$dst_mount"
  )
  if [ -s "$SET_DIR/$manifest_name" ]; then
    [ -d "$mirror_dir" ] || die "Thiếu kho bản sao '$mirror_dir'."
    mounts+=(-v "$(docker_host_path "$mirror_dir"):/mirror:ro")
  fi
  helper 'set -e
    owner="$(stat -c %u:%g /dst)"
    n=0
    # Bộ backup 0 ảnh có manifest rỗng: sha256sum -c báo "no checksum lines found" nên bỏ qua (như verify_set_files).
    if [ -s "/set/$MANIFEST_NAME" ]; then
      while read -r sum f; do
        if [ ! -f "/dst/$f" ]; then
          cp "/mirror/$f" "/dst/.part-$f"
          chown "$owner" "/dst/.part-$f"
          mv "/dst/.part-$f" "/dst/$f"
          n=$((n + 1))
        fi
      done < "/set/$MANIFEST_NAME"
      cd /dst && sha256sum -c -s "/set/$MANIFEST_NAME" || { echo "Ảnh ở đích không khớp $MANIFEST_NAME" >&2; exit 1; }
    fi
    echo "$n"' \
    -e MANIFEST_NAME="$manifest_name" \
    "${mounts[@]}"
}

HAS_ARCHIVE_MANIFEST=0
[ -f "$SET_DIR/evidence-archive.manifest" ] && HAS_ARCHIVE_MANIFEST=1

RESTORED_FILES=0
MISSING=0
RESTORED_ARCHIVE_FILES=0
ARCHIVE_MISSING=0
if [ "$SKIP_EVIDENCE" -eq 0 ]; then
  IFS='|' read -r DST_MOUNT DST_LABEL <<< "$(resolve_dst_mount "$TARGET_EVIDENCE_VOLUME" "$TARGET_EVIDENCE_DIR" "$BACKUP_ROOT/restores/$STAMP/evidence")"
  log "Khôi phục ảnh minh chứng online vào $DST_LABEL…"
  RESTORED_FILES="$(restore_store "evidence.manifest" "$BACKUP_ROOT/evidence" "$DST_MOUNT")"

  # Mọi minh chứng còn hiệu lực trong DB khôi phục phải có file ở đích.
  DST_FILES="$(helper 'ls -1 /dst' -v "$DST_MOUNT")"
  MISSING="$(count_missing "$(pg_query "$LIVE_EVIDENCE_KEYS_SQL" "$TARGET_DB")" "$DST_FILES")"
  if [ "$MISSING" -gt 0 ]; then
    log "CẢNH BÁO: $MISSING minh chứng trong DB khôi phục không có file (lúc backup ghi nhận thiếu: $(info_get "$SET_DIR" evidence_referenced_but_missing))."
  fi

  if [ "$HAS_ARCHIVE_MANIFEST" -eq 1 ]; then
    IFS='|' read -r DST_ARCHIVE_MOUNT DST_ARCHIVE_LABEL <<< "$(resolve_dst_mount "$TARGET_EVIDENCE_ARCHIVE_VOLUME" "$TARGET_EVIDENCE_ARCHIVE_DIR" "$BACKUP_ROOT/restores/$STAMP/evidence-archive")"
    log "Khôi phục ảnh minh chứng lưu trữ (archive) vào $DST_ARCHIVE_LABEL…"
    RESTORED_ARCHIVE_FILES="$(restore_store "evidence-archive.manifest" "$BACKUP_ROOT/evidence-archive" "$DST_ARCHIVE_MOUNT")"

    DST_ARCHIVE_FILES="$(helper 'ls -1 /dst' -v "$DST_ARCHIVE_MOUNT")"
    ARCHIVE_MISSING="$(count_missing "$(pg_query "$ARCHIVED_EVIDENCE_KEYS_SQL" "$TARGET_DB")" "$DST_ARCHIVE_FILES")"
    if [ "$ARCHIVE_MISSING" -gt 0 ]; then
      log "CẢNH BÁO: $ARCHIVE_MISSING minh chứng lưu trữ (archive) trong DB khôi phục không có file (lúc backup ghi nhận thiếu: $(info_get "$SET_DIR" evidence_archive_referenced_but_missing))."
    fi
  elif [ -n "$TARGET_EVIDENCE_ARCHIVE_DIR" ] || [ -n "$TARGET_EVIDENCE_ARCHIVE_VOLUME" ]; then
    log "Bộ backup 1-store cũ không có evidence-archive.manifest; bỏ qua khôi phục kho lưu trữ."
  fi
fi

# ---------------------------------------------------------------- 4. (tùy chọn) hoán đổi DB đang chạy
CLEANUP_DB=""
if [ "$REPLACE_LIVE" -eq 1 ]; then
  OLD_DB="${LIVE_DB}_pre_restore_${STAMP,,}"
  log "Hoán đổi: '$LIVE_DB' -> '$OLD_DB', '$TARGET_DB' -> '$LIVE_DB'…"
  pg_query "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '$LIVE_DB' AND pid <> pg_backend_pid();" postgres >/dev/null
  pg_query "ALTER DATABASE \"$LIVE_DB\" RENAME TO \"$OLD_DB\";" postgres
  pg_query "ALTER DATABASE \"$TARGET_DB\" RENAME TO \"$LIVE_DB\";" postgres
  TARGET_DB="$LIVE_DB"
  log "DB cũ giữ lại tên '$OLD_DB' để quay lui; xóa thủ công khi đã xác nhận."
fi

# ---------------------------------------------------------------- 5. báo cáo
ELAPSED=$(( $(now_epoch) - START ))
echo "== Kết quả khôi phục =="
echo "set=$(basename "$SET_DIR")"
echo "target_db=$TARGET_DB"
echo "flyway_version=$RESTORED_FLYWAY"
echo "evidence_files_in_set=$(info_get "$SET_DIR" evidence_files)"
echo "evidence_files_copied=$RESTORED_FILES"
echo "evidence_referenced_but_missing=$MISSING"
if [ "$HAS_ARCHIVE_MANIFEST" -eq 1 ]; then
  echo "evidence_archive_files_in_set=$(info_get "$SET_DIR" evidence_archive_files)"
  echo "evidence_archive_files_copied=$RESTORED_ARCHIVE_FILES"
  echo "evidence_archive_referenced_but_missing=$ARCHIVE_MISSING"
fi
echo "elapsed_seconds=$ELAPSED"
echo "== Số dòng theo bảng (DB khôi phục) =="
printf '%s\n' "$COUNTS"
