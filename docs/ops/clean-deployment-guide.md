# Hướng dẫn Triển khai Sạch Môi trường Mới (`QE-84` / `QE-171` — `OTH-OPS-001`)

> Tài liệu chuẩn hóa quy trình cài đặt từ đầu (**Clean Deployment**) trên máy chủ Linux sạch cho hệ thống **QNU-Events** (`QNU-Events-BE` + `QNU-Events-FE`) qua Docker Compose & Caddy TLS. Tuân thủ nghiêm `R6` (Flyway bất biến), `R7` (tách bí mật ngoài repo), `R9` (server verification).

---

## 1. Yêu cầu Hệ thống & Cổng Mạng

| Thành phần | Phiên bản tối thiểu | Ghi chú |
|---|---|---|
| **Docker Engine + Compose v2** | Docker `>= 24`, Compose `>= v2.20` | Chạy stack `postgres`, `backend`, `frontend`, `caddy` |
| **PostgreSQL** | `17-alpine` (hoặc PG 17 quản lý rời) | Chỉ kết nối qua mạng nội bộ Docker (`internal`), **cấm mở cổng `5432` ra Internet** |
| **Java / Node (nếu build không dùng Docker)** | Java `21` (Temurin), Node `24`, Maven Wrapper `./mvnw` | Dùng khi chạy test tích hợp hoặc build thuần |
| **Cổng Firewall công khai** | `80/TCP`, `443/TCP` | Cho Caddy cấp/gia hạn chứng chỉ ACME Let's Encrypt và chuyển hướng HTTP → HTTPS |

---

## 2. Chuẩn bị Mã nguồn & Khai báo Bí mật (`R7`)

1. Clone cả 2 kho mã nguồn cạnh nhau trên cùng thư mục gốc:
   ```bash
   mkdir -p /opt/qnu-events && cd /opt/qnu-events
   git clone --branch develop https://github.com/GMIOS25/QNU-Events-BE.git
   git clone --branch develop https://github.com/GMIOS25/QNU-Events-FE.git
   ```
2. Tạo tệp biến môi trường `.env.staging` (nằm **ngoài git**, quyền `chmod 600`) từ mẫu [`deploy/staging/.env.staging.example`](../../deploy/staging/.env.staging.example):
   ```bash
   cd /opt/qnu-events/QNU-Events-BE/deploy/staging
   cp .env.staging.example .env.staging
   chmod 600 .env.staging
   ```
3. Sinh các bí mật ngẫu nhiên tối thiểu `>= 32` byte (tuyệt đối không dùng lại giá trị dev trong `.env.example`):
   ```bash
   openssl rand -base64 48   # gán cho JWT_SECRET
   openssl rand -base64 48   # gán cho QR_SIGNING_SECRET
   openssl rand -base64 24   # gán cho DB_PASSWORD
   ```
4. Điền cấu hình môi trường bắt buộc trong `.env.staging`:
   - `STAGING_DOMAIN`: tên miền đã trỏ bản ghi DNS `A/AAAA` về IP máy chủ Staging (vd: `staging-events.qnu.edu.vn`).
   - `TLS_EMAIL`: email nhận cảnh báo chứng chỉ Let's Encrypt.
   - `CORS_ALLOWED_ORIGINS=https://<STAGING_DOMAIN>` (cấm `*` — `SecurityConfiguration` chặn khởi động nếu chứa `*`).
   - `APP_AUTH_CLIENT_BASE_URL=https://<STAGING_DOMAIN>`: địa chỉ frontend gốc để sinh liên kết kích hoạt tài khoản và đặt lại mật khẩu trên staging (bắt buộc khai báo, tránh rơi về `http://localhost:5173`).
   - `GOOGLE_CLIENT_ID`: OAuth2 Web Client ID cấu hình trên Google Cloud Console (`Q-AUTH-03`) với Authorized JavaScript Origin = `https://<STAGING_DOMAIN>`.
   - Kiểm tra cờ bảo mật Production/Staging:
     - `SEED_DEMO_DATA=false` *(bắt buộc tắt seed mật khẩu mẫu)*
     - `AUTH_COOKIE_SECURE=true` *(bắt buộc `Secure` qua HTTPS)*
     - `SPRINGDOC_API_DOCS_ENABLED=false` *(không mở Swagger UI công khai)*

---

## 3. Kiểm chứng Tự động trước khi Triển khai (`R5`)

Trước khi dựng container trên máy chủ hoặc khi cắt tag phát hành:
- **Backend:**
  ```bash
  bash ./mvnw -B -ntp -Pintegration verify   # Yêu cầu PostgreSQL 17 đang chạy
  ```
- **Frontend:**
  ```bash
  npm ci && npm run lint && npm run typecheck && npm run test -- --run && npm run build && npm run e2e
  ```

---

## 4. Khởi chạy Stack Staging TLS & Kiểm tra Sức khỏe

```bash
cd /opt/qnu-events/QNU-Events-BE/deploy/staging
docker compose --env-file .env.staging -f compose.staging.yaml build
docker compose --env-file .env.staging -f compose.staging.yaml up -d
```

Theo dõi khởi động và Flyway migrations (`V1__sprint1_core_schema.sql`, `V2__sprint2_core_extensions.sql`):
```bash
docker compose --env-file .env.staging -f compose.staging.yaml ps
docker compose --env-file .env.staging -f compose.staging.yaml logs -f backend caddy
```

### Checklist Smoke Test sau Triển khai
1. **TLS & Healthcheck:** `curl -fsS https://<STAGING_DOMAIN>/actuator/health` trả `{"status":"UP"}`; `http://` tự redirect `308` sang `https://`.
2. **Bảo mật Header:** Xác nhận response chứa `Strict-Transport-Security`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`.
3. **Private Docs & DB:** `curl -i https://<STAGING_DOMAIN>/v3/api-docs` trả `401` (không mở công khai); kiểm tra `ss -tulpn` cổng `5432` không lắng nghe ở giao diện mạng ngoài.
4. **Cấp tài khoản quản trị đầu tiên:** Tạo tài khoản `SYSTEM_ADMIN` khởi tạo trực tiếp qua quy trình quản trị bảo mật (không bật `SEED_DEMO_DATA`), sau đó import Khoa/Ngành/CTĐT/Lớp và danh sách Sinh viên qua `/admin/imports`.
5. **Thử Google OAuth (`QE-74`):** Đăng nhập thử bằng email thuộc `APP_GOOGLE_ALLOWED_DOMAINS=st.qnu.edu.vn,qnu.edu.vn` và kiểm tra tài khoản Gmail cá nhân bị chặn `403 OAUTH_DOMAIN_NOT_ALLOWED`.

---

## 5. Sao lưu & Khôi phục Nhanh (Rollback)

- **Sao lưu DB & Minh chứng trước mỗi đợt nâng cấp** (và định kỳ `15` phút qua cron) bằng script có kiểm chứng đọc lại — chi tiết, khôi phục và quay lui xem [`backup-restore-runbook.md`](backup-restore-runbook.md):
  ```bash
  COMPOSE_FILE=deploy/staging/compose.staging.yaml COMPOSE_ENV_FILE=deploy/staging/.env.staging \
    EVIDENCE_VOLUME=qnu-events-staging_evidence_staging_data BACKUP_ROOT=/var/backups/qnu-events \
    scripts/ops/backup.sh
  ```
- **Sao lưu kho archive minh chứng (`QE-47` / `A-RET-04`):** Trước khi đặt `APP_RETENTION_ENABLED=true` trên `.env.staging`, xác nhận volume `qnu-events-staging_evidence_archive_staging_data` đã mount vào `/var/lib/qnu-events/evidence-archive` và đưa volume này vào phạm vi sao lưu định kỳ (cùng bản sao off-host) bên cạnh `qnu-events-staging_evidence_staging_data`.
- **Rollback phiên bản ứng dụng:** Checkout lại commit/tag ổn định trước đó trên `BE`/`FE`, chạy `docker compose ... up -d --build` (lưu ý chỉ rollback DB từ bản dump nếu có migration mới, tuân thủ `R6`).
