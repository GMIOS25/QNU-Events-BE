# Pre-Sprint 2 4-Axis Alignment Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` (inline execution) or `superpowers:subagent-driven-development` to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Synchronize Jira Board 4 (`Story + Subtask + Bug`), upgrade `QNU_Event_SRS.docx` to `v1.2` + align all project Markdown docs, and ship Agent `A0`'s Sprint 2 foundation (`V2__sprint2_core_extensions.sql`, `outbox/` + `notification/`, `EvidenceStoragePort`, `ErrorCode`, and P0 BE/FE fixes) cleanly onto `develop` branches before Sprint 2 feature development resumes.

**Architecture:** Sequential 3-track delivery per Design Approach 1: **(Track A)** re-baseline Jira Board 4 via `twg` CLI so newly minted Jira keys (`QE-101+`) govern branch/commit naming (`R3`/`R4`); **(Track B)** PR 1 updates `QNU_Event_SRS.docx` (`v1.2`) and all Markdown specs/contracts/test matrices; **(Track C)** PR 2 lands immutable `V2__sprint2_core_extensions.sql` (`R6`), `Outbox` → `notifications` + `/api/v1/me/notifications`, `EvidenceStoragePort`, `ErrorCode`, and P0 BE/FE fixes verified end-to-end by full integration/unit/lint/build suites.

**Tech Stack:** Atlassian TWG CLI, Python `python-docx 1.2.0`, Java 21 / Spring Boot 4.1.2 / Flyway / PostgreSQL / JUnit 5, React 19 / TypeScript / Vite / Vitest / Oxlint.

**Spec:** [`docs/superpowers/specs/2026-11-30-pre-sprint2-alignment-design.md`](../specs/2026-11-30-pre-sprint2-alignment-design.md)

---

## Global Constraints
- **`R1`–`R12` (`AGENTS.md`):** Zero fabricated evidence (`R1`); zero weakened/disabled assertions or `-DskipTests` (`R2`); 1 branch = 1 Jira key via `chore/QE-xx-*` / `feature/QE-xx-*` PR to `develop` (`R3`, `R4`); verify before commit (`R5`); `V1__sprint1_core_schema.sql` immutable and only `A0` creates `V2__sprint2_core_extensions.sql` (`R6`); secrets via env only (`R7`); respect module boundaries (`R8`); server-authoritative (`R9`); Jira `help describe` → read → batch `<= 10` → verify → log `jira-change-log.md`, never delete (`R10`); assumptions logged in `decisions.md` (`R11`).
- **`events.title`:** Contract `3–255` chars; PR 2 touches ONLY `V2` `varchar(255)` and `Event.java` `@Column(length = 255)` (`EventUpsert`, `EventFormPage`, `08-TC-EVT-007` stay `200` until A1 `QE-12`).
- **`OPEN_ATT` / `CLOSE_ATT` / `AUTO_ATT` (`UC008`):** Bounded strictly inside `[attendanceOpenAt, attendanceCloseAt]` (`attendance_manual_state ∈ {'AUTO','OPEN','CLOSED'}`); `attendanceCloseAt + 24h` anchor never shifts.
- **`NO_SHOW_WAIVER` (`UC022`–`UC024`):** Direct 1-round route (`round = 1, assigned_role = 'EVENT_OWNER'`, no `CVHT`, no R2 escalation). Attendance-proof categories go `CVHT` (`R1`, auto-lifting `student_restrictions` on `ACCEPTED`) → `EVENT_OWNER` (`R2`).
- **Scope exclusions:** No `system_settings` table in `V2`; seed `8` exact rows in `activity_category` without DB FK on `events.activity_type`; preserve `app.seed.enabled: ${SEED_DEMO_DATA:true}` in `application-dev.yml`; preserve Sprint 1 (`Sprint 41`) Jira history.

## Review Focus
1. **Populated-DB Migration (`V1` + seeded data → `V2` + `ddl-auto: validate`):** Auto-generated `V1` `CHECK` constraint names (like `user_role_role_check`) or existing rows causing `V2` failure or Hibernate schema validation mismatch. *Pinned test:* Task 6 clean + V1-seeded Flyway integration verification.
2. **`OutboxPoller` Concurrency & Failure Isolation:** Two concurrent pollers double-processing an outbox row or a worker exception rolling back the caller's transaction / failing to retry to `DEAD_LETTER`. *Pinned test:* Task 7 `OutboxServiceIT` (`prop_skipLockedNoDoubleProcess`, `prop_handlerFailureMovesToRetryAndDeadLetterWithoutCallerRollback`).
3. **`LocalPrivateFsEvidenceStorage` Path Traversal & Escape:** Malicious keys containing `../`, `..\\`, URL-encoded dots, or symlinks escaping the private root. *Pinned test:* Task 8 `LocalPrivateFsEvidenceStorageTest` (`rejectsTraversalKeys`, `roundTripsPutGetExistsDelete`).
4. **`AttendanceService` Pool Exhaustion & Attempt Atomicity:** Calling `@Transactional(REQUIRES_NEW)` audit inside outer `checkInWithQr` DB TX under concurrency, or losing counted attempt row on `reject()`. *Pinned test:* Task 9 `AttendanceServicePoolIT` (`noNestedConnectionHoldAndRejectPersistsAttempt`).
5. **FE Auth `401` / Storage / Input `id` Edge Cases:** Login `401 INVALID_CREDENTIALS` wiping state, `"Lưu đăng nhập"` writing raw JWT to `localStorage`, `Field` changing `id` on keystrokes, `VITE_API_URL=/api/v1` doubling prefix. *Pinned tests:* Task 10 `client.test.ts`, `Field.test.tsx`, `AuthContext.test.tsx`.

---

## File Map Overview

| Track | Key Files Created / Modified |
|---|---|
| **Track A (Jira)** | Live Jira Board 4 (`Sprints 41–43`, `QE-1..106+`), `docs/scrum/jira-change-log.md` |
| **Track B (PR 1)** | `docs/spec/QNU_Event_SRS.docx`, `docs/decisions.md`, `docs/Design/{v2-schema-blueprint.md,erd.md,quota-rules.md}`, `docs/api/{error-codes.md,sprint1-contract.md,sprint2-contract.md}`, `QNU-Events-FE/docs/api/{error-codes.md,sprint1-contract.md,sprint2-contract.md}`, `AGENTS.md`, `README.md`, `docs/vibecoding/01..06`, `docs/architecture/*`, `docs/import-contract/*`, `docs/traceability-matrix.md`, `docs/test/*`, `docs/plan/*`, `docs/scrum/*`, `docs/backlog_solutions.md`, `docs/Test_Evidence/TEST_REPORT.md`, `docs/agent/sprint1-rescue-plan.md`, `docs/testcase/4.1..4.6.md` |
| **Track C (PR 2 BE)** | `src/main/resources/db/migration/V2__sprint2_core_extensions.sql`, `src/main/resources/{application.yml,application-dev.yml}`, `.env.example`, `event/Event.java`, `common/{ErrorCode.java,GlobalExceptionHandler.java}`, `outbox/*`, `notification/*`, `evidence/{EvidenceStoragePort.java,LocalPrivateFsEvidenceStorage.java}`, `config/SecurityConfiguration.java`, `auth/DemoDataSeeder.java`, `attendance/AttendanceService.java`, `src/test/**/{OutboxServiceIT,NotificationIT,LocalPrivateFsEvidenceStorageTest,ErrorCodeTest,SharedKernelSecurityIT,AttendanceServicePoolIT}.java` |
| **Track C (PR 2 FE)** | Delete `pnpm-lock.yaml`, `src/components/Field.tsx`, `src/api/client.ts`, `src/features/auth/{AuthContext.tsx,LoginPage.tsx}`, `src/test/{Field.test.tsx,client.test.ts,AuthContext.test.tsx}` |

---

## Track A — Jira Board 4 Re-baseline (`R10`)

### Task 1: Close Sprint 41 & Inspect TWG Subtask/Link Primitives

**Files:**
- Modify: Jira Sprint `41`, `QE-95`
- Record: `docs/scrum/jira-change-log.md`

**Interfaces:**
- Produces: Sprint `41` in state `closed` with `42/42 Done` items; verified TWG command syntax for links, subtasks, type conversion, archive.

- [ ] **Step 1: Run mandatory `twg help describe` checks (`R10`) and test TWG surface capabilities**
  - Commands:
    - `twg help jira sprint`
    - `twg help jira workitem`
    - `twg jira workitem link-types --site tranthanhcuongit.atlassian.net`
    - `twg jira workitem types --space QE --site tranthanhcuongit.atlassian.net`
  - Expected: Shows exact flags for `sprint complete`, `workitem unlink`, `workitem archive`, and confirms exact `Subtask` & `Story` type names + `"Blocks"` link type name.

- [ ] **Step 2: Attach `QE-95` to Sprint 41, log prior 14 bug closures + `QE-95`, and Complete Sprint 41**
  - Command:
    - Read `QE-95` current sprint (`twg jira workitem get QE-95 --site tranthanhcuongit.atlassian.net`).
    - Update `QE-95` `--sprint 41` (`R10` single-item batch), re-read `QE-95` to verify.
    - Complete Sprint `41` (`twg jira sprint complete --board-id 4 --id 41 --site tranthanhcuongit.atlassian.net`), verify via `twg jira sprint get` / board sprint list that ONLY Sprint `42` (`Sprint 2`) is `active` and `41` is `closed`.

- [ ] **Step 3: Verify Sprint 41 untouched items rule (`19 Tasks + 8 Stories + 15 Bugs = 42 Done`)**
  - Command: Run `twg jira workitem query --jql "project = QE AND sprint = 41 ORDER BY key ASC" --site tranthanhcuongit.atlassian.net` and confirm `total == 42` and all `status == Done`.

---

### Task 2: Re-baseline Sprint 2–3 PBIs (`Story + Subtask + Bug`), Assignees, Links & Enablers

**Files:**
- Modify: Live Jira `QE` Backlog (`Sprint 42`, `Sprint 43`, Backlog items)
- Output to Track B/C: Exact created keys for `NEW-A0-01`, `NEW-A1-01`, `NEW-A1-02`, `NEW-A2-01`, `NEW-A1-03`

**Interfaces:**
- Produces: Created Jira key for `NEW-A0-01` (used as `[QE-xxx]` for PR 1 & PR 2 branches/commits unless sub-keys assigned cleanly); `0` level-0 `Task` items remaining in `Sprint 42`, `Sprint 43`, or `Backlog`.

- [ ] **Step 1: Create the 5 new Stories (`NEW-A0-01`, `NEW-A1-01`, `NEW-A1-02`, `NEW-A2-01` in Sprint `42`; `NEW-A1-03` in Sprint `43`)**
  - Use `twg jira workitem create` (`--space QE --type Story --assignee <accountId> --parent <EpicKey> ...`), then batch-update `--sprint`, `--story-points`, `--due-date` (`<= 10` per batch per `R10`), and record exact minted `QE-101..105` keys.
  - Expected: All 5 Stories exist, assigned per Spec §4.2 (`A0` Trần Thanh Cường, `A1` Nguyễn Huy Hoàng, `A2` Khánh Dương Nguyễn), with `As a / I want / So that` + AC descriptions matching `SRS v1.2`.

- [ ] **Step 2: Fix Sprint allocation, Story Points, Assignees & `Task -> Story` upgrades (batches `<= 10`)**
  - Pull `QE-30` (Backlog → Sprint `42`, Due `2026-12-06`, A0).
  - Pull `QE-60` (Sprint `43` → Sprint `42`, Due `2026-12-06`, A4).
  - Move `QE-48` (Sprint `42` → Sprint `43`, Due `2026-12-20`, A4).
  - Fix Assignees per `AGENTS.md` §2: `QE-39`, `QE-40`, `QE-14` → `Khánh Dương Nguyễn (A2)`; `QE-78` → `Huỳnh Hữu Đan (A3)`.
  - Convert `Task → Story`: `QE-14`, `QE-23` (Sprint `43`, `3 SP`, A4), `QE-24` (`3 SP`), `QE-47`, `QE-48`, `QE-49`, `QE-85`, `QE-46`, `QE-51` (`QE-50` absorbed), `QE-84` (`QE-52` absorbed), `QE-10`. Adjust `QE-33` `SP: 8 → 5`.
  - Clean stale labels (`QE-81, 82, 83` remove `sprint-2`; `QE-85` remove `sprint-3`, add `sprint-2`) and update stale descriptions/ACs (`QE-7`, `QE-12`, `QE-19` remove video, `QE-32`, `QE-35`, `QE-55` rebase notice, `QE-58`, `QE-59`, `QE-60` `NO_SHOW_WAIVER`, `QE-74` QNU email rule).
  - Expected: Re-query verifies all types = `Story`, exact SPs (`Sprint 42 = 89 SP / 20 Stories`, `Sprint 43 = 78 SP / 18 Stories`), and exact Assignees.

- [ ] **Step 3: Create `Subtask` checklists (`[Docs]`, `[BE]`, `[FE]`, `[QA]`) for every Sprint 2–3 Story & archive subsumed `Tasks` / `0 SP` umbrellas**
  - For technical Tasks (`QE-7 → QE-30`, `QE-9 → QE-33`, `QE-26 → QE-62`, `QE-27 & QE-53 → QE-85`, `QE-50 → QE-51`, `QE-52 → QE-84`): attempt `update --type Subtask --parent <Story>`; if Jira rejects hierarchy move `0 -> -1`, create equivalent `Subtask` under `<Story>` referencing original key and `archive` old `Task` with cross-reference comment (`R10`).
  - Create standard role Subtasks (`[BE]`, `[FE]`, `[QA]` / spec-defined subtasks) under every remaining Story in Sprint `42` & `43` in batches `<= 10`.
  - Fix links: `unlink` `QE-10 --blocks--> QE-53` and `unlink` umbrella blocks (`QE-18 -> QE-22`, `QE-6 -> QE-11`, `QE-8 -> QE-13`, `QE-23 -> QE-61` if broken); re-wire forward dependency links per Spec §4.3 (`NEW-A0-01` blocks Sprint 2 Stories; `NEW-A1-02` blocks `QE-43, QE-60`; `NEW-A2-01` blocks `QE-62`; `QE-85` blocks `QE-46, QE-10`; `QE-48` blocks `QE-47`; etc.).
  - `archive` redundant `SP=0` umbrellas (`QE-11, 13, 16, 17, 18, 21, 22, 34`) after adding summary archival comments.
  - Expected: JQL `project = QE AND issuetype = Task AND (sprint in (42, 43) OR sprint is EMPTY)` returns **`0` issues**; every Sprint 2–3 Story has `Subtask` items > 0.

---

## Track B — PR 1: `QNU_Event_SRS.docx` (v1.2) & Complete Docs Alignment (`chore/<NEW-A0-01>-srs-v1-2-and-docs-alignment`)

> **Isolation:** Create branch `chore/<NEW-A0-01>-srs-v1-2-and-docs-alignment` from `develop` in BOTH `QNU-Events-BE` and `QNU-Events-FE` (mirror contract branch).

### Task 3: Upgrade `QNU_Event_SRS.docx` to `v1.2` Preserving All UML Diagrams

**Files:**
- Modify: `docs/spec/QNU_Event_SRS.docx`
- Reference: Spec §5.1

**Interfaces:**
- Produces: `QNU_Event_SRS.docx` v1.2 with zero `<Describe the ...>` placeholders and zero internal contradictions.

- [ ] **Step 1: Verify automated docx inspection & image-preservation check script**
  - Run a read-only Python check counting paragraphs, tables, and embedded `word/media/*` image entries inside `docs/spec/QNU_Event_SRS.docx` before editing.
  - Expected: Exact baseline media file list (e.g. `uml/*` embedded images) recorded so post-edit validation proves `0` lost images.

- [ ] **Step 2: Apply targeted XML/run-preserving edits via `python-docx`**
  - Update version table/header to `v1.2 (30/11/2026)`.
  - Replace the 4 `<Describe the ...>` placeholders under *External Interface Requirements* with exact Vietnamese specs from Spec §5.1.2.
  - Patch `UC004` (`title 3–255`), `UC008` (`OPEN_REG/CLOSE_REG/OPEN_ATT/CLOSE_ATT/AUTO_ATT`, bounded `[attendanceOpenAt, attendanceCloseAt]`), `UC011` (Precondition aligned with Step `3a.1` Waiting List exempt 12h), `UC014` (`student_restrictions`, `events.noshow_processed`), `UC015` (`POST /api/v1/events/{id}/attendance/qr`, `qr1` without `random_nonce`, integer-sec `<= graceSeconds`, `409 ATTEMPT_LIMIT_REACHED`), `UC016` (`POST /api/v1/events/{id}/attendance/gps`, `checkin_distance_meters`, drop `isMocked`, `accuracy > 100.0m`, `events` GPS columns), `UC017` (`NOW >= attendance_open_at AND NOW <= COALESCE(evidence_deadline, attendance_close_at + 24h) AND PUBLISHED`, JPEG/PNG `< 5 MB`, no video), `UC019` (`POST /api/v1/events/{id}/attendance/offline-sync`, IndexedDB per `userId`, SHA-256 integrity note), `UC020` (`/api/v1/review/evidences`, `bcs_class_assignment`), `UC022–024` (`NO_SHOW_WAIVER` bypasses `CVHT` directly to `EVENT_OWNER` `round = 1`; attendance-proof R1 auto-lifts `student_restrictions`), `UC025`/`UC001` (`<ten-khong-dau><student_code>@st.qnu.edu.vn` + `QnuEmail` override vs `personal_email`).

- [ ] **Step 3: Validate `QNU_Event_SRS.docx` v1.2 integrity**
  - Re-extract full text with Python to scratch markdown and check:
    1. All `word/media/*` image entries preserved identically.
    2. `rg` / `Select-String` returns `0` hits for `<Describe the`, `sync-offline`, `StudentPenalties`, `EventQuotas`, `EventAttendanceConfigs`, `ClassCommittees`, `isMocked`, `SQLite`.
  - Expected: Clean pass; commit `docs(spec): upgrade SRS to v1.2 resolving contradictions and interface gaps [<NEW-A0-01>]`.

---

### Task 4: Synchronize Core Contracts, Schema Blueprint, Decisions & Governance (`BE` + `FE` Mirror)

**Files:**
- Modify: `docs/decisions.md`, `docs/Design/v2-schema-blueprint.md`, `docs/Design/erd.md`, `docs/Design/quota-rules.md`, `docs/api/error-codes.md`, `docs/api/sprint1-contract.md`, `AGENTS.md`, `docs/scrum/jira-change-log.md`
- Create: `docs/api/sprint2-contract.md`
- Mirror to FE: `c:\Workspaces\QNU-Events-FE\docs\api\{error-codes.md,sprint1-contract.md,sprint2-contract.md}`

**Interfaces:**
- Consumes: Real Jira keys minted in Task 2.
- Produces: Frozen `sprint2-contract.md`, frozen `v2-schema-blueprint.md` (with `appeals.assigned_role`, 8 `activity_category` seeds, no `system_settings`), updated `error-codes.md` (+ `GPS_NOT_CONFIGURED`), `AGENTS.md` §2 (`notification/` under `A0`) & §3 (remove `spotless:check`).

- [ ] **Step 1: Update `decisions.md`, `v2-schema-blueprint.md`, `erd.md`, `quota-rules.md`**
  - Update `A-EVT-04`, add `A-EVT-05`, `A-DATA-01`, `A-REV-02`, approve `A-QE55-01..04`, refine `A-05` & `A-REV-01`.
  - Sync `v2-schema-blueprint.md` 1-to-1 with Spec §6.1 (`org_department`/`org_specialization`/`intake_program`/`student_profile` import columns, `credential_tokens`, `activity_category` 8 seeded rows, `events` new columns + `title varchar(255)` + `attendance_manual_state`, `attendances.checkin_distance_meters`, `appeals.assigned_role` + `CHECK`s, `notifications`, remove `system_settings` & `GAP`s).
  - Fix `quota-rules.md:50-55` Rule A3 example + `WAITLIST_PROMOTED`.

- [ ] **Step 2: Update `error-codes.md`, `sprint1-contract.md`, create `sprint2-contract.md`, and mirror to FE**
  - Add `409 GPS_NOT_CONFIGURED` to `error-codes.md`.
  - Update `sprint1-contract.md` (`loginId`/`studentCode` in `/auth/login`, `status == PUBLISHED` in openness booleans, widened `HistoryItem` compatible with FE `types.ts`).
  - Write `docs/api/sprint2-contract.md` freezing exact HTTP methods, paths, request/response JSON shapes, headers (`Idempotency-Key`), and error codes for `PATCH /events/{id}/state`, `POST /events/{id}/cancel`, `GET /activity-categories`, `GET/PATCH /me/notifications*`, GPS, Evidence/Proxy, BCS review (`/review/evidences/*`), Appeals (`assigned_role`, `NO_SHOW_WAIVER`), Restrictions, Pools/Cancel, Offline Sync (`/events/{id}/attendance/offline-sync`), Imports.
  - Copy exact `docs/api/*` updates into `QNU-Events-FE/docs/api/`.

- [ ] **Step 3: Update `AGENTS.md` and append Jira Task 1–2 log to `docs/scrum/jira-change-log.md`**
  - Remove `spotless:check` from `AGENTS.md` §3; update §2 scope table (`notification/` under `A0`, `UC026` under `A2`, `UC005..007` & `BCS/CVHT assignment` under `A1`, `UC028/QE-23` under `A4`).
  - Commit PR 1 batch 1 on BE and FE contract sync commit on FE (`R4`).

---

### Task 5: Synchronize Remaining `docs/vibecoding/*`, Architecture, Import Contracts, QA Docs, Banners & Links

**Files:**
- Modify: `docs/vibecoding/{01..06}`, `docs/architecture/{auth-and-session-lifecycle.md,dynamic-qr-specification.md,mvp-architecture-and-boundaries.md,attendance-consistency-design.md}`, `docs/import-contract/{README.md,student-import-contract.md}`, `docs/traceability-matrix.md`, `docs/test/{business-state-transition-matrix.md,test-matrix-attendance-br-att.md,sprint1-test-execution-report.md}`, `docs/plan/TEST PLAN SPRINT 1.md`, `docs/scrum/{sprint1-scrum-ceremonies-and-dod.md,sprint1-demo-walkthrough.md}`, `docs/backlog_solutions.md`, `docs/Test_Evidence/TEST_REPORT.md`, `docs/agent/sprint1-rescue-plan.md`, `docs/testcase/4.1..4.6.md`, `README.md`

**Interfaces:**
- Consumes: Final Jira keys from Task 2 and frozen contracts from Task 4.
- Produces: Zero contradictory docs, unified Figma link `HX4313AoLQX4zNidDz2Ixo`, `0` broken relative markdown links.

- [ ] **Step 1: Update `docs/vibecoding/01..06` and `docs/architecture/*` & `docs/import-contract/*`**
  - Apply every exact fix in Spec §5.2.5–§5.2.6 (including `attendance_manual_state`, `/events/{id}/attendance/offline-sync`, `/me/notifications`, `activity_category` seeds, remove `system_settings`, QNU email formula + `QnuEmail` override, `CVHT` 403 list, `FILE_CORRUPTED`/`ROW_DUPLICATE_QNU_EMAIL`, `department_code varchar(30)`, actual BE test counts & FE current-state facts, `REQUIRED` attempt tx, past-tense fixed Sprint 1 bugs).

- [ ] **Step 2: Update QA matrices, RTM, Scrum §5, Execution Report, README & attach Historical Banners**
  - Align `traceability-matrix.md` to exact new Jira keys (`QE-1..105+`), actual test file/method names (`JMeterTest/plans/`, `6 test + 4 helper + 7 POM = 17` Selenium files), `README.md` (`SignedJWT`/`MACSigner`).
  - Restore `BR-ATT-01..06` definitions & remove `EVENT_CANCELLED` in `business-state-transition-matrix.md`; align integer-second QR grace boundary (`10k+13.999s` valid, `14.000s` `QR_EXPIRED`) in `test-matrix-attendance-br-att.md` and `TEST PLAN SPRINT 1.md` (+ `16` endpoints, Bruno/JMeter, `Page<HistoryItem>`, Figma `HX4313AoLQX4zNidDz2Ixo`).
  - Update `sprint1-test-execution-report.md` (`main` baseline counts & `15/15` bugs `Done`) and `sprint1-scrum-ceremonies-and-dod.md` §5.
  - Prepend Historical Snapshot Notice banner to `backlog_solutions.md` (remove trailing AI prompt line 200), `Test_Evidence/TEST_REPORT.md`, `sprint1-rescue-plan.md`, `sprint1-demo-walkthrough.md`, and `docs/testcase/4.1..4.6`.

- [ ] **Step 3: Run link & grep verification + BE/FE baseline verification and commit PR 1**
  - Verify `0` broken relative markdown links in `docs/`; verify `0` stale `jVs22zFVUQjDbYQ5d0pwmU` or `spotless:check` hits in active docs.
  - Commit PR 1 doc alignment on BE & FE (`R4`).

---

## Track C — PR 2: `V2` Schema + `A0` Infrastructure + P0 Fixes (`chore/<NEW-A0-01>-v2-infra-and-p0-fixes`)

> **Branching:** Cut BE branch `chore/<NEW-A0-01>-v2-infra-and-p0-fixes` from Track B branch (or from `develop` once PR 1 is merged) and FE branch `chore/<NEW-A0-01>-fe-p0-fixes` from `develop`.

### Task 6: `V2__sprint2_core_extensions.sql`, `Event.java` `length=255` & Flyway Validation

**Files:**
- Create: `src/main/resources/db/migration/V2__sprint2_core_extensions.sql`
- Modify: `src/main/java/vn/edu/qnu/events/event/Event.java:30`
- Test: `src/test/java/vn/edu/qnu/events/config/V2SchemaValidationIT.java`

**Interfaces:**
- Consumes: `V1__sprint1_core_schema.sql`, `v2-schema-blueprint.md` (Task 4).
- Produces: Immutable `V2__sprint2_core_extensions.sql` matching Hibernate `ddl-auto: validate` + seeded `activity_category` (8 rows) + `appeals.assigned_role` + `notifications` + `outbox_events`.

- [ ] **Step 1: Write failing integration test `V2SchemaValidationIT` checking V2 objects, `activity_category` 8 seeds, and `appeals`/`events` constraints**
  - Test asserts:
    - `SELECT count(*) FROM activity_category WHERE is_active = true` equals `8` (and exact 8 `code`s exist).
    - `events.title` `character_maximum_length` == `255`; inserting 255-char title at repository/JPA `Event` succeeds while `EventUpsert` validation stays untouched.
    - `user_role` accepts `'CVHT'`; `appeals` enforces `assigned_role IN ('CVHT','EVENT_OWNER')` & `category`/`status` checks; `system_settings` table does NOT exist.

- [ ] **Step 2: Run test to verify it fails (`FAIL` — V2 objects do not exist)**
  - Run: `.\mvnw.cmd -B -ntp failsafe:integration-test -Dit.test=V2SchemaValidationIT` (with `-Pintegration`).
  - Expected: FAIL (`relation "activity_category" does not exist` / missing columns).

- [ ] **Step 3: Author `V2__sprint2_core_extensions.sql` and update `Event.java` `@Column(nullable = false, length = 255)`**
  - Write clean PostgreSQL DDL matching Spec §6.1 verbatim (safely dropping V1 role check constraint dynamically via `DO $$` or standard constraint name so it passes on any existing `V1` DB, plus creating all tables, columns, CHECKs, partial/unique indexes, and seeding the exact 8 `activity_category` rows with `ON CONFLICT (code) DO NOTHING`).
  - Remember NOT to alter `EventUpsert.java` or `EventFormPage.tsx` (`max = 200` stays for `QE-12`).

- [ ] **Step 4: Run `V2SchemaValidationIT` AND test clean-DB Flyway migrate (`mvn -Pintegration` full IT suite including `DemoDataSeeder`)**
  - Run: `.\mvnw.cmd -B -ntp verify -Pintegration`
  - Expected: All Sprint 1 unit tests (`40`) + Sprint 1 ITs (`111`) + `V2SchemaValidationIT` PASS (0 errors, 0 skips — proving `06-TC-EVT-006`/`EventIT` still green AND `DemoDataSeeder`-populated DB upgrades cleanly!).
  - Also run a disposable clean-schema PostgreSQL test (`flyway.clean` on a throwaway schema or test DB if configured — never touch prod!) to confirm `V1` + `V2` runs cleanly from empty DB!

- [ ] **Step 5: Commit (`R4`)**
  - `git add src/main/resources/db/migration/V2__sprint2_core_extensions.sql src/main/java/vn/edu/qnu/events/event/Event.java src/test/java/vn/edu/qnu/events/config/V2SchemaValidationIT.java`
  - `git commit -m "feat(db): add V2 sprint2 core extensions migration [<NEW-A0-01>]"`

---

### Task 7: `ErrorCode` Catalog, `outbox/` (`OutboxPublisher` + `OutboxPoller`) & `notification/` (`GET/PATCH /api/v1/me/notifications`)

**Files:**
- Modify: `src/main/java/vn/edu/qnu/events/common/ErrorCode.java`, `src/main/java/vn/edu/qnu/events/config/SecurityConfiguration.java`
- Create: `src/main/java/vn/edu/qnu/events/outbox/{OutboxEvent.java,OutboxStatus.java,OutboxEventRepository.java,OutboxPublisher.java,OutboxEventHandler.java,OutboxPoller.java,package-info.java}`, `src/main/java/vn/edu/qnu/events/notification/{Notification.java,NotificationRepository.java,NotificationService.java,NotificationController.java,NotificationResponse.java,NotificationPageResponse.java,NotificationOutboxHandler.java,package-info.java}`
- Test: `src/test/java/vn/edu/qnu/events/common/ErrorCodeTest.java`, `src/test/java/vn/edu/qnu/events/outbox/OutboxServiceIT.java`, `src/test/java/vn/edu/qnu/events/notification/NotificationIT.java`

**Interfaces:**
- Produces:
  - `ErrorCode` values matching `error-codes.md` + `GPS_NOT_CONFIGURED(HttpStatus.CONFLICT, ...)`
  - `OutboxPublisher.publish(String eventType, Map<String, Object> payload): UUID`
  - `interface OutboxEventHandler { Set<String> supportedEventTypes(); void handle(OutboxEvent event); }`
  - `GET /api/v1/me/notifications?unreadOnly&page&size` → `{items/page, unreadCount}`; `PATCH /api/v1/me/notifications/{id}/read`; `PATCH /api/v1/me/notifications/read-all` (permitted for `authenticated()` in `SecurityConfiguration`).

- [ ] **Step 1: Write failing tests `ErrorCodeTest`, `OutboxServiceIT`, and `NotificationIT`**
  - `ErrorCodeTest`: asserts exact HTTP status and non-blank message for every enum constant (`SESSION_EXPIRED 401`, `STUDENT_PENALIZED 403`, `OAUTH_* 403`, `CANCELLATION_CUTOFF_PASSED 409`, `GPS_NOT_CONFIGURED 409`, `GPS_OUT_OF_RANGE 422`, `INVALID_EVIDENCE_FILE 422`, `OFFLINE_SYNC_WINDOW_EXPIRED 422`).
  - `OutboxServiceIT`:
    - Publishing `NOTIFY_EVENT_CANCELLED` inside a committed TX then running `OutboxPoller.pollOnce()` inserts row in `notifications` and marks outbox `PROCESSED`.
    - Throwing handler failure retries with backoff until `DEAD_LETTER` WITHOUT rolling back committed business data; concurrent 2-thread `pollOnce()` processes each outbox row at most once (`SKIP LOCKED`).
  - `NotificationIT`:
    - Authenticated user queries `/api/v1/me/notifications` (`unreadCount` accurate), marks one read & marks all read; accessing another user's notification ID returns `404 NOT_FOUND`; unauthenticated returns `401`.

- [ ] **Step 2: Run tests to verify failure**
  - Expected: Compilation error / FAIL because `ErrorCode` constants, `outbox/*`, and `notification/*` don't exist yet.

- [ ] **Step 3: Implement `ErrorCode`, `outbox/*`, `notification/*`, and permit `/api/v1/me/notifications/**` for `.authenticated()` in `SecurityConfiguration`**
  - Enable `@EnableScheduling` in config if not already enabled (`OutboxPoller` scheduled with configurable delay, disabled or clean during deterministic ITs if property-controlled).
  - Write `OutboxEventRepository` native `FOR UPDATE SKIP LOCKED` batch claim query.
  - Keep functions concise, shallow nesting, uniform `NotificationOutboxHandler` mapping `NOTIFY_*` payload (`userId`, `title`, `body`, metadata) cleanly.

- [ ] **Step 4: Run `ErrorCodeTest`, `OutboxServiceIT`, `NotificationIT`, and full `verify -Pintegration`**
  - Expected: ALL PASS.

- [ ] **Step 5: Commit (`R4`)**
  - `git commit -m "feat(outbox,notification): implement outbox poller, notification handlers and error catalog [<NEW-A0-01>]"`

---

### Task 8: `EvidenceStoragePort`, `LocalPrivateFsEvidenceStorage` & Config Templates

**Files:**
- Modify: `src/main/resources/application.yml`, `.env.example`, `src/main/java/vn/edu/qnu/events/evidence/package-info.java`
- Create: `src/main/java/vn/edu/qnu/events/evidence/{EvidenceStoragePort.java,LocalPrivateFsEvidenceStorage.java,EvidenceStorageException.java}`
- Test: `src/test/java/vn/edu/qnu/events/evidence/LocalPrivateFsEvidenceStorageTest.java`

**Interfaces:**
- Produces: `EvidenceStoragePort` with `void put(String storageKey, byte[] content)`, `Optional<byte[]> get(String storageKey)`, `boolean exists(String storageKey)`, `boolean delete(String storageKey)`.

- [ ] **Step 1: Write failing `LocalPrivateFsEvidenceStorageTest`**
  - Tests:
    - `put/exists/get/delete` round-trip under `@TempDir`.
    - Rejects blank keys, `../escape`, `..\\escape`, `/abs/path`, or keys with `/` traversal via strict single/normalized UUID-safe validation.
    - Rejects symlink escaping root directory (if symlink creation succeeds on OS).

- [ ] **Step 2: Run test (`.\mvnw.cmd -B -ntp test -Dtest=LocalPrivateFsEvidenceStorageTest`) — Verify FAIL**

- [ ] **Step 3: Implement `EvidenceStoragePort`, `LocalPrivateFsEvidenceStorage`, and add env placeholders (`APP_STORAGE_EVIDENCE_DIR`, `APP_GOOGLE_ALLOWED_DOMAINS`, `OFFLINE_SYNC_MAX_WINDOW_HOURS`) in `application.yml` & `.env.example`**
  - Only dummy/dev placeholders in `.env.example` (`R7`). Enforce `normalize().startsWith(rootPath)` + strict key pattern `[a-zA-Z0-9._-]+`.

- [ ] **Step 4: Run `LocalPrivateFsEvidenceStorageTest` and full unit test suite — Verify PASS**

- [ ] **Step 5: Commit (`R4`)**
  - `git commit -m "feat(evidence): add EvidenceStoragePort and local private filesystem adapter [<NEW-A0-01>]"`

---

### Task 9: BE P0 Fixes (`AttendanceService` HikariCP, `SecurityConfiguration`, `GlobalExceptionHandler`, `DemoDataSeeder`)

**Files:**
- Modify: `src/main/java/vn/edu/qnu/events/attendance/AttendanceService.java`, `src/main/java/vn/edu/qnu/events/config/SecurityConfiguration.java`, `src/main/java/vn/edu/qnu/events/common/GlobalExceptionHandler.java`, `src/main/java/vn/edu/qnu/events/auth/DemoDataSeeder.java`, `src/main/resources/application-dev.yml`, `src/test/java/vn/edu/qnu/events/common/SharedKernelSecurityIT.java`
- Test: `src/test/java/vn/edu/qnu/events/attendance/AttendanceServicePoolIT.java` (+ new unit/IT cases in `SharedKernelSecurityIT`)

**Interfaces:**
- Consumes: Existing `AttendanceService`, `AuditService`, `RegistrationService` `TransactionTemplate` pattern.
- Produces: Production `SecurityConfiguration` with NO `/api/v1/test/**` matchers, explicit `SESSION_EXPIRED` `401` distinction, CORS tracing headers, `DataIntegrityViolationException` handling, and `AttendanceService` releasing DB connection before `auditService.record(...)`.

- [ ] **Step 1: Write failing tests reproducing each P0 gap (`RED`)**
  - `AttendanceServicePoolIT`: tests concurrent `checkInWithQr` under tight `maximum-pool-size = 2` (or spy/verification asserting `auditService.record` runs outside active Spring transaction synchronization!) AND asserts failed counted attempts commit (`attemptsRemaining` decreases) while `audit_logs` records cleanly.
  - `SharedKernelSecurityIT` (or dedicated test): asserts `GET /api/v1/events` with expired `AuthSession` returns `401` with `$.code == "SESSION_EXPIRED"`, CORS allows `X-Request-Id`/`X-Trace-Id`, AND once `/api/v1/test-*` matcher moves to `@TestConfiguration`, calling `/api/v1/test-nonexistent` returns `403` (default `denyAll` on unmapped routes, NOT permitted via `/api/v1/test/**`).
  - `GlobalExceptionHandler` test: `DataIntegrityViolationException` returns clean `409 VERSION_CONFLICT` / `400 VALIDATION_FAILED` JSON without SQL message leakage.

- [ ] **Step 2: Run new tests to verify failure (`FAIL`)**

- [ ] **Step 3: Implement minimal, exact fixes across BE P0 targets**
  - `AttendanceService`: refactor `checkInWithQr` / `processCheckIn` to execute lock + checks + save + attempt recording inside `transactionTemplate.execute(...)` returning `(CheckInResult, AuditPayload)` and calling `auditService.record(...)` AFTER `transactionTemplate.execute` returns! Also fix `Optional<Transaction>` null-safety cleanly.
  - `SecurityConfiguration`: remove `/api/v1/test/**`, `/api/v1/test-*` from `src/main`; move `/api/v1/test-*` matcher into `@TestConfiguration` `@Order(1)` bean inside `SharedKernelSecurityIT.java`; add `SESSION_EXPIRED` branch in `authenticationEntryPoint`; add `"X-Request-Id"`, `"X-Trace-Id"` to `corsConfigurationSource` `allowedHeaders`.
  - `GlobalExceptionHandler`: add `@ExceptionHandler(DataIntegrityViolationException.class)` returning `409` or `400` cleanly (`ApiError` envelope, no raw SQL exception text).
  - `DemoDataSeeder` & `application-dev.yml`: add `@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")` and `app.seed.enabled: ${SEED_DEMO_DATA:true}` in `application-dev.yml`.

- [ ] **Step 4: Run FULL BE verification (`.\mvnw.cmd -B -ntp verify -Pintegration`)**
  - Expected: 100% PASS (all unit + all integration tests, 0 failures, 0 skipped).

- [ ] **Step 5: Commit (`R4`)**
  - `git commit -m "fix(be): harden SecurityConfig, AttendanceService TX boundary and DemoDataSeeder flag [<NEW-A0-01>]"`

---

### Task 10: FE P0 Fixes & Workspace Hygiene (`QNU-Events-FE`)

**Files:**
- Delete: `c:\Workspaces\QNU-Events-FE\pnpm-lock.yaml`
- Modify: `c:\Workspaces\QNU-Events-FE\src\components\Field.tsx`, `c:\Workspaces\QNU-Events-FE\src\api\client.ts`, `c:\Workspaces\QNU-Events-FE\src\features\auth\AuthContext.tsx`, `c:\Workspaces\QNU-Events-FE\src\features\auth\LoginPage.tsx`, `c:\Workspaces\QNU-Events-FE\src\test\AuthContext.test.tsx`
- Create: `c:\Workspaces\QNU-Events-FE\src\test\Field.test.tsx`, `c:\Workspaces\QNU-Events-FE\src\test\client.test.ts`

**Interfaces:**
- Produces: Stable `Field` IDs (`React.useId()`), `client.ts` normalized `VITE_API_URL` + no false `clearSession` on `/auth/login` `401` + session termination reason propagation, `AuthContext` free of raw JWT `localStorage` persistence before `QE-30`.

- [ ] **Step 1: Delete untracked `pnpm-lock.yaml`**

- [ ] **Step 2: Write failing Vitest cases (`RED`)**
  - `Field.test.tsx`: renders `<Field label="Tiêu đề" value={val} onChange={...} />` without `id`/`name`, triggers re-renders with changing props, asserts `input.id === label.htmlFor` stays **identical** across re-renders (currently fails because `Math.random()` regenerates each render!).
  - `client.test.ts`:
    - asserts `POST /api/v1/auth/login` returning `401 INVALID_CREDENTIALS` throws `ApiErrorException` **without** invoking `onUnauthorizedHandler`.
    - asserts `GET /api/v1/events` returning `401 SESSION_REVOKED` / `SESSION_EXPIRED` passes reason code to handler (`onUnauthorizedHandler(errorData.code)`).
    - asserts `VITE_API_URL=/api/v1` + endpoint `/api/v1/events` resolves cleanly to `/api/v1/events` (NOT `/api/v1/api/v1/events`), and `VITE_API_URL=https://api.example.com/api/v1` + `/api/v1/events` resolves cleanly to `https://api.example.com/api/v1/events`.
  - `AuthContext.test.tsx`: asserts calling `login('sv001', 'Demo@12345', true)` stores token ONLY in `sessionStorage` and keeps `localStorage.getItem('qnu_events_access_token') === null`.

- [ ] **Step 3: Run targeted Vitest (`npx vitest run src/test/Field.test.tsx src/test/client.test.ts src/test/AuthContext.test.tsx`) — Verify FAIL**

- [ ] **Step 4: Implement minimal fixes in `Field.tsx`, `client.ts`, `AuthContext.tsx`, `LoginPage.tsx`**
  - `Field.tsx`: `const generatedId = React.useId(); const fieldId = id || props.name || generatedId;`
  - `client.ts`: normalize `import.meta.env.VITE_API_URL` cleanly (`resolveUrl(base, endpoint)`); suppress `onUnauthorizedHandler` when endpoint is `/auth/login`; pass `errorData.code` when calling `onUnauthorizedHandler`.
  - `AuthContext.tsx` & `LoginPage.tsx`: remove `localStorage` writes (keep `sessionStorage` + clear any legacy `localStorage` tokens), show explicit inline note beside/disabling `"Lưu đăng nhập"` awaiting Refresh Cookie (`QE-30`), and display session-expired/revoked message on `LoginPage` when navigated via `401` reason!

- [ ] **Step 5: Run full FE gate (`npm run lint && npm run typecheck && npm run test -- --run && npm run build`) & commit (`R4`, `R5`)**
  - Expected: `oxlint` 0 errors / 0 warnings, `tsc -b` PASS, Vitest ALL PASS, `vite build` PASS.

---

### Task 11: Final Fresh-Reviewer Gate, Jira Evidence Update & Branch Finish (`R5`, `R10`)

- [ ] **Step 1: Dispatch fresh `research` whole-branch code reviewer (`code-reviewer.md`) across BE & FE commits (`MERGE_BASE..HEAD`)**
  - Verify against **Global Constraints** and **Review Focus** items 1–5. Resolve any Critical/Important finding via TDD; record any deferred minors cleanly.

- [ ] **Step 2: Verify `.\mvnw.cmd -B -ntp verify -Pintegration` (BE) & `npm run lint && npm run typecheck && npm run test -- --run && npm run build` (FE) + FE `npm run e2e` if runnable**

- [ ] **Step 3: Confirm with user (`finishing-a-development-branch` / `executing-plans` stop rule) before pushing/creating PRs / closing the 4 stale draft PRs / syncing FE `main`↔`develop` / closing `NEW-A0-01` subtasks on Jira (`R10`)**

---

## Plan Self-Review Checklist
1. **Spec coverage:** Jira Sprint 41 closure (`QE-95`) -> Task 1; Jira `Story+Subtask+Bug` + Assignees + 5 new Stories + links + archive `SP=0` -> Task 2; `SRS.docx v1.2` -> Task 3; Core contracts/decisions/blueprint/`sprint2-contract`/FE mirror/`AGENTS.md`/`jira-change-log` -> Task 4; `vibecoding/*`, arch, import, QA matrices, banners, links -> Task 5; `V2` SQL (`events.title 255` + `Event.java` only, `appeals.assigned_role`, 8 `activity_category` seeds, no `system_settings`) -> Task 6; `ErrorCode` + `outbox/` + `notification/` -> Task 7; `EvidenceStoragePort` -> Task 8; BE P0 (`AttendanceService`, `SecurityConfiguration`, `GlobalExceptionHandler`, `DemoDataSeeder` + `application-dev.yml`) -> Task 9; FE P0 (`Field`, `client`, `AuthContext`/`LoginPage`, `pnpm-lock.yaml`, `main`/`develop` sync prep) -> Task 10; Whole-branch review + verification -> Task 11. Zero gaps.
2. **Type/Interface consistency:** `OutboxPublisher.publish`, `OutboxEventHandler`, `EvidenceStoragePort` (`put/get/exists/delete`), `NotificationController` (`/api/v1/me/notifications*`), `events.title` `length = 255` vs `EventUpsert` `200`, `activity_category` 8 codes match 1-to-1 across §4, §6, and Tasks 4–10.
3. **Proportion & Clarity:** Plan specifies interfaces, exact files, TDD steps, and exact edge-case assertions without pasting implementation transcripts.
