# 05 · Backend Schema Document · QNU Events

> **Bộ tài liệu Vibe Coding (6/6):** [01 PRD](01-prd.md) · [02 TRD](02-trd.md) · [03 App Flow](03-app-flow.md) · [04 UI/UX Brief](04-ui-ux-design-brief.md) · **05 Backend Schema** · [06 Implementation Plan](06-implementation-plan.md)
>
> **Nguồn (đã đọc trực tiếp):** [`V1__sprint1_core_schema.sql`](../../src/main/resources/db/migration/V1__sprint1_core_schema.sql) (134 dòng — **bất biến**), [`Design/v2-schema-blueprint.md`](../Design/v2-schema-blueprint.md) (**APPROVED 30/11/2026**, đóng băng cho Sprint 2–3), [`Design/erd.md`](../Design/erd.md), [`Design/quota-rules.md`](../Design/quota-rules.md), `SRS v1.2` (`OTH-DATA-001..004`, `REQ-DATA-*`).
>
> ## ⚠️ Quy tắc sắt về migration (AGENTS.md `R6`, `R8`)
> 1. **Không bao giờ sửa `V1__sprint1_core_schema.sql`** (đã merge ⇒ bất biến). Mọi thay đổi cấu trúc là **file migration mới**.
> 2. **Chỉ Agent A0 (Trần Thanh Cường, `@GMIOS25`) được tạo `V2__sprint2_core_extensions.sql`** — **một file duy nhất**, tổng hợp toàn bộ lược đồ ở §3 phần "V2". Các file rời kiểu `V2__event_pools.sql` trên PR `#10/#11/#12` **bị loại bỏ** (vi phạm R6). Agent khác cần cột/bảng mới ⇒ mở thảo luận trong PR, **không tự tạo migration**.
> 3. JPA chạy `ddl-auto: validate` ⇒ entity phải khớp schema chính xác.
>
> **Nhãn:** `V1` = đã có trong DB · `V2` = blueprint đã duyệt, **chưa** có file migration · `GAP` = SRS/App Flow cần nhưng **blueprint chưa định nghĩa** (xem §9 — chỉ A0 xử lý, `R11`/`R12`) · `[Đề xuất]` = gợi ý chưa duyệt.

---

## 1. Quy ước chung

| Mục | Quy ước |
|---|---|
| DBMS | PostgreSQL 17; Flyway quản lý; `clean-disabled: true` |
| Khóa chính | `uuid PRIMARY KEY DEFAULT gen_random_uuid()` (trừ bảng liên kết dùng khóa ghép) |
| Thời gian | `timestamptz` (lưu tuyệt đối/UTC; hiển thị `Asia/Ho_Chi_Minh`); JDBC `time_zone: UTC` |
| Trạng thái/enum | `varchar` + `CHECK (… IN (…))` (không dùng `ENUM` của Postgres, dễ migrate) |
| Tên | `snake_case`; bảng số ít/ghép theo domain (`event_pools`, `student_restrictions`…); khóa duy nhất `uq_*`; index `ix_*`; ràng buộc `ck_*` |
| Xóa | **Không xóa cứng** dữ liệu nghiệp vụ; `ON DELETE CASCADE` chỉ cho bảng con thuần phụ thuộc (`user_role`, `event_audience`). Hủy = đổi trạng thái. `audit_logs` cấm UPDATE/DELETE bằng trigger |
| Tách trạng thái | Event / Registration / Attendance / Attempt / Appeal / Offline là các trục riêng (`OTH-DATA-002`) |
| Bất biến ở DB | Mọi bất biến quan trọng **nằm ở DB** (CHECK, UNIQUE partial index, UPDATE có điều kiện) — không chỉ ở UI/service (`OTH-DATA-001`) |
| Dữ liệu cá nhân | `student_profile` (email cá nhân, ngày sinh, CCCD) — truy cập tối thiểu; **không** trả ra API cho sinh viên khác; không log |

---

## 2. Sơ đồ ERD đích (V1 + V2)

```mermaid
erDiagram
    org_department ||--o{ org_department : "parent"
    org_department ||--o{ org_specialization : "có ngành"
    org_department ||--o{ intake_program : ""
    org_specialization ||--o{ intake_program : ""
    org_department ||--o{ org_class : ""
    org_specialization ||--o{ org_class : ""
    org_class ||--o{ app_user : "thuộc lớp"
    org_class ||--o{ event_audience : ""
    org_class ||--o{ bcs_class_assignment : ""
    org_class ||--o{ advisor_class_assignment : ""

    app_user ||--o{ user_role : "vai trò"
    app_user ||--o{ auth_session : "phiên"
    app_user ||--|| student_profile : "hồ sơ SV"
    app_user ||--o{ bcs_class_assignment : "BCS"
    app_user ||--o{ advisor_class_assignment : "CVHT"
    app_user ||--o{ events : "owner"
    app_user ||--o{ registrations : ""
    app_user ||--o{ attendances : ""
    app_user ||--o{ attendance_attempts : ""
    app_user ||--o{ attendance_evidences : "student / submitted_by / reviewed_by"
    app_user ||--o{ appeals : ""
    app_user ||--o{ student_restrictions : ""
    app_user ||--o{ audit_logs : "actor"

    events ||--o{ event_audience : ""
    events ||--o{ event_pools : "1 seat = 1 pool"
    events ||--o{ registrations : ""
    events ||--o{ attendances : ""
    events ||--o{ attendance_attempts : ""
    events ||--o{ attendance_evidences : ""
    events ||--o{ appeals : ""
    events ||--o{ student_restrictions : "source_event"
    event_pools ||--o{ registrations : "pool_id"
    attendances ||--o{ attendance_evidences : ""
    attendances ||--o{ appeals : ""
    appeals ||--o| appeals : "parent (vòng 1 → 2)"
    appeals ||--o{ student_restrictions : "paused_by"
```

> `outbox_events` độc lập (không FK) — phát hành sự kiện phụ sau commit.

---

## 3. Danh mục bảng (Table Catalog)

> Cột `Nguồn`: `V1` cột đã có · `V2` cột/bảng thêm trong blueprint · `GAP` xem §9.

### 3.1 Danh tính, vai trò & phiên

#### `app_user`
| Cột | Kiểu | Ràng buộc | Nguồn | Ghi chú |
|---|---|---|---|---|
| `id` | uuid | PK | V1 | |
| `login_id` | varchar(50) | NOT NULL, UNIQUE | V1 | MSSV hoặc username (5–50, `[A-Za-z0-9._]` — kiểm ở app) |
| `password_hash` | varchar(100) | NOT NULL | V1 | BCrypt cost 12 |
| `full_name` | varchar(150) | NOT NULL | V1 | |
| `student_code` | varchar(30) | UNIQUE | V1 | MSSV (giữ số 0 đầu ⇒ kiểu chuỗi) |
| `class_id` | uuid | FK→`org_class` | V1 | Lớp của SV |
| `status` | varchar(20) | NOT NULL DEFAULT `ACTIVE`, CHECK `ACTIVE|LOCKED` | V1 | Khóa quản trị |
| `created_at`, `updated_at` | timestamptz | NOT NULL DEFAULT now() | V1 | |
| `email` | varchar(255) | **UNIQUE INDEX** `uq_app_user_email_lower` ON `LOWER(email)` WHERE `email IS NOT NULL` | V2 | Email QNU; đối chiếu Google, **không** nhầm với `student_profile.personal_email` |
| `google_sub` | varchar(128) | UNIQUE | V2 | Không ghi đè âm thầm (`OAUTH_IDENTITY_MISMATCH`) |
| `must_change_password` | boolean | NOT NULL DEFAULT false | V2 | Mật khẩu tạm/CSV/reset |
| `failed_login_attempts` | smallint | NOT NULL DEFAULT 0 | V2 | 5 sai ⇒ khóa 15 phút |
| `locked_until` | timestamptz | | V2 | Khóa tạm **khác** `status=LOCKED` |
| `auth_version` | int | NOT NULL DEFAULT 0 | V2 | Tăng khi khóa/đổi quyền/reset ⇒ vô hiệu phiên cũ |
| `unit_id` | uuid | FK→`org_department(id)` | V2 | Đơn vị quản lý của EVENT_OWNER (đóng GAP-02) |

#### `user_role`
| Cột | Kiểu | Ràng buộc | Nguồn |
|---|---|---|---|
| `user_id` | uuid | FK→`app_user` ON DELETE CASCADE | V1 |
| `role` | varchar(30) | CHECK `STUDENT|CLASS_REPRESENTATIVE|EVENT_OWNER|CVHT|SYSTEM_ADMIN` | V1/V2 |
| | | **PK (`user_id`,`role`)** | V1 |

#### `auth_session` & `credential_tokens`
| Bảng / Cột | Kiểu | Ràng buộc | Nguồn | Ghi chú |
|---|---|---|---|---|
| `auth_session.id` | uuid | PK | V1 | = claim `sid` của JWT |
| `auth_session.user_id` | uuid | NOT NULL FK→`app_user`; `ix_auth_session_user` | V1 | |
| `auth_session.issued_at` / `expires_at` / `revoked_at` | timestamptz | | V1 | 8h (S1) |
| `auth_session.refresh_token_hash` | varchar(64) | Partial index `ix_auth_session_refresh` | V2 | **SHA-256** của Refresh Token (`remember_me`, tối đa 5 phiên/user) |
| **`credential_tokens`** | `id uuid PK`, `user_id FK→app_user ON DELETE CASCADE`, `token_hash varchar(64) UNIQUE NOT NULL`, `purpose varchar(30) CHECK ('ACTIVATION','PASSWORD_RESET')`, `expires_at`, `used_at`, `created_at` | | V2 | Token 1 lần (đóng GAP-06) |

### 3.2 Tổ chức & dữ liệu nền (chỉ `SYSTEM_ADMIN` CRUD/Import — `D-3`)

| Bảng | Cột chính | Ràng buộc | Nguồn |
|---|---|---|---|
| **`org_class`** | `id`, `code varchar(30) UNIQUE NOT NULL`, `name varchar(150) NOT NULL`, `faculty_name varchar(150) NOT NULL`, `cohort_year smallint`, `created_at`; **V2:** `department_id uuid FK→org_department`, `specialization_id uuid FK→org_specialization` | `code` UNIQUE | V1 + V2 |
| **`org_department`** (Khoa) | `id`, `code varchar(30) NOT NULL UNIQUE`, `name varchar(150) NOT NULL`, `raw_name varchar(180)`, `parent_id uuid FK→org_department`, `is_academic_faculty boolean NOT NULL DEFAULT true`, `created_at` | | V2 |
| **`org_specialization`** (Ngành) | `id`, `code varchar(10) NOT NULL UNIQUE`, `name varchar(150) NOT NULL`, `abbreviation varchar(30)`, `english_name varchar(150)`, `department_id FK→org_department`, `parent_id FK→org_specialization`, `external_group_id uuid`, `is_active boolean NOT NULL DEFAULT true`, `created_at` | | V2 |
| **`intake_program`** (Khóa/CTĐT) | `id`, `code varchar(40) NOT NULL UNIQUE`, `name varchar(150) NOT NULL`, `intake_no smallint NOT NULL`, `start_year smallint NOT NULL`, `program_level_code`, `training_mode_code`, `department_id FK`, `specialization_id FK`, `created_at` | | V2 |
| **`student_profile`** | `user_id uuid PK FK→app_user ON DELETE CASCADE`, `personal_email varchar(150)` (**không UNIQUE**, tách biệt `app_user.email` QNU), `birth_date date`, `gender varchar(10)`, `id_card varchar(20)`, `study_status_code smallint`, `intake_no smallint`, `specialization_code varchar(10)`, `department_code varchar(30)`, `updated_at timestamptz NOT NULL DEFAULT now()` | Dữ liệu nhạy cảm | V2 |
| **`bcs_class_assignment`** | `id`, `user_id NOT NULL FK→app_user`, `class_id NOT NULL FK→org_class`, `assigned_by NOT NULL FK→app_user`, `assigned_at NOT NULL DEFAULT now()`, `revoked_at` | Partial unique `(user_id, class_id) WHERE revoked_at IS NULL` | V2 |
| **`advisor_class_assignment`** | giống trên (cho **CVHT**) | Partial unique `(user_id, class_id) WHERE revoked_at IS NULL` | V2 |

> Cấu trúc `Khoa → Ngành → Lớp → Sinh viên` coi là **ổn định**; đổi lớp chỉ khi `allowClassTransfer` bật tường minh + audit (`REQ-DATA-010`, `D-3`). Hai profile cột import: QNU (45 cột), Template chuẩn (12 cột) — [`import-contract/`](../import-contract/README.md). Email QNU tự sinh `<ten-khong-dau><mssv>@st.qnu.edu.vn` (`A-DATA-01`).

### 3.3 Danh mục hoạt động, sự kiện, đối tượng & quota

#### `activity_category` (V2 — seed 08 danh mục chuẩn, KHÔNG tạo `system_settings`)
- `code varchar(50) PRIMARY KEY`, `name varchar(150) NOT NULL UNIQUE`, `default_points int NOT NULL DEFAULT 0 CHECK (≥ 0)`, `is_active boolean NOT NULL DEFAULT true`, `created_at timestamptz NOT NULL DEFAULT now()`.
- Seed sẵn 8 nhóm khớp `COMMON_ACTIVITY_TYPES` FE (`SCIENCE_SEMINAR`, `ACADEMIC_SEMINAR`, `WORKSHOP`, `VOLUNTEER`, `YOUTH_UNION`, `CULTURE_ARTS`, `SPORTS`, `SCIENTIFIC_RESEARCH`, `default_points = 5`). **Không** đặt DB FK từ `events.activity_type` sang bảng này để giữ xanh test Sprint 1.

#### `events`
| Cột | Kiểu | Ràng buộc | Nguồn | Ghi chú |
|---|---|---|---|---|
| `id` | uuid | PK | V1 | |
| `owner_id` | uuid | NOT NULL FK→`app_user`; `ix_events_owner` | V1 | Người tạo |
| `title` | varchar(**255**) | NOT NULL | V1→V2 | Mở từ `200` lên `255` ở `V2` (`A-EVT-05`, validation nới ở `QE-12`) |
| `description` | text | | V1 | |
| `banner_url`, `organizer_unit`, `participation_conditions`, `participation_fee` | `varchar(500)` / `varchar(150)` / `text` / `varchar(150)` | Nullable | V2 | 4 trường tùy chọn `REQ-EVT-003` |
| `location` | varchar(300) | NOT NULL | V1 | |
| `start_at`, `end_at` | timestamptz | NOT NULL; `ck_events_time` (`end_at > start_at`) | V1 | |
| `registration_deadline` | timestamptz | NOT NULL | V1 | App kiểm `≤ attendance_close_at` |
| `attendance_open_at`, `attendance_close_at` | timestamptz | NOT NULL; `ck_events_attendance_window` (`close > open`) | V1 | |
| `attendance_method` | varchar(20) | NOT NULL DEFAULT `DYNAMIC_QR`, CHECK `DYNAMIC_QR|GPS|EVIDENCE` | V1 | |
| `qr_rotation_seconds` | int | NOT NULL DEFAULT 10, CHECK 5–120 | V1 | |
| `qr_grace_seconds` | int | NOT NULL DEFAULT 3, CHECK 0–10 | V1 | |
| `quota_total` | int | NOT NULL CHECK `> 0` | V1 | Trần tuyệt đối |
| `registered_count` | int | NOT NULL DEFAULT 0; `ck_events_quota` (`0 ≤ registered_count ≤ quota_total`) | V1 | Số suất **đã cấp** (không gồm hàng chờ) |
| `activity_type` | varchar(50) | NOT NULL | V1 | Đối chiếu 8 mã chuẩn `activity_category` ở tầng app |
| `activity_points` | int | NOT NULL DEFAULT 0 CHECK `≥ 0` | V1 | Chỉ lưu metadata, không tính ĐRL |
| `status` | varchar(20) | NOT NULL DEFAULT `DRAFT`, CHECK `DRAFT|PUBLISHED|CANCELLED`; `ix_events_status` | V1 | |
| `version` | int | NOT NULL DEFAULT 0 | V1 | Optimistic lock (`@Version`) |
| `previewed_version` | int | | V1 | Publish yêu cầu `= version` |
| `published_at`, `published_by` | timestamptz / uuid FK | | V1 | |
| `created_at`, `updated_at` | timestamptz | NOT NULL DEFAULT now() | V1 | |
| `next_wait_order` | bigint | NOT NULL DEFAULT 0 | V2 | Bộ đếm FIFO Waiting List |
| `registration_closed_early` | boolean | NOT NULL DEFAULT false | V2 | Owner đóng/mở đăng ký sớm |
| `attendance_manual_state` | varchar(20) | NOT NULL DEFAULT `'AUTO'` CHECK `AUTO|OPEN|CLOSED` | V2 | Điều khiển `OPEN_ATT`/`CLOSE_ATT`/`AUTO_ATT` trong khung `[attendance_open_at, attendance_close_at]` (`A-EVT-04`) |
| `allow_offline_sync` | boolean | NOT NULL DEFAULT true | V2 | Bật Store-and-Forward theo sự kiện |
| `gps_lat`, `gps_lng` | double precision | CHECK `[-90,90]` / `[-180,180]` | V2 | Tâm GPS; **bắt buộc** khi `attendance_method='GPS'` (chưa có → `409 GPS_NOT_CONFIGURED`) |
| `allowed_radius_meters` | int | DEFAULT 50, CHECK `NULL OR BETWEEN 10 AND 500` | V2 | |
| `evidence_deadline` | timestamptz | `ck_events_evidence_deadline`: NULL hoặc `≥ attendance_close_at` | V2 | Mặc định app = +24h; bắt buộc khi `EVIDENCE` |
| `cancel_reason`, `cancelled_at`, `cancelled_by` | `varchar(500)` / `timestamptz` / `uuid FK` | | V2 | Lý do 10–500 ký tự & truy vết hủy |
| `noshow_processed`, `noshow_processed_at` | `boolean NOT NULL DEFAULT false` / `timestamptz` | | V2 | Idempotency job No-show `QE-14` |

#### `event_audience` (V1)
`event_id` FK→`events` ON DELETE CASCADE · `class_id` FK→`org_class` · **PK (`event_id`,`class_id`)**. Audience hiện tại ở mức **lớp**.

#### `event_pools` (V2 — mô hình **1 seat = 1 pool**)
| Cột | Kiểu | Ràng buộc |
|---|---|---|
| `id` | uuid | PK |
| `event_id` | uuid | NOT NULL FK→`events` |
| `scope_type` | varchar(20) | NOT NULL, CHECK `LOP|KHOA|KHOI|CLB|ALL` |
| `scope_ref` | varchar(100) | NOT NULL (mã lớp / tên khoa / …) |
| `capacity` | int | NOT NULL, CHECK `≥ 1` |
| `used` | int | NOT NULL DEFAULT 0, CHECK `used ≥ 0 AND used ≤ capacity` |
| `priority` | int | NOT NULL (**nhỏ = ưu tiên cao**) |
| `allow_overflow` | boolean | NOT NULL DEFAULT false |
| `is_mandatory` | boolean | NOT NULL DEFAULT false |
| `reserved_until` | timestamptz | |
| `created_at` | timestamptz | NOT NULL DEFAULT now() |
| | | **UNIQUE (`event_id`,`scope_type`,`scope_ref`)**; **CHECK (`NOT is_mandatory OR NOT allow_overflow`)** |

Bất biến **ngoài DB** (EventValidator): `Σ capacity ≤ events.quota_total`; `scopeRef` của `LOP` phải tồn tại trong `org_class` và thuộc audience.

### 3.4 Đăng ký

#### `registrations`
| Cột | Kiểu | Ràng buộc | Nguồn |
|---|---|---|---|
| `id` | uuid | PK | V1 |
| `event_id` | uuid | NOT NULL FK→`events` | V1 |
| `student_id` | uuid | NOT NULL FK→`app_user`; `ix_registrations_student (student_id, created_at DESC)` | V1 |
| `status` | varchar(20) | NOT NULL CHECK `REGISTERED|WAITING_LIST|CANCELLED|NO_SHOW` | V1 |
| `created_at`, `updated_at` | timestamptz | NOT NULL DEFAULT now() | V1 |
| `pool_id` | uuid | FK→`event_pools` | V2 |
| `waiting_at` | timestamptz | | V2 |
| `wait_order` | bigint | | V2 |

Index/ràng buộc: **`uq_registrations_active`** — `UNIQUE (event_id, student_id) WHERE status IN ('REGISTERED','WAITING_LIST')` (V1; cho phép đăng ký lại sau `CANCELLED`); **`ix_registrations_waitlist`** — `(event_id, pool_id, wait_order ASC) WHERE status='WAITING_LIST'` (V2).

### 3.5 Điểm danh & minh chứng

#### `attendances`
| Cột | Kiểu | Ràng buộc | Nguồn |
|---|---|---|---|
| `id` | uuid | PK | V1 |
| `event_id`, `student_id` | uuid | NOT NULL FK | V1 |
| `method` | varchar(20) | NOT NULL CHECK `DYNAMIC_QR|GPS|EVIDENCE|OFFLINE_QR|OFFLINE_GPS|PROXY_EVIDENCE` | V1 |
| `status` | varchar(20) | NOT NULL CHECK `PENDING|ACCEPTED|REJECTED` | V1 |
| `recorded_at` | timestamptz | NOT NULL | V1 — **thời điểm server** ghi nhận |
| `created_at` | timestamptz | NOT NULL DEFAULT now() | V1 |
| `gps_lat`, `gps_lng`, `gps_accuracy` | double precision | | V2 |
| `suspicious_flag` | boolean | NOT NULL DEFAULT false | V2 |
| `suspicious_reason` | varchar(200) | | V2 |
| `is_offline_late_sync` | boolean | NOT NULL DEFAULT false | V2 — gửi sau `attendance_close_at` trong 24h |

**`uq_attendances_valid`** — `UNIQUE (event_id, student_id) WHERE status='ACCEPTED'` (tối đa 1 điểm danh hợp lệ). *`Appealed` không phải giá trị cột; là ngữ nghĩa ở lớp appeal/lịch sử.*

#### `attendance_attempts` (lưu kết quả idempotent + đếm 3 lượt)
| Cột | Kiểu | Ràng buộc | Nguồn |
|---|---|---|---|
| `id` | uuid | PK | V1 |
| `event_id`, `student_id` | uuid | NOT NULL FK | V1 |
| `method` | varchar(20) | NOT NULL | V1 |
| `idempotency_key` | varchar(100) | NOT NULL | V1 |
| `outcome` | varchar(20) | NOT NULL CHECK `ACCEPTED|REJECTED` | V1 |
| `reason_code` | varchar(50) | | V1 (vd. `QR_EXPIRED`) |
| `counted` | boolean | NOT NULL | V1 — tính vào 3 lượt hay không |
| `http_status` | smallint | NOT NULL | V1 |
| `response_body` | jsonb | NOT NULL | V1 — **không chứa token** |
| `created_at` | timestamptz | NOT NULL DEFAULT now() | V1 |
| `payload_hash` | varchar(64) | | V2 — SHA-256 chống tái dùng key sai payload ⇒ `400 VALIDATION_FAILED` |
| | | **UNIQUE (`event_id`,`student_id`,`idempotency_key`)** | V1 |

Đếm lượt: `COUNT(*) WHERE event_id=? AND student_id=? AND counted=true` trên các `method ∈ {DYNAMIC_QR, GPS, OFFLINE_QR, OFFLINE_GPS}`; `≥ 3` ⇒ lượt kế `409 ATTEMPT_LIMIT_REACHED` (`counted=false`).

#### `attendance_evidences` (V2)
| Cột | Kiểu | Ràng buộc |
|---|---|---|
| `id` | uuid | PK |
| `attendance_id` | uuid | NOT NULL FK→`attendances` |
| `event_id` | uuid | NOT NULL FK→`events` |
| `student_id` | uuid | NOT NULL FK→`app_user` — **người được điểm danh (A)** |
| `submitted_by` | uuid | NOT NULL FK→`app_user` — **người nộp (B)**; `= student_id` nếu không phải proxy |
| `is_proxy` | boolean | NOT NULL DEFAULT false |
| `storage_key` | varchar(255) | NOT NULL — khóa UUID trong `EvidenceStoragePort` |
| `mime_type` | varchar(50) | NOT NULL (`image/jpeg`/`image/png`) |
| `file_size_bytes` | int | NOT NULL, CHECK `> 0 AND < 5242880` |
| `reviewed_by` | uuid | FK→`app_user` (BCS) |
| `reviewed_at` | timestamptz | |
| `rejection_reason` | varchar(255) | Lý do BCS **hoặc** mã `SUPERSEDED_BY_ACCEPTED` |
| `archived_at` | timestamptz | Đã sao lưu |
| `backup_verified_at` | timestamptz | Đọc lại backup thành công |
| `deleted_at` | timestamptz | Đã dọn khỏi kho online |
| `created_at` | timestamptz | NOT NULL DEFAULT now() |

> Lý do thất bại các lượt tự động nằm ở `attendance_attempts.reason_code`; kết quả duyệt/ghi đè Evidence nằm ở đây. `retention` 150 ngày tính từ `events.end_at` (join), loại trừ Evidence thuộc Appeal chưa đóng.

### 3.6 Khiếu nại & chế tài (V2)

#### `appeals`
| Cột | Kiểu | Ràng buộc |
|---|---|---|
| `id` | uuid | PK |
| `event_id` | uuid | NOT NULL FK→`events` |
| `student_id` | uuid | NOT NULL FK→`app_user` |
| `attendance_id` | uuid | FK→`attendances` (nullable: khiếu nại no-show khi chưa có attendance — phải liên kết được registration/sự kiện, `REQ-REV-011`) |
| `round` | smallint | NOT NULL CHECK `IN (1,2)` |
| `assigned_role` | varchar(30) | NOT NULL CHECK `IN ('CVHT','EVENT_OWNER')` *(tuyến xử lý: R1 thông thường → `CVHT`, `NO_SHOW_WAIVER` tuyến thẳng `round=1` & R2 → `EVENT_OWNER`)* |
| `parent_appeal_id` | uuid | FK→`appeals` (vòng 2 → vòng 1) |
| `category` | varchar(40) | NOT NULL CHECK `IN ('ATTENDANCE_MISSING','EVIDENCE_REJECTED','GPS_OR_QR_ERROR','NO_SHOW_WAIVER','OTHER')` |
| `status` | varchar(30) | NOT NULL CHECK `IN ('PENDING','ACCEPTED','REJECTED','EXPIRED')` |
| `reason` | text | NOT NULL |
| `attachments` | jsonb | Danh sách khóa tệp bổ sung |
| `t0_anchor_at` | timestamptz | NOT NULL — `reviewed_at` / `attendance_close_at` / thời điểm no-show |
| `deadline_at` | timestamptz | NOT NULL — vòng 1: `T0+5d`; vòng 2: `min(R1+3d, T0+30d 23:59:59 GMT+7)` |
| `decided_by` | uuid | FK→`app_user` |
| `decided_role` | varchar(30) | `CVHT` hoặc `EVENT_OWNER` |
| `decision_note` | text | |
| `decided_at` | timestamptz | |
| `created_at` | timestamptz | NOT NULL DEFAULT now() |
| | | **UNIQUE (`event_id`,`student_id`,`round`)** |

> Luồng quyết định (`A-REV-02`): Đơn chứng minh có tham gia đi CVHT (`assigned_role = 'CVHT'`) ở Vòng 1 — nếu `ACCEPTED`, backend tự động cập nhật `attendances.status = 'ACCEPTED'` và gỡ `student_restrictions` của sự kiện đó kèm audit + thông báo `EVENT_OWNER`; nếu `REJECTED`, SV phúc khảo Vòng 2 tới `EVENT_OWNER`. Riêng `NO_SHOW_WAIVER` tuyến thẳng `EVENT_OWNER` (`round = 1, assigned_role = 'EVENT_OWNER'`).

#### `student_restrictions` (chế tài no-show)
| Cột | Kiểu | Ràng buộc |
|---|---|---|
| `id` | uuid | PK |
| `student_id` | uuid | NOT NULL FK→`app_user` |
| `source_event_id` | uuid | NOT NULL FK→`events` |
| `banned_until` | timestamptz | NOT NULL — `MAX(current_banned_until, now+7d)` khi chồng ban |
| `paused_by_appeal_id` | uuid | FK→`appeals` — tạm dừng khi Appeal R1 mở |
| `lifted_by` | uuid | FK→`app_user` (`EVENT_OWNER` quyết định gỡ/duyệt `NO_SHOW_WAIVER`, hoặc CVHT tự động khi `ACCEPTED` đơn chứng minh tham gia) |
| `lifted_reason` | varchar(500) | |
| `lifted_at` | timestamptz | |
| `created_at` | timestamptz | NOT NULL DEFAULT now() |

SV đang bị ban ⇔ tồn tại dòng `lifted_at IS NULL AND paused_by_appeal_id IS NULL AND banned_until > now()`.

### 3.7 Kiểm toán, Thông báo & Outbox

#### `audit_logs` (V1 — **append-only**)
`id uuid PK` · `occurred_at timestamptz NOT NULL DEFAULT now()` · `actor_id uuid FK→app_user` · `actor_role varchar(30)` · `action varchar(60) NOT NULL` · `target_type varchar(40) NOT NULL` · `target_id varchar(64)` · `outcome varchar(20) NOT NULL CHECK SUCCESS|REJECTED|DENIED` · `reason_code varchar(60)` · `details jsonb NOT NULL DEFAULT '{}'` · `request_id varchar(64)` · Index `ix_audit_target (target_type,target_id)`, `ix_audit_time (occurred_at)`, `ix_audit_actor (actor_id, occurred_at)` · **Trigger `trg_audit_logs_immutable`** chặn `UPDATE/DELETE`.

Quy ước `details`: thao tác quyết định (khóa/gỡ role, duyệt Evidence, Appeal, hủy sự kiện, gỡ no-show, class transfer, retention) **bắt buộc** chứa `before`/`after`; **cấm** chứa mật khẩu, JWT, token QR đầy đủ, ảnh.

Tên `action` đã dùng ở S1: `EVENT_PUBLISH`, `EVENT_PUBLISH_DENIED`, `REGISTRATION_CREATE`, `ATTENDANCE_*`. Chuẩn S2–S3: `EVENT_CANCEL`, `EVENT_STATE_CHANGE`, `REGISTRATION_CANCEL`, **`WAITLIST_PROMOTED`**, `WAITLIST_PROMOTE_SKIPPED`, `EVIDENCE_APPROVE|REJECT`, `APPEAL_DECIDE`, `NO_SHOW_APPLY`, `RESTRICTION_LIFT`, `ROLE_GRANT|REVOKE`, `ACCOUNT_LOCK|UNLOCK`, `EVIDENCE_ARCHIVE`, `IMPORT_*`.

#### `notifications` (V2)
`id uuid PK DEFAULT gen_random_uuid()` · `user_id uuid NOT NULL FK→app_user ON DELETE CASCADE` · `type varchar(60) NOT NULL` · `title varchar(200) NOT NULL` · `body text NOT NULL` · `payload jsonb NOT NULL DEFAULT '{}'` · `read_at timestamptz` · `created_at timestamptz NOT NULL DEFAULT now()`. Index `(user_id, created_at DESC)` và `(user_id) WHERE read_at IS NULL`.

#### `outbox_events` (V2)
`id uuid PK` · `event_type varchar(80) NOT NULL` (`NOTIFY_EVENT_CANCELLED`, `NOTIFY_WAITLIST_PROMOTED`, `NOTIFY_APPEAL_DECIDED`, `NOTIFY_NO_SHOW_RESTRICTED`, …) · `payload jsonb NOT NULL` · `status varchar(20) NOT NULL CHECK PENDING|PROCESSED|DEAD_LETTER` · `retry_count smallint NOT NULL DEFAULT 0` · `next_attempt_at timestamptz NOT NULL DEFAULT now()` · `created_at timestamptz NOT NULL DEFAULT now()` · `processed_at timestamptz`.

---

## 4. Tập giá trị trạng thái & chuyển trạng thái hợp lệ

| Trục | Giá trị | Chuyển hợp lệ (cấm các chuyển khác) |
|---|---|---|
| `events.status` | `DRAFT`,`PUBLISHED`,`CANCELLED` | `DRAFT→PUBLISHED` (cần preview đúng `version`); `PUBLISHED→CANCELLED`; xóa vật lý **chỉ** `DRAFT` chưa đăng ký. `CANCELLED` là cuối |
| `registrations.status` | `REGISTERED`,`WAITING_LIST`,`CANCELLED`,`NO_SHOW` | `WAITING_LIST→REGISTERED` (đôn) / `→CANCELLED`; `REGISTERED→CANCELLED` (trước `start−12h`) / `→NO_SHOW` (job); `CANCELLED→` tạo **dòng mới** khi đăng ký lại (index partial cho phép) |
| `attendances.status` | `PENDING`,`ACCEPTED`,`REJECTED` | `PENDING→ACCEPTED|REJECTED`; QR/GPS `ACCEPTED` ghi đè Evidence `PENDING→REJECTED(SUPERSEDED_BY_ACCEPTED)`; `ACCEPTED/REJECTED` **không đổi** ngoài quy trình khiếu nại được chấp nhận (audit before/after) |
| `attendance_attempts.outcome` | `ACCEPTED`,`REJECTED` | Bất biến sau khi ghi (replay trả đúng kết quả cũ) |
| `appeals.status` | `[Đề xuất]` `PENDING`,`ACCEPTED`,`REJECTED`,`EXPIRED` | Vòng 2 chỉ khi vòng 1 đã quyết, chưa có vòng 2, còn hạn |
| `outbox_events.status` | `PENDING`,`PROCESSED`,`DEAD_LETTER` | `PENDING→PROCESSED|DEAD_LETTER` |
| `app_user.status` | `ACTIVE`,`LOCKED` | Do SYSTEM_ADMIN (kèm lý do + audit + `auth_version+1`) |
| Offline item | *(chỉ phía client)* | `PENDING_SYNC→SYNCED|REJECTED` — **không có bảng**; kết quả server là dòng `attendances`/`attendance_attempts` (`is_offline_late_sync`) |

---

## 5. Bất biến nghiệp vụ & cơ chế thực thi (kiểm bằng test)

| # | Bất biến | Thực thi ở DB | Thực thi ở app |
|---|---|---|---|
| B-1 | Tối đa **1** `REGISTERED`/`WAITING_LIST` hoạt động cho mỗi (SV, sự kiện) | `uq_registrations_active` | Idempotent trả bản ghi cũ |
| B-2 | `registered_count ≤ quota_total`; `pool.used ≤ capacity` | `ck_events_quota`, CHECK `event_pools` | `UPDATE … WHERE used < capacity` / `registered_count < quota_total` (không check-then-write) |
| B-3 | `Σ capacity ≤ quota_total`, `scopeRef` hợp lệ | *(không CHECK liên bảng)* | `EventValidator` khi tạo/sửa/publish |
| B-4 | Tối đa **1** attendance `ACCEPTED`/(SV, sự kiện) | `uq_attendances_valid` | `pg_advisory_xact_lock(event, student)` |
| B-5 | Gửi lại cùng `Idempotency-Key` không tạo thêm kết quả | UNIQUE `(event,student,key)` | So `payload_hash`; trả `response_body` đã lưu |
| B-6 | Tối đa 3 lượt thất bại tính phí | — | Đếm `counted=true` trong cùng giao dịch khóa |
| B-7 | Hoàn suất về **đúng pool** | FK `registrations.pool_id` | Hủy ⇒ `used−1` trên `pool_id` đó |
| B-8 | Hàng chờ FIFO không hòa; đôn song song không trùng | `wait_order` (bộ đếm tuần tự) + `ix_registrations_waitlist` | `FOR UPDATE SKIP LOCKED LIMIT 1` |
| B-9 | `audit_logs` không sửa/xóa | Trigger | — |
| B-10 | Mỗi (event, SV, round) tối đa 1 appeal | UNIQUE | Kiểm vòng 1 đã quyết trước khi tạo vòng 2 |
| B-11 | `evidence_deadline ≥ attendance_close_at` | `ck_events_evidence_deadline` | Mặc định +24h |
| B-12 | Evidence `< 5 MB` | CHECK `file_size_bytes` | Kiểm magic bytes + kích thước trước khi lưu |
| B-13 | Chỉ SYSTEM_ADMIN ghi dữ liệu nền | — | Service/route guard |
| B-14 | `is_mandatory ⇒ allow_overflow=false` | CHECK | Validator |
| B-15 | Mọi quyết định đổi attendance/chế tài + audit **cùng giao dịch** | — | `@Transactional`; lỗi ⇒ rollback (`REQ-REV-019`) |

---

## 6. Chỉ mục

**Đã có (V1):** `ix_auth_session_user`, `ix_events_owner`, `ix_events_status`, `ix_registrations_student`, `ix_audit_target`, `ix_audit_time`, `uq_registrations_active`, `uq_attendances_valid`, UNIQUE `(event_id,student_id,idempotency_key)`.

**Đã duyệt (V2):** `uq_app_user_email_lower`, `ix_registrations_waitlist`, các UNIQUE của `event_pools`/`appeals`/`org_*`/`intake_program`.

**`[Đề xuất]` bổ sung (A0 xem xét — theo truy vấn của luồng nóng/báo cáo):**

| Index đề xuất | Phục vụ |
|---|---|
| `registrations (event_id, status)` | Đếm/liệt kê đăng ký theo sự kiện; job no-show |
| `attendances (event_id, student_id, status)` | Kiểm `ALREADY_CHECKED_IN`, lịch sử, export |
| `attendance_attempts (event_id, student_id) WHERE counted` | Đếm 3 lượt (luồng nóng P1) |
| `attendance_evidences (event_id, reviewed_at) WHERE reviewed_at IS NULL` | Hàng chờ BCS |
| `attendance_evidences (student_id)`; `(archived_at, deleted_at)` | Truy cập của SV; job retention |
| `appeals (status, deadline_at)`; `(student_id)` | Hàng CVHT/Owner theo hạn; "khiếu nại của tôi" |
| `student_restrictions (student_id, banned_until DESC)` | Kiểm ban khi đăng ký |
| `outbox_events (status, next_attempt_at)` | Poller `SKIP LOCKED` |
| `audit_logs (actor_id, occurred_at)` | Tra audit theo người |
| `bcs_class_assignment (user_id) WHERE revoked_at IS NULL`; `advisor_class_assignment` tương tự | Kiểm phạm vi mỗi request |
| `app_user (class_id)` | Phạm vi lớp, import |

> Chỉ thêm khi có số liệu đo (JMeter/`EXPLAIN`) — **không** thêm index suy đoán (`R1`).

---

## 7. Quyền truy cập & sở hữu dữ liệu (Permissions / Data Ownership)

| Bảng / Dữ liệu | Chủ sở hữu | Ai ĐỌC | Ai GHI | Ghi chú phạm vi |
|---|---|---|---|---|
| `app_user`, `user_role`, `auth_session` | module `auth` (A0) | SV: chính mình; SYSTEM_ADMIN: tra cứu | `auth` (login), SYSTEM_ADMIN (cấp/khóa) | Không lộ `password_hash`, `refresh_token_hash` |
| `student_profile` | `student` | SYSTEM_ADMIN; chính chủ (một phần) | SYSTEM_ADMIN (import) | Nhạy cảm; **không** vào export thường |
| `org_*`, `intake_program` | `student/importer` | Mọi vai trò (danh mục tối thiểu để chọn audience) | **Chỉ SYSTEM_ADMIN** | |
| `bcs_/advisor_class_assignment` | `auth/admin` | SYSTEM_ADMIN | SYSTEM_ADMIN | Quyết định phạm vi BCS/CVHT |
| `events`, `event_audience`, `event_pools` | `event` | SV: `PUBLISHED` ∧ đúng lớp; OWNER: của mình; CVHT: lớp phụ trách | OWNER (chủ/đơn vị) | Draft **ẩn** với SV |
| `registrations` | `registration` | SV: của mình; OWNER: sự kiện mình | `registration` (SV đăng ký/hủy; job đôn/no-show) | `studentId` lấy từ token |
| `attendances`, `attendance_attempts` | `attendance` | SV: của mình; OWNER: sự kiện mình (tóm tắt); export | `attendance`; `evidence/appeal` qua cổng service | Không trả `response_body` thô cho client khác |
| `attendance_evidences` (+ ảnh) | `evidence` (A3/A4) | SV: của mình; **BCS: lớp được giao**; CVHT/OWNER khi có nghiệp vụ | SV (nộp), BCS (duyệt), job (archive/delete) | **Không** public URL; qua BE kiểm quyền; SYSTEM_ADMIN chỉ quyền kỹ thuật, **không** duyệt |
| `appeals` | `appeal` (A4) | SV: của mình; CVHT: lớp cố vấn (R1); OWNER: sự kiện mình (R2) | SV (tạo), CVHT/OWNER (quyết định) | SYSTEM_ADMIN **không** quyết định |
| `student_restrictions` | `registration` | SV: của mình; OWNER: sự kiện nguồn | job no-show; **chỉ OWNER gỡ** | |
| `audit_logs` | `audit` (A4) | **Chỉ SYSTEM_ADMIN** | Chỉ `AuditService` (append) | Không UPDATE/DELETE |
| `outbox_events` | `outbox` (A0) | Nội bộ | `outbox` + domain trong cùng giao dịch | Không lộ qua API |

**Quy tắc chung:** (1) vai trò **và** phạm vi, ở server; (2) `studentId/role/ownerId` **không bao giờ** nhận từ client; (3) thông tin ngoài quyền ⇒ `404` (không lộ tồn tại); (4) thao tác ghi quan trọng đều có audit.

---

## 8. Vòng đời dữ liệu, lưu trữ & sao lưu

| Dữ liệu | Quy tắc |
|---|---|
| Evidence online | **150 ngày** từ `events.end_at` → sao lưu → **đọc lại xác minh** (`backup_verified_at`) → xóa online (`deleted_at`); loại trừ hồ sơ có Appeal mở; backup lỗi ⇒ giữ nguyên + ghi lỗi; job idempotent |
| `attendances`, `audit_logs` | **Giữ nguyên** sau khi dọn Evidence (kết quả & truy vết) |
| `attendance_attempts.response_body` | Không chứa token/bí mật; dọn theo chính sách vận hành (`TBD-SEC-03`) |
| Dữ liệu GPS | Lưu tối thiểu (`gps_lat/lng/accuracy`); thời hạn lưu theo chính sách trường (`TBD-SEC-03` Open) |
| Backup/DR | RPO ≤ 15 phút, RTO ≤ 4 giờ `[Đề xuất]` (`NFR-QUAL-004`); bao gồm DB + Evidence + khóa cần thiết |
| Dữ liệu thử | ≥ 3.000 SV + ≥ 30.000 bản ghi mô phỏng; **không** dùng dữ liệu cá nhân thật khi chưa có cơ sở pháp lý |

---

## 9. Trạng thái Đồng bộ Lược đồ `V2` (Đã đóng hoàn toàn GAP-01..10 từ 30/11/2026)

> Toàn bộ GAP-01..09 phát hiện khi đối chiếu SRS đã được giải quyết & đóng băng trong [`Design/v2-schema-blueprint.md`](../Design/v2-schema-blueprint.md) và [`decisions.md`](../decisions.md) (`A-EVT-04`, `A-EVT-05`, `A-REV-02`); chỉ `A0` hợp nhất vào `V2__sprint2_core_extensions.sql` (`R6`).

| ID | Nội dung đã giải quyết (`V2` đóng băng `30/11/2026`) | Kết luận áp dụng |
|---|---|---|
| **GAP-01** | Đóng/mở cổng điểm danh trong khung `[attendance_open_at, attendance_close_at]` (`OPEN_ATT`/`CLOSE_ATT`/`AUTO_ATT`) | Đã thêm `events.attendance_manual_state varchar(20) NOT NULL DEFAULT 'AUTO'` (`CHECK IN ('AUTO','OPEN','CLOSED')` — `A-EVT-04`) |
| **GAP-02** | Ràng buộc đơn vị tổ chức `app_user.unit_id` | Đã đặt FK `unit_id uuid REFERENCES org_department(id)` |
| **GAP-03** | Tập giá trị `appeals.category`, `status` & định tuyến thẳng `NO_SHOW_WAIVER` | Đã khóa `CHECK` cho `category`/`status` + thêm `assigned_role varchar(30) CHECK ('CVHT','EVENT_OWNER')` (`A-REV-02`) |
| **GAP-04** | Nguồn dữ liệu thông báo trong ứng dụng | Đã thêm bảng `notifications` + `NotificationOutboxHandler` + API `/api/v1/me/notifications*` (`QE-101`) |
| **GAP-05** | Danh mục loại hoạt động chuẩn (`UC004`) | Đã thêm `activity_category` và seed **08 danh mục chuẩn** khớp FE (`A-EVT-05`, không đặt DB FK lên `events.activity_type`) |
| **GAP-06** | Activation / Password Reset token (`QE-73`) | Đã thêm bảng `credential_tokens (token_hash, purpose, expires_at, used_at)` |
| **GAP-07** | Độ dài `events.title` (`C-1`) | Đã mở `events.title varchar(255)` ở `V2` (`QE-101`) và mở validation `3–255` ở `QE-12` (`A-EVT-05`) |
| **GAP-08** | Cấu hình ngưỡng hệ thống (`NFR-QUAL-011`) | **Không** tạo bảng `system_settings` trong MVP; đọc cấu hình qua `application.yml` & biến môi trường |
| **GAP-09** | Truy vết hủy sự kiện | Đã thêm `events.cancelled_at timestamptz`, `cancelled_by uuid REFERENCES app_user(id)`, `noshow_processed`, `noshow_processed_at` |
| **GAP-10** | Truy vết bỏ qua ứng viên khi đôn waitlist | Đã chuẩn hóa ghi `audit_logs` action `WAITLIST_PROMOTE_SKIPPED` (không thêm cột mới) |

---

## 10. Ánh xạ tên cũ → tên chuẩn V2 (không dùng tên cũ trong code/test/tài liệu)

| Tên giả định cũ (loại bỏ) | Tên chuẩn |
|---|---|
| `event_quota_pool(s)`, `registration_pool_allocations` | `event_pools` + `registrations.pool_id` |
| `student_penalties` | `student_restrictions` |
| `org_faculty` / `org_major` | `org_department` / `org_specialization` (+ `intake_program`) |
| `login_attempt_tracker` | `app_user.failed_login_attempts`, `app_user.locked_until` |
| `admin_role_audit` | `audit_logs` + `bcs_/advisor_class_assignment` + `app_user.auth_version` |
| `oauth_identity_link` | `app_user.email` + `app_user.google_sub` |
| `offline_sync_batches` | `attendance_attempts` + `attendances.is_offline_late_sync` |
| `proxy_attendance_items` | `attendance_evidences (submitted_by, is_proxy)` + `attendances (PROXY_EVIDENCE)` |
| `appeal_histories` | `appeals (round, parent_appeal_id)` + `audit_logs` |
| `retention_archive_log` | `attendance_evidences (archived_at, backup_verified_at, deleted_at)` + `audit_logs` |
| `location_radius_meters` | `events.allowed_radius_meters` |

---

## 11. Quy tắc làm việc với schema (cho agent)

1. **Đọc schema thật trước khi viết entity** (`V1` + migration `V2` khi A0 đã merge); entity phải khớp (`ddl-auto: validate`).
2. **Không** `@Disabled`/bỏ assertion để "xanh" test di chuyển dữ liệu (`R2`).
3. Mọi cập nhật quota/đăng ký/điểm danh dùng **câu lệnh có điều kiện** hoặc khóa — kèm test đồng thời (≥ 2 luồng) bằng PostgreSQL 17 thật (`-Pintegration`).
4. Dữ liệu seed/demo (`SEED_DEMO_DATA`, `DEMO_PASSWORD`) **chỉ** ở `dev/demo`; tuyệt đối không seed mật khẩu mặc định ở staging/prod.
5. Không đưa `password_hash`, `refresh_token_hash`, `google_sub`, `student_profile.*`, `response_body` thô vào DTO trả về cho client không có quyền.
6. Khi cần cột/bảng mới (ví dụ GAP-01…06): ghi **Assumption** ở `decisions.md`, mở thảo luận trong PR, **chờ A0** tổng hợp vào `V2` (hoặc `V3` nếu `V2` đã merge).
