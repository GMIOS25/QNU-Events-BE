package vn.edu.qnu.events.registration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import vn.edu.qnu.events.registration.StudentRestrictionStore.EligibleEventSnapshot;
import vn.edu.qnu.events.registration.StudentRestrictionStore.RestrictionRecord;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StudentRestrictionStoreTest {

    @Mock
    private NamedParameterJdbcTemplate jdbcTemplate;

    private StudentRestrictionStore store;

    @BeforeEach
    void setUp() {
        store = new StudentRestrictionStore(jdbcTemplate);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findDueEventIdsUsesStrictWindowPredicatesAndMapsUuids() throws Exception {
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");
        ResultSet rs = createPgStrictResultSet();
        when(rs.getObject("id", UUID.class)).thenReturn(eventId);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<Object> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        List<UUID> ids = store.findDueEventIds(now, Duration.ofHours(24), 50);

        assertThat(ids).containsExactly(eventId);
        assertThat(sqlCaptor.getValue())
                .contains("status = 'PUBLISHED'")
                .contains("noshow_processed = false")
                .contains("attendance_close_at < :closeCutoff")
                .contains("evidence_deadline IS NULL OR evidence_deadline < :now")
                .contains("LIMIT :batchSize");
        verify(rs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void lockEligibleEventSkipLockedUsesForUpdateSkipLockedAndMapsStrictly() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Instant closeAt = Instant.parse("2026-12-14T10:00:00Z");
        Instant evidenceDeadline = Instant.parse("2026-12-15T16:00:00Z");

        ResultSet rs = createPgStrictResultSet();
        when(rs.getObject("id", UUID.class)).thenReturn(eventId);
        when(rs.getObject("owner_id", UUID.class)).thenReturn(ownerId);
        when(rs.getString("title")).thenReturn("Hội thảo AI");
        when(rs.getTimestamp("attendance_close_at")).thenReturn(Timestamp.from(closeAt));
        when(rs.getTimestamp("evidence_deadline")).thenReturn(Timestamp.from(evidenceDeadline));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<Object> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        Optional<EligibleEventSnapshot> snapshot = store.lockEligibleEventSkipLocked(eventId);

        assertThat(snapshot).contains(new EligibleEventSnapshot(
                eventId, ownerId, "Hội thảo AI", closeAt, evidenceDeadline
        ));
        assertThat(sqlCaptor.getValue())
                .contains("status = 'PUBLISHED'")
                .contains("noshow_processed = false")
                .containsIgnoringCase("FOR UPDATE SKIP LOCKED");
        verify(rs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findMaxActiveBannedUntilHandlesNullAndNonNullTimestamp() throws Exception {
        UUID studentId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");
        Instant maxBannedUntil = Instant.parse("2026-12-25T12:00:00Z");

        ResultSet nonNullRs = createPgStrictResultSet();
        when(nonNullRs.getTimestamp("max_banned_until")).thenReturn(Timestamp.from(maxBannedUntil));
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<Object> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(nonNullRs, 0));
                });

        assertThat(store.findMaxActiveBannedUntil(studentId, now)).contains(maxBannedUntil);
        assertThat(sqlCaptor.getValue())
                .contains("lifted_at IS NULL")
                .contains("paused_by_appeal_id IS NULL")
                .contains("banned_until > :now");

        ResultSet nullRs = createPgStrictResultSet();
        when(nullRs.getTimestamp("max_banned_until")).thenReturn(null);
        when(jdbcTemplate.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<Object> mapper = inv.getArgument(2);
                    return java.util.Collections.singletonList(mapper.mapRow(nullRs, 0));
                });

        assertThat(store.findMaxActiveBannedUntil(studentId, now)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void lockRestrictionByIdMapsAllFieldsStrictlyAndUsesForUpdateOfSr() throws Exception {
        UUID id = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID appealId = UUID.randomUUID();
        Instant bannedUntil = Instant.parse("2026-12-23T12:00:00Z");
        Instant createdAt = Instant.parse("2026-12-16T12:00:00Z");

        ResultSet rs = createPgStrictResultSet();
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getObject("student_id", UUID.class)).thenReturn(studentId);
        when(rs.getObject("source_event_id", UUID.class)).thenReturn(eventId);
        when(rs.getString("source_event_title")).thenReturn("Workshop DevSecOps");
        when(rs.getObject("source_event_owner_id", UUID.class)).thenReturn(ownerId);
        when(rs.getTimestamp("banned_until")).thenReturn(Timestamp.from(bannedUntil));
        when(rs.getObject("paused_by_appeal_id", UUID.class)).thenReturn(appealId);
        when(rs.getObject("lifted_by", UUID.class)).thenReturn(null);
        when(rs.getString("lifted_reason")).thenReturn(null);
        when(rs.getTimestamp("lifted_at")).thenReturn(null);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<Object> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        Optional<RestrictionRecord> locked = store.lockRestrictionById(id);

        assertThat(locked).contains(new RestrictionRecord(
                id,
                studentId,
                eventId,
                "Workshop DevSecOps",
                ownerId,
                bannedUntil,
                appealId,
                null,
                null,
                null,
                createdAt
        ));
        assertThat(sqlCaptor.getValue())
                .contains("JOIN events e ON e.id = sr.source_event_id")
                .containsIgnoringCase("FOR UPDATE OF sr");
        verify(rs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void acquireLocksAndMarkRestrictionLiftedIssueExpectedSql() {
        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID restrictionId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");

        store.acquireAttendanceLock(eventId, studentId);
        store.acquireAppealLock(eventId, studentId);

        ArgumentCaptor<String> lockSqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate, org.mockito.Mockito.times(2))
                .query(lockSqlCaptor.capture(), any(SqlParameterSource.class), any(ResultSetExtractor.class));
        assertThat(lockSqlCaptor.getAllValues().get(0)).contains("pg_advisory_xact_lock").contains("hashtextextended");
        assertThat(lockSqlCaptor.getAllValues().get(1)).contains("pg_advisory_xact_lock").contains("hashtextextended");

        ArgumentCaptor<String> updateSqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.update(updateSqlCaptor.capture(), any(SqlParameterSource.class))).thenReturn(1);

        int updated = store.markRestrictionLifted(restrictionId, ownerId, "Xác nhận tham gia", now);
        assertThat(updated).isEqualTo(1);
        assertThat(updateSqlCaptor.getValue())
                .contains("paused_by_appeal_id = NULL")
                .contains("lifted_at IS NULL");
    }

    @Test
    @SuppressWarnings("unchecked")
    void findActiveOrPausedByStudentIdFiltersAndOrdersDeterministicallyWithStrictMapping() throws Exception {
        UUID id = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");
        Instant bannedUntil = now.plus(Duration.ofDays(7));
        Instant createdAt = now.minus(Duration.ofHours(1));

        ResultSet rs = createPgStrictResultSet();
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getObject("student_id", UUID.class)).thenReturn(studentId);
        when(rs.getObject("source_event_id", UUID.class)).thenReturn(eventId);
        when(rs.getString("source_event_title")).thenReturn("Hội thảo R9");
        when(rs.getObject("source_event_owner_id", UUID.class)).thenReturn(ownerId);
        when(rs.getTimestamp("banned_until")).thenReturn(Timestamp.from(bannedUntil));
        when(rs.getObject("paused_by_appeal_id", UUID.class)).thenReturn(null);
        when(rs.getObject("lifted_by", UUID.class)).thenReturn(null);
        when(rs.getString("lifted_reason")).thenReturn(null);
        when(rs.getTimestamp("lifted_at")).thenReturn(null);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource> paramCaptor = ArgumentCaptor.forClass(SqlParameterSource.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), paramCaptor.capture(), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<Object> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        List<RestrictionRecord> results = store.findActiveOrPausedByStudentId(studentId, now);

        assertThat(results).containsExactly(new RestrictionRecord(
                id,
                studentId,
                eventId,
                "Hội thảo R9",
                ownerId,
                bannedUntil,
                null,
                null,
                null,
                null,
                createdAt
        ));
        assertThat(sqlCaptor.getValue())
                .contains("JOIN events e ON e.id = sr.source_event_id")
                .contains("sr.student_id = :studentId")
                .contains("sr.lifted_at IS NULL")
                .contains("sr.paused_by_appeal_id IS NOT NULL OR sr.banned_until > :now")
                .contains("ORDER BY CASE WHEN sr.paused_by_appeal_id IS NULL THEN 0 ELSE 1 END ASC")
                .contains("sr.banned_until DESC")
                .contains("sr.created_at DESC")
                .contains("sr.id ASC");
        assertThat(paramCaptor.getValue().getValue("studentId")).isEqualTo(studentId);
        assertThat(paramCaptor.getValue().getValue("now")).isEqualTo(Timestamp.from(now));
        verify(rs, never()).getObject(anyString(), eq(Number.class));
    }

    private static ResultSet createPgStrictResultSet() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        lenient().when(rs.getObject(anyString(), eq(Number.class)))
                .thenThrow(new SQLException("conversion to class java.lang.Number from int8 not supported", "22023"));
        return rs;
    }
}
