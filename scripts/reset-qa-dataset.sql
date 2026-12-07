-- =============================================================================
-- QNU-Events Sprint 2 QA Seed Dataset — V2-Safe Reset Script (PostgreSQL 17)
-- =============================================================================
-- Parent Story : QE-85 (Subsumed QE-27)
-- Guarantees   :
--   1. Deletes QA-seeded records (namespace a200xxxx-...) across ALL V1 + V2
--      tables in strict reverse FK order.
--   2. NEVER updates or deletes audit_logs (respects trg_audit_logs_immutable).
--   3. Guards DELETE FROM app_user / user_role with:
--        AND id NOT IN (SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL)
--      so any QA user that later interacted with APIs and wrote audit_logs is
--      never broken by FK violation.
--   4. Preserves all DemoDataSeeder baseline accounts (owner01, owner02,
--      sv001..sv003, admin01, cvht01), baseline classes (K49CNTT1, K49CNTT2),
--      Bruno fixtures (bruno_*), and JMeter perf_* data untouched.
-- Usage        :
--   docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U qnu_events -d qnu_events < scripts/reset-qa-dataset.sql
-- =============================================================================

BEGIN;

-- 1. Notifications & Outbox
DELETE FROM notifications
WHERE id::text LIKE 'a200%'
   OR user_id::text LIKE 'a200%';

DELETE FROM outbox_events
WHERE id::text LIKE 'a200%';

-- 2. Student Restrictions (references appeals, events, app_user)
DELETE FROM student_restrictions
WHERE id::text LIKE 'a200%'
   OR student_id::text LIKE 'a200%'
   OR source_event_id::text LIKE 'a200%'
   OR source_event_id IN (SELECT id FROM events WHERE owner_id::text LIKE 'a200%')
   OR paused_by_appeal_id::text LIKE 'a200%'
   OR lifted_by::text LIKE 'a200%';

-- 3. Appeals (self-FK parent_appeal_id + references attendances, events, app_user)
UPDATE appeals
SET parent_appeal_id = NULL
WHERE id::text LIKE 'a200%'
   OR parent_appeal_id::text LIKE 'a200%'
   OR event_id::text LIKE 'a200%'
   OR event_id IN (SELECT id FROM events WHERE owner_id::text LIKE 'a200%')
   OR student_id::text LIKE 'a200%';

DELETE FROM appeals
WHERE id::text LIKE 'a200%'
   OR event_id::text LIKE 'a200%'
   OR event_id IN (SELECT id FROM events WHERE owner_id::text LIKE 'a200%')
   OR student_id::text LIKE 'a200%'
   OR decided_by::text LIKE 'a200%';

-- 4. Attendance Evidences, Attempts & Attendances
DELETE FROM attendance_evidences
WHERE id::text LIKE 'a200%'
   OR event_id::text LIKE 'a200%'
   OR event_id IN (SELECT id FROM events WHERE owner_id::text LIKE 'a200%')
   OR student_id::text LIKE 'a200%'
   OR submitted_by::text LIKE 'a200%'
   OR reviewed_by::text LIKE 'a200%';

DELETE FROM attendance_attempts
WHERE id::text LIKE 'a200%'
   OR event_id::text LIKE 'a200%'
   OR event_id IN (SELECT id FROM events WHERE owner_id::text LIKE 'a200%')
   OR student_id::text LIKE 'a200%';

DELETE FROM attendances
WHERE id::text LIKE 'a200%'
   OR event_id::text LIKE 'a200%'
   OR event_id IN (SELECT id FROM events WHERE owner_id::text LIKE 'a200%')
   OR student_id::text LIKE 'a200%';

-- 5. Registrations, Event Pools, Event Audience & Events
DELETE FROM registrations
WHERE id::text LIKE 'a200%'
   OR event_id::text LIKE 'a200%'
   OR event_id IN (SELECT id FROM events WHERE owner_id::text LIKE 'a200%')
   OR student_id::text LIKE 'a200%'
   OR pool_id::text LIKE 'a200%';

DELETE FROM event_pools
WHERE id::text LIKE 'a200%'
   OR event_id::text LIKE 'a200%'
   OR event_id IN (SELECT id FROM events WHERE owner_id::text LIKE 'a200%');

DELETE FROM event_audience
WHERE event_id::text LIKE 'a200%'
   OR event_id IN (SELECT id FROM events WHERE owner_id::text LIKE 'a200%')
   OR class_id::text LIKE 'a200%';

DELETE FROM events
WHERE id::text LIKE 'a200%'
   OR owner_id::text LIKE 'a200%';

-- 6. Class Assignments (BCS & CVHT — includes QA-created assignments for cvht01)
DELETE FROM bcs_class_assignment
WHERE id::text LIKE 'a200%'
   OR user_id::text LIKE 'a200%'
   OR class_id::text LIKE 'a200%'
   OR assigned_by::text LIKE 'a200%';

DELETE FROM advisor_class_assignment
WHERE id::text LIKE 'a200%'
   OR user_id::text LIKE 'a200%'
   OR class_id::text LIKE 'a200%'
   OR assigned_by::text LIKE 'a200%';

-- 7. Sessions, Credential Tokens, Student Profiles, Roles & QA Users
--    (Guarded against audit_logs.actor_id FK & trg_audit_logs_immutable)
DELETE FROM credential_tokens
WHERE user_id::text LIKE 'a200%';

DELETE FROM auth_session
WHERE user_id::text LIKE 'a200%';

DELETE FROM student_profile
WHERE user_id::text LIKE 'a200%';

DELETE FROM user_role
WHERE user_id::text LIKE 'a200%'
  AND user_id NOT IN (SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL)
  AND user_id NOT IN (SELECT owner_id FROM events)
  AND user_id NOT IN (SELECT published_by FROM events WHERE published_by IS NOT NULL)
  AND user_id NOT IN (SELECT cancelled_by FROM events WHERE cancelled_by IS NOT NULL);

DELETE FROM app_user
WHERE id::text LIKE 'a200%'
  AND login_id NOT IN ('owner01', 'owner02', 'sv001', 'sv002', 'sv003', 'admin01', 'cvht01')
  AND id NOT IN (SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL)
  AND id NOT IN (SELECT owner_id FROM events)
  AND id NOT IN (SELECT published_by FROM events WHERE published_by IS NOT NULL)
  AND id NOT IN (SELECT cancelled_by FROM events WHERE cancelled_by IS NOT NULL);

-- 8. Academic Catalogs (QA-namespaced classes, intake programs, and unreferenced QA specializations/departments)
DELETE FROM org_class
WHERE id::text LIKE 'a2000400-%'
  AND id NOT IN (SELECT class_id FROM app_user WHERE class_id IS NOT NULL)
  AND id NOT IN (SELECT class_id FROM event_audience)
  AND id NOT IN (SELECT class_id FROM bcs_class_assignment)
  AND id NOT IN (SELECT class_id FROM advisor_class_assignment);

DELETE FROM intake_program
WHERE id::text LIKE 'a2000300-%';

-- Remove QA-only child & parent specializations not referenced by remaining classes/intake programs
DELETE FROM org_specialization
WHERE id::text LIKE 'a2000200-%'
  AND parent_id IS NOT NULL
  AND id NOT IN (SELECT specialization_id FROM org_class WHERE specialization_id IS NOT NULL)
  AND id NOT IN (SELECT specialization_id FROM intake_program WHERE specialization_id IS NOT NULL);

DELETE FROM org_specialization
WHERE id::text LIKE 'a2000200-%'
  AND id NOT IN (SELECT parent_id FROM org_specialization WHERE parent_id IS NOT NULL)
  AND id NOT IN (SELECT specialization_id FROM org_class WHERE specialization_id IS NOT NULL)
  AND id NOT IN (SELECT specialization_id FROM intake_program WHERE specialization_id IS NOT NULL);

-- Keep canonical public QNU departments/specializations if still linked to K49CNTT1/K49CNTT2 or imported samples;
-- remove synthetic root department '000' only if no child departments remain.
DELETE FROM org_department
WHERE id = 'a2000100-0000-4000-8000-000000000000'::uuid
  AND id NOT IN (SELECT parent_id FROM org_department WHERE parent_id IS NOT NULL)
  AND id NOT IN (SELECT department_id FROM org_specialization WHERE department_id IS NOT NULL)
  AND id NOT IN (SELECT department_id FROM intake_program WHERE department_id IS NOT NULL)
  AND id NOT IN (SELECT department_id FROM org_class WHERE department_id IS NOT NULL)
  AND id NOT IN (SELECT unit_id FROM app_user WHERE unit_id IS NOT NULL);

COMMIT;

-- Post-reset verification summary
SELECT
    (SELECT COUNT(*) FROM app_user WHERE id::text LIKE 'a200%') AS remaining_qa_users,
    (SELECT COUNT(*) FROM events WHERE id::text LIKE 'a200%') AS remaining_qa_events,
    (SELECT COUNT(*) FROM registrations WHERE id::text LIKE 'a200%') AS remaining_qa_registrations,
    (SELECT COUNT(*) FROM app_user WHERE login_id IN ('owner01','owner02','sv001','sv002','sv003','admin01','cvht01')) AS preserved_demo_users,
    (SELECT COUNT(*) FROM org_class WHERE code IN ('K49CNTT1','K49CNTT2')) AS preserved_demo_classes;
