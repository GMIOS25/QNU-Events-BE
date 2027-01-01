package vn.edu.qnu.events.registration;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.edu.qnu.events.event.EventStatus;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class RegistrationAllocationStore {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    RegistrationAllocationStore(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    record EventPreconditionSnapshot(
            UUID id,
            EventStatus status,
            Instant registrationDeadline,
            boolean registrationClosedEarly
    ) {
    }

    record LockedEventSnapshot(
            UUID id,
            EventStatus status,
            Instant registrationDeadline,
            boolean registrationClosedEarly,
            int quotaTotal,
            int registeredCount,
            long nextWaitOrder
    ) {
    }

    record LockedEventForCancelSnapshot(
            UUID id,
            String title,
            EventStatus status,
            Instant startAt,
            Instant registrationDeadline,
            boolean registrationClosedEarly,
            int quotaTotal,
            int registeredCount
    ) {
    }

    record EventPoolRow(
            UUID id,
            UUID eventId,
            String scopeType,
            String scopeRef,
            int capacity,
            int used,
            int priority,
            boolean allowOverflow,
            boolean mandatory,
            Instant reservedUntil
    ) {
    }

    record RegistrationRow(
            UUID id,
            UUID eventId,
            UUID studentId,
            RegistrationStatus status,
            UUID poolId,
            Instant waitingAt,
            Long waitOrder,
            Instant createdAt
    ) {
    }

    record ActiveRestrictionSummary(
            UUID restrictionId,
            UUID sourceEventId,
            Instant bannedUntil
    ) {
    }

    record PreconditionContext(
            UUID id,
            EventStatus status,
            Instant registrationDeadline,
            boolean registrationClosedEarly,
            boolean inAudience,
            boolean hasPools,
            ActiveRestrictionSummary activeRestriction
    ) {
    }

    record InLockContext(
            boolean inAudience,
            boolean hasPools,
            RegistrationRow activeRegistration,
            ActiveRestrictionSummary activeRestriction
    ) {
    }

    record WaitlistInsertResult(
            long waitOrder,
            int waitPosition
    ) {
    }

    Optional<PreconditionContext> findPreconditionContext(UUID eventId, UUID studentId, UUID classId, Instant now) {
        String sql = """
                SELECT e.id,
                       e.status,
                       e.registration_deadline,
                       e.registration_closed_early,
                       CASE WHEN CAST(:classId AS uuid) IS NOT NULL THEN EXISTS (
                           SELECT 1
                           FROM event_audience ea
                           WHERE ea.event_id = e.id
                             AND ea.class_id = :classId
                       ) ELSE false END AS in_audience,
                       EXISTS (
                           SELECT 1
                           FROM event_pools ep
                           WHERE ep.event_id = e.id
                       ) AS has_pools,
                       sr.id AS restriction_id,
                       sr.source_event_id AS restriction_source_event_id,
                       sr.banned_until AS restriction_banned_until
                FROM events e
                LEFT JOIN LATERAL (
                    SELECT s.id, s.source_event_id, s.banned_until
                    FROM student_restrictions s
                    WHERE s.student_id = :studentId
                      AND s.lifted_at IS NULL
                      AND s.paused_by_appeal_id IS NULL
                      AND s.banned_until > :now
                    ORDER BY s.banned_until DESC, s.created_at DESC, s.id DESC
                    LIMIT 1
                ) sr ON true
                WHERE e.id = :eventId
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("classId", classId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        List<PreconditionContext> rows = jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> new PreconditionContext(
                        rs.getObject("id", UUID.class),
                        EventStatus.valueOf(rs.getString("status")),
                        toInstant(rs.getTimestamp("registration_deadline")),
                        rs.getBoolean("registration_closed_early"),
                        rs.getBoolean("in_audience"),
                        rs.getBoolean("has_pools"),
                        mapOptionalRestriction(rs)
                )
        );
        return rows.stream().findFirst();
    }

    /**
     * Reads audience, pool existence, active registration, and active restriction in a fresh
     * PostgreSQL Read Committed snapshot. Must be called as a separate statement AFTER
     * {@link #lockEventForRegistration(UUID)} so EvalPlanQual (EPQ) on {@code FOR UPDATE}
     * cannot serve stale {@code LEFT JOIN LATERAL} / {@code EXISTS} results from before a lock wait.
     */
    InLockContext findInLockContext(UUID eventId, UUID studentId, UUID classId, Instant now) {
        String sql = """
                SELECT CASE WHEN CAST(:classId AS uuid) IS NOT NULL THEN EXISTS (
                           SELECT 1
                           FROM event_audience ea
                           WHERE ea.event_id = :eventId
                             AND ea.class_id = :classId
                       ) ELSE false END AS in_audience,
                       EXISTS (
                           SELECT 1
                           FROM event_pools ep
                           WHERE ep.event_id = :eventId
                       ) AS has_pools,
                       ar.id AS active_reg_id,
                       ar.event_id AS active_reg_event_id,
                       ar.student_id AS active_reg_student_id,
                       ar.status AS active_reg_status,
                       ar.pool_id AS active_reg_pool_id,
                       ar.waiting_at AS active_reg_waiting_at,
                       ar.wait_order AS active_reg_wait_order,
                       ar.created_at AS active_reg_created_at,
                       sr.id AS restriction_id,
                       sr.source_event_id AS restriction_source_event_id,
                       sr.banned_until AS restriction_banned_until
                FROM (SELECT 1) AS _one
                LEFT JOIN LATERAL (
                    SELECT r.id, r.event_id, r.student_id, r.status, r.pool_id,
                           r.waiting_at, r.wait_order, r.created_at
                    FROM registrations r
                    WHERE r.event_id = :eventId
                      AND r.student_id = :studentId
                      AND r.status IN ('REGISTERED', 'WAITING_LIST')
                    LIMIT 1
                ) ar ON true
                LEFT JOIN LATERAL (
                    SELECT s.id, s.source_event_id, s.banned_until
                    FROM student_restrictions s
                    WHERE s.student_id = :studentId
                      AND s.lifted_at IS NULL
                      AND s.paused_by_appeal_id IS NULL
                      AND s.banned_until > :now
                    ORDER BY s.banned_until DESC, s.created_at DESC, s.id DESC
                    LIMIT 1
                ) sr ON true
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("classId", classId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        List<InLockContext> rows = jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> new InLockContext(
                        rs.getBoolean("in_audience"),
                        rs.getBoolean("has_pools"),
                        mapOptionalActiveRegistration(rs),
                        mapOptionalRestriction(rs)
                )
        );
        if (rows.isEmpty()) {
            throw new IllegalStateException("Failed to load in-lock registration context for event " + eventId);
        }
        return rows.get(0);
    }

    boolean claimSeatWithoutPoolAtomic(UUID eventId, UUID registrationId, UUID studentId, Instant now) {
        String sql = """
                WITH updated_event AS (
                    UPDATE events
                    SET registered_count = registered_count + 1
                    WHERE id = :eventId
                      AND registered_count < quota_total
                    RETURNING id
                ),
                inserted AS (
                    INSERT INTO registrations (
                        id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at
                    )
                    SELECT :registrationId, ue.id, :studentId, 'REGISTERED', NULL, NULL, NULL, :now, :now
                    FROM updated_event ue
                    RETURNING id
                )
                SELECT id FROM inserted
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("registrationId", registrationId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        List<UUID> inserted = jdbcTemplate.query(sql, params, (rs, rowNum) -> rs.getObject("id", UUID.class));
        return !inserted.isEmpty();
    }

    WaitlistInsertResult enqueueWaitlistWithoutPoolAtomic(UUID eventId, UUID registrationId, UUID studentId, Instant now) {
        String sql = """
                WITH updated_event AS (
                    UPDATE events
                    SET next_wait_order = next_wait_order + 1
                    WHERE id = :eventId
                    RETURNING id, next_wait_order
                ),
                inserted AS (
                    INSERT INTO registrations (
                        id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at
                    )
                    SELECT :registrationId, ue.id, :studentId, 'WAITING_LIST', NULL, :now, ue.next_wait_order, :now, :now
                    FROM updated_event ue
                    RETURNING wait_order
                )
                SELECT i.wait_order,
                       (SELECT COUNT(*)::int + 1
                        FROM registrations r
                        WHERE r.event_id = :eventId
                          AND r.pool_id IS NULL
                          AND r.status = 'WAITING_LIST'
                          AND r.wait_order < i.wait_order) AS wait_position
                FROM inserted i
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("registrationId", registrationId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        List<WaitlistInsertResult> rows = jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> new WaitlistInsertResult(rs.getLong("wait_order"), rs.getInt("wait_position"))
        );
        if (rows.isEmpty()) {
            throw new IllegalStateException("Failed to enqueue waitlist registration for event " + eventId);
        }
        return rows.get(0);
    }

    boolean claimSeatWithPoolAtomic(UUID eventId, UUID poolId, UUID registrationId, UUID studentId, Instant now) {
        String sql = """
                WITH updated_event AS (
                    UPDATE events
                    SET registered_count = registered_count + 1
                    WHERE id = :eventId
                      AND registered_count < quota_total
                      AND EXISTS (
                          SELECT 1
                          FROM event_pools
                          WHERE id = :poolId
                            AND event_id = :eventId
                            AND used < capacity
                      )
                    RETURNING id
                ),
                updated_pool AS (
                    UPDATE event_pools ep
                    SET used = ep.used + 1
                    FROM updated_event ue
                    WHERE ep.id = :poolId
                      AND ep.event_id = ue.id
                      AND ep.used < ep.capacity
                    RETURNING ep.id AS pool_id, ue.id AS event_id
                ),
                inserted AS (
                    INSERT INTO registrations (
                        id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at
                    )
                    SELECT :registrationId, up.event_id, :studentId, 'REGISTERED', up.pool_id, NULL, NULL, :now, :now
                    FROM updated_pool up
                    RETURNING id
                )
                SELECT id FROM inserted
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("poolId", poolId, Types.OTHER)
                .addValue("registrationId", registrationId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        List<UUID> inserted = jdbcTemplate.query(sql, params, (rs, rowNum) -> rs.getObject("id", UUID.class));
        return !inserted.isEmpty();
    }

    WaitlistInsertResult enqueueWaitlistWithPoolAtomic(
            UUID eventId,
            UUID poolId,
            UUID registrationId,
            UUID studentId,
            Instant now
    ) {
        String sql = """
                WITH updated_event AS (
                    UPDATE events
                    SET next_wait_order = next_wait_order + 1
                    WHERE id = :eventId
                    RETURNING id, next_wait_order
                ),
                inserted AS (
                    INSERT INTO registrations (
                        id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at
                    )
                    SELECT :registrationId, ue.id, :studentId, 'WAITING_LIST', :poolId, :now, ue.next_wait_order, :now, :now
                    FROM updated_event ue
                    RETURNING wait_order
                )
                SELECT i.wait_order,
                       (SELECT COUNT(*)::int + 1
                        FROM registrations r
                        WHERE r.event_id = :eventId
                          AND r.pool_id = :poolId
                          AND r.status = 'WAITING_LIST'
                          AND r.wait_order < i.wait_order) AS wait_position
                FROM inserted i
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("poolId", poolId, Types.OTHER)
                .addValue("registrationId", registrationId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        List<WaitlistInsertResult> rows = jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> new WaitlistInsertResult(rs.getLong("wait_order"), rs.getInt("wait_position"))
        );
        if (rows.isEmpty()) {
            throw new IllegalStateException("Failed to enqueue pooled waitlist registration for event " + eventId);
        }
        return rows.get(0);
    }

    Optional<EventPreconditionSnapshot> findEventPreconditionSnapshot(UUID eventId) {
        String sql = """
                SELECT id, status, registration_deadline, registration_closed_early
                FROM events
                WHERE id = :eventId
                """;
        List<EventPreconditionSnapshot> rows = jdbcTemplate.query(
                sql,
                new MapSqlParameterSource("eventId", eventId),
                (rs, rowNum) -> new EventPreconditionSnapshot(
                        rs.getObject("id", UUID.class),
                        EventStatus.valueOf(rs.getString("status")),
                        toInstant(rs.getTimestamp("registration_deadline")),
                        rs.getBoolean("registration_closed_early")
                )
        );
        return rows.stream().findFirst();
    }

    Optional<LockedEventSnapshot> lockEventForRegistration(UUID eventId) {
        String sql = """
                SELECT id, status, registration_deadline, registration_closed_early,
                       quota_total, registered_count, next_wait_order
                FROM events
                WHERE id = :eventId
                FOR UPDATE
                """;
        List<LockedEventSnapshot> rows = jdbcTemplate.query(
                sql,
                new MapSqlParameterSource("eventId", eventId),
                (rs, rowNum) -> new LockedEventSnapshot(
                        rs.getObject("id", UUID.class),
                        EventStatus.valueOf(rs.getString("status")),
                        toInstant(rs.getTimestamp("registration_deadline")),
                        rs.getBoolean("registration_closed_early"),
                        rs.getInt("quota_total"),
                        rs.getInt("registered_count"),
                        rs.getLong("next_wait_order")
                )
        );
        return rows.stream().findFirst();
    }

    Optional<LockedEventForCancelSnapshot> lockEventForCancel(UUID eventId) {
        String sql = """
                SELECT id, title, status, start_at, registration_deadline, registration_closed_early,
                       quota_total, registered_count
                FROM events
                WHERE id = :eventId
                FOR UPDATE
                """;
        List<LockedEventForCancelSnapshot> rows = jdbcTemplate.query(
                sql,
                new MapSqlParameterSource("eventId", eventId),
                (rs, rowNum) -> new LockedEventForCancelSnapshot(
                        rs.getObject("id", UUID.class),
                        rs.getString("title"),
                        EventStatus.valueOf(rs.getString("status")),
                        toInstant(rs.getTimestamp("start_at")),
                        toInstant(rs.getTimestamp("registration_deadline")),
                        rs.getBoolean("registration_closed_early"),
                        rs.getInt("quota_total"),
                        rs.getInt("registered_count")
                )
        );
        return rows.stream().findFirst();
    }

    Optional<RegistrationRow> findActiveRegistration(UUID eventId, UUID studentId) {
        String sql = """
                SELECT id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at
                FROM registrations
                WHERE event_id = :eventId
                  AND student_id = :studentId
                  AND status IN ('REGISTERED', 'WAITING_LIST')
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER);
        List<RegistrationRow> rows = jdbcTemplate.query(sql, params, this::mapRegistrationRow);
        return rows.stream().findFirst();
    }

    Optional<RegistrationRow> lockActiveRegistration(UUID eventId, UUID studentId) {
        String sql = """
                SELECT id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at
                FROM registrations
                WHERE event_id = :eventId
                  AND student_id = :studentId
                  AND status IN ('REGISTERED', 'WAITING_LIST')
                FOR UPDATE
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER);
        List<RegistrationRow> rows = jdbcTemplate.query(sql, params, this::mapRegistrationRow);
        return rows.stream().findFirst();
    }

    Optional<RegistrationRow> findLatestRegistration(UUID eventId, UUID studentId) {
        String sql = """
                SELECT id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at
                FROM registrations
                WHERE event_id = :eventId
                  AND student_id = :studentId
                ORDER BY CASE WHEN status IN ('REGISTERED', 'WAITING_LIST') THEN 0 ELSE 1 END ASC,
                         created_at DESC,
                         id DESC
                LIMIT 1
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER);
        List<RegistrationRow> rows = jdbcTemplate.query(sql, params, this::mapRegistrationRow);
        return rows.stream().findFirst();
    }

    Optional<String> findBlockingAttendanceStatus(UUID eventId, UUID studentId) {
        String sql = """
                SELECT status
                FROM attendances
                WHERE event_id = :eventId
                  AND student_id = :studentId
                  AND status IN ('ACCEPTED', 'PENDING')
                ORDER BY CASE WHEN status = 'ACCEPTED' THEN 0 ELSE 1 END ASC
                LIMIT 1
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER);
        List<String> rows = jdbcTemplate.query(sql, params, (rs, rowNum) -> rs.getString("status"));
        return rows.stream().findFirst();
    }

    Optional<ActiveRestrictionSummary> findActiveRestriction(UUID studentId, Instant now) {
        String sql = """
                SELECT id, source_event_id, banned_until
                FROM student_restrictions
                WHERE student_id = :studentId
                  AND lifted_at IS NULL
                  AND paused_by_appeal_id IS NULL
                  AND banned_until > :now
                ORDER BY banned_until DESC, created_at DESC, id DESC
                LIMIT 1
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        List<ActiveRestrictionSummary> rows = jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> new ActiveRestrictionSummary(
                        rs.getObject("id", UUID.class),
                        rs.getObject("source_event_id", UUID.class),
                        toInstant(rs.getTimestamp("banned_until"))
                )
        );
        return rows.stream().findFirst();
    }

    boolean hasActiveRestriction(UUID studentId, Instant now) {
        String sql = """
                SELECT EXISTS (
                    SELECT 1
                    FROM student_restrictions
                    WHERE student_id = :studentId
                      AND lifted_at IS NULL
                      AND paused_by_appeal_id IS NULL
                      AND banned_until > :now
                )
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        Boolean exists = jdbcTemplate.queryForObject(sql, params, Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    boolean isClassInEventAudience(UUID eventId, UUID classId) {
        String sql = """
                SELECT EXISTS (
                    SELECT 1
                    FROM event_audience
                    WHERE event_id = :eventId
                      AND class_id = :classId
                )
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("classId", classId, Types.OTHER);
        Boolean exists = jdbcTemplate.queryForObject(sql, params, Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    Optional<EventPoolMatcher.StudentScopeProfile> findStudentScopeProfile(UUID studentId, UUID classId) {
        String sql = """
                SELECT c.id AS class_id,
                       c.code AS class_code,
                       c.faculty_name,
                       c.cohort_year,
                       d.code AS department_code,
                       d.name AS department_name,
                       sp.intake_no AS profile_intake_no,
                       sp.department_code AS profile_department_code
                FROM org_class c
                LEFT JOIN org_department d ON c.department_id = d.id
                LEFT JOIN student_profile sp ON sp.user_id = :studentId
                WHERE c.id = :classId
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("classId", classId, Types.OTHER);
        List<EventPoolMatcher.StudentScopeProfile> rows = jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> new EventPoolMatcher.StudentScopeProfile(
                        rs.getObject("class_id", UUID.class),
                        rs.getString("class_code"),
                        rs.getString("faculty_name"),
                        getNullableShort(rs, "cohort_year"),
                        rs.getString("department_code"),
                        rs.getString("department_name"),
                        getNullableShort(rs, "profile_intake_no"),
                        rs.getString("profile_department_code")
                )
        );
        return rows.stream().findFirst();
    }

    List<EventPoolRow> lockEventPools(UUID eventId) {
        String sql = """
                SELECT id, event_id, scope_type, scope_ref, capacity, used,
                       priority, allow_overflow, is_mandatory, reserved_until
                FROM event_pools
                WHERE event_id = :eventId
                ORDER BY priority ASC, id ASC
                FOR UPDATE
                """;
        return jdbcTemplate.query(
                sql,
                new MapSqlParameterSource("eventId", eventId),
                this::mapEventPoolRow
        );
    }

    Optional<EventPoolRow> lockEventPoolById(UUID eventId, UUID poolId) {
        String sql = """
                SELECT id, event_id, scope_type, scope_ref, capacity, used,
                       priority, allow_overflow, is_mandatory, reserved_until
                FROM event_pools
                WHERE id = :poolId
                  AND event_id = :eventId
                FOR UPDATE
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("poolId", poolId, Types.OTHER)
                .addValue("eventId", eventId, Types.OTHER);
        List<EventPoolRow> rows = jdbcTemplate.query(
                sql,
                params,
                this::mapEventPoolRow
        );
        return rows.stream().findFirst();
    }

    int incrementPoolUsed(UUID poolId) {
        String sql = """
                UPDATE event_pools
                SET used = used + 1
                WHERE id = :poolId AND used < capacity
                """;
        return jdbcTemplate.update(sql, new MapSqlParameterSource("poolId", poolId));
    }

    int decrementPoolUsed(UUID poolId) {
        String sql = """
                UPDATE event_pools
                SET used = used - 1
                WHERE id = :poolId AND used > 0
                """;
        return jdbcTemplate.update(sql, new MapSqlParameterSource("poolId", poolId));
    }

    int incrementEventRegisteredCount(UUID eventId) {
        String sql = """
                UPDATE events
                SET registered_count = registered_count + 1
                WHERE id = :eventId AND registered_count < quota_total
                """;
        return jdbcTemplate.update(sql, new MapSqlParameterSource("eventId", eventId));
    }

    int decrementEventRegisteredCount(UUID eventId) {
        String sql = """
                UPDATE events
                SET registered_count = registered_count - 1
                WHERE id = :eventId AND registered_count > 0
                """;
        return jdbcTemplate.update(sql, new MapSqlParameterSource("eventId", eventId));
    }

    int markRegistrationCancelled(UUID registrationId, RegistrationStatus expectedStatus, Instant now) {
        String sql = """
                UPDATE registrations
                SET status = 'CANCELLED',
                    updated_at = :now
                WHERE id = :id
                  AND status = :expectedStatus
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", registrationId, Types.OTHER)
                .addValue("expectedStatus", expectedStatus.name(), Types.VARCHAR)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        return jdbcTemplate.update(sql, params);
    }

    Optional<RegistrationRow> lockNextWaitlistCandidateSkipLocked(
            UUID eventId,
            UUID poolId,
            Collection<UUID> excludedIds
    ) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER);
        StringBuilder sql = new StringBuilder("""
                SELECT id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at
                FROM registrations
                WHERE event_id = :eventId
                  AND status = 'WAITING_LIST'
                """);
        if (poolId == null) {
            sql.append("  AND pool_id IS NULL\n");
        } else {
            params.addValue("poolId", poolId, Types.OTHER);
            sql.append("  AND pool_id = :poolId\n");
        }
        if (excludedIds != null && !excludedIds.isEmpty()) {
            params.addValue("excludedIds", excludedIds);
            sql.append("  AND id NOT IN (:excludedIds)\n");
        }
        sql.append("""
                ORDER BY wait_order ASC NULLS LAST, created_at ASC, id ASC
                FOR UPDATE SKIP LOCKED
                LIMIT 1
                """);
        List<RegistrationRow> rows = jdbcTemplate.query(sql.toString(), params, this::mapRegistrationRow);
        return rows.stream().findFirst();
    }

    int promoteRegistrationToRegistered(UUID registrationId, Instant now) {
        String sql = """
                UPDATE registrations
                SET status = 'REGISTERED',
                    wait_order = NULL,
                    waiting_at = NULL,
                    updated_at = :now
                WHERE id = :id
                  AND status = 'WAITING_LIST'
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", registrationId, Types.OTHER)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        return jdbcTemplate.update(sql, params);
    }

    long allocateNextWaitOrder(UUID eventId) {
        String sql = """
                UPDATE events
                SET next_wait_order = next_wait_order + 1
                WHERE id = :eventId
                RETURNING next_wait_order
                """;
        Long value = jdbcTemplate.queryForObject(sql, new MapSqlParameterSource("eventId", eventId), Long.class);
        if (value == null) {
            throw new IllegalStateException("Failed to allocate next_wait_order for event " + eventId);
        }
        return value;
    }

    int insertRegistration(
            UUID id,
            UUID eventId,
            UUID studentId,
            RegistrationStatus status,
            UUID poolId,
            Instant waitingAt,
            Long waitOrder,
            Instant now
    ) {
        String sql = """
                INSERT INTO registrations (
                    id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at, updated_at
                )
                VALUES (
                    :id, :eventId, :studentId, :status, :poolId, :waitingAt, :waitOrder, :now, :now
                )
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", id, Types.OTHER)
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("status", status.name(), Types.VARCHAR)
                .addValue("poolId", poolId, Types.OTHER)
                .addValue("waitingAt", waitingAt != null ? Timestamp.from(waitingAt) : null, Types.TIMESTAMP)
                .addValue("waitOrder", waitOrder, Types.BIGINT)
                .addValue("now", Timestamp.from(now), Types.TIMESTAMP);
        return jdbcTemplate.update(sql, params);
    }

    int computeWaitPosition(UUID eventId, UUID poolId, long waitOrder) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId, Types.OTHER)
                .addValue("waitOrder", waitOrder, Types.BIGINT);

        String sql;
        if (poolId == null) {
            sql = """
                    SELECT COUNT(*) + 1
                    FROM registrations
                    WHERE event_id = :eventId
                      AND pool_id IS NULL
                      AND status = 'WAITING_LIST'
                      AND wait_order < :waitOrder
                    """;
        } else {
            params.addValue("poolId", poolId, Types.OTHER);
            sql = """
                    SELECT COUNT(*) + 1
                    FROM registrations
                    WHERE event_id = :eventId
                      AND pool_id = :poolId
                      AND status = 'WAITING_LIST'
                      AND wait_order < :waitOrder
                    """;
        }
        Integer position = jdbcTemplate.queryForObject(sql, params, Integer.class);
        return position != null ? position : 1;
    }

    Optional<UUID> findRegistrationIdByIdempotencyKey(UUID eventId, UUID studentId, String idempotencyKey) {
        return findRegistrationIdByAuditActionAndIdempotencyKey("REGISTRATION_CREATE", eventId, studentId, idempotencyKey);
    }

    Optional<UUID> findCancelledRegistrationIdByIdempotencyKey(UUID eventId, UUID studentId, String idempotencyKey) {
        return findRegistrationIdByAuditActionAndIdempotencyKey("REGISTRATION_CANCEL", eventId, studentId, idempotencyKey);
    }

    private Optional<UUID> findRegistrationIdByAuditActionAndIdempotencyKey(
            String action,
            UUID eventId,
            UUID studentId,
            String idempotencyKey
    ) {
        String sql = """
                SELECT target_id
                FROM audit_logs
                WHERE actor_id = :studentId
                  AND action = :action
                  AND target_type = 'REGISTRATION'
                  AND outcome = 'SUCCESS'
                  AND details->>'eventId' = :eventId
                  AND details->>'idempotencyKey' = :idempotencyKey
                ORDER BY occurred_at DESC
                LIMIT 1
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("studentId", studentId, Types.OTHER)
                .addValue("action", action, Types.VARCHAR)
                .addValue("eventId", eventId.toString(), Types.VARCHAR)
                .addValue("idempotencyKey", idempotencyKey, Types.VARCHAR);
        List<String> targetIds = jdbcTemplate.query(sql, params, (rs, rowNum) -> rs.getString("target_id"));
        if (targetIds.isEmpty() || targetIds.get(0) == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(targetIds.get(0)));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    Optional<RegistrationRow> findRegistrationById(UUID registrationId) {
        String sql = """
                SELECT id, event_id, student_id, status, pool_id, waiting_at, wait_order, created_at
                FROM registrations
                WHERE id = :id
                """;
        List<RegistrationRow> rows = jdbcTemplate.query(
                sql,
                new MapSqlParameterSource("id", registrationId),
                this::mapRegistrationRow
        );
        return rows.stream().findFirst();
    }

    private EventPoolRow mapEventPoolRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new EventPoolRow(
                rs.getObject("id", UUID.class),
                rs.getObject("event_id", UUID.class),
                rs.getString("scope_type"),
                rs.getString("scope_ref"),
                rs.getInt("capacity"),
                rs.getInt("used"),
                rs.getInt("priority"),
                rs.getBoolean("allow_overflow"),
                rs.getBoolean("is_mandatory"),
                toInstant(rs.getTimestamp("reserved_until"))
        );
    }

    private RegistrationRow mapRegistrationRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new RegistrationRow(
                rs.getObject("id", UUID.class),
                rs.getObject("event_id", UUID.class),
                rs.getObject("student_id", UUID.class),
                RegistrationStatus.valueOf(rs.getString("status")),
                rs.getObject("pool_id", UUID.class),
                toInstant(rs.getTimestamp("waiting_at")),
                getNullableLong(rs, "wait_order"),
                toInstant(rs.getTimestamp("created_at"))
        );
    }

    private static ActiveRestrictionSummary mapOptionalRestriction(java.sql.ResultSet rs) throws java.sql.SQLException {
        UUID restrictionId = rs.getObject("restriction_id", UUID.class);
        if (restrictionId == null) {
            return null;
        }
        return new ActiveRestrictionSummary(
                restrictionId,
                rs.getObject("restriction_source_event_id", UUID.class),
                toInstant(rs.getTimestamp("restriction_banned_until"))
        );
    }

    private static RegistrationRow mapOptionalActiveRegistration(java.sql.ResultSet rs) throws java.sql.SQLException {
        UUID activeRegId = rs.getObject("active_reg_id", UUID.class);
        if (activeRegId == null) {
            return null;
        }
        return new RegistrationRow(
                activeRegId,
                rs.getObject("active_reg_event_id", UUID.class),
                rs.getObject("active_reg_student_id", UUID.class),
                RegistrationStatus.valueOf(rs.getString("active_reg_status")),
                rs.getObject("active_reg_pool_id", UUID.class),
                toInstant(rs.getTimestamp("active_reg_waiting_at")),
                getNullableLong(rs, "active_reg_wait_order"),
                toInstant(rs.getTimestamp("active_reg_created_at"))
        );
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp != null ? timestamp.toInstant() : null;
    }

    private static Short getNullableShort(java.sql.ResultSet rs, String columnLabel) throws java.sql.SQLException {
        short value = rs.getShort(columnLabel);
        return rs.wasNull() ? null : value;
    }

    private static Long getNullableLong(java.sql.ResultSet rs, String columnLabel) throws java.sql.SQLException {
        long value = rs.getLong(columnLabel);
        return rs.wasNull() ? null : value;
    }
}
