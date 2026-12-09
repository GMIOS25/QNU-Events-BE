# Blueprint Schema `V2` Thống nhất — Đầu vào Đóng băng cho Sprint 2–3 (`V2__sprint2_core_extensions.sql`)

> **Trạng thái:** ✅ **APPROVED (30/11/2026 — Đồng bộ `SRS v1.2`, `D-1` → `D-10`, `A-EVT-01..05`, `A-REV-01..02`, `A-DATA-01`, `A-QE55-01..04`)**  
> **Quy tắc `AGENTS.md` `R6`:** Schema `V1` ([`V1__sprint1_core_schema.sql`](../../src/main/resources/db/migration/V1__sprint1_core_schema.sql) — mô tả tại [`erd.md`](erd.md)) là bất biến. **Chỉ Agent nền tảng `A0` (`@GMIOS25`) mới được phép tạo file migration `V2__sprint2_core_extensions.sql` duy nhất**, tổng hợp toàn bộ lược đồ dưới đây để thay thế các file `V2__event_pools.sql` rời rạc trên các PR draft `#10/#11/#12`.  
> **Tham chiếu:** [`../decisions.md`](../decisions.md) · [`quota-rules.md`](quota-rules.md) · [`../architecture/attendance-consistency-design.md`](../architecture/attendance-consistency-design.md) · [`../architecture/auth-and-session-lifecycle.md`](../architecture/auth-and-session-lifecycle.md) · [`../import-contract/README.md`](../import-contract/README.md)

---

## 1. Xác thực, Vai trò & Phiên (`D-1`, `D-10`)

- **`user_role`:**
  - Cập nhật constraint `CHECK (role IN ('STUDENT', 'CLASS_REPRESENTATIVE', 'EVENT_OWNER', 'CVHT', 'SYSTEM_ADMIN'))` *(chính thức bổ sung vai trò thứ 5 `CVHT` — Cố vấn học tập)*.
- **`app_user`:**
  - `email varchar(255)` kèm unique index không phân biệt hoa thường:
    `CREATE UNIQUE INDEX uq_app_user_email_lower ON app_user (LOWER(email)) WHERE email IS NOT NULL;`
  - `google_sub varchar(128) UNIQUE` *(đối chiếu OAuth2 `QE-74`, không ghi đè âm thầm)*.
  - `must_change_password boolean NOT NULL DEFAULT false` *(bắt buộc đổi mật khẩu lần đầu cho tài khoản cấp qua CSV/reset — `QE-73`, `QE-30`)*.
  - `failed_login_attempts smallint NOT NULL DEFAULT 0`, `last_failed_at timestamptz`, `locked_until timestamptz` *(chống brute-force tập trung: 5 lần sai → khóa tạm 15 phút — `REQ-AUTH-015`, `QE-30`)*.
  - `auth_version int NOT NULL DEFAULT 0` *(phục vụ vô hiệu hóa phiên/claim tức thì khi đổi quyền hoặc khóa tài khoản)*.
  - `unit_id uuid REFERENCES org_department(id)` *(phạm vi đơn vị tổ chức của `EVENT_OWNER` theo `REQ-AUTH-009`, `QE-35`)*.
  - Index: `CREATE INDEX ix_app_user_class ON app_user (class_id);`
- **`auth_session`:**
  - `refresh_token_hash varchar(64)` *(SHA-256 của Refresh Token dùng cho luồng `"Lưu đăng nhập"` qua cookie `HttpOnly; Secure; SameSite=Lax`, TTL 7 ngày — `QE-30`)*.
  - `remember_me boolean NOT NULL DEFAULT false`.
  - Index: `CREATE INDEX ix_auth_session_refresh ON auth_session (refresh_token_hash) WHERE refresh_token_hash IS NOT NULL;`
- **`credential_tokens`:**
  - `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `user_id uuid NOT NULL REFERENCES app_user(id) ON DELETE CASCADE`, `token_hash varchar(64) NOT NULL UNIQUE`, `purpose varchar(30) NOT NULL CHECK (purpose IN ('ACTIVATION','PASSWORD_RESET'))`, `expires_at timestamptz NOT NULL`, `used_at timestamptz`, `created_at timestamptz NOT NULL DEFAULT now()`.

---

## 2. Tổ chức, Phân công Lớp & Hồ sơ Sinh viên (`D-1`, `D-3`, `D-10`)

- **`org_department`:** `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `code varchar(30) NOT NULL UNIQUE`, `name varchar(150) NOT NULL`, `raw_name varchar(180)`, `parent_id uuid REFERENCES org_department(id)`, `is_academic_faculty boolean NOT NULL DEFAULT true`, `created_at timestamptz NOT NULL DEFAULT now()`.
- **`org_specialization`:** `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `code varchar(10) NOT NULL UNIQUE`, `name varchar(150) NOT NULL`, `abbreviation varchar(30)`, `english_name varchar(150)`, `department_id uuid REFERENCES org_department(id)`, `parent_id uuid REFERENCES org_specialization(id)`, `external_group_id uuid`, `is_active boolean NOT NULL DEFAULT true`, `created_at timestamptz NOT NULL DEFAULT now()`.
- **`intake_program`:** `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `code varchar(40) NOT NULL UNIQUE`, `name varchar(150) NOT NULL`, `intake_no smallint NOT NULL`, `start_year smallint NOT NULL`, `program_level_code varchar(10) NOT NULL DEFAULT 'DH'`, `training_mode_code varchar(10) NOT NULL DEFAULT 'CQ'`, `department_id uuid REFERENCES org_department(id)`, `specialization_id uuid REFERENCES org_specialization(id)`, `created_at timestamptz NOT NULL DEFAULT now()`.
- **`org_class` (mở rộng bảng `V1`):**
  - Thêm `department_id uuid REFERENCES org_department(id)`, `specialization_id uuid REFERENCES org_specialization(id)`.
- **`student_profile`:**
  - `user_id uuid PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE`, `personal_email varchar(150)` *(email cá nhân từ CSV — **không** đặt `UNIQUE`, tách biệt hoàn toàn với `app_user.email` QNU)*, `birth_date date`, `gender varchar(10)`, `id_card varchar(20)`, `study_status_code smallint`, `intake_no smallint`, `specialization_code varchar(10)`, `department_code varchar(30)`, `updated_at timestamptz NOT NULL DEFAULT now()`.
- **`bcs_class_assignment`:**
  - `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `user_id uuid NOT NULL REFERENCES app_user(id)`, `class_id uuid NOT NULL REFERENCES org_class(id)`, `assigned_by uuid NOT NULL REFERENCES app_user(id)`, `assigned_at timestamptz NOT NULL DEFAULT now()`, `revoked_at timestamptz`.
  - Partial indexes: `(user_id) WHERE revoked_at IS NULL` và `UNIQUE (user_id, class_id) WHERE revoked_at IS NULL`.
- **`advisor_class_assignment`:**
  - `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `user_id uuid NOT NULL REFERENCES app_user(id)`, `class_id uuid NOT NULL REFERENCES org_class(id)`, `assigned_by uuid NOT NULL REFERENCES app_user(id)`, `assigned_at timestamptz NOT NULL DEFAULT now()`, `revoked_at timestamptz`.
  - Partial indexes: `(user_id) WHERE revoked_at IS NULL` và `UNIQUE (user_id, class_id) WHERE revoked_at IS NULL`.

---

## 3. Danh mục Hoạt động, Sự kiện, Quota Pools & Waiting List (`D-4`, `D-5`, `D-6`, `D-7`, `A-EVT-03..05`)

> **Không dựng `system_settings` trong `V2`:** Toàn bộ ngưỡng cấu hình hệ thống nằm trong `application.yml` & biến môi trường.

- **`activity_category`:**
  - `code varchar(50) PRIMARY KEY`, `name varchar(150) NOT NULL UNIQUE`, `default_points int NOT NULL DEFAULT 0 CHECK (default_points >= 0)`, `is_active boolean NOT NULL DEFAULT true`, `created_at timestamptz NOT NULL DEFAULT now()`.
  - Seed 08 danh mục chuẩn (`default_points = 5`) khớp 1-1 `COMMON_ACTIVITY_TYPES` FE: `SCIENCE_SEMINAR` (`Hội thảo khoa học`), `ACADEMIC_SEMINAR` (`Hội thảo học thuật`), `WORKSHOP` (`Workshop`), `VOLUNTEER` (`Tình nguyện xã hội`), `YOUTH_UNION` (`Phong trào Đoàn - Hội`), `CULTURE_ARTS` (`Văn hóa - Văn nghệ`), `SPORTS` (`Thể dục - Thể thao`), `SCIENTIFIC_RESEARCH` (`Nghiên cứu khoa học`). **Không** đặt DB FK từ `events.activity_type` sang bảng này để giữ xanh test Sprint 1.
- **`events` (mở rộng bảng `V1`):**
  - `ALTER COLUMN title TYPE varchar(255)` *(PR 2 `A0` mở cột DB + `@Column(length = 255)` trên `Event.java`; validation `EventUpsert` & FE Form mở `255` ở `QE-12` để bảo toàn test `201` hiện có)*.
  - 4 trường tùy chọn `REQ-EVT-003`: `banner_url varchar(500)`, `organizer_unit varchar(150)`, `participation_conditions text`, `participation_fee varchar(150)`.
  - `next_wait_order bigint NOT NULL DEFAULT 0` *(bộ đếm tuần tự loại bỏ hòa timestamp khi vào `WAITING_LIST` — `TBD-REG-01`)*.
  - `registration_closed_early boolean NOT NULL DEFAULT false` *(owner đóng/mở đăng ký sớm trước `registration_deadline` — `A-EVT-03`)*.
  - `attendance_manual_state varchar(20) NOT NULL DEFAULT 'AUTO' CHECK (attendance_manual_state IN ('AUTO','OPEN','CLOSED'))` *(điều khiển tay `OPEN_ATT`/`CLOSE_ATT`/`AUTO_ATT` chỉ hợp lệ trong `[attendance_open_at, attendance_close_at]` — `A-EVT-04`)*.
  - `allow_offline_sync boolean NOT NULL DEFAULT true` *(bật/tắt chế độ SV Store-and-Forward ngoại tuyến theo từng sự kiện — `D-6`)*.
  - `gps_lat double precision` (`ck_events_gps_lat`: `NULL` hoặc `[-90, 90]`), `gps_lng double precision` (`ck_events_gps_lng`: `NULL` hoặc `[-180, 180]`), `allowed_radius_meters int DEFAULT 50 CHECK (allowed_radius_meters IS NULL OR allowed_radius_meters BETWEEN 10 AND 500)` *(bán kính GPS cấu hình theo sự kiện, mặc định `50m` khớp `SRS REQ-EVT-009` — `A-QE55-01`)*.
  - `evidence_deadline timestamptz`, kèm `CONSTRAINT ck_events_evidence_deadline CHECK (evidence_deadline IS NULL OR evidence_deadline >= attendance_close_at)` *(mặc định ứng dụng `+24 giờ` sau `attendance_close_at` khi bật `EVIDENCE`)*.
  - `cancel_reason varchar(500)` *(lý do hủy sự kiện đã công bố 10–500 ký tự — `QE-32`, `UC008`)*, `cancelled_at timestamptz`, `cancelled_by uuid REFERENCES app_user(id)`.
  - `noshow_processed boolean NOT NULL DEFAULT false`, `noshow_processed_at timestamptz` *(chốt idempotent job No-show 7 ngày — `QE-14`)*.
- **`event_pools`:** *(Mô hình `1 seat = 1 pool` theo `quota-rules.md`)*
  - `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`
  - `event_id uuid NOT NULL REFERENCES events(id)`
  - `scope_type varchar(20) NOT NULL CHECK (scope_type IN ('LOP', 'KHOA', 'KHOI', 'CLB', 'ALL'))`
  - `scope_ref varchar(100) NOT NULL`
  - `capacity int NOT NULL CHECK (capacity >= 1)`
  - `used int NOT NULL DEFAULT 0 CHECK (used >= 0 AND used <= capacity)`
  - `priority int NOT NULL` *(số nhỏ hơn = ưu tiên cao hơn)*
  - `allow_overflow boolean NOT NULL DEFAULT false`
  - `is_mandatory boolean NOT NULL DEFAULT false`
  - `reserved_until timestamptz`
  - `created_at timestamptz NOT NULL DEFAULT now()`
  - Ràng buộc & Index: `UNIQUE (event_id, scope_type, scope_ref)`, `CHECK (NOT is_mandatory OR NOT allow_overflow)`, `CREATE INDEX ix_event_pools_lookup ON event_pools (event_id, priority);`.
- **`registrations` (mở rộng bảng `V1`):**
  - `pool_id uuid REFERENCES event_pools(id)` *(định danh đúng 01 pool đã cấp hoặc hàng chờ của pool đó)*
  - `waiting_at timestamptz`, `wait_order bigint`
  - Indexes: `CREATE INDEX ix_registrations_waitlist ON registrations (event_id, pool_id, wait_order ASC) WHERE status = 'WAITING_LIST';` và `CREATE INDEX ix_registrations_event_status ON registrations (event_id, status);`.

---

## 4. Điểm danh, GPS, Evidence, Appeal, No-show, Notifications & Outbox (`D-2`, `D-6`, `D-7`, `D-8`, `D-9`)

- **`attendance_attempts` (mở rộng bảng `V1`):**
  - `payload_hash varchar(64)` *(SHA-256 chống reuse `Idempotency-Key` sai lệch payload/method — trả `400 VALIDATION_FAILED`)*.
  - Index: `CREATE INDEX ix_attempts_counted ON attendance_attempts (event_id, student_id) WHERE counted = true;`.
- **`attendances` (mở rộng bảng `V1`):**
  - `gps_lat double precision`, `gps_lng double precision`, `gps_accuracy double precision`, `checkin_distance_meters double precision`
  - `suspicious_flag boolean NOT NULL DEFAULT false`, `suspicious_reason varchar(200)`
  - `is_offline_late_sync boolean NOT NULL DEFAULT false` *(đánh dấu bản ghi đồng bộ ngoại tuyến nhận sau `attendance_close_at` trong cửa sổ 24h)*.
  - Index: `CREATE INDEX ix_attendances_lookup ON attendances (event_id, student_id, status);`.
- **`attendance_evidences`:**
  - `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `attendance_id uuid NOT NULL REFERENCES attendances(id)`, `event_id uuid NOT NULL REFERENCES events(id)`, `student_id uuid NOT NULL REFERENCES app_user(id)`, `submitted_by uuid NOT NULL REFERENCES app_user(id)`, `is_proxy boolean NOT NULL DEFAULT false`, `storage_key varchar(255) NOT NULL`, `mime_type varchar(50) NOT NULL`, `file_size_bytes int NOT NULL CHECK (file_size_bytes > 0 AND file_size_bytes < 5242880)`, `reviewed_by uuid REFERENCES app_user(id)`, `reviewed_at timestamptz`, `rejection_reason varchar(255)`, `archived_at timestamptz`, `backup_verified_at timestamptz`, `deleted_at timestamptz`, `created_at timestamptz NOT NULL DEFAULT now()`.
  - Partial indexes: `(event_id, reviewed_at) WHERE reviewed_at IS NULL`, `(student_id)`, `(archived_at, deleted_at)`.
  - *(Quy chuẩn ghi nhận lý do duyệt/ghi đè: Thông tin BCS duyệt/từ chối `reviewed_by`, `reviewed_at`, `rejection_reason` — bao gồm mã `SUPERSEDED_BY_ACCEPTED` khi QR/GPS hợp lệ ghi đè `PENDING` Evidence — được lưu trực tiếp trên `attendance_evidences.rejection_reason`; lý do thất bại ở các lượt tự động nằm trên `attendance_attempts.reason_code`.)*
- **`appeals`:**
  - `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `event_id uuid NOT NULL REFERENCES events(id)`, `student_id uuid NOT NULL REFERENCES app_user(id)`, `attendance_id uuid REFERENCES attendances(id)`, `round smallint NOT NULL CHECK (round IN (1, 2))`, `assigned_role varchar(30) NOT NULL CHECK (assigned_role IN ('CVHT', 'EVENT_OWNER'))` *(CVHT cho Vòng 1 thường; EVENT_OWNER cho Vòng 2 và `NO_SHOW_WAIVER` tuyến thẳng `round = 1` — `A-REV-02`)*, `parent_appeal_id uuid REFERENCES appeals(id)`, `category varchar(40) NOT NULL CHECK (category IN ('ATTENDANCE_MISSING','EVIDENCE_REJECTED','GPS_OR_QR_ERROR','NO_SHOW_WAIVER','OTHER'))`, `status varchar(30) NOT NULL CHECK (status IN ('PENDING','ACCEPTED','REJECTED','EXPIRED'))`, `reason text NOT NULL`, `attachments jsonb`, `t0_anchor_at timestamptz NOT NULL`, `deadline_at timestamptz NOT NULL`, `decided_by uuid REFERENCES app_user(id)`, `decided_role varchar(30)`, `decision_note text`, `decided_at timestamptz`, `created_at timestamptz NOT NULL DEFAULT now()`, `UNIQUE (event_id, student_id, round)`.
  - Indexes: `(assigned_role, status, deadline_at)` và `(student_id)`.
- **`student_restrictions`:**
  - `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `student_id uuid NOT NULL REFERENCES app_user(id)`, `source_event_id uuid NOT NULL REFERENCES events(id)`, `banned_until timestamptz NOT NULL`, `paused_by_appeal_id uuid REFERENCES appeals(id)`, `lifted_by uuid REFERENCES app_user(id)`, `lifted_reason varchar(500)`, `lifted_at timestamptz`, `created_at timestamptz NOT NULL DEFAULT now()`.
  - Index: `(student_id, banned_until DESC)`.
- **`notifications`:**
  - `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `user_id uuid NOT NULL REFERENCES app_user(id) ON DELETE CASCADE`, `type varchar(60) NOT NULL`, `title varchar(200) NOT NULL`, `body text NOT NULL`, `payload jsonb NOT NULL DEFAULT '{}'`, `read_at timestamptz`, `created_at timestamptz NOT NULL DEFAULT now()`.
  - Indexes: `(user_id, created_at DESC)` và `(user_id) WHERE read_at IS NULL`.
- **`outbox_events` & `audit_logs`:**
  - `outbox_events`: `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `event_type varchar(80) NOT NULL`, `payload jsonb NOT NULL`, `status varchar(20) NOT NULL CHECK (status IN ('PENDING', 'PROCESSED', 'DEAD_LETTER'))`, `retry_count smallint NOT NULL DEFAULT 0`, `next_attempt_at timestamptz NOT NULL DEFAULT now()`, `created_at timestamptz NOT NULL DEFAULT now()`, `processed_at timestamptz`.
  - Indexes: `outbox_events (status, next_attempt_at)` và `audit_logs (actor_id, occurred_at)`.

---

## 5. Ánh xạ Tên Bảng Cũ sang Tên Chuẩn `V2`

Mọi tài liệu kiến trúc/kiểm thử không còn dùng tên giả định cũ mà thống nhất theo tên chuẩn sau:

| Tên giả định cũ đã loại bỏ | Tên chuẩn `V2` thống nhất |
|---|---|
| `event_quota_pool` / `event_quota_pools` + `registration_pool_allocations` | `event_pools` + `registrations.pool_id` (`1 seat = 1 pool`) |
| `student_penalties` | `student_restrictions` |
| `org_faculty` / `org_major` | `org_department` / `org_specialization` (+ `intake_program`) |
| `login_attempt_tracker` | `app_user.failed_login_attempts`, `app_user.locked_until` |
| `admin_role_audit` | `audit_logs` + `bcs_class_assignment` / `advisor_class_assignment` / `app_user.auth_version` |
| `oauth_identity_link` | `app_user.email` (`uq_app_user_email_lower`) + `app_user.google_sub` |
| `offline_sync_batches` | `attendance_attempts` + `attendances.is_offline_late_sync` |
| `proxy_attendance_items` | `attendance_evidences` (`submitted_by`, `is_proxy`) + `attendances` (`PROXY_EVIDENCE`) |
| `appeal_histories` | `appeals` (`round IN (1, 2)`, `parent_appeal_id`) + `audit_logs` |
| `retention_archive_log` | `attendance_evidences` (`archived_at`, `backup_verified_at`, `deleted_at`) + `audit_logs` |
| `location_radius_meters` | `events.allowed_radius_meters` |
