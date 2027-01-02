# QNU Events Backend

Backend Spring Boot cho hệ thống quản lý đăng ký và xác thực tham gia hoạt động sinh viên Trường Đại học Quy Nhơn, xây dựng theo [Proposal v2](docs/spec/QNU_Event_Participation_Management_Project_Proposal_v2.docx) và [Đặc tả SRS v1.2](docs/spec/QNU_Event_SRS.docx).

Trên nhánh `develop` / `main` hiện tại đã hoàn thiện đầy đủ toàn bộ chức năng **Sprint 1 → Sprint 4 (Release Hardening & Go-Live)**:
- **Schema bất biến `V1` + `V2` (21 bảng, 0 `V3` — `R6`):** `V1__sprint1_core_schema.sql` & `V2__sprint2_core_extensions.sql`.
- **RBAC 5 vai trò & Xác thực mạnh:** `STUDENT`, `CLASS_REPRESENTATIVE`, `CVHT`, `EVENT_OWNER`, `SYSTEM_ADMIN` (**23 `@RestController` / 81 REST endpoints**, `RoleMatrixTest` **`488`** tests), JWT HS256 + `auth_session` revocation + Refresh Token cookie `HttpOnly; Secure; SameSite=Lax`, khóa brute-force 5 lần sai + IP rate limit, Google OAuth2/OIDC theo allowlist domain QNU, kích hoạt & đặt lại mật khẩu 1 lần (`MustChangePasswordFilter`).
- **Nghiệp vụ cốt lõi đầy đủ:** Vòng đời sự kiện (`DRAFT`/`PUBLISHED`/`CANCELLED`, lịch theo vai trò, danh sách người tham gia kèm cảnh báo GPS cho `EVENT_OWNER`), đăng ký giữ suất theo tầng `event_pools` + `WAITING_LIST` FIFO + hủy/tự động đôn chỗ + chế tài No-show 7 ngày + gỡ chế tài, điểm danh Dynamic QR HMAC-SHA256 / GPS Haversine / Evidence / Proxy / Offline Store-and-Forward 24h, duyệt minh chứng BCS theo lớp + proxy tải ảnh riêng tư + retention 150 ngày 2-store, khiếu nại 2 vòng (`CVHT` Vòng 1 → `EVENT_OWNER` Vòng 2 & tuyến thẳng `NO_SHOW_WAIVER`), Transactional Outbox + in-app notifications, import/export CSV/XLSX danh mục học thuật / sinh viên / báo cáo điểm danh, và `audit_logs` bất biến kèm tra cứu chỉ-đọc cho `SYSTEM_ADMIN`.
- **Tóm tắt Sprint 4 — Release Hardening & Go-Live (`QE-223` → `QE-228`):**
  - `QE-223` (BE PR `#169`): Backup/restore 2-store (`evidence` + `evidence-archive`, đóng `F7`), `BACKUP_OFFHOST_HOOK`, `COMPOSE_EXTRA_FILES`, đưa `deploy/vps/{compose.vps-traefik.yaml,Caddyfile.vps}` vào git.
  - `QE-224` (BE PR `#170`): Thu hẹp vùng găng khóa `events FOR UPDATE` cho cả nhánh có pool và không pool bằng PostgreSQL writable CTE nguyên tử; đo lại JMeter Plan `02` nguyên bản đạt **`p95 = 709 ms`** (`< 2,000 ms`, nhanh hơn `2.82×` so với mốc `2,002 ms`), `p99 = 721 ms`, `0%` lỗi kỹ thuật, `0` overbooking (đóng `G6`).
  - `QE-225` (BE PR `#168`): Cài đặt `SmtpEmailSender` thật (`spring-boot-starter-mail`, UTF-8 MIME, fail-fast config, không rò token/URL vào log), giữ mặc định `APP_MAIL_PROVIDER=file` (`FileEmailSender`, đóng `X02`).
  - `QE-226` (BE PR `#167` + FE PR `#79`): Thêm `GET /api/v1/review/evidences/events` (sửa `403` cho BCS thuần), expose GPS `suspiciousFlag` chỉ cho `EVENT_OWNER` trên `/events/{id}/participants`, thêm `GET /api/v1/owner/restrictions`, regression test `EventEditIT`, và chạy xanh full-mode `e2e:live` `5/5 PASS`.
  - `QE-227` (FE PR `#78` + BE PR `#171`): Hardening FE Docker non-root (`nginxinc/nginx-unprivileged`, cổng `8080`, SHA256 digest, Trivy CI) + Playwright `e2e-live/` + đồng bộ `compose.staging.yaml` / `Caddyfile` / `Caddyfile.vps` cổng `8080` và Google Fonts CSP.
  - `QE-228`: Đồng bộ tài liệu/RBAC/Jira và triển khai live lên VPS `https://qnuevents.cuog-hub.me`.

## Stack và dependency

| Thành phần | Mục đích |
| --- | --- |
| Java 21, **Spring Boot `4.1.4`**, Maven Wrapper | Runtime và build thống nhất |
| Spring MVC, Validation | REST API và kiểm tra dữ liệu đầu vào |
| Spring Data JPA, **PostgreSQL 17** | Giao dịch, khóa quota và ràng buộc dữ liệu (`ddl-auto: validate`) |
| Spring Security, OAuth2 Client, Resource Server | RBAC 5 vai trò, phát hành/xác thực JWT HS256 (`SignedJWT`/`MACSigner` Nimbus JOSE + `NimbusJwtDecoder`) và Google OAuth2/OIDC |
| Spring Mail (`spring-boot-starter-mail`) | Gửi email kích hoạt/đặt lại mật khẩu qua `APP_MAIL_PROVIDER=file` (mặc định, ghi `.eml` dev) hoặc `smtp` (`SmtpEmailSender` UTF-8, fail-fast) |
| Flyway + PostgreSQL module | Quản lý migration SQL bất biến (`V1__sprint1_core_schema.sql`, `V2__sprint2_core_extensions.sql`) |
| springdoc `3.2.0` | OpenAPI 3 và Swagger UI (mặc định tắt ngoài profile `dev`, hỗ trợ Bearer JWT) |
| Apache Commons CSV `1.14.1`, Apache POI `6.0.0` | Import/export CSV và Excel (`SXSSFWorkbook`) chống Formula Injection |
| ZXing `3.5.4` | Hỗ trợ QR; token QR động `qr1` ký/xác thực bằng HMAC-SHA256 (`QrTokenService`) |
| Actuator, DevTools | Health probes (`/actuator/health/readiness`, `show-details: never`) và hỗ trợ phát triển |
| Spring Boot Test, Spring Security Test, JMeter `5.6.3` | JUnit 5, MockMvc, Integration Tests trên PostgreSQL 17 và bộ tải cao P1/P2/P3 |

Kiến trúc duy trì **Modular Monolith** trên PostgreSQL 17 (không Redis/Kafka cho MVP ~3.000 SV). Lưu trữ minh chứng (`evidence/`) chuẩn hóa qua cổng `EvidenceStoragePort` với adapter **Local Private Filesystem** ngoài web root (phục vụ qua BE kiểm soát RBAC/scope + `Cache-Control: private, no-store`, retention 150 ngày kèm kho archive riêng).

## API và Phân quyền (23 `@RestController` / 81 REST endpoints)

Mọi response lỗi trả về `ApiError` JSON chuẩn (`code`, `message`, `details`, `traceId`, `timestamp`) qua `GlobalExceptionHandler`, `AuthenticationEntryPoint` và `AccessDeniedHandler`. Toàn bộ đường dẫn ngoài danh sách cho phép bị từ chối bởi `anyRequest().denyAll()` trong [`SecurityConfiguration.java`](src/main/java/vn/edu/qnu/events/config/SecurityConfiguration.java).

| Nhóm API | Số endpoint | Quyền chính |
| --- | ---: | --- |
| Auth & Credential Lifecycle (`/api/v1/auth/*`) | 10 | Public (`login`, `google`, `refresh`, `forgot-password`, `reset-password`, `activate`) & Authenticated (`logout`, `logout-all`, `me`, `change-password`) |
| Notifications & Activity Categories (`/api/v1/me/notifications*`, `/activity-categories`) | 4 | Authenticated (tất cả 5 vai trò) |
| Events, Calendar, QR, Participants, Exports & Classes (`/api/v1/events*`, `/exports/*`, `/classes`) | 16 | `EVENT_OWNER` (CRUD/publish/state/cancel/delete/qr/participants), `STUDENT` (`GET /events`, `/events/{id}`, `/events/calendar`), `CVHT` (`GET /events/calendar`), `SYSTEM_ADMIN` (export & lookup) |
| Admin Users, Class Assignments, Imports & Audit Logs (`/api/v1/admin/*`) | 26 | `SYSTEM_ADMIN` |
| Student Registrations, Attendance & History (`/events/{id}/registrations*`, `/attendance/*`, `/me/history`) | 10 | `STUDENT` |
| Evidence Review & Private File Proxy (`/api/v1/review/evidences*`) | 5 | `CLASS_REPRESENTATIVE` (queue, `/events` filter, approve, reject); `/file` cho `STUDENT`/`CLASS_REPRESENTATIVE`/`CVHT`/`EVENT_OWNER` (`SYSTEM_ADMIN` bị `403`) |
| Appeals 2 vòng & `NO_SHOW_WAIVER` (`/events/{id}/appeals`, `/appeals/*`, `/me\|advisor\|owner/appeals*`) | 7 | `STUDENT` (nộp/escalate/xem), `CVHT` (Vòng 1), `EVENT_OWNER` (Vòng 2 & `NO_SHOW_WAIVER`) |
| No-show Restrictions (`/me/restrictions`, `/owner/restrictions`, `/restrictions/{id}/lift`) | 3 | `STUDENT` (xem cá nhân), `EVENT_OWNER` (xem hàng chờ & gỡ chế tài sự kiện sở hữu) |

Chi tiết hợp đồng và ma trận đủ 81 endpoint xem tại:
- [docs/architecture/rbac-5-role-access-policy.md](docs/architecture/rbac-5-role-access-policy.md)
- [docs/api/sprint2-contract.md](docs/api/sprint2-contract.md) & [docs/api/error-codes.md](docs/api/error-codes.md)
- [docs/security/sprint2-role-negative-checklist.md](docs/security/sprint2-role-negative-checklist.md)

## Chạy local với PostgreSQL Compose

Cần JDK 21 trở lên và Docker Desktop đang chạy. Maven được Wrapper tải tự động.

`compose.yaml` khởi tạo service `postgres` (`postgres:17-alpine`, project `qnu-events`, DB `${DB_NAME:-qnu_events}`, user `${DB_USERNAME:-qnu_events}`, mật khẩu `${DB_PASSWORD:-qnu_events_dev}`, bind `127.0.0.1:${DB_PORT:-5432}:5432`).

PowerShell:

```powershell
Copy-Item .env.example .env
docker compose up -d --wait postgres
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev"
```

Linux/macOS:

```bash
cp .env.example .env
docker compose up -d --wait postgres
bash ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Hoặc mở [workspace VS Code](QNU-Events-BE.code-workspace), chọn **Terminal → Run Task → Spring Boot: Run (dev)** sau khi PostgreSQL sẵn sàng.

- Health: `http://localhost:8080/actuator/health`
- Swagger (profile `dev`): `http://localhost:8080/swagger-ui/index.html`
- OpenAPI JSON (profile `dev`): `http://localhost:8080/v3/api-docs`
- Database: `localhost:5432/qnu_events` (`QR_EPOCH_SECONDS=10`, `QR_GRACE_PERIOD_SECONDS=3`, `APP_MAIL_PROVIDER=file`).

### Dữ liệu mẫu, Bộ dữ liệu QA & Reset demo (`dev` / `demo`)

Khi chạy với profile `dev` hoặc `demo` (`SEED_DEMO_DATA=true`), `DemoDataSeeder` tự động nạp idempotent:
- Lớp: `K49CNTT1`, `K49CNTT2`
- Tài khoản (mật khẩu mặc định `${DEMO_PASSWORD:Demo@12345}`, băm BCrypt): `owner01`, `owner02` (`EVENT_OWNER`), `sv001`, `sv002` (`STUDENT`, `K49CNTT1`), `sv003` (`STUDENT`, `K49CNTT2`), `admin01` (`SYSTEM_ADMIN`), `cvht01` (`CVHT`, `K49CNTT1`).

Để nạp bộ dữ liệu QA tổng hợp đầy đủ 5 vai trò (gồm `CLASS_REPRESENTATIVE`, `bcs_class_assignment`, `advisor_class_assignment`, `3,113` SV tổng hợp và `41,963` bản ghi vận hành — phục vụ JMeter & FE `e2e:live` full-mode):

```powershell
.\scripts\load-qa-dataset.ps1
```

Để xóa sạch dữ liệu giao dịch (`attendances`, `attendance_attempts`, `registrations`, `event_audience`, `events`, `audit_logs`) mà vẫn giữ tài khoản và lớp học demo:
- Windows: `scripts\reset-demo-data.bat`
- Linux/macOS: `bash scripts/reset-demo-data.sh`

`.env` được Spring đọc như file Java properties: viết `KEY=value`, không đặt dấu nháy quanh giá trị. Biến môi trường hệ điều hành được ưu tiên hơn `.env`. Nếu volume PostgreSQL đã khởi tạo trước đó, sửa `.env` sẽ không tự đổi user/password/database trong volume hiện có.

## GitHub Codespaces

Cấu hình nằm trong [.devcontainer/devcontainer.json](.devcontainer/devcontainer.json).

1. Đưa các thay đổi lên branch của repository GitHub.
2. Mở repository → **Code → Codespaces → Create codespace on branch**.
3. Container tự cài Java 21, kéo PostgreSQL, tải Maven và chạy build.
4. Trong terminal chạy `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`, mở port **8080** ở chế độ **Private**.

## Kiểm tra & Trạng thái CI (Xác minh thực tế `R1`)

Số liệu kiểm thử xác minh trên nhánh `develop` (GitHub Actions BE CI runs [`53123886806`](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/53123886806) / [`53132612699`](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/53132612699), PostgreSQL 17 sạch, `0` lỗi, `0` skipped, `0 @Disabled`):
- **Unit tests:** **`1,252` tests** (bao gồm `RoleMatrixTest` **`488` tests** = `81` endpoint × `6` trạng thái + `2` guard cấu trúc, `SmtpEmailSenderTest`, `StagingDeploymentConfigTest`, v.v.)
- **Integration tests (`-Pintegration`):** **`631` tests** trên PostgreSQL 17 (tổng cộng **`1,883` tests**).

```powershell
# Chạy toàn bộ Unit tests (không cần PostgreSQL)
.\mvnw.cmd -B -ntp verify

# Chạy toàn bộ Unit + Integration tests (yêu cầu PostgreSQL 17 đang chạy)
docker compose up -d --wait postgres
.\mvnw.cmd -B -ntp verify -Pintegration
```

Trên Linux/macOS/Codespaces thay `.\mvnw.cmd` bằng `bash ./mvnw`. CI (`.github/workflows/ci.yml`) chạy `bash ./mvnw -B -ntp -Pintegration verify` với `postgres:17-alpine` và quét bảo mật image Docker bằng Trivy (`CRITICAL,HIGH`, `ignore-unfixed: true`). JAR đóng gói tạo tại `target/qnu-events-0.0.1-SNAPSHOT.jar`.

## Cấu trúc

```text
src/main/java/vn/edu/qnu/events/
  admin/          Quản trị tài khoản/vai trò, liên kết kích hoạt/đặt lại mật khẩu, phân công BCS/CVHT, danh mục khoa
  appeal/         Khiếu nại 2 vòng (CVHT Vòng 1, EVENT_OWNER Vòng 2 & tuyến thẳng NO_SHOW_WAIVER)
  attendance/     QrTokenService, điểm danh Dynamic QR, GPS Haversine, Proxy, Offline Store-and-Forward 24h
  audit/          AuditLog, AuditService (append-only cùng trigger DB) & tra cứu audit chỉ-đọc cho SYSTEM_ADMIN
  auth/           Login/logout/refresh/me, Google OAuth2/OIDC, đổi/quên/kích hoạt mật khẩu, rate-limit, DemoDataSeeder
  common/         ApiError, ApiException, ErrorCode, CurrentUser, GlobalExceptionHandler
  config/         SecurityConfiguration, ClockConfiguration, OpenApiConfiguration
  event/          Event CRUD, preview/publish/state/cancel/delete, lịch theo vai trò, danh sách người tham gia (+ GPS warning)
  evidence/       EvidenceStoragePort (LocalPrivateFs), upload/proxy/duyệt minh chứng BCS, job retention 150 ngày 2-store
  importer/       Import CSV/XLSX danh mục học thuật & sinh viên; importer/export/ xuất CSV/XLSX điểm danh
  mail/           EmailSender, FileEmailSender (mặc định APP_MAIL_PROVIDER=file), SmtpEmailSender (APP_MAIL_PROVIDER=smtp)
  notification/   Thông báo in-app (`NotificationOutboxHandler`, `/api/v1/me/notifications*`)
  outbox/         Transactional Outbox (`OutboxPublisher` + `OutboxPoller` `SKIP LOCKED`)
  registration/   Đăng ký nguyên tử (`event_pools` + writable CTE), waiting list FIFO, hủy/auto-promote, chế tài No-show & gỡ phạt
  student/        OrgClass, ClassController, HistoryController/HistoryService
src/main/resources/db/migration/
  V1__sprint1_core_schema.sql
  V2__sprint2_core_extensions.sql
deploy/
  staging/        compose.staging.yaml, Caddyfile, .env.staging.example
  vps/            compose.vps-traefik.yaml, Caddyfile.vps (overlay VPS dùng chung soa-traefik)
scripts/ops/      lib.sh, backup.sh, restore.sh (2-store + BACKUP_OFFHOST_HOOK), backup.cron.example
```

Tài liệu thiết kế, vận hành & quy chuẩn quan trọng:
- [AGENTS.md](AGENTS.md) và [CONTRIBUTING.md](CONTRIBUTING.md)
- [docs/spec/QNU_Event_SRS.docx](docs/spec/QNU_Event_SRS.docx) (`v1.2`) và [docs/spec/QNU_Event_Participation_Management_Project_Proposal_v2.docx](docs/spec/QNU_Event_Participation_Management_Project_Proposal_v2.docx)
- [docs/architecture/rbac-5-role-access-policy.md](docs/architecture/rbac-5-role-access-policy.md), [docs/api/sprint2-contract.md](docs/api/sprint2-contract.md), [docs/api/error-codes.md](docs/api/error-codes.md)
- [docs/Design/v2-schema-blueprint.md](docs/Design/v2-schema-blueprint.md), [docs/decisions.md](docs/decisions.md), [docs/ops/clean-deployment-guide.md](docs/ops/clean-deployment-guide.md), [docs/ops/backup-restore-runbook.md](docs/ops/backup-restore-runbook.md)
- [docs/superpowers/specs/2027-01-01-sprint4-release-hardening-design.md](docs/superpowers/specs/2027-01-01-sprint4-release-hardening-design.md) & [docs/superpowers/plans/2027-01-01-sprint4-release-hardening.md](docs/superpowers/plans/2027-01-01-sprint4-release-hardening.md)

## Cấu hình triển khai

- Ngoài profile `dev`, ứng dụng yêu cầu `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `CORS_ALLOWED_ORIGINS` (cấm `*`), `APP_AUTH_CLIENT_BASE_URL`; Swagger (`SPRINGDOC_API_DOCS_ENABLED`) và `SEED_DEMO_DATA` mặc định `false`.
- **Bảo mật Secret fail-fast (`R7`):** `JwtService`, `SecurityConfiguration` (`resolveJwtSecret`) và `QrTokenService` từ chối khởi động nếu thiếu, yếu (`< 32` byte) hoặc chứa chuỗi giữ chỗ (`CHANGE_ME` / `PLACEHOLDER`) cho `JWT_SECRET` / `QR_SIGNING_SECRET` ngoài `dev`/`demo`/`test`.
- **Gửi Email (`APP_MAIL_PROVIDER`):** Mặc định `file` (`FileEmailSender`, an toàn khi chưa nạp credentials SMTP); chuyển sang `smtp` (`SmtpEmailSender`) yêu cầu `APP_MAIL_FROM` và `SPRING_MAIL_HOST` thật (fail-fast nếu trống hoặc `CHANGE_ME`) cùng `SPRING_MAIL_PORT`/`USERNAME`/`PASSWORD`.
- **Minh chứng & Retention:** Upload giới hạn `10MB`/`12MB` (`UPLOAD_MAX_FILE_SIZE`, `UPLOAD_MAX_REQUEST_SIZE`), lưu tại `APP_STORAGE_EVIDENCE_DIR` ngoài public root; chỉ bật `APP_RETENTION_ENABLED=true` sau khi kho `APP_RETENTION_ARCHIVE_DIR` đã được mount và nằm trong cron sao lưu 2-store (`scripts/ops/backup.sh`).
- Hướng dẫn triển khai sạch và VPS Traefik xem chi tiết tại [docs/ops/clean-deployment-guide.md](docs/ops/clean-deployment-guide.md).
