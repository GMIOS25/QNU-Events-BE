-- =============================================================================
-- QNU-Events Sprint 2 QA Seed Dataset — Verification & Invariant Assertions
-- =============================================================================
-- Parent Story : QE-85 (Subsumed QE-27, REQ-002..004)
-- Behavior     : Prints table-by-table counts and raises an SQL EXCEPTION
--                (non-zero psql exit with -v ON_ERROR_STOP=1) if ANY volume,
--                5-role coverage, DemoDataSeeder preservation, or business
--                invariant fails.
-- Usage        :
--   docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U qnu_events -d qnu_events < scripts/verify-qa-dataset.sql
-- =============================================================================

-- 1. Human-readable dataset summary table
SELECT category, metric, value
FROM (
    SELECT 1 AS ord, 'Catalog' AS category, 'org_department' AS metric, COUNT(*)::bigint AS value FROM org_department
    UNION ALL SELECT 2,  'Catalog', 'org_specialization', COUNT(*) FROM org_specialization
    UNION ALL SELECT 3,  'Catalog', 'intake_program', COUNT(*) FROM intake_program
    UNION ALL SELECT 4,  'Catalog', 'org_class', COUNT(*) FROM org_class
    UNION ALL SELECT 5,  'Users',   'qa_students_total (STUDENT role, a200%)', COUNT(DISTINCT u.id)
        FROM app_user u JOIN user_role ur ON ur.user_id = u.id
        WHERE u.id::text LIKE 'a200%' AND ur.role = 'STUDENT'
    UNION ALL SELECT 6,  'Users',   'qa_students_active_unrestricted (qa_sv_0001..3000)', COUNT(*)
        FROM app_user WHERE id::text LIKE 'a2000600-%' AND status = 'ACTIVE'
    UNION ALL SELECT 7,  'Users',   'qa_students_locked (a2000601%)', COUNT(*)
        FROM app_user WHERE id::text LIKE 'a2000601-%' AND status = 'LOCKED'
    UNION ALL SELECT 8,  'Users',   'qa_students_penalized (active restriction)', COUNT(DISTINCT student_id)
        FROM student_restrictions WHERE id::text LIKE 'a2007000-%' AND lifted_at IS NULL AND paused_by_appeal_id IS NULL AND banned_until > now()
    UNION ALL SELECT 9,  'Users',   'bcs_class_assignment (active)', COUNT(*) FROM bcs_class_assignment WHERE revoked_at IS NULL
    UNION ALL SELECT 10, 'Users',   'advisor_class_assignment (active)', COUNT(*) FROM advisor_class_assignment WHERE revoked_at IS NULL
    UNION ALL SELECT 11, 'Operational', 'events (QA)', COUNT(*) FROM events WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 12, 'Operational', 'event_audience (QA)', COUNT(*) FROM event_audience WHERE event_id::text LIKE 'a200%'
    UNION ALL SELECT 13, 'Operational', 'event_pools (QA)', COUNT(*) FROM event_pools WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 14, 'Operational', 'registrations (QA)', COUNT(*) FROM registrations WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 15, 'Operational', 'attendances (QA)', COUNT(*) FROM attendances WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 16, 'Operational', 'attendance_attempts (QA)', COUNT(*) FROM attendance_attempts WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 17, 'Operational', 'attendance_evidences (QA)', COUNT(*) FROM attendance_evidences WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 18, 'Operational', 'appeals (QA)', COUNT(*) FROM appeals WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 19, 'Operational', 'student_restrictions (QA)', COUNT(*) FROM student_restrictions WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 20, 'Operational', 'notifications (QA)', COUNT(*) FROM notifications WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 21, 'Operational', 'outbox_events (QA)', COUNT(*) FROM outbox_events WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 22, 'Operational', 'audit_logs (QA)', COUNT(*) FROM audit_logs WHERE id::text LIKE 'a200%'
    UNION ALL SELECT 23, 'Total', 'TOTAL_QA_OPERATIONAL_RECORDS', (
        (SELECT COUNT(*) FROM events WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM event_audience WHERE event_id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM event_pools WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM registrations WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM attendances WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM attendance_attempts WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM attendance_evidences WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM appeals WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM student_restrictions WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM notifications WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM outbox_events WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM audit_logs WHERE id::text LIKE 'a200%')
    )
) t
ORDER BY ord;

-- 2. Strict Assertions (FAIL FAST via RAISE EXCEPTION on any violation)
DO $$
DECLARE
    v_qa_students            bigint;
    v_qa_active_3000         bigint;
    v_qa_locked              bigint;
    v_qa_active_restrictions bigint;
    v_total_operational      bigint;
    v_dept_cnt               bigint;
    v_spec_cnt               bigint;
    v_spec_child_cnt         bigint;
    v_intake_cnt             bigint;
    v_class_cnt              bigint;
    v_demo_users             bigint;
    v_demo_classes           bigint;
    v_missing_roles          text;
    v_bcs01_ok               boolean;
    v_bcs_only_ok            boolean;
    v_cvht01_ok              boolean;
    v_cnt                    bigint;
BEGIN
    -- A. Catalog minimums (REQ-001)
    SELECT COUNT(*) INTO v_dept_cnt FROM org_department;
    SELECT COUNT(*) INTO v_spec_cnt FROM org_specialization;
    SELECT COUNT(*) INTO v_spec_child_cnt FROM org_specialization WHERE parent_id IS NOT NULL;
    SELECT COUNT(*) INTO v_intake_cnt FROM intake_program;
    SELECT COUNT(*) INTO v_class_cnt FROM org_class;

    IF v_dept_cnt < 13 THEN
        RAISE EXCEPTION 'FAIL [REQ-001]: org_department count % < 13 (expected root 000 + 12 faculties)', v_dept_cnt;
    END IF;
    IF v_spec_cnt < 20 OR v_spec_child_cnt < 1 THEN
        RAISE EXCEPTION 'FAIL [REQ-001]: org_specialization count=% (need >=20), child links=% (need >=1)', v_spec_cnt, v_spec_child_cnt;
    END IF;
    IF v_intake_cnt < 40 THEN
        RAISE EXCEPTION 'FAIL [REQ-001]: intake_program count % < 40', v_intake_cnt;
    END IF;
    IF v_class_cnt < 60 THEN
        RAISE EXCEPTION 'FAIL [REQ-001]: org_class count % < 60', v_class_cnt;
    END IF;

    -- B. Student & Operational Record Volumes (REQ-002)
    SELECT COUNT(DISTINCT u.id) INTO v_qa_students
    FROM app_user u JOIN user_role ur ON ur.user_id = u.id
    WHERE u.id::text LIKE 'a200%' AND ur.role = 'STUDENT';

    SELECT COUNT(*) INTO v_qa_active_3000
    FROM app_user
    WHERE id::text LIKE 'a2000600-%' AND status = 'ACTIVE';

    SELECT COUNT(*) INTO v_qa_locked
    FROM app_user
    WHERE id::text LIKE 'a2000601-%' AND status = 'LOCKED';

    SELECT COUNT(DISTINCT student_id) INTO v_qa_active_restrictions
    FROM student_restrictions
    WHERE id::text LIKE 'a2007000-%' AND lifted_at IS NULL AND paused_by_appeal_id IS NULL AND banned_until > now();

    IF v_qa_students < 3000 THEN
        RAISE EXCEPTION 'FAIL [REQ-002]: synthetic STUDENT count % < 3000', v_qa_students;
    END IF;
    IF v_qa_active_3000 < 3000 THEN
        RAISE EXCEPTION 'FAIL [REQ-002/005]: active unrestricted qa_sv_* count % < 3000', v_qa_active_3000;
    END IF;
    IF v_qa_locked < 50 THEN
        RAISE EXCEPTION 'FAIL [REQ-002]: synthetic LOCKED student count % < 50', v_qa_locked;
    END IF;
    IF v_qa_active_restrictions < 50 THEN
        RAISE EXCEPTION 'FAIL [REQ-002]: active student_restrictions count % < 50', v_qa_active_restrictions;
    END IF;

    v_total_operational :=
          (SELECT COUNT(*) FROM events WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM event_audience WHERE event_id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM event_pools WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM registrations WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM attendances WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM attendance_attempts WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM attendance_evidences WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM appeals WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM student_restrictions WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM notifications WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM outbox_events WHERE id::text LIKE 'a200%')
        + (SELECT COUNT(*) FROM audit_logs WHERE id::text LIKE 'a200%');

    IF v_total_operational < 30000 THEN
        RAISE EXCEPTION 'FAIL [REQ-002]: total QA operational records % < 30000', v_total_operational;
    END IF;

    -- C. All 5 Roles, Class Assignments & DemoDataSeeder Preservation (REQ-003)
    SELECT COUNT(*) INTO v_demo_users
    FROM app_user
    WHERE login_id IN ('owner01', 'owner02', 'sv001', 'sv002', 'sv003', 'admin01', 'cvht01');
    IF v_demo_users <> 7 THEN
        RAISE EXCEPTION 'FAIL [REQ-003]: DemoDataSeeder baseline users count % <> 7', v_demo_users;
    END IF;

    SELECT COUNT(*) INTO v_demo_classes
    FROM org_class
    WHERE code IN ('K49CNTT1', 'K49CNTT2');
    IF v_demo_classes <> 2 THEN
        RAISE EXCEPTION 'FAIL [REQ-003]: DemoDataSeeder baseline classes count % <> 2', v_demo_classes;
    END IF;

    SELECT string_agg(r_name, ', ') INTO v_missing_roles
    FROM unnest(ARRAY['STUDENT', 'CLASS_REPRESENTATIVE', 'EVENT_OWNER', 'CVHT', 'SYSTEM_ADMIN']) AS r_name
    WHERE NOT EXISTS (
        SELECT 1 FROM user_role ur
        JOIN app_user u ON u.id = ur.user_id
        WHERE ur.role = r_name AND u.status = 'ACTIVE'
    );
    IF v_missing_roles IS NOT NULL THEN
        RAISE EXCEPTION 'FAIL [REQ-003]: Missing ACTIVE users for roles: %', v_missing_roles;
    END IF;

    SELECT (
        EXISTS (SELECT 1 FROM app_user u JOIN user_role ur ON ur.user_id = u.id WHERE u.login_id = 'bcs01' AND ur.role = 'STUDENT')
        AND EXISTS (SELECT 1 FROM app_user u JOIN user_role ur ON ur.user_id = u.id WHERE u.login_id = 'bcs01' AND ur.role = 'CLASS_REPRESENTATIVE')
        AND EXISTS (SELECT 1 FROM app_user u JOIN bcs_class_assignment bca ON bca.user_id = u.id WHERE u.login_id = 'bcs01' AND bca.revoked_at IS NULL)
    ) INTO v_bcs01_ok;
    IF NOT v_bcs01_ok THEN
        RAISE EXCEPTION 'FAIL [REQ-003]: bcs01 must hold dual roles [STUDENT, CLASS_REPRESENTATIVE] + active bcs_class_assignment';
    END IF;

    SELECT (
        EXISTS (SELECT 1 FROM app_user u JOIN user_role ur ON ur.user_id = u.id WHERE u.login_id = 'qa_bcs_only01' AND ur.role = 'CLASS_REPRESENTATIVE')
        AND NOT EXISTS (SELECT 1 FROM app_user u JOIN user_role ur ON ur.user_id = u.id WHERE u.login_id = 'qa_bcs_only01' AND ur.role = 'STUDENT')
        AND EXISTS (SELECT 1 FROM app_user u JOIN bcs_class_assignment bca ON bca.user_id = u.id WHERE u.login_id = 'qa_bcs_only01' AND bca.revoked_at IS NULL)
    ) INTO v_bcs_only_ok;
    IF NOT v_bcs_only_ok THEN
        RAISE EXCEPTION 'FAIL [REQ-003]: qa_bcs_only01 must hold ONLY CLASS_REPRESENTATIVE (no STUDENT) + active bcs_class_assignment';
    END IF;

    SELECT EXISTS (
        SELECT 1 FROM app_user u
        JOIN advisor_class_assignment aca ON aca.user_id = u.id
        WHERE u.login_id = 'cvht01' AND aca.revoked_at IS NULL
    ) INTO v_cvht01_ok;
    IF NOT v_cvht01_ok THEN
        RAISE EXCEPTION 'FAIL [REQ-003]: DemoDataSeeder cvht01 missing active advisor_class_assignment';
    END IF;

    -- D. Strict Business Invariants (REQ-004)

    -- INV-1: events.registered_count == COUNT(REGISTERED registrations) and <= quota_total
    SELECT COUNT(*) INTO v_cnt
    FROM events e
    LEFT JOIN (
        SELECT event_id, COUNT(*)::int AS actual_reg
        FROM registrations
        WHERE status = 'REGISTERED'
        GROUP BY event_id
    ) r ON r.event_id = e.id
    WHERE e.registered_count <> COALESCE(r.actual_reg, 0)
       OR e.registered_count > e.quota_total
       OR e.registered_count < 0;
    IF v_cnt > 0 THEN
        RAISE EXCEPTION 'FAIL [INV-REG-01]: % events have registered_count mismatch or overbooking', v_cnt;
    END IF;

    -- INV-2: event_pools.used == COUNT(REGISTERED registrations in pool) and 0 <= used <= capacity
    SELECT COUNT(*) INTO v_cnt
    FROM event_pools p
    LEFT JOIN (
        SELECT pool_id, COUNT(*)::int AS actual_used
        FROM registrations
        WHERE status = 'REGISTERED' AND pool_id IS NOT NULL
        GROUP BY pool_id
    ) r ON r.pool_id = p.id
    WHERE p.used <> COALESCE(r.actual_used, 0)
       OR p.used > p.capacity
       OR p.used < 0;
    IF v_cnt > 0 THEN
        RAISE EXCEPTION 'FAIL [INV-POOL-01]: % event_pools have used count mismatch or overflow', v_cnt;
    END IF;

    -- INV-3: SUM(pool.capacity) <= events.quota_total (Quota Rule N2)
    SELECT COUNT(*) INTO v_cnt
    FROM events e
    JOIN (
        SELECT event_id, SUM(capacity) AS sum_cap
        FROM event_pools
        GROUP BY event_id
    ) p ON p.event_id = e.id
    WHERE p.sum_cap > e.quota_total;
    IF v_cnt > 0 THEN
        RAISE EXCEPTION 'FAIL [INV-POOL-02]: % events have SUM(pool.capacity) > quota_total', v_cnt;
    END IF;

    -- INV-4: 0 duplicate active registrations per (event_id, student_id)
    SELECT COUNT(*) INTO v_cnt
    FROM (
        SELECT event_id, student_id
        FROM registrations
        WHERE status IN ('REGISTERED', 'WAITING_LIST')
        GROUP BY event_id, student_id
        HAVING COUNT(*) > 1
    ) dup;
    IF v_cnt > 0 THEN
        RAISE EXCEPTION 'FAIL [INV-REG-02]: % duplicate active registrations found', v_cnt;
    END IF;

    -- INV-5: 0 duplicate ACCEPTED attendances per (event_id, student_id)
    SELECT COUNT(*) INTO v_cnt
    FROM (
        SELECT event_id, student_id
        FROM attendances
        WHERE status = 'ACCEPTED'
        GROUP BY event_id, student_id
        HAVING COUNT(*) > 1
    ) dup;
    IF v_cnt > 0 THEN
        RAISE EXCEPTION 'FAIL [INV-ATT-01]: % duplicate ACCEPTED attendances found', v_cnt;
    END IF;

    -- INV-6: attendance_evidences valid size (< 5 MiB) & flat safe storage_key
    SELECT COUNT(*) INTO v_cnt
    FROM attendance_evidences
    WHERE file_size_bytes <= 0
       OR file_size_bytes >= 5242880
       OR storage_key !~ '^[a-zA-Z0-9._-]+$';
    IF v_cnt > 0 THEN
        RAISE EXCEPTION 'FAIL [INV-EVD-01]: % attendance_evidences have invalid file size or unsafe storage_key', v_cnt;
    END IF;

    -- INV-7: appeals role routing (R1 non-waiver -> CVHT; R2 or NO_SHOW_WAIVER -> EVENT_OWNER)
    SELECT COUNT(*) INTO v_cnt
    FROM appeals
    WHERE (round = 1 AND category <> 'NO_SHOW_WAIVER' AND assigned_role <> 'CVHT')
       OR ((round = 2 OR category = 'NO_SHOW_WAIVER') AND assigned_role <> 'EVENT_OWNER')
       OR (round = 2 AND parent_appeal_id IS NULL);
    IF v_cnt > 0 THEN
        RAISE EXCEPTION 'FAIL [INV-APP-01]: % appeals violate round/category assigned_role routing', v_cnt;
    END IF;

    -- INV-8: QA-seeded audit_logs NEVER reference disposable qa_* actor IDs (reset safety)
    SELECT COUNT(*) INTO v_cnt
    FROM audit_logs
    WHERE id::text LIKE 'a200%'
      AND actor_id::text LIKE 'a200%';
    IF v_cnt > 0 THEN
        RAISE EXCEPTION 'FAIL [INV-AUD-01]: % QA audit_logs reference disposable a200* actor_id (would block reset)', v_cnt;
    END IF;

    -- INV-9: QA-seeded outbox_events are never left PENDING
    SELECT COUNT(*) INTO v_cnt
    FROM outbox_events
    WHERE id::text LIKE 'a200%'
      AND status = 'PENDING';
    IF v_cnt > 0 THEN
        RAISE EXCEPTION 'FAIL [INV-OUT-01]: % QA outbox_events left PENDING', v_cnt;
    END IF;

    RAISE NOTICE 'PASS: QA dataset verified (% synthetic students, % operational records, 5/5 roles, 0 invariant violations).',
        v_qa_students, v_total_operational;
END $$;
