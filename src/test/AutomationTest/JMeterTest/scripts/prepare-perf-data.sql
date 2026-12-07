-- =============================================================================
-- QNU-Events JMeter Performance Test Data Preparation (PostgreSQL 17, V1 + V2)
-- =============================================================================
-- Ghi chú (QE-85 / Subsumed QE-27):
--   - Chế độ khuyến nghị cho Sprint 2+: nạp bộ QA seed 3.000 SV tổng hợp qua
--     `scripts/load-qa-dataset.ps1` (tự đồng bộ JMeterTest/data/perf_students.csv).
--   - Script này là phương án dự phòng độc lập tạo nhanh N sinh viên `perf_sv_*`
--     tương thích hoàn toàn với lược đồ V2 (`app_user.email` + `student_profile`),
--     giữ nguyên toàn bộ tài khoản DemoDataSeeder và qa_*.
--
-- Cách chạy:
--   docker compose exec -T postgres psql -U qnu_events -d qnu_events \
--     -v student_count=100 < src/test/AutomationTest/JMeterTest/scripts/prepare-perf-data.sql
-- =============================================================================

\if :{?student_count}
\else
\set student_count 100
\endif

BEGIN;

-- Bảo đảm lớp K49CNTT1 tồn tại (giữ nguyên baseline DemoDataSeeder)
INSERT INTO org_class (id, code, name, faculty_name, cohort_year)
VALUES (
    '00000000-0000-0000-0000-000000000001',
    'K49CNTT1',
    'K49 Công nghệ thông tin 1',
    'Khoa Công nghệ Thông tin',
    2024
)
ON CONFLICT (code) DO NOTHING;

-- Tạo N tài khoản sinh viên perf_sv_0001 .. perf_sv_NNNN (idempotent, V2-compatible)
WITH ref_hash AS (
    SELECT password_hash
    FROM app_user
    WHERE login_id = 'sv001'
    LIMIT 1
),
target_class AS (
    SELECT id FROM org_class WHERE code = 'K49CNTT1' LIMIT 1
),
seq AS (
    SELECT generate_series(1, :student_count) AS n
)
INSERT INTO app_user (
    id, login_id, email, password_hash, full_name, student_code, class_id, status, must_change_password
)
SELECT
    gen_random_uuid(),
    'perf_sv_' || lpad(seq.n::text, 4, '0'),
    'perf_sv_' || lpad(seq.n::text, 4, '0') || '@st.qnu.edu.vn',
    ref_hash.password_hash,
    'Sinh viên Hiệu năng ' || lpad(seq.n::text, 4, '0'),
    '4999' || lpad(seq.n::text, 6, '0'),
    target_class.id,
    'ACTIVE',
    false
FROM seq, ref_hash, target_class
ON CONFLICT (login_id) DO NOTHING;

-- Gán vai trò STUDENT (idempotent)
INSERT INTO user_role (user_id, role)
SELECT u.id, 'STUDENT'
FROM app_user u
WHERE u.login_id LIKE 'perf_sv_%'
ON CONFLICT DO NOTHING;

-- Bổ sung hồ sơ student_profile (V2) để khớp đầy đủ EventPoolMatcher (KHOI/KHOA/LOP)
INSERT INTO student_profile (
    user_id, personal_email, birth_date, gender, id_card,
    study_status_code, intake_no, specialization_code, department_code
)
SELECT
    u.id,
    u.login_id || '@synthetic.qnu.invalid',
    DATE '2006-01-15',
    'Nam',
    '052206' || right(u.student_code, 6),
    1,
    49,
    '105',
    '105'
FROM app_user u
WHERE u.login_id LIKE 'perf_sv_%'
ON CONFLICT (user_id) DO NOTHING;

COMMIT;

-- Kiểm tra số lượng tài khoản hiệu năng đã sẵn sàng
SELECT count(*) AS ready_perf_students
FROM app_user
WHERE login_id LIKE 'perf_sv_%' AND status = 'ACTIVE';
