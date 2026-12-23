# Kiểm toán Bảo mật trước Phát hành & Checklist Release Gate — Sprint 3 (`QE-10` / `QE-209`)

> **Phạm vi:** BE `develop @ 4d5cb76`, FE `develop @ f922424`, cấu hình triển khai `deploy/staging/` và `deploy/nginx.conf` (FE). Ngày chạy: `17/12/2026`.
> **Người thực hiện:** A4 (`QE-10`). Lỗi thuộc module khác chỉ được ghi nhận kèm chủ sở hữu, **không** sửa trong nhánh này (`R8`).
> **Liên quan:** [`sprint2-role-negative-checklist.md`](sprint2-role-negative-checklist.md), [`sprint2-dto-pii-review.md`](sprint2-dto-pii-review.md), [`../test/sprint2-performance-release-gate.md`](../test/sprint2-performance-release-gate.md) §4–§6.

---

## 1. Tóm tắt

| Mức | Số phát hiện | Mã |
|---|---:|---|
| High | 2 | `SEC3-01`, `SEC3-08` |
| Medium | 4 | `SEC3-02`, `SEC3-03`, `SEC3-04`, `SEC3-09` |
| Low | 2 | `SEC3-05`, `SEC3-06` |
| Info | 1 | `SEC3-07` |

- Không phát hiện lỗ hổng trong mã BE chạy thật (`compile`/`runtime` scope): `0` lỗ hổng phụ thuộc, `0` truy vấn SQL ghép chuỗi từ dữ liệu người dùng, `0` log chứa mật khẩu/token/`storageKey`.
- **Kết luận đề xuất cho `QE-10`:** **NO-GO có điều kiện** cho tới khi xử lý `SEC3-01` (máy dev), `SEC3-02` (cấu hình staging) và `SEC3-08` (image FE hết hỗ trợ), đồng thời chạy xong các cổng còn để mở ở §5. `SEC3-03`, `SEC3-04` cần PO/Tech Lead quyết định sửa trước hay chấp nhận rủi ro.

## 2. Phương pháp

| Hạng mục | Cách làm | Ghi chú |
|---|---|---|
| Phụ thuộc BE | `mvnw dependency:list -DincludeScope=test` (209 thư viện, đủ transitive) → tra từng `groupId:artifactId:version` trên OSV.dev (`/v1/querybatch`) | Chỉ gửi tọa độ thư viện công khai. |
| Phụ thuộc FE | `npm audit --package-lock-only` trên `package.json` + `package-lock.json` của FE `develop` (206 gói) | Chạy thêm `--omit=dev` để tách gói production. |
| Base image Docker | Trivy `0.77.0` (`aquasec/trivy@sha256:6c905f47…54a36`), `image --image-src remote --scanners vuln --severity HIGH,CRITICAL` cho 4 image chạy thật | Trivy tự tải image từ registry; **không** mount Docker socket. Kết quả đúng với digest tại thời điểm quét (cột bằng chứng `SEC3-08`, `SEC3-09`). |
| Mã nguồn & cấu hình | Đọc trực tiếp `SecurityConfiguration`, `auth/`, `evidence/`, `importer/`, truy vấn động (`StringBuilder`/`append`), log statement, `application.yml`, `compose.staging.yaml`, `Caddyfile`, FE `vite.config.ts`, `nginx.conf`, `AuthContext.tsx` | Rà theo OWASP Top 10 (2021), §4. |
| Kiểm thử tự động | `mvnw clean verify -Pintegration` trên DB PostgreSQL 17 trống; FE `lint`/`typecheck`/`test`/`build` trên worktree sạch của `develop` | Kết quả §5. |

## 3. Phát hiện

| Mã | Mức | Mô tả | Bằng chứng | Đề xuất | Chủ sở hữu |
|---|---|---|---|---|---|
| **SEC3-01** | **High** | FE dùng `vite` `8.3.6`, dính [GHSA-p4f5-76q4-ffq7](https://github.com/advisories/GHSA-p4f5-76q4-ffq7) (**Critical**: dev server mở ra mạng cho phép thực thi mã từ xa, ảnh hưởng `>=8.3.0 <8.3.7`). `vite.config.ts` đặt `server.host: true` và `allowedHosts: ['.trycloudflare.com', '.loca.lt']`, tức dev server được chủ động mở ra Internet qua tunnel. Bản production **không** bị ảnh hưởng (nginx phục vụ tệp tĩnh `dist/`). | `npm audit`: `vite` critical, `fixAvailable: true`; `--omit=dev`: `0` lỗ hổng. `package-lock.json`: `node_modules/vite` = `8.3.6`. | **Đã đóng** ở FE PR `#69` (`e7c4da5`, nâng `vite` khỏi `8.3.6`). | A0 (FE scaffold) |
| **SEC3-02** | **Medium** | Giá trị giữ chỗ trong `deploy/staging/.env.staging.example` là `REPLACE_WITH_AT_LEAST_32_BYTE_RANDOM_SECRET` (`42` byte) cho `JWT_SECRET` và `QR_SIGNING_SECRET`. Chuỗi này **qua được** kiểm tra `>= 32` byte (`SecurityConfiguration.resolveJwtSecret`, `QrTokenService`), nên nếu quên thay, staging vẫn khởi động với secret công khai trong git → giả mạo JWT/QR. | `.env.staging.example` dòng 16, 21; `compose.staging.yaml` chỉ chặn giá trị rỗng (`:?`). | **Đã vá (`QE-217` / BE `#152`)**: thêm `SecurityConfiguration.isPlaceholderSecret(...)` áp dụng ở cả JWT và `QrTokenService`; đổi mẫu `.env.staging.example` sang `CHANGE_ME`. | A0 (`config/`, `deploy/`) |
| **SEC3-03** | **Medium** | Trang SPA không có `Content-Security-Policy` (Caddy chỉ đặt CSP cho `/api/*` qua BE; `nginx.conf` không có CSP), trong khi FE lưu access token trong `sessionStorage` (`AuthContext.tsx`). Một lỗi XSS bất kỳ (kể cả từ thư viện) đọc được token. Chưa thấy sink nguy hiểm: `0` kết quả `dangerouslySetInnerHTML`/`innerHTML` trong `src/`. | `deploy/staging/Caddyfile` khối `header`; FE `deploy/nginx.conf`; `AuthContext.tsx` dòng 30–47. | **Đã vá (`QE-217` / BE `#152`)**: thêm CSP trong khối `handle` FE của `deploy/staging/Caddyfile` (hỗ trợ Google Sign-In GSI, giữ nguyên CSP chặt BE trên `/api/*`). | A0 (deploy, FE scaffold) |
| **SEC3-04** | **Medium** | Không có giới hạn tần suất theo IP cho `POST /api/v1/auth/login`, `/auth/google`, `/auth/refresh`. Chỉ có khóa theo tài khoản (`5` lần sai / `15` phút → khóa `15` phút, `AuthService`). `loginId` của SV là MSSV, dễ đoán → kẻ tấn công có thể (a) dò mật khẩu phổ biến trên nhiều tài khoản, (b) cố tình khóa hàng loạt tài khoản SV trước giờ điểm danh. | `AuthService` `MAX_FAILED_ATTEMPTS = 5`, `LOCKOUT_*_SECONDS = 900`; không có filter/bucket theo IP trong `auth/`, `config/`; Caddy core không giới hạn tần suất. | **Đã vá (`QE-217` / BE `#152`)**: thêm `AuthEndpointRateLimiter` (cửa sổ trượt theo `(IP, endpoint)`, `429 RATE_LIMIT_EXCEEDED` + `Retry-After`, audit `AUTH_RATE_LIMITED` với `clientHash`, `SERVER_FORWARD_HEADERS_STRATEGY=native`, staging `20/60s`). | A0 (`auth/`, QE-30) |
| **SEC3-05** | Low | `nginx.conf` (FE) khai báo `add_header` trong `location /assets/` và `location = /index.html`; theo quy tắc kế thừa của nginx, các header bảo mật ở cấp `server` (`X-Frame-Options`, `nosniff`, `Referrer-Policy`) **không** được gửi cho các response này. Trên staging đã được Caddy bù ở tầng ngoài nên ảnh hưởng thấp. | FE `deploy/nginx.conf` dòng 11–29. | **Đã đóng** ở FE PR `#69` (`e7c4da5`, lặp lại header bảo mật trong các `location` có `add_header`). | A0 (FE scaffold) |
| **SEC3-06** | Low | Hai lỗ hổng phụ thuộc **chỉ ở scope `test`**, đi vào qua `org.seleniumhq.selenium:selenium-java:4.43.0`: `com.google.guava:guava:33.5.0-jre` ([GHSA-xxph-c9ww-hj94](https://osv.dev/vulnerability/GHSA-xxph-c9ww-hj94), High) và `io.opentelemetry:opentelemetry-api:1.62.0` ([GHSA-ccrj-gw8r-854m](https://osv.dev/vulnerability/GHSA-ccrj-gw8r-854m), Moderate, sửa ở `1.67.0`). Không có trong jar chạy thật. | `dependency:tree -Dincludes=...` | Nâng `selenium-java` hoặc ép phiên bản đã sửa trong `dependencyManagement` (chạy lại `-Pselenium-test`). | A2 (`e2e`) |
| **SEC3-07** | Info | Job `docker-build` của Backend CI trên `develop @ 4d5cb76` **thất bại** do Maven Central trả `429 Too Many Requests` khi tải parent POM (job `verify` vẫn đạt). Không phải lỗi bảo mật nhưng làm cổng phát hành không xanh. | GitHub Actions run `49965126428`. | Bật cache Maven cho bước build image (BuildKit cache mount hoặc cache từ job `verify`), sau đó chạy lại. | A0 (`.github/`, `Dockerfile`) |
| **SEC3-08** | **High** | Image runtime FE `nginx:1.27-alpine` đã ngừng cập nhật: build `16/04/2025`, Alpine `3.21.3` **hết hỗ trợ (EOSL)**, có **3 Critical + 77 High**, tất cả đã có bản sửa ở gói mới hơn (vd. `libssl3`/`libcrypto3` `3.3.3-r0` → `3.3.7-r0` CVE-2026-31789; `brotli-libs` `1.1.0-r2` → `1.1.1-r0` CVE-2026-111497; còn có `curl`, `libexpat`, `libpng`, `c-ares`, `busybox`). Container này phục vụ toàn bộ giao diện sau Caddy. | Trivy, digest `sha256:65645c7bb6a0…`. | **Đã đóng** ở FE PR `#69` (`e7c4da5`, `Dockerfile` chuyển sang `nginx:1.28-alpine` + `apk upgrade --no-cache`). | A0 (FE `Dockerfile`) |
| **SEC3-09** | Medium | Ba image còn lại có lỗ hổng High đều đã có bản sửa, không có Critical ở tầng OS: `eclipse-temurin:21-jre-alpine` (BE runtime, `16` High: `openssl`/`libssl3`/`libcrypto3`, `busybox`, `sqlite-libs`); `caddy:2-alpine` (`10` High gói OS + `11` High trong binary `caddy`: Go `stdlib`, `golang.org/x/net`, `go-jose/v3`, `klauspost/compress`); `postgres:17-alpine` (`1` Critical + `30` High, **chỉ** trong binary `gosu` — Go `stdlib` `1.24.6` — dùng một lần lúc khởi động để hạ quyền, PostgreSQL không bị ảnh hưởng). Các image dùng tag trôi nên mỗi lần pull có thể khác. | Trivy: temurin `sha256:5d7689f47d67…` (`20/11/2026`), caddy `sha256:003a97808e78…` (`05/11/2026`), postgres `sha256:af0fdbc877fc…` (`16/12/2026`). | **Đã vá (`QE-217` / BE `#152`)**: thêm `apk upgrade --no-cache` ở stage runtime BE `Dockerfile` (`0` OS CVE trên Alpine `3.24.4`), ghim SHA256 multi-arch digest (`maven`, `eclipse-temurin`, `postgres:17-alpine`, `caddy:2-alpine`) và thêm Trivy scan (`aquasecurity/trivy-action@v0.36.0`) trong `.github/workflows/ci.yml`. Đồng thời nâng `spring-boot-starter-parent` `4.1.2` → `4.1.4` (Tomcat `11.0.30`) để vá `CVE-2026-118028` và `CVE-2026-59414` (2 CRITICAL trong `app.jar` do Trivy phát hiện). | A0 (`Dockerfile`, `deploy/`, `.github/`) |

## 4. Rà soát theo OWASP Top 10 (2021)

| Mục | Hiện trạng | Bằng chứng | Kết luận |
|---|---|---|---|
| **A01 Broken Access Control** | Mọi endpoint phải khai báo vai trò; mặc định `anyRequest().denyAll()`. Phạm vi dữ liệu (lớp, chủ sự kiện, chính chủ) kiểm ở service; ngoài phạm vi trả `404` để chống dò id. | `SecurityConfiguration` dòng 105–208; `RoleMatrixTest` **362/362** (buộc mọi endpoint mới có dòng trong ma trận); `DataScopeNegativeIT` 3/3; `EvidenceFileIT` 14/14; [`sprint2-role-negative-checklist.md`](sprint2-role-negative-checklist.md). | Đạt |
| **A02 Cryptographic Failures** | Mật khẩu BCrypt cost `12`; JWT HS256 với secret `>= 32` byte (ngoài profile `dev`/`demo`/`test` thiếu secret thì dừng khởi động); refresh token chỉ lưu hash SHA-256 (`auth_session.refresh_token_hash`); QR ký HMAC-SHA256 với secret `>= 32` byte; cookie refresh `HttpOnly`, `Secure` (staging), `SameSite=Lax`; HSTS 1 năm ở Caddy. | `SecurityConfiguration.passwordEncoder`, `resolveJwtSecret`; `AuthSession`; `QrTokenService` dòng 48; `AuthCookieHelper`; `Caddyfile`. | Đạt, trừ `SEC3-02` |
| **A03 Injection** | Truy vấn dùng tham số `?`/`:name`; mệnh đề `ORDER BY` động chỉ nhận cột trong danh sách trắng (`HistoryService.buildOrderBy`); các `where`/`sql.append` chỉ nối hằng chuỗi. Import XLSX giới hạn kích thước entry giải nén (`ZipSecureFile`). FE không dùng `dangerouslySetInnerHTML`. | Grep `append(` không phải literal: chỉ `HistoryService:292` (danh sách trắng), `RegistrationAllocationStore:428` (hằng chuỗi); `StudentFileParser` dòng 46, 168. | Đạt |
| **A04 Insecure Design** | Giới hạn lần thử điểm danh, `Idempotency-Key`, khóa advisory theo (sự kiện, SV), quota do BE quyết định (`R9`); retention chỉ xóa online sau khi đọc lại bản lưu trữ. | `AttendanceIT`, `RegistrationConcurrencyIT`, `EvidenceRetentionIT` 12/12. | Đạt, trừ `SEC3-04` |
| **A05 Security Misconfiguration** | Actuator chỉ mở `health`, `show-details: never`; Swagger/OpenAPI tắt mặc định (staging `SPRINGDOC_API_DOCS_ENABLED=false`); khi bật thì `/v3/api-docs`, `/swagger-ui/**` là `permitAll` (công khai) nên chỉ bật ở môi trường dev; `server.error.include-message/stacktrace: never`; CORS cấm `*` khi `allowCredentials`; header `nosniff`, `X-Frame-Options`, `Referrer-Policy`, `Permissions-Policy`, CSP cho `/api/*`; staging chạy profile `prod`, `SEED_DEMO_DATA=false`, PostgreSQL không mở cổng ra ngoài. | `application.yml`; `SecurityConfiguration` dòng 84–96, 110–115, 386–399; `SecurityHeadersIT` 6/6; `compose.staging.yaml`. | Đạt một phần — `SEC3-03`, `SEC3-05` |
| **A06 Vulnerable & Outdated Components** | BE runtime: `0` lỗ hổng/145 thư viện `compile`+`runtime`. BE test: 2 (`SEC3-06`). FE production: `0`; FE dev: 1 critical (`SEC3-01`). Base image: `nginx:1.27-alpine` EOSL 3 Critical/77 High (`SEC3-08`); 3 image khác chỉ High có bản sửa (`SEC3-09`). | §2. | **Chưa đạt** — `SEC3-01`, `SEC3-08` |
| **A07 Identification & Authentication Failures** | Khóa tài khoản sau `5` lần sai/`15` phút; BCrypt chạy cả khi tài khoản không tồn tại để chống dò theo thời gian; tối đa `5` phiên; refresh token xoay vòng + double-submit CSRF (`X-XSRF-TOKEN`); access token kiểm phiên còn hiệu lực mỗi request; Google ID token kiểm `iss`, `aud`, `exp`, `email_verified`, domain cho phép. | `AuthService` dòng 35–38, 141; `AuthController` dòng 57; `NimbusGoogleIdTokenVerifier` dòng 77–93; `AuthIT` 12/12, `GoogleAuthIT` 6/6, `GoogleAuthServiceTest` 7/7. | Đạt, trừ `SEC3-04` |
| **A08 Software & Data Integrity Failures** | Upload minh chứng kiểm magic bytes JPEG/PNG, `< 5 MB`, cạnh `<= 10.000 px`, `<= 25 triệu` pixel trước khi giải mã; tệp lưu ngoài web root, phục vụ qua BE. Base image dùng tag trôi, không ghim digest. | `EvidenceFileValidator` dòng 28–56; `EvidenceFileValidatorTest`. | Đạt một phần — `SEC3-09` |
| **A09 Security Logging & Monitoring Failures** | `audit_logs` append-only (trigger `V1`), ghi đăng nhập, quyết định duyệt, khiếu nại, tra cứu audit, retention; Admin tra cứu được (`QE-207`). `0` log statement chứa `password`/`token`/`secret`/`storageKey`. Chưa có cảnh báo tự động khi có nhiều lần khóa tài khoản. | Grep `log.(info|warn|error|debug)` với các biến nhạy cảm: `0` kết quả; `AuditLogSearchIT`. | Đạt (cảnh báo tự động: khuyến nghị) |
| **A10 Server-Side Request Forgery** | Gọi ra ngoài duy nhất là tải JWK của Google từ URI cấu hình (`GOOGLE_JWK_SET_URI`), không nhận URL từ người dùng. | `NimbusGoogleIdTokenVerifier`, `SecurityConfiguration`. | Đạt |

## 5. Checklist Release Gate Sprint 3

Đối chiếu [`sprint2-performance-release-gate.md`](../test/sprint2-performance-release-gate.md) §4.1 và §6.2. Cột "Kết quả" chỉ ghi số liệu từ lần chạy thật; mục chưa chạy ghi **Chưa chạy** kèm chủ sở hữu.

| # | Cổng | Kết quả `17/12/2026` | Trạng thái |
|---:|---|---|---|
| 1 | BE `clean verify -Pintegration` trên DB trống (`develop @ 4d5cb76`) | Unit `867` / IT `496`, `0` fail, `0` error, `0` skipped; `0` `@Disabled` trong `src/test` | ✅ PASS |
| 2 | `RoleMatrixTest` + `DataScopeNegativeIT` (5 vai trò) | `362/362`, `3/3` | ✅ PASS |
| 3 | DTO/PII/Header (`SensitiveDataExposureTest`, `SecurityHeadersIT`, `EvidenceFileIT`) | `4/4`, `6/6`, `14/14` | ✅ PASS |
| 4 | Backend CI trên GitHub (`develop @ 4d5cb76`) | `verify` ✅, `docker-build` ❌ (`SEC3-07`) | ❌ Cần chạy lại sau khi sửa |
| 5 | FE `lint` / `typecheck` / `test` / `build` (`develop @ f922424`, worktree sạch, `npm ci`) | `0` lỗi lint; typecheck đạt; `60` file / `680` test đạt; build đạt | ✅ PASS |
| 6 | FE `e2e` | Chưa chạy | ⏳ A2 |
| 7 | Bruno API full suite | Chưa chạy trong `QE-209` | ⏳ A2 |
| 8 | Selenium 5 vai trò (`-Pselenium-test`) | Chưa chạy trong `QE-209` | ⏳ A2 |
| 9 | Bộ dữ liệu QA + `verify-qa-dataset.sql` | Chưa chạy trong `QE-209` | ⏳ A2 |
| 10 | JMeter full-scale (`QE-46`) | Chưa chạy trong `QE-209` | ⏳ A2 |
| 11 | Offline sync 24h (`NFR-QUAL-009` #8) | Theo `QE-33`/`QE-76..78` | ⏳ A3 |
| 12 | Retention & backup (`NFR-QUAL-009` #10) | `EvidenceRetentionIT` 12/12; script backup/restore chạy thật cục bộ ([runbook](../ops/backup-restore-runbook.md) §7); diễn tập RPO/RTO staging chưa làm | ⏳ `QE-206` (chờ VPS) |
| 13 | Quét phụ thuộc | BE runtime `0`; FE production `0`; FE dev `1` critical (`SEC3-01`); BE test `2` (`SEC3-06`) | ❌ Chờ `SEC3-01` |
| 14 | Quét base image (Trivy, HIGH/CRITICAL) | `nginx:1.27-alpine`: 3 Critical / 77 High, EOSL; `eclipse-temurin:21-jre-alpine`: 16 High; `caddy:2-alpine`: 21 High; `postgres:17-alpine`: 1 Critical / 30 High (chỉ `gosu`) | ❌ Chờ `SEC3-08`, `SEC3-09` |
| 15 | Kiểm tra thủ công staging ([`sprint2-role-negative-checklist.md`](sprint2-role-negative-checklist.md) §5: HTTPS/HSTS, cookie `Secure`, CORS, proxy header) | Chưa có môi trường staging | ⏳ Chờ VPS |
| 16 | Lỗi mở mức Blocker/Critical | `0` trong mã chạy thật; `SEC3-01` là High trên máy dev | ⚠️ Xem §1 |

## 6. Việc tiếp theo

1. A0 xử lý `SEC3-01`, `SEC3-02`, `SEC3-07`, `SEC3-08`, `SEC3-09`; PO/Tech Lead quyết định `SEC3-03`, `SEC3-04` (sửa trước release hay ghi nhận rủi ro chấp nhận).
2. A2 chạy cổng 6–10 và `SEC3-06`; ghi kết quả vào báo cáo thực thi kiểm thử Sprint 3.
3. Sau khi đổi image: quét lại cổng 14. Khi có staging: chạy cổng 15 và diễn tập `QE-206`, cập nhật lại bảng §5.
4. Sau khi các mục trên đóng, cập nhật trạng thái cuối trong `QE-210` (`traceability-matrix.md`).
