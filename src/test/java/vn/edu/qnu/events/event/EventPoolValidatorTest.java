package vn.edu.qnu.events.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.student.OrgClass;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EventPoolValidatorTest {

    private static final UUID AUDIENCE_CLASS_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_CLASS_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private OrgClassRepository orgClassRepository;
    private EventValidator eventValidator;

    @BeforeEach
    void setUp() {
        orgClassRepository = mock(OrgClassRepository.class);
        eventValidator = new EventValidator(orgClassRepository);
        when(orgClassRepository.existsById(AUDIENCE_CLASS_ID)).thenReturn(true);
        when(orgClassRepository.findAllById(any())).thenReturn(List.of(
                new OrgClass(AUDIENCE_CLASS_ID, "K49CNTT1", "K49 Công nghệ thông tin 1", "Khoa Công nghệ Thông tin", (short) 2024)));
    }

    @Test
    @DisplayName("EventValidator từ chối tổng sức chứa vượt quotaTotal kể cả khi tổng tràn int")
    void rejectsTotalCapacityAboveQuotaWithoutIntegerOverflow() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50,
                        pool(PoolScopeType.LOP, "K49CNTT1", 2_000_000_000, 1, false, true),
                        pool(PoolScopeType.ALL, null, 2_000_000_000, 2, true, false)),
                "pools");
    }

    @Test
    @DisplayName("EventValidator kiểm tra mã lớp của các pool LOP bằng một lần findAllById theo audience")
    void lopPoolsAreCheckedWithASingleAudienceLookup() {
        EventUpsert upsert = upsertWithQuotaAndPools(100,
                pool(PoolScopeType.LOP, "K49CNTT1", 30, 1, false, true),
                pool(PoolScopeType.LOP, "K49CNTT2", 10, 2, false, false));

        assertFieldRejected(upsert, "pools[1].scopeRef");

        verify(orgClassRepository, times(1)).findAllById(Set.of(AUDIENCE_CLASS_ID));
        verify(orgClassRepository, never()).findByCode(any());
    }

    @Test
    @DisplayName("EventValidator không tra cứu lớp đối tượng khi không có pool loại LOP")
    void doesNotLoadAudienceClassesWithoutLopPool() {
        EventUpsert upsert = upsertWithQuotaAndPools(100,
                pool(PoolScopeType.ALL, null, 20, 1, true, false),
                pool(PoolScopeType.KHOA, "Khoa Công nghệ Thông tin", 30, 2, true, false));

        assertThatCode(() -> eventValidator.validate(upsert)).doesNotThrowAnyException();
        verify(orgClassRepository, never()).findAllById(any());
    }

    @Test
    @DisplayName("EventValidator chấp nhận pool LOP đúng mã lớp trong audience cùng pool ALL, KHOA, KHOI, CLB")
    void acceptsValidPools() {
        EventUpsert upsert = upsertWithQuotaAndPools(100,
                pool(PoolScopeType.LOP, "K49CNTT1", 30, 1, false, true),
                pool(PoolScopeType.ALL, null, 20, 2, true, false),
                pool(PoolScopeType.KHOA, "Khoa Công nghệ Thông tin", 30, 3, true, false),
                pool(PoolScopeType.KHOI, "K49", 10, 4, true, false),
                pool(PoolScopeType.CLB, "CLB AI", 10, 5, true, false));

        assertThatCode(() -> eventValidator.validate(upsert)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("EventValidator chấp nhận khi tổng sức chứa pool bằng đúng quotaTotal")
    void acceptsTotalCapacityEqualToQuota() {
        EventUpsert upsert = upsertWithQuotaAndPools(50,
                pool(PoolScopeType.LOP, "K49CNTT1", 30, 1, false, false),
                pool(PoolScopeType.ALL, null, 20, 2, true, false));

        assertThatCode(() -> eventValidator.validate(upsert)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "pool {0} thiếu scopeRef bị từ chối")
    @EnumSource(value = PoolScopeType.class, names = {"LOP", "KHOA", "KHOI", "CLB"})
    void rejectsBlankScopeRefForScopedPools(PoolScopeType type) {
        assertFieldRejected(
                upsertWithQuotaAndPools(50, pool(type, "   ", 10, 1, false, false)),
                "pools[0].scopeRef");
    }

    @Test
    @DisplayName("EventValidator từ chối pool thiếu scopeType")
    void rejectsMissingScopeType() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50, pool(null, "K49CNTT1", 10, 1, false, false)),
                "pools[0].scopeType");
    }

    @Test
    @DisplayName("EventValidator từ chối pool có capacity nhỏ hơn 1 hoặc thiếu capacity")
    void rejectsInvalidCapacity() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50, pool(PoolScopeType.ALL, null, 0, 1, false, false)),
                "pools[0].capacity");
        assertFieldRejected(
                upsertWithQuotaAndPools(50, pool(PoolScopeType.ALL, null, null, 1, false, false)),
                "pools[0].capacity");
    }

    @Test
    @DisplayName("EventValidator từ chối pool có priority nhỏ hơn 1")
    void rejectsInvalidPriority() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50, pool(PoolScopeType.ALL, null, 10, 0, false, false)),
                "pools[0].priority");
    }

    @Test
    @DisplayName("EventValidator từ chối pool vừa bắt buộc vừa cho phép mượn chỗ")
    void rejectsMandatoryPoolThatAllowsOverflow() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50, pool(PoolScopeType.LOP, "K49CNTT1", 10, 1, true, true)),
                "pools[0].isMandatory");
    }

    @Test
    @DisplayName("EventValidator từ chối khi tổng sức chứa pool vượt quotaTotal")
    void rejectsTotalCapacityAboveQuota() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50,
                        pool(PoolScopeType.LOP, "K49CNTT1", 30, 1, false, false),
                        pool(PoolScopeType.ALL, null, 21, 2, true, false)),
                "pools");
    }

    @Test
    @DisplayName("EventValidator từ chối hai pool trùng phạm vi")
    void rejectsDuplicatedScope() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50,
                        pool(PoolScopeType.LOP, "K49CNTT1", 10, 1, false, false),
                        pool(PoolScopeType.ALL, null, 10, 2, true, false),
                        pool(PoolScopeType.LOP, "K49CNTT1", 10, 3, false, false)),
                "pools[2].scopeRef");
        assertFieldRejected(
                upsertWithQuotaAndPools(50,
                        pool(PoolScopeType.ALL, null, 10, 1, true, false),
                        pool(PoolScopeType.ALL, "ALL", 10, 2, true, false)),
                "pools[1].scopeRef");
    }

    @Test
    @DisplayName("EventValidator từ chối hai pool trùng phạm vi khi chỉ khác hoa/thường hoặc khoảng trắng thừa")
    void rejectsDuplicatedScopeIgnoringCaseAndWhitespace() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50,
                        pool(PoolScopeType.KHOA, "CNTT", 10, 1, false, false),
                        pool(PoolScopeType.KHOA, " cntt ", 10, 2, false, false)),
                "pools[1].scopeRef");
    }

    @Test
    @DisplayName("EventValidator từ chối phần tử null trong pools")
    void rejectsNullPool() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50, Collections.singletonList(null)),
                "pools[0]");
    }

    @Test
    @DisplayName("EventValidator từ chối scopeRef dài hơn 100 ký tự")
    void rejectsOverlongScopeRef() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50, pool(PoolScopeType.KHOA, "k".repeat(101), 10, 1, false, false)),
                "pools[0].scopeRef");
    }

    @Test
    @DisplayName("EventValidator từ chối pool LOP có mã lớp không tồn tại hoặc không nằm trong audience")
    void rejectsLopPoolOutsideAudience() {
        assertFieldRejected(
                upsertWithQuotaAndPools(50, pool(PoolScopeType.LOP, "K49NOPE", 10, 1, false, false)),
                "pools[0].scopeRef");
        assertFieldRejected(
                upsertWithQuotaAndPools(50, pool(PoolScopeType.LOP, "K49CNTT2", 10, 1, false, false)),
                "pools[0].scopeRef");
    }

    private static EventPoolUpsert pool(PoolScopeType type, String scopeRef, Integer capacity, Integer priority,
                                        boolean allowOverflow, boolean isMandatory) {
        return new EventPoolUpsert(type, scopeRef, capacity, priority, allowOverflow, isMandatory, null);
    }

    private static EventUpsert upsertWithQuotaAndPools(int quotaTotal, EventPoolUpsert... pools) {
        return upsertWithQuotaAndPools(quotaTotal, List.of(pools));
    }

    private static EventUpsert upsertWithQuotaAndPools(int quotaTotal, List<EventPoolUpsert> pools) {
        Instant start = Instant.parse("2026-12-01T08:00:00Z");
        return new EventUpsert(
                "Hội thảo Test", "Mô tả", "Hội trường A",
                start, start.plusSeconds(3600),
                start.minusSeconds(3600), start.minusSeconds(600), start.plusSeconds(4200),
                AttendanceMethod.DYNAMIC_QR, quotaTotal, Set.of(AUDIENCE_CLASS_ID), "Workshop", 5, null,
                null, null, null, null, null, null, null, null, null, pools
        );
    }

    private void assertFieldRejected(EventUpsert upsert, String field) {
        assertThatThrownBy(() -> eventValidator.validate(upsert))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(apiEx.getDetails()).containsKey("fields");
                    @SuppressWarnings("unchecked")
                    Map<String, String> fields = (Map<String, String>) apiEx.getDetails().get("fields");
                    assertThat(fields).containsKey(field);
                });
    }
}
