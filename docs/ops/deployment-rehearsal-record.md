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
| **BE Compile & Unit Suite (trước khi mở PR `QE-74`)** | `.\mvnw.cmd -B -ntp verify` | **824/824 unit tests PASSED** (`Failures: 0, Errors: 0, Skipped: 0`, gồm `RoleMatrixTest` `350/350`, `SensitiveDataExposureTest` `4/4`, `GoogleDomainPolicyTest`, `NimbusGoogleIdTokenVerifierTest`, `GoogleAuthServiceTest`) |
| **FE Lint, Typecheck, Vitest, Build & Playwright E2E (`QE-74`)** | `npm run lint && npm run typecheck && npm run test -- --run && npm run build && npm run e2e` | `oxlint`: **0 warnings, 0 errors**; `tsc -b --noEmit`: PASS; Vitest: **55 files / 606 tests PASSED**; Vite build: PASS (`778ms`); Playwright Chromium (`v1255`): **27/27 tests PASSED (`15.4s`)** |
| **BE + FE Docker & Playwright E2E CI (`QE-84`)** | Đọc mục 3 bên dưới | Kiểm chứng tự động trên GitHub Actions runner `ubuntu-latest` cùng PR `QE-84` |

---

## 3. Kiểm chứng Trên GitHub Actions CI (`ubuntu-latest` Clean Environment)

| Pipeline / PR | Phạm vi diễn tập sạch trên môi trường Ubuntu trống | Đường dẫn tham chiếu |
|---|---|---|
| **`Backend CI / verify` (`QE-23` PR `#102`)** | PostgreSQL 17 sạch + Flyway V1/V2 + toàn bộ Unit & Integration tests (`AuditLogSearchIT` v.v.) | [Run 49114505751](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/49114505751/job/151081602860) (`SUCCESS`) |
| **`Backend CI / verify` (`QE-74` PR `#103`)** | PostgreSQL 17 sạch + Flyway V1/V2 + `GoogleAuthIT` + toàn bộ IT suite | [Run 49218364311](https://github.com/GMIOS25/QNU-Events-BE/actions/runs/49218364311/job/151413979730) (`SUCCESS`, `8m52s`) |
| **`Frontend CI / build-and-test` (`QE-74` PR `#46`)** | `npm ci`, `lint`, `typecheck`, `vitest`, `build` | [Run 49218693204](https://github.com/GMIOS25/QNU-Events-FE/actions/runs/49218693204/job/151415022811) (`SUCCESS`, `44s`) |
| **`BE & FE QE-84 CI` (Docker build + OpenAPI IT + Playwright E2E)** | Build ảnh container từ `Dockerfile` + chạy `OpenApiSpecIT` trên PG17 + chạy Playwright E2E trực tiếp trên CI | Cập nhật chi tiết link run sau khi mở & chạy PR `QE-84` |

---

## 4. Hạng mục Chờ Máy chủ Staging Công cộng (`R12` — Open External Dependencies)

Các bước sau chỉ thực thi được khi dự án được cấp VPS/VM Linux có IP công cộng, tên miền DNS thật và chứng thư Google Cloud Console (`Q-AUTH-03`):
1. Chạy `docker compose --env-file .env.staging -f compose.staging.yaml up -d` trên host đích với DNS `STAGING_DOMAIN` thật để Caddy tự động cấp chứng chỉ TLS Let's Encrypt.
2. Nhập `GOOGLE_CLIENT_ID` thật vào `.env.staging` và kiểm tra luồng One-Tap/GIS Google trên trình duyệt qua HTTPS.
3. Thực hiện 5 bước Smoke Test tại §4 của [`clean-deployment-guide.md`](clean-deployment-guide.md).
