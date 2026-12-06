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
import vn.edu.qnu.events.registration.RegistrationAllocationStore.EventPreconditionSnapshot;
import vn.edu.qnu.events.registration.RegistrationAllocationStore.RegistrationRow;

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
