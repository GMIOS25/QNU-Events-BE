-- =============================================================================
-- QNU-Events Bruno API Test — DB Fixture Preparation (PostgreSQL 17, V1 + V2)
-- =============================================================================
-- Khởi tạo dữ liệu nền idempotent cho 01-Auth (lockout), 07-DB-Fixture-Cases/,
-- và các thư mục Sprint 2 (08..14), an toàn khi chạy trên nền bộ Seed 3.000 SV
-- (không đụng bản ghi qa_* hay DemoDataSeeder, không UPDATE/DELETE audit_logs).
--
-- Cách chạy:
--   docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U qnu_events -d qnu_events < src\test\AutomationTest\ApiTest\scripts\prepare-bruno-data.sql
-- =============================================================================

BEGIN;

-- 1. Đảm bảo lớp K49CNTT1 & K49CNTT2 tồn tại
INSERT INTO org_class (id, code, name, faculty_name, cohort_year)
VALUES
    ('00000000-0000-0000-0000-000000000001', 'K49CNTT1', 'K49 Công nghệ thông tin 1', 'Khoa Công nghệ Thông tin', 2024),
    ('00000000-0000-0000-0000-000000000002', 'K49CNTT2', 'K49 Công nghệ thông tin 2', 'Khoa Công nghệ Thông tin', 2024)
ON CONFLICT (code) DO NOTHING;

-- 2. Dọn sạch dữ liệu V2 + V1 cũ của các sự kiện/phiên/thông báo cố định (idempotent)
DELETE FROM student_restrictions
WHERE source_event_id IN (
    '30000000-0000-0000-0000-000000000001'::uuid,
    '30000000-0000-0000-0000-000000000002'::uuid,
    '30000000-0000-0000-0000-000000000003'::uuid,
    '30000000-0000-0000-0000-000000000004'::uuid,
    '30000000-0000-0000-0000-000000000005'::uuid,
    '30000000-0000-0000-0000-000000000006'::uuid,
    '30000000-0000-0000-0000-000000000011'::uuid,
    '30000000-0000-0000-0000-000000000012'::uuid,
    '30000000-0000-0000-0000-000000000013'::uuid
);

DELETE FROM appeals
WHERE parent_appeal_id IS NOT NULL
  AND event_id IN (
    '30000000-0000-0000-0000-000000000001'::uuid,
    '30000000-0000-0000-0000-000000000002'::uuid,
    '30000000-0000-0000-0000-000000000003'::uuid,
    '30000000-0000-0000-0000-000000000004'::uuid,
    '30000000-0000-0000-0000-000000000005'::uuid,
    '30000000-0000-0000-0000-000000000006'::uuid,
    '30000000-0000-0000-0000-000000000011'::uuid,
    '30000000-0000-0000-0000-000000000012'::uuid,
    '30000000-0000-0000-0000-000000000013'::uuid
);

DELETE FROM appeals
WHERE event_id IN (
    '30000000-0000-0000-0000-000000000001'::uuid,
    '30000000-0000-0000-0000-000000000002'::uuid,
    '30000000-0000-0000-0000-000000000003'::uuid,
    '30000000-0000-0000-0000-000000000004'::uuid,
    '30000000-0000-0000-0000-000000000005'::uuid,
    '30000000-0000-0000-0000-000000000006'::uuid,
    '30000000-0000-0000-0000-000000000011'::uuid,
    '30000000-0000-0000-0000-000000000012'::uuid,
    '30000000-0000-0000-0000-000000000013'::uuid
);

DELETE FROM attendance_evidences
WHERE event_id IN (
    '30000000-0000-0000-0000-000000000001'::uuid,
    '30000000-0000-0000-0000-000000000002'::uuid,
    '30000000-0000-0000-0000-000000000003'::uuid,
    '30000000-0000-0000-0000-000000000004'::uuid,
    '30000000-0000-0000-0000-000000000005'::uuid,
    '30000000-0000-0000-0000-000000000006'::uuid,
    '30000000-0000-0000-0000-000000000011'::uuid,
    '30000000-0000-0000-0000-000000000012'::uuid,
    '30000000-0000-0000-0000-000000000013'::uuid
);

DELETE FROM attendance_attempts
WHERE event_id IN (
    '30000000-0000-0000-0000-000000000001'::uuid,
    '30000000-0000-0000-0000-000000000002'::uuid,
    '30000000-0000-0000-0000-000000000003'::uuid,
    '30000000-0000-0000-0000-000000000004'::uuid,
    '30000000-0000-0000-0000-000000000005'::uuid,
    '30000000-0000-0000-0000-000000000006'::uuid,
    '30000000-0000-0000-0000-000000000011'::uuid,
    '30000000-0000-0000-0000-000000000012'::uuid,
    '30000000-0000-0000-0000-000000000013'::uuid
);

DELETE FROM attendances
WHERE event_id IN (
    '30000000-0000-0000-0000-000000000001'::uuid,
    '30000000-0000-0000-0000-000000000002'::uuid,
    '30000000-0000-0000-0000-000000000003'::uuid,
    '30000000-0000-0000-0000-000000000004'::uuid,
    '30000000-0000-0000-0000-000000000005'::uuid,
    '30000000-0000-0000-0000-000000000006'::uuid,
    '30000000-0000-0000-0000-000000000011'::uuid,
    '30000000-0000-0000-0000-000000000012'::uuid,
    '30000000-0000-0000-0000-000000000013'::uuid
);

DELETE FROM registrations
WHERE event_id IN (
    '30000000-0000-0000-0000-000000000001'::uuid,
    '30000000-0000-0000-0000-000000000002'::uuid,
    '30000000-0000-0000-0000-000000000003'::uuid,
    '30000000-0000-0000-0000-000000000004'::uuid,
    '30000000-0000-0000-0000-000000000005'::uuid,
    '30000000-0000-0000-0000-000000000006'::uuid,
    '30000000-0000-0000-0000-000000000011'::uuid,
    '30000000-0000-0000-0000-000000000012'::uuid,
    '30000000-0000-0000-0000-000000000013'::uuid
)
   OR student_id IN (SELECT id FROM app_user WHERE login_id = 'bruno_sv_empty');

DELETE FROM event_pools
WHERE event_id IN (
    '30000000-0000-0000-0000-000000000001'::uuid,
    '30000000-0000-0000-0000-000000000002'::uuid,
    '30000000-0000-0000-0000-000000000003'::uuid,
    '30000000-0000-0000-0000-000000000004'::uuid,
    '30000000-0000-0000-0000-000000000005'::uuid,
    '30000000-0000-0000-0000-000000000006'::uuid,
    '30000000-0000-0000-0000-000000000011'::uuid,
    '30000000-0000-0000-0000-000000000012'::uuid,
    '30000000-0000-0000-0000-000000000013'::uuid
);

DELETE FROM event_audience
WHERE event_id IN (
    '30000000-0000-0000-0000-000000000001'::uuid,
    '30000000-0000-0000-0000-000000000002'::uuid,
    '30000000-0000-0000-0000-000000000003'::uuid,
    '30000000-0000-0000-0000-000000000004'::uuid,
    '30000000-0000-0000-0000-000000000005'::uuid,
    '30000000-0000-0000-0000-000000000006'::uuid,
    '30000000-0000-0000-0000-000000000011'::uuid,
    '30000000-0000-0000-0000-000000000012'::uuid,
    '30000000-0000-0000-0000-000000000013'::uuid
);

DELETE FROM events
WHERE id IN (
    '30000000-0000-0000-0000-000000000001'::uuid,
    '30000000-0000-0000-0000-000000000002'::uuid,
    '30000000-0000-0000-0000-000000000003'::uuid,
    '30000000-0000-0000-0000-000000000004'::uuid,
    '30000000-0000-0000-0000-000000000005'::uuid,
    '30000000-0000-0000-0000-000000000006'::uuid,
    '30000000-0000-0000-0000-000000000011'::uuid,
    '30000000-0000-0000-0000-000000000012'::uuid,
    '30000000-0000-0000-0000-000000000013'::uuid
);

DELETE FROM notifications
WHERE id IN (
    '40000000-0000-0000-0000-000000000001'::uuid,
    '40000000-0000-0000-0000-000000000002'::uuid,
    '40000000-0000-0000-0000-000000000003'::uuid
)
   OR user_id IN (SELECT id FROM app_user WHERE login_id = 'bruno_notif_sv');

DELETE FROM auth_session
WHERE id IN (
    '20000000-0000-0000-0000-000000000001'::uuid,
    '20000000-0000-0000-0000-000000000002'::uuid
)
   OR user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%');

-- Dọn phân công lớp cũ của các tài khoản bruno_* để chạy lặp sạch
DELETE FROM bcs_class_assignment
WHERE user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%');

DELETE FROM advisor_class_assignment
WHERE user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%');

-- 3. Tạo 15 tài khoản bruno_* dùng chung BCrypt(12) hash của sv001 (Demo@12345)
-- Lưu ý: bruno_bcs01 GIỮ NGUYÊN vai trò thuần CLASS_REPRESENTATIVE (cho 07/08 & 07/09);
--        bruno_bcs_dual là tài khoản hai vai trò ['STUDENT','CLASS_REPRESENTATIVE'] + phân công K49CNTT1.
WITH ref_hash AS (
    SELECT password_hash FROM app_user WHERE login_id = 'sv001' LIMIT 1
)
INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, class_id, status, failed_login_attempts, last_failed_at, locked_until)
SELECT v.id, v.login_id, ref_hash.password_hash, v.full_name, v.student_code, v.class_id, v.status, 0, NULL, NULL
FROM ref_hash, (
    VALUES
        ('10000000-0000-0000-0000-000000000001'::uuid, 'bruno_locked',      'Bruno Tài Khoản Bị Khóa',     '4988000001', '00000000-0000-0000-0000-000000000001'::uuid, 'LOCKED'),
        ('10000000-0000-0000-0000-000000000002'::uuid, 'bruno_bcs01',       'Bruno Ban Cán Sự Thuần',      '4988000002', '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000003'::uuid, 'bruno_sv_noclass',  'Bruno SV Không Lớp',          '4988000003', NULL::uuid,                                   'ACTIVE'),
        ('10000000-0000-0000-0000-000000000004'::uuid, 'bruno_sv_rereg',    'Bruno SV Đăng Ký Lại',        '4988000004', '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000005'::uuid, 'bruno_sv_waiting',  'Bruno SV Waiting List',       '4988000005', '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000006'::uuid, 'bruno_sv_empty',    'Bruno SV Lịch Sử Rỗng',       '4988000006', '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000007'::uuid, 'bruno_sv_hist_edge','Bruno SV Lịch Sử Biên',       '4988000007', '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000010'::uuid, 'bruno_lockout01',   'Bruno Khóa Brute-Force',      '4988000010', '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000011'::uuid, 'bruno_auth_s2',     'Bruno Auth Refresh/LogoutAll','4988000011', '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000012'::uuid, 'bruno_bcs_dual',    'Bruno BCS Hai Vai Trò K49-1', '4988000012', '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000013'::uuid, 'bruno_bcs_other',   'Bruno BCS Lớp K49-2',         '4988000013', '00000000-0000-0000-0000-000000000002'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000014'::uuid, 'bruno_cvht01',      'Bruno CVHT Lớp K49-1',        NULL,         '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000015'::uuid, 'bruno_bcs_assign',  'Bruno BCS Chờ Phân Công',     '4988000015', '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000016'::uuid, 'bruno_cvht_other',  'Bruno CVHT Lớp K49-2',        NULL,         '00000000-0000-0000-0000-000000000002'::uuid, 'ACTIVE'),
        ('10000000-0000-0000-0000-000000000017'::uuid, 'bruno_notif_sv',    'Bruno SV Thông Báo',          '4988000017', '00000000-0000-0000-0000-000000000001'::uuid, 'ACTIVE')
) AS v(id, login_id, full_name, student_code, class_id, status)
ON CONFLICT (login_id) DO UPDATE
    SET status = EXCLUDED.status,
        class_id = EXCLUDED.class_id,
        password_hash = EXCLUDED.password_hash,
        failed_login_attempts = 0,
        last_failed_at = NULL,
        locked_until = NULL,
        auth_version = 0;

-- Bảo đảm owner02 không bị khóa brute-force sót từ lần chạy cũ
UPDATE app_user
SET failed_login_attempts = 0, last_failed_at = NULL, locked_until = NULL
WHERE login_id = 'owner02';

DELETE FROM user_role
WHERE user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%');

INSERT INTO user_role (user_id, role)
SELECT u.id, r.role
FROM app_user u
JOIN (
    VALUES
        ('bruno_locked',      'STUDENT'),
        ('bruno_bcs01',       'CLASS_REPRESENTATIVE'),
        ('bruno_sv_noclass',  'STUDENT'),
        ('bruno_sv_rereg',    'STUDENT'),
        ('bruno_sv_waiting',  'STUDENT'),
        ('bruno_sv_empty',    'STUDENT'),
        ('bruno_sv_hist_edge','STUDENT'),
        ('bruno_lockout01',   'STUDENT'),
        ('bruno_auth_s2',     'STUDENT'),
        ('bruno_bcs_dual',    'STUDENT'),
        ('bruno_bcs_dual',    'CLASS_REPRESENTATIVE'),
        ('bruno_bcs_other',   'CLASS_REPRESENTATIVE'),
        ('bruno_cvht01',      'CVHT'),
        ('bruno_bcs_assign',  'CLASS_REPRESENTATIVE'),
        ('bruno_cvht_other',  'CVHT'),
        ('bruno_notif_sv',    'STUDENT')
) AS r(login_id, role) ON u.login_id = r.login_id
ON CONFLICT DO NOTHING;

-- 3b. Phân công lớp V2 hoạt động cho BCS & CVHT Bruno
WITH admin_ref AS (
    SELECT id FROM app_user WHERE login_id = 'admin01' LIMIT 1
)
INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by, assigned_at, revoked_at)
SELECT gen_random_uuid(), u.id, v.class_id, admin_ref.id, now(), NULL
FROM admin_ref, app_user u
JOIN (
    VALUES
        ('bruno_bcs_dual',  '00000000-0000-0000-0000-000000000001'::uuid),
        ('bruno_bcs_other', '00000000-0000-0000-0000-000000000002'::uuid)
) AS v(login_id, class_id) ON u.login_id = v.login_id;

WITH admin_ref AS (
    SELECT id FROM app_user WHERE login_id = 'admin01' LIMIT 1
)
INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by, assigned_at, revoked_at)
SELECT gen_random_uuid(), u.id, v.class_id, admin_ref.id, now(), NULL
FROM admin_ref, app_user u
JOIN (
    VALUES
        ('bruno_cvht01',     '00000000-0000-0000-0000-000000000001'::uuid),
        ('bruno_cvht_other', '00000000-0000-0000-0000-000000000002'::uuid)
) AS v(login_id, class_id) ON u.login_id = v.login_id;

-- 4. Tạo 2 auth_session đặc thù cho TC-AUTH-10 & TC-AUTH-11
INSERT INTO auth_session (id, user_id, issued_at, expires_at, revoked_at)
SELECT '20000000-0000-0000-0000-000000000001'::uuid, u.id, now() - interval '10 minutes', now() + interval '8 hours', NULL
FROM app_user u WHERE u.login_id = 'bruno_locked';

INSERT INTO auth_session (id, user_id, issued_at, expires_at, revoked_at)
SELECT '20000000-0000-0000-0000-000000000002'::uuid, u.id, now() - interval '9 hours', now() - interval '5 minutes', NULL
FROM app_user u WHERE u.login_id = 'sv001';

-- 5. Tạo 6 sự kiện fixture Sprint 1 + 3 sự kiện fixture Sprint 2 (Appeal & GPS chưa cấu hình) thuộc owner01
WITH owner_ref AS (
    SELECT id FROM app_user WHERE login_id = 'owner01' LIMIT 1
)
INSERT INTO events (
    id, owner_id, title, description, location,
    start_at, end_at, registration_deadline, attendance_open_at, attendance_close_at,
    attendance_method, qr_rotation_seconds, qr_grace_seconds,
    quota_total, registered_count, activity_type, activity_points,
    status, version, previewed_version, published_at, published_by, noshow_processed_at
)
SELECT
    e.id, owner_ref.id, e.title, 'Sự kiện fixture Bruno DB-Edge', 'Hội trường A - QNU',
    e.s_at, e.e_at, e.reg_dl, e.att_open, e.att_close,
    e.method, e.qr_rot, e.qr_grace,
    20, e.reg_cnt, 'Hội thảo khoa học', 5,
    e.status, 0, 0,
    CASE WHEN e.status = 'PUBLISHED' THEN now() - interval '48 hours' ELSE NULL END,
    CASE WHEN e.status = 'PUBLISHED' THEN owner_ref.id ELSE NULL END,
    e.noshow_at
FROM owner_ref, (
    VALUES
        ('30000000-0000-0000-0000-000000000001'::uuid, '[BRU-DB] Sự kiện CANCELLED',             'DYNAMIC_QR', 10, 3, 0, 'CANCELLED', now() - interval '10 minutes', now() + interval '2 hours',  now() + interval '1 hour',     now() - interval '10 minutes', now() + interval '2 hours',  NULL::timestamptz),
        ('30000000-0000-0000-0000-000000000002'::uuid, '[BRU-DB] Sự kiện Active WaitingList',    'DYNAMIC_QR', 10, 3, 0, 'PUBLISHED', now() - interval '10 minutes', now() + interval '2 hours',  now() + interval '1 hour',     now() - interval '10 minutes', now() + interval '2 hours',  NULL::timestamptz),
        ('30000000-0000-0000-0000-000000000003'::uuid, '[BRU-DB] Sự kiện Re-Register',           'DYNAMIC_QR', 10, 3, 0, 'PUBLISHED', now() - interval '10 minutes', now() + interval '2 hours',  now() + interval '1 hour',     now() - interval '10 minutes', now() + interval '2 hours',  NULL::timestamptz),
        ('30000000-0000-0000-0000-000000000004'::uuid, '[BRU-DB] Sự kiện QR 5s Grace 0s',         'DYNAMIC_QR',  5, 0, 0, 'PUBLISHED', now() - interval '10 minutes', now() + interval '2 hours',  now() + interval '1 hour',     now() - interval '10 minutes', now() + interval '2 hours',  NULL::timestamptz),
        ('30000000-0000-0000-0000-000000000005'::uuid, '[BRU-DB] Sự kiện Hist Pending/Rej',      'DYNAMIC_QR', 10, 3, 1, 'PUBLISHED', now() - interval '10 minutes', now() + interval '2 hours',  now() + interval '1 hour',     now() - interval '10 minutes', now() + interval '2 hours',  NULL::timestamptz),
        ('30000000-0000-0000-0000-000000000006'::uuid, '[BRU-DB] Sự kiện Hist Cancelled+Reg',    'DYNAMIC_QR', 10, 3, 1, 'PUBLISHED', now() - interval '10 minutes', now() + interval '2 hours',  now() + interval '1 hour',     now() - interval '10 minutes', now() + interval '2 hours',  NULL::timestamptz),
        ('30000000-0000-0000-0000-000000000011'::uuid, '[BRU-DB] Sự kiện Appeal Past Closed',    'DYNAMIC_QR', 10, 3, 1, 'PUBLISHED', now() - interval '5 hours',    now() - interval '3 hours',  now() - interval '5 hours',    now() - interval '5 hours',    now() - interval '2 hours',  NULL::timestamptz),
        ('30000000-0000-0000-0000-000000000012'::uuid, '[BRU-DB] Sự kiện Appeal No-Show',        'DYNAMIC_QR', 10, 3, 0, 'PUBLISHED', now() - interval '34 hours',   now() - interval '32 hours', now() - interval '34 hours',   now() - interval '34 hours',   now() - interval '30 hours', now() - interval '2 hours'),
        ('30000000-0000-0000-0000-000000000013'::uuid, '[BRU-DB] Sự kiện GPS Chưa Cấu Hình',     'GPS',        10, 3, 1, 'PUBLISHED', now() - interval '20 minutes', now() + interval '2 hours',  now() + interval '1 hour',     now() - interval '20 minutes', now() + interval '2 hours',  NULL::timestamptz)
) AS e(id, title, method, qr_rot, qr_grace, reg_cnt, status, s_at, e_at, reg_dl, att_open, att_close, noshow_at);

INSERT INTO event_audience (event_id, class_id)
VALUES
    ('30000000-0000-0000-0000-000000000001'::uuid, '00000000-0000-0000-0000-000000000001'::uuid),
    ('30000000-0000-0000-0000-000000000002'::uuid, '00000000-0000-0000-0000-000000000001'::uuid),
    ('30000000-0000-0000-0000-000000000003'::uuid, '00000000-0000-0000-0000-000000000001'::uuid),
    ('30000000-0000-0000-0000-000000000004'::uuid, '00000000-0000-0000-0000-000000000001'::uuid),
    ('30000000-0000-0000-0000-000000000005'::uuid, '00000000-0000-0000-0000-000000000001'::uuid),
    ('30000000-0000-0000-0000-000000000006'::uuid, '00000000-0000-0000-0000-000000000001'::uuid),
    ('30000000-0000-0000-0000-000000000011'::uuid, '00000000-0000-0000-0000-000000000001'::uuid),
    ('30000000-0000-0000-0000-000000000012'::uuid, '00000000-0000-0000-0000-000000000001'::uuid),
    ('30000000-0000-0000-0000-000000000013'::uuid, '00000000-0000-0000-0000-000000000001'::uuid)
ON CONFLICT DO NOTHING;

-- 6. Seed các dòng registrations, attendances & notifications biên
INSERT INTO registrations (id, event_id, student_id, status, created_at, updated_at)
SELECT gen_random_uuid(), '30000000-0000-0000-0000-000000000002'::uuid, u.id, 'WAITING_LIST', now(), now()
FROM app_user u WHERE u.login_id = 'bruno_sv_waiting';

INSERT INTO registrations (id, event_id, student_id, status, created_at, updated_at)
SELECT gen_random_uuid(), '30000000-0000-0000-0000-000000000003'::uuid, u.id, 'CANCELLED', now() - interval '15 minutes', now() - interval '15 minutes'
FROM app_user u WHERE u.login_id = 'bruno_sv_rereg';

INSERT INTO registrations (id, event_id, student_id, status, created_at, updated_at)
SELECT gen_random_uuid(), '30000000-0000-0000-0000-000000000005'::uuid, u.id, 'REGISTERED', now() - interval '5 minutes', now() - interval '5 minutes'
FROM app_user u WHERE u.login_id = 'bruno_sv_hist_edge';

INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at, created_at)
SELECT gen_random_uuid(), '30000000-0000-0000-0000-000000000005'::uuid, u.id, 'DYNAMIC_QR', 'PENDING', now() - interval '4 minutes', now() - interval '4 minutes'
FROM app_user u WHERE u.login_id = 'bruno_sv_hist_edge';

INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at, created_at)
SELECT gen_random_uuid(), '30000000-0000-0000-0000-000000000005'::uuid, u.id, 'DYNAMIC_QR', 'REJECTED', now() - interval '3 minutes', now() - interval '3 minutes'
FROM app_user u WHERE u.login_id = 'bruno_sv_hist_edge';

INSERT INTO registrations (id, event_id, student_id, status, created_at, updated_at)
SELECT gen_random_uuid(), '30000000-0000-0000-0000-000000000006'::uuid, u.id, 'CANCELLED', now() - interval '10 minutes', now() - interval '10 minutes'
FROM app_user u WHERE u.login_id = 'bruno_sv_hist_edge';

INSERT INTO registrations (id, event_id, student_id, status, created_at, updated_at)
SELECT gen_random_uuid(), '30000000-0000-0000-0000-000000000006'::uuid, u.id, 'REGISTERED', now() - interval '1 minute', now() - interval '1 minute'
FROM app_user u WHERE u.login_id = 'bruno_sv_hist_edge';

-- 6b. Fixture cho 13-Sprint2-Appeals-2Round-Review (sv001: REGISTERED quá hạn điểm danh & NO_SHOW đã chốt)
INSERT INTO registrations (id, event_id, student_id, status, created_at, updated_at)
SELECT gen_random_uuid(), '30000000-0000-0000-0000-000000000011'::uuid, u.id, 'REGISTERED', now() - interval '6 hours', now() - interval '6 hours'
FROM app_user u WHERE u.login_id = 'sv001';

INSERT INTO registrations (id, event_id, student_id, status, created_at, updated_at)
SELECT gen_random_uuid(), '30000000-0000-0000-0000-000000000012'::uuid, u.id, 'NO_SHOW', now() - interval '36 hours', now() - interval '2 hours'
FROM app_user u WHERE u.login_id = 'sv001';

INSERT INTO registrations (id, event_id, student_id, status, created_at, updated_at)
SELECT gen_random_uuid(), '30000000-0000-0000-0000-000000000013'::uuid, u.id, 'REGISTERED', now() - interval '30 minutes', now() - interval '30 minutes'
FROM app_user u WHERE u.login_id = 'sv002';

-- 6c. Fixture thông báo cho 08-Sprint2-Auth-Notifications-Categories
INSERT INTO notifications (id, user_id, type, title, body, payload, read_at, created_at)
SELECT '40000000-0000-0000-0000-000000000001'::uuid, u.id, 'NOTIFY_EVENT_CANCELLED',
       '[BRU-NOTIF] Thông báo chưa đọc 1', 'Nội dung thông báo kiểm thử Bruno 1',
       '{"source":"bruno"}'::jsonb, NULL, now() - interval '10 minutes'
FROM app_user u WHERE u.login_id = 'bruno_notif_sv';

INSERT INTO notifications (id, user_id, type, title, body, payload, read_at, created_at)
SELECT '40000000-0000-0000-0000-000000000002'::uuid, u.id, 'NOTIFY_WAITLIST_PROMOTED',
       '[BRU-NOTIF] Thông báo chưa đọc 2', 'Nội dung thông báo kiểm thử Bruno 2',
       '{"source":"bruno"}'::jsonb, NULL, now() - interval '5 minutes'
FROM app_user u WHERE u.login_id = 'bruno_notif_sv';

INSERT INTO notifications (id, user_id, type, title, body, payload, read_at, created_at)
SELECT '40000000-0000-0000-0000-000000000003'::uuid, u.id, 'NOTIFY_APPEAL_DECIDED',
       '[BRU-NOTIF] Thông báo người dùng khác', 'Chỉ thuộc sv002 để kiểm thử chống IDOR 404',
       '{"source":"bruno"}'::jsonb, NULL, now() - interval '3 minutes'
FROM app_user u WHERE u.login_id = 'sv002';

COMMIT;

SELECT login_id, status, class_id FROM app_user WHERE login_id LIKE 'bruno_%' ORDER BY login_id;
