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

## 4. Hạng mục Chờ Máy chủ Staging Công cộng (`R12` — Open External Dependencies)

Các bước sau chỉ thực thi được khi dự án được cấp VPS/VM Linux có IP công cộng, tên miền DNS thật và chứng thư Google Cloud Console (`Q-AUTH-03`):
1. Chạy `docker compose --env-file .env.staging -f compose.staging.yaml up -d` trên host đích với DNS `STAGING_DOMAIN` thật để Caddy tự động cấp chứng chỉ TLS Let's Encrypt.
2. Nhập `GOOGLE_CLIENT_ID` thật vào `.env.staging` và kiểm tra luồng One-Tap/GIS Google trên trình duyệt qua HTTPS.
3. Thực hiện 5 bước Smoke Test tại §4 của [`clean-deployment-guide.md`](clean-deployment-guide.md).
