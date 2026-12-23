-- =============================================================================
-- QNU-Events JMeter Performance Test Data Cleanup (PostgreSQL 17, V1 + V2)
-- =============================================================================
-- Dọn sạch dữ liệu phát sinh trong quá trình chạy JMeter:
--   1. Toàn bộ sự kiện tạm `[JMETER-*]` và các bảng con V1+V2 liên quan
--      (appeals, student_restrictions, attendance_evidences, attendance_attempts,
--      attendances, registrations, event_pools, event_audience, events).
--   2. Các tài khoản giả lập tạm `perf_sv_*` và dữ liệu import P3 (`5999*` / `p3_sv_*`).
--
-- BẢO TOÀN TUYỆT ĐỐI:
--   - KHÔNG xóa tài khoản DemoDataSeeder (`owner01`, `sv001`, `admin01`, `cvht01`, ...)
--     và KHÔNG xóa tài khoản/sự kiện bộ QA seed (`qa_*`).
--   - KHÔNG UPDATE/DELETE trên `audit_logs` (bảng bất biến `trg_audit_logs_immutable`),
--     và luôn bảo vệ `DELETE FROM app_user` bằng điều kiện không còn FK từ `audit_logs`.
-- =============================================================================

BEGIN;

-- 1. Xóa bảng con V2 & V1 gắn với sự kiện [JMETER-*] hoặc user tạm perf_sv_* / p3_*
DELETE FROM student_restrictions
WHERE source_event_id IN (SELECT id FROM events WHERE title LIKE '[JMETER-%')
   OR student_id IN (
       SELECT id FROM app_user
       WHERE login_id LIKE 'perf_sv_%'
          OR student_code LIKE '5999%'
          OR student_code LIKE '0599%'
          OR student_code LIKE '5998%'
          OR student_code LIKE '0598%'
          OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
   );

DELETE FROM appeals
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[JMETER-%')
   OR student_id IN (
       SELECT id FROM app_user
       WHERE login_id LIKE 'perf_sv_%'
          OR student_code LIKE '5999%'
          OR student_code LIKE '0599%'
          OR student_code LIKE '5998%'
          OR student_code LIKE '0598%'
          OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
   );

DELETE FROM attendance_evidences
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[JMETER-%')
   OR student_id IN (
       SELECT id FROM app_user
       WHERE login_id LIKE 'perf_sv_%'
          OR student_code LIKE '5999%'
          OR student_code LIKE '0599%'
          OR student_code LIKE '5998%'
          OR student_code LIKE '0598%'
          OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
   )
   OR submitted_by IN (
       SELECT id FROM app_user
       WHERE login_id LIKE 'perf_sv_%'
          OR student_code LIKE '5999%'
          OR student_code LIKE '0599%'
          OR student_code LIKE '5998%'
          OR student_code LIKE '0598%'
          OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
   );

DELETE FROM attendance_attempts
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[JMETER-%')
   OR student_id IN (
       SELECT id FROM app_user
       WHERE login_id LIKE 'perf_sv_%'
          OR student_code LIKE '5999%'
          OR student_code LIKE '0599%'
          OR student_code LIKE '5998%'
          OR student_code LIKE '0598%'
          OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
   );

DELETE FROM attendances
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[JMETER-%')
   OR student_id IN (
       SELECT id FROM app_user
       WHERE login_id LIKE 'perf_sv_%'
          OR student_code LIKE '5999%'
          OR student_code LIKE '0599%'
          OR student_code LIKE '5998%'
          OR student_code LIKE '0598%'
          OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
   );

DELETE FROM registrations
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[JMETER-%')
   OR student_id IN (
       SELECT id FROM app_user
       WHERE login_id LIKE 'perf_sv_%'
          OR student_code LIKE '5999%'
          OR student_code LIKE '0599%'
          OR student_code LIKE '5998%'
          OR student_code LIKE '0598%'
          OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
   );

DELETE FROM event_pools
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[JMETER-%');

DELETE FROM event_audience
WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[JMETER-%');

DELETE FROM events
WHERE title LIKE '[JMETER-%';

-- 2. Xóa bảng con V2 & V1 của tài khoản tạm perf_sv_* và dữ liệu import P3
DELETE FROM notifications
WHERE user_id IN (
    SELECT id FROM app_user
    WHERE login_id LIKE 'perf_sv_%'
       OR student_code LIKE '5999%'
       OR student_code LIKE '0599%'
       OR student_code LIKE '5998%'
       OR student_code LIKE '0598%'
       OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
);

DELETE FROM outbox_events
WHERE payload::text LIKE '%[JMETER-%';

DELETE FROM bcs_class_assignment
WHERE user_id IN (
    SELECT id FROM app_user
    WHERE login_id LIKE 'perf_sv_%'
       OR student_code LIKE '5999%'
       OR student_code LIKE '0599%'
       OR student_code LIKE '5998%'
       OR student_code LIKE '0598%'
       OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
);

DELETE FROM advisor_class_assignment
WHERE user_id IN (
    SELECT id FROM app_user
    WHERE login_id LIKE 'perf_sv_%'
       OR student_code LIKE '5999%'
       OR student_code LIKE '0599%'
       OR student_code LIKE '5998%'
       OR student_code LIKE '0598%'
       OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
);

DELETE FROM credential_tokens
WHERE user_id IN (
    SELECT id FROM app_user
    WHERE login_id LIKE 'perf_sv_%'
       OR student_code LIKE '5999%'
       OR student_code LIKE '0599%'
       OR student_code LIKE '5998%'
       OR student_code LIKE '0598%'
       OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
);

DELETE FROM student_profile
WHERE user_id IN (
    SELECT id FROM app_user
    WHERE login_id LIKE 'perf_sv_%'
       OR student_code LIKE '5999%'
       OR student_code LIKE '0599%'
       OR student_code LIKE '5998%'
       OR student_code LIKE '0598%'
       OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
);

DELETE FROM auth_session
WHERE user_id IN (
    SELECT id FROM app_user
    WHERE login_id LIKE 'perf_sv_%'
       OR student_code LIKE '5999%'
       OR student_code LIKE '0599%'
       OR student_code LIKE '5998%'
       OR student_code LIKE '0598%'
       OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
);

DELETE FROM user_role
WHERE user_id IN (
    SELECT id FROM app_user
    WHERE login_id LIKE 'perf_sv_%'
       OR student_code LIKE '5999%'
       OR student_code LIKE '0599%'
       OR student_code LIKE '5998%'
       OR student_code LIKE '0598%'
       OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
);

-- Bảo vệ ràng buộc FK audit_logs.actor_id (bảng audit_logs bất biến theo trigger)
DELETE FROM app_user
WHERE (
    login_id LIKE 'perf_sv_%'
    OR student_code LIKE '5999%'
    OR student_code LIKE '0599%'
    OR student_code LIKE '5998%'
    OR student_code LIKE '0598%'
    OR LOWER(COALESCE(email, '')) LIKE 'p3_%@st.qnu.edu.vn'
)
AND id NOT IN (
    SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL
);

COMMIT;
