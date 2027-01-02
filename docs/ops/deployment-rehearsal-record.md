# Biên bản Diễn tập Cài đặt Sạch & Kiểm chứng Môi trường (`QE-84` / `QE-171`)

> **Nguyên tắc `R1` (`AGENTS.md`):** Tài liệu này chỉ ghi nhận các lệnh, kết quả kiểm thử và bằng chứng chạy thật trên máy cục bộ và GitHub Actions CI. Không ghi nhận số liệu ước đoán hoặc giả định chưa chạy.

---

## 1. Thông tin Phiên Diễn tập

- **Người thực hiện:** Trần Thanh Cường (`@GMIOS25` — A0 / Tech Lead)
- **Ngày thực hiện:** `14/12/2026`
- **Phạm vi:** Chuẩn bị hạ tầng đóng gói sạch BE + FE (`Dockerfile`, `compose.staging.yaml`, Caddy TLS, `OpenApiConfiguration`, nâng cấp CI/CD GitHub Actions chạy Playwright E2E và Docker build).

---

## 2. Kết quả Kiểm chứng Thực tế trên Môi trường Cục bộ (Windows Host)

> **Ghi chú hạ tầng cục bộ:** Máy trạm Windows phát triển không cài Docker Desktop và không mở PostgreSQL trên `127.0.0.1:5432`, nên toàn bộ Integration Test PostgreSQL 17 (`-Pintegration verify`), Playwright Ubuntu headless và `docker build` được kiểm chứng đồng bộ trên GitHub Actions CI.

| Hạng mục kiểm chứng | Lệnh chạy thực tế | Kết quả quan sát |
|---|---|---|
| **BE Compile & Unit Suite (`QE-74` → `QE-49`)** | `.\mvnw.cmd -B -ntp verify` | `QE-74`: **824/824**; `QE-84`: **825/825**; `QE-49` (PR `#105`): **827/827 unit tests PASSED** (`Failures: 0, Errors: 0, Skipped: 0`, gồm `RoleMatrixTest` `350/350`, `SensitiveDataExposureTest` `4/4`, `GlobalExceptionHandlerTest`, `NotificationOutboxHandlerTest`, `GoogleAuthServiceTest`) |
| **FE Lint, Typecheck, Vitest, Build & Playwright E2E (`QE-74` → `QE-101`)** | `npm run lint && npm run typecheck && npm run test -- --run && npm run build && npm run e2e` | `QE-74`: `55 files / 606 tests`, `27/27 E2E`; `QE-101` (PR `#48`): `oxlint` **0 warnings, 0 errors**, `tsc -b --noEmit` PASS, Vitest **56 files / 610 tests PASSED**, Playwright Chromium (`v1255`): **27/27 tests PASSED (`13.8s`)** |
| **BE + FE Docker & Playwright E2E CI (`QE-84`, `QE-49`, `QE-101`)** | Đọc mục 3 bên dưới | Kiểm chứng tự động trên GitHub Actions runner `ubuntu-latest` (tất cả job xanh) |

---

## 3. Kiểm chứng Trên GitHub Actions CI (`ubuntu-latest` Clean Environment)

| Pipeline / PR | Phạm vi diễn tập sạch trên môi trường Ubuntu trống | Đường dẫn tham chiếu |
|---|---|---|
| **`Backend CI / verify` (`QE-23` PR `#102`)** | PostgreSQL 17 sạch + Flyway V1/V2 + toàn bộ Unit & Integration tests (`AuditLogSearchIT` v.v.) | [Run 49114505751](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/49114505751/job/151081602860) (`SUCCESS`) |
| **`Backend CI / verify` (`QE-74` PR `#103`)** | PostgreSQL 17 sạch + Flyway V1/V2 + `GoogleAuthIT` + toàn bộ IT suite | [Run 49218364311](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/49218364311/job/151413979730) (`SUCCESS`, `8m52s`) |
| **`Frontend CI / build-and-test` (`QE-74` PR `#46`)** | `npm ci`, `lint`, `typecheck`, `vitest`, `build` | [Run 49218693204](https://github.com/GMIOS25/QNU-Events-FE/actions/runs/49218693204/job/151415022811) (`SUCCESS`, `44s`) |
| **`Backend CI` (`QE-84` PR `#104`)** | PostgreSQL 17 sạch + `OpenApiSpecIT` + `docker-build` container từ `Dockerfile` | `verify`: [Job 151420462497](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/49220398384/job/151420462497) (`SUCCESS`, `8m27s`) · `docker-build`: [Job 151420461975](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/49220398384/job/151420461975) (`SUCCESS`, `1m14s`) |
| **`Frontend CI` (`QE-84` PR `#47`)** | `npm ci`, `lint`, `typecheck`, `vitest`, `build`, Playwright Chromium E2E (`27/27`) + `docker-build` (`nginx.conf`) | `build-and-test`: [Job 151419188831](https://github.com/GMIOS25/QNU-Events-FE/actions/runs/49219999873/job/151419188831) (`SUCCESS`, `1m33s`) · `docker-build`: [Job 151419188466](https://github.com/GMIOS25/QNU-Events-FE/actions/runs/49219999873/job/151419188466) (`SUCCESS`, `19s`) |
| **`Backend CI` (`QE-49` PR `#105`)** | Hardening headers, PII log sanitization, notification whitelist + builder image `maven:3.9-eclipse-temurin-21-alpine` | `verify`: [Job 151426970866](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/49222450581/job/151426970866) (`SUCCESS`, `7m45s`) · `docker-build`: [Job 151426970462](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/49222450581/job/151426970462) (`SUCCESS`, `1m9s`) |
| **`Frontend CI` (`QE-101` PR `#48`)** | `NotificationBell`, role routing, mobile admin nav, dark QR contrast, perspective slot + Playwright E2E + `docker-build` | `build-and-test`: [Job 151427330589](https://github.com/GMIOS25/QNU-Events-FE/actions/runs/49222563020/job/151427330589) (`SUCCESS`, `1m17s`) · `docker-build`: [Job 151427330227](https://github.com/GMIOS25/QNU-Events-FE/actions/runs/49222563020/job/151427330227) (`SUCCESS`, `22s`) |

---

## 4. Triển khai Live VPS Cutover & Kiểm chứng Thực tế (`01/01/2027` — `QE-228`)

- **Cặp phát hành:** `QNU-Events-BE` `main @ 21980d1` (Release PR [`#172`](https://github.com/GMIOS25/QNU-Events-BE/pull/172), hợp nhất `#166`–`#171`) + `QNU-Events-FE` `main @ 9c20bbf` (Release PR [`#80`](https://github.com/GMIOS25/QNU-Events-FE/pull/80), hợp nhất `#78`–`#79`).
- **Máy chủ đích:** VPS Ubuntu 24.04.1 (`160.250.247.19`, tên miền **`https://qnuevents.cuog-hub.me`** sau reverse proxy dùng chung `soa-traefik`; **KHÔNG reboot VPS**, `uptime 2 days, 3:01`, stack `soa-market` giữ nguyên **`18/18` healthy**).

| Hạng mục cắt chuyển VPS (`01/01/2027`) | Kết quả quan sát thực tế (`R1`, không in bí mật `R7`) |
|---|---|
| **Chuyển cấu hình VPS vào git (`deploy/vps/*`)** | Sao lưu bản legacy `/opt/qnu-events/{compose.vps-traefik.yaml,Caddyfile.vps}` → `/opt/qnu-events/legacy-backup-20270101/`; fast-forward BE `5e2a7df → 21980d1` & FE `d79ee68 → 9c20bbf`; tệp env thật tại `/opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging` (`600 root:root`). |
| **Lưu ý vận hành dịch vụ Compose sau `soa-traefik`** | `compose.staging.yaml` có khai báo service `caddy` (`80:80`, `443:443`) nên lệnh `up -d --build` không chỉ định service đã thử bật `qnu-events-staging-caddy-1` và fail bind `:80` (cổng do `soa-traefik` giữ, không ảnh hưởng). Đã dọn container dừng `qnu-events-staging-caddy-1` và 2 volume rỗng `caddy_{data,config}`; quy trình chuẩn cập nhật chỉ định tường minh **`postgres backend frontend qnu-events-edge`** (hoặc `--scale caddy=0`). |
| **Sức khỏe container & FE non-root `:8080`** | `4/4` container `qnu-events-staging` đạt `Up (healthy)`, `restarts = 0`. `frontend` chạy non-root `uid=101(nginx) gid=101(nginx)` trên cổng `8080` (`http://127.0.0.1:8080/healthz` → `ok`). Dung lượng đĩa `/`: `9.8G / 22G` (`48%`). |
| **Live HTTPS & Security Headers** | `https://qnuevents.cuog-hub.me/actuator/health/readiness` → `200 {"status":"UP"}`; `/` → `HTTP/2 200` đầy đủ `Strict-Transport-Security: max-age=31536000; includeSubDomains`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, CSP bao gồm `https://fonts.googleapis.com` & `https://fonts.gstatic.com`; `/api/v1/auth/me` → `401`; `http://qnuevents.cuog-hub.me/` → `301 https://qnuevents.cuog-hub.me/`. |
| **Cron `*/10` 2-store, Logrotate & Diễn tập Lần 3** | Cài crontab `root` `*/10 * * * *` 2-store (`evidence` + `evidence-archive`) + `/etc/logrotate.d/qnu-events-backup` (`logrotate -d` OK, `/var/log/qnu-events/` quyền `700`). Backup thực tế `20270101T130449Z` (`4s`, `db_dump_bytes = 1.089.654`) + restore không phá hủy `qnu_events_drill_20270101` (`8s`, `25/25` bảng, `SHA256SUMS` 2-store đạt; chi tiết tại [`restore-drill-record.md`](restore-drill-record.md) §8). |
| **Bật `APP_RETENTION_ENABLED=true` (`G9`)** | Cập nhật cờ trong `.env.staging`, recreate riêng `backend` (`up -d --no-deps backend`), `Started QnuEventsApplication in 22.627 seconds`, `healthy`, `restarts = 0`, `0` lỗi retention trong 60 dòng log cuối. |
| **Bật tường lửa `ufw` an toàn** | Pre-flight `ss -tlnp` xác nhận chỉ `22`, `80`, `443` lắng nghe ngoài loopback (`soa-*` chỉ `127.0.0.1`). Bật nguyên tử `allow 22/tcp, 80/tcp, 443/tcp`, `default deny incoming`, `default allow outgoing`, `default deny routed`. Xác minh ngay bằng phiên SSH mới (`SSH_AFTER_UFW_OK`, không reboot), `curl.exe` ngoài Internet (`readiness 200 UP`, `/ 200`, `/auth/me 401`, `HTTP 301`) và `soa-market` `18/18 healthy`. |

### 4.1. Kết quả Live Smoke E2E Read-only (`LIVE_READONLY=1`, `01/01/2027`)

Thực thi từ máy Windows cục bộ trên `QNU-Events-FE` `origin/main` (`9c20bbf`, giữ nguyên bản `e2e-live/smoke.live.spec.ts`, không tắt/giảm assertion theo `R1`/`R2`):

```bash
LIVE_READONLY=1 LIVE_BASE_URL=https://qnuevents.cuog-hub.me npm run e2e:live
```

- **Kết quả nguyên bản:** `1 failed, 4 skipped` (`4` ca full-mode skip theo đúng chế độ `LIVE_READONLY=1`; thời lượng `5.4s`).
- **Hạng mục ĐẠT (`PASS`):**
  - `GET /actuator/health/readiness` → `200 {"status":"UP"}`; `GET /api/v1/auth/me` (unauth) → `401`.
  - `GET /login` → `200` đầy đủ `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Strict-Transport-Security`, `Content-Security-Policy`; form đăng nhập render đủ (`QNU Events`, `loginId`, `password`, `Đăng nhập`), `pageErrors = []`, `serverErrors (5xx) = []`.
  - **Lỗi CSP Google Fonts đã được giải quyết hoàn toàn (`0` lỗi CSP)** sau BE PR `#171`.
- **Điểm mở hạ tầng bên ngoài còn giữ (`Q-AUTH-03`, `A-BKP-05`, `X02`):**
  1. **`Q-AUTH-03` (Google Cloud Console):** `assertHealthyTelemetry` bắt chính xác 2 lỗi console từ dịch vụ Google Identity Services bên ngoài trên `/login`: `Failed to load resource: the server responded with a status of 400 () (https://accounts.google.com/gsi/button?...)` và `[GSI_LOGGER]: The given origin is not allowed for the given client ID.` — cần chủ tài khoản Google Cloud Console thêm `https://qnuevents.cuog-hub.me` vào **Authorized JavaScript origins** của OAuth2 Web Client ID (không phải lỗi mã nguồn hay CSP).
  2. **`X02` (SMTP ngoài hệ thống — ĐÃ ĐÓNG LIVE `01/01/2027`):** Đã xác thực tên miền `qnuevents.cuog-hub.me` trên Resend (`ap-northeast-1`, 4 bản ghi DNS thêm trên Namecheap không chạm bản ghi cũ), nạp khóa API Sending-only qua `stdin` vào `.env.staging` (`600 root:root`, không in bí mật `R7`) và bật `APP_MAIL_PROVIDER=smtp` (xem §4.2).
  3. **`A-BKP-05` (Off-host backup bên thứ 3):** Hook `BACKUP_OFFHOST_HOOK` đã sẵn sàng trong `scripts/ops/backup.sh` (`QE-223`, PR `#169`), chờ cấp đích lưu trữ độc lập ngoài VPS.

### 4.2. Kích hoạt Resend SMTP live, kiểm tra qua đêm & chẩn đoán gốc rễ Google GIS (`01–02/01/2027`)

- **Resend SMTP live (`X02`, `01/01/2027`):**
  - Resend domain `qnuevents.cuog-hub.me` → **`Verified`** (region `ap-northeast-1`, Return-Path `send`). Đã thêm 4 bản ghi DNS trên Namecheap (`TXT resend._domainkey.qnuevents`, `CNAME rsend.qnuevents`, `CNAME send.qnuevents`, `TXT _dmarc`) — giữ nguyên toàn bộ bản ghi hiện hữu của `cuog-hub.me`, `qnuevents` và `soa-market`.
  - Tạo API key Sending-only (`qnu-events-staging-smtp`, chỉ cấp quyền gửi trên `qnuevents.cuog-hub.me`), ghi an toàn qua `stdin` vào `/opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging` (quyền `600 root:root`, độ dài `36`, **không in/commit bí mật `R7`**): `APP_MAIL_PROVIDER=smtp`, `APP_MAIL_FROM=no-reply@qnuevents.cuog-hub.me`, `SPRING_MAIL_HOST=smtp.resend.com`, `SPRING_MAIL_PORT=587`, `SPRING_MAIL_USERNAME=resend`, `SPRING_MAIL_SMTP_AUTH=true`, `SPRING_MAIL_STARTTLS_ENABLE=true`.
  - Recreate riêng `backend` (`Started QnuEventsApplication in 22.012 seconds`, `restarts=0`, `Up 14 hours (healthy)` tới `02/01/2027`); kiểm tra outbound STARTTLS `smtp.resend.com:587`: **`TLSv1.3, Cipher is TLS_AES_256_GCM_SHA384, Verify return code: 0 (ok)`**.
- **Độ ổn định VPS qua đêm (`02/01/2027`):**
  - `qnu-events-staging`: `backend` (`Up 14 hours (healthy)`), `frontend` (`Up 17 hours (healthy)`), `postgres` (`Up 2 days (healthy)`), `qnu-events-edge` healthy.
  - **`soa-market`:** `18/18` healthy (không gián đoạn); **`ufw`:** `active`; đĩa `/`: **`9.9G / 22G` (`48%`)**.
  - **Cron backup `*/10` 2-store:** Đã tích lũy **`96` bộ backup** (bộ mới nhất kiểm tra lúc `02/01/2027`: **`20270102T054001Z`**).
- **Chẩn đoán & sửa gốc rễ Google Identity Services (`Q-AUTH-03`, `02/01/2027`):**
  - Đã xác nhận `https://qnuevents.cuog-hub.me` đã lưu trong **Authorized JavaScript origins** trên Google Cloud Console và `GOOGLE_CLIENT_ID` khớp 100% giữa `.env.staging` VPS lẫn bundle JS frontend (`GOOGLE_ENV_MATCH=true`, `GOOGLE_FE_BUNDLE_MATCH=true`).
  - Lần chạy lại `LIVE_READONLY=1 e2e:live` sáng `02/01/2027` vẫn gặp `[GSI_LOGGER]: The given origin is not allowed for the given client ID.` (`400` từ `accounts.google.com/gsi/button`) dù đã qua >14 giờ → **nguyên nhân gốc:** header **`Referrer-Policy: no-referrer`** trên trang HTML SPA chặn trình duyệt gửi header `Origin`/`Referer` cho iframe nút Google GIS.
  - **Khắc phục:** Đổi `Referrer-Policy` riêng cho các route SPA sang **`strict-origin-when-cross-origin`** (chỉ gửi origin `https://qnuevents.cuog-hub.me`, tuyệt đối không lộ path/query/token) trên `deploy/staging/Caddyfile`, `deploy/vps/Caddyfile.vps`, `QNU-Events-FE/deploy/nginx.conf`, và `e2e-live/smoke.live.spec.ts`; giữ nguyên **`no-referrer`** trên `/api/*` và `/actuator/*`. Chờ merge + deploy bản sửa lên VPS để xác nhận `LIVE_READONLY=1 e2e:live` đạt `1 passed`.
