-- =============================================================================
-- QNU-Events Sprint 2 QA Seed Dataset (PostgreSQL 17, V1 + V2 Schema)
-- =============================================================================
-- Parent Story : QE-85 (Subsumed QE-27)
-- Policy       : 100% synthetic/anonymized data — ZERO real student PII copied
--                from D:\QNU-EVENT\student data\.
-- Baseline     : Preserves DemoDataSeeder accounts (owner01, owner02, sv001..003,
--                admin01, cvht01) and classes (K49CNTT1, K49CNTT2) untouched.
--                Reuses sv001's BCrypt(12) password_hash (Demo@12345).
-- Idempotency  : Deterministic UUIDs (namespace a200xxxx-0000-4000-8000-...)
--                with ON CONFLICT DO NOTHING and exact counter synchronization.
-- Usage        :
--   docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U qnu_events -d qnu_events < scripts/seed-qa-dataset.sql
-- =============================================================================

BEGIN;

-- =============================================================================
-- 0. Pre-flight check: require DemoDataSeeder baseline accounts & V2 tables
-- =============================================================================
DO $$
DECLARE
    v_missing text;
BEGIN
    SELECT string_agg(req_login, ', ')
    INTO v_missing
    FROM unnest(ARRAY['owner01', 'owner02', 'sv001', 'sv002', 'sv003', 'admin01', 'cvht01']) AS req_login
    WHERE NOT EXISTS (SELECT 1 FROM app_user u WHERE u.login_id = req_login);

    IF v_missing IS NOT NULL THEN
        RAISE EXCEPTION 'Missing DemoDataSeeder baseline accounts (%). Start QNU-Events-BE with profile dev first.', v_missing;
    END IF;
END $$;

-- Ensure baseline classes exist (defensive; DemoDataSeeder already creates these)
INSERT INTO org_class (id, code, name, faculty_name, cohort_year)
VALUES
    ('00000000-0000-0000-0000-000000000001'::uuid, 'K49CNTT1', 'K49 Công nghệ thông tin 1', 'Khoa Công nghệ Thông tin', 2024),
    ('00000000-0000-0000-0000-000000000002'::uuid, 'K49CNTT2', 'K49 Công nghệ thông tin 2', 'Khoa Công nghệ Thông tin', 2024)
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 1. Academic Catalogs: org_department (13), org_specialization (26),
--    intake_program (80), org_class (72 QA + 2 baseline = 74)
--    Uses public institutional QNU faculty structure (zero personal PII) and
--    canonical UUIDs aligned with docs/import-contract/samples/*.csv.
-- =============================================================================
INSERT INTO org_department (id, code, name, raw_name, parent_id, is_academic_faculty)
VALUES
    ('a2000100-0000-4000-8000-000000000000'::uuid, '000', 'Trường Đại học Quy Nhơn', '[000] Trường Đại học Quy Nhơn', NULL, false)
ON CONFLICT DO NOTHING;

INSERT INTO org_department (id, code, name, raw_name, parent_id, is_academic_faculty)
VALUES
    ('1e05a8fb-7c1c-4c29-9adc-39113d3f70c0'::uuid, '101', 'Khoa Toán và Thống kê', '[101] Khoa Toán và Thống kê', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('24d2865f-ad8b-4c86-8a70-745045a98fbc'::uuid, '105', 'Khoa Công nghệ thông tin', '[105] Khoa Công nghệ thông tin', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('9808f56b-ff6f-4d64-b55c-e0b9f8f0ed84'::uuid, '109', 'Khoa Ngoại ngữ', '[109] Khoa Ngoại ngữ', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('3db44414-823b-4cc9-a194-ed8a56fa492b'::uuid, '111', 'Khoa Giáo dục Tiểu học và Mầm non', '[111] Khoa Giáo dục Tiểu học và Mầm non', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('6deba5e5-ce50-42e0-9383-2eca37da9686'::uuid, '112', 'Khoa Giáo dục thể chất', '[112] Khoa Giáo dục thể chất', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('b688c33c-b3a4-4566-b0ee-e77f44f90779'::uuid, '113', 'Khoa Lý luận chính trị - Luật và Quản lý nhà nước', '[113] Khoa Lý luận chính trị - Luật và Quản lý nhà nước', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('4c666978-2e9f-4dea-b7d9-f1709b0ca011'::uuid, '114', 'Khoa Kinh tế và Kế toán', '[114] Khoa Kinh tế và Kế toán', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('bccbbc59-d02a-4a3d-abbf-91529f97866a'::uuid, '115', 'Khoa Tài chính - Ngân hàng và Quản trị kinh doanh', '[115] Khoa Tài chính - Ngân hàng và Quản trị kinh doanh', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('8496601b-1021-497f-bf86-bbe763de6bb2'::uuid, '116', 'Khoa Kỹ thuật và Công nghệ', '[116] Khoa Kỹ thuật và Công nghệ', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('d0f597d3-f893-4967-b2da-70be84945ea7'::uuid, '201', 'Khoa Sư phạm', '[201] Khoa Sư phạm', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('fc85891b-4d45-4ac2-8d82-2f531d4f9f93'::uuid, '202', 'Khoa Khoa học Tự nhiên', '[202] Khoa Khoa học Tự nhiên', 'a2000100-0000-4000-8000-000000000000'::uuid, true),
    ('7fd2d04a-7550-4696-b8eb-c04a7c50e0ee'::uuid, '203', 'Khoa Khoa học Xã hội và Nhân văn', '[203] Khoa Khoa học Xã hội và Nhân văn', 'a2000100-0000-4000-8000-000000000000'::uuid, true)
ON CONFLICT DO NOTHING;

-- Pass 1: 24 top-level specializations across all 12 faculties
INSERT INTO org_specialization (id, code, name, abbreviation, english_name, department_id, parent_id, is_active)
SELECT v.id, v.code, v.name, v.abbr, v.en_name, d.id, NULL, true
FROM (VALUES
    ('97668d0c-7ebb-4a79-885b-3c064831d570'::uuid, '101', 'Sư phạm Toán học', 'SPT', 'Mathematics Teacher Education', '201'),
    ('0d03377f-f79f-4f20-840e-ef1390b4dd40'::uuid, '105', 'Công nghệ thông tin', 'CNTT', 'Information Technology', '105'),
    ('5a868897-78e5-41b4-b05b-8b5babe628bb'::uuid, '119', 'Kỹ thuật phần mềm', 'KTPM', 'Software Engineering', '105'),
    ('9b13720a-817c-40c8-98b2-6224c5e16620'::uuid, '410', 'Trí tuệ nhân tạo', 'TTNT', 'Artificial Intelligence', '105'),
    ('ae25e3dd-1331-4934-be41-5373308a878e'::uuid, '409', 'Logistics và quản lý chuỗi cung ứng', 'LOG', 'Logistics and Supply Chain Management', '115'),
    ('640019d5-9060-4cdd-8504-c0b56d33e96c'::uuid, '752', 'Ngôn ngữ Trung Quốc', 'NNTQ', 'Chinese Language', '109'),
    ('ce55c627-2ff7-495d-896d-5fe8c4cb4e14'::uuid, '411', 'Khoa học dữ liệu', 'KHDL', 'Data Science', '101'),
    ('f1000000-0000-4000-8000-000000000412'::uuid, '412', 'Kinh tế số', 'KTS', 'Digital Economics', '114'),
    ('f1000000-0000-4000-8000-000000000502'::uuid, '502', 'Kế toán (Định hướng ACCA)', 'KTACCA', 'Accounting (ACCA)', '114'),
    ('f1000000-0000-4000-8000-000000000503'::uuid, '503', 'Tài chính - Ngân hàng (Tiếng Anh)', 'TCNHTA', 'Finance and Banking (English)', '115'),
    ('a2000200-0000-4000-8000-000000000001'::uuid, '102', 'Sư phạm Vật lý', 'SPVL', 'Physics Teacher Education', '201'),
    ('a2000200-0000-4000-8000-000000000002'::uuid, '103', 'Sư phạm Hóa học', 'SPHH', 'Chemistry Teacher Education', '201'),
    ('a2000200-0000-4000-8000-000000000003'::uuid, '204', 'Toán ứng dụng', 'TUD', 'Applied Mathematics', '101'),
    ('a2000200-0000-4000-8000-000000000004'::uuid, '209', 'Ngôn ngữ Anh', 'NNA', 'English Language', '109'),
    ('a2000200-0000-4000-8000-000000000005'::uuid, '211', 'Giáo dục Tiểu học', 'GDTH', 'Primary Education', '111'),
    ('a2000200-0000-4000-8000-000000000006'::uuid, '212', 'Giáo dục Mầm non', 'GDMN', 'Early Childhood Education', '111'),
    ('a2000200-0000-4000-8000-000000000007'::uuid, '213', 'Giáo dục Thể chất', 'GDTC', 'Physical Education', '112'),
    ('a2000200-0000-4000-8000-000000000008'::uuid, '214', 'Luật', 'LUAT', 'Law', '113'),
    ('a2000200-0000-4000-8000-000000000009'::uuid, '215', 'Kế toán', 'KT', 'Accounting', '114'),
    ('a2000200-0000-4000-8000-000000000010'::uuid, '216', 'Quản trị kinh doanh', 'QTKD', 'Business Administration', '115'),
    ('a2000200-0000-4000-8000-000000000011'::uuid, '116', 'Kỹ thuật điện', 'KTD', 'Electrical Engineering', '116'),
    ('a2000200-0000-4000-8000-000000000012'::uuid, '121', 'Kỹ thuật cơ khí động lực', 'CKDL', 'Automotive Engineering', '116'),
    ('a2000200-0000-4000-8000-000000000013'::uuid, '222', 'Công nghệ sinh học', 'CNSH', 'Biotechnology', '202'),
    ('a2000200-0000-4000-8000-000000000014'::uuid, '223', 'Quản lý văn hóa', 'QLVH', 'Cultural Management', '203')
) AS v(id, code, name, abbr, en_name, dept_code)
JOIN org_department d ON d.code = v.dept_code
ON CONFLICT DO NOTHING;

-- Pass 2: 2 child specializations with parent_id hierarchy (1051 -> 105, 1161 -> 116)
INSERT INTO org_specialization (id, code, name, abbreviation, english_name, department_id, parent_id, is_active)
SELECT v.id, v.code, v.name, v.abbr, v.en_name, d.id, p.id, true
FROM (VALUES
    ('235887d0-1de4-42a3-abcf-08aa23c5fe67'::uuid, '1051', 'KHOA HỌC MÁY TÍNH', 'KHMT', 'Computer Science', '105', '105'),
    ('a2000200-0000-4000-8000-000000000101'::uuid, '1161', 'Hệ thống điện công nghiệp', 'HTDCN', 'Industrial Power Systems', '116', '116')
) AS v(id, code, name, abbr, en_name, dept_code, parent_code)
JOIN org_department d ON d.code = v.dept_code
JOIN org_specialization p ON p.code = v.parent_code
ON CONFLICT DO NOTHING;

-- Link baseline DemoDataSeeder classes K49CNTT1 & K49CNTT2 to dept 105 / spec 105 if currently unlinked
UPDATE org_class c
SET department_id = COALESCE(c.department_id, (SELECT id FROM org_department WHERE code = '105')),
    specialization_id = COALESCE(c.specialization_id, (SELECT id FROM org_specialization WHERE code = '105'))
WHERE c.code IN ('K49CNTT1', 'K49CNTT2');

-- 80 intake_program rows (20 specializations x 4 cohorts K46..K49; QA_ code prefix avoids colliding with sample CSVs)
WITH core_specs AS (
    SELECT s.id AS spec_id, s.code AS spec_code, s.name AS spec_name, s.department_id,
           row_number() OVER (ORDER BY CASE WHEN s.department_id = (SELECT id FROM org_department WHERE code = '105') THEN 0 ELSE 1 END, s.code) AS s_idx
    FROM org_specialization s
    WHERE s.code IN ('105','119','410','101','102','116','121','204','411','209','752','211','212','213','214','215','412','216','409','222')
),
cohorts AS (
    SELECT intake_no, (1977 + intake_no)::smallint AS start_year
    FROM unnest(ARRAY[46, 47, 48, 49]::smallint[]) AS intake_no
),
combos AS (
    SELECT cs.*, c.intake_no, c.start_year,
           row_number() OVER (ORDER BY cs.s_idx, c.intake_no) AS seq_no
    FROM core_specs cs
    CROSS JOIN cohorts c
)
INSERT INTO intake_program (id, code, name, intake_no, start_year, program_level_code, training_mode_code, department_id, specialization_id)
SELECT
    ('a2000300-0000-4000-8000-' || lpad(seq_no::text, 12, '0'))::uuid,
    'QA_' || spec_code || 'DHCQK' || intake_no::text,
    spec_name || ' K' || intake_no::text || ' (QA)',
    intake_no,
    start_year,
    'DH',
    'CQ',
    department_id,
    spec_id
FROM combos
ON CONFLICT DO NOTHING;

-- 72 QA org_class rows (18 specializations spanning ALL 12 faculties x 4 cohorts K46..K49)
-- Ordering places CNTT (dept 105: specs 105, 119, 410) at seq 1..12 for clean KHOA 105 pool matching.
WITH class_specs AS (
    SELECT s.id AS spec_id, s.code AS spec_code, s.name AS spec_name,
           d.id AS dept_id, d.code AS dept_code, d.name AS dept_name,
           v.ord AS s_ord
    FROM (VALUES
        ( 1, '105'), ( 2, '119'), ( 3, '410'),   -- 105 CNTT (12 classes)
        ( 4, '116'), ( 5, '121'),                -- 116 KTCN (8 classes)
        ( 6, '101'), ( 7, '102'),                -- 201 Su pham (8 classes)
        ( 8, '222'),                             -- 202 KHTN (4 classes)
        ( 9, '216'), (10, '409'),                -- 115 TCNH-QTKD (8 classes)
        (11, '204'), (12, '411'),                -- 101 Toan & Thong ke (8 classes)
        (13, '209'),                             -- 109 Ngoai ngu (4 classes)
        (14, '211'),                             -- 111 GD Tieu hoc & Mam non (4 classes)
        (15, '213'),                             -- 112 GD The chat (4 classes)
        (16, '214'),                             -- 113 LLCT - Luat (4 classes)
        (17, '215'),                             -- 114 Kinh te & Ke toan (4 classes)
        (18, '223')                              -- 203 KHXH & NV (4 classes)
    ) AS v(ord, spec_code)
    JOIN org_specialization s ON s.code = v.spec_code
    JOIN org_department d ON d.id = s.department_id
),
cohorts AS (
    SELECT intake_no, (1977 + intake_no)::smallint AS cohort_year
    FROM unnest(ARRAY[46, 47, 48, 49]::smallint[]) AS intake_no
),
class_rows AS (
    SELECT cs.*, c.intake_no, c.cohort_year,
           row_number() OVER (ORDER BY cs.s_ord, c.intake_no) AS cls_idx
    FROM class_specs cs
    CROSS JOIN cohorts c
)
INSERT INTO org_class (id, code, name, faculty_name, cohort_year, department_id, specialization_id)
SELECT
    ('a2000400-0000-4000-8000-' || lpad(cls_idx::text, 12, '0'))::uuid,
    'QA_K' || intake_no::text || '_' || spec_code || '_A',
    spec_name || ' K' || intake_no::text || 'A (QA)',
    dept_name,
    cohort_year,
    dept_id,
    spec_id
FROM class_rows
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 2. Dedicated 5-Role QA Staff & Edge Accounts (25 users) + Class Assignments
-- =============================================================================
WITH ref AS (
    SELECT password_hash FROM app_user WHERE login_id = 'sv001' LIMIT 1
),
staff(id, login_id, full_name, student_code, class_id, status, email, unit_dept_code) AS (
    VALUES
        -- SYSTEM_ADMIN (1)
        ('a2000500-0000-4000-8000-000000000001'::uuid, 'qa_admin01',     'Quản Trị Viên QA 01',          NULL,         NULL::uuid,                                         'ACTIVE', 'qa.admin01@qnu.edu.vn',           NULL),
        -- EVENT_OWNER (5, linked to 5 faculties via unit_id)
        ('a2000500-0000-4000-8000-000000000011'::uuid, 'qa_owner01',     'Chủ Sự Kiện QA Khoa CNTT',     NULL,         NULL::uuid,                                         'ACTIVE', 'qa.owner01@qnu.edu.vn',           '105'),
        ('a2000500-0000-4000-8000-000000000012'::uuid, 'qa_owner02',     'Chủ Sự Kiện QA Khoa KTCN',     NULL,         NULL::uuid,                                         'ACTIVE', 'qa.owner02@qnu.edu.vn',           '116'),
        ('a2000500-0000-4000-8000-000000000013'::uuid, 'qa_owner03',     'Chủ Sự Kiện QA Khoa Sư Phạm',  NULL,         NULL::uuid,                                         'ACTIVE', 'qa.owner03@qnu.edu.vn',           '201'),
        ('a2000500-0000-4000-8000-000000000014'::uuid, 'qa_owner04',     'Chủ Sự Kiện QA Khoa KHTN',     NULL,         NULL::uuid,                                         'ACTIVE', 'qa.owner04@qnu.edu.vn',           '202'),
        ('a2000500-0000-4000-8000-000000000015'::uuid, 'qa_owner05',     'Chủ Sự Kiện QA Khoa TCNH',     NULL,         NULL::uuid,                                         'ACTIVE', 'qa.owner05@qnu.edu.vn',           '115'),
        -- CVHT (5)
        ('a2000500-0000-4000-8000-000000000021'::uuid, 'qa_cvht01',      'Cố Vấn Học Tập QA 01',         NULL,         'a2000400-0000-4000-8000-000000000001'::uuid,       'ACTIVE', 'qa.cvht01@qnu.edu.vn',            '105'),
        ('a2000500-0000-4000-8000-000000000022'::uuid, 'qa_cvht02',      'Cố Vấn Học Tập QA 02',         NULL,         'a2000400-0000-4000-8000-000000000013'::uuid,       'ACTIVE', 'qa.cvht02@qnu.edu.vn',            '116'),
        ('a2000500-0000-4000-8000-000000000023'::uuid, 'qa_cvht03',      'Cố Vấn Học Tập QA 03',         NULL,         'a2000400-0000-4000-8000-000000000021'::uuid,       'ACTIVE', 'qa.cvht03@qnu.edu.vn',            '201'),
        ('a2000500-0000-4000-8000-000000000024'::uuid, 'qa_cvht04',      'Cố Vấn Học Tập QA 04',         NULL,         'a2000400-0000-4000-8000-000000000033'::uuid,       'ACTIVE', 'qa.cvht04@qnu.edu.vn',            '115'),
        ('a2000500-0000-4000-8000-000000000025'::uuid, 'qa_cvht05',      'Cố Vấn Học Tập QA 05',         NULL,         'a2000400-0000-4000-8000-000000000049'::uuid,       'ACTIVE', 'qa.cvht05@qnu.edu.vn',            '109'),
        -- CLASS_REPRESENTATIVE dual-role (bcs01 + qa_bcs01..10)
        ('a2000500-0000-4000-8000-000000000030'::uuid, 'bcs01',          'Ban Cán Sự Lớp K49CNTT1',      '4951059101', '00000000-0000-0000-0000-000000000001'::uuid,       'ACTIVE', 'bcs014951059101@st.qnu.edu.vn',   '105'),
        ('a2000500-0000-4000-8000-000000000031'::uuid, 'qa_bcs01',       'Ban Cán Sự QA Lớp 01',         '4651059111', 'a2000400-0000-4000-8000-000000000001'::uuid,       'ACTIVE', 'qabcs014651059111@st.qnu.edu.vn', '105'),
        ('a2000500-0000-4000-8000-000000000032'::uuid, 'qa_bcs02',       'Ban Cán Sự QA Lớp 02',         '4851199112', 'a2000400-0000-4000-8000-000000000007'::uuid,       'ACTIVE', 'qabcs024851199112@st.qnu.edu.vn', '105'),
        ('a2000500-0000-4000-8000-000000000033'::uuid, 'qa_bcs03',       'Ban Cán Sự QA Lớp 03',         '4751169113', 'a2000400-0000-4000-8000-000000000014'::uuid,       'ACTIVE', 'qabcs034751169113@st.qnu.edu.vn', '116'),
        ('a2000500-0000-4000-8000-000000000034'::uuid, 'qa_bcs04',       'Ban Cán Sự QA Lớp 04',         '4851019114', 'a2000400-0000-4000-8000-000000000023'::uuid,       'ACTIVE', 'qabcs044851019114@st.qnu.edu.vn', '201'),
        ('a2000500-0000-4000-8000-000000000035'::uuid, 'qa_bcs05',       'Ban Cán Sự QA Lớp 05',         '4952229115', 'a2000400-0000-4000-8000-000000000032'::uuid,       'ACTIVE', 'qabcs054952229115@st.qnu.edu.vn', '202'),
        ('a2000500-0000-4000-8000-000000000036'::uuid, 'qa_bcs06',       'Ban Cán Sự QA Lớp 06',         '4652169116', 'a2000400-0000-4000-8000-000000000033'::uuid,       'ACTIVE', 'qabcs064652169116@st.qnu.edu.vn', '115'),
        ('a2000500-0000-4000-8000-000000000037'::uuid, 'qa_bcs07',       'Ban Cán Sự QA Lớp 07',         '4752049117', 'a2000400-0000-4000-8000-000000000042'::uuid,       'ACTIVE', 'qabcs074752049117@st.qnu.edu.vn', '101'),
        ('a2000500-0000-4000-8000-000000000038'::uuid, 'qa_bcs08',       'Ban Cán Sự QA Lớp 08',         '4852099118', 'a2000400-0000-4000-8000-000000000051'::uuid,       'ACTIVE', 'qabcs084852099118@st.qnu.edu.vn', '109'),
        ('a2000500-0000-4000-8000-000000000039'::uuid, 'qa_bcs09',       'Ban Cán Sự QA Lớp 09',         '4952139119', 'a2000400-0000-4000-8000-000000000060'::uuid,       'ACTIVE', 'qabcs094952139119@st.qnu.edu.vn', '112'),
        ('a2000500-0000-4000-8000-000000000040'::uuid, 'qa_bcs10',       'Ban Cán Sự QA Lớp 10',         '4952239120', 'a2000400-0000-4000-8000-000000000072'::uuid,       'ACTIVE', 'qabcs104952239120@st.qnu.edu.vn', '203'),
        -- Pure CLASS_REPRESENTATIVE-only account (NO STUDENT role — RBAC negative check REQ-003)
        ('a2000500-0000-4000-8000-000000000041'::uuid, 'qa_bcs_only01',  'Ban Cán Sự Thuần Vai Trò QA',  NULL,         '00000000-0000-0000-0000-000000000001'::uuid,       'ACTIVE', 'qa.bcsonly01@st.qnu.edu.vn',      '105'),
        -- Edge students: no-class student & dual-role STUDENT + EVENT_OWNER (QE-102)
        ('a2000500-0000-4000-8000-000000000051'::uuid, 'qa_sv_noclass01','Sinh Viên QA Chưa Phân Lớp',   '4951059151', NULL::uuid,                                         'ACTIVE', 'noclass4951059151@st.qnu.edu.vn', NULL),
        ('a2000500-0000-4000-8000-000000000052'::uuid, 'qa_sv_dual01',   'Sinh Viên Kiêm BTC Sự Kiện QA','4951059152', '00000000-0000-0000-0000-000000000001'::uuid,       'ACTIVE', 'dual4951059152@st.qnu.edu.vn',    '105')
)
INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, class_id, status, email, must_change_password, unit_id)
SELECT s.id, s.login_id, ref.password_hash, s.full_name, s.student_code, s.class_id, s.status, s.email, false, d.id
FROM staff s
CROSS JOIN ref
LEFT JOIN org_department d ON d.code = s.unit_dept_code
ON CONFLICT DO NOTHING;

-- Assign exact roles to dedicated QA staff & edge accounts
INSERT INTO user_role (user_id, role)
VALUES
    ('a2000500-0000-4000-8000-000000000001'::uuid, 'SYSTEM_ADMIN'),
    ('a2000500-0000-4000-8000-000000000011'::uuid, 'EVENT_OWNER'),
    ('a2000500-0000-4000-8000-000000000012'::uuid, 'EVENT_OWNER'),
    ('a2000500-0000-4000-8000-000000000013'::uuid, 'EVENT_OWNER'),
    ('a2000500-0000-4000-8000-000000000014'::uuid, 'EVENT_OWNER'),
    ('a2000500-0000-4000-8000-000000000015'::uuid, 'EVENT_OWNER'),
    ('a2000500-0000-4000-8000-000000000021'::uuid, 'CVHT'),
    ('a2000500-0000-4000-8000-000000000022'::uuid, 'CVHT'),
    ('a2000500-0000-4000-8000-000000000023'::uuid, 'CVHT'),
    ('a2000500-0000-4000-8000-000000000024'::uuid, 'CVHT'),
    ('a2000500-0000-4000-8000-000000000025'::uuid, 'CVHT'),
    -- Dual-role BCS accounts (STUDENT + CLASS_REPRESENTATIVE)
    ('a2000500-0000-4000-8000-000000000030'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000030'::uuid, 'CLASS_REPRESENTATIVE'),
    ('a2000500-0000-4000-8000-000000000031'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000031'::uuid, 'CLASS_REPRESENTATIVE'),
    ('a2000500-0000-4000-8000-000000000032'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000032'::uuid, 'CLASS_REPRESENTATIVE'),
    ('a2000500-0000-4000-8000-000000000033'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000033'::uuid, 'CLASS_REPRESENTATIVE'),
    ('a2000500-0000-4000-8000-000000000034'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000034'::uuid, 'CLASS_REPRESENTATIVE'),
    ('a2000500-0000-4000-8000-000000000035'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000035'::uuid, 'CLASS_REPRESENTATIVE'),
    ('a2000500-0000-4000-8000-000000000036'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000036'::uuid, 'CLASS_REPRESENTATIVE'),
    ('a2000500-0000-4000-8000-000000000037'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000037'::uuid, 'CLASS_REPRESENTATIVE'),
    ('a2000500-0000-4000-8000-000000000038'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000038'::uuid, 'CLASS_REPRESENTATIVE'),
    ('a2000500-0000-4000-8000-000000000039'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000039'::uuid, 'CLASS_REPRESENTATIVE'),
    ('a2000500-0000-4000-8000-000000000040'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000040'::uuid, 'CLASS_REPRESENTATIVE'),
    -- Pure CLASS_REPRESENTATIVE-only (NO STUDENT role)
    ('a2000500-0000-4000-8000-000000000041'::uuid, 'CLASS_REPRESENTATIVE'),
    -- Edge students
    ('a2000500-0000-4000-8000-000000000051'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000052'::uuid, 'STUDENT'),
    ('a2000500-0000-4000-8000-000000000052'::uuid, 'EVENT_OWNER')
ON CONFLICT DO NOTHING;

-- Student profiles for BCS & edge student accounts
INSERT INTO student_profile (user_id, personal_email, birth_date, gender, id_card, study_status_code, intake_no, specialization_code, department_code)
SELECT u.id,
       lower(u.login_id) || '@example.test',
       DATE '2007-05-15',
       'Nam',
       '09910000' || right(u.student_code, 4),
       1,
       COALESCE(substring(u.student_code, 1, 2)::smallint, 49),
       COALESCE(substring(u.student_code, 4, 3), '105'),
       COALESCE(d.code, '105')
FROM app_user u
LEFT JOIN org_class c ON c.id = u.class_id
LEFT JOIN org_department d ON d.id = c.department_id
WHERE u.id::text LIKE 'a2000500-%'
  AND u.student_code IS NOT NULL
ON CONFLICT DO NOTHING;

-- Active bcs_class_assignment: bcs01 -> K49CNTT1 & K49CNTT2, qa_bcs_only01 -> K49CNTT1, qa_bcs01..10 -> 72 QA classes
WITH adm AS (
    SELECT id AS admin_id FROM app_user WHERE login_id = 'admin01' LIMIT 1
)
INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by, assigned_at, revoked_at)
SELECT v.id, v.user_id, v.class_id, adm.admin_id, now() - interval '30 days', NULL
FROM adm, (VALUES
    ('a2000800-0000-4000-8000-000000000001'::uuid, 'a2000500-0000-4000-8000-000000000030'::uuid, '00000000-0000-0000-0000-000000000001'::uuid),
    ('a2000800-0000-4000-8000-000000000002'::uuid, 'a2000500-0000-4000-8000-000000000030'::uuid, '00000000-0000-0000-0000-000000000002'::uuid)
) AS v(id, user_id, class_id)
WHERE v.class_id IN (SELECT id FROM org_class)
ON CONFLICT DO NOTHING;

-- Assign qa_bcs_only01 (pure CLASS_REPRESENTATIVE) to K49CNTT1 and partition all 72 QA classes across qa_bcs01..10
WITH adm AS (
    SELECT id AS admin_id FROM app_user WHERE login_id = 'admin01' LIMIT 1
)
INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by, assigned_at, revoked_at)
SELECT v.id, v.user_id, v.class_id, adm.admin_id, now() - interval '30 days', NULL
FROM adm, (VALUES
    ('a2000800-0000-4000-8000-000000000003'::uuid, 'a2000500-0000-4000-8000-000000000041'::uuid, '00000000-0000-0000-0000-000000000001'::uuid)
) AS v(id, user_id, class_id)
ON CONFLICT DO NOTHING;

WITH adm AS (
    SELECT id AS admin_id FROM app_user WHERE login_id = 'admin01' LIMIT 1
),
qa_cls AS (
    SELECT id AS class_id, row_number() OVER (ORDER BY id) AS rn
    FROM org_class
    WHERE id::text LIKE 'a2000400-%'
)
INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by, assigned_at, revoked_at)
SELECT
    ('a2000800-0000-4000-8000-' || lpad((100 + qa_cls.rn)::text, 12, '0'))::uuid,
    ('a2000500-0000-4000-8000-' || lpad((31 + ((qa_cls.rn - 1) % 10))::text, 12, '0'))::uuid,
    qa_cls.class_id,
    adm.admin_id,
    now() - interval '30 days',
    NULL
FROM qa_cls
CROSS JOIN adm
ON CONFLICT DO NOTHING;

-- Active advisor_class_assignment: DemoDataSeeder cvht01 -> K49CNTT1, K49CNTT2, QA_K49_105_A;
-- qa_cvht01..05 -> partition all 72 QA classes
WITH adm AS (
    SELECT id AS admin_id FROM app_user WHERE login_id = 'admin01' LIMIT 1
),
demo_cvht AS (
    SELECT id AS cvht_id FROM app_user WHERE login_id = 'cvht01' LIMIT 1
)
INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by, assigned_at, revoked_at)
SELECT v.id, demo_cvht.cvht_id, v.class_id, adm.admin_id, now() - interval '30 days', NULL
FROM adm, demo_cvht, (VALUES
    ('a2000700-0000-4000-8000-000000000001'::uuid, '00000000-0000-0000-0000-000000000001'::uuid),
    ('a2000700-0000-4000-8000-000000000002'::uuid, '00000000-0000-0000-0000-000000000002'::uuid),
    ('a2000700-0000-4000-8000-000000000003'::uuid, 'a2000400-0000-4000-8000-000000000004'::uuid)
) AS v(id, class_id)
ON CONFLICT DO NOTHING;

WITH adm AS (
    SELECT id AS admin_id FROM app_user WHERE login_id = 'admin01' LIMIT 1
),
qa_cls AS (
    SELECT id AS class_id, row_number() OVER (ORDER BY id) AS rn
    FROM org_class
    WHERE id::text LIKE 'a2000400-%'
)
INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by, assigned_at, revoked_at)
SELECT
    ('a2000700-0000-4000-8000-' || lpad((100 + qa_cls.rn)::text, 12, '0'))::uuid,
    ('a2000500-0000-4000-8000-' || lpad((21 + ((qa_cls.rn - 1) % 5))::text, 12, '0'))::uuid,
    qa_cls.class_id,
    adm.admin_id,
    now() - interval '30 days',
    NULL
FROM qa_cls
CROSS JOIN adm
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 3. 3,100 Synthetic Students (ZERO Real PII):
--    - qa_sv_0001..qa_sv_3000 (3,000 ACTIVE, unrestricted; 0001..0300 in K49CNTT1,
--      0301..0400 in K49CNTT2, 0401..3000 evenly across 72 QA classes K46..K49)
--    - qa_sv_locked_001..050  (50 LOCKED students across K46..K49 & faculties)
--    - qa_sv_penal_001..050   (50 ACTIVE students with active student_restrictions)
-- =============================================================================
WITH ref AS (
    SELECT password_hash FROM app_user WHERE login_id = 'sv001' LIMIT 1
),
name_pools AS (
    SELECT
        ARRAY['Nguyễn','Trần','Lê','Phạm','Hoàng','Huỳnh','Phan','Vũ','Đặng','Bùi'] AS surnames,
        ARRAY['Quang Minh','Thanh Tùng','Tấn Lộc','Gia Khánh','Đức Anh','Thảo Vy','Hoài Nam','Phương Linh','Tuấn Kiệt','Khánh Huyền','Bảo Trâm','Nhật Hoàng'] AS middles,
        ARRAY['An','Bình','Châu','Dũng','Đạt','Giang','Hà','Hải','Hạnh','Hiếu','Hòa','Huy','Khánh','Khoa','Lan','Linh','Long','Mai','Minh','Nam','Nga','Ngọc','Nhung','Phúc','Quân'] AS givens,
        ARRAY['an','binh','chau','dung','dat','giang','ha','hai','hanh','hieu','hoa','huy','khanh','khoa','lan','linh','long','mai','minh','nam','nga','ngoc','nhung','phuc','quan'] AS slugs
),
qa_classes AS (
    SELECT c.id AS class_id,
           (c.cohort_year - 1977)::smallint AS intake_no,
           COALESCE(s.code, '105') AS spec_code,
           COALESCE(d.code, '105') AS dept_code,
           row_number() OVER (ORDER BY c.id) AS cls_idx
    FROM org_class c
    LEFT JOIN org_specialization s ON s.id = c.specialization_id
    LEFT JOIN org_department d ON d.id = c.department_id
    WHERE c.id::text LIKE 'a2000400-%'
),
raw_students AS (
    -- 3,000 ACTIVE unrestricted students
    SELECT
        n AS seq_no,
        ('a2000600-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid AS user_id,
        'qa_sv_' || lpad(n::text, 4, '0') AS login_id,
        'ACTIVE'::varchar(20) AS status,
        1::smallint AS study_status_code,
        (6000 + n)::int AS mssv_suffix,
        CASE
            WHEN n <= 300 THEN '00000000-0000-0000-0000-000000000001'::uuid
            WHEN n <= 400 THEN '00000000-0000-0000-0000-000000000002'::uuid
            ELSE qc.class_id
        END AS class_id,
        CASE WHEN n <= 400 THEN 49::smallint ELSE qc.intake_no END AS intake_no,
        CASE WHEN n <= 400 THEN '105'::varchar(10) ELSE qc.spec_code END AS spec_code,
        CASE WHEN n <= 400 THEN '105'::varchar(30) ELSE qc.dept_code END AS dept_code,
        'qa.sv.' || lpad(n::text, 4, '0') || '@example.test' AS personal_email,
        '0992' || lpad(n::text, 8, '0') AS id_card
    FROM generate_series(1, 3000) AS n
    LEFT JOIN qa_classes qc ON n > 400 AND qc.cls_idx = (((n - 401) % 72) + 1)

    UNION ALL

    -- 50 LOCKED synthetic students
    SELECT
        3000 + k AS seq_no,
        ('a2000601-0000-4000-8000-' || lpad(k::text, 12, '0'))::uuid AS user_id,
        'qa_sv_locked_' || lpad(k::text, 3, '0') AS login_id,
        'LOCKED'::varchar(20) AS status,
        4::smallint AS study_status_code,
        (9200 + k)::int AS mssv_suffix,
        qc.class_id,
        qc.intake_no,
        qc.spec_code,
        qc.dept_code,
        'qa.locked.' || lpad(k::text, 3, '0') || '@example.test' AS personal_email,
        '0993' || lpad(k::text, 8, '0') AS id_card
    FROM generate_series(1, 50) AS k
    JOIN qa_classes qc ON qc.cls_idx = (((k - 1) % 72) + 1)

    UNION ALL

    -- 50 Restricted/Penalized synthetic students (first 10 in K49CNTT1, rest across QA classes)
    SELECT
        3050 + p AS seq_no,
        ('a2000602-0000-4000-8000-' || lpad(p::text, 12, '0'))::uuid AS user_id,
        'qa_sv_penal_' || lpad(p::text, 3, '0') AS login_id,
        'ACTIVE'::varchar(20) AS status,
        1::smallint AS study_status_code,
        (9300 + p)::int AS mssv_suffix,
        CASE WHEN p <= 10 THEN '00000000-0000-0000-0000-000000000001'::uuid ELSE qc.class_id END AS class_id,
        CASE WHEN p <= 10 THEN 49::smallint ELSE qc.intake_no END AS intake_no,
        CASE WHEN p <= 10 THEN '105'::varchar(10) ELSE qc.spec_code END AS spec_code,
        CASE WHEN p <= 10 THEN '105'::varchar(30) ELSE qc.dept_code END AS dept_code,
        'qa.penal.' || lpad(p::text, 3, '0') || '@example.test' AS personal_email,
        '0994' || lpad(p::text, 8, '0') AS id_card
    FROM generate_series(1, 50) AS p
    LEFT JOIN qa_classes qc ON p > 10 AND qc.cls_idx = (((p - 11) % 72) + 1)
),
enriched AS (
    SELECT
        rs.*,
        np.surnames[((rs.seq_no - 1) % 10) + 1]
            || ' ' || np.middles[(((rs.seq_no - 1) / 10) % 12) + 1]
            || ' ' || np.givens[(((rs.seq_no - 1) / 120) % 25) + 1] AS full_name,
        np.slugs[(((rs.seq_no - 1) / 120) % 25) + 1] AS given_slug,
        rs.intake_no::text || '5' || lpad(left(rs.spec_code, 3), 3, '0') || lpad(rs.mssv_suffix::text, 4, '0') AS student_code
    FROM raw_students rs
    CROSS JOIN name_pools np
),
ins_users AS (
    INSERT INTO app_user (id, login_id, password_hash, full_name, student_code, class_id, status, email, must_change_password)
    SELECT
        e.user_id,
        e.login_id,
        ref.password_hash,
        e.full_name,
        e.student_code,
        e.class_id,
        e.status,
        e.given_slug || e.student_code || '@st.qnu.edu.vn',
        false
    FROM enriched e
    CROSS JOIN ref
    ON CONFLICT DO NOTHING
    RETURNING id
),
ins_roles AS (
    INSERT INTO user_role (user_id, role)
    SELECT e.user_id, 'STUDENT'
    FROM enriched e
    ON CONFLICT DO NOTHING
    RETURNING user_id
)
INSERT INTO student_profile (user_id, personal_email, birth_date, gender, id_card, study_status_code, intake_no, specialization_code, department_code)
SELECT
    e.user_id,
    e.personal_email,
    make_date((1977 + e.intake_no - 18)::int, ((e.seq_no - 1) % 12) + 1, ((e.seq_no - 1) % 28) + 1),
    CASE WHEN e.seq_no % 2 = 0 THEN 'Nữ' ELSE 'Nam' END,
    e.id_card,
    e.study_status_code,
    e.intake_no,
    e.spec_code,
    e.dept_code
FROM enriched e
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 4. 45 Operational Events (All Statuses, Attendance Methods, Windows & Scenarios)
--    UUID: a2001000-0000-4000-8000-000000000001..0045
-- =============================================================================
WITH act_types AS (
    SELECT ARRAY[
        'Hội thảo khoa học',
        'Hội thảo học thuật',
        'Workshop',
        'Tình nguyện xã hội',
        'Phong trào Đoàn - Hội',
        'Văn hóa - Văn nghệ',
        'Thể dục - Thể thao',
        'Nghiên cứu khoa học'
    ] AS names
),
event_defs AS (
    -- 0001..0010: Past completed PUBLISHED events (multi-semester: 2025-2026 HK1/HK2 + 2026-2027 HK1; noshow_processed=true)
    SELECT
        n AS ev_no,
        ('a2001000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid AS id,
        ('a2000500-0000-4000-8000-' || lpad((11 + ((n - 1) % 5))::text, 12, '0'))::uuid AS owner_id,
        '[QA-PAST-' || lpad(n::text, 2, '0') || '] Hoạt động Học thuật & Rèn luyện Đợt ' || n::text AS title,
        'Sự kiện QA đã kết thúc phục vụ kiểm thử lịch sử đa học kỳ, điểm rèn luyện và thống kê.' AS description,
        'Hội trường ' || chr(64 + ((n - 1) % 4) + 1) || ' - Đại học Quy Nhơn' AS location,
        CASE
            WHEN n <= 5 THEN TIMESTAMPTZ '2025-10-10 08:00:00+07' + ((n - 1) * interval '12 days')
            WHEN n <= 8 THEN TIMESTAMPTZ '2026-03-15 08:00:00+07' + ((n - 6) * interval '15 days')
            ELSE now() - ((28 - (n - 8) * 5) * interval '1 day')
        END AS start_at,
        interval '3 hours' AS duration,
        CASE WHEN n <= 5 THEN 'DYNAMIC_QR' WHEN n <= 8 THEN 'GPS' ELSE 'EVIDENCE' END AS attendance_method,
        1000 AS quota_total,
        5 + ((n - 1) % 3) * 5 AS activity_points,
        'PUBLISHED' AS status,
        1 AS version,
        1 AS previewed_version,
        false AS registration_closed_early,
        'AUTO' AS attendance_manual_state,
        CASE WHEN n BETWEEN 6 AND 8 THEN 13.7588 ELSE NULL END AS gps_lat,
        CASE WHEN n BETWEEN 6 AND 8 THEN 109.2185 ELSE NULL END AS gps_lng,
        CASE WHEN n BETWEEN 6 AND 8 THEN 100 ELSE NULL END AS allowed_radius_meters,
        (n >= 9) AS has_evidence_deadline,
        NULL::varchar(500) AS cancel_reason,
        NULL::timestamptz AS cancelled_at,
        true AS noshow_processed
    FROM generate_series(1, 10) AS n

    UNION ALL

    -- 0011..0018: Recently ended PUBLISHED (within 5-day Appeal Window; 0016..0018 EVIDENCE open +18h; 0017..0018 noshow_processed=true)
    SELECT
        n AS ev_no,
        ('a2001000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid AS id,
        ('a2000500-0000-4000-8000-' || lpad((11 + ((n - 1) % 5))::text, 12, '0'))::uuid AS owner_id,
        '[QA-RECENT-' || lpad(n::text, 2, '0') || '] Chuyên đề Kiểm thử Minh chứng & Khiếu nại #' || (n - 10)::text AS title,
        'Sự kiện QA vừa kết thúc trong hạn khiếu nại 5 ngày và hàng chờ duyệt minh chứng BCS/CVHT.' AS description,
        'Nhà học A' || ((n - 10)::text) || ' - Đại học Quy Nhơn' AS location,
        now() - interval '18 hours' - ((n - 11) * interval '1 hour') AS start_at,
        interval '3 hours' AS duration,
        CASE WHEN n <= 13 THEN 'DYNAMIC_QR' WHEN n <= 15 THEN 'GPS' ELSE 'EVIDENCE' END AS attendance_method,
        300 AS quota_total,
        5 AS activity_points,
        'PUBLISHED' AS status,
        1 AS version,
        1 AS previewed_version,
        false AS registration_closed_early,
        'AUTO' AS attendance_manual_state,
        CASE WHEN n BETWEEN 14 AND 15 THEN 13.7588 ELSE NULL END AS gps_lat,
        CASE WHEN n BETWEEN 14 AND 15 THEN 109.2185 ELSE NULL END AS gps_lng,
        CASE WHEN n BETWEEN 14 AND 15 THEN 80 ELSE NULL END AS allowed_radius_meters,
        (n >= 16) AS has_evidence_deadline,
        NULL::varchar(500),
        NULL::timestamptz,
        (n >= 17) AS noshow_processed
    FROM generate_series(11, 18) AS n

    UNION ALL

    -- 0019..0026: Active RIGHT NOW PUBLISHED (open attendance window; 0025 manual CLOSED; 0026 reg closed early)
    SELECT
        n AS ev_no,
        ('a2001000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid AS id,
        ('a2000500-0000-4000-8000-' || lpad((11 + ((n - 1) % 5))::text, 12, '0'))::uuid AS owner_id,
        '[QA-LIVE-' || lpad(n::text, 2, '0') || '] Sự kiện Đang Diễn Ra ('
            || CASE WHEN n <= 21 THEN 'QR' WHEN n <= 24 THEN 'GPS' WHEN n = 25 THEN 'EVIDENCE-CLOSED-ATT' ELSE 'QR-CLOSED-REG' END
            || ')' AS title,
        'Sự kiện QA đang mở điểm danh trực tiếp phục vụ kiểm thử QR động, GPS, Minh chứng và Điều khiển trạng thái.' AS description,
        'Sân vận động & Hội trường QNU - Khu ' || (n - 18)::text AS location,
        now() - interval '15 minutes' AS start_at,
        interval '4 hours' AS duration,
        CASE WHEN n <= 21 OR n = 26 THEN 'DYNAMIC_QR' WHEN n <= 24 THEN 'GPS' ELSE 'EVIDENCE' END AS attendance_method,
        300 AS quota_total,
        10 AS activity_points,
        'PUBLISHED' AS status,
        1 AS version,
        1 AS previewed_version,
        (n = 26) AS registration_closed_early,
        CASE WHEN n = 25 THEN 'CLOSED' ELSE 'AUTO' END AS attendance_manual_state,
        CASE WHEN n BETWEEN 22 AND 24 THEN 13.7588 ELSE NULL END AS gps_lat,
        CASE WHEN n BETWEEN 22 AND 24 THEN 109.2185 ELSE NULL END AS gps_lng,
        CASE WHEN n = 22 THEN 50 WHEN n = 23 THEN 100 WHEN n = 24 THEN 150 ELSE NULL END AS allowed_radius_meters,
        (n = 25) AS has_evidence_deadline,
        NULL::varchar(500),
        NULL::timestamptz,
        false AS noshow_processed
    FROM generate_series(19, 26) AS n

    UNION ALL

    -- 0027..0034: Upcoming PUBLISHED (> 12h cancel window open; 0027..0028 full pools + FIFO waitlist; 0029..0034 open pools)
    SELECT
        n AS ev_no,
        ('a2001000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid AS id,
        ('a2000500-0000-4000-8000-' || lpad((11 + ((n - 1) % 5))::text, 12, '0'))::uuid AS owner_id,
        '[QA-UPCOMING-' || lpad(n::text, 2, '0') || '] Sự kiện Sắp Tới '
            || CASE WHEN n <= 28 THEN '(Full Pool & Waiting List)' WHEN n = 29 THEN '(Reserved Pool Active)' WHEN n = 30 THEN '(Reserved Pool Expired)' ELSE '(Đăng ký Mở)' END AS title,
        'Sự kiện QA sắp diễn ra (> 48h) phục vụ kiểm thử Quota Pool nhiều tầng, Waiting List FIFO và Hủy đăng ký trước 12h.' AS description,
        'Giảng đường B' || (n - 26)::text || ' - Đại học Quy Nhơn' AS location,
        now() + ((n - 24) * interval '1 day') AS start_at,
        interval '3 hours' AS duration,
        CASE WHEN n <= 30 THEN 'DYNAMIC_QR' WHEN n <= 32 THEN 'GPS' ELSE 'EVIDENCE' END AS attendance_method,
        CASE WHEN n <= 28 THEN 120 ELSE 250 END AS quota_total,
        5 AS activity_points,
        'PUBLISHED' AS status,
        1 AS version,
        1 AS previewed_version,
        false AS registration_closed_early,
        'AUTO' AS attendance_manual_state,
        CASE WHEN n BETWEEN 31 AND 32 THEN 13.7588 ELSE NULL END AS gps_lat,
        CASE WHEN n BETWEEN 31 AND 32 THEN 109.2185 ELSE NULL END AS gps_lng,
        CASE WHEN n BETWEEN 31 AND 32 THEN 50 ELSE NULL END AS allowed_radius_meters,
        (n >= 33) AS has_evidence_deadline,
        NULL::varchar(500),
        NULL::timestamptz,
        false AS noshow_processed
    FROM generate_series(27, 34) AS n

    UNION ALL

    -- 0035..0036: Imminent PUBLISHED (< 12h before start: tests 409 CANCELLATION_CUTOFF_PASSED vs WAITING_LIST exempt cancel)
    SELECT
        n AS ev_no,
        ('a2001000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid AS id,
        'a2000500-0000-4000-8000-000000000011'::uuid AS owner_id,
        '[QA-CUTOFF-' || lpad(n::text, 2, '0') || '] Sự kiện Dưới 12 Giờ (Kiểm thử Chặn Hủy Suất)' AS title,
        'Sự kiện QA bắt đầu sau 6 giờ để kiểm thử chặn hủy REGISTERED (< 12h) và miễn hạn 12h cho WAITING_LIST.' AS description,
        'Hội trường Trung tâm QNU' AS location,
        now() + interval '6 hours' AS start_at,
        interval '2 hours' AS duration,
        CASE WHEN n = 35 THEN 'DYNAMIC_QR' ELSE 'GPS' END AS attendance_method,
        60 AS quota_total,
        5 AS activity_points,
        'PUBLISHED' AS status,
        1 AS version,
        1 AS previewed_version,
        false AS registration_closed_early,
        'AUTO' AS attendance_manual_state,
        CASE WHEN n = 36 THEN 13.7588 ELSE NULL END AS gps_lat,
        CASE WHEN n = 36 THEN 109.2185 ELSE NULL END AS gps_lng,
        CASE WHEN n = 36 THEN 50 ELSE NULL END AS allowed_radius_meters,
        false AS has_evidence_deadline,
        NULL::varchar(500),
        NULL::timestamptz,
        false AS noshow_processed
    FROM generate_series(35, 36) AS n

    UNION ALL

    -- 0037..0040: DRAFT events (unpreviewed, previewed, GPS unconfigured, DRAFT with pools)
    SELECT
        n AS ev_no,
        ('a2001000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid AS id,
        'a2000500-0000-4000-8000-000000000011'::uuid AS owner_id,
        '[QA-DRAFT-' || lpad(n::text, 2, '0') || '] Bản nháp Sự kiện QA #' || (n - 36)::text AS title,
        'Sự kiện bản nháp phục vụ kiểm thử sửa, xem trước, công bố và xóa bản nháp.' AS description,
        'Phòng hội thảo Tầng 4 - QNU' AS location,
        now() + ((n - 30) * interval '1 day') AS start_at,
        interval '2 hours' AS duration,
        CASE WHEN n = 39 THEN 'GPS' WHEN n = 40 THEN 'EVIDENCE' ELSE 'DYNAMIC_QR' END AS attendance_method,
        200 AS quota_total,
        5 AS activity_points,
        'DRAFT' AS status,
        0 AS version,
        CASE WHEN n = 37 THEN NULL ELSE 0 END AS previewed_version,
        false AS registration_closed_early,
        'AUTO' AS attendance_manual_state,
        NULL::double precision AS gps_lat,
        NULL::double precision AS gps_lng,
        NULL::int AS allowed_radius_meters,
        (n = 40) AS has_evidence_deadline,
        NULL::varchar(500),
        NULL::timestamptz,
        false AS noshow_processed
    FROM generate_series(37, 40) AS n

    UNION ALL

    -- 0041..0043: CANCELLED events (with cancel_reason 10..500 chars)
    SELECT
        n AS ev_no,
        ('a2001000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid AS id,
        ('a2000500-0000-4000-8000-' || lpad((11 + (n - 41))::text, 12, '0'))::uuid AS owner_id,
        '[QA-CANCELLED-' || lpad(n::text, 2, '0') || '] Sự kiện Đã Hủy QA #' || (n - 40)::text AS title,
        'Sự kiện QA đã hủy sau khi công bố để kiểm thử ẩn danh sách SV và thông báo hủy.' AS description,
        'Hội trường B - QNU' AS location,
        now() + ((n - 38) * interval '1 day') AS start_at,
        interval '2 hours' AS duration,
        CASE WHEN n = 43 THEN 'GPS' ELSE 'DYNAMIC_QR' END AS attendance_method,
        150 AS quota_total,
        5 AS activity_points,
        'CANCELLED' AS status,
        2 AS version,
        1 AS previewed_version,
        false AS registration_closed_early,
        'AUTO' AS attendance_manual_state,
        CASE WHEN n = 43 THEN 13.7588 ELSE NULL END AS gps_lat,
        CASE WHEN n = 43 THEN 109.2185 ELSE NULL END AS gps_lng,
        CASE WHEN n = 43 THEN 50 ELSE NULL END AS allowed_radius_meters,
        false AS has_evidence_deadline,
        'Thay đổi lịch công tác của diễn giả và bảo trì hội trường định kỳ toàn trường.'::varchar(500) AS cancel_reason,
        now() - interval '2 days' AS cancelled_at,
        false AS noshow_processed
    FROM generate_series(41, 43) AS n

    UNION ALL

    -- 0044: Dedicated P1 Scale Event (3,000 pre-registered students across all 74 classes, open Dynamic QR window)
    SELECT
        44 AS ev_no,
        'a2001000-0000-4000-8000-000000000044'::uuid AS id,
        'a2000500-0000-4000-8000-000000000011'::uuid AS owner_id,
        '[QA-P1-SCALE] Đại hội Sinh viên Toàn trường QNU — Kịch bản Tải Tập trung P1 (3.000 SV)' AS title,
        'Sự kiện quy mô 3.000 sinh viên đa khoa phục vụ kiểm thử P1 điểm danh tập trung và hiệu năng truy vấn.' AS description,
        'Sân vận động Trung tâm - Trường Đại học Quy Nhơn' AS location,
        now() - interval '10 minutes' AS start_at,
        interval '6 hours' AS duration,
        'DYNAMIC_QR' AS attendance_method,
        3600 AS quota_total,
        10 AS activity_points,
        'PUBLISHED' AS status,
        1 AS version,
        1 AS previewed_version,
        false AS registration_closed_early,
        'AUTO' AS attendance_manual_state,
        NULL::double precision,
        NULL::double precision,
        NULL::int,
        false AS has_evidence_deadline,
        NULL::varchar(500),
        NULL::timestamptz,
        false AS noshow_processed

    UNION ALL

    -- 0045: Dedicated P2 Evidence Event (200 pre-registered students, open EVIDENCE window)
    SELECT
        45 AS ev_no,
        'a2001000-0000-4000-8000-000000000045'::uuid AS id,
        'a2000500-0000-4000-8000-000000000011'::uuid AS owner_id,
        '[QA-P2-EVIDENCE] Hoạt động Ngoại khóa — Kịch bản Tải Upload Minh chứng P2' AS title,
        'Sự kiện phương thức EVIDENCE mở sẵn cho 200 sinh viên đã đăng ký để thử tải upload ảnh minh chứng.' AS description,
        'Khuôn viên Trường Đại học Quy Nhơn' AS location,
        now() - interval '10 minutes' AS start_at,
        interval '6 hours' AS duration,
        'EVIDENCE' AS attendance_method,
        500 AS quota_total,
        5 AS activity_points,
        'PUBLISHED' AS status,
        1 AS version,
        1 AS previewed_version,
        false AS registration_closed_early,
        'AUTO' AS attendance_manual_state,
        NULL::double precision,
        NULL::double precision,
        NULL::int,
        true AS has_evidence_deadline,
        NULL::varchar(500),
        NULL::timestamptz,
        false AS noshow_processed
)
INSERT INTO events (
    id, owner_id, title, description, location,
    start_at, end_at, registration_deadline, attendance_open_at, attendance_close_at,
    attendance_method, qr_rotation_seconds, qr_grace_seconds,
    quota_total, registered_count, activity_type, activity_points,
    status, version, previewed_version, published_at, published_by,
    banner_url, organizer_unit, participation_conditions, participation_fee,
    next_wait_order, registration_closed_early, attendance_manual_state, allow_offline_sync,
    gps_lat, gps_lng, allowed_radius_meters, evidence_deadline,
    cancel_reason, cancelled_at, cancelled_by, noshow_processed, noshow_processed_at,
    created_at, updated_at
)
SELECT
    ed.id,
    ed.owner_id,
    ed.title,
    ed.description,
    ed.location,
    ed.start_at,
    ed.start_at + ed.duration AS end_at,
    CASE
        WHEN ed.ev_no BETWEEN 19 AND 26 OR ed.ev_no IN (44, 45) THEN ed.start_at + interval '2 hours'
        WHEN ed.ev_no BETWEEN 35 AND 36 THEN ed.start_at - interval '1 hour'
        ELSE ed.start_at - interval '30 minutes'
    END AS registration_deadline,
    ed.start_at AS attendance_open_at,
    ed.start_at + ed.duration AS attendance_close_at,
    ed.attendance_method,
    10,
    3,
    ed.quota_total,
    0,
    at.names[((ed.ev_no - 1) % 8) + 1],
    ed.activity_points,
    ed.status,
    ed.version,
    ed.previewed_version,
    CASE WHEN ed.status IN ('PUBLISHED', 'CANCELLED') THEN ed.start_at - interval '7 days' ELSE NULL END,
    CASE WHEN ed.status IN ('PUBLISHED', 'CANCELLED') THEN ed.owner_id ELSE NULL END,
    'https://events.qnu.edu.vn/banners/qa-event-' || lpad(ed.ev_no::text, 2, '0') || '.jpg',
    'Đoàn Thanh niên & Khoa Đào tạo QNU',
    'Sinh viên thuộc danh sách lớp đối tượng, mang thẻ sinh viên khi điểm danh.',
    'Miễn phí',
    0,
    ed.registration_closed_early,
    ed.attendance_manual_state,
    true,
    ed.gps_lat,
    ed.gps_lng,
    ed.allowed_radius_meters,
    CASE
        WHEN ed.has_evidence_deadline AND ed.ev_no BETWEEN 16 AND 18 THEN now() + interval '18 hours'
        WHEN ed.has_evidence_deadline THEN (ed.start_at + ed.duration) + interval '24 hours'
        ELSE NULL
    END AS evidence_deadline,
    ed.cancel_reason,
    ed.cancelled_at,
    CASE WHEN ed.status = 'CANCELLED' THEN ed.owner_id ELSE NULL END,
    ed.noshow_processed,
    CASE
        WHEN ed.noshow_processed AND ed.ev_no BETWEEN 17 AND 18 THEN now() - interval '4 hours'
        WHEN ed.noshow_processed THEN (ed.start_at + ed.duration) + interval '1 day'
        ELSE NULL
    END,
    ed.start_at - interval '10 days',
    ed.start_at - interval '7 days'
FROM event_defs ed
CROSS JOIN act_types at
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 5. event_audience (~2,600 rows across 45 events)
--    Events 0001..0010, 0011..0018, 0027..0036, 0044: ALL 74 classes
--    Events 0019..0026, 0037..0043, 0045: K49CNTT1, K49CNTT2 + 24 QA classes
-- =============================================================================
INSERT INTO event_audience (event_id, class_id)
SELECT e.id, c.id
FROM events e
JOIN org_class c ON (
    substring(e.id::text, 33, 4)::int IN (1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,27,28,29,30,31,32,33,34,35,36,44)
    OR c.id IN ('00000000-0000-0000-0000-000000000001'::uuid, '00000000-0000-0000-0000-000000000002'::uuid)
    OR (c.id::text LIKE 'a2000400-%' AND right(c.id::text, 4)::int <= 24)
)
WHERE e.id::text LIKE 'a2001000-%'
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 6. event_pools (88 rows across 20 pooled events: 0001..0004, 0011..0014,
--    0027..0036, 0040, 0044)
--    Invariants: SUM(capacity) <= events.quota_total; NOT(is_mandatory AND allow_overflow)
-- =============================================================================
WITH pool_specs AS (
    -- Group A: 0001..0004 (quota=1000, 5 pools sum=1000)
    SELECT ev_no, p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory, NULL::timestamptz AS reserved_until
    FROM generate_series(1, 4) AS ev_no,
    (VALUES
        (1, 'LOP',  'K49CNTT1', 200, false, true),
        (2, 'LOP',  'K49CNTT2', 100, false, false),
        (3, 'KHOA', '105',      150, true,  false),
        (4, 'KHOI', 'K49',      200, true,  false),
        (5, 'ALL',  'ALL',      350, true,  false)
    ) AS p(p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory)

    UNION ALL

    -- Group B: 0011..0014 (quota=300, 4 pools sum=300)
    SELECT ev_no, p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory, NULL::timestamptz
    FROM generate_series(11, 14) AS ev_no,
    (VALUES
        (1, 'LOP',  'K49CNTT1',  80, false, true),
        (2, 'LOP',  'K49CNTT2',  40, false, false),
        (3, 'KHOA', '105',       50, true,  false),
        (4, 'ALL',  'ALL',      130, true,  false)
    ) AS p(p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory)

    UNION ALL

    -- Group C: 0027..0028 (quota=120, FULL pools + FIFO WAITING_LIST, sum=120)
    SELECT ev_no, p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory, NULL::timestamptz
    FROM generate_series(27, 28) AS ev_no,
    (VALUES
        (1, 'LOP',  'K49CNTT1',  30, false, true),
        (2, 'LOP',  'K49CNTT2',  30, false, false),
        (3, 'KHOA', '105',       20, true,  false),
        (4, 'ALL',  'ALL',       40, true,  false)
    ) AS p(p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory)

    UNION ALL

    -- Group D: 0029..0034 (quota=250, OPEN pools; 0029 active reserved_until, 0030 expired reserved_until, sum=250)
    SELECT ev_no, p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory,
           CASE
               WHEN ev_no = 29 AND p_ord = 3 THEN now() + interval '2 days'
               WHEN ev_no = 30 AND p_ord = 3 THEN now() - interval '1 day'
               ELSE NULL
           END
    FROM generate_series(29, 34) AS ev_no,
    (VALUES
        (1, 'LOP',  'K49CNTT1',  60, false, true),
        (2, 'LOP',  'K49CNTT2',  40, false, false),
        (3, 'KHOA', '105',       50, true,  false),
        (4, 'ALL',  'ALL',      100, true,  false)
    ) AS p(p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory)

    UNION ALL

    -- Group E: 0035..0036 (quota=60, < 12h cutoff + WAITING_LIST, sum=60)
    SELECT ev_no, p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory, NULL::timestamptz
    FROM generate_series(35, 36) AS ev_no,
    (VALUES
        (1, 'LOP',  'K49CNTT1',  30, false, true),
        (2, 'ALL',  'ALL',       30, true,  false)
    ) AS p(p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory)

    UNION ALL

    -- Group F: 0040 DRAFT with pools (quota=200, sum=200)
    SELECT 40, p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory, NULL::timestamptz
    FROM (VALUES
        (1, 'LOP',  'K49CNTT1',  50, false, true),
        (2, 'LOP',  'K49CNTT2',  30, false, false),
        (3, 'KHOA', '105',       40, true,  false),
        (4, 'ALL',  'ALL',       80, true,  false)
    ) AS p(p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory)

    UNION ALL

    -- Group G: 0044 P1 Scale Event (quota=3600, 5 pools sum=3600)
    SELECT 44, p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory, NULL::timestamptz
    FROM (VALUES
        (1, 'LOP',  'K49CNTT1',  350, false, true),
        (2, 'LOP',  'K49CNTT2',  150, false, false),
        (3, 'KHOA', '105',       550, true,  false),
        (4, 'KHOI', 'K49',       750, true,  false),
        (5, 'ALL',  'ALL',      1800, true,  false)
    ) AS p(p_ord, scope_type, scope_ref, capacity, allow_overflow, is_mandatory)
)
INSERT INTO event_pools (id, event_id, scope_type, scope_ref, capacity, used, priority, allow_overflow, is_mandatory, reserved_until)
SELECT
    ('a2001100-0000-4000-8000-' || lpad(ev_no::text, 4, '0') || lpad(p_ord::text, 8, '0'))::uuid,
    ('a2001000-0000-4000-8000-' || lpad(ev_no::text, 12, '0'))::uuid,
    scope_type,
    scope_ref,
    capacity,
    0,
    p_ord,
    allow_overflow,
    is_mandatory,
    reserved_until
FROM pool_specs
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 7. registrations (~14,700 rows across all statuses: REGISTERED, WAITING_LIST,
--    CANCELLED, NO_SHOW; strict pool matching & unique active invariants)
-- =============================================================================

-- 7A. Past events 0001..0010: 750 students/event = 7,500 rows
--     (1..150 K49CNTT1, 301..380 K49CNTT2, 401..770 QA classes => 600 REGISTERED;
--      771..850 => 80 NO_SHOW; 851..920 => 70 CANCELLED)
WITH past_ev AS (
    SELECT e.id AS event_id, substring(e.id::text, 33, 4)::int AS ev_no, e.start_at
    FROM events e
    WHERE e.id::text LIKE 'a2001000-%' AND substring(e.id::text, 33, 4)::int BETWEEN 1 AND 10
),
stu_slices AS (
    SELECT n AS stu_no, 'REGISTERED'::varchar(20) AS status FROM generate_series(1, 150) AS n
    UNION ALL SELECT n, 'REGISTERED' FROM generate_series(301, 380) AS n
    UNION ALL SELECT n, 'REGISTERED' FROM generate_series(401, 770) AS n
    UNION ALL SELECT n, 'NO_SHOW'    FROM generate_series(771, 850) AS n
    UNION ALL SELECT n, 'CANCELLED'  FROM generate_series(851, 920) AS n
),
stu_info AS (
    SELECT
        ('a2000600-0000-4000-8000-' || lpad(ss.stu_no::text, 12, '0'))::uuid AS student_id,
        ss.stu_no,
        ss.status,
        c.code AS class_code,
        c.cohort_year,
        d.code AS dept_code
    FROM stu_slices ss
    JOIN app_user u ON u.id = ('a2000600-0000-4000-8000-' || lpad(ss.stu_no::text, 12, '0'))::uuid
    LEFT JOIN org_class c ON c.id = u.class_id
    LEFT JOIN org_department d ON d.id = c.department_id
)
INSERT INTO registrations (id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at)
SELECT
    ('a2002000-0000-4000-8000-' || lpad(pe.ev_no::text, 4, '0') || lpad(si.stu_no::text, 8, '0'))::uuid,
    pe.event_id,
    si.student_id,
    si.status,
    CASE
        WHEN pe.ev_no <= 4 AND si.status = 'REGISTERED' THEN
            CASE
                WHEN si.class_code = 'K49CNTT1' THEN ('a2001100-0000-4000-8000-' || lpad(pe.ev_no::text, 4, '0') || '00000001')::uuid
                WHEN si.class_code = 'K49CNTT2' THEN ('a2001100-0000-4000-8000-' || lpad(pe.ev_no::text, 4, '0') || '00000002')::uuid
                WHEN si.dept_code = '105'       THEN ('a2001100-0000-4000-8000-' || lpad(pe.ev_no::text, 4, '0') || '00000003')::uuid
                WHEN si.cohort_year = 2026      THEN ('a2001100-0000-4000-8000-' || lpad(pe.ev_no::text, 4, '0') || '00000004')::uuid
                ELSE                                 ('a2001100-0000-4000-8000-' || lpad(pe.ev_no::text, 4, '0') || '00000005')::uuid
            END
        ELSE NULL
    END AS pool_id,
    NULL,
    NULL,
    pe.start_at - interval '5 days' + (si.stu_no * interval '1 second'),
    pe.start_at - interval '4 days' + (si.stu_no * interval '1 second')
FROM past_ev pe
CROSS JOIN stu_info si
ON CONFLICT DO NOTHING;

-- 7B. 50 penalized students (qa_sv_penal_001..050) NO_SHOW on past event 0010 (source of active restrictions)
INSERT INTO registrations (id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at)
SELECT
    ('a2002001-0000-4000-8000-0010' || lpad(p::text, 8, '0'))::uuid,
    'a2001000-0000-4000-8000-000000000010'::uuid,
    ('a2000602-0000-4000-8000-' || lpad(p::text, 12, '0'))::uuid,
    'NO_SHOW',
    NULL, NULL, NULL,
    now() - interval '15 days',
    now() - interval '9 days'
FROM generate_series(1, 50) AS p
ON CONFLICT DO NOTHING;

-- 7C. Recently ended events 0011..0018 (open 5-day appeal window): 200 students/event = 1,600 rows
--     (1..60 K49CNTT1, 301..325 K49CNTT2, 401..475 QA => 160 REGISTERED; 476..500 => 25 NO_SHOW; 501..515 => 15 CANCELLED)
WITH rec_ev AS (
    SELECT e.id AS event_id, substring(e.id::text, 33, 4)::int AS ev_no, e.start_at
    FROM events e
    WHERE e.id::text LIKE 'a2001000-%' AND substring(e.id::text, 33, 4)::int BETWEEN 11 AND 18
),
stu_slices AS (
    SELECT n AS stu_no, 'REGISTERED'::varchar(20) AS status FROM generate_series(1, 60) AS n
    UNION ALL SELECT n, 'REGISTERED' FROM generate_series(301, 325) AS n
    UNION ALL SELECT n, 'REGISTERED' FROM generate_series(401, 475) AS n
    UNION ALL SELECT n, 'NO_SHOW'    FROM generate_series(476, 500) AS n
    UNION ALL SELECT n, 'CANCELLED'  FROM generate_series(501, 515) AS n
),
stu_info AS (
    SELECT
        ('a2000600-0000-4000-8000-' || lpad(ss.stu_no::text, 12, '0'))::uuid AS student_id,
        ss.stu_no, ss.status, c.code AS class_code, d.code AS dept_code
    FROM stu_slices ss
    JOIN app_user u ON u.id = ('a2000600-0000-4000-8000-' || lpad(ss.stu_no::text, 12, '0'))::uuid
    LEFT JOIN org_class c ON c.id = u.class_id
    LEFT JOIN org_department d ON d.id = c.department_id
)
INSERT INTO registrations (id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at)
SELECT
    ('a2002000-0000-4000-8000-' || lpad(re.ev_no::text, 4, '0') || lpad(si.stu_no::text, 8, '0'))::uuid,
    re.event_id,
    si.student_id,
    si.status,
    CASE
        WHEN re.ev_no <= 14 AND si.status = 'REGISTERED' THEN
            CASE
                WHEN si.class_code = 'K49CNTT1' THEN ('a2001100-0000-4000-8000-' || lpad(re.ev_no::text, 4, '0') || '00000001')::uuid
                WHEN si.class_code = 'K49CNTT2' THEN ('a2001100-0000-4000-8000-' || lpad(re.ev_no::text, 4, '0') || '00000002')::uuid
                WHEN si.dept_code = '105'       THEN ('a2001100-0000-4000-8000-' || lpad(re.ev_no::text, 4, '0') || '00000003')::uuid
                ELSE                                 ('a2001100-0000-4000-8000-' || lpad(re.ev_no::text, 4, '0') || '00000004')::uuid
            END
        ELSE NULL
    END,
    NULL, NULL,
    re.start_at - interval '3 days' + (si.stu_no * interval '1 second'),
    re.start_at - interval '2 days' + (si.stu_no * interval '1 second')
FROM rec_ev re
CROSS JOIN stu_info si
ON CONFLICT DO NOTHING;

-- 7D. Active NOW events 0019..0026: 100 REGISTERED students/event = 800 rows (qa_sv_0001..0060 + 0301..0340)
WITH live_ev AS (
    SELECT e.id AS event_id, substring(e.id::text, 33, 4)::int AS ev_no, e.start_at
    FROM events e
    WHERE e.id::text LIKE 'a2001000-%' AND substring(e.id::text, 33, 4)::int BETWEEN 19 AND 26
),
stu_slices AS (
    SELECT n AS stu_no FROM generate_series(1, 60) AS n
    UNION ALL SELECT n FROM generate_series(301, 340) AS n
)
INSERT INTO registrations (id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at)
SELECT
    ('a2002000-0000-4000-8000-' || lpad(le.ev_no::text, 4, '0') || lpad(ss.stu_no::text, 8, '0'))::uuid,
    le.event_id,
    ('a2000600-0000-4000-8000-' || lpad(ss.stu_no::text, 12, '0'))::uuid,
    'REGISTERED',
    NULL, NULL, NULL,
    le.start_at - interval '2 days' + (ss.stu_no * interval '1 second'),
    le.start_at - interval '2 days' + (ss.stu_no * interval '1 second')
FROM live_ev le
CROSS JOIN stu_slices ss
ON CONFLICT DO NOTHING;

-- 7E. Upcoming FULL-POOL + FIFO WAITING_LIST events 0027..0028: 160 rows/event = 320 rows
--     P1 K49CNTT1 (cap 30): 30 REG (1..30) + 20 WAIT (31..50, wait_order 1..20)
--     P2 K49CNTT2 (cap 30): 30 REG (301..330) + 10 WAIT (331..340, wait_order 21..30)
--     P3 KHOA 105 (cap 20): 20 REG (first 20 dept 105 QA students)
--     P4 ALL      (cap 40): 40 REG (first 40 non-105 QA students) + 10 WAIT (next 10 non-105 QA students, wait_order 31..40)
WITH cntt_qa AS (
    SELECT u.id AS student_id, row_number() OVER (ORDER BY u.id) AS rn
    FROM app_user u
    JOIN org_class c ON c.id = u.class_id
    JOIN org_department d ON d.id = c.department_id
    WHERE u.id::text LIKE 'a2000600-%' AND c.id::text LIKE 'a2000400-%' AND d.code = '105'
),
other_qa AS (
    SELECT u.id AS student_id, row_number() OVER (ORDER BY u.id) AS rn
    FROM app_user u
    JOIN org_class c ON c.id = u.class_id
    JOIN org_department d ON d.id = c.department_id
    WHERE u.id::text LIKE 'a2000600-%' AND c.id::text LIKE 'a2000400-%' AND d.code <> '105'
),
wl_rows AS (
    -- P1 REG (30) & WAIT (20)
    SELECT ev_no, ('a2000600-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid AS student_id,
           CASE WHEN n <= 30 THEN 'REGISTERED' ELSE 'WAITING_LIST' END AS status,
           1 AS p_ord,
           CASE WHEN n > 30 THEN (n - 30)::bigint ELSE NULL END AS wait_order,
           n AS seq_tag
    FROM generate_series(27, 28) AS ev_no, generate_series(1, 50) AS n

    UNION ALL
    -- P2 REG (30) & WAIT (10)
    SELECT ev_no, ('a2000600-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid,
           CASE WHEN n <= 330 THEN 'REGISTERED' ELSE 'WAITING_LIST' END,
           2,
           CASE WHEN n > 330 THEN (20 + (n - 330))::bigint ELSE NULL END,
           n
    FROM generate_series(27, 28) AS ev_no, generate_series(301, 340) AS n

    UNION ALL
    -- P3 REG (20)
    SELECT ev_no, cq.student_id, 'REGISTERED', 3, NULL::bigint, 1000 + cq.rn::int
    FROM generate_series(27, 28) AS ev_no, cntt_qa cq
    WHERE cq.rn <= 20

    UNION ALL
    -- P4 REG (40) & WAIT (10)
    SELECT ev_no, oq.student_id,
           CASE WHEN oq.rn <= 40 THEN 'REGISTERED' ELSE 'WAITING_LIST' END,
           4,
           CASE WHEN oq.rn > 40 THEN (30 + (oq.rn - 40))::bigint ELSE NULL END,
           2000 + oq.rn::int
    FROM generate_series(27, 28) AS ev_no, other_qa oq
    WHERE oq.rn <= 50
)
INSERT INTO registrations (id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at)
SELECT
    ('a2002000-0000-4000-8000-' || lpad(ev_no::text, 4, '0') || lpad(seq_tag::text, 8, '0'))::uuid,
    ('a2001000-0000-4000-8000-' || lpad(ev_no::text, 12, '0'))::uuid,
    student_id,
    status,
    ('a2001100-0000-4000-8000-' || lpad(ev_no::text, 4, '0') || lpad(p_ord::text, 8, '0'))::uuid,
    CASE WHEN status = 'WAITING_LIST' THEN now() - interval '60 minutes' + (wait_order * interval '1 minute') ELSE NULL END,
    wait_order,
    now() - interval '2 hours' + (seq_tag * interval '1 second'),
    now() - interval '2 hours' + (seq_tag * interval '1 second')
FROM wl_rows
ON CONFLICT DO NOTHING;

-- 7F. Upcoming OPEN-POOL events 0029..0034: 150 rows/event = 900 rows (120 REGISTERED < cap + 30 CANCELLED)
WITH open_ev AS (
    SELECT e.id AS event_id, substring(e.id::text, 33, 4)::int AS ev_no
    FROM events e
    WHERE e.id::text LIKE 'a2001000-%' AND substring(e.id::text, 33, 4)::int BETWEEN 29 AND 34
),
stu_slices AS (
    SELECT n AS stu_no, 'REGISTERED'::varchar(20) AS status FROM generate_series(1, 40) AS n
    UNION ALL SELECT n, 'REGISTERED' FROM generate_series(301, 325) AS n
    UNION ALL SELECT n, 'REGISTERED' FROM generate_series(401, 455) AS n
    UNION ALL SELECT n, 'CANCELLED'  FROM generate_series(456, 485) AS n
),
stu_info AS (
    SELECT
        ('a2000600-0000-4000-8000-' || lpad(ss.stu_no::text, 12, '0'))::uuid AS student_id,
        ss.stu_no, ss.status, c.code AS class_code, d.code AS dept_code
    FROM stu_slices ss
    JOIN app_user u ON u.id = ('a2000600-0000-4000-8000-' || lpad(ss.stu_no::text, 12, '0'))::uuid
    LEFT JOIN org_class c ON c.id = u.class_id
    LEFT JOIN org_department d ON d.id = c.department_id
)
INSERT INTO registrations (id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at)
SELECT
    ('a2002000-0000-4000-8000-' || lpad(oe.ev_no::text, 4, '0') || lpad(si.stu_no::text, 8, '0'))::uuid,
    oe.event_id,
    si.student_id,
    si.status,
    CASE
        WHEN si.status = 'REGISTERED' THEN
            CASE
                WHEN si.class_code = 'K49CNTT1' THEN ('a2001100-0000-4000-8000-' || lpad(oe.ev_no::text, 4, '0') || '00000001')::uuid
                WHEN si.class_code = 'K49CNTT2' THEN ('a2001100-0000-4000-8000-' || lpad(oe.ev_no::text, 4, '0') || '00000002')::uuid
                WHEN si.dept_code = '105' AND oe.ev_no <> 29 THEN ('a2001100-0000-4000-8000-' || lpad(oe.ev_no::text, 4, '0') || '00000003')::uuid
                ELSE ('a2001100-0000-4000-8000-' || lpad(oe.ev_no::text, 4, '0') || '00000004')::uuid
            END
        ELSE NULL
    END,
    NULL, NULL,
    now() - interval '1 day' + (si.stu_no * interval '1 second'),
    now() - interval '1 day' + (si.stu_no * interval '1 second')
FROM open_ev oe
CROSS JOIN stu_info si
ON CONFLICT DO NOTHING;

-- 7G. Imminent < 12h cutoff events 0035..0036: 80 rows/event = 160 rows (60 REG + 20 WAIT)
WITH cutoff_rows AS (
    -- P1 K49CNTT1: 30 REG (51..80) + 10 WAIT (81..90, wait_order 1..10)
    SELECT ev_no, ('a2000600-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid AS student_id,
           CASE WHEN n <= 80 THEN 'REGISTERED' ELSE 'WAITING_LIST' END AS status,
           1 AS p_ord,
           CASE WHEN n > 80 THEN (n - 80)::bigint ELSE NULL END AS wait_order,
           n AS seq_tag
    FROM generate_series(35, 36) AS ev_no, generate_series(51, 90) AS n

    UNION ALL
    -- P2 ALL: 30 REG (501..530) + 10 WAIT (531..540, wait_order 11..20)
    SELECT ev_no, ('a2000600-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid,
           CASE WHEN n <= 530 THEN 'REGISTERED' ELSE 'WAITING_LIST' END,
           2,
           CASE WHEN n > 530 THEN (10 + (n - 530))::bigint ELSE NULL END,
           n
    FROM generate_series(35, 36) AS ev_no, generate_series(501, 540) AS n
)
INSERT INTO registrations (id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at)
SELECT
    ('a2002000-0000-4000-8000-' || lpad(ev_no::text, 4, '0') || lpad(seq_tag::text, 8, '0'))::uuid,
    ('a2001000-0000-4000-8000-' || lpad(ev_no::text, 12, '0'))::uuid,
    student_id,
    status,
    ('a2001100-0000-4000-8000-' || lpad(ev_no::text, 4, '0') || lpad(p_ord::text, 8, '0'))::uuid,
    CASE WHEN status = 'WAITING_LIST' THEN now() - interval '3 hours' + (wait_order * interval '1 minute') ELSE NULL END,
    wait_order,
    now() - interval '2 days' + (seq_tag * interval '1 second'),
    now() - interval '2 days' + (seq_tag * interval '1 second')
FROM cutoff_rows
ON CONFLICT DO NOTHING;

-- 7H. Cancelled events 0041..0043: 60 CANCELLED rows/event = 180 rows
INSERT INTO registrations (id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at)
SELECT
    ('a2002000-0000-4000-8000-' || lpad(ev_no::text, 4, '0') || lpad(n::text, 8, '0'))::uuid,
    ('a2001000-0000-4000-8000-' || lpad(ev_no::text, 12, '0'))::uuid,
    ('a2000600-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid,
    'CANCELLED',
    NULL, NULL, NULL,
    now() - interval '5 days',
    now() - interval '2 days'
FROM generate_series(41, 43) AS ev_no, generate_series(1, 60) AS n
ON CONFLICT DO NOTHING;

-- 7I. Dedicated P1 Scale Event 0044: all 3,000 qa_sv_0001..3000 REGISTERED with matching pool_id
WITH stu_all AS (
    SELECT
        u.id AS student_id,
        right(u.id::text, 4)::int AS stu_no,
        c.code AS class_code,
        c.cohort_year,
        d.code AS dept_code
    FROM app_user u
    LEFT JOIN org_class c ON c.id = u.class_id
    LEFT JOIN org_department d ON d.id = c.department_id
    WHERE u.id::text LIKE 'a2000600-%'
)
INSERT INTO registrations (id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at)
SELECT
    ('a2002000-0000-4000-8000-0044' || lpad(stu_no::text, 8, '0'))::uuid,
    'a2001000-0000-4000-8000-000000000044'::uuid,
    student_id,
    'REGISTERED',
    CASE
        WHEN class_code = 'K49CNTT1' THEN 'a2001100-0000-4000-8000-004400000001'::uuid
        WHEN class_code = 'K49CNTT2' THEN 'a2001100-0000-4000-8000-004400000002'::uuid
        WHEN dept_code = '105'       THEN 'a2001100-0000-4000-8000-004400000003'::uuid
        WHEN cohort_year = 2026      THEN 'a2001100-0000-4000-8000-004400000004'::uuid
        ELSE                              'a2001100-0000-4000-8000-004400000005'::uuid
    END,
    NULL, NULL,
    now() - interval '3 days' + (stu_no * interval '1 second'),
    now() - interval '3 days' + (stu_no * interval '1 second')
FROM stu_all
ON CONFLICT DO NOTHING;

-- 7J. Dedicated P2 Evidence Event 0045: 200 qa_sv_0001..0200 REGISTERED (no evidence yet)
INSERT INTO registrations (id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at)
SELECT
    ('a2002000-0000-4000-8000-0045' || lpad(n::text, 8, '0'))::uuid,
    'a2001000-0000-4000-8000-000000000045'::uuid,
    ('a2000600-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid,
    'REGISTERED',
    NULL, NULL, NULL,
    now() - interval '2 days' + (n * interval '1 second'),
    now() - interval '2 days' + (n * interval '1 second')
FROM generate_series(1, 200) AS n
ON CONFLICT DO NOTHING;

-- Synchronize events.registered_count, events.next_wait_order, and event_pools.used from registrations
UPDATE event_pools p
SET used = COALESCE((
    SELECT COUNT(*)::int
    FROM registrations r
    WHERE r.pool_id = p.id AND r.status = 'REGISTERED'
), 0)
WHERE p.id::text LIKE 'a2001100-%';

UPDATE events e
SET registered_count = COALESCE((
        SELECT COUNT(*)::int
        FROM registrations r
        WHERE r.event_id = e.id AND r.status = 'REGISTERED'
    ), 0),
    next_wait_order = COALESCE((
        SELECT MAX(r.wait_order)
        FROM registrations r
        WHERE r.event_id = e.id AND r.wait_order IS NOT NULL
    ), 0)
WHERE e.id::text LIKE 'a2001000-%';

-- =============================================================================
-- 8. attendances (~7,400 rows across DYNAMIC_QR, GPS [incl. suspicious_flag],
--    EVIDENCE, PROXY_EVIDENCE, OFFLINE_QR/OFFLINE_GPS [is_offline_late_sync])
-- =============================================================================
WITH reg_ranked AS (
    SELECT
        r.event_id,
        r.student_id,
        substring(r.event_id::text, 33, 4)::int AS ev_no,
        e.attendance_method,
        e.attendance_open_at,
        e.attendance_close_at,
        row_number() OVER (PARTITION BY r.event_id ORDER BY r.student_id) AS rn
    FROM registrations r
    JOIN events e ON e.id = r.event_id
    WHERE r.event_id::text LIKE 'a2001000-%'
      AND r.status = 'REGISTERED'
      AND substring(r.event_id::text, 33, 4)::int BETWEEN 1 AND 26
),
att_rows AS (
    -- Past events 0001..0010 (600 REG/event -> 540 ACCEPTED + 30 REJECTED on 0009..0010; 30 NOT_CHECKED_IN)
    SELECT
        ev_no, rn, event_id, student_id,
        CASE
            WHEN ev_no BETWEEN 1 AND 5 AND rn > 525 THEN 'OFFLINE_QR'
            WHEN ev_no BETWEEN 1 AND 5 THEN 'DYNAMIC_QR'
            WHEN ev_no BETWEEN 6 AND 8 AND rn > 525 THEN 'OFFLINE_GPS'
            WHEN ev_no BETWEEN 6 AND 8 THEN 'GPS'
            WHEN ev_no BETWEEN 9 AND 10 AND rn % 4 = 0 THEN 'PROXY_EVIDENCE'
            ELSE 'EVIDENCE'
        END AS method,
        CASE
            WHEN rn <= 540 THEN 'ACCEPTED'
            ELSE 'REJECTED'
        END AS status,
        CASE
            WHEN (ev_no BETWEEN 1 AND 8 AND rn > 525) THEN attendance_close_at + interval '2 hours'
            ELSE attendance_open_at + ((rn % 120) * interval '1 minute')
        END AS recorded_at,
        (ev_no BETWEEN 6 AND 8) AS is_gps,
        (ev_no BETWEEN 6 AND 8 AND rn % 20 = 0) AS suspicious_flag,
        (ev_no BETWEEN 1 AND 8 AND rn > 525) AS is_offline_late_sync
    FROM reg_ranked
    WHERE ev_no BETWEEN 1 AND 10
      AND (rn <= 540 OR (ev_no IN (9, 10) AND rn BETWEEN 541 AND 570))

    UNION ALL

    -- Recently ended events 0011..0018 (160 REG/event -> 85 ACCEPTED, 40 PENDING, 20 REJECTED, 15 NOT_CHECKED_IN)
    SELECT
        ev_no, rn, event_id, student_id,
        CASE
            WHEN rn <= 85 THEN
                CASE
                    WHEN ev_no BETWEEN 11 AND 13 THEN 'DYNAMIC_QR'
                    WHEN ev_no BETWEEN 14 AND 15 THEN 'GPS'
                    WHEN rn % 4 = 0 THEN 'PROXY_EVIDENCE'
                    ELSE 'EVIDENCE'
                END
            WHEN rn % 4 = 0 THEN 'PROXY_EVIDENCE'
            ELSE 'EVIDENCE'
        END AS method,
        CASE
            WHEN rn <= 85 THEN 'ACCEPTED'
            WHEN rn <= 125 THEN 'PENDING'
            ELSE 'REJECTED'
        END AS status,
        attendance_open_at + ((rn % 120) * interval '1 minute') AS recorded_at,
        (ev_no BETWEEN 14 AND 15 AND rn <= 85) AS is_gps,
        (ev_no BETWEEN 14 AND 15 AND rn <= 85 AND rn % 15 = 0) AS suspicious_flag,
        false AS is_offline_late_sync
    FROM reg_ranked
    WHERE ev_no BETWEEN 11 AND 18
      AND rn <= 145

    UNION ALL

    -- Active NOW events 0019..0026 (100 REG/event -> 50 ACCEPTED on QR/GPS, 15 PENDING evidence; 35 NOT_CHECKED_IN)
    SELECT
        ev_no, rn, event_id, student_id,
        CASE
            WHEN ev_no = 25 THEN CASE WHEN rn % 3 = 0 THEN 'PROXY_EVIDENCE' ELSE 'EVIDENCE' END
            WHEN rn <= 50 THEN attendance_method
            WHEN rn % 3 = 0 THEN 'PROXY_EVIDENCE'
            ELSE 'EVIDENCE'
        END AS method,
        CASE
            WHEN ev_no = 25 THEN 'PENDING'
            WHEN rn <= 50 THEN 'ACCEPTED'
            ELSE 'PENDING'
        END AS status,
        attendance_open_at + ((rn % 10) * interval '1 minute') AS recorded_at,
        (ev_no BETWEEN 22 AND 24 AND rn <= 50) AS is_gps,
        (ev_no BETWEEN 22 AND 24 AND rn <= 50 AND rn % 10 = 0) AS suspicious_flag,
        false AS is_offline_late_sync
    FROM reg_ranked
    WHERE ev_no BETWEEN 19 AND 26
      AND rn <= 65
)
INSERT INTO attendances (
    id, event_id, student_id, method, status, recorded_at, created_at,
    gps_lat, gps_lng, gps_accuracy, checkin_distance_meters,
    suspicious_flag, suspicious_reason, is_offline_late_sync
)
SELECT
    ('a2003000-0000-4000-8000-' || lpad(ev_no::text, 4, '0') || lpad(rn::text, 8, '0'))::uuid,
    event_id,
    student_id,
    method,
    status,
    recorded_at,
    recorded_at,
    CASE WHEN is_gps THEN 13.7588 + ((rn % 9) - 4) * 0.00004 ELSE NULL END,
    CASE WHEN is_gps THEN 109.2185 + ((rn % 9) - 4) * 0.00004 ELSE NULL END,
    CASE WHEN is_gps THEN CASE WHEN suspicious_flag THEN 145.5 ELSE 12.0 + (rn % 15) END ELSE NULL END,
    CASE WHEN is_gps THEN 5.0 + (rn % 35) ELSE NULL END,
    suspicious_flag,
    CASE WHEN suspicious_flag THEN 'GPS_ACCURACY_LOW_GT_100M' ELSE NULL END,
    is_offline_late_sync
FROM att_rows
ON CONFLICT DO NOTHING;

-- Extra 20 superseded REJECTED evidence attendances on event 0011 (students 1..20 already ACCEPTED via QR)
-- Verifies SUPERSEDED_BY_ACCEPTED semantics in HistoryService & AttendanceService
INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at, created_at)
SELECT
    ('a2003001-0000-4000-8000-0011' || lpad(rn::text, 8, '0'))::uuid,
    a.event_id,
    a.student_id,
    'EVIDENCE',
    'REJECTED',
    a.recorded_at - interval '5 minutes',
    a.recorded_at - interval '5 minutes'
FROM (
    SELECT event_id, student_id, recorded_at, row_number() OVER (ORDER BY student_id) AS rn
    FROM attendances
    WHERE event_id = 'a2001000-0000-4000-8000-000000000011'::uuid AND status = 'ACCEPTED'
) a
WHERE a.rn <= 20
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 9. attendance_attempts (~8,500 rows: ACCEPTED check-in records, REJECTED
--    attempts, 100 students with 3-attempt lockout, & idempotency replays)
-- =============================================================================

-- 9A. 1 ACCEPTED attempt for every QA attendance row (~7,080 rows)
INSERT INTO attendance_attempts (
    id, event_id, student_id, method, idempotency_key,
    outcome, reason_code, counted, http_status, response_body, payload_hash, created_at
)
SELECT
    ('a2004000-0000-4000-8000-' || right(a.id::text, 12))::uuid,
    a.event_id,
    a.student_id,
    a.method,
    'qa-idem-ok-' || replace(a.id::text, '-', ''),
    'ACCEPTED',
    NULL,
    false,
    CASE WHEN a.method IN ('EVIDENCE', 'PROXY_EVIDENCE') THEN 201 ELSE 200 END,
    jsonb_build_object('attendanceId', a.id::text, 'status', a.status, 'method', a.method),
    md5('qa-payload:' || a.id::text) || md5('qa-salt:' || a.id::text),
    a.recorded_at
FROM attendances a
WHERE a.id::text LIKE 'a2003000-%'
ON CONFLICT DO NOTHING;

-- 9B. 1,200 single REJECTED attempts (counted=true: QR_EXPIRED / GPS_OUT_OF_RANGE) on events 0001..0008
WITH rej_src AS (
    SELECT a.event_id, a.student_id, a.method, a.recorded_at,
           row_number() OVER (ORDER BY a.id) AS rn
    FROM attendances a
    WHERE a.id::text LIKE 'a2003000-%'
      AND substring(a.event_id::text, 33, 4)::int BETWEEN 1 AND 8
)
INSERT INTO attendance_attempts (
    id, event_id, student_id, method, idempotency_key,
    outcome, reason_code, counted, http_status, response_body, payload_hash, created_at
)
SELECT
    ('a2004001-0000-4000-8000-' || lpad(rn::text, 12, '0'))::uuid,
    event_id,
    student_id,
    CASE WHEN method LIKE '%GPS%' THEN 'GPS' ELSE 'DYNAMIC_QR' END,
    'qa-idem-rej-' || lpad(rn::text, 6, '0'),
    'REJECTED',
    CASE WHEN method LIKE '%GPS%' THEN 'GPS_OUT_OF_RANGE' ELSE 'QR_EXPIRED' END,
    true,
    422,
    jsonb_build_object('code', CASE WHEN method LIKE '%GPS%' THEN 'GPS_OUT_OF_RANGE' ELSE 'QR_EXPIRED' END),
    md5('qa-rej:' || rn::text) || md5('qa-rej2:' || rn::text),
    recorded_at - interval '2 minutes'
FROM rej_src
WHERE rn <= 1200
ON CONFLICT DO NOTHING;

-- 9C. 100 students with 3 counted=true REJECTED attempts (300 rows -> ATTEMPT_LIMIT_REACHED lockout)
--     Placed on active/recent QR & GPS events 0019..0022 (students 66..90 not yet checked in!)
WITH lock_students AS (
    SELECT
        ('a2001000-0000-4000-8000-' || lpad(ev_no::text, 12, '0'))::uuid AS event_id,
        ev_no,
        r.student_id,
        row_number() OVER (PARTITION BY ev_no ORDER BY r.student_id) AS s_rn
    FROM generate_series(19, 22) AS ev_no
    JOIN registrations r ON r.event_id = ('a2001000-0000-4000-8000-' || lpad(ev_no::text, 12, '0'))::uuid
      AND r.status = 'REGISTERED'
    WHERE NOT EXISTS (
        SELECT 1 FROM attendances a WHERE a.event_id = r.event_id AND a.student_id = r.student_id
    )
)
INSERT INTO attendance_attempts (
    id, event_id, student_id, method, idempotency_key,
    outcome, reason_code, counted, http_status, response_body, payload_hash, created_at
)
SELECT
    ('a2004002-0000-4000-8000-' || lpad(ls.ev_no::text, 4, '0') || lpad(((ls.s_rn - 1) * 3 + att_no)::text, 8, '0'))::uuid,
    ls.event_id,
    ls.student_id,
    CASE WHEN ls.ev_no = 22 THEN 'GPS' ELSE 'DYNAMIC_QR' END,
    'qa-idem-lock-' || ls.ev_no::text || '-' || ls.s_rn::text || '-' || att_no::text,
    'REJECTED',
    CASE WHEN ls.ev_no = 22 THEN 'GPS_OUT_OF_RANGE' ELSE 'QR_EXPIRED' END,
    true,
    422,
    jsonb_build_object('code', CASE WHEN ls.ev_no = 22 THEN 'GPS_OUT_OF_RANGE' ELSE 'QR_EXPIRED' END, 'attempt', att_no),
    md5('qa-lock:' || ls.ev_no::text || ':' || ls.s_rn::text || ':' || att_no::text) || md5('qa-lock2:' || att_no::text),
    now() - interval '10 minutes' + (att_no * interval '20 seconds')
FROM lock_students ls
CROSS JOIN generate_series(1, 3) AS att_no
WHERE ls.s_rn <= 25
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 10. attendance_evidences (~1,900 rows: self & proxy; PENDING, APPROVED,
--     REJECTED, SUPERSEDED_BY_ACCEPTED)
--     Stub storage keys (exact byte sizes matched by scripts/load-qa-dataset.ps1):
--       - qa-stub-evidence-01.jpg (image/jpeg, 714 bytes)
--       - qa-stub-evidence-02.jpg (image/jpeg, 714 bytes)
--       - qa-stub-evidence-03.png (image/png,  125 bytes)
--       - qa-stub-proxy-01.jpg    (image/jpeg, 714 bytes)
-- =============================================================================
WITH ev_att AS (
    SELECT
        a.id AS attendance_id,
        a.event_id,
        a.student_id,
        a.method,
        a.status,
        a.recorded_at,
        (a.id::text LIKE 'a2003001-%') AS is_superseded,
        u.class_id,
        row_number() OVER (ORDER BY a.id) AS rn
    FROM attendances a
    JOIN app_user u ON u.id = a.student_id
    WHERE (a.id::text LIKE 'a2003000-%' OR a.id::text LIKE 'a2003001-%')
      AND a.method IN ('EVIDENCE', 'PROXY_EVIDENCE')
),
bcs_lookup AS (
    SELECT DISTINCT ON (class_id) class_id, user_id AS bcs_id
    FROM bcs_class_assignment
    WHERE revoked_at IS NULL
    ORDER BY class_id, assigned_at ASC
)
INSERT INTO attendance_evidences (
    id, attendance_id, event_id, student_id, submitted_by, is_proxy,
    storage_key, mime_type, file_size_bytes,
    reviewed_by, reviewed_at, rejection_reason,
    archived_at, backup_verified_at, deleted_at, created_at
)
SELECT
    ('a2005000-0000-4000-8000-' || lpad(ea.rn::text, 12, '0'))::uuid,
    ea.attendance_id,
    ea.event_id,
    ea.student_id,
    CASE
        WHEN ea.method = 'PROXY_EVIDENCE' THEN
            COALESCE(bl.bcs_id, 'a2000500-0000-4000-8000-000000000030'::uuid)
        ELSE ea.student_id
    END AS submitted_by,
    (ea.method = 'PROXY_EVIDENCE') AS is_proxy,
    CASE
        WHEN ea.method = 'PROXY_EVIDENCE' THEN 'qa-stub-proxy-01.jpg'
        WHEN ea.rn % 3 = 0                THEN 'qa-stub-evidence-03.png'
        WHEN ea.rn % 2 = 0                THEN 'qa-stub-evidence-02.jpg'
        ELSE                                   'qa-stub-evidence-01.jpg'
    END AS storage_key,
    CASE
        WHEN ea.method <> 'PROXY_EVIDENCE' AND ea.rn % 3 = 0 THEN 'image/png'
        ELSE 'image/jpeg'
    END AS mime_type,
    CASE
        WHEN ea.method <> 'PROXY_EVIDENCE' AND ea.rn % 3 = 0 THEN 125
        ELSE 714
    END AS file_size_bytes,
    CASE
        WHEN ea.status = 'PENDING' THEN NULL
        WHEN ea.is_superseded      THEN NULL
        ELSE COALESCE(bl.bcs_id, 'a2000500-0000-4000-8000-000000000030'::uuid)
    END AS reviewed_by,
    CASE
        WHEN ea.status = 'PENDING' THEN NULL
        WHEN ea.is_superseded      THEN ea.recorded_at + interval '5 minutes'
        ELSE ea.recorded_at + interval '2 hours'
    END AS reviewed_at,
    CASE
        WHEN ea.is_superseded      THEN 'SUPERSEDED_BY_ACCEPTED'
        WHEN ea.status = 'REJECTED' THEN 'Ảnh minh chứng không rõ mặt sinh viên hoặc thiếu bối cảnh sự kiện.'
        ELSE NULL
    END AS rejection_reason,
    NULL, NULL, NULL,
    ea.recorded_at
FROM ev_att ea
LEFT JOIN bcs_lookup bl ON bl.class_id = ea.class_id
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 11. appeals (~460 rows):
--     - Round 1 CVHT (ATTENDANCE_MISSING, EVIDENCE_REJECTED, GPS_OR_QR_ERROR, OTHER)
--       * ~120 PENDING (recent events 0011..0018 -> active CVHT queue)
--       * ~100 ACCEPTED, ~100 REJECTED (60 escalated to Round 2, 40 open to escalate)
--       * ~20 EXPIRED (past events 0001..0005)
--     - Round 2 EVENT_OWNER (60 escalated from rejected R1: 30 PENDING, 15 ACCEPTED, 15 REJECTED)
--     - NO_SHOW_WAIVER Round 1 direct EVENT_OWNER (50 total: 20 PENDING on 0017..0018, 15 ACCEPTED, 15 REJECTED)
-- =============================================================================

-- 11A. Round 1 EVIDENCE_REJECTED appeals (120 rows from rejected evidences on recent events 0011..0018)
WITH rej_ev AS (
    SELECT
        ae.event_id,
        ae.student_id,
        ae.attendance_id,
        ae.reviewed_at,
        u.class_id,
        row_number() OVER (ORDER BY ae.event_id, ae.student_id) AS rn
    FROM attendance_evidences ae
    JOIN attendances a ON a.id = ae.attendance_id
    JOIN app_user u ON u.id = ae.student_id
    WHERE ae.id::text LIKE 'a2005000-%'
      AND a.status = 'REJECTED'
      AND ae.rejection_reason <> 'SUPERSEDED_BY_ACCEPTED'
      AND substring(ae.event_id::text, 33, 4)::int BETWEEN 11 AND 18
),
cvht_lookup AS (
    SELECT DISTINCT ON (class_id) class_id, user_id AS cvht_id
    FROM advisor_class_assignment
    WHERE revoked_at IS NULL
    ORDER BY class_id, assigned_at ASC
)
INSERT INTO appeals (
    id, event_id, student_id, attendance_id, round, assigned_role, parent_appeal_id,
    category, status, reason, attachments, t0_anchor_at, deadline_at,
    decided_by, decided_role, decision_note, decided_at, created_at
)
SELECT
    ('a2006000-0000-4000-8000-' || lpad(re.rn::text, 12, '0'))::uuid,
    re.event_id,
    re.student_id,
    re.attendance_id,
    1,
    'CVHT',
    NULL,
    'EVIDENCE_REJECTED',
    CASE
        WHEN re.rn <= 50 THEN 'PENDING'
        WHEN re.rn <= 85 THEN 'ACCEPTED'
        ELSE 'REJECTED'
    END,
    'Em đã tham gia đầy đủ sự kiện và nộp lại minh chứng bổ sung do ảnh ban đầu bị ngược sáng.',
    NULL,
    re.reviewed_at,
    re.reviewed_at + interval '5 days',
    CASE WHEN re.rn <= 50 THEN NULL ELSE COALESCE(cl.cvht_id, (SELECT id FROM app_user WHERE login_id = 'cvht01' LIMIT 1)) END,
    CASE WHEN re.rn <= 50 THEN NULL ELSE 'CVHT' END,
    CASE
        WHEN re.rn <= 50 THEN NULL
        WHEN re.rn <= 85 THEN 'Đã đối chiếu danh sách lớp và xác nhận sinh viên có tham dự.'
        ELSE 'Minh chứng chưa đủ cơ sở xác thực thời điểm tham gia sự kiện.'
    END,
    CASE WHEN re.rn <= 50 THEN NULL ELSE now() - interval '6 hours' END,
    re.reviewed_at + interval '1 hour'
FROM rej_ev re
LEFT JOIN cvht_lookup cl ON cl.class_id = re.class_id
WHERE re.rn <= 120
ON CONFLICT DO NOTHING;

-- 11B. Round 1 ATTENDANCE_MISSING / GPS_OR_QR_ERROR / OTHER appeals (220 rows)
--      Recent events 0011..0018 (not yet appealed): 70 PENDING + 65 ACCEPTED + 65 REJECTED = 200 rows
--      Old events 0001..0005: 20 EXPIRED rows
WITH missing_recent AS (
    SELECT
        r.event_id, r.student_id, e.attendance_close_at, u.class_id,
        row_number() OVER (ORDER BY r.event_id, r.student_id) AS rn
    FROM registrations r
    JOIN events e ON e.id = r.event_id
    JOIN app_user u ON u.id = r.student_id
    WHERE r.event_id::text LIKE 'a2001000-%'
      AND substring(r.event_id::text, 33, 4)::int BETWEEN 11 AND 18
      AND r.status = 'REGISTERED'
      AND NOT EXISTS (SELECT 1 FROM attendances a WHERE a.event_id = r.event_id AND a.student_id = r.student_id AND a.status = 'ACCEPTED')
      AND NOT EXISTS (SELECT 1 FROM appeals ap WHERE ap.event_id = r.event_id AND ap.student_id = r.student_id AND ap.round = 1)
),
missing_old AS (
    SELECT
        r.event_id, r.student_id, e.attendance_close_at, u.class_id,
        row_number() OVER (ORDER BY r.event_id, r.student_id) AS rn
    FROM registrations r
    JOIN events e ON e.id = r.event_id
    JOIN app_user u ON u.id = r.student_id
    WHERE r.event_id::text LIKE 'a2001000-%'
      AND substring(r.event_id::text, 33, 4)::int BETWEEN 1 AND 5
      AND r.status = 'REGISTERED'
      AND NOT EXISTS (SELECT 1 FROM attendances a WHERE a.event_id = r.event_id AND a.student_id = r.student_id AND a.status = 'ACCEPTED')
),
cvht_lookup AS (
    SELECT DISTINCT ON (class_id) class_id, user_id AS cvht_id
    FROM advisor_class_assignment
    WHERE revoked_at IS NULL
    ORDER BY class_id, assigned_at ASC
)
INSERT INTO appeals (
    id, event_id, student_id, attendance_id, round, assigned_role, parent_appeal_id,
    category, status, reason, attachments, t0_anchor_at, deadline_at,
    decided_by, decided_role, decision_note, decided_at, created_at
)
SELECT
    ('a2006001-0000-4000-8000-' || lpad(mr.rn::text, 12, '0'))::uuid,
    mr.event_id,
    mr.student_id,
    NULL::uuid,
    1,
    'CVHT',
    NULL::uuid,
    CASE WHEN mr.rn % 3 = 0 THEN 'GPS_OR_QR_ERROR' WHEN mr.rn % 5 = 0 THEN 'OTHER' ELSE 'ATTENDANCE_MISSING' END,
    CASE WHEN mr.rn <= 70 THEN 'PENDING' WHEN mr.rn <= 135 THEN 'ACCEPTED' ELSE 'REJECTED' END,
    'Thiết bị mất kết nối tạm thời khi quét QR/GPS tại hội trường, kính mong CVHT xem xét xác nhận.',
    NULL::jsonb,
    mr.attendance_close_at,
    mr.attendance_close_at + interval '5 days',
    CASE WHEN mr.rn <= 70 THEN NULL::uuid ELSE COALESCE(cl.cvht_id, (SELECT id FROM app_user WHERE login_id = 'cvht01' LIMIT 1)) END,
    CASE WHEN mr.rn <= 70 THEN NULL::varchar(30) ELSE 'CVHT' END,
    CASE
        WHEN mr.rn <= 70 THEN NULL::text
        WHEN mr.rn <= 135 THEN 'Xác nhận sinh viên có mặt qua sổ điểm danh lớp.'
        ELSE 'Không tìm thấy xác nhận tham dự tại phiên điểm danh.'
    END,
    CASE WHEN mr.rn <= 70 THEN NULL::timestamptz ELSE now() - interval '5 hours' END,
    mr.attendance_close_at + interval '2 hours'
FROM missing_recent mr
LEFT JOIN cvht_lookup cl ON cl.class_id = mr.class_id
WHERE mr.rn <= 200

UNION ALL

SELECT
    ('a2006002-0000-4000-8000-' || lpad(mo.rn::text, 12, '0'))::uuid,
    mo.event_id,
    mo.student_id,
    NULL::uuid,
    1,
    'CVHT',
    NULL::uuid,
    'ATTENDANCE_MISSING',
    'EXPIRED',
    'Khiếu nại lịch sử đã quá hạn xử lý theo mốc 30 ngày.',
    NULL::jsonb,
    mo.attendance_close_at,
    mo.attendance_close_at + interval '5 days',
    NULL::uuid, NULL::varchar(30), NULL::text, NULL::timestamptz,
    mo.attendance_close_at + interval '1 day'
FROM missing_old mo
WHERE mo.rn <= 20
ON CONFLICT DO NOTHING;

-- 11C. Round 2 escalated appeals -> EVENT_OWNER (60 rows from REJECTED Round 1 appeals: 30 PENDING, 15 ACCEPTED, 15 REJECTED)
WITH r1_rejected AS (
    SELECT
        ap.id AS parent_id,
        ap.event_id,
        ap.student_id,
        ap.attendance_id,
        ap.category,
        ap.t0_anchor_at,
        ap.decided_at,
        e.owner_id,
        row_number() OVER (ORDER BY ap.id) AS rn
    FROM appeals ap
    JOIN events e ON e.id = ap.event_id
    WHERE (ap.id::text LIKE 'a2006000-%' OR ap.id::text LIKE 'a2006001-%')
      AND ap.round = 1
      AND ap.status = 'REJECTED'
      AND ap.decided_role = 'CVHT'
      AND ap.category <> 'NO_SHOW_WAIVER'
)
INSERT INTO appeals (
    id, event_id, student_id, attendance_id, round, assigned_role, parent_appeal_id,
    category, status, reason, attachments, t0_anchor_at, deadline_at,
    decided_by, decided_role, decision_note, decided_at, created_at
)
SELECT
    ('a2006003-0000-4000-8000-' || lpad(r1.rn::text, 12, '0'))::uuid,
    r1.event_id,
    r1.student_id,
    r1.attendance_id,
    2,
    'EVENT_OWNER',
    r1.parent_id,
    r1.category,
    CASE WHEN r1.rn <= 30 THEN 'PENDING' WHEN r1.rn <= 45 THEN 'ACCEPTED' ELSE 'REJECTED' END,
    'Kính đề nghị Chủ sự kiện phúc khảo Vòng 2 kèm đối chiếu log check-in thực tế tại sự kiện.',
    NULL,
    r1.t0_anchor_at,
    LEAST(r1.decided_at + interval '3 days', r1.t0_anchor_at + interval '30 days'),
    CASE WHEN r1.rn <= 30 THEN NULL ELSE r1.owner_id END,
    CASE WHEN r1.rn <= 30 THEN NULL ELSE 'EVENT_OWNER' END,
    CASE
        WHEN r1.rn <= 30 THEN NULL
        WHEN r1.rn <= 45 THEN 'Chủ sự kiện đối chiếu danh sách thực tế và chấp nhận phúc khảo Vòng 2.'
        ELSE 'Giữ nguyên quyết định từ chối sau khi đối soát nhật ký sự kiện.'
    END,
    CASE WHEN r1.rn <= 30 THEN NULL ELSE now() - interval '2 hours' END,
    r1.decided_at + interval '1 hour'
FROM r1_rejected r1
WHERE r1.rn <= 60
ON CONFLICT DO NOTHING;

-- 11D. Direct NO_SHOW_WAIVER appeals (Round 1 -> EVENT_OWNER: 20 PENDING on 0017..0018, 15 ACCEPTED & 15 REJECTED on 0006..0009)
WITH noshow_recent AS (
    SELECT r.event_id, r.student_id, e.noshow_processed_at, e.owner_id,
           row_number() OVER (ORDER BY r.event_id, r.student_id) AS rn
    FROM registrations r
    JOIN events e ON e.id = r.event_id
    WHERE r.event_id IN ('a2001000-0000-4000-8000-000000000017'::uuid, 'a2001000-0000-4000-8000-000000000018'::uuid)
      AND r.status = 'NO_SHOW'
),
noshow_past AS (
    SELECT r.event_id, r.student_id, e.noshow_processed_at, e.owner_id,
           row_number() OVER (ORDER BY r.event_id, r.student_id) AS rn
    FROM registrations r
    JOIN events e ON e.id = r.event_id
    WHERE r.event_id::text LIKE 'a2001000-%'
      AND substring(r.event_id::text, 33, 4)::int BETWEEN 6 AND 9
      AND r.status = 'NO_SHOW'
)
INSERT INTO appeals (
    id, event_id, student_id, attendance_id, round, assigned_role, parent_appeal_id,
    category, status, reason, attachments, t0_anchor_at, deadline_at,
    decided_by, decided_role, decision_note, decided_at, created_at
)
SELECT
    ('a2006004-0000-4000-8000-' || lpad(nr.rn::text, 12, '0'))::uuid,
    nr.event_id,
    nr.student_id,
    NULL::uuid,
    1,
    'EVENT_OWNER',
    NULL::uuid,
    'NO_SHOW_WAIVER',
    'PENDING',
    'Em bị ốm đột xuất có giấy khám bệnh, kính xin Chủ sự kiện miễn chế tài No-show 7 ngày.',
    NULL::jsonb,
    nr.noshow_processed_at,
    nr.noshow_processed_at + interval '5 days',
    NULL::uuid, NULL::varchar(30), NULL::text, NULL::timestamptz,
    nr.noshow_processed_at + interval '30 minutes'
FROM noshow_recent nr
WHERE nr.rn <= 20

UNION ALL

SELECT
    ('a2006005-0000-4000-8000-' || lpad(np.rn::text, 12, '0'))::uuid,
    np.event_id,
    np.student_id,
    NULL::uuid,
    1,
    'EVENT_OWNER',
    NULL::uuid,
    'NO_SHOW_WAIVER',
    CASE WHEN np.rn <= 15 THEN 'ACCEPTED' ELSE 'REJECTED' END,
    'Em có lịch thi học phần trùng đột xuất, xin xem xét miễn chế tài vắng mặt.',
    NULL::jsonb,
    np.noshow_processed_at,
    np.noshow_processed_at + interval '5 days',
    np.owner_id,
    'EVENT_OWNER',
    CASE
        WHEN np.rn <= 15 THEN 'Chấp nhận lý do bất khả kháng và gỡ chế tài No-show.'
        ELSE 'Không đủ minh chứng lý do chính đáng để miễn chế tài.'
    END,
    np.noshow_processed_at + interval '1 day',
    np.noshow_processed_at + interval '2 hours'
FROM noshow_past np
WHERE np.rn <= 30
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 12. student_restrictions (250 rows):
--     - 50 active bans on qa_sv_penal_001..050 (banned_until = now() + 7 days)
--     - 20 paused by pending NO_SHOW_WAIVER appeal on 0017..0018
--     - 30 lifted restrictions
--     - 150 expired historical restrictions
-- =============================================================================
INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until, paused_by_appeal_id, lifted_by, lifted_reason, lifted_at, created_at)
SELECT
    ('a2007000-0000-4000-8000-' || lpad(p::text, 12, '0'))::uuid,
    ('a2000602-0000-4000-8000-' || lpad(p::text, 12, '0'))::uuid,
    'a2001000-0000-4000-8000-000000000010'::uuid,
    now() + interval '7 days',
    NULL, NULL, NULL, NULL,
    now() - interval '1 day'
FROM generate_series(1, 50) AS p
ON CONFLICT DO NOTHING;

-- 20 paused restrictions linked to pending NO_SHOW_WAIVER appeals
INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until, paused_by_appeal_id, lifted_by, lifted_reason, lifted_at, created_at)
SELECT
    ('a2007001-0000-4000-8000-' || right(ap.id::text, 12))::uuid,
    ap.student_id,
    ap.event_id,
    now() + interval '6 days',
    ap.id,
    NULL, NULL, NULL,
    now() - interval '4 hours'
FROM appeals ap
WHERE ap.id::text LIKE 'a2006004-%'
ON CONFLICT DO NOTHING;

-- 30 lifted + 150 expired historical restrictions from past NO_SHOW registrations (events 0001..0008)
WITH past_ns AS (
    SELECT r.event_id, r.student_id, e.owner_id, e.noshow_processed_at,
           row_number() OVER (ORDER BY r.event_id, r.student_id) AS rn
    FROM registrations r
    JOIN events e ON e.id = r.event_id
    WHERE r.event_id::text LIKE 'a2001000-%'
      AND substring(r.event_id::text, 33, 4)::int BETWEEN 1 AND 8
      AND r.status = 'NO_SHOW'
)
INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until, paused_by_appeal_id, lifted_by, lifted_reason, lifted_at, created_at)
SELECT
    ('a2007002-0000-4000-8000-' || lpad(rn::text, 12, '0'))::uuid,
    student_id,
    event_id,
    noshow_processed_at + interval '7 days',
    NULL,
    CASE WHEN rn <= 30 THEN owner_id ELSE NULL END,
    CASE WHEN rn <= 30 THEN 'APPEAL_ACCEPTED:QA_SEED' ELSE NULL END,
    CASE WHEN rn <= 30 THEN noshow_processed_at + interval '2 days' ELSE NULL END,
    noshow_processed_at
FROM past_ns
WHERE rn <= 180
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 13. notifications (3,500 rows across all 4 canonical NotificationOutboxHandler types)
-- =============================================================================
INSERT INTO notifications (id, user_id, type, title, body, payload, read_at, created_at)
SELECT
    ('a2008000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid,
    ('a2000600-0000-4000-8000-' || lpad((((n - 1) % 3000) + 1)::text, 12, '0'))::uuid,
    CASE (n % 4)
        WHEN 0 THEN 'NOTIFY_EVENT_CANCELLED'
        WHEN 1 THEN 'NOTIFY_WAITLIST_PROMOTED'
        WHEN 2 THEN 'NOTIFY_APPEAL_DECIDED'
        ELSE        'NOTIFY_NO_SHOW_RESTRICTED'
    END,
    CASE (n % 4)
        WHEN 0 THEN 'Sự kiện đã bị hủy'
        WHEN 1 THEN 'Bạn đã được đôn lên danh sách tham gia'
        WHEN 2 THEN 'Đơn phúc khảo đã có kết quả'
        ELSE        'Cảnh báo hạn chế đăng ký do vắng mặt'
    END,
    CASE (n % 4)
        WHEN 0 THEN 'Sự kiện QA bạn đã đăng ký đã bị hủy do điều chỉnh lịch tổ chức.'
        WHEN 1 THEN 'Suất từ hàng chờ của bạn đã được chuyển sang REGISTERED.'
        WHEN 2 THEN 'Đơn khiếu nại/phúc khảo của bạn đã được xử lý và cập nhật kết quả.'
        ELSE        'Tài khoản ghi nhận vắng mặt không lý do ở sự kiện đã đăng ký.'
    END,
    jsonb_build_object(
        'eventId', ('a2001000-0000-4000-8000-' || lpad((((n - 1) % 43) + 1)::text, 12, '0')),
        'source', 'qa_seed'
    ),
    CASE WHEN n % 3 = 0 THEN NULL ELSE now() - ((n % 72) * interval '1 hour') END,
    now() - (((n % 240) + 1) * interval '1 hour')
FROM generate_series(1, 3500) AS n
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 14. outbox_events (500 PROCESSED rows — NEVER PENDING so OutboxPoller won't duplicate)
-- =============================================================================
INSERT INTO outbox_events (id, event_type, payload, status, retry_count, next_attempt_at, created_at, processed_at)
SELECT
    ('a2008500-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid,
    CASE (n % 4)
        WHEN 0 THEN 'NOTIFY_EVENT_CANCELLED'
        WHEN 1 THEN 'NOTIFY_WAITLIST_PROMOTED'
        WHEN 2 THEN 'NOTIFY_APPEAL_DECIDED'
        ELSE        'NOTIFY_NO_SHOW_RESTRICTED'
    END,
    jsonb_build_object(
        'userId', ('a2000600-0000-4000-8000-' || lpad(n::text, 12, '0')),
        'eventId', ('a2001000-0000-4000-8000-' || lpad((((n - 1) % 43) + 1)::text, 12, '0')),
        'source', 'qa_seed'
    ),
    'PROCESSED',
    0,
    now() - ((n % 120) * interval '1 hour'),
    now() - ((n % 120) * interval '1 hour'),
    now() - ((n % 120) * interval '1 hour') + interval '2 seconds'
FROM generate_series(1, 500) AS n
ON CONFLICT DO NOTHING;

-- =============================================================================
-- 15. audit_logs (2,000 append-only rows; actor_id = NULL [SYSTEM] or DemoDataSeeder
--     baseline IDs ONLY — NEVER qa_* IDs so reset-qa-dataset.sql never hits FK errors!)
-- =============================================================================
WITH base_actors AS (
    SELECT
        (SELECT id FROM app_user WHERE login_id = 'admin01' LIMIT 1) AS admin_id,
        (SELECT id FROM app_user WHERE login_id = 'owner01' LIMIT 1) AS owner_id
)
INSERT INTO audit_logs (id, occurred_at, actor_id, actor_role, action, target_type, target_id, outcome, reason_code, details, request_id)
SELECT
    ('a2009000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid,
    now() - ((n % 720) * interval '1 hour'),
    CASE
        WHEN n % 5 = 0 THEN ba.admin_id
        WHEN n % 5 = 1 THEN ba.owner_id
        ELSE NULL
    END,
    CASE
        WHEN n % 5 = 0 THEN 'SYSTEM_ADMIN'
        WHEN n % 5 = 1 THEN 'EVENT_OWNER'
        ELSE 'SYSTEM'
    END,
    CASE (n % 6)
        WHEN 0 THEN 'EVENT_PUBLISH'
        WHEN 1 THEN 'REGISTRATION_CREATE'
        WHEN 2 THEN 'WAITLIST_PROMOTED'
        WHEN 3 THEN 'ATTENDANCE_QR_ACCEPT'
        WHEN 4 THEN 'EVIDENCE_APPROVE'
        ELSE        'APPEAL_DECIDED'
    END,
    CASE (n % 6)
        WHEN 0 THEN 'EVENT'
        WHEN 1 THEN 'REGISTRATION'
        WHEN 2 THEN 'REGISTRATION'
        WHEN 3 THEN 'ATTENDANCE'
        WHEN 4 THEN 'ATTENDANCE_EVIDENCE'
        ELSE        'APPEAL'
    END,
    'a2001000-0000-4000-8000-' || lpad((((n - 1) % 45) + 1)::text, 12, '0'),
    'SUCCESS',
    NULL,
    jsonb_build_object('seed', 'qe85', 'seq', n),
    'qa-seed-req-' || lpad(n::text, 6, '0')
FROM generate_series(1, 2000) AS n
CROSS JOIN base_actors ba
ON CONFLICT (id) DO NOTHING;

COMMIT;
