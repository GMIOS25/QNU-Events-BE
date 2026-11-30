-- V2 Sprint 2-3 Core Extensions (Frozen Baseline, owned by A0)
-- Covers org structure, CVHT role, auth hardening, activity_category, events V2 columns,
-- quota pools, waiting list, GPS/evidence/appeals/restrictions, notifications, and transactional outbox.

-- ============================================================================
-- 1. Organization Structure & Academic Hierarchy
-- ============================================================================
CREATE TABLE org_department (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  code varchar(30) NOT NULL UNIQUE,
  name varchar(150) NOT NULL,
  raw_name varchar(180),
  parent_id uuid REFERENCES org_department(id),
  is_academic_faculty boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE org_specialization (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  code varchar(10) NOT NULL UNIQUE,
  name varchar(150) NOT NULL,
  abbreviation varchar(30),
  english_name varchar(150),
  department_id uuid REFERENCES org_department(id),
  parent_id uuid REFERENCES org_specialization(id),
  external_group_id uuid,
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE intake_program (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  code varchar(40) NOT NULL UNIQUE,
  name varchar(150) NOT NULL,
  intake_no smallint NOT NULL,
  start_year smallint NOT NULL,
  program_level_code varchar(10) NOT NULL DEFAULT 'DH',
  training_mode_code varchar(10) NOT NULL DEFAULT 'CQ',
  department_id uuid REFERENCES org_department(id),
  specialization_id uuid REFERENCES org_specialization(id),
  created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE org_class
  ADD COLUMN department_id uuid REFERENCES org_department(id),
  ADD COLUMN specialization_id uuid REFERENCES org_specialization(id);

-- ============================================================================
-- 2. Auth, Roles (CVHT), Sessions, Credential Tokens & Class Assignments
-- ============================================================================
DO $$
DECLARE
  v_constraint_name text;
BEGIN
  FOR v_constraint_name IN
    SELECT conname
    FROM pg_constraint
    WHERE conrelid = 'user_role'::regclass
      AND contype = 'c'
  LOOP
    EXECUTE format('ALTER TABLE user_role DROP CONSTRAINT %I', v_constraint_name);
  END LOOP;
END $$;

ALTER TABLE user_role
  ADD CONSTRAINT ck_user_role_valid
  CHECK (role IN ('STUDENT', 'CLASS_REPRESENTATIVE', 'EVENT_OWNER', 'CVHT', 'SYSTEM_ADMIN'));

ALTER TABLE app_user
  ADD COLUMN email varchar(255),
  ADD COLUMN google_sub varchar(128) UNIQUE,
  ADD COLUMN must_change_password boolean NOT NULL DEFAULT false,
  ADD COLUMN failed_login_attempts smallint NOT NULL DEFAULT 0,
  ADD COLUMN last_failed_at timestamptz,
  ADD COLUMN locked_until timestamptz,
  ADD COLUMN auth_version int NOT NULL DEFAULT 0,
  ADD COLUMN unit_id uuid REFERENCES org_department(id);

CREATE UNIQUE INDEX uq_app_user_email_lower
  ON app_user (LOWER(email))
  WHERE email IS NOT NULL;

CREATE INDEX ix_app_user_class ON app_user (class_id);

ALTER TABLE auth_session
  ADD COLUMN refresh_token_hash varchar(64),
  ADD COLUMN remember_me boolean NOT NULL DEFAULT false;

CREATE INDEX ix_auth_session_refresh
  ON auth_session (refresh_token_hash)
  WHERE refresh_token_hash IS NOT NULL;

CREATE TABLE credential_tokens (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
  token_hash varchar(64) NOT NULL UNIQUE,
  purpose varchar(30) NOT NULL CHECK (purpose IN ('ACTIVATION', 'PASSWORD_RESET')),
  expires_at timestamptz NOT NULL,
  used_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE student_profile (
  user_id uuid PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
  personal_email varchar(150),
  birth_date date,
  gender varchar(10),
  id_card varchar(20),
  study_status_code smallint,
  intake_no smallint,
  specialization_code varchar(10),
  department_code varchar(30),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE bcs_class_assignment (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES app_user(id),
  class_id uuid NOT NULL REFERENCES org_class(id),
  assigned_by uuid NOT NULL REFERENCES app_user(id),
  assigned_at timestamptz NOT NULL DEFAULT now(),
  revoked_at timestamptz
);

CREATE INDEX ix_bcs_class_assignment_active_user
  ON bcs_class_assignment (user_id)
  WHERE revoked_at IS NULL;

CREATE UNIQUE INDEX uq_bcs_class_assignment_active
  ON bcs_class_assignment (user_id, class_id)
  WHERE revoked_at IS NULL;

CREATE TABLE advisor_class_assignment (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES app_user(id),
  class_id uuid NOT NULL REFERENCES org_class(id),
  assigned_by uuid NOT NULL REFERENCES app_user(id),
  assigned_at timestamptz NOT NULL DEFAULT now(),
  revoked_at timestamptz
);

CREATE INDEX ix_advisor_class_assignment_active_user
  ON advisor_class_assignment (user_id)
  WHERE revoked_at IS NULL;

CREATE UNIQUE INDEX uq_advisor_class_assignment_active
  ON advisor_class_assignment (user_id, class_id)
  WHERE revoked_at IS NULL;

-- ============================================================================
-- 3. Activity Categories, Events Extensions, Quota Pools & Waiting List
-- ============================================================================
CREATE TABLE activity_category (
  code varchar(50) PRIMARY KEY,
  name varchar(150) NOT NULL UNIQUE,
  default_points int NOT NULL DEFAULT 0 CHECK (default_points >= 0),
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO activity_category (code, name, default_points, is_active) VALUES
  ('SCIENCE_SEMINAR', 'Hội thảo khoa học', 5, true),
  ('ACADEMIC_SEMINAR', 'Hội thảo học thuật', 5, true),
  ('WORKSHOP', 'Workshop', 5, true),
  ('VOLUNTEER', 'Tình nguyện xã hội', 5, true),
  ('YOUTH_UNION', 'Phong trào Đoàn - Hội', 5, true),
  ('CULTURE_ARTS', 'Văn hóa - Văn nghệ', 5, true),
  ('SPORTS', 'Thể dục - Thể thao', 5, true),
  ('SCIENTIFIC_RESEARCH', 'Nghiên cứu khoa học', 5, true)
ON CONFLICT (code) DO NOTHING;

ALTER TABLE events
  ALTER COLUMN title TYPE varchar(255),
  ADD COLUMN banner_url varchar(500),
  ADD COLUMN organizer_unit varchar(150),
  ADD COLUMN participation_conditions text,
  ADD COLUMN participation_fee varchar(150),
  ADD COLUMN next_wait_order bigint NOT NULL DEFAULT 0,
  ADD COLUMN registration_closed_early boolean NOT NULL DEFAULT false,
  ADD COLUMN attendance_manual_state varchar(20) NOT NULL DEFAULT 'AUTO',
  ADD COLUMN allow_offline_sync boolean NOT NULL DEFAULT true,
  ADD COLUMN gps_lat double precision,
  ADD COLUMN gps_lng double precision,
  ADD COLUMN allowed_radius_meters int DEFAULT 50,
  ADD COLUMN evidence_deadline timestamptz,
  ADD COLUMN cancel_reason varchar(500),
  ADD COLUMN cancelled_at timestamptz,
  ADD COLUMN cancelled_by uuid REFERENCES app_user(id),
  ADD COLUMN noshow_processed boolean NOT NULL DEFAULT false,
  ADD COLUMN noshow_processed_at timestamptz,
  ADD CONSTRAINT ck_events_attendance_manual_state CHECK (attendance_manual_state IN ('AUTO', 'OPEN', 'CLOSED')),
  ADD CONSTRAINT ck_events_gps_lat CHECK (gps_lat IS NULL OR gps_lat BETWEEN -90 AND 90),
  ADD CONSTRAINT ck_events_gps_lng CHECK (gps_lng IS NULL OR gps_lng BETWEEN -180 AND 180),
  ADD CONSTRAINT ck_events_allowed_radius CHECK (allowed_radius_meters IS NULL OR allowed_radius_meters BETWEEN 10 AND 500),
  ADD CONSTRAINT ck_events_evidence_deadline CHECK (evidence_deadline IS NULL OR evidence_deadline >= attendance_close_at);

CREATE TABLE event_pools (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  event_id uuid NOT NULL REFERENCES events(id),
  scope_type varchar(20) NOT NULL CHECK (scope_type IN ('LOP', 'KHOA', 'KHOI', 'CLB', 'ALL')),
  scope_ref varchar(100) NOT NULL,
  capacity int NOT NULL CHECK (capacity >= 1),
  used int NOT NULL DEFAULT 0 CHECK (used >= 0 AND used <= capacity),
  priority int NOT NULL,
  allow_overflow boolean NOT NULL DEFAULT false,
  is_mandatory boolean NOT NULL DEFAULT false,
  reserved_until timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (event_id, scope_type, scope_ref),
  CONSTRAINT ck_event_pools_mandatory_no_overflow CHECK (NOT is_mandatory OR NOT allow_overflow)
);

CREATE INDEX ix_event_pools_lookup ON event_pools (event_id, priority);

ALTER TABLE registrations
  ADD COLUMN pool_id uuid REFERENCES event_pools(id),
  ADD COLUMN waiting_at timestamptz,
  ADD COLUMN wait_order bigint;

CREATE INDEX ix_registrations_waitlist
  ON registrations (event_id, pool_id, wait_order ASC)
  WHERE status = 'WAITING_LIST';

CREATE INDEX ix_registrations_event_status
  ON registrations (event_id, status);

-- ============================================================================
-- 4. Attendance Extensions, Evidences, Appeals, Restrictions, Notifications & Outbox
-- ============================================================================
ALTER TABLE attendance_attempts
  ADD COLUMN payload_hash varchar(64);

CREATE INDEX ix_attempts_counted
  ON attendance_attempts (event_id, student_id)
  WHERE counted = true;

ALTER TABLE attendances
  ADD COLUMN gps_lat double precision,
  ADD COLUMN gps_lng double precision,
  ADD COLUMN gps_accuracy double precision,
  ADD COLUMN checkin_distance_meters double precision,
  ADD COLUMN suspicious_flag boolean NOT NULL DEFAULT false,
  ADD COLUMN suspicious_reason varchar(200),
  ADD COLUMN is_offline_late_sync boolean NOT NULL DEFAULT false;

CREATE INDEX ix_attendances_lookup
  ON attendances (event_id, student_id, status);

CREATE TABLE attendance_evidences (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  attendance_id uuid NOT NULL REFERENCES attendances(id),
  event_id uuid NOT NULL REFERENCES events(id),
  student_id uuid NOT NULL REFERENCES app_user(id),
  submitted_by uuid NOT NULL REFERENCES app_user(id),
  is_proxy boolean NOT NULL DEFAULT false,
  storage_key varchar(255) NOT NULL,
  mime_type varchar(50) NOT NULL,
  file_size_bytes int NOT NULL CHECK (file_size_bytes > 0 AND file_size_bytes < 5242880),
  reviewed_by uuid REFERENCES app_user(id),
  reviewed_at timestamptz,
  rejection_reason varchar(255),
  archived_at timestamptz,
  backup_verified_at timestamptz,
  deleted_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX ix_attendance_evidences_pending_review
  ON attendance_evidences (event_id, reviewed_at)
  WHERE reviewed_at IS NULL;

CREATE INDEX ix_attendance_evidences_student
  ON attendance_evidences (student_id);

CREATE INDEX ix_attendance_evidences_retention
  ON attendance_evidences (archived_at, deleted_at);

CREATE TABLE appeals (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  event_id uuid NOT NULL REFERENCES events(id),
  student_id uuid NOT NULL REFERENCES app_user(id),
  attendance_id uuid REFERENCES attendances(id),
  round smallint NOT NULL CHECK (round IN (1, 2)),
  assigned_role varchar(30) NOT NULL,
  parent_appeal_id uuid REFERENCES appeals(id),
  category varchar(40) NOT NULL,
  status varchar(30) NOT NULL,
  reason text NOT NULL,
  attachments jsonb,
  t0_anchor_at timestamptz NOT NULL,
  deadline_at timestamptz NOT NULL,
  decided_by uuid REFERENCES app_user(id),
  decided_role varchar(30),
  decision_note text,
  decided_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (event_id, student_id, round),
  CONSTRAINT ck_appeals_assigned_role CHECK (assigned_role IN ('CVHT', 'EVENT_OWNER')),
  CONSTRAINT ck_appeals_category CHECK (category IN ('ATTENDANCE_MISSING', 'EVIDENCE_REJECTED', 'GPS_OR_QR_ERROR', 'NO_SHOW_WAIVER', 'OTHER')),
  CONSTRAINT ck_appeals_status CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'EXPIRED'))
);

CREATE INDEX ix_appeals_queue
  ON appeals (assigned_role, status, deadline_at);

CREATE INDEX ix_appeals_student
  ON appeals (student_id);

CREATE TABLE student_restrictions (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  student_id uuid NOT NULL REFERENCES app_user(id),
  source_event_id uuid NOT NULL REFERENCES events(id),
  banned_until timestamptz NOT NULL,
  paused_by_appeal_id uuid REFERENCES appeals(id),
  lifted_by uuid REFERENCES app_user(id),
  lifted_reason varchar(500),
  lifted_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX ix_student_restrictions_active
  ON student_restrictions (student_id, banned_until DESC);

CREATE TABLE notifications (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
  type varchar(60) NOT NULL,
  title varchar(200) NOT NULL,
  body text NOT NULL,
  payload jsonb NOT NULL DEFAULT '{}'::jsonb,
  read_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX ix_notifications_user_time
  ON notifications (user_id, created_at DESC);

CREATE INDEX ix_notifications_unread
  ON notifications (user_id)
  WHERE read_at IS NULL;

CREATE TABLE outbox_events (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  event_type varchar(80) NOT NULL,
  payload jsonb NOT NULL,
  status varchar(20) NOT NULL CHECK (status IN ('PENDING', 'PROCESSED', 'DEAD_LETTER')),
  retry_count smallint NOT NULL DEFAULT 0,
  next_attempt_at timestamptz NOT NULL DEFAULT now(),
  created_at timestamptz NOT NULL DEFAULT now(),
  processed_at timestamptz
);

CREATE INDEX ix_outbox_events_poll
  ON outbox_events (status, next_attempt_at);

CREATE INDEX ix_audit_actor_time
  ON audit_logs (actor_id, occurred_at);
