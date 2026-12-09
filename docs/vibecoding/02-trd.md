# 02 · TRD — Technical Requirements Document · QNU Events

> **Bộ tài liệu Vibe Coding (6/6):** [01 PRD](01-prd.md) · **02 TRD** · [03 App Flow](03-app-flow.md) · [04 UI/UX Brief](04-ui-ux-design-brief.md) · [05 Backend Schema](05-backend-schema.md) · [06 Implementation Plan](06-implementation-plan.md)
>
> **Nguồn:** SRS v1.1 (§4 NFR, §5), [`architecture/mvp-architecture-and-boundaries.md`](../architecture/mvp-architecture-and-boundaries.md), [`attendance-consistency-design.md`](../architecture/attendance-consistency-design.md), [`auth-and-session-lifecycle.md`](../architecture/auth-and-session-lifecycle.md), [`dynamic-qr-specification.md`](../architecture/dynamic-qr-specification.md), [`api/sprint1-contract.md`](../api/sprint1-contract.md), [`api/error-codes.md`](../api/error-codes.md), `pom.xml`, `package.json`, `application.yml` (đã đọc trực tiếp).
>
> **Nhãn:** `✅ S1` đã có trong code · `🔲 S2/S3` chưa xây · `[Đề xuất]` endpoint/chi tiết chưa đóng băng — **chốt trong contract của sprint trước khi code** · `[Assumption]` giả định chưa duyệt (`R11`).

---

## 1. Tóm tắt kỹ thuật

| Mục | Quyết định | Lý do |
|---|---|---|
| Kiến trúc | **Modular Monolith** (1 backend) + **SPA** + **PostgreSQL 17** (`ARCH-A01`) | ACID một giao dịch cho quota/attendance; vận hành đơn giản cho 3.000 SV; không Redis/Kafka/microservices |
| Backend | Java 21, Spring Boot **4.1.2**, Maven Wrapper | Đã chốt, `pom.xml` |
| Frontend | React **19**, TypeScript, Vite 8, Tailwind CSS **4** | `package.json` |
| CSDL | PostgreSQL 17 + **Flyway** (`ddl-auto: validate`) | Schema do migration quản lý, JPA chỉ validate |
| Auth | JWT **HS256** (`SignedJWT`/`MACSigner` Nimbus JOSE + `NimbusJwtDecoder`) + bảng `auth_session` để thu hồi tức thì | Không thêm JJWT |
| Đồng bộ nền | **Transactional Outbox** + `@Scheduled` poller `FOR UPDATE SKIP LOCKED` (`ARCH-A02`) | Tác vụ phụ không giữ khóa quota/attendance |
| Lưu ảnh | `EvidenceStoragePort` — adapter mặc định **Local Private Filesystem**, cắm được MinIO/S3 (`ARCH-A03`, `D-8`) | Riêng tư, ngoài web root |
| Triển khai | Docker Compose (dev); môi trường staging/prod **chưa chốt** (`TBD-OTH-01`, `QE-84`) | — |

---

## 2. Technology stack chi tiết

### 2.1 Backend (đã có trong `pom.xml`)

| Thành phần | Thư viện | Dùng cho |
|---|---|---|
| Web | `spring-boot-starter-webmvc`, `-validation` | REST + Bean Validation (`@Valid` DTO) |
| Persistence | `spring-boot-starter-data-jpa`, `postgresql`, `spring-boot-starter-flyway` + `flyway-database-postgresql` | JPA, migration |
| Security | `spring-boot-starter-security`, `-security-oauth2-client`, `-security-oauth2-resource-server` | RBAC, JWT, Google OAuth2/OIDC (S3) |
| API docs | `springdoc-openapi-starter-webmvc-ui` 3.2.0 | OpenAPI/Swagger (**chỉ bật ở profile `dev`**) |
| Import/Export | `commons-csv` 1.14.1, `poi-ooxml` 6.0.0 | CSV UTF-8, Excel |
| QR | `zxing javase` 3.5.4 | Sinh ảnh QR phía server khi cần (token ký bằng HMAC trong `QrTokenService`) |
| Vận hành | `spring-boot-starter-actuator` | `health` (`show-details: never`) |
| Test | `spring-boot-starter-webmvc-test`, `-security-test`, `selenium-java`, `jmeter-maven-plugin`, `maven-failsafe-plugin` | Unit/IT/UI/tải |

**Quy ước package** (`vn.edu.qnu.events.*`): `auth`, `event`, `registration`, `attendance`, `evidence`, `appeal`, `audit`, `student`, `importer` *(S2)*, `outbox` *(S2)*, `notification` *(S2)*, `common`, `config`.

### 2.2 Frontend (đã có trong `package.json`)

| Nhóm | Thư viện |
|---|---|
| Framework | `react` ^19.3, `react-dom`, `react-router-dom` ^7 |
| Dữ liệu | `@tanstack/react-query` ^5 |
| Form/validate | `react-hook-form` ^7, `@hookform/resolvers`, `zod` ^4 |
| UI | Tailwind CSS ^4 (`@tailwindcss/vite`), `lucide-react` |
| QR | `html5-qrcode` (quét), `qrcode.react` (hiển thị) |
| Test | `vitest` ^5 + Testing Library, `@playwright/test`, `oxlint` |

Cấu trúc `src/`: `api/` (client, events), `app/` (App, Layout, router), `components/` (Button, ConfirmDialog, EmptyState, ErrorBanner, Field, StatusBadge, Toast), `features/{auth,events,registration,attendance,history}` + **S2/S3:** `features/{evidence,appeal,admin,importer}` (🔲), `lib/` (idempotency, time).

### 2.3 AI models / công cụ

**Không có thành phần AI/ML trong sản phẩm** (loại trừ nhận diện khuôn mặt & AI Agent — PRD §9.2). Evidence do **con người** duyệt.

---

## 3. Kiến trúc hệ thống

```mermaid
flowchart TB
    subgraph Client["Trình duyệt (Mobile/Desktop)"]
        SPA["React SPA\nAuthContext · react-query · Router"]
        CAM["Camera API\n(html5-qrcode)"]
        GEO["Geolocation API\n(S2)"]
        IDB["IndexedDB Offline Queue\n(S3)"]
    end
    subgraph BE["Backend Modular Monolith (Spring Boot 4.1.2)"]
        SEC["SecurityFilterChain\nCORS · Stateless Bearer · denyAll cuối chuỗi"]
        subgraph Dom["Domain modules"]
            AUTH[auth]; EVT[event]; REG[registration]; ATT[attendance]
            EVD[evidence]; APL[appeal]; AUD[audit]; STU[student]; IMP[importer]
        end
        OBX["outbox poller\n+ @Scheduled workers\n(notify · no-show · retention)"]
    end
    PG[("PostgreSQL 17\nFlyway")]
    FS["EvidenceStoragePort\nLocal Private FS → MinIO/S3"]
    GG["Google OIDC (S3)"]
    SPA -->|"HTTPS /api/v1 · JSON · Bearer · Idempotency-Key"| SEC
    CAM --> SPA; GEO --> SPA; IDB --> SPA
    SEC --> Dom --> PG
    Dom -. "cùng giao dịch ACID" .-> OBX --> PG
    EVD --> FS
    AUTH -. "verify id_token (JWKS)" .-> GG
```

### 3.1 Luồng xử lý một request (đã áp dụng ở S1)

`HTTP` → `SecurityFilterChain` (CORS, stateless) → `JwtDecoder` + **`SessionJwtValidator`** (kiểm `exp`, `auth_session` chưa thu hồi, `app_user.status`) → route role guard → `CurrentUserProvider.require()` (lấy `userId/sid/roles/classId` từ JWT) → `@Valid` Controller → `@Transactional` Service (dùng bean `Clock`, kiểm phạm vi dữ liệu) → Repository/JdbcTemplate → `GlobalExceptionHandler` → `ApiError`.

### 3.2 Biên module & quy tắc phụ thuộc

- `common`/`config` là tầng nền; không import ngược service nghiệp vụ (trừ `SecurityConfiguration` đọc `SessionJwtValidator`, `AuditService`).
- `audit` độc lập — chỉ nhận metadata, **không** phụ thuộc ngược `event/registration/attendance`.
- `attendance` đọc `Event`, `Registration`; **không** sửa `registrations`.
- `registration` đọc `Event`/`AppUser`; thao tác giữ suất đi qua **một điểm khóa thống nhất** giữa `registration` và `event`.
- `student/HistoryService` **chỉ đọc** (projection qua `JdbcTemplate`).
- `evidence`/`appeal` cập nhật kết quả chỉ qua **cổng service có kiểm soát** của `attendance`/`registration`; không bỏ qua `uq_attendances_valid` hay audit.

### 3.3 Quyền sở hữu mã nguồn (AGENTS.md `R8`)

| Agent | Phạm vi |
|---|---|
| **A0** (Cường) | `config/`, `auth/` (`QE-30`,`QE-74`), `common/`, `outbox/`, `notification/`, `evidence/EvidenceStoragePort*`, `db/migration/` (**độc quyền migration `V2`, `R6`**), `.github/`, FE `src/features/auth/` |
| **A1** (Hoàng) | `event/`, `registration/` (phối hợp A2), FE `features/events/` |
| **A2** (Dương) | `registration/`, `importer/`, FE `features/registration/` + import, test `e2e/` |
| **A3** (Đan) | `attendance/`, `evidence/` (đồng sở hữu A4), FE `features/attendance|evidence/` |
| **A4** (Khánh) | `audit/`, `student/` (history), `appeal/`, `evidence/` (đồng sở hữu A3), FE `features/history|appeal/`, `docs/` |

---

## 4. Xác thực, phiên & phân quyền

### 4.1 Hiện trạng ✅ S1 → Đích 🔲 S2/S3

| Chủ đề | S1 (đã có) | Đích (`QE-30`, `QE-36`, `QE-73`, `QE-74`) |
|---|---|---|
| Đăng nhập | `POST /api/v1/auth/login {loginId,password}` → JWT HS256 TTL 8h; BCrypt(12); `DUMMY_HASH` chống đo thời gian | + `must_change_password`, quên/đặt lại mật khẩu qua email QNU |
| Phiên | `auth_session` (`issued_at/expires_at/revoked_at`); logout `204` | + **Refresh Token 7 ngày** cookie `HttpOnly; Secure; SameSite=Lax` (lưu **SHA-256** `refresh_token_hash`), `remember_me`, CSRF, **tối đa 5 phiên/user**, Access Token ngắn hạn |
| Thu hồi tức thì | Kiểm `auth_session` mỗi request | + `app_user.auth_version` (tăng khi khóa/đổi quyền/reset mật khẩu) ⇒ vô hiệu phiên cũ |
| Brute-force | — | `failed_login_attempts`, `locked_until`: 5 sai ⇒ khóa **15 phút**; BCrypt match **trước** khi xét `LOCKED` (`A-AUTH-03`) |
| Google | — | OAuth2/OIDC: verify JWKS, `aud`, `exp`, `email_verified=true`; domain khớp chính xác allowlist `APP_GOOGLE_ALLOWED_DOMAINS`; map `app_user.email` (unique lower) + `google_sub`; **không** tạo quyền từ domain |
| Vai trò | 4 vai trò trong CHECK | + `CVHT` (5 vai trò) |
| FE lưu token | bộ nhớ + `sessionStorage` (`FE-A01`) | Access Token bộ nhớ; refresh qua cookie HttpOnly |
| Secret | fail-fast nếu thiếu/yếu `JWT_SECRET`/`QR_SIGNING_SECRET` ngoài `dev/demo/test` (✅ `ARCH-A07`) | + khóa Google, khóa backup |

### 4.2 Ma trận RBAC theo route (**Role ≠ Data scope**)

Mọi endpoint chưa khai báo ⇒ `anyRequest().denyAll()` (fail-closed). Mỗi service **phải** kiểm phạm vi:

| Vai trò | Phạm vi bắt buộc kiểm ở service |
|---|---|
| STUDENT | `studentId = currentUser.id` (không nhận từ body/query); sự kiện phải `PUBLISHED` ∧ thuộc `classId` (ngoài phạm vi ⇒ `404`) |
| BCS | `class_id ∈ bcs_class_assignment(user_id, revoked_at IS NULL)` |
| CVHT | `class_id ∈ advisor_class_assignment(user_id, revoked_at IS NULL)` |
| EVENT_OWNER | `events.owner_id = user.id` hoặc cùng `unit_id` `[Assumption]` |
| SYSTEM_ADMIN | Toàn cục về kỹ thuật; **không** có quyền duyệt Evidence/Appeal |

> `[Assumption]` Quy tắc "EVENT_OWNER cùng `unit_id` có quản lý chéo sự kiện của nhau hay không" SRS chưa nêu; mặc định **chỉ sự kiện do mình tạo** cho tới khi chốt.

---

## 5. Quy ước API

### 5.1 Chung

| Mục | Quy ước |
|---|---|
| Base | `/api/v1/**`; JSON UTF-8; thời gian ISO-8601 UTC (`2026-11-09T03:30:00Z`), FE hiển thị `Asia/Ho_Chi_Minh` |
| Auth | `Authorization: Bearer <JWT>` |
| Idempotency | Header **`Idempotency-Key`** *bắt buộc* ở `POST /attendance/*`; *tùy chọn* ở `POST/DELETE` đăng ký (`A-QE8-03`). Cùng key + cùng payload ⇒ trả response đã lưu, **không** tính thêm lượt; cùng key khác payload ⇒ `400 VALIDATION_FAILED` (so `payload_hash` SHA-256) |
| Phân trang | `page`, `size`, `sort` ⇒ `Page<T>` |
| Optimistic lock | `version` bắt buộc ở `PUT /events/{id}` (`A-001`); lệch ⇒ `409 VERSION_CONFLICT` |
| Tương quan | `traceId` trong `ApiError` + `audit_logs.request_id` |

### 5.2 Envelope lỗi `ApiError`

```json
{ "code": "ERROR_CODE", "message": "Thông báo tiếng Việt thân thiện", "details": {}, "traceId": "uuid", "timestamp": "2026-11-28T08:30:00Z" }
```

`details.fields = {tên_trường: lý_do}` cho `VALIDATION_FAILED`; với lỗi tính lượt thử: `details = {method, attemptCount, maxAttempts, remainingAttempts, canRetry}`. **Nguồn mã lỗi chuẩn:** [`error-codes.md`](../api/error-codes.md) (BE: `common/ErrorCode.java`). Không bao giờ lộ stack trace, token, mật khẩu.

Bảng mã lỗi chốt (rút gọn — đầy đủ ở `error-codes.md`):

| HTTP | Mã | Ghi chú |
|---|---|---|
| 400 | `VALIDATION_FAILED` | thay `MISSING_HEADER`; dùng cho `IDEMPOTENCY_PAYLOAD_MISMATCH` |
| 401 | `UNAUTHENTICATED`, `INVALID_CREDENTIALS`, `SESSION_REVOKED`, `SESSION_EXPIRED` *(S2+)* | |
| 403 | `FORBIDDEN`, `NOT_IN_AUDIENCE`, `NOT_REGISTERED`, `STUDENT_PENALIZED` *(S3)*, `OAUTH_DOMAIN_NOT_ALLOWED`, `OAUTH_ACCOUNT_NOT_PROVISIONED`, `OAUTH_IDENTITY_MISMATCH` *(S3)* | |
| 404 | `NOT_FOUND` | cả khi "không có quyền xem" (không lộ tồn tại) |
| 409 | `EVENT_NOT_PUBLISHED`, `REGISTRATION_CLOSED`, `CAPACITY_FULL` *(chỉ S1)*, `PREVIEW_REQUIRED`, `PREVIEW_OUTDATED`, `VERSION_CONFLICT`, `CANCELLATION_CUTOFF_PASSED`, `ATTENDANCE_NOT_OPEN`, `ALREADY_CHECKED_IN`, `ATTEMPT_LIMIT_REACHED` | |
| 422 | `QR_MALFORMED`, `QR_BAD_SIGNATURE`, `QR_WRONG_EVENT`, `QR_EXPIRED`, `QR_FROM_FUTURE`, `GPS_OUT_OF_RANGE`, `INVALID_EVIDENCE_FILE`, `OFFLINE_SYNC_WINDOW_EXPIRED` | `counted=true`: QR_*, GPS_OUT_OF_RANGE, OFFLINE_SYNC_WINDOW_EXPIRED |
| 500 | `INTERNAL_ERROR` | |

> Import dùng mã riêng `FILE_*` (400/413/415/422) và `ROW_*` (trong `ImportReport` HTTP 200) — xem [`import-contract/student-import-contract.md`](../import-contract/student-import-contract.md) §6.3.

### 5.3 Catalog endpoint

**✅ S1 — đã đóng băng** ([`sprint1-contract.md`](../api/sprint1-contract.md)):

| Method | Path | Vai trò | Ghi chú |
|---|---|---|---|
| POST | `/auth/login` | Public | `{loginId,password}` → `{accessToken,expiresAt,user}` |
| POST | `/auth/logout` | Auth | `204` |
| GET | `/auth/me` | Auth | |
| GET | `/classes` | EVENT_OWNER | danh sách lớp để chọn audience |
| POST / PUT | `/events`, `/events/{id}` | EVENT_OWNER | `EventUpsert (+version)`; sửa `DRAFT` |
| GET | `/events/{id}/preview` | EVENT_OWNER | đặt `previewed_version` |
| POST | `/events/{id}/publish` | EVENT_OWNER | `{confirm:true, previewVersion}` |
| GET | `/events`, `/events/{id}` | STUDENT/EVENT_OWNER | lọc `q`, `activityType`, `page`, `size` |
| POST | `/events/{id}/registrations` | STUDENT | `201` mới / `200` lặp (`alreadyRegistered`) |
| GET | `/events/{id}/registrations/me` | STUDENT | |
| GET | `/events/{id}/qr` | EVENT_OWNER | `{token,epoch,validUntil,rotationSeconds,serverTime}` |
| POST | `/events/{id}/attendance/qr` | STUDENT | `{token}` + `Idempotency-Key` |
| GET | `/events/{id}/attendance/me` | STUDENT | khôi phục trạng thái & lượt thử sau reload |
| GET | `/me/history` | STUDENT | `Page<HistoryItem>` |

**🔲 S2–S3 — Đã đóng băng trong [`sprint2-contract.md`](../api/sprint2-contract.md):** (đặt theo quy ước REST hiện có; mọi thay đổi path/body phải cập nhật contract và ghi rõ lý do trong PR). Gồm `PATCH /api/v1/events/{id}/state` (`OPEN_REG|CLOSE_REG|OPEN_ATT|CLOSE_ATT|AUTO_ATT`, với `OPEN_ATT`/`AUTO_ATT` trong `[attendanceOpenAt, attendanceCloseAt]`), `POST /api/v1/events/{id}/cancel`, `DELETE /api/v1/events/{id}/registrations/me`, và toàn bộ endpoint dưới đây:

| Nhóm | Method & Path | Vai trò | UC / QE |
|---|---|---|---|
| Event | `GET /activity-categories`; `PATCH /events/{id}/state`; `POST /events/{id}/cancel`; `DELETE /events/{id}` (chỉ DRAFT); `GET /events/calendar?view=&from=&to=`; `GET /events/{id}/participants` | Auth / OWNER; calendar: STUDENT/OWNER/CVHT | UC004–008 · QE-12/32/102/75/105 |
| Registration | `DELETE /events/{id}/registrations/me` (hủy / rút hàng chờ) | STUDENT | UC011 · QE-40 |
| Attendance | `POST /events/{id}/attendance/gps`; `POST /events/{id}/attendance/evidence` (multipart); `POST /events/{id}/attendance/proxy` (multipart); `POST /events/{id}/attendance/offline-sync` (batch offline duy nhất) | STUDENT | UC016/017/019 · QE-55/42/19/33/76..78 |
| Evidence review | `GET /review/evidences?eventId=&status=PENDING`; `GET /review/evidences/{id}/file`; `POST /review/evidences/{id}/approve`; `POST /review/evidences/{id}/reject {reason}` | BCS (`file`: BCS/CVHT/OWNER/SV chủ) | UC020/029 · QE-43/24 |
| Appeal | `POST /events/{id}/appeals` (`NO_SHOW_WAIVER` tuyến thẳng `EVENT_OWNER`, khác → `CVHT`); `POST /appeals/{id}/escalate`; `GET /advisor/appeals`; `POST /advisor/appeals/{id}/decide`; `GET /owner/appeals`; `POST /owner/appeals/{id}/decide` | STUDENT / CVHT / OWNER | UC022–024 · QE-59/60 |
| Restriction | `POST /restrictions/{id}/lift` | OWNER | UC014 · QE-14 |
| Admin account | `GET/POST/PATCH /admin/users/**`; `POST/DELETE /admin/class-assignments/{bcs|advisor}/{id?}` | SYSTEM_ADMIN | UC002 · QE-35/73/103 |
| Auth S2/S3 | `POST /auth/refresh`; `POST /auth/google`; `POST /auth/change-password`; `POST /auth/forgot-password`; `POST /auth/reset-password` | Public/Auth | UC001 · QE-30/73/74 |
| Import | `POST /admin/imports/{departments|specializations|intake-programs|classes|students}` (multipart) | SYSTEM_ADMIN | UC025/026 · QE-104/62 |
| Export | `GET /events/{id}/export?format=csv|xlsx` | OWNER/ADMIN | UC027 · QE-63 |
| Audit | `GET /admin/audit-logs?…` | SYSTEM_ADMIN | UC028 · QE-23 |
| Notification | `GET /me/notifications?unreadOnly=&page=&size=`; `PATCH /me/notifications/{id}/read`; `PATCH /me/notifications/read-all` | Auth (mọi vai trò) | `QE-101` (`REQ-EVT-024`) |

---

## 6. Thiết kế kỹ thuật cho các luồng khó

### 6.1 Giữ suất nguyên tử & Waiting List (UC010–012)

- **Một sự thật ở mức DB.** Không check-then-write. Claim pool: `UPDATE event_pools SET used = used + 1 WHERE id = :p AND used < capacity`; claim tổng: `UPDATE events SET registered_count = registered_count + 1 WHERE id = :e AND registered_count < quota_total` — cùng một giao dịch (`TransactionTemplate`). S1 đã có `INSERT … ON CONFLICT DO NOTHING` + `UPDATE … WHERE registered_count < quota_total`.
- **Thuật toán phân bổ** (`quota-rules.md` A1–A9): duyệt pool phù hợp scope theo `priority ASC`; pool đầy + `allow_overflow=true` ⇒ thử pool kế; pool đầy + `allow_overflow=false` ⇒ **dừng, WAITING của chính pool đó**; hết mọi pool ⇒ WAITING ở pool ưu tiên cao nhất phù hợp; claim pool OK nhưng quota tổng đầy ⇒ **WAITING_LIST (không 409)**; `reserved_until` chưa hết ⇒ không cấp cho đăng ký thường; không thuộc pool nào ⇒ `403 NOT_IN_AUDIENCE`.
- **Thứ tự chờ:** `UPDATE events SET next_wait_order = next_wait_order + 1 … RETURNING` → `registrations.wait_order` (đồng thời với `waiting_at`); index `ix_registrations_waitlist`.
- **Đôn:** `SELECT … FROM registrations WHERE event_id=:e AND pool_id=:p AND status='WAITING_LIST' ORDER BY wait_order FOR UPDATE SKIP LOCKED LIMIT 1` trong **cùng giao dịch** với hoàn suất; re-check (ACTIVE, không ban `student_restrictions`, đúng scope); bỏ qua ⇒ ghi audit `WAITLIST_PROMOTE_SKIPPED` kèm lý do; thành công ⇒ audit `WAITLIST_PROMOTED` + `outbox_events` (`NOTIFY_WAITLIST_PROMOTED`).
- **Hủy:** `REGISTERED` chặn khi `!now.isBefore(startAt − 12h)`; hoàn suất về **đúng `pool_id`**, giảm `registered_count`; `WAITING_LIST` miễn mốc, không chạm quota.
- **Sửa quota sau khi có đăng ký** (`A-EVT-01`): tăng ⇒ auto-promote cùng giao dịch; giảm chỉ khi `≥ used` / `≥ Σ used`.
- **Test bắt buộc:** C1–C7 trong `quota-rules.md` §8 (tranh suất cuối, 2 hủy song song, hủy đúng mốc, claim OK/tổng đầy, mandatory không fall-through, double-click, scopeRef không tồn tại).

### 6.2 Dynamic QR (UC015) ✅ S1

- Token: `qr1.<eventId>.<epoch>.<base64url(HMAC-SHA256(secret, "qr1."+eventId+"."+epoch))>`; `epoch = floor(serverEpochSeconds / 10)`.
- Hợp lệ khi `epoch ∈ {E, E−1}` với `E−1` chỉ trong **grace 3 s** đầu epoch hiện tại; `epoch > E` ⇒ `QR_FROM_FUTURE`. So chữ ký bằng **so sánh thời gian hằng số**. Secret **chỉ** ở BE (`QR_SIGNING_SECRET`), ≥ 256 bit.
- Chặn lặp độc lập chữ ký: kiểm `NOT_REGISTERED`, `ALREADY_CHECKED_IN`, attempts.

### 6.3 Điểm danh nhất quán & idempotent (UC018) ✅ S1 → hoàn thiện S2

- Tuần tự hóa theo `(event_id, student_id)` bằng `pg_advisory_xact_lock` — không khóa bảng.
- `attendance_attempts` lưu `(event_id, student_id, idempotency_key)` **UNIQUE** + `http_status` + `response_body` (đã khử nhạy cảm) + `payload_hash` ⇒ replay trả kết quả cũ.
- Ràng buộc đích: `uq_attendances_valid` (partial unique `status='ACCEPTED'`).
- **ARCH-A06:** không giữ 2 connection HikariCP lồng nhau (`REQUIRES_NEW`) trên luồng nóng P1 ⇒ dùng `TransactionTemplate`/`CheckInResult`; audit ngoài giao dịch giữ khóa (`A-QE8-01`). Pool mặc định `DB_POOL_SIZE=30`.

### 6.4 GPS (UC016) 🔲 S2

- FE gửi `{lat, lng, accuracy}` (không gửi "đã trong bán kính"). BE: kiểm tọa độ hữu hạn trong miền hợp lệ, tính **Haversine** tới `(gps_lat, gps_lng)` của sự kiện; `≤ allowed_radius_meters` ⇒ `ACCEPTED` (kèm các điều kiện khác); ngược lại `422 GPS_OUT_OF_RANGE` (`counted=true`).
- **Cờ Suspicious** (`attendances.suspicious_flag`, `suspicious_reason`): đặt khi tín hiệu đáng ngờ nhưng vẫn hợp lệ; **không tự Reject** trong MVP. Ngưỡng accuracy/vận tốc là `TBD-ATT-03` (Open) ⇒ đặt thành **cấu hình**, không hard-code.
- Quyền vị trí chỉ xin khi người dùng bấm điểm danh GPS.

### 6.5 Evidence & Proxy (UC017, UC020) 🔲 S2

- **`EvidenceStoragePort`** (`put/get/delete/exists`), adapter `LocalPrivateFsEvidenceStorage`: lưu **ngoài web root**, khóa lưu trữ = **UUID** (`storage_key`), không dùng tên file client; chống path traversal.
- Kiểm tra: đọc được ảnh, **magic bytes** JPEG/PNG (không tin extension/`Content-Type`), `< 5 MB` (5.242.880 byte). Lưu ý `spring.servlet.multipart.max-file-size=10MB` chỉ là trần container; **giới hạn nghiệp vụ < 5 MB phải được service kiểm**.
- Phục vụ ảnh **qua BE** có kiểm quyền tại thời điểm truy xuất (SV chủ; BCS lớp được giao; CVHT/Owner khi có nghiệp vụ), header `Cache-Control: private, no-store`; **không** URL công khai. Export không chứa ảnh/URL.
- State: upload ⇒ `attendance_evidences` + `attendances(status=PENDING, method=EVIDENCE|PROXY_EVIDENCE)`; Approve ⇒ `ACCEPTED`; Reject ⇒ lý do ≤ 255 ký tự; **QR/GPS `ACCEPTED` ghi đè** Evidence `PENDING` ⇒ `REJECTED` với `rejection_reason='SUPERSEDED_BY_ACCEPTED'`.
- Duyệt đồng thời: chỉ một quyết định thắng (`UPDATE … WHERE status='PENDING'` kiểm số dòng; hoặc `@Version`), người sau nhận kết quả hiện có/`409`.

### 6.6 Offline Store-and-Forward (UC019) 🔲 S3 — `D-6`

- **Cấm Offline Prefetch.** Client chỉ lưu thứ **đã quét/đo được lúc offline**.
- **Client (IndexedDB):** mỗi mục `{idempotencyKey, userId, eventId, method, payload(token|lat,lng,accuracy,capturedAt|fileBlob), createdAt, state: PENDING_SYNC|SYNCED|REJECTED}`; chỉ hiển thị "Chờ đồng bộ" **sau khi ghi IndexedDB thành công**, thất bại ⇒ báo "chưa lưu" (`ATT-020`); khóa theo `userId` (không lẫn tài khoản); sync khi `online` + phiên hợp lệ, bắt đầu ≤ 10 s (`NFR-PERF-006`).
- **Server:** xác thực lại danh tính, `REGISTERED`, sự kiện, `events.allow_offline_sync=true`; **QR**: chữ ký + `eventId` + `epoch` đã ký theo chính sách sync (không dùng timestamp client làm bằng chứng duy nhất); **GPS**: toàn vẹn + Haversine; method lưu `OFFLINE_QR`/`OFFLINE_GPS`; gửi sau `attendance_close_at` ⇒ `is_offline_late_sync=true`; quá `attendance_close_at + 24h` ⇒ `422 OFFLINE_SYNC_WINDOW_EXPIRED`; Evidence từ hàng đợi ⇒ vẫn `PENDING`.
- Mục bị sửa/token sai/quá hạn ⇒ từ chối, **lưu kết quả**, FE hiển thị lý do — không báo thành công giả. Hash payload offline **không** là bằng chứng tuyệt đối vị trí/thời gian (`NFR-SEC-010`).

### 6.7 No-show job (UC014) 🔲 S3

`@Scheduled` + outbox/`SKIP LOCKED`. Điều kiện chạy cho từng sự kiện: `now ≥ MAX(attendance_close_at + 24h, COALESCE(evidence_deadline, attendance_close_at))`. Đối tượng: `registrations.status='REGISTERED'` **và** không có `attendances.status='ACCEPTED'`. Loại trừ: sự kiện `CANCELLED`; Waiting List chưa đôn; `CANCELLED`; có Evidence `PENDING`; có Appeal vòng 1 đang mở (**tạm dừng**). Hiệu lực: `registrations.status='NO_SHOW'` + `student_restrictions(banned_until = MAX(current, now+7d))` + audit. Chạy lại phải **idempotent**.

### 6.8 Khiếu nại 2 vòng (UC022–024) 🔲 S2

- `appeals(round 1|2, parent_appeal_id, t0_anchor_at, deadline_at, status, decided_by/role/note/at)`, `UNIQUE(event_id, student_id, round)`.
- **Đẩy ra ngoài giao dịch chính:** sau khi commit hoặc dùng `outbox_events` (`NotificationOutboxHandler`, job no-show, job retention), không giữ khóa pool hay kết nối HikariCP (`AttendanceService` dùng `TransactionTemplate` trước khi gọi `auditService.record(...) REQUIRES_NEW`).
- **Xử lý khiếu nại (`QE-59`/`QE-60`):** `T0` = `reviewed_at` (Evidence bị Reject) / `attendance_close_at` / thời điểm no-show. Đơn chứng minh có tham gia đi **CVHT** R1 (`assigned_role = 'CVHT'`, `T0 + 5 ngày`, nếu `ACCEPTED` tự động cập nhật `attendances`→`ACCEPTED` + gỡ `student_restrictions` sự kiện đó + thông báo `EVENT_OWNER`; R2 phúc khảo tới **EVENT_OWNER** `+3 ngày` không vượt `T0 + 30 ngày` `23:59:59 GMT+7`). Đơn `NO_SHOW_WAIVER` tuyến thẳng 1 vòng tới **EVENT_OWNER** (`assigned_role = 'EVENT_OWNER'`, `round = 1`). Lỗi khi xử lý ⇒ rollback toàn bộ (`REV-019`); quyết định lặp ⇒ trả kết quả cũ; quá SLA nội bộ chỉ **cảnh báo**.

### 6.9 Retention Evidence (UC029) 🔲 S3

Job theo lô: chọn Evidence có `events.end_at + 150 ngày < now` **và** không thuộc Appeal mở; copy sang backup ⇒ **đọc lại xác minh** (`backup_verified_at`) ⇒ rồi mới xóa online (`deleted_at`, `archived_at`). Backup lỗi ⇒ giữ online, ghi lỗi + alert, chạy lại an toàn. `attendances` và `audit_logs` **không** bị xóa.

### 6.10 Import / Export 🔲 S2–S3

- Import (`commons-csv`, POI): chỉ SYSTEM_ADMIN; 2 profile cột — QNU (45 cột) và Template chuẩn (12 cột); lỗi cấp tệp ⇒ từ chối cả tệp; lỗi cấp dòng ⇒ bỏ qua dòng, báo `ImportReport`; idempotent (tạo mới/cập nhật/không đổi/lỗi); thứ tự dòng không làm hỏng quan hệ cha–con; MSSV đọc như **chuỗi** (giữ số 0 đầu); `allowClassTransfer=false` mặc định. Chi tiết: [`import-contract/`](../import-contract/README.md).
- Export: lọc & phân quyền ở server; CSV **UTF-8** (cân nhắc BOM cho Excel); chống **formula injection** (tiền tố `'` với ô bắt đầu `= + - @`); không chứa ảnh/URL Evidence.

---

## 7. Tác vụ nền & Outbox

| Thành phần | Thiết kế |
|---|---|
| `outbox_events` | `(event_type, payload jsonb, status PENDING|PROCESSED|DEAD_LETTER, retry_count, next_attempt_at)`; ghi **trong cùng giao dịch** nghiệp vụ |
| Poller | `@Scheduled`, `SELECT … FOR UPDATE SKIP LOCKED`, backoff theo `next_attempt_at`, quá ngưỡng ⇒ `DEAD_LETTER` + cảnh báo |
| Worker | `NOTIFY_*` (hủy sự kiện, đôn suất, kết quả khiếu nại), `NO_SHOW`, `EVIDENCE_RETENTION` |
| Nguyên tắc | Tác vụ nền **không giữ khóa** quota/attendance khi gọi dịch vụ ngoài; lỗi thông báo **không** làm hỏng dữ liệu nghiệp vụ (`NFR-PERF-007`); mục tiêu ≥ 95% thông báo truy vấn được ≤ 60 s `[Đề xuất]` |

---

## 8. Bảo mật (tóm tắt yêu cầu bắt buộc)

| # | Yêu cầu | Tham chiếu |
|---|---|---|
| S-1 | Server-authoritative: thời gian/quyền/quota; không tin `role`/`studentId`/timestamp client | `R9`, `NFR-PERF-008` |
| S-2 | Mật khẩu băm một chiều có salt (BCrypt cost 12 ở S1; thông số cuối `TBD-SEC-01`); không log mật khẩu/JWT/QR token đầy đủ | `R7`, `NFR-SEC-003/012` |
| S-3 | TLS ≥ 1.2 giữa client–server và dịch vụ nhạy cảm; HSTS ở prod | `NFR-SEC-005` |
| S-4 | Secret chỉ qua biến môi trường; `.env.example` chỉ chứa giá trị dev; fail-fast khi thiếu/yếu | `R7`, `NFR-SEC-006` |
| S-5 | Cookie phiên `Secure; HttpOnly; SameSite=Lax` + CSRF cho các endpoint dùng cookie (refresh) | `NFR-SEC-004/009` |
| S-6 | Kiểm tra tệp theo magic bytes, kích thước, tên (không path traversal); không thực thi tệp tải lên | `NFR-SEC-008` |
| S-7 | Chống injection/XSS; Bean Validation mọi DTO; escape công thức khi export | `NFR-SEC-009` |
| S-8 | Kho Evidence riêng tư, kiểm quyền mỗi lần truy xuất, không URL công khai | `NFR-SEC-007` |
| S-9 | `audit_logs` append-only (trigger `trg_audit_logs_immutable`); log không chứa bí mật | `NFR-SEC-012` |
| S-10 | CORS chỉ origin trong `CORS_ALLOWED_ORIGINS`; Swagger/OpenAPI **tắt** ngoài `dev` | `application.yml` |
| S-11 | Cảnh báo vận hành: truy cập trái quyền lặp lại, lỗi ký token, lỗi toàn vẹn offline, lệch đồng hồ, lỗi backup/retention | `NFR-SEC-014` |
| S-12 | Cổng bảo mật trước phát hành: không còn lỗ hổng Critical/High chưa xử lý `[Đề xuất]`; quét phụ thuộc | `NFR-SEC-015`, `TBD-SEC-04` |
| S-13 | Dữ liệu cá nhân: thông báo mục đích/thời hạn trước khi gửi GPS/ảnh; **chờ `TBD-SEC-03` trước khi dùng dữ liệu thật** | `NFR-SEC-011`, `OTH-LEGAL-001` |

---

## 9. Hiệu năng & độ tin cậy

> Tất cả ngưỡng là **[Đề xuất]** trừ khi ghi khác (PRD §8). Đo bằng JMeter/`jmeter-maven-plugin`; báo cáo phải nêu cỡ mẫu, thành công/thất bại, cách tính percentile, **không loại mẫu chậm**.

| Hạng mục | Yêu cầu | Biện pháp kỹ thuật |
|---|---|---|
| Tải P1 (3.000 điểm danh/60 s, đỉnh 100 req/s) | Lỗi kỹ thuật ≤ 1%; p95 ≤ 2 s, p99 ≤ 5 s | Advisory lock theo `(event, student)`; index; không connection lồng; phân trang; giới hạn tác vụ nặng; `DB_POOL_SIZE` đo & chỉnh |
| Dữ liệu thử | ≥ 3.000 SV + ≥ 30.000 bản ghi đăng ký/attendance mô phỏng; **không** dữ liệu cá nhân thật | Seeder tải |
| Đồng hồ | Lệch giữa các nút ≤ 1 s; cảnh báo khi vượt; **không** tự kéo dài token | NTP + giám sát; mọi service dùng bean `Clock` |
| Khởi động lại | Giao dịch đã commit không mất; hàng đợi offline còn sau đóng/mở app | Postgres bền vững; IndexedDB |
| Sẵn sàng / phục hồi | 99,5%/tháng; RPO ≤ 15 phút, RTO ≤ 4 giờ | WAL/PITR + backup Evidence; diễn tập restore (`TBD-NFR-03`) |
| Quan sát | Mã tương quan `traceId`; metric latency, lỗi, số sync chờ, thông báo chờ, giao dịch quota lỗi, kết quả backup | Actuator + log có cấu trúc `[Assumption: công cụ giám sát chưa chọn]` |
| Mở rộng nhiều nút | Quota nguyên tử, thứ tự chờ và chống attendance trùng **không** phá vỡ | Mọi bất biến nằm ở DB (UPDATE có điều kiện, unique partial index, advisory lock) — không dùng cache cục bộ |

---

## 10. Môi trường, cấu hình & CI/CD

### 10.1 Biến môi trường (từ `.env.example` / `application.yml`)

| Biến | Mặc định dev | Ghi chú |
|---|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `DB_PORT`, `DB_NAME`, `DB_POOL_SIZE` | `postgres:17-alpine` qua `compose.yaml` | pool mặc định 30 |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:3000,http://localhost:5173` | |
| `JWT_SECRET`, `JWT_ACCESS_TOKEN_VALIDITY_SECONDS` | ≥ 256 bit; `28800` | fail-fast ngoài dev/demo/test |
| `QR_SIGNING_SECRET`, `QR_EPOCH_SECONDS`, `QR_GRACE_PERIOD_SECONDS` | `10`, `3` | |
| `UPLOAD_MAX_FILE_SIZE`, `UPLOAD_MAX_REQUEST_SIZE` | `10MB`, `12MB` | trần container; **giới hạn nghiệp vụ < 5 MB** |
| `SEED_DEMO_DATA`, `DEMO_PASSWORD` | `true`, `Demo@12345` | **chỉ dev/demo** |
| `APP_GOOGLE_ALLOWED_DOMAINS` 🔲 | `st.qnu.edu.vn,qnu.edu.vn` | + `GOOGLE_CLIENT_ID/SECRET` (`Q-AUTH-03` Open) |
| `OFFLINE_SYNC_MAX_WINDOW` 🔲 | `24h` | `[Đề xuất tên biến]` |
| Evidence storage 🔲 | thư mục private + retention `150d` | `[Đề xuất tên biến]` |

FE: `VITE_API_URL=/api/v1`; Vite dev proxy `/api → http://localhost:8080`.

### 10.2 Lệnh build/kiểm tra bắt buộc trước commit (`R5`)

```powershell
# BE (c:\Workspaces\QNU-Events-BE)
.\mvnw.cmd -B -ntp verify                 # unit test + build (pom.xml chưa cài spotless plugin)
.\mvnw.cmd -B -ntp verify -Pintegration   # + integration test (cần PostgreSQL 17)

# FE (c:\Workspaces\QNU-Events-FE)
npm run lint ; npm run test ; npm run build ; npm run typecheck
```

### 10.3 Chiến lược kiểm thử (đã có công cụ)

| Tầng | Công cụ | Trọng tâm |
|---|---|---|
| Unit | JUnit 5 | Validator, `QrTokenService`, thuật toán phân bổ pool, tính hạn khiếu nại |
| Integration (PostgreSQL 17) | `*IT`, MockMvc, Spring Security Test | Đồng thời (tranh suất cuối), idempotency, RBAC phủ định, migration |
| API | Bruno collection | Contract & regression |
| FE | Vitest + Testing Library | Component, trạng thái, hook |
| E2E / UI | Playwright, Selenium | Luồng đăng ký, điểm danh, 320 px, bàn phím |
| Tải | JMeter (`jmeter-maven-plugin`) | P1/P2/P3 (`QE-46`) |

Bộ test **bắt buộc** (`NFR-QUAL-009`): phân quyền phủ định, quota biên, hủy tại mốc 12h, attempts 0–4, QR tại biên token, GPS tại biên bán kính, Evidence tại hạn, sync lặp, hai reviewer, retention lỗi. **Cấm** `@Disabled`, xóa assertion, `-DskipTests` (`R2`); fail 3 lần liên tiếp ⇒ ghi `BLOCKERS.md` và dừng.

### 10.4 Triển khai

- **Dev:** `docker compose up -d --wait postgres` + `.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev"`; FE `npm run dev`.
- **Staging/Prod:** `QE-84` (Staging + CI/CD) ở Sprint 3; **hạ tầng đích chưa chốt** (`TBD-OTH-01`) ⇒ không viết giả định cứng. Yêu cầu tối thiểu: TLS, secret ngoài mã nguồn, backup DB + Evidence, tách dữ liệu/bí mật giữa môi trường, hướng dẫn restore (`OTH-OPS-001`).

---

## 11. Bản ghi quyết định kỹ thuật (kèm lý do)

| ID | Quyết định | Lý do | Nguồn |
|---|---|---|---|
| T-01 | Modular Monolith + PostgreSQL 17 | Bất biến cần ACID; quy mô 3.000 SV; ít vận hành | `ARCH-A01` |
| T-02 | JWT HS256 + `auth_session` tra mỗi request | Thu hồi tức thì mà vẫn stateless ở lớp HTTP | `QE-64`, `QE-36` |
| T-03 | Outbox thay vì gọi dịch vụ ngoài trong giao dịch | Không giữ khóa quota/attendance; lỗi thông báo không phá dữ liệu | `ARCH-A02` |
| T-04 | `event_pools` (1 seat = 1 pool) thay mô hình hai bảng allocation | Hoàn suất đúng pool, đơn giản hóa bất biến | `D-4` |
| T-05 | `wait_order` + `SKIP LOCKED` | FIFO không hòa; đôn song song không trùng | `D-4` |
| T-06 | Store-and-Forward 24h, cấm Prefetch | Token QR 13 s không thể tải trước an toàn; vẫn hỗ trợ mất mạng | `D-6` |
| T-07 | Trần 3 attempts dùng chung kênh tự động; Evidence tách riêng | Chống dò token nhưng vẫn có đường dự phòng | `D-7` |
| T-08 | Evidence qua `EvidenceStoragePort`, Local Private FS mặc định | Riêng tư; thay MinIO/S3 không đổi nghiệp vụ | `D-8` |
| T-09 | Appeal 3 tầng BCS → CVHT → OWNER; không auto-decide khi quá SLA | Thẩm quyền rõ, tránh quyết định tự động sai | `D-2`, `D-9` |
| T-10 | Chỉ SYSTEM_ADMIN import/CRUD dữ liệu nền | Giảm rủi ro dữ liệu gốc | `D-3` |
| T-11 | Allowlist domain khớp chính xác, không `endsWith` | Chặn miền con giả mạo | `D-10` |
| T-12 | `Σ capacity ≤ quota_total`, publish yêu cầu preview đúng phiên bản | Tránh cấu hình sai đi vào đăng ký | `D-4`, `REQ-EVT-012` |

> Mọi quyết định kỹ thuật **mới** chưa có ở bảng này phải ghi vào [`docs/decisions.md`](../decisions.md) dưới dạng **Assumption (chưa duyệt)** (`R11`).
