# Hướng dẫn Triển khai Sạch Môi trường Mới & VPS Live (`QE-84` / `QE-171` / `QE-223` / `QE-227` / `QE-228` — `OTH-OPS-001`)

> Tài liệu chuẩn hóa quy trình cài đặt từ đầu (**Clean Deployment**) trên máy chủ Linux sạch và triển khai vận hành thực tế tại **`https://qnuevents.cuog-hub.me`** cho hệ thống **QNU-Events** (`QNU-Events-BE` + `QNU-Events-FE`). Tuân thủ nghiêm `R6` (Flyway `V1`/`V2` bất biến), `R7` (tách bí mật ngoài repo), `R9` (server verification).

---

## 1. Yêu cầu Hệ thống, Kiến trúc Topo & Cổng Mạng

Hệ thống hỗ trợ **2 topo triển khai** dùng chung file gốc `deploy/staging/compose.staging.yaml`:
1. **Standalone Staging TLS:** Dùng `deploy/staging/compose.staging.yaml` + `deploy/staging/Caddyfile`; service `caddy` giữ trực tiếp cổng `80/443`, tự cấp/gia hạn Let's Encrypt và chuyển hướng `HTTP → HTTPS 308`.
2. **Live VPS dùng chung Traefik (`https://qnuevents.cuog-hub.me`):** Dùng file gốc kết hợp overlay đã quản lý phiên bản trong git **`deploy/vps/compose.vps-traefik.yaml`** + **`deploy/vps/Caddyfile.vps`**. Container `qnu-events-edge` (Caddy 2, `auto_https off`) chạy nội bộ cổng `:8080` và nối vào mạng ngoài `soa-net`; reverse proxy dùng chung **`soa-traefik`** giữ cổng `80/443`, kết thúc TLS Let's Encrypt và chuyển hướng **`HTTP → HTTPS 301`**.

| Thành phần | Phiên bản / Cấu hình chuẩn | Ghi chú |
|---|---|---|
| **Docker Engine + Compose v2** | Docker `>= 24`, Compose `>= v2.20` | Chạy `postgres`, `backend`, `frontend`, `caddy` (hoặc `qnu-events-edge` trên VPS Traefik) |
| **PostgreSQL** | `postgres:17-alpine` (pin SHA256) | Chỉ kết nối qua mạng nội bộ Docker (`internal`), **cấm mở cổng `5432` ra Internet** |
| **Frontend Container (`QE-227`)** | `nginxinc/nginx-unprivileged:1.30-alpine` (pin SHA256, `nginx>=1.30.9-r0`, non-root `uid 101`) | Lắng nghe cổng **`8080`**, healthcheck `http://127.0.0.1:8080/healthz`, Caddy proxy `reverse_proxy frontend:8080` |
| **Java / Node (nếu build không dùng Docker)** | Java `21` (Temurin), Spring Boot `4.1.4`, Node `24` | Dùng khi chạy test tích hợp hoặc build thuần |
| **Cổng Firewall công khai (`ufw`)** | `22/TCP`, `80/TCP`, `443/TCP` | Kiểm tra `ss -tlnp` trước khi bật `ufw`; không publish cổng nội bộ (`5432`, `8080`) ra `0.0.0.0` |

---

## 2. Chuẩn bị Mã nguồn & Khai báo Bí mật (`R7`)

1. Clone cả 2 kho mã nguồn cạnh nhau trên cùng thư mục gốc (dùng nhánh `main` cho phát hành ổn định):
   ```bash
   mkdir -p /opt/qnu-events && cd /opt/qnu-events
   git clone --branch main https://github.com/GMIOS25/QNU-Events-BE.git
   git clone --branch main https://github.com/GMIOS25/QNU-Events-FE.git
   ```
2. Tạo tệp biến môi trường `/opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging` (nằm **ngoài git**, quyền `chmod 600`) từ mẫu [`deploy/staging/.env.staging.example`](../../deploy/staging/.env.staging.example):
   ```bash
   cp /opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging.example /opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging
   chmod 600 /opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging
   ```
3. Sinh các bí mật ngẫu nhiên tối thiểu `>= 32` byte (tuyệt đối không dùng lại giá trị dev hoặc giữ `CHANGE_ME` — backend sẽ **fail-fast** từ chối khởi động):
   ```bash
   openssl rand -base64 48   # gán cho JWT_SECRET
   openssl rand -base64 48   # gán cho QR_SIGNING_SECRET
   openssl rand -base64 24   # gán cho DB_PASSWORD
   ```
4. Điền cấu hình môi trường bắt buộc trong `.env.staging`:
   - `STAGING_DOMAIN`: tên miền đã trỏ bản ghi DNS `A/AAAA` về IP máy chủ (trên VPS live: `qnuevents.cuog-hub.me`).
   - `TLS_EMAIL`: email nhận cảnh báo chứng chỉ Let's Encrypt (dùng ở chế độ Standalone Caddy).
   - `CORS_ALLOWED_ORIGINS=https://<STAGING_DOMAIN>` (cấm `*` — `SecurityConfiguration` chặn khởi động nếu chứa `*`).
   - `APP_AUTH_CLIENT_BASE_URL=https://<STAGING_DOMAIN>`: địa chỉ frontend gốc để sinh liên kết kích hoạt tài khoản và đặt lại mật khẩu (bắt buộc khai báo, tránh rơi về `http://localhost:5173`).
   - `GOOGLE_CLIENT_ID`: OAuth2 Web Client ID cấu hình trên Google Cloud Console (`Q-AUTH-03`) với Authorized JavaScript Origin = `https://<STAGING_DOMAIN>`.
   - **Cấu hình gửi Email (`APP_MAIL_PROVIDER=file|smtp`, `QE-225` / `X02`):**
     - Mặc định trong repo là `APP_MAIL_PROVIDER=file` (`FileEmailSender`, ghi `.eml` nội bộ cho môi trường dev).
     - **Trên VPS live `qnuevents.cuog-hub.me` (`01/01/2027`):** Đã kích hoạt **`APP_MAIL_PROVIDER=smtp`** qua **Resend** (`APP_MAIL_FROM=no-reply@qnuevents.cuog-hub.me`, `SPRING_MAIL_HOST=smtp.resend.com`, `SPRING_MAIL_PORT=587`, `SPRING_MAIL_USERNAME=resend`, `SPRING_MAIL_SMTP_AUTH=true`, `SPRING_MAIL_STARTTLS_ENABLE=true`; tên miền `qnuevents.cuog-hub.me` đã `Verified` tại `ap-northeast-1` với 4 bản ghi DNS trên Namecheap; API key Sending-only lưu riêng trong `.env.staging` quyền `600 root:root`, không in/commit bí mật `R7`).
   - Kiểm tra cờ bảo mật Production/Staging:
     - `SEED_DEMO_DATA=false` *(bắt buộc tắt seed mật khẩu mẫu)*
     - `AUTH_COOKIE_SECURE=true` *(bắt buộc `Secure` qua HTTPS)*
     - `SERVER_FORWARD_HEADERS_STRATEGY=native` *(nhận đúng IP client sau Traefik/Caddy cho rate-limiter)*
     - `SPRINGDOC_API_DOCS_ENABLED=false` *(không mở Swagger UI / OpenAPI JSON công khai)*
     - `APP_RETENTION_ENABLED`: chỉ đặt `true` sau khi xác nhận volume `evidence_archive_staging_data` đã mount và cron backup 2-store đã hoạt động.

---

## 3. Kiểm chứng Tự động trước khi Triển khai (`R5`)

Trước khi dựng container trên máy chủ hoặc khi cắt phát hành `develop → main`:
- **Backend:**
  ```bash
  bash ./mvnw -B -ntp -Pintegration verify   # Yêu cầu PostgreSQL 17 đang chạy
  ```
- **Frontend:**
  ```bash
  npm ci && npm run lint && npm run typecheck && npm run test -- --run && npm run build && npm run e2e
  ```

---

## 4. Khởi chạy Stack & Kiểm tra Sức khỏe

### 4.1. Topo Live VPS dùng chung Traefik (`qnuevents.cuog-hub.me`)
Sử dụng cặp cấu hình đã kiểm soát phiên bản **`deploy/vps/compose.vps-traefik.yaml`** và **`deploy/vps/Caddyfile.vps`** (tệp env thật trên VPS `160.250.247.19` đặt tại `/opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging`, quyền `600 root:root`):

```bash
cd /opt/qnu-events/QNU-Events-BE
docker compose \
  -f deploy/staging/compose.staging.yaml \
  -f deploy/vps/compose.vps-traefik.yaml \
  --env-file /opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging \
  up -d --build postgres backend frontend qnu-events-edge
```

> [!IMPORTANT]
> **Bắt buộc chỉ định tường minh danh sách service `postgres backend frontend qnu-events-edge` (hoặc thêm `--scale caddy=0`):** Do file gốc `deploy/staging/compose.staging.yaml` khai báo service `caddy` gắn cổng `80:80` và `443:443`, nếu chạy `up -d --build` không lọc service thì Docker Compose sẽ cố dựng container `caddy` độc lập và đụng cổng `:80` mà `soa-traefik` đang nắm giữ. Trên máy chủ dùng chung **không reboot VPS** và không chỉnh sửa stack khác trên `soa-net`.

### 4.2. Topo Standalone Staging TLS (máy chủ riêng giữ cổng `80/443`)
```bash
cd /opt/qnu-events/QNU-Events-BE/deploy/staging
docker compose --env-file /opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging -f compose.staging.yaml up -d --build
```

Theo dõi khởi động và Flyway migrations (`V1__sprint1_core_schema.sql`, `V2__sprint2_core_extensions.sql`):
```bash
docker compose -f deploy/staging/compose.staging.yaml -f deploy/vps/compose.vps-traefik.yaml --env-file /opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging ps
docker compose -f deploy/staging/compose.staging.yaml -f deploy/vps/compose.vps-traefik.yaml --env-file /opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging logs -f backend qnu-events-edge
```

### 4.3. Checklist Smoke Test sau Triển khai
1. **TLS & Healthcheck:**
   - `curl -fsS https://<STAGING_DOMAIN>/actuator/health/readiness` trả `200` `{"status":"UP"}`.
   - `curl -I http://<STAGING_DOMAIN>/` chuyển hướng sang `https://` (**`301`** sau `soa-traefik` trên VPS live, hoặc **`308`** ở topo Standalone Caddy).
2. **Bảo mật Header & CSP:** Xác nhận response chứa `Strict-Transport-Security`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, **`Referrer-Policy: no-referrer` trên `/api/*` & `/actuator/*`** và **`Referrer-Policy: strict-origin-when-cross-origin` trên route HTML SPA** (chỉ gửi origin để Google Identity Services xác thực Authorized JavaScript origin, không lộ path/query/token), cùng `Content-Security-Policy` cho phép Google GIS (`https://accounts.google.com/gsi/*`) và Google Fonts (`https://fonts.googleapis.com`, `https://fonts.gstatic.com`).
3. **Private Docs & Cô lập cổng DB:**
   - Khi `SPRINGDOC_API_DOCS_ENABLED=false`, `Caddyfile` / `Caddyfile.vps` chỉ chuyển `/api/*` và `/actuator/health*` vào `backend:8080`, còn `/v3/api-docs` rơi vào nhánh SPA `frontend:8080` và trả **`200 text/html`** (`index.html`, **không** trả `application/json` OpenAPI spec hay Swagger UI; gọi trực tiếp `backend:8080/v3/api-docs` trong mạng nội bộ bị chặn `401`).
   - Kiểm tra `ss -tlnp` xác nhận cổng `5432` (PostgreSQL) và `8080` (backend/frontend/edge) **không** lắng nghe trên giao diện mạng công khai.
4. **Live Read-only Smoke E2E (`QE-227`):** Từ máy kiểm chứng (`QNU-Events-FE`), chạy:
   ```bash
   LIVE_READONLY=1 LIVE_BASE_URL=https://qnuevents.cuog-hub.me npm run e2e:live
   ```
   *(Lưu ý: bài test kiểm tra không có bất kỳ lỗi console trình duyệt nào — cần đăng ký `https://qnuevents.cuog-hub.me` trong **Authorized JavaScript origins** của Google Cloud Console (`Q-AUTH-03`) để tránh cảnh báo `[GSI_LOGGER]: The given origin is not allowed for the given client ID.` trên `/login`.)*
5. **Cấp tài khoản quản trị đầu tiên & Google OAuth (`QE-74`):** Tạo tài khoản `SYSTEM_ADMIN` qua quy trình bảo mật (không bật `SEED_DEMO_DATA`), import danh mục/sinh viên qua `/admin/imports`, và kiểm thử đăng nhập Google với email `@st.qnu.edu.vn` / `@qnu.edu.vn` (email Gmail cá nhân bị chặn `403 OAUTH_DOMAIN_NOT_ALLOWED`).

---

## 5. Sao lưu 2-Store, Hook Off-Host & Khôi phục Nhanh (Rollback)

- **Sao lưu DB + 2 kho Minh chứng (`evidence` + `evidence-archive`, `QE-223` / `F7`)** trước mỗi đợt nâng cấp và tự động mỗi **`10` phút** qua cron (`*/10 * * * *`, xem [`scripts/ops/backup.cron.example`](../../scripts/ops/backup.cron.example) và [`backup-restore-runbook.md`](backup-restore-runbook.md)):
  ```bash
  cd /opt/qnu-events/QNU-Events-BE
  COMPOSE_FILE=deploy/staging/compose.staging.yaml \
  COMPOSE_EXTRA_FILES=deploy/vps/compose.vps-traefik.yaml \
  COMPOSE_ENV_FILE=/opt/qnu-events/QNU-Events-BE/deploy/staging/.env.staging \
  EVIDENCE_VOLUME=qnu-events-staging_evidence_staging_data \
  EVIDENCE_ARCHIVE_VOLUME=qnu-events-staging_evidence_archive_staging_data \
  BACKUP_ROOT=/var/backups/qnu-events \
  KEEP_DAYS=7 \
  scripts/ops/backup.sh
  ```
  - Mỗi bộ sao lưu (`sets/<stamp>/`) chứa `db.dump`, `evidence.manifest`, `evidence-archive.manifest` và tệp kiểm toàn vẹn `SHA256SUMS`; `restore.sh` hỗ trợ `--evidence-archive-dir` / `--evidence-archive-volume` và tương thích ngược với bộ sao lưu 1-store cũ.
- **Hook sao lưu ngoài máy chủ (`BACKUP_OFFHOST_HOOK`):** Sau khi bộ sao lưu cục bộ ghi xong `BACKUP_OK`, nếu biến `BACKUP_OFFHOST_HOOK` được khai báo (vd. script `rclone` hoặc `rsync` sang kho phụ ngoài VPS), `backup.sh` tự động gọi `"$BACKUP_OFFHOST_HOOK" "$BACKUP_ROOT/sets/$STAMP" "$BACKUP_ROOT"`. Mặc định để trống = no-op; đặt `BACKUP_OFFHOST_STRICT=1` nếu muốn cron báo mã lỗi khác `0` khi hook thất bại (bộ sao lưu cục bộ đã hợp lệ tuyệt đối không bị xóa).
- **Bật Retention 150 ngày (`QE-47` / `A-RET-04`):** Chỉ bật `APP_RETENTION_ENABLED=true` sau khi xác nhận `evidence_archive_staging_data` đã mount vào `/var/lib/qnu-events/evidence-archive` và đã chạy thành công ít nhất một chu kỳ backup + restore drill 2-store.
- **Rollback phiên bản ứng dụng:** Checkout lại commit/tag ổn định trước đó trên `BE`/`FE`, chạy `docker compose ... up -d --build` (chỉ khôi phục DB từ `db.dump` khi cần quay lui dữ liệu, tuân thủ `R6`).
