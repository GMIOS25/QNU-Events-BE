# Staging Stack (`QE-84` / `QE-170`)

Thư mục này chứa cấu hình dựng môi trường Staging khép kín TLS cho QNU-Events:
- `postgres` (`postgres:17-alpine`): mạng Docker `internal` riêng, **không** mở cổng `5432` ra ngoài.
- `backend`: ảnh runtime từ `Dockerfile` (user không đặc quyền `appuser`, `SPRING_PROFILES_ACTIVE=prod`, `SEED_DEMO_DATA=false`, `AUTH_COOKIE_SECURE=true`, gắn volume `evidence_staging_data` tại `/var/lib/qnu-events/evidence` và volume bền vững riêng `evidence_archive_staging_data` tại `/var/lib/qnu-events/evidence-archive` cho job retention `QE-47`, mặc định `APP_RETENTION_ENABLED=false`).
- `frontend`: ảnh Nginx từ `QNU-Events-FE/Dockerfile`.
- `caddy` (`caddy:2-alpine`): chấm dứt TLS 1.2+ (ACME Let's Encrypt tự động cho tên miền thật hoặc TLS cục bộ nếu `STAGING_DOMAIN` kết thúc bằng `.localhost`), redirect HTTP→HTTPS, thêm HSTS + security headers và proxy `/api/*` → `backend:8080`.

Xem hướng dẫn chi tiết từng bước tại [`docs/ops/clean-deployment-guide.md`](../../docs/ops/clean-deployment-guide.md).
