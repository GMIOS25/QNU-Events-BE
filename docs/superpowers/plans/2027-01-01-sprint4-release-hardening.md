# Sprint 4 — Release Hardening & Go-Live Implementation Plan

> **For agentic workers:** Execute via **Swarm parallel execution** (`workspace: "share"` per domain PR, 1 dedicated verifier reviewing diff/tests/`R1`–`R12` before every merge) following `AGENTS.md` `R1`–`R12`. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Close every remaining Sprint 1–3 release gate (`G6`, `G7/F6/F7`, `G9`, `X02`), fix confirmed BE↔FE bug drifts, harden FE Docker/CI + VPS (`ufw`, Config-as-Code, live smoke E2E), synchronize Jira/docs, and deploy the verified `main` release live to `https://qnuevents.cuog-hub.me`.

**Architecture:** Modular Monolith on Spring Boot `4.1.4` / Java 21 / PostgreSQL 17 with immutable Flyway `V1` + `V2` (zero `V3`), paired with React 19 / TypeScript 7 / Vite 8 served by non-root `nginxinc/nginx-unprivileged:1.28-alpine` on port `8080` behind `qnu-events-edge` (Caddy 2) and shared `soa-traefik` (`80/443`). Six domain-isolated Jira tickets/PRs keep file ownership disjoint across Wave 1–3 parallel workers.

**Tech Stack:** Java 21, Spring Boot `4.1.4`, Spring Mail, PostgreSQL 17, JMeter `5.6.3`, React 19, TypeScript 7, Vite 8, Vitest 5, Playwright `1.65`, Docker Compose, Caddy 2, `ufw`, `twg`, `gh`.

**Spec:** [`docs/superpowers/specs/2027-01-01-sprint4-release-hardening-design.md`](../specs/2027-01-01-sprint4-release-hardening-design.md)

## Global Constraints

- Follow `AGENTS.md` `R1`–`R12` strictly: real evidence only (`R1`); zero `@Disabled` / `-DskipTests` / weakened assertions (`R2`); one branch = one Jira key via PR into `develop`, release via `develop → main` (`R3`); Conventional Commits with `[QE-xx]` (`R4`); run full verify before commit (`R5`); keep `V1` & `V2` immutable and **create zero `V3` migrations** (`R6`); never commit/log/post secrets or `.env` values (`R7`); server is source of truth (`R9`); TWG read → small batch write → re-read verify → log in `docs/scrum/jira-change-log.md` (`R10`).
- Zero regressions across BE tests (`1,816` baseline + `RoleMatrixTest` structural endpoint guard), FE `97` Vitest files, and FE `12` mocked Playwright specs.
- **Zero VPS reboot** (`System restart required` stays deferred) and **zero edits or downtime** to `soa-market` / `soa-traefik` on `160.250.247.19`.
- `APP_MAIL_PROVIDER=file` stays default on both dev and VPS until the user fills SMTP credentials directly into `/opt/qnu-events/.env.staging`.
- `S4-4.2`: **Do NOT modify `QNU-Events-FE/src/features/events/EventFormPage.tsx` or `QNU-Events-BE/src/main/java/vn/edu/qnu/events/event/PublishedEditPolicy.java`**; add BE `EventEditIT` regression test only.
- File ownership lock across Wave 1 (zero merge conflicts):
  - `Task 1` owns `scripts/ops/*`, `deploy/vps/*`, `docs/ops/backup-restore-runbook.md` (hook/2-store section).
  - `Task 2` owns `registration/RegistrationAllocationStore.java`, `registration/RegistrationService.java`, registration burst tests.
  - `Task 3` owns `pom.xml`, `mail/*`, `src/test/.../mail/*`, `src/main/resources/application.yml`, `.env.example`, `deploy/staging/.env.staging.example`, `deploy/staging/compose.staging.yaml` (mail env vars ONLY).
  - `Task 4` owns `evidence/EvidenceReview*`, `event/EventParticipantItem.java`, `event/EventParticipantsService.java`, `registration/StudentRestriction*`, `config/SecurityConfiguration.java`, `security/RoleMatrixTest.java`, `docs/api/sprint2-contract.md`.
  - `Task 5-FE` owns FE `Dockerfile`, `deploy/nginx.conf`, `.github/workflows/ci.yml`, `package.json`, `playwright.live.config.ts`, `e2e-live/smoke.live.spec.ts`.
  - `Task 5-BE` (runs after `Task 3` merges) owns `deploy/staging/compose.staging.yaml` (frontend healthcheck `:80 → :8080` ONLY) and `deploy/staging/Caddyfile` (`frontend:80 → frontend:8080`).

## Review Focus

1. **Pooled `G6` CTE partial-update drift (`Task 2`):** Under concurrency on a multi-pool event where `quota_total < sum(pool.capacity)`, `claimSeatWithPoolAtomic` must never increment `event_pools.used` without incrementing `events.registered_count`, and overflowed attempts must fall through to `WAITING_LIST` with `pool.used == registered_count`.
2. **`SmtpEmailSender` UTF-8 & zero-leak error path (`Task 3`):** Vietnamese diacritics in subject/body must survive UTF-8 MIME encoding, and `MailException` failures must never log activation/reset URLs or tokens in INFO/WARN/ERROR output (`R7`).
3. **Pure `CLASS_REPRESENTATIVE` scope boundary (`Task 4`):** Pure BCS with 0 assigned classes, revoked assignment, or 2 classes (1 empty, 1 with evidences) calling `GET /api/v1/review/evidences/events` must get `200 []` or strictly distinct events belonging to assigned classes — never `403` and never cross-class events.
4. **Owner restriction wildcard & cross-owner isolation (`Task 4`):** `GET /api/v1/owner/restrictions?q=%` or `q=_` must escape SQL `ILIKE` wildcards and never expose another `EVENT_OWNER`'s restriction even for the same student.
5. **2-store backup/restore on empty archive & legacy 1-store set (`Task 1`):** `backup.sh` with 0 files in `evidence-archive` must emit an empty `evidence-archive.manifest` listed in `SHA256SUMS` and restore cleanly (`rc=0`); `restore.sh` must also restore a legacy pre-Sprint-4 backup set lacking `evidence-archive.manifest`.

---

### Task 0 (Wave 0): Jira Sprint 3 Closeout, Sprint 4 Creation & Merge BE PR `#166`

**Files:**
- External: Jira Board `4` (`tranthanhcuongit.atlassian.net`, project `QE`), GitHub PR `GMIOS25/QNU-Events-BE#166`
- Local read-only/sync: `c:\Workspaces\QNU-Events-BE` (`develop`, `main`)

**Interfaces:**
- Produces:
  - Closed Sprint `43` (`Sprint 3`, 84/84 SP Done).
  - Active Sprint 4 (`Sprint 4 — Release Hardening & Go-Live`) with 6 real Jira keys `K1..K6` mapped to `S4-1..S4-6`.
  - BE `develop` updated with merged PR `#166` (`QE-206`), local `main` fast-forwarded to `origin/main`.

- [ ] **Step 1: Verify `twg` command contracts (`R10`)**
  Run `twg help-map` / `twg help describe` for sprint update/close, sprint create, and workitem create. Record exact flags before mutating.
- [ ] **Step 2: Close Sprint `43` and create Sprint 4 + 6 tickets**
  Read current Sprint `43` items (confirm 0 non-Done top-level items). Close Sprint `43`, create Sprint 4 (`Sprint 4 — Release Hardening & Go-Live`), create 6 Story/Task items mapped to `S4-1..S4-6` assigned to `A0` (Trần Thanh Cường), record returned keys as `K1..K6` and verify via `twg jira workitem get K1 K2 K3 K4 K5 K6`.
- [ ] **Step 3: Review & merge BE PR `#166` (`QE-206`)**
  Confirm CI checks `verify` & `docker-build` are `SUCCESS` and diff matches expected 5 files (`backup.sh`, `restore.sh`, `backup.cron.example`, `backup-restore-runbook.md`, `restore-drill-record.md`). Approve/merge via `gh pr merge 166 --merge --delete-branch=false` (or per repo branch protection), then `git fetch --all --prune` and fast-forward local `develop` and `main` in BE & FE.

---

### Task 1 (Wave 1 — `S4-1` / `[K1]`): 2-Store Backup/Restore (`F7`), Off-Host Hook & VPS Config-as-Code

**Branch:** `feat/<K1>-two-store-backup-and-vps-config` (`QNU-Events-BE`, `workspace: "share"`)

**Files:**
- Modify: `scripts/ops/lib.sh`, `scripts/ops/backup.sh`, `scripts/ops/restore.sh`, `scripts/ops/backup.cron.example`, `docs/ops/backup-restore-runbook.md`
- Create: `deploy/vps/compose.vps-traefik.yaml`, `deploy/vps/Caddyfile.vps`

**Interfaces:**
- Produces (consumed by `Task 7` VPS cron & deploy):
  - `COMPOSE_EXTRA_FILES` (colon-separated overlay paths), `COMPOSE_PROJECT_NAME` (optional override).
  - `EVIDENCE_ARCHIVE_DIR` / `EVIDENCE_ARCHIVE_VOLUME` (mutually exclusive, validated like online evidence).
  - `BACKUP_OFFHOST_HOOK` (invoked after `BACKUP_OK` with args `<set_dir> <backup_root>`; empty = no-op) and `BACKUP_OFFHOST_STRICT` (`0` default = warn & exit 0; `1` = exit non-zero).
  - `restore.sh --evidence-archive-dir DIR | --evidence-archive-volume VOL`.
  - `sets/<stamp>/evidence-archive.manifest` (listed in `SHA256SUMS` when archive source configured) + `backup.info` keys `evidence_archive_files`, `evidence_archive_newly_copied`, `evidence_archive_referenced_but_missing`.
  - `deploy/vps/compose.vps-traefik.yaml` & `deploy/vps/Caddyfile.vps` (redacted/no secrets; `reverse_proxy frontend:8080`).

- [ ] **Step 1: Inspect live `/opt/qnu-events/{compose.vps-traefik.yaml,Caddyfile.vps}` (read-only) and copy sanitized versions to `deploy/vps/`**
  Verify zero secret values (`R7`) and set `reverse_proxy frontend:8080` in `deploy/vps/Caddyfile.vps`.
- [ ] **Step 2: Extend `scripts/ops/lib.sh` and `scripts/ops/backup.sh`**
  Add `COMPOSE_EXTRA_FILES` / `COMPOSE_PROJECT_NAME` handling in `compose()`, `evidence_archive_mount()` (same validation rules as `evidence_mount()`), `ARCHIVED_EVIDENCE_KEYS_SQL`, append-only mirror into `$BACKUP_ROOT/evidence-archive/`, conditional archive manifest verification in `verify_set_files()` (only when `[ -f "$set_dir/evidence-archive.manifest" ]`, and `sha256sum -c` only when `[ -s ... ]`), and post-`BACKUP_OK` `BACKUP_OFFHOST_HOOK` runner.
- [ ] **Step 3: Extend `scripts/ops/restore.sh` and `scripts/ops/backup.cron.example`**
  Add `--evidence-archive-dir` / `--evidence-archive-volume` (mutually exclusive, ignored under `--skip-evidence`, default `$BACKUP_ROOT/restores/$STAMP/evidence-archive` when manifest exists; preserve `stat -c %u:%g /dst` ownership and `trap EXIT` cleanup). Update `backup.cron.example` with `*/10`, `COMPOSE_EXTRA_FILES=deploy/vps/compose.vps-traefik.yaml`, `EVIDENCE_ARCHIVE_VOLUME=qnu-events-staging_evidence_archive_staging_data`, and note `root` vs non-root ownership. Update `docs/ops/backup-restore-runbook.md` with hook & 2-store contract.
- [ ] **Step 4: Run bash verification matrix (Review Focus #5)**
  Execute local sandbox test script against temp PG 17 + temp dirs confirming:
  1. 0-file archive backup (`evidence-archive.manifest` empty, inside `SHA256SUMS`) + restore → `rc=0`.
  2. 2-store backup (online file + archive file) + cold restore → both SHA-256 verified, `rc=0`.
  3. Tampered archive mirror file → verify/restore fails (`rc=1`).
  4. Legacy 1-store set (no `evidence-archive.manifest`) → restore passes (`rc=0`).
  5. `BACKUP_OFFHOST_HOOK`: exit 0 logs success; exit 1 with `STRICT=0` keeps local set & returns `rc=0` with stderr warning; exit 1 with `STRICT=1` keeps local set & returns non-zero.
- [ ] **Step 5: Verify BE, commit, open PR & merge after verifier + CI pass**
  Run `.\mvnw.cmd -B -ntp verify` (expected: `0` fail/skip). Commit `feat(ops): add two-store backup, off-host hook and vps config [<K1>]`, push, open PR to `develop`, wait for verifier + green CI, merge.

---

### Task 2 (Wave 1 — `S4-2` / `[K2]`): Quota Burst Optimization for Pooled & Non-Pooled Paths (`G6`)

**Branch:** `perf/<K2>-registration-quota-burst` (`QNU-Events-BE`, `workspace: "share"`)

**Files:**
- Modify: `src/main/java/vn/edu/qnu/events/registration/RegistrationAllocationStore.java`
- Modify: `src/main/java/vn/edu/qnu/events/registration/RegistrationService.java`
- Test: `src/test/java/vn/edu/qnu/events/registration/RegistrationConcurrencyIT.java` (add Review Focus #1 test)

**Interfaces:**
- Produces (internal to `registration/`):
  - `PreconditionContext` & `findPreconditionContext(UUID eventId, UUID studentId, UUID classId, Instant now)` (pre-lock read-only check combining event precondition, audience existence, active restriction).
  - `LockedEventContext` & `lockEventContextForRegistration(UUID eventId, UUID studentId, UUID classId, Instant now)` (single `FROM events e WHERE e.id = :eventId FOR UPDATE OF e` query returning event columns, `inAudience`, `hasPools`, active registration via non-locking `LEFT JOIN LATERAL`, active restriction via non-locking `LEFT JOIN LATERAL`).
  - `claimSeatWithoutPoolAtomic(UUID eventId, UUID registrationId, UUID studentId, Instant now)` → `boolean`.
  - `enqueueWaitlistWithoutPoolAtomic(UUID eventId, UUID registrationId, UUID studentId, Instant now)` → `WaitlistInsertResult(long waitOrder, int waitPosition)`.
  - `claimSeatWithPoolAtomic(UUID eventId, UUID poolId, UUID registrationId, UUID studentId, Instant now)` → `boolean` (single writable CTE updating `event_pools` + `events` + inserting `registrations` ONLY when both `used < capacity` AND `registered_count < quota_total`).
  - `enqueueWaitlistWithPoolAtomic(UUID eventId, UUID poolId, UUID registrationId, UUID studentId, Instant now)` → `WaitlistInsertResult`.

- [ ] **Step 1: Add failing/pinning concurrency test for Review Focus #1**
  In `RegistrationConcurrencyIT.java`, add `pooledQuotaTotalLessThanSumOfPoolCapacitiesHasZeroDrift()` creating an event with `quotaTotal = 5` and 2 pools (`capacity = 4` each, `ALL` + matching class pool) and firing 12 concurrent students; assert `registered_count == 5`, `sum(pool.used) == 5`, `count(REGISTERED) == 5`, `count(WAITING_LIST) == 7`, and zero drift on every pool.
- [ ] **Step 2: Run targeted IT to establish baseline**
  Run `.\mvnw.cmd -B -ntp -Pintegration test-compile failsafe:integration-test -Dit.test=RegistrationConcurrencyIT` (expected: PASS baseline confirming invariants).
- [ ] **Step 3: Implement pre-lock context, single `FOR UPDATE OF e` context query, and atomic writable CTEs**
  Update `RegistrationAllocationStore.java` with the 6 methods above (ensure `event_pools` lock stays ordered `priority ASC, id ASC`, and `StudentScopeProfile` is fetched once pre-lock only when `hasPools` is likely true, with in-lock fallback if null). Update `RegistrationService.executeRegisterTransaction()` to use them, preserving exact error codes (`EVENT_NOT_PUBLISHED`, `REGISTRATION_CLOSED`, `STUDENT_PENALIZED`, `NOT_IN_AUDIENCE`), `idempotencyCache` replay, `EventPoolMatcher` (`allowOverflow`, `isMandatory`, `reservedUntil`), and post-TX `AuditService.record`.
- [ ] **Step 4: Verify full BE integration suite**
  Run `.\mvnw.cmd -B -ntp verify -Pintegration` (expected: `0` fail/error/skip, `pool.used == registeredCount` invariant green).
- [ ] **Step 5: Re-run JMeter Plan `02-registration-quota-burst.jmx` on same Windows 11 Docker Desktop baseline host (`R1`)**
  Run `02-registration-quota-burst.jmx` unmodified (`50 VU / 10 slots / SyncTimer / event_pools ALL`) via `run-jmeter.ps1` with QA dataset loaded. Expected: **`p95 < 2,000 ms`**, `p99 <= 5,000 ms`, `Tech% == 0%`, `0` overbooking, `pool.used == 10`. Save exact SLA JSON summary numbers (to cite in `Task 7` docs).
  *(If `p95 >= 2,000 ms`, stop and hand back to coordinator with SQL timing profile — never weaken `02-registration-quota-burst.jmx` per `R2`!)*
- [ ] **Step 6: Commit, open PR & merge after verifier + CI pass**
  Commit `perf(registration): narrow lock critical section for pooled and non-pooled bursts [<K2>]`, push, open PR to `develop`, wait for verifier + green CI, merge.

---

### Task 3 (Wave 1 — `S4-3` / `[K3]`): Real SMTP Email Adapter (`X02`)

**Branch:** `feat/<K3>-smtp-email-sender` (`QNU-Events-BE`, `workspace: "share"`)

**Files:**
- Modify: `pom.xml`, `src/main/java/vn/edu/qnu/events/mail/FileEmailSender.java`, `src/main/resources/application.yml`, `.env.example`, `deploy/staging/.env.staging.example`, `deploy/staging/compose.staging.yaml` (mail env vars ONLY)
- Create: `src/main/java/vn/edu/qnu/events/mail/SmtpEmailSender.java`, `src/test/java/vn/edu/qnu/events/mail/SmtpEmailSenderTest.java`

**Interfaces:**
- Produces:
  - Config properties: `app.mail.provider` (`file` default | `smtp`), `app.mail.from`, `spring.mail.{host,port,username,password,properties.mail.smtp.auth,properties.mail.smtp.starttls.enable}`.
  - `FileEmailSender` active when `app.mail.provider=file` (or missing).
  - `SmtpEmailSender implements EmailSender` active when `app.mail.provider=smtp`.

- [ ] **Step 1: Write failing `SmtpEmailSenderTest` (covering Review Focus #2)**
  Assert:
  1. `rejectsBlankOrPlaceholderConfig()` (`from=""`, `from="CHANGE_ME"`, `host=" "`, `host="CHANGE_ME.example.com"` → throws `IllegalStateException`).
  2. `sendsUtf8VietnameseMimeMessage()` (subject `"Đặt lại mật khẩu QNU-Events"`, body containing Vietnamese diacritics + secret token URL → verifies `MimeMessage` UTF-8 encoding and `from`/`recipient` headers).
  3. `neverLogsBodyOrTokenOnSuccessOrMailException()` (captures Logback events on both success and thrown `MailSendException` containing token URL → asserts zero log messages contain the token or URL, `R7`).
  4. `conditionalBeanSwitchesBetweenFileAndSmtp()` (`ApplicationContextRunner` confirms default=`FileEmailSender`, `provider=file`=`FileEmailSender`, `provider=smtp` with valid host/from=`SmtpEmailSender`).
- [ ] **Step 2: Run test to verify RED**
  Run `.\mvnw.cmd -B -ntp test -Dtest=SmtpEmailSenderTest` (expected: compilation fail — `SmtpEmailSender` missing).
- [ ] **Step 3: Add `spring-boot-starter-mail` & implement `SmtpEmailSender` + env wiring**
  Add `org.springframework.boot:spring-boot-starter-mail` to `pom.xml` (managed version from Spring Boot `4.1.4`). Annotate `FileEmailSender` with `@ConditionalOnProperty(name = "app.mail.provider", havingValue = "file", matchIfMissing = true)`. Implement `SmtpEmailSender` with constructor fail-fast check, `MimeMessageHelper(mimeMessage, false, "UTF-8")`, and redacted metadata-only logging. Add env keys (default `APP_MAIL_PROVIDER=file`, no real credentials) to `application.yml`, `.env.example`, `deploy/staging/.env.staging.example`, `deploy/staging/compose.staging.yaml`.
- [ ] **Step 4: Run tests & full BE verify**
  Run `.\mvnw.cmd -B -ntp test -Dtest=SmtpEmailSenderTest` (expected: PASS), then `.\mvnw.cmd -B -ntp verify` (expected: PASS).
- [ ] **Step 5: Commit, open PR & merge after verifier + CI (incl. Trivy!) pass**
  Commit `feat(mail): add conditional SmtpEmailSender adapter [<K3>]`, push, open PR to `develop`, confirm `verify` + Trivy `docker-build` `SUCCESS`, merge.

---

### Task 4 (Wave 1 — `S4-4 BE` / `[K4]`): BE Drift APIs, GPS `suspiciousFlag`, `EventEditIT` Regression & Security Matrix

**Branch:** `fix/<K4>-be-drift-apis-and-gps-suspicious` (`QNU-Events-BE`, `workspace: "share"`)

**Files:**
- Create: `src/main/java/vn/edu/qnu/events/evidence/ReviewEventOption.java`, `src/main/java/vn/edu/qnu/events/registration/OwnerRestrictionItem.java`
- Modify: `src/main/java/vn/edu/qnu/events/evidence/EvidenceReviewRepository.java`, `EvidenceReviewService.java`, `EvidenceReviewController.java`
- Modify: `src/main/java/vn/edu/qnu/events/event/EventParticipantItem.java`, `EventParticipantsService.java`
- Modify: `src/main/java/vn/edu/qnu/events/registration/StudentRestrictionStore.java`, `StudentRestrictionService.java`, `StudentRestrictionController.java`
- Modify: `src/main/java/vn/edu/qnu/events/config/SecurityConfiguration.java`, `docs/api/sprint2-contract.md`
- Test: `src/test/java/vn/edu/qnu/events/security/RoleMatrixTest.java`, `DataScopeNegativeIT.java`, `src/test/java/vn/edu/qnu/events/evidence/EvidenceReviewIT.java`, `src/test/java/vn/edu/qnu/events/event/EventParticipantsIT.java`, `src/test/java/vn/edu/qnu/events/event/EventEditIT.java`, `src/test/java/vn/edu/qnu/events/registration/NoShowRestrictionIT.java` (or new `OwnerRestrictionsIT.java`)

**Interfaces (exact contract consumed by Task 6 FE):**
- `GET /api/v1/review/evidences/events` (`hasRole("CLASS_REPRESENTATIVE")`) → `List<ReviewEventOption>` where `record ReviewEventOption(UUID id, String title)`, ordered `e.start_at DESC, e.title ASC`.
- `GET /api/v1/owner/restrictions?status={ACTIVE_OR_PAUSED|ALL|ACTIVE|PAUSED|LIFTED|EXPIRED}&q=&page=0&size=20` (`hasRole("EVENT_OWNER")`) → `Page<OwnerRestrictionItem>` where `record OwnerRestrictionItem(UUID id, UUID studentId, String studentCode, String studentFullName, String className, UUID sourceEventId, String sourceEventTitle, Instant bannedUntil, String status, UUID pausedByAppealId, UUID liftedBy, String liftedReason, Instant liftedAt, Instant createdAt)`. Default `status=ACTIVE_OR_PAUSED`, max `size=100`, escaped `ILIKE` search on `student_code`, `full_name`, `events.title`.
- `EventParticipantItem` adds (all `@JsonInclude(NON_NULL)`, populated strictly for `EVENT_OWNER`): `Boolean suspiciousFlag`, `String suspiciousReason`, `Double checkinDistanceMeters`, `Double gpsAccuracyMeters`.

- [ ] **Step 1: Write failing tests (covering Review Focus #3, #4, `EventEditIT` regression, GPS privacy, `RoleMatrixTest`)**
  - `EvidenceReviewIT`: pure BCS with 0 classes → `200 []`; revoked assignment excluded; 2 classes (1 empty, 1 populated) → strictly distinct assigned-class events, zero cross-class leaks (`Review Focus #3`).
  - `OwnerRestrictionsIT` (or `NoShowRestrictionIT`): `q=%` and `q=_` match literals only, never dump all rows; Owner A never sees Owner B's restriction for the same student; status filters `ACTIVE_OR_PAUSED|ALL|ACTIVE|PAUSED|LIFTED|EXPIRED` accurate (`Review Focus #4`).
  - `EventParticipantsIT`: GPS suspicious attendance surfaces `suspiciousFlag=true`, `suspiciousReason`, `checkinDistanceMeters`, `gpsAccuracyMeters` to `EVENT_OWNER`; student-facing `/api/v1/events/{id}/attendance/me` & `/api/v1/me/history` do NOT contain `suspiciousFlag` (`A-QE55-03`).
  - `EventEditIT`: `PUBLISHED` event with registration + all 4 `REQ-EVT-003` fields + `evidenceDeadline` (including leading/trailing whitespace in `participationConditions`) succeeds when sent verbatim with updated `title`/`quotaTotal` (do NOT modify `PublishedEditPolicy.java`!).
  - `RoleMatrixTest` + `DataScopeNegativeIT`: add entries for `GET /api/v1/review/evidences/events` (`CLASS_REPRESENTATIVE` only) and `GET /api/v1/owner/restrictions` (`EVENT_OWNER` only) → `81` endpoints × `6` actors = `486` matrix tests + structural guards.
- [ ] **Step 2: Run targeted tests to verify RED**
  Run `.\mvnw.cmd -B -ntp test -Dtest=RoleMatrixTest` (expected: FAIL — new endpoints missing/unmapped).
- [ ] **Step 3: Implement minimal BE code & security rules + update `docs/api/sprint2-contract.md`**
  Implement all 3 changes (`EvidenceReview*`, `EventParticipantItem`/`EventParticipantsService`, `StudentRestriction*`), wire `SecurityConfiguration.java`, and update BE `docs/api/sprint2-contract.md` (with exact schemas for Task 6). Do NOT touch `PublishedEditPolicy.java` or `EventFormPage.tsx`.
- [ ] **Step 4: Verify full BE integration suite**
  Run `.\mvnw.cmd -B -ntp verify -Pintegration` (expected: `0` fail/error/skip, `RoleMatrixTest` 486+ pass).
- [ ] **Step 5: Commit, open PR & merge after verifier + CI pass**
  Commit `fix(api): add BCS events, owner restrictions and GPS suspicious flag [<K4>]`, push, open PR to `develop`, wait for verifier + green CI, merge.

---

### Task 5 (Wave 1 — `S4-5` / `[K5]`): FE Docker/CI Hardening (`8080` Non-Root) & Live Smoke E2E

**Branch FE:** `chore/<K5>-fe-docker-ci-hardening-and-live-e2e` (`QNU-Events-FE`, `workspace: "share"`)  
**Branch BE (`Task 5-BE`, after `Task 3` merges):** `chore/<K5>-staging-frontend-port-8080` (`QNU-Events-BE`, `workspace: "share"`)

**Files FE:**
- Modify: `Dockerfile`, `deploy/nginx.conf`, `.github/workflows/ci.yml`, `package.json`
- Create: `playwright.live.config.ts`, `e2e-live/smoke.live.spec.ts`

**Files BE (`Task 5-BE`):**
- Modify: `deploy/staging/compose.staging.yaml` (frontend healthcheck `:80 → :8080` ONLY), `deploy/staging/Caddyfile` (`reverse_proxy frontend:80 → frontend:8080`)

- [ ] **Step 1: Resolve real SHA256 digests from registry**
  Query live multi-arch digest for `node:24-alpine` and `nginxinc/nginx-unprivileged:1.28-alpine` (e.g., `docker buildx imagetools inspect` or registry manifest API — never fabricate hashes `R1`).
- [ ] **Step 2: Harden FE `Dockerfile`, `deploy/nginx.conf`, and `.github/workflows/ci.yml`**
  Pin both base images by `@sha256:...`, keep non-root default user (`nginx` uid 101), set `listen 8080;` in `deploy/nginx.conf`, add `EXPOSE 8080` and `HEALTHCHECK` calling `http://127.0.0.1:8080/healthz`. In `ci.yml`, add top-level `permissions: contents: read` and Trivy image scan (`severity: CRITICAL,HIGH`, `ignore-unfixed: true`, `exit-code: '1'`).
- [ ] **Step 3: Create `playwright.live.config.ts`, `e2e-live/smoke.live.spec.ts`, and `"e2e:live"` script**
  Zero `page.route()` mocks. Support:
  - `LIVE_READONLY=1`: checks `/actuator/health/readiness` (`200`), `/login` render + CSP/HSTS/`nosniff`/`DENY`/`no-referrer` headers, unauth `/api/v1/auth/me` (`401`), zero console/5xx errors.
  - Full mode (prerequisite documented in header comment: `scripts/load-qa-dataset.ps1` + `LIVE_OWNER_*`, `LIVE_STUDENT_*`, `LIVE_BCS_*`, `LIVE_ADMIN_*` env vars; zero hardcoded production passwords): login across roles, event list/detail, register + cancel, pure BCS evidence review (`0` `403` network errors!), owner participants + restrictions list, admin users + class picker, audit logs, logout.
- [ ] **Step 4: Verify FE gates + Docker build + `Task 5-BE` staging port sync**
  FE: `npm run lint && npm run typecheck && npm run test -- --run && npm run build && npm run e2e` and `docker build -t qnu-events-fe:verify .` (confirm non-root `id` & `/healthz` on `:8080`).  
  BE (`Task 5-BE` after `Task 3` merges): update `compose.staging.yaml` healthcheck & `Caddyfile` to `frontend:8080`, run `.\mvnw.cmd -B -ntp test -Dtest=StagingDeploymentConfigTest` (expected: PASS).
- [ ] **Step 5: Commit, open PRs (FE + BE `Task 5-BE`) & merge after verifier + CI (incl. Trivy) pass**

---

### Task 6 (Wave 2 — `S4-4 FE` / `[K4]`): FE UX Fixes Consuming Task 4 Contracts

**Prerequisite:** `Task 4` merged to BE `develop`.  
**Branch FE:** `fix/<K4>-fe-drift-ux-and-pickers` (`QNU-Events-FE`, `workspace: "share"`)

**Files FE:**
- Modify: `src/features/evidence/reviewApi.ts`, `src/features/evidence/EvidenceReviewPage.tsx`
- Modify: `src/features/events/types.ts`, `src/features/events/EventParticipantsMonitor.tsx`, `src/features/events/EventParticipantsPage.tsx`
- Modify: `src/api/restrictions.ts`, `src/features/restrictions/types.ts`, `src/features/restrictions/OwnerRestrictionLiftPage.tsx`
- Modify: `src/features/admin/ClassAssignmentForm.tsx`
- Modify: `docs/api/sprint2-contract.md` (sync verbatim from BE `develop`)
- Test: `src/test/EvidenceReviewPage.test.tsx`, `EventParticipantsMonitor.test.tsx`, `EventParticipantsPage.test.tsx`, `OwnerRestrictionLiftPage.test.tsx`, `OwnerRestrictionsAuthz.test.tsx`, `ClassAssignmentForm.test.tsx`
- **DO NOT touch `src/features/events/EventFormPage.tsx`.**

- [ ] **Step 1: Update/add Vitest tests first (RED)**
  - `EvidenceReviewPage.test.tsx`: calls `fetchReviewEvidenceEvents()`, never calls `GET /api/v1/events`.
  - `EventParticipantsMonitor.test.tsx` & `EventParticipantsPage.test.tsx`: renders amber *"Vị trí cần kiểm tra"* badge with distance (`m`), GPS accuracy (`m`), and reason when `suspiciousFlag === true`.
  - `OwnerRestrictionLiftPage.test.tsx`: lists owner restrictions from `GET /api/v1/owner/restrictions`, supports search + status filter + 1-click *"Gỡ chế tài"*, preserves `?id=` deep-link and collapsed manual UUID toggle.
  - `ClassAssignmentForm.test.tsx`: debounced user picker queries `GET /api/v1/admin/users?q=`, displays name + `loginId` + roles, assigns selected `user.id` without raw UUID typing.
- [ ] **Step 2: Implement FE changes & sync `docs/api/sprint2-contract.md`**
  Match exact DTO shapes from `Task 4` and existing QNU Tailwind tokens (`#0789B7`, `Inter`).
- [ ] **Step 3: Run all FE gates + live full-mode E2E against local BE + `load-qa-dataset.ps1`**
  Run `npm run lint && npm run typecheck && npm run test -- --run && npm run build && npm run e2e` (expected: PASS, 0 skipped), then run `npm run e2e:live` full mode against local BE+FE with QA dataset verifying pure BCS receives `0` `403` errors and all multi-role assertions pass.
- [ ] **Step 4: Commit, open PR & merge after verifier + CI pass**
  Commit `fix(ui): consume BCS events, owner restrictions, GPS warning and user picker [<K4>]`, push, open PR to `develop`, wait for verifier + green CI, merge.

---

### Task 7 (Wave 3 — `S4-6` / `[K6]`): Release, Live VPS Deploy, Cron, Drill, Retention, `ufw`, Docs & Jira Closeout

**Sub-phase 7A — Pre-release Docs PRs (BE & FE):**
- Files BE (`docs/<K6>-sprint4-closeout-and-docs`):
  - Fix `docs/architecture/rbac-5-role-access-policy.md` (align `CVHT`, `EVENT_OWNER`, `SYSTEM_ADMIN` with SRS v1.2 & `SecurityConfiguration.java`).
  - Update `README.md`, `AGENTS.md` (Spring Boot `4.1.4`, current endpoint/test counts), `docs/ops/clean-deployment-guide.md` (HTTP `301`, `/v3/api-docs` SPA fallback, `deploy/vps/`).
  - Add real `Task 2` JMeter Plan `02` result addendum to `docs/test/sprint3-performance-load-test-report.md` (or linked Sprint 4 report — zero fabricated numbers `R1`).
  - Commit approved Design Doc (`docs/superpowers/specs/2027-01-01-sprint4-release-hardening-design.md`) and this Plan (`docs/superpowers/plans/2027-01-01-sprint4-release-hardening.md`).
  - Remove 55 empty untracked dirs under `docs/src/`.
- Files FE (`docs/<K6>-fe-readme-sync`): update `QNU-Events-FE/README.md` (Playwright, `e2e:live`, `VITE_GOOGLE_CLIENT_ID`, 5 roles).
- Merge both docs PRs to `develop` (CI green).

**Sub-phase 7B — Release `develop → main` & Live VPS Cutover (`160.250.247.19`, NO reboot):**
- [ ] **Step 1:** Open & merge Release PR `develop → main` on both `QNU-Events-BE` and `QNU-Events-FE` (wait for green CI on both).
- [ ] **Step 2:** Back up existing `/opt/qnu-events/{compose.vps-traefik.yaml,Caddyfile.vps}` to `/opt/qnu-events/legacy-backup-20270101/`, pull `main` on `/opt/qnu-events/QNU-Events-BE` and `/opt/qnu-events/QNU-Events-FE`, verify `deploy/vps/*` matches `soa-net` / `qnu-events-edge` / `frontend:8080`.
- [ ] **Step 3:** Rebuild & restart `qnu-events-staging` with `docker compose -f deploy/staging/compose.staging.yaml -f deploy/vps/compose.vps-traefik.yaml --env-file /opt/qnu-events/.env.staging up -d --build`. Confirm `4/4 healthy` (`frontend` non-root on `:8080`, `backend` healthy) and confirm `soa-market` untouched (`18` healthy).
- [ ] **Step 4:** Create `/var/log/qnu-events/` + `/etc/logrotate.d/qnu-events-backup` (`daily`, `rotate 7`, `compress`, `missingok`, `notifempty`) and install `root` crontab `*/10 * * * *` running 2-store `scripts/ops/backup.sh` (`EVIDENCE_VOLUME` + `EVIDENCE_ARCHIVE_VOLUME`, `COMPOSE_EXTRA_FILES=deploy/vps/compose.vps-traefik.yaml`).
- [ ] **Step 5:** Run 1 real 2-store `backup.sh` + 1 non-destructive `restore.sh latest --target-db qnu_events_drill_<stamp>` (verify row counts, Flyway version, SHA-256 on both stores, elapsed RTO seconds; then drop temp DB & remove temp restore dirs).
- [ ] **Step 6:** Set `APP_RETENTION_ENABLED=true` in `/opt/qnu-events/.env.staging` (never print secrets `R7`), recreate `backend` only, verify `healthy` and zero retention startup errors.
- [ ] **Step 7:** Pre-flight `ss -tlnp` confirming **only** `22`, `80`, `443` bound outside `127.0.0.1` (abort immediately if any unexpected public port appears!). Run atomically:
  `ufw allow 22/tcp && ufw allow 80/tcp && ufw allow 443/tcp && ufw default deny incoming && ufw default allow outgoing && ufw --force enable`
  Verify immediately with a **brand-new SSH connection** + `https://qnuevents.cuog-hub.me/actuator/health/readiness` (`200 UP`) + `soa-market` health check.
- [ ] **Step 8:** Run `LIVE_READONLY=1 LIVE_BASE_URL=https://qnuevents.cuog-hub.me npm run e2e:live` from local machine (`QNU-Events-FE`); expect 100% PASS.

**Sub-phase 7C — Post-Deploy Evidence & Jira Closeout PR:**
- [ ] **Step 1:** Transition all 6 Sprint 4 Jira tickets (`K1..K6`) to `Done` (with PR URL comments per `R10`), verify via `twg jira workitem get`.
- [ ] **Step 2:** Record REAL measured VPS drill metrics, live cron, `APP_RETENTION_ENABLED=true`, `ufw` status, `e2e:live` output, and full Jira log in `docs/ops/restore-drill-record.md`, `docs/ops/deployment-rehearsal-record.md`, `docs/traceability-matrix.md`, `docs/test/QNU-EVENTS-CHECKLIST-TAT-CA-USE-CASE.md`, and `docs/scrum/jira-change-log.md`.
- [ ] **Step 3:** Open final docs PR to `develop` → green CI → merge → fast release PR `develop → main`.
