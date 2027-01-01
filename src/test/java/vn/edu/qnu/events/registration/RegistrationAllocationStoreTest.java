package vn.edu.qnu.events.registration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.registration.EventPoolMatcher.StudentScopeProfile;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.ActiveRestrictionSummary;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.EventPoolRow;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.EventPreconditionSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.InLockContext;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.LockedEventForCancelSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.PreconditionContext;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.RegistrationRow;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.WaitlistInsertResult;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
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
class RegistrationAllocationStoreTest {

    @Mock
    private NamedParameterJdbcTemplate jdbcTemplate;

    private RegistrationAllocationStore store;

    @BeforeEach
    void setUp() {
        store = new RegistrationAllocationStore(jdbcTemplate);
    }

    @Test
    void findStudentScopeProfileMapsNonNullNumericColumnsWithoutNumberClass() throws Exception {
        UUID studentId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        ResultSet rs = createPgStrictResultSet();

        when(rs.getObject("class_id", UUID.class)).thenReturn(classId);
        when(rs.getString("class_code")).thenReturn("K49CNTT1");
        when(rs.getString("faculty_name")).thenReturn("Khoa Công nghệ Thông tin");
        when(rs.getShort("cohort_year")).thenReturn((short) 2024);
        when(rs.getString("department_code")).thenReturn("CNTT");
        when(rs.getString("department_name")).thenReturn("Khoa Công nghệ Thông tin");
        when(rs.getShort("profile_intake_no")).thenReturn((short) 49);
        when(rs.getString("profile_department_code")).thenReturn("CNTT");
        when(rs.wasNull()).thenReturn(false);

        stubSingleRowQuery(rs);

        Optional<StudentScopeProfile> result = store.findStudentScopeProfile(studentId, classId);

        assertThat(result).contains(new StudentScopeProfile(
                classId,
                "K49CNTT1",
                "Khoa Công nghệ Thông tin",
                (short) 2024,
                "CNTT",
                "Khoa Công nghệ Thông tin",
                (short) 49,
                "CNTT"
        ));
        verify(rs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    void findStudentScopeProfileMapsNullNumericColumnsToNull() throws Exception {
        UUID studentId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        ResultSet rs = createPgStrictResultSet();

        when(rs.getObject("class_id", UUID.class)).thenReturn(classId);
        when(rs.getString("class_code")).thenReturn("K49CNTT1");
        when(rs.getString("faculty_name")).thenReturn("Khoa Công nghệ Thông tin");
        when(rs.getShort("cohort_year")).thenReturn((short) 0);
        when(rs.getString("department_code")).thenReturn(null);
        when(rs.getString("department_name")).thenReturn(null);
        when(rs.getShort("profile_intake_no")).thenReturn((short) 0);
        when(rs.getString("profile_department_code")).thenReturn(null);
        when(rs.wasNull()).thenReturn(true, true);

        stubSingleRowQuery(rs);

        Optional<StudentScopeProfile> result = store.findStudentScopeProfile(studentId, classId);

        assertThat(result).isPresent();
        assertThat(result.get().cohortYear()).isNull();
        assertThat(result.get().profileIntakeNo()).isNull();
        verify(rs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    void lockActiveRegistrationMapsNonNullWaitOrderWithoutNumberClass() throws Exception {
        UUID regId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        Instant waitingAt = Instant.parse("2026-12-01T08:00:00Z");
        Instant createdAt = Instant.parse("2026-12-01T08:00:01Z");
        ResultSet rs = createPgStrictResultSet();

        when(rs.getObject("id", UUID.class)).thenReturn(regId);
        when(rs.getObject("event_id", UUID.class)).thenReturn(eventId);
        when(rs.getObject("student_id", UUID.class)).thenReturn(studentId);
        when(rs.getString("status")).thenReturn("WAITING_LIST");
        when(rs.getObject("pool_id", UUID.class)).thenReturn(poolId);
        when(rs.getTimestamp("waiting_at")).thenReturn(Timestamp.from(waitingAt));
        when(rs.getLong("wait_order")).thenReturn(7L);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));
        when(rs.wasNull()).thenReturn(false);

        stubSingleRowQuery(rs);

        Optional<RegistrationRow> result = store.lockActiveRegistration(eventId, studentId);

        assertThat(result).contains(new RegistrationRow(
                regId,
                eventId,
                studentId,
                RegistrationStatus.WAITING_LIST,
                poolId,
                waitingAt,
                7L,
                createdAt
        ));
        verify(rs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    void findRegistrationByIdMapsNullWaitOrderToNull() throws Exception {
        UUID regId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-12-01T08:00:01Z");
        ResultSet rs = createPgStrictResultSet();

        when(rs.getObject("id", UUID.class)).thenReturn(regId);
        when(rs.getObject("event_id", UUID.class)).thenReturn(eventId);
        when(rs.getObject("student_id", UUID.class)).thenReturn(studentId);
        when(rs.getString("status")).thenReturn("REGISTERED");
        when(rs.getObject("pool_id", UUID.class)).thenReturn(null);
        when(rs.getTimestamp("waiting_at")).thenReturn(null);
        when(rs.getLong("wait_order")).thenReturn(0L);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));
        when(rs.wasNull()).thenReturn(true);

        stubSingleRowQuery(rs);

        Optional<RegistrationRow> result = store.findRegistrationById(regId);

        assertThat(result).isPresent();
        assertThat(result.get().poolId()).isNull();
        assertThat(result.get().waitOrder()).isNull();
        assertThat(result.get().status()).isEqualTo(RegistrationStatus.REGISTERED);
        verify(rs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    void findEventPreconditionSnapshotReadsWithoutForUpdateAndHandlesEmpty() throws Exception {
        UUID eventId = UUID.randomUUID();
        Instant deadline = Instant.parse("2026-12-10T10:00:00Z");
        ResultSet rs = createPgStrictResultSet();

        when(rs.getObject("id", UUID.class)).thenReturn(eventId);
        when(rs.getString("status")).thenReturn("PUBLISHED");
        when(rs.getTimestamp("registration_deadline")).thenReturn(Timestamp.from(deadline));
        when(rs.getBoolean("registration_closed_early")).thenReturn(true);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<Object> rowMapper = (RowMapper<Object>) invocation.getArgument(2);
                    return List.of(rowMapper.mapRow(rs, 0));
                });

        Optional<EventPreconditionSnapshot> found = store.findEventPreconditionSnapshot(eventId);
        assertThat(found).contains(new EventPreconditionSnapshot(eventId, EventStatus.PUBLISHED, deadline, true));
        assertThat(sqlCaptor.getValue()).doesNotContainIgnoringCase("FOR UPDATE");

        when(jdbcTemplate.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        assertThat(store.findEventPreconditionSnapshot(eventId)).isEmpty();
    }

    @Test
    void findActiveRegistrationReadsWithoutForUpdateAndMapsNullableWaitOrder() throws Exception {
        UUID regId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        Instant waitingAt = Instant.parse("2026-12-01T08:00:00Z");
        Instant createdAt = Instant.parse("2026-12-01T08:00:01Z");

        ResultSet waitRs = createPgStrictResultSet();
        when(waitRs.getObject("id", UUID.class)).thenReturn(regId);
        when(waitRs.getObject("event_id", UUID.class)).thenReturn(eventId);
        when(waitRs.getObject("student_id", UUID.class)).thenReturn(studentId);
        when(waitRs.getString("status")).thenReturn("WAITING_LIST");
        when(waitRs.getObject("pool_id", UUID.class)).thenReturn(poolId);
        when(waitRs.getTimestamp("waiting_at")).thenReturn(Timestamp.from(waitingAt));
        when(waitRs.getLong("wait_order")).thenReturn(4L);
        when(waitRs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));
        when(waitRs.wasNull()).thenReturn(false);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<Object> rowMapper = (RowMapper<Object>) invocation.getArgument(2);
                    return List.of(rowMapper.mapRow(waitRs, 0));
                });

        Optional<RegistrationRow> waitResult = store.findActiveRegistration(eventId, studentId);
        assertThat(waitResult).contains(new RegistrationRow(
                regId, eventId, studentId, RegistrationStatus.WAITING_LIST, poolId, waitingAt, 4L, createdAt
        ));
        assertThat(sqlCaptor.getValue()).doesNotContainIgnoringCase("FOR UPDATE");
        verify(waitRs, never()).getObject(anyString(), eq(Number.class));

        ResultSet regRs = createPgStrictResultSet();
        when(regRs.getObject("id", UUID.class)).thenReturn(regId);
        when(regRs.getObject("event_id", UUID.class)).thenReturn(eventId);
        when(regRs.getObject("student_id", UUID.class)).thenReturn(studentId);
        when(regRs.getString("status")).thenReturn("REGISTERED");
        when(regRs.getObject("pool_id", UUID.class)).thenReturn(null);
        when(regRs.getTimestamp("waiting_at")).thenReturn(null);
        when(regRs.getLong("wait_order")).thenReturn(0L);
        when(regRs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));
        when(regRs.wasNull()).thenReturn(true);

        stubSingleRowQuery(regRs);
        Optional<RegistrationRow> regResult = store.findActiveRegistration(eventId, studentId);
        assertThat(regResult).isPresent();
        assertThat(regResult.get().waitOrder()).isNull();
        assertThat(regResult.get().status()).isEqualTo(RegistrationStatus.REGISTERED);
        verify(regRs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    void lockEventForCancelAndLockEventPoolByIdMapColumnsStrictly() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        Instant startAt = Instant.parse("2026-12-12T08:00:00Z");
        Instant regDeadline = Instant.parse("2026-12-11T08:00:00Z");
        Instant reservedUntil = Instant.parse("2026-12-10T08:00:00Z");

        ResultSet eventRs = createPgStrictResultSet();
        when(eventRs.getObject("id", UUID.class)).thenReturn(eventId);
        when(eventRs.getString("title")).thenReturn("Hội thảo AI");
        when(eventRs.getString("status")).thenReturn("PUBLISHED");
        when(eventRs.getTimestamp("start_at")).thenReturn(Timestamp.from(startAt));
        when(eventRs.getTimestamp("registration_deadline")).thenReturn(Timestamp.from(regDeadline));
        when(eventRs.getBoolean("registration_closed_early")).thenReturn(false);
        when(eventRs.getInt("quota_total")).thenReturn(50);
        when(eventRs.getInt("registered_count")).thenReturn(12);

        ArgumentCaptor<String> eventSqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(eventSqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<Object> rowMapper = (RowMapper<Object>) invocation.getArgument(2);
                    return List.of(rowMapper.mapRow(eventRs, 0));
                });

        Optional<LockedEventForCancelSnapshot> eventSnap = store.lockEventForCancel(eventId);
        assertThat(eventSnap).contains(new LockedEventForCancelSnapshot(
                eventId, "Hội thảo AI", EventStatus.PUBLISHED, startAt, regDeadline, false, 50, 12
        ));
        assertThat(eventSqlCaptor.getValue()).containsIgnoringCase("FOR UPDATE");
        verify(eventRs, never()).getObject(anyString(), eq(Number.class));

        ResultSet poolRs = createPgStrictResultSet();
        when(poolRs.getObject("id", UUID.class)).thenReturn(poolId);
        when(poolRs.getObject("event_id", UUID.class)).thenReturn(eventId);
        when(poolRs.getString("scope_type")).thenReturn("LOP");
        when(poolRs.getString("scope_ref")).thenReturn("K49CNTT1");
        when(poolRs.getInt("capacity")).thenReturn(20);
        when(poolRs.getInt("used")).thenReturn(5);
        when(poolRs.getInt("priority")).thenReturn(1);
        when(poolRs.getBoolean("allow_overflow")).thenReturn(false);
        when(poolRs.getBoolean("is_mandatory")).thenReturn(true);
        when(poolRs.getTimestamp("reserved_until")).thenReturn(Timestamp.from(reservedUntil));

        ArgumentCaptor<String> poolSqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(poolSqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<Object> rowMapper = (RowMapper<Object>) invocation.getArgument(2);
                    return List.of(rowMapper.mapRow(poolRs, 0));
                });

        Optional<EventPoolRow> poolRow = store.lockEventPoolById(eventId, poolId);
        assertThat(poolRow).contains(new EventPoolRow(
                poolId, eventId, "LOP", "K49CNTT1", 20, 5, 1, false, true, reservedUntil
        ));
        assertThat(poolSqlCaptor.getValue())
                .contains("id = :poolId")
                .contains("event_id = :eventId")
                .containsIgnoringCase("FOR UPDATE");
        verify(poolRs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    void findBlockingAttendanceStatusPrioritizesAcceptedAndHandlesEmpty() {
        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);

        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of("ACCEPTED"));
        assertThat(store.findBlockingAttendanceStatus(eventId, studentId)).contains("ACCEPTED");
        assertThat(sqlCaptor.getValue())
                .contains("FROM attendances")
                .contains("status IN ('ACCEPTED', 'PENDING')")
                .contains("CASE WHEN status = 'ACCEPTED' THEN 0 ELSE 1 END ASC");

        when(jdbcTemplate.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        assertThat(store.findBlockingAttendanceStatus(eventId, studentId)).isEmpty();
    }

    @Test
    void findLatestRegistrationPrioritizesActiveStatusBeforeCreatedAtDesc() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID regId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-12-01T08:00:01Z");

        ResultSet rs = createPgStrictResultSet();
        when(rs.getObject("id", UUID.class)).thenReturn(regId);
        when(rs.getObject("event_id", UUID.class)).thenReturn(eventId);
        when(rs.getObject("student_id", UUID.class)).thenReturn(studentId);
        when(rs.getString("status")).thenReturn("REGISTERED");
        when(rs.getObject("pool_id", UUID.class)).thenReturn(null);
        when(rs.getTimestamp("waiting_at")).thenReturn(null);
        when(rs.getLong("wait_order")).thenReturn(0L);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));
        when(rs.wasNull()).thenReturn(true);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<Object> rowMapper = (RowMapper<Object>) invocation.getArgument(2);
                    return List.of(rowMapper.mapRow(rs, 0));
                });

        Optional<RegistrationRow> latest = store.findLatestRegistration(eventId, studentId);
        assertThat(latest).isPresent();
        assertThat(sqlCaptor.getValue())
                .contains("CASE WHEN status IN ('REGISTERED', 'WAITING_LIST') THEN 0 ELSE 1 END ASC")
                .contains("created_at DESC")
                .contains("id DESC");
    }

    @Test
    void lockNextWaitlistCandidateSkipLockedBuildsPoolAndExcludedSqlProperly() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        UUID excludedId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        Instant waitingAt = Instant.parse("2026-12-01T09:00:00Z");
        Instant createdAt = Instant.parse("2026-12-01T09:00:00Z");

        ResultSet rs = createPgStrictResultSet();
        when(rs.getObject("id", UUID.class)).thenReturn(candidateId);
        when(rs.getObject("event_id", UUID.class)).thenReturn(eventId);
        when(rs.getObject("student_id", UUID.class)).thenReturn(studentId);
        when(rs.getString("status")).thenReturn("WAITING_LIST");
        when(rs.getObject("pool_id", UUID.class)).thenReturn(poolId);
        when(rs.getTimestamp("waiting_at")).thenReturn(Timestamp.from(waitingAt));
        when(rs.getLong("wait_order")).thenReturn(2L);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));
        when(rs.wasNull()).thenReturn(false);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<Object> rowMapper = (RowMapper<Object>) invocation.getArgument(2);
                    return List.of(rowMapper.mapRow(rs, 0));
                });

        Optional<RegistrationRow> withPoolAndExcluded = store.lockNextWaitlistCandidateSkipLocked(
                eventId, poolId, List.of(excludedId)
        );
        assertThat(withPoolAndExcluded).isPresent();
        assertThat(withPoolAndExcluded.get().waitOrder()).isEqualTo(2L);
        assertThat(sqlCaptor.getValue())
                .contains("pool_id = :poolId")
                .contains("id NOT IN (:excludedIds)")
                .containsIgnoringCase("FOR UPDATE SKIP LOCKED")
                .containsIgnoringCase("LIMIT 1");

        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        Optional<RegistrationRow> nullPoolEmptyExcluded = store.lockNextWaitlistCandidateSkipLocked(
                eventId, null, List.of()
        );
        assertThat(nullPoolEmptyExcluded).isEmpty();
        assertThat(sqlCaptor.getValue())
                .contains("pool_id IS NULL")
                .doesNotContain("NOT IN")
                .containsIgnoringCase("FOR UPDATE SKIP LOCKED");
    }

    @Test
    void findPreconditionContextReadsWithoutForUpdateAndMapsRestrictionStrictly() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        UUID restrictionId = UUID.randomUUID();
        UUID sourceEventId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-10T09:00:00Z");
        Instant deadline = Instant.parse("2026-12-10T10:00:00Z");
        Instant bannedUntil = Instant.parse("2026-12-17T09:00:00Z");

        ResultSet rs = createPgStrictResultSet();
        when(rs.getObject("id", UUID.class)).thenReturn(eventId);
        when(rs.getString("status")).thenReturn("PUBLISHED");
        when(rs.getTimestamp("registration_deadline")).thenReturn(Timestamp.from(deadline));
        when(rs.getBoolean("registration_closed_early")).thenReturn(false);
        when(rs.getBoolean("in_audience")).thenReturn(true);
        when(rs.getBoolean("has_pools")).thenReturn(true);
        when(rs.getObject("restriction_id", UUID.class)).thenReturn(restrictionId);
        when(rs.getObject("restriction_source_event_id", UUID.class)).thenReturn(sourceEventId);
        when(rs.getTimestamp("restriction_banned_until")).thenReturn(Timestamp.from(bannedUntil));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<Object> rowMapper = (RowMapper<Object>) invocation.getArgument(2);
                    return List.of(rowMapper.mapRow(rs, 0));
                });

        Optional<PreconditionContext> found = store.findPreconditionContext(eventId, studentId, classId, now);
        assertThat(found).contains(new PreconditionContext(
                eventId,
                EventStatus.PUBLISHED,
                deadline,
                false,
                true,
                true,
                new ActiveRestrictionSummary(restrictionId, sourceEventId, bannedUntil)
        ));
        assertThat(sqlCaptor.getValue())
                .doesNotContainIgnoringCase("FOR UPDATE")
                .contains("CAST(:classId AS uuid)")
                .contains("event_audience")
                .contains("event_pools")
                .contains("student_restrictions");
        verify(rs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    void findInLockContextReadsFreshSnapshotWithoutForUpdateAndMapsNullableJoinsStrictly() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID regId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-10T09:00:00Z");
        Instant createdAt = Instant.parse("2026-12-10T08:00:00Z");

        ResultSet rs = createPgStrictResultSet();
        when(rs.getBoolean("in_audience")).thenReturn(true);
        when(rs.getBoolean("has_pools")).thenReturn(false);
        when(rs.getObject("active_reg_id", UUID.class)).thenReturn(regId);
        when(rs.getObject("active_reg_event_id", UUID.class)).thenReturn(eventId);
        when(rs.getObject("active_reg_student_id", UUID.class)).thenReturn(studentId);
        when(rs.getString("active_reg_status")).thenReturn("REGISTERED");
        when(rs.getObject("active_reg_pool_id", UUID.class)).thenReturn(poolId);
        when(rs.getTimestamp("active_reg_waiting_at")).thenReturn(null);
        when(rs.getLong("active_reg_wait_order")).thenReturn(0L);
        when(rs.getTimestamp("active_reg_created_at")).thenReturn(Timestamp.from(createdAt));
        when(rs.getObject("restriction_id", UUID.class)).thenReturn(null);
        when(rs.wasNull()).thenReturn(true);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<Object> rowMapper = (RowMapper<Object>) invocation.getArgument(2);
                    return List.of(rowMapper.mapRow(rs, 0));
                });

        InLockContext found = store.findInLockContext(eventId, studentId, null, now);
        assertThat(found).isEqualTo(new InLockContext(
                true,
                false,
                new RegistrationRow(regId, eventId, studentId, RegistrationStatus.REGISTERED, poolId, null, null, createdAt),
                null
        ));
        assertThat(sqlCaptor.getValue())
                .doesNotContainIgnoringCase("FOR UPDATE")
                .containsIgnoringCase("LEFT JOIN LATERAL")
                .contains("CAST(:classId AS uuid)");
        verify(rs, never()).getObject(anyString(), eq(Number.class));
    }

    @Test
    void atomicClaimAndWaitlistCtesGuardBothQuotaAndPoolCapacity() {
        UUID eventId = UUID.randomUUID();
        UUID poolId = UUID.randomUUID();
        UUID regId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-10T09:00:00Z");

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);

        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(regId));
        assertThat(store.claimSeatWithoutPoolAtomic(eventId, regId, studentId, now)).isTrue();
        assertThat(sqlCaptor.getValue())
                .contains("registered_count < quota_total")
                .contains("INSERT INTO registrations")
                .doesNotContain("event_pools");

        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        assertThat(store.claimSeatWithPoolAtomic(eventId, poolId, regId, studentId, now)).isFalse();
        assertThat(sqlCaptor.getValue())
                .contains("registered_count < quota_total")
                .contains("used < capacity")
                .contains("FROM updated_event ue")
                .contains("FROM updated_pool up")
                .contains("INSERT INTO registrations");

        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(new WaitlistInsertResult(3L, 2)));
        assertThat(store.enqueueWaitlistWithoutPoolAtomic(eventId, regId, studentId, now))
                .isEqualTo(new WaitlistInsertResult(3L, 2));
        assertThat(sqlCaptor.getValue())
                .contains("next_wait_order = next_wait_order + 1")
                .contains("r.pool_id IS NULL")
                .contains("r.wait_order < i.wait_order");

        when(jdbcTemplate.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(new WaitlistInsertResult(4L, 1)));
        assertThat(store.enqueueWaitlistWithPoolAtomic(eventId, poolId, regId, studentId, now))
                .isEqualTo(new WaitlistInsertResult(4L, 1));
        assertThat(sqlCaptor.getValue())
                .contains("next_wait_order = next_wait_order + 1")
                .contains("r.pool_id = :poolId")
                .contains("r.wait_order < i.wait_order");
    }

    private static ResultSet createPgStrictResultSet() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        lenient().when(rs.getObject(anyString(), eq(Number.class)))
                .thenThrow(new SQLException("conversion to class java.lang.Number from int8 not supported", "22023"));
        return rs;
    }

    @SuppressWarnings("unchecked")
    private void stubSingleRowQuery(ResultSet rs) {
        when(jdbcTemplate.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    RowMapper<Object> rowMapper = (RowMapper<Object>) invocation.getArgument(2);
                    return List.of(rowMapper.mapRow(rs, 0));
                });
    }
}
