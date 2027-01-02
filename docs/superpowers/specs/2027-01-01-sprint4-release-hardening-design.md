# Thiết kế Sprint 4 — Release Hardening & Go-Live (Web + VPS + Jira)

> **Ngày:** `01/01/2027` · **Tác giả:** Trần Thanh Cường (`A0` — Scrum Master & Technical Leader)  
> **Trạng thái:** `APPROVED (01/01/2027)` *(Đã qua Builder Check & người dùng xác nhận duyệt; bỏ sửa trùng lặp `EventFormPage.tsx`, giữ regression test BE `EventEditIT` và giữ nguyên `PublishedEditPolicy`)*  
> **Kho lưu trữ áp dụng:** [`c:\Workspaces\QNU-Events-BE`](file:///c:/Workspaces/QNU-Events-BE) · [`c:\Workspaces\QNU-Events-FE`](file:///c:/Workspaces/QNU-Events-FE) · VPS `160.250.247.19` (`https://qnuevents.cuog-hub.me`) · Jira Project [`QE` (Board 4)](https://tranthanhcuongit.atlassian.net/jira/software/projects/QE/boards/4/backlog)

---

## 1. Mục tiêu & Lý do (Intent & Why)

### 1.1. Tuyên bố Mục tiêu đã chốt (Confirmed Statement of Intent)
- **Outcome (Mục tiêu đầu ra):** Hoàn thiện và chốt sạch toàn bộ nền tảng Web (`QNU-Events-BE`, `QNU-Events-FE`, VPS `https://qnuevents.cuog-hub.me`) và quản trị Jira/Docs qua **Sprint 4 — Release Hardening & Go-Live**, bao gồm đủ 6 nhóm:
  1. **Đóng `G7` & `G9`:** Review/merge BE PR `#166`, bổ sung backup/restore 2-store (`evidence` + `evidence-archive`, giải quyết `F7`), cài cron backup `*/10` chạy thật trên VPS (`F6`), verify restore drill, và bật `APP_RETENTION_ENABLED=true`.
  2. **Đóng `G6`:** Tối ưu gọn critical section Quota Burst (`RegistrationService`) và chạy lại JMeter Plan `02` chứng minh `p95 < 2,000 ms` (`0%` lỗi, `0` overbooking).
  3. **Đóng `X02`:** Cài đặt `SmtpEmailSender` thật (`spring-boot-starter-mail` + fail-fast config + test + `.env.staging.example`), giữ mặc định `FileEmailSender` ở dev và trên VPS cho đến khi người dùng tự nạp SMTP credentials.
  4. **Sửa bug drift BE ↔ FE & Hardening FE:** Fix `403` cho BCS thuần ở `EvidenceReviewPage`, fix `PUT` omitted optional fields gây `409` ở `EventFormPage`, expose GPS `suspicious_flag` cho `EVENT_OWNER` ở màn người tham gia, bỏ nhập raw UUID ở `OwnerRestrictionLiftPage` & `ClassAssignmentForm`, hardening FE `Dockerfile`/CI (SHA256 pin, non-root, `HEALTHCHECK`, Trivy, `permissions: contents: read`), và bổ sung bộ live FE↔BE E2E smoke test.
  5. **Hardening & Version-control VPS:** Đưa `compose.vps-traefik.yaml` & `Caddyfile.vps` vào git, bật `ufw` an toàn (mở sẵn `22/80/443`), deploy bản `main` mới lên VPS và verify live health/TLS/API.
  6. **Chốt Scrum / Jira & Docs:** Đóng Sprint 3 (`43`), mở **Sprint 4** với các Jira ticket `QE-*` mới, cập nhật `docs/scrum/jira-change-log.md`, sửa mâu thuẫn `docs/architecture/rbac-5-role-access-policy.md`, cập nhật docs `ops/`, `README.md`, `AGENTS.md`, checklist Use Case, đồng bộ `sprint2-contract.md` sang FE, và xóa 55 thư mục rỗng `docs/src/`.
- **User (Đối tượng thụ hưởng):** Nhóm phát triển & hội đồng bảo vệ đồ án môn PT PMCN (đồng thời tạo nền tảng sạch cho pilot QNU và giai đoạn `QNU-Events-Mobile` kế tiếp).
- **Why now (Lý do làm ngay):** Code Sprint 1–3 và bản deploy VPS đầu tiên đã chạy, nhưng vẫn còn các Release Gate mở (`G6`, `G7/F6/F7`, `G9`, `X02`), bug drift BE↔FE, PR `#166` chưa merge, Sprint 3 quá hạn chưa đóng và tài liệu còn lệch — cần xử lý dứt điểm trước khi bảo vệ và trước khi đụng đến Mobile.
- **Success (Tiêu chí hoàn tất):** 100% CI BE (`verify -Pintegration` + Trivy) & FE (`lint`, `typecheck`, `test`, `build`, Playwright + live smoke E2E) xanh; JMeter `G6` `p95 < 2,000 ms`; backup cron `*/10` (2-store) chạy thật + restore drill PASS trên VPS; `APP_RETENTION_ENABLED=true`; `ufw` bật an toàn không ảnh hưởng `soa-market`; `https://qnuevents.cuog-hub.me` `healthy` trên bản `main` mới nhất; Sprint 3 đã đóng & 100% ticket Sprint 4 `Done` khớp `jira-change-log.md`.
- **Constraint (Ràng buộc cứng):** Tuân thủ 100% `AGENTS.md` (`R1`–`R12`): 1 nhánh = 1 Jira key qua PR + CI xanh (`R3`), không sửa `V1`/`V2` và **không tạo `V3`** (`R6`), không để lộ/commit bí mật (`R7`), không làm yếu test (`R2`), tuân thủ TWG (`R10`); **KHÔNG reboot VPS** để đảm bảo an toàn tuyệt đối cho `soa-market`.
- **Out of scope:** Khôi phục/phát triển `QNU-Events-Mobile`; nạp mật khẩu/credentials SMTP thật và kích hoạt gửi email ra ngoài trên VPS; cấu hình kho lưu trữ off-host bên thứ 3 (S3/R2/VPS phụ — chỉ chuẩn bị hook & runbook); reboot kernel VPS và mọi chỉnh sửa vào stack `soa-market`; refactor tách nhỏ toàn bộ component FE lớn hoặc viết lại 12 Playwright spec mocked cũ.

### 1.2. Hiện trạng nền đã xác minh (`01/01/2027`)
- **BE (`c:\Workspaces\QNU-Events-BE`):** `develop @ 2899799` (`origin/main @ 5e2a7df`, local `main @ 8b7aa62` chậm 6 commit). Java 21, Spring Boot `4.1.4`, PostgreSQL 17, Flyway `V1` + `V2` (**21 bảng**), 23 `@RestController` / **79 endpoints** (`RoleMatrixTest` 476 test), 1,816/1,816 test pass (`0 @Disabled`). **1 PR mở:** `#166` (`fix/QE-206-restore-empty-manifest-vps-drill`, CI xanh `1,225` test, `MERGEABLE`, `REVIEW_REQUIRED`).
- **FE (`c:\Workspaces\QNU-Events-FE`):** `develop @ 098ed51` (`origin/main @ d79ee68`). React `19.3.1`, TypeScript `~7.0.2`, Vite `8.4.5`, Tailwind `4.3.5`. **97** file Vitest + **12** Playwright spec (**94** test, hiện 100% mock qua `page.route()`). **0 PR mở**.
- **Jira (`tranthanhcuongit.atlassian.net`, project `QE`, Board `4`):** **204** item live (**197/197** Story/Task/Bug/Subtask `Done`, **7** container Epics `To Do`). **Sprint 3 (`43`, 84 SP)** đang `active` (100% Done, quá hạn từ `2026-12-20`), `0` future sprint. `docs/scrum/jira-change-log.md` dừng ở `2026-12-23`.
- **VPS Staging (`160.250.247.19`, `qnuevents.cuog-hub.me`):** Ubuntu `24.04.1 LTS`, 2 vCPU, 3.8 GiB RAM, 22 GiB disk (`44%` used), `*** System restart required ***`. Dùng chung với `soa-market` (`18` container healthy; `soa-traefik` v3.2 giữ cổng `80/443`). Stack `qnu-events-staging` **4/4 healthy** (`0` restart, TLS Let's Encrypt đến `2027-03-29`). **Chưa có cron backup**, `ufw` `inactive`, `APP_RETENTION_ENABLED=false`, `compose.vps-traefik.yaml` & `Caddyfile.vps` nằm ngoài git tại `/opt/qnu-events/`.

---

## 2. Mục tiêu, Phi mục tiêu & Chống mục tiêu (Goals, Non-Goals, Anti-Goals)

### Goals
1. Đóng **`G7` & `G9`**: merge PR `#166`, nâng cấp script backup/restore hỗ trợ 2-store (`evidence` + `evidence-archive`, xử lý `F7`) + `BACKUP_OFFHOST_HOOK`, cài cron `*/10` thật trên VPS (`F6`), chạy restore drill 2-store không phá hủy trên VPS, bật `APP_RETENTION_ENABLED=true`.
2. Đóng **`G6`**: thu hẹp critical section khóa `events FOR UPDATE` trong `RegistrationService` (không đổi schema DB), đo lại JMeter Plan `02` chứng minh `p95 < 2,000 ms`, `0%` lỗi kỹ thuật, `0` overbooking.
3. Đóng **`X02`**: thêm `SmtpEmailSender` (`spring-boot-starter-mail`, `@ConditionalOnProperty("app.mail.provider=smtp")`, fail-fast validation, không log token/URL), giữ `FileEmailSender` làm mặc định (`file`) ở dev & VPS.
4. Sửa đủ các **bug drift BE ↔ FE & UX** đã xác minh:
   - `403` cho `CLASS_REPRESENTATIVE` thuần khi tải dropdown sự kiện ở `EvidenceReviewPage`.
   - `EventFormPage` `PUT`: `publishedEdit.ts` đã xử lý `PUBLISHED_LOCKED` trên FE — bỏ sửa trùng lặp ở `EventFormPage.tsx`, chỉ giữ regression test BE `EventEditIT` và giữ nguyên `PublishedEditPolicy` (§5.4.2, §8).
   - Expose GPS `suspicious_flag` (+ `suspiciousReason`, `checkinDistanceMeters`, `gpsAccuracyMeters`) chỉ cho `EVENT_OWNER`.
   - Bỏ thao tác dán raw UUID ở `OwnerRestrictionLiftPage` và `ClassAssignmentForm`.
   - Hardening FE `Dockerfile`/CI (`node:24-alpine` & `nginxinc/nginx-unprivileged:1.28-alpine` SHA256 pin, non-root port `8080`, `HEALTHCHECK`, Trivy, `permissions: contents: read`).
   - Thêm bộ Live FE↔BE Smoke E2E (`e2e-live/`).
5. Hardening & version-control VPS: đưa `compose.vps-traefik.yaml` & `Caddyfile.vps` vào `QNU-Events-BE/deploy/vps/`, bật `ufw` an toàn (`22/80/443`), deploy `main` mới, verify live HTTPS health/API.
6. Chốt sạch Scrum/Jira & Docs: đóng Sprint 3 (`43`), mở **Sprint 4** với **6 ticket `QE-*` mới**, cập nhật `jira-change-log.md`, sửa mâu thuẫn `rbac-5-role-access-policy.md`, cập nhật `README.md`, `AGENTS.md`, `docs/ops/*`, `QNU-EVENTS-CHECKLIST-TAT-CA-USE-CASE.md`, `traceability-matrix.md`, đồng bộ `sprint2-contract.md` sang FE, xóa 55 thư mục rỗng `docs/src/`.

### Non-Goals (Out of Scope)
- Khôi phục hoặc phát triển `QNU-Events-Mobile`.
- Nhập credentials SMTP thật lên VPS hoặc gửi email ra ngoài.
- Thiết lập kho off-host bên thứ 3 (S3/R2/VPS phụ) — chỉ cung cấp hook và runbook.
- Reboot kernel VPS (`System restart required`) hoặc bất kỳ thay đổi nào trên stack `soa-market`.
- Tách nhỏ các component FE lớn (600–1,157 dòng) hoặc viết lại 12 spec Playwright mocked hiện có.

### Anti-Goals (Thất bại dù kỹ thuật có chạy)
- Gây gián đoạn hoặc lỗi cho `soa-market` / `soa-traefik` trên VPS `160.250.247.19`.
- Tự khóa cổng SSH `22` khi bật `ufw`.
- Làm phát sinh race condition overbooking, `ACCEPTED` trùng, hoặc sai thứ tự FIFO waiting list khi tối ưu `G6`.
- Rò rỉ `suspicious_flag` cho sinh viên (`A-QE55-03`), rò `storage_key`, token/URL kích hoạt hoặc đặt lại mật khẩu trong DTO, log, git commit hoặc board swarm (`R7`).
- Vô hiệu hóa/xóa/làm yếu test (`R2`) hoặc tạo Flyway migration `V3` (`R6`).

---

## 3. Ràng buộc cứng (Constraints)
- **Quy tắc dự án `AGENTS.md` (`R1`–`R12`):**
  - `R1`: Mọi số liệu (`p95`, RTO/RPO, số test, PR, Jira key) lấy từ thực thi thật.
  - `R2`: `0` `@Disabled`, `0` `-DskipTests`, không nới assertion.
  - `R3`/`R4`: 1 nhánh = 1 Jira key qua PR (`feature/QE-xx-...` hoặc `fix/QE-xx-...` hoặc `chore/QE-xx-...`), Conventional Commits kèm `[QE-xx]`, merge vào `develop`, release PR `develop → main`.
  - `R5`: BE `.\mvnw.cmd -B -ntp verify` (và `-Pintegration` trên PG 17/CI); FE `npm run lint && npm run typecheck && npm run test -- --run && npm run build`.
  - `R6`: Giữ bất biến `V1` & `V2`; **không tạo `V3`**.
  - `R7`: Không commit/log bí mật, không in `.env`.
  - `R9`: Server là nguồn sự thật cho thời gian, quyền hạn, quota.
  - `R10`: Mọi thay đổi Jira qua `twg` đều đọc trước → cập nhật lô nhỏ → đọc lại xác minh → ghi `docs/scrum/jira-change-log.md`.
- **Hạ tầng:** Không reboot VPS; không sửa `soa-market`; `StagingDeploymentConfigTest` tiếp tục pass (đã xác minh test này không khẳng định `frontend:80`).
- **Hồi quy bằng 0:** Toàn bộ 1,816 test BE (bao gồm `RoleMatrixTest` guard cấu trúc endpoint), 97 file Vitest FE và 12 spec Playwright mocked phải xanh.

---

## 4. Phương án đã cân nhắc & Quyết định chọn (Approaches)

| Phương án | Mô tả | Đánh đổi | Quyết định |
|---|---|---|---|
| **Phương án A — Modular Swarm Sprint 4 (6 ticket/PR độc lập)** | Thu hẹp critical section `RegistrationService` trên **1 đường khóa duy nhất `events FOR UPDATE`**; chia 6 ticket Jira (`S4-1..S4-6`) độc lập theo miền để bung Swarm song song trên `workspace: "share"`. | Tách rủi ro sạch, dễ review/rollback từng phần, bám chặt Rubric `R3`/`R10`, chạy song song tối đa; nhiều PR hơn nhưng gần như không đụng file chéo. | **ĐÃ CHỌN** |
| **Phương án B — Gom 3 ticket/PR lớn theo tầng (BE, FE, Ops)** | Gom toàn bộ BE (`G6` + `X02` + bug drift) thành 1 PR lớn, FE 1 PR, Ops 1 PR. | Ít PR nhất nhưng PR BE trộn 3 miền khác nhau, khó cô lập lỗi CI/revert và mất lợi thế song song của Swarm. | Không chọn |
| **Phương án C — 2 đường khóa `G6` + full-stack CI live E2E** | Tách nhánh lock-free `UPDATE events WHERE registered_count < quota_total` cho sự kiện không pool + workflow CI dựng PG/BE/FE mỗi push. | Rủi ro race condition lệch với `EventEditService`/`cancel` auto-promotion cùng khóa `events FOR UPDATE`; CI chậm thêm 5–8 phút và dễ flaky. | Không chọn |

---

## 5. Thiết kế chi tiết 6 Workstream (`S4-1` → `S4-6`)

> Các mã `S4-1..S4-6` dưới đây sẽ được ánh xạ sang mã Jira thật (`QE-xxx`) khi khởi tạo Sprint 4 qua `twg`.

### 5.1. `S4-1` — Ops Scripts 2-Store Backup (`F7`) & VPS Config-as-Code (`G7` prep)
- **Điều kiện tiên quyết:** Review & merge BE PR `#166` (`fix/QE-206-restore-empty-manifest-vps-drill`) vào `develop` trước khi rẽ nhánh `S4-1` để kế thừa sửa manifest rỗng, `trap EXIT` dọn DB tạm, và cron `*/10`.
- **Phạm vi file (`QNU-Events-BE`):** `scripts/ops/lib.sh`, `scripts/ops/backup.sh`, `scripts/ops/restore.sh`, `scripts/ops/backup.cron.example`, `deploy/vps/compose.vps-traefik.yaml`, `deploy/vps/Caddyfile.vps`, `docs/ops/backup-restore-runbook.md` (chỉ phần hợp đồng hook/2-store).
- **Thiết kế kỹ thuật:**
  1. **Hỗ trợ compose overlay đa file trong `lib.sh`:**
     - Thêm biến `COMPOSE_EXTRA_FILES` (phân tách bằng dấu `:`) và `COMPOSE_PROJECT_NAME` (tùy chọn). Hàm `compose()` ghép `-f "$COMPOSE_FILE"` và lần lượt `-f <extra>` cho từng phần tử khác rỗng (áp dụng `docker_host_path`). Nhờ vậy cron VPS gọi thẳng `deploy/staging/compose.staging.yaml` + `deploy/vps/compose.vps-traefik.yaml`.
  2. **Backup 2-store (`evidence` + `evidence-archive`) giải quyết `F7`:**
     - Thêm cặp biến loại trừ lẫn nhau `EVIDENCE_ARCHIVE_DIR` (dev) / `EVIDENCE_ARCHIVE_VOLUME` (staging), cùng kiểu kiểm tra với `evidence_mount()`.
     - Khi có nguồn archive: mirror ảnh archive theo chế độ chỉ-thêm (append-only) vào `$BACKUP_ROOT/evidence-archive/`, sinh `sets/<stamp>/evidence-archive.manifest`, đưa cả `db.dump`, `evidence.manifest`, `evidence-archive.manifest` vào `SHA256SUMS`, kiểm checksum trong `verify_set_files()`, và đối chiếu thêm `ARCHIVED_EVIDENCE_KEYS_SQL="SELECT storage_key FROM attendance_evidences WHERE archived_at IS NOT NULL ORDER BY storage_key;"`.
     - Ghi thêm `evidence_archive_files`, `evidence_archive_newly_copied`, `evidence_archive_referenced_but_missing` vào `backup.info`.
     - **Tương thích ngược:** `verify_set_files()` và `restore.sh` chỉ kiểm tra/khôi phục archive khi `[ -f "$set_dir/evidence-archive.manifest" ]`, để các bộ backup 1-store cũ vẫn khôi phục bình thường.
  3. **Restore 2-store trong `restore.sh`:**
     - Thêm `--evidence-archive-dir DIR` và `--evidence-archive-volume VOL` (loại trừ lẫn nhau; bỏ qua khi `--skip-evidence`; mặc định `$BACKUP_ROOT/restores/$STAMP/evidence-archive` nếu bộ backup có `evidence-archive.manifest`).
     - Giữ nguyên quyền sở hữu theo `stat -c %u:%g /dst`, chỉ chạy `sha256sum -c` khi manifest khác rỗng, giữ nguyên `trap EXIT` dọn DB tạm của PR `#166`.
  4. **Hook sao lưu ngoài máy chủ (`BACKUP_OFFHOST_HOOK`):**
     - Sau khi ghi xong `BACKUP_OK` và đổi tên thư mục bộ backup (`mv "$WORK" "$BACKUP_ROOT/sets/$STAMP"`), nếu `BACKUP_OFFHOST_HOOK` khác rỗng, chạy hook với 2 tham số `"$BACKUP_ROOT/sets/$STAMP" "$BACKUP_ROOT"`.
     - Mặc định rỗng = no-op. Khi hook thất bại: không bao giờ xóa bộ backup cục bộ đã hợp lệ; nếu `BACKUP_OFFHOST_STRICT=1` thì trả mã thoát khác `0` để cron cảnh báo, ngược lại ghi cảnh báo rõ ràng ra stderr. Tài liệu hóa đầy đủ hợp đồng hook (ví dụ mẫu `rclone`/`rsync` trong runbook, không chứa secret).
  5. **Đưa cấu hình VPS vào git (`deploy/vps/`):**
     - Sao chép cấu trúc thực tế từ `/opt/qnu-events/compose.vps-traefik.yaml` và `/opt/qnu-events/Caddyfile.vps` vào `deploy/vps/` (không chứa bất kỳ secret nào — `R7`).
     - **Phối hợp cổng FE `8080`:** `deploy/vps/Caddyfile.vps` cập nhật `reverse_proxy frontend:8080` cùng lúc với `S4-5` (FE `nginx-unprivileged`) khi release `develop → main` và deploy đồng bộ BE+FE trên VPS.
  6. **Cập nhật `backup.cron.example`:** giữ nhịp `*/10 * * * *` (từ PR `#166`), bổ sung `COMPOSE_EXTRA_FILES=deploy/vps/compose.vps-traefik.yaml` và `EVIDENCE_ARCHIVE_VOLUME=qnu-events-staging_evidence_archive_staging_data` kèm ghi chú `root` vs user vận hành (volume Docker / file quyền `0600` trên `.env.staging`).
- **Kiểm chứng:** Test cục bộ bash: (a) backup/restore 2-store 0 ảnh, (b) 2-store có file online + file archive, (c) phát hiện file archive bị sửa SHA-256, (d) khôi phục tương thích ngược bộ 1-store cũ, (e) `BACKUP_OFFHOST_HOOK` thành công/thất bại ở cả 2 chế độ strict/non-strict; `./mvnw -B -ntp verify`.

### 5.2. `S4-2` — Tối ưu Quota Burst cho CẢ nhánh có Pool & không Pool (`G6`: `p95 < 2,000 ms`)
- **Nguyên nhân gốc đã xác minh** (`RegistrationService.java` L155–340, `RegistrationAllocationStore.java` L89–260, `02-registration-quota-burst.jmx` L173–204):
  - **Cập nhật quan trọng từ Builder Check:** JMeter Plan `02` tạo sự kiện burst **CÓ `event_pools`** (`scopeType: "ALL"`, `capacity: ${QUOTA_TOTAL}`). Nhánh có pool hiện chạy tới **~8–9 round-trip DB tuần tự** ngay trong lúc giữ khóa độc quyền `events FOR UPDATE` (`lockEventForRegistration`, `lockActiveRegistration`, `findActiveRestriction`, `isClassInEventAudience`, `lockEventPools`, `findStudentScopeProfile`, `incrementPoolUsed`, `incrementEventRegisteredCount`, `insertRegistration` / `allocateNextWaitOrder` + `computeWaitPosition`). Dưới tải 50 VU cùng tranh 1 sự kiện (`SyncTimer`), thời gian giữ khóa bị nối tiếp → `p95 = 2,002 ms` (vượt ngưỡng `2,000 ms` đúng 2 ms).
- **Thiết kế kỹ thuật (0 đổi schema DB, giữ 1 đường khóa duy nhất `events FOR UPDATE OF e`, tối ưu CẢ nhánh có pool và không pool):**
  1. **Gộp kiểm tra đọc trước khóa (`findPreconditionContext`):** Trước khi vào `TransactionTemplate`, gộp truy vấn đọc `events` precondition + `EXISTS event_audience` + kiểm tra `student_restrictions` active + (nếu cần) `StudentScopeProfile` (hồ sơ lớp/khoa/chuyên ngành/khóa của SV không đổi trong 1 lần đăng ký) thành **1–2 query trước khóa** (vẫn kiểm tra lại `events`/audience/restriction/active registration bên trong khóa để đảm bảo linearizability tuyệt đối `R9`, nhưng loại thread không đủ điều kiện/bị phạt khỏi hàng đợi `events FOR UPDATE`).
  2. **Gộp lấy khóa & ngữ cảnh (`lockEventContextForRegistration`):** Bên trong `executeRegisterTransaction()`, dùng **1 query PostgreSQL duy nhất** với `FROM events e WHERE e.id = :eventId FOR UPDATE OF e` trả về đồng thời:
     - Các cột của `events`: `id, status, registration_deadline, registration_closed_early, quota_total, registered_count, next_wait_order`
     - `in_audience` (`EXISTS` trên `event_audience`)
     - `has_pools` (`EXISTS` trên `event_pools`)
     - Active registration hiện có của `(e.id, :studentId)` (`LEFT JOIN LATERAL` không lock trên `registrations` — `events FOR UPDATE OF e` đã serialize toàn bộ đăng ký/hủy cùng sự kiện, và `uq_registrations_active` bảo vệ tầng DB)
     - Active restriction mới nhất của `:studentId` (`LEFT JOIN LATERAL` không lock trên `student_restrictions`)
  3. **Nhánh không có pool (`!hasPools`):** Bỏ qua `lockEventPools()`, gộp ghi cấp suất hoặc `WAITING_LIST` thành **1 round-trip nguyên tử** bằng PostgreSQL writable CTE (`WITH updated AS (UPDATE events ...) INSERT INTO registrations ... RETURNING id`) → tổng cộng **2 round-trip dưới khóa**.
  4. **Nhánh có pool (`hasPools == true`, bao gồm JMeter Plan `02`):**
     - Không truy vấn lại `findStudentScopeProfile` bên trong khóa (đã nạp trước khóa; fallback trong khóa nếu cần).
     - Gộp `lockEventPools(eventId)` (chỉ 1 query khi `hasPools == true`, vẫn giữ khóa thứ tự `priority ASC, id ASC`).
     - Sau khi `EventPoolMatcher` chọn xong pool cấp suất hợp lệ (giữ nguyên toàn bộ logic `allowOverflow`, `isMandatory`, `reservedUntil`), gộp **`UPDATE event_pools SET used = used + 1` + `UPDATE events SET registered_count = registered_count + 1` + `INSERT INTO registrations`** vào **1 round-trip PostgreSQL writable CTE** (trả `id` khi cả 2 điều kiện `used < capacity` và `registered_count < quota_total` cùng đạt; không tăng lệch bất biến `pool.used == registeredCount`!). Nhánh vào `WAITING_LIST` có pool cũng gộp `UPDATE events SET next_wait_order = next_wait_order + 1` + `INSERT INTO registrations` + đếm `wait_position` vào **1 round-trip**!
     - Kết quả: đường nóng **có pool** (JMeter Plan `02`) giảm từ **~8–9 round-trip dưới khóa** xuống còn **~3 round-trip dưới khóa** (`lockEventContext` → `lockEventPools` → 1 atomic CTE write).
  5. **Bảo toàn 100% bất biến:** `0` overbooking, `pool.used == registeredCount` (Plan `02` giữ nguyên `event_pools` — không làm yếu kiểm thử `R2`), thứ tự `next_wait_order` FIFO chính xác, nguyên vẹn mọi mã lỗi (`EVENT_NOT_PUBLISHED`, `REGISTRATION_CLOSED`, `STUDENT_PENALIZED`, `NOT_IN_AUDIENCE`), `idempotencyCache` replay, và audit `REQUIRES_NEW` ngoài transaction (`A-QE8-01`).
- **Kiểm chứng & Môi trường đo chuẩn (`R1`):** `RegistrationIT` + toàn bộ test concurrency + `.\mvnw.cmd -B -ntp verify -Pintegration`, sau đó chạy lại JMeter `02-registration-quota-burst.jmx` (**50 VU / 10 chỗ / `SyncTimer` / `event_pools ALL`**) trên **cùng máy nền Windows 11 Docker Desktop (`i5-12450H`, PostgreSQL 17 container)** để so sánh ngang hàng với mốc `2,002 ms`, chứng minh `p95 < 2,000 ms`, `p99 <= 5,000 ms`, `0%` lỗi kỹ thuật, `0` overbooking; cập nhật kết quả đo thật vào `docs/test/`. *(Tech Lead call: đo lại trên cùng máy baseline thay vì chuyển sang máy/VPS khác để bảo toàn tính khách quan `R1`.)*

### 5.3. `S4-3` — Real SMTP Email Adapter (`X02`)
- **Phạm vi file (`QNU-Events-BE`):** `pom.xml`, `src/main/java/vn/edu/qnu/events/mail/FileEmailSender.java`, `src/main/java/vn/edu/qnu/events/mail/SmtpEmailSender.java`, `src/test/java/vn/edu/qnu/events/mail/SmtpEmailSenderTest.java`, `src/main/resources/application.yml`, `.env.example`, `deploy/staging/.env.staging.example`, `deploy/staging/compose.staging.yaml`.
- **Thiết kế kỹ thuật:**
  1. Thêm `org.springframework.boot:spring-boot-starter-mail` vào `pom.xml` (theo BOM Spring Boot `4.1.4`; CI Trivy sẽ quét đảm bảo `0` CVE CRITICAL/HIGH).
  2. Gắn `@ConditionalOnProperty(name = "app.mail.provider", havingValue = "file", matchIfMissing = true)` lên `FileEmailSender`.
  3. Tạo `SmtpEmailSender` (`@Component`, `@ConditionalOnProperty(name = "app.mail.provider", havingValue = "smtp")`):
     - Inject `JavaMailSender`, `@Value("${app.mail.from:}")`, `@Value("${spring.mail.host:}")`.
     - **Fail-fast khi khởi động:** Ném `IllegalStateException` trong constructor nếu `app.mail.from` hoặc `spring.mail.host` rỗng, chỉ có khoảng trắng, hoặc chứa chuỗi giữ chỗ `CHANGE_ME`.
     - Gửi `MimeMessage` UTF-8 plain-text qua `MimeMessageHelper(mimeMessage, false, "UTF-8")` để bảo toàn dấu tiếng Việt.
     - **Tuân thủ `R7`:** Chỉ log metadata an toàn (`provider=smtp`, domain người nhận hoặc email đã che, tiêu đề đã cắt gọn); **tuyệt đối không log** nội dung email, URL kích hoạt/đặt lại mật khẩu hay token.
  4. Cấu hình `application.yml`, `.env.example`, `.env.staging.example`, `compose.staging.yaml`:
     - `app.mail.provider: ${APP_MAIL_PROVIDER:file}` (mặc định `file` ở cả dev & VPS đến khi người dùng tự điền SMTP secrets).
     - `app.mail.from: ${APP_MAIL_FROM:}`
     - `spring.mail.host: ${SPRING_MAIL_HOST:}`, `spring.mail.port: ${SPRING_MAIL_PORT:587}`, `spring.mail.username: ${SPRING_MAIL_USERNAME:}`, `spring.mail.password: ${SPRING_MAIL_PASSWORD:}`, `spring.mail.properties.mail.smtp.auth: ${SPRING_MAIL_SMTP_AUTH:true}`, `spring.mail.properties.mail.smtp.starttls.enable: ${SPRING_MAIL_STARTTLS_ENABLE:true}`.
- **Kiểm chứng:** `SmtpEmailSenderTest` (mock `JavaMailSender`, UTF-8 tiếng Việt, fail-fast host/from rỗng hoặc `CHANGE_ME`, log capture xác nhận không rò token/link, và test `ApplicationContextRunner` chuyển bean `file` ↔ `smtp`); `.\mvnw.cmd -B -ntp verify`.

### 5.4. `S4-4` — Sửa Bug Drift BE ↔ FE & UX (Tách 2 PR nối tiếp: `S4-4 BE` → `S4-4 FE`)

#### 5.4.1. Sửa `403` cho `CLASS_REPRESENTATIVE` thuần khi lọc sự kiện ở `EvidenceReviewPage`
- **BE:** Thêm `GET /api/v1/review/evidences/events` trong `EvidenceReviewController` (`hasRole("CLASS_REPRESENTATIVE")` trong `SecurityConfiguration.java`), trả `List<ReviewEventOption>` (`record ReviewEventOption(UUID id, String title)`) gồm các sự kiện distinct có ít nhất 1 minh chứng thuộc sinh viên trong các lớp được gán cho BCS hiện tại (`bcs_class_assignment`), sắp xếp `e.start_at DESC, e.title ASC`. Không rò sự kiện ngoài phạm vi lớp BCS.
- **FE:** Thêm `fetchReviewEvidenceEvents()` trong `src/features/evidence/reviewApi.ts`, thay lời gọi `fetchEvents({ page: 0, size: 100 })` tại `src/features/evidence/EvidenceReviewPage.tsx:136`.

#### 5.4.2. Kiểm chứng `EventFormPage` `PUT` với optional/locked fields (Đã xác minh lại qua Builder Check)
- **Sự thật đã xác minh lại từ cả BE và FE (`publishedEdit.ts:31-79`, `PublishedEditPolicy.java:64-79`):**
  - **Không có lỗi ở luồng `PUBLISHED_LOCKED` trên FE:** `QNU-Events-FE/src/features/events/publishedEdit.ts` (`buildLockedPayload`) **đã** disable toàn bộ trường khóa (kể cả 4 trường `REQ-EVT-003` và `evidenceDeadline`) và gửi nguyên giá trị từ snapshot `existingEvent` gốc của server (không đi qua nhánh `EventFormPage.tsx:394-400`). Cả hai hành vi đã có test tại `EventFormPublishedEdit.test.tsx`.
  - Nhánh `EventFormPage.tsx:394-400` chỉ chạy cho tạo mới / `DRAFT` / `PUBLISHED_OPEN` (0 đăng ký, BE chạy `applyFullUpdate` chuyển chuỗi rỗng thành `null`), và `EventFormExtensions.test.tsx:265-269` chủ ý khẳng định bỏ qua field trống — **tuyệt đối không sửa làm gãy test đó**.
- **Quyết định đã khóa (`01/01/2027`):** Bỏ sửa trùng lặp ở `EventFormPage.tsx`, giữ nguyên hành vi `PublishedEditPolicy` trên BE, chỉ bổ sung **regression test** BE `EventEditIT` kiểm chứng `PUBLISHED_LOCKED` khi cả 4 trường `REQ-EVT-003` + `evidenceDeadline` có dữ liệu (bao gồm khoảng trắng ở `participationConditions`) được gửi nguyên bản trên `PUT`.

#### 5.4.3. Expose GPS `suspicious_flag` chỉ cho `EVENT_OWNER`
- **BE:** Mở rộng câu truy vấn `LATERAL` trong `EventParticipantsService.java` (L38–44) và `EventParticipantItem.java` thêm 4 trường (`@JsonInclude(NON_NULL)` cho các trường nullable):
  - `Boolean suspiciousFlag` (hoặc `boolean suspiciousFlag`, `null`/omit khi chưa điểm danh hoặc không phải GPS — dùng `@JsonInclude(NON_NULL)` cho `suspiciousReason`, `checkinDistanceMeters`, `gpsAccuracyMeters`)
  - `String suspiciousReason`
  - `Double checkinDistanceMeters`
  - `Double gpsAccuracyMeters`
  - Quyền: `/api/v1/events/{id}/participants` chỉ mở cho `hasRole("EVENT_OWNER")` kèm kiểm tra `existsByIdAndOwnerId` — mọi endpoint `STUDENT` tuyệt đối giữ nguyên (tuân thủ `A-QE55-03`).
- **FE:** Cập nhật type `EventParticipantItem` và hiển thị badge cảnh báo màu hổ phách *"Vị trí cần kiểm tra"* kèm chi tiết khoảng cách (`m`), độ chính xác GPS (`m`) và lý do trên cả `EventParticipantsMonitor.tsx` và `EventParticipantsPage.tsx`, bám theo frame Figma `Admin / GPS / Chi tiết vị trí đáng ngờ`.

#### 5.4.4. Bỏ nhập raw UUID ở `OwnerRestrictionLiftPage` & `ClassAssignmentForm`
- **BE:** Thêm `GET /api/v1/owner/restrictions` trong `StudentRestrictionController` (`hasRole("EVENT_OWNER")` trong `SecurityConfiguration.java`), trả `Page<OwnerRestrictionItem>` (`id`, `studentId`, `studentCode`, `studentFullName`, `className`, `sourceEventId`, `sourceEventTitle`, `bannedUntil`, `status`, `pausedByAppealId`, `liftedBy`, `liftedReason`, `liftedAt`, `createdAt`), **chỉ lấy bản ghi thuộc sự kiện `events.owner_id = currentUser.userId()`**. Hỗ trợ filter `status` (`ACTIVE_OR_PAUSED` mặc định | `ALL` | `ACTIVE` | `PAUSED` | `LIFTED` | `EXPIRED`), `q` (tìm `student_code`, `full_name`, `events.title`, escape wildcard SQL LIKE), và phân trang `Pageable` (`size <= 100`).
- **FE `OwnerRestrictionLiftPage.tsx`:** Hiển thị danh sách chế tài thuộc sở hữu của Owner (có ô tìm kiếm + filter trạng thái + nút chọn nhanh *"Gỡ chế tài"* điền sẵn form/mở xác nhận). Vẫn giữ tương thích query param `?id=` và một toggle *"Nhập mã chế tài thủ công"* thu gọn cho trường hợp cần tra thẳng UUID.
- **FE `ClassAssignmentForm.tsx`:** Thay ô nhập UUID thô bằng ô tìm kiếm người dùng có debounce gọi API sẵn có `GET /api/v1/admin/users?q=...` (hiển thị họ tên, `loginId`, vai trò, chọn để gán `user.id`). Không cần thêm endpoint mới ở `admin/`.

#### 5.4.5. Bảo mật & Hợp đồng API
- Cập nhật `RoleMatrixTest` cho 2 endpoint mới (**81 endpoints × 6 actor = 486 test** + structural guards).
- Bổ sung negative test chéo lớp/chéo owner cho `GET /api/v1/review/evidences/events` và `GET /api/v1/owner/restrictions`, cộng test phủ định chắc chắn DTO sinh viên không chứa `suspiciousFlag`.
- Cập nhật `docs/api/sprint2-contract.md` (cả BE và FE).

### 5.5. `S4-5` — FE Docker/CI Hardening & Live FE↔BE Smoke E2E
- **Phạm vi file (`QNU-Events-FE` + phối hợp cổng `8080` trong BE `deploy/staging/`):**
  - `QNU-Events-FE/Dockerfile`, `QNU-Events-FE/deploy/nginx.conf`, `QNU-Events-FE/.github/workflows/ci.yml`, `QNU-Events-FE/package.json`, `QNU-Events-FE/playwright.live.config.ts`, `QNU-Events-FE/e2e-live/smoke.live.spec.ts`.
  - `QNU-Events-BE/deploy/staging/compose.staging.yaml` (frontend healthcheck `http://127.0.0.1:8080/healthz`), `QNU-Events-BE/deploy/staging/Caddyfile` (`reverse_proxy frontend:8080`), `QNU-Events-BE/deploy/vps/Caddyfile.vps` (`reverse_proxy frontend:8080`). *(Đã xác minh `StagingDeploymentConfigTest` chỉ kiểm tra `backend`, không bị ảnh hưởng.)*
- **Thiết kế kỹ thuật:**
  1. **FE `Dockerfile` hardened:**
     - Pin digest SHA256 thật lấy từ registry tại thời điểm thực thi cho `node:24-alpine@sha256:...` và `nginxinc/nginx-unprivileged:1.28-alpine@sha256:...` (chạy mặc định bằng user không phải root `nginx` uid `101` trên cổng `8080`).
     - `deploy/nginx.conf` đổi `listen 8080;`, giữ `/healthz`, cache `/assets/`, `no-store` `/index.html`, SPA fallback và security headers hiện có.
     - Thêm `EXPOSE 8080` và `HEALTHCHECK` kiểm tra `http://127.0.0.1:8080/healthz` (dùng `wget` sẵn có trên Alpine).
  2. **FE CI hardening (`.github/workflows/ci.yml`):**
     - Thêm `permissions: contents: read` ở cấp workflow.
     - Thêm bước Trivy scan image FE (`severity: CRITICAL,HIGH`, `ignore-unfixed: true`, `exit-code: '1'`) trong job `docker-build`, khớp chuẩn BE CI.
  3. **Live FE↔BE Smoke E2E (`e2e-live/`):**
     - Tách riêng hoàn toàn khỏi 12 spec `e2e/` mocked để giữ tốc độ & độ ổn định của CI.
     - Script `"e2e:live": "playwright test -c playwright.live.config.ts"`.
     - **0 `page.route()` mock.** Đọc `LIVE_BASE_URL` (mặc định `http://127.0.0.1:5173`) và tài khoản qua env (`LIVE_OWNER_USER`, `LIVE_OWNER_PASS`, `LIVE_STUDENT_USER`, `LIVE_STUDENT_PASS`, `LIVE_BCS_USER`, `LIVE_BCS_PASS`, `LIVE_ADMIN_USER`, `LIVE_ADMIN_PASS`) — không hardcode mật khẩu thật.
     - Hai chế độ chạy:
       - `LIVE_READONLY=1` (an toàn chạy thẳng trên `https://qnuevents.cuog-hub.me`): kiểm tra `/actuator/health/readiness` `200`, trang `/login` render đủ form + CSP/HSTS/security headers, `/api/v1/auth/me` unauth trả `401`, không có console error / 5xx.
       - Đầy đủ (chạy đối đầu BE+FE local đã nạp **`scripts/load-qa-dataset.ps1`**, vì `DemoDataSeeder.java` chỉ tạo `owner01/02`, `sv001..003`, `admin01`, `cvht01` và 2 lớp — **không** có `CLASS_REPRESENTATIVE`, `bcs_class_assignment`, sự kiện, minh chứng hay `student_restrictions`): luồng login từng vai trò, list/detail sự kiện, đăng ký & hủy, hàng chờ duyệt minh chứng của BCS thuần (`0` lỗi `403` network!), owner participants + danh sách chế tài, admin users + picker phân công lớp, audit logs, logout. *(Tech Lead call: dùng `load-qa-dataset.ps1` làm điều kiện tiên quyết thay vì tự xây bộ tạo fixture API/SQL riêng trong Playwright.)*

### 5.6. `S4-6` — Scrum / Jira Closeout, Docs Cleanup & Live VPS Deployment
- **Jira (`twg`, tuân thủ `R10`):**
  - Chạy `help describe` cho sprint/create/transition nếu cần → đọc trạng thái Sprint `43` & Board `4` → **đóng Sprint 3 (`43`)** (100% Done 84/84 SP) → tạo **Sprint 4 — Release Hardening & Go-Live** → tạo 6 ticket (`S4-1..S4-6`) với mã `QE-*` thật → cập nhật trạng thái sang `Done` kèm link PR sau khi merge/verify từng ticket → ghi toàn bộ thay đổi vào `docs/scrum/jira-change-log.md`.
- **Dọn tài liệu & Repo hygiene:**
  - Sửa `docs/architecture/rbac-5-role-access-policy.md` xóa mọi mâu thuẫn với SRS v1.2 & `SecurityConfiguration.java` (`CVHT` không duyệt R2, `SYSTEM_ADMIN` không có CRUD sự kiện / duyệt minh chứng).
  - Cập nhật `QNU-Events-BE/README.md`, `QNU-Events-BE/AGENTS.md` (Spring Boot `4.1.4`, số test/endpoint mới), `QNU-Events-FE/README.md` (Playwright, `e2e:live`, `VITE_GOOGLE_CLIENT_ID`, đủ 5 vai trò).
  - Cập nhật `docs/ops/{clean-deployment-guide,deployment-rehearsal-record,restore-drill-record,backup-restore-runbook}.md` phản ánh đúng VPS live `qnuevents.cuog-hub.me`, HTTP `301`, `/v3/api-docs` SPA fallback, backup 2-store, `BACKUP_OFFHOST_HOOK`, kết quả drill mới.
  - Cập nhật `docs/test/QNU-EVENTS-CHECKLIST-TAT-CA-USE-CASE.md` và `docs/traceability-matrix.md` (`G6`, `G7`, `G9`, `X02`).
  - Đồng bộ `QNU-Events-BE/docs/api/sprint2-contract.md` → `QNU-Events-FE/docs/api/sprint2-contract.md`.
  - Xóa 55 thư mục rỗng untracked trong `QNU-Events-BE/docs/src/`.
- **Release & Deploy live lên VPS `160.250.247.19`:**
  1. Tạo Release PR `develop → main` trên cả `QNU-Events-BE` và `QNU-Events-FE`, đợi CI xanh rồi merge.
  2. Trên VPS: `git pull` cả `/opt/qnu-events/QNU-Events-BE` và `/opt/qnu-events/QNU-Events-FE` về `main` mới (backup bản cũ `/opt/qnu-events/compose.vps-traefik.yaml` & `Caddyfile.vps` trước khi chuyển sang bản trong git `deploy/vps/`).
  3. Rebuild & `docker compose up -d --build` cả `backend`, `frontend`, `edge` (chuyển đồng bộ `frontend:8080`), kiểm tra `4/4 healthy` và `soa-market` không bị chạm.
  4. Cài cron `*/10 * * * *` (chạy bằng `root` vì cần đọc Docker socket & `.env.staging` quyền `0600` — hoặc ghi rõ lý do trong `backup-restore-runbook.md`!), tạo `/var/log/qnu-events/` kèm `/etc/logrotate.d/qnu-events-backup`.
  5. Chạy thật 1 lần `backup.sh` 2-store + 1 lần `restore.sh --target-db <temp_db>` không phá hủy (xóa `<temp_db>` sau khi đối chiếu số dòng & SHA-256), ghi số liệu thật vào `restore-drill-record.md`.
  6. Bật `APP_RETENTION_ENABLED=true` trong `/opt/qnu-events/.env.staging`, recreate riêng `backend`, verify `healthy` và log khởi tạo retention job không lỗi.
  7. Bật `ufw` an toàn:
     - **Pre-flight bắt buộc:** chạy `ss -tlnp` xác nhận chỉ có đúng `22`, `80`, `443` lắng nghe ngoài `127.0.0.1` (đã xác minh ngày `01/01/2027`; nếu xuất hiện port lạ thì DỪNG ngay). `ufw` mặc định cho phép loopback (`lo`) và bridge nội bộ container nên không ảnh hưởng `soa-market` hay `qnu-events`. *(Tech Lead call: không viết thêm rule `DOCKER-USER` tùy biến vì không có container nào publish port nội bộ ra `0.0.0.0`.)*
     - Chạy nguyên tử: `ufw allow 22/tcp && ufw allow 80/tcp && ufw allow 443/tcp && ufw default deny incoming && ufw default allow outgoing && ufw --force enable`.
     - Sau đó mở **phiên SSH mới** xác nhận không bị khóa + curl kiểm tra `https://qnuevents.cuog-hub.me/actuator/health/readiness` + `soa-market` vẫn healthy!
  8. Chạy `LIVE_READONLY=1 LIVE_BASE_URL=https://qnuevents.cuog-hub.me npm run e2e:live` từ máy local xác nhận luồng live production-like sạch.
  9. **KHÔNG reboot VPS.**

---

## 6. Chiến lược thực thi song song bằng Swarm & Thứ tự Merge

1. **Wave 0 (Scrum & Prerequisite):**
   - Đóng Sprint 3 (`43`), tạo Sprint 4 và 6 ticket Jira thật (`QE-xxx`).
   - Review & merge BE PR `#166` vào `develop`.
2. **Wave 1 (Song song tối đa trên `workspace: "share"`, 0 xung đột file):**
   - `ops-builder` (`S4-1`): `scripts/ops/*`, `deploy/vps/*`.
   - `perf-builder` (`S4-2`): `registration/RegistrationService.java`, `RegistrationAllocationStore.java`, JMeter Plan `02` verification.
   - `mail-builder` (`S4-3`): `pom.xml`, `mail/*`, `application.yml`, `.env*example`, `compose.staging.yaml` (phần env mail).
   - `drift-be-builder` (`S4-4 BE`): `evidence/EvidenceReview*`, `event/EventParticipants*`, `registration/StudentRestriction*`, `config/SecurityConfiguration.java`, `RoleMatrixTest`.
   - `fe-hardening-builder` (`S4-5`): `QNU-Events-FE/{Dockerfile,deploy/nginx.conf,.github/workflows/ci.yml,playwright.live.config.ts,e2e-live/*}`.
   - *(Lưu ý tránh đụng `compose.staging.yaml`: `mail-builder` thêm mail env; `S4-5` đổi dòng `frontend.healthcheck` sang `:8080` và `Caddyfile` trong một PR BE nhỏ hoặc ở bước merge `S4-1` sau khi `S4-5` có image digest.)*
3. **Wave 2 (Sau khi `S4-4 BE` merge vào `develop`):**
   - `drift-fe-builder` (`S4-4 FE`): `EvidenceReviewPage`, `EventFormPage`, `EventParticipantsMonitor`/`Page`, `OwnerRestrictionLiftPage`, `ClassAssignmentForm`, sync FE `sprint2-contract.md`.
4. **Wave 3 (Verifier + Release + Deploy):**
   - `verifier` kiểm tra diff, `R1`–`R12`, test output của từng PR trước khi merge vào `develop`.
   - `S4-6`: dọn docs (`rbac-5-role-access-policy.md`, `README.md`, `AGENTS.md`, `docs/ops/*`, `traceability-matrix.md`, xóa `docs/src/`), release PR `develop → main` (BE & FE), deploy live VPS, cron `*/10` + 2-store drill + retention + `ufw`, `e2e:live` read-only, đóng cả 6 ticket Sprint 4 trên Jira + ghi `jira-change-log.md`.

---

## 7. Quyết định đã khóa vs Phần để cho Builder

### Đã khóa (User / Tech Lead đã chốt)
- Không tạo Flyway `V3`; giữ `V1` & `V2` bất biến (`R6`).
- `G6`: Giữ **1 đường khóa duy nhất `events FOR UPDATE`**, thu hẹp critical section.
- `X02`: Cài `SmtpEmailSender` thật, giữ mặc định `app.mail.provider=file` trên cả dev & VPS.
- FE `Dockerfile` chuyển sang `nginxinc/nginx-unprivileged:1.28-alpine` non-root cổng `8080`.
- `S4-1..S4-6` = 6 Jira ticket & nhánh/PR độc lập trong Sprint 4; đóng Sprint 3 (`43`).
- `ufw` chỉ mở `22/80/443`; **không reboot VPS**, không đụng `soa-market`, không tạo kho off-host bên thứ 3.

### Để cho Builder (Implementation Details)
- Tên helper method nội bộ, cấu trúc test unit/IT và cách sắp xếp class DTO trong cùng package miền.
- Styling chi tiết của badge GPS cảnh báo, danh sách chế tài và user picker trong khuôn khổ design token QNU hiện có (`#0789B7`, `Inter`).
- Cấu hình chi tiết `/etc/logrotate.d/qnu-events-backup` (ví dụ `daily`, `rotate 7`, `compress`).
- Giá trị digest SHA256 thực tế khi pin `node:24-alpine` và `nginxinc/nginx-unprivileged:1.28-alpine` (phải lấy thật từ registry lúc build).
- Tham số dòng lệnh nội bộ khi chạy JMeter Plan `02` (miễn tuân thủ `sprint2-performance-release-gate.md`, không lọc bỏ mẫu chậm).

---

## 8. Kết quả Builder Check (`01/01/2027`)

Design Doc đã được kiểm tra chéo bởi subagent `Design Builder Reviewer` độc lập đối chiếu trực tiếp mã nguồn BE & FE; cả **4 phát hiện** đã được xử lý:

1. **Đã cập nhật vào thiết kế (§5.2):** JMeter Plan `02` thực tế tạo sự kiện **CÓ `event_pools`** (`scopeType: "ALL"`, `capacity: ${QUOTA_TOTAL}`). `S4-2` đã được mở rộng để tối ưu **cả nhánh có pool và không pool** trên 1 đường khóa duy nhất `events FOR UPDATE OF e`.
2. **Tech Lead calls đã chốt (bạn có thể phản đối nếu muốn đổi):**
   - **Môi trường đo chuẩn `G6`:** Chạy lại JMeter Plan `02` trên **cùng máy nền Windows 11 Docker Desktop (`i5-12450H`)** để so sánh ngang hàng với mốc `2,002 ms` (`R1`).
   - **Phạm vi tường lửa VPS (`S4-6`):** Dùng `ufw` host-level (`22/80/443`) kèm pre-flight `ss -tlnp`; **không** thêm rule `DOCKER-USER` tùy biến vì đã xác minh không có port nội bộ nào bind `0.0.0.0`.
   - **Điều kiện dữ liệu `e2e:live` full-mode (`S4-5`):** Yêu cầu chạy `scripts/load-qa-dataset.ps1` + biến môi trường `LIVE_*` (thay vì viết thêm fixture seeder riêng trong Playwright); chế độ `LIVE_READONLY=1` vẫn chạy độc lập trên VPS mà không cần seed.
3. **Quyết định đã xác nhận bởi người dùng (`S4-4.2`):**
   - Qua kiểm tra lại mã nguồn, FE `publishedEdit.ts` (`buildLockedPayload`) **đã** khóa và giữ nguyên giá trị optional fields cho `PUBLISHED_LOCKED`, kèm unit test xanh tại `EventFormPublishedEdit.test.tsx`. **Đã chốt:** **bỏ sửa trùng lặp ở `EventFormPage.tsx`**, giữ nguyên `PublishedEditPolicy` trên BE, và chỉ thêm regression test BE `EventEditIT`.
