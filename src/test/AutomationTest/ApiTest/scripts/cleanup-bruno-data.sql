-- =============================================================================
-- QNU-Events Bruno API Test — Cleanup Test Data (PostgreSQL 17, V1 + V2)
-- =============================================================================
-- Dọn sạch toàn bộ sự kiện [BRU-*], dữ liệu V1+V2 liên quan, dữ liệu import
-- thử nghiệm (BRU901 / 9901 / K49_9901_BRU / 499901%) và các user bruno_*.
-- Lưu ý:
--   - KHÔNG BAO GIỜ UPDATE/DELETE bảng audit_logs (trigger trg_audit_logs_immutable).
--   - Bảo vệ mọi bản ghi DemoDataSeeder và bộ Seed 3.000 SV (qa_*).
-- =============================================================================

BEGIN;

-- 1. Dọn các bảng con V2 + V1 gắn với sự kiện [BRU-*] hoặc user bruno_* / 499901%
DELETE FROM student_restrictions
WHERE source_event_id IN (SELECT id FROM events WHERE title LIKE '[BRU-%' OR title = 'AI1')
   OR student_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%' OR student_code LIKE '499901%');

DELETE FROM appeals
WHERE parent_appeal_id IS NOT NULL
  AND (event_id IN (SELECT id FROM events WHERE title LIKE '[BRU-%' OR title = 'AI1')
       OR student_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%' OR student_code LIKE '499901%'));

DELETE FROM appeals
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[BRU-%' OR title = 'AI1')
   OR student_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%' OR student_code LIKE '499901%');

DELETE FROM attendance_evidences
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[BRU-%' OR title = 'AI1')
   OR student_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%' OR student_code LIKE '499901%');

DELETE FROM attendance_attempts
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[BRU-%' OR title = 'AI1')
   OR student_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%' OR student_code LIKE '499901%');

DELETE FROM attendances
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[BRU-%' OR title = 'AI1')
   OR student_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%' OR student_code LIKE '499901%');

DELETE FROM registrations
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[BRU-%' OR title = 'AI1')
   OR student_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%' OR student_code LIKE '499901%');

DELETE FROM event_pools
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[BRU-%' OR title = 'AI1');

DELETE FROM event_audience
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[BRU-%' OR title = 'AI1');

DELETE FROM events
WHERE title LIKE '[BRU-%' OR title = 'AI1';

-- 2. Dọn thông báo, outbox, phân công lớp và phiên của Bruno
DELETE FROM notifications
WHERE id IN (
    '40000000-0000-0000-0000-000000000001'::uuid,
    '40000000-0000-0000-0000-000000000002'::uuid,
    '40000000-0000-0000-0000-000000000003'::uuid
)
   OR title LIKE '[BRU-%'
   OR user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%' OR student_code LIKE '499901%');

DELETE FROM outbox_events
WHERE payload::text LIKE '%[BRU-%';

DELETE FROM bcs_class_assignment
WHERE user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%');

DELETE FROM advisor_class_assignment
WHERE user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%');

DELETE FROM auth_session
WHERE id IN (
    '20000000-0000-0000-0000-000000000001'::uuid,
    '20000000-0000-0000-0000-000000000002'::uuid
)
   OR user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%' OR student_code LIKE '499901%');

DELETE FROM student_profile
WHERE user_id IN (SELECT id FROM app_user WHERE login_id LIKE 'bruno_%' OR student_code LIKE '499901%');

DELETE FROM user_role
WHERE user_id IN (
    SELECT id FROM app_user
    WHERE (login_id LIKE 'bruno_%' OR student_code LIKE '499901%')
      AND id NOT IN (SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL)
);

DELETE FROM app_user
WHERE (login_id LIKE 'bruno_%' OR student_code LIKE '499901%')
  AND id NOT IN (SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL);

-- 3. Dọn danh mục học thuật synthetic tạo ra từ 14-Sprint2-Admin-Assignments-Imports
DELETE FROM org_class
WHERE code = 'K49_9901_BRU'
  AND id NOT IN (SELECT class_id FROM app_user WHERE class_id IS NOT NULL)
  AND id NOT IN (SELECT class_id FROM event_audience);

DELETE FROM intake_program WHERE code = '9901DHCQK49';
DELETE FROM org_specialization WHERE code = '9901';
DELETE FROM org_department WHERE code = 'BRU901';

COMMIT;
