package vn.edu.qnu.events.event;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.outbox.OutboxPublisher;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventEditIT {

    private static final UUID K49CNTT1 = EventTestRequests.K49CNTT1;
    private static final UUID K49CNTT2 = EventTestRequests.K49CNTT2;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private EventPoolRepository eventPoolRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private EvidenceStoragePort evidenceStorage;

    @MockitoSpyBean
    private OutboxPublisher outboxPublisher;

    private String ownerToken;
    private String otherOwnerToken;
    private String studentToken;
    private UUID ownerId;
    private UUID extraStudentId;
    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        reset(outboxPublisher);
        ownerToken = login("owner01");
        otherOwnerToken = login("owner02");
        studentToken = login("sv001");
        ownerId = userId("owner01");
        extraStudentId = createStudent("qe102_sv_" + UUID.randomUUID().toString().substring(0, 8));
    }

    @AfterEach
    void tearDown() {
        reset(outboxPublisher);
        for (UUID eventId : createdEventIds) {
            EventLifecycleTestSupport.deleteEventRows(jdbcClient, evidenceStorage, eventId);
        }
        for (UUID userId : createdUserIds) {
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id = :id").param("id", userId).update();
            jdbcClient.sql("DELETE FROM app_user WHERE id = :id AND id NOT IN "
                            + "(SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL)")
                    .param("id", userId).update();
        }
    }

    // ---------- Sửa trường an toàn ----------

    @Test
    @DisplayName("QE-102: sự kiện đã công bố có đăng ký thì sửa được tiêu đề, mô tả và tổng số chỗ; version tăng 1 và có audit")
    void ownerChangesTitleDescriptionAndQuotaOfPublishedEventWithRegistrations() throws Exception {
        Event event = publishedEvent("QE-102 sửa sau công bố", 50);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, null, null);
        setRegisteredCount(event.getId(), 1);
        Map<String, Object> body = currentBody(event.getId());
        body.put("title", "QE-102 tiêu đề mới");
        body.put("description", "Mô tả mới");
        body.put("quotaTotal", 60);

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.title").value("QE-102 tiêu đề mới"))
                .andExpect(jsonPath("$.description").value("Mô tả mới"))
                .andExpect(jsonPath("$.quotaTotal").value(60))
                .andExpect(jsonPath("$.registeredCount").value(1))
                .andExpect(jsonPath("$.version").value(event.getVersion() + 1))
                .andExpect(jsonPath("$.hasRegistrations").value(true));

        assertThat(column(event.getId(), "title")).isEqualTo("QE-102 tiêu đề mới");
        List<Map<String, Object>> audits = auditRows(event.getId(), "EVENT_UPDATE");
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0)).containsEntry("outcome", "SUCCESS");
        Map<String, Object> details = detailsOf(audits.get(0));
        assertThat(detailsOf(auditRows(event.getId(), "EVENT_UPDATE").get(0)).get("changedFields"))
                .isEqualTo(List.of("title", "description", "quotaTotal"));
        assertThat(detailsOf(auditRows(event.getId(), "EVENT_UPDATE").get(0)))
                .containsEntry("quotaTotalFrom", 50).containsEntry("quotaTotalTo", 60);
    }

    @Test
    @DisplayName("QE-226: sự kiện PUBLISHED có đăng ký gửi nguyên 4 trường REQ-EVT-003 và evidenceDeadline (kể cả khoảng trắng đầu/cuối ở participationConditions) khi đổi title/quotaTotal vẫn thành công")
    void publishedEventWithLockedReqEvt003AndEvidenceDeadlineSucceedsWhenSentVerbatim() throws Exception {
        Event event = publishedEvent("QE-226 sự kiện đủ metadata khóa", 50);
        String conditionsWithWhitespace = "  Mang thẻ sinh viên\nCó mặt trước 15 phút  ";
        Instant evidenceDeadline = event.getAttendanceCloseAt().plus(48, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        event.setBannerUrl("https://cdn.qnu.edu.vn/events/qe226-banner.png");
        event.setOrganizerUnit("Khoa Công nghệ thông tin");
        event.setParticipationConditions(conditionsWithWhitespace);
        event.setParticipationFee("Miễn phí");
        event.setEvidenceDeadline(evidenceDeadline);
        event = eventRepository.saveAndFlush(event);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, null, null);
        setRegisteredCount(event.getId(), 1);

        Map<String, Object> body = currentBody(event.getId());
        body.put("title", "QE-226 tiêu đề đã cập nhật");
        body.put("quotaTotal", 65);

        updateEvent(event.getId(), body, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.title").value("QE-226 tiêu đề đã cập nhật"))
                .andExpect(jsonPath("$.quotaTotal").value(65))
                .andExpect(jsonPath("$.bannerUrl").value("https://cdn.qnu.edu.vn/events/qe226-banner.png"))
                .andExpect(jsonPath("$.organizerUnit").value("Khoa Công nghệ thông tin"))
                .andExpect(jsonPath("$.participationConditions").value(conditionsWithWhitespace))
                .andExpect(jsonPath("$.participationFee").value("Miễn phí"))
                .andExpect(jsonPath("$.evidenceDeadline").value(evidenceDeadline.toString()))
                .andExpect(jsonPath("$.version").value(event.getVersion() + 1));
    }

    @Test
    @DisplayName("QE-102: đổi địa điểm của sự kiện đã công bố có đăng ký bị từ chối 409 VERSION_CONFLICT, dữ liệu giữ nguyên")
    void changingLocationOfPublishedEventWithRegistrationsIsRejected() throws Exception {
        Event event = publishedEventWithRegistration("QE-102 đổi địa điểm");
        Map<String, Object> body = currentBody(event.getId());
        body.put("location", "Hội trường C");

        String response = updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(JsonPath.<List<String>>read(response, "$.details.fields")).containsExactly("location");
        assertThat(column(event.getId(), "location")).isEqualTo("Hội trường B");
        assertUpdateDenied(event.getId(), "LOCKED_FIELD_CHANGED", "location");
    }

    @Test
    @DisplayName("QE-102: đổi giờ của sự kiện đã công bố có đăng ký bị từ chối 409 VERSION_CONFLICT")
    void changingScheduleOfPublishedEventWithRegistrationsIsRejected() throws Exception {
        Event event = publishedEventWithRegistration("QE-102 đổi giờ");
        Map<String, Object> body = currentBody(event.getId());
        body.put("startAt", Instant.parse((String) body.get("startAt")).plusSeconds(3600).toString());
        body.put("endAt", Instant.parse((String) body.get("endAt")).plusSeconds(3600).toString());

        String response = updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(JsonPath.<List<String>>read(response, "$.details.fields"))
                .containsExactlyInAnyOrder("startAt", "endAt");
        assertUpdateDenied(event.getId(), "LOCKED_FIELD_CHANGED", "startAt", "endAt");
    }

    @Test
    @DisplayName("QE-102: đổi lớp đối tượng của sự kiện đã công bố có đăng ký bị từ chối 409 VERSION_CONFLICT")
    void changingAudienceOfPublishedEventWithRegistrationsIsRejected() throws Exception {
        Event event = publishedEventWithRegistration("QE-102 đổi lớp đối tượng");
        Map<String, Object> body = currentBody(event.getId());
        body.put("audienceClassIds", List.of(K49CNTT2.toString()));

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        assertUpdateDenied(event.getId(), "LOCKED_FIELD_CHANGED", "audienceClassIds");
    }

    @Test
    @DisplayName("QE-102: mọi trường ngoài tiêu đề, mô tả và sức chứa đều bị khóa khi sự kiện đã công bố có đăng ký")
    void everyFieldOutsideTheSafeOnesIsLocked() throws Exception {
        Event event = publishedEventWithRegistration("QE-102 khóa các trường khác");
        Map<String, Object> body = currentBody(event.getId());
        body.put("attendanceMethod", "GPS");
        body.put("gpsLat", 13.7589);
        body.put("gpsLng", 109.2183);
        body.put("allowedRadiusMeters", 50);
        body.put("activityType", "Hội thảo khác");
        body.put("activityPoints", 10);
        body.put("bannerUrl", "https://example.com/banner.png");
        body.put("allowOfflineSync", false);

        String response = updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(JsonPath.<List<String>>read(response, "$.details.fields")).containsExactlyInAnyOrder(
                "attendanceMethod", "gpsLat", "gpsLng", "allowedRadiusMeters",
                "activityType", "activityPoints", "bannerUrl", "allowOfflineSync");
        assertThat(column(event.getId(), "activity_points")).isEqualTo(5);
        assertThat(column(event.getId(), "allow_offline_sync")).isEqualTo(true);
    }

    @Test
    @DisplayName("QE-102: giảm sức chứa pool xuống dưới số suất đã cấp trả 400 VALIDATION_FAILED")
    void poolCapacityBelowUsedIsRejected() throws Exception {
        Event event = publishedEvent("QE-102 giảm pool dưới used", 10);
        EventPool pool = addPool(event.getId(), PoolScopeType.LOP, "K49CNTT1", 5);
        setPoolUsed(pool.getId(), 2);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, null, null);
        Map<String, Object> body = currentBody(event.getId());
        poolOf(body, 0).put("capacity", 1);

        String response = updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(JsonPath.<Map<String, Object>>read(response, "$.details.fields"))
                .containsKey("pools[0].capacity");
        assertThat(poolCapacity(pool.getId())).isEqualTo(5);
    }

    @Test
    @DisplayName("QE-102: giảm tổng số chỗ xuống dưới số người đã đăng ký trả 400 VALIDATION_FAILED")
    void quotaBelowRegisteredCountIsRejected() throws Exception {
        Event event = publishedEvent("QE-102 giảm quota dưới registered_count", 5);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, null, null);
        register(event.getId(), userId("sv002"), RegistrationStatus.REGISTERED, null, null);
        setRegisteredCount(event.getId(), 2);
        Map<String, Object> body = currentBody(event.getId());
        body.put("quotaTotal", 1);

        String response = updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(JsonPath.<Map<String, Object>>read(response, "$.details.fields")).containsKey("quotaTotal");
        assertThat(column(event.getId(), "quota_total")).isEqualTo(5);
    }

    @Test
    @DisplayName("QE-102: giảm sức chứa và tổng số chỗ vẫn cho phép khi không xuống dưới số đã dùng")
    void decreasingCapacityAndQuotaAboveUsedIsAllowed() throws Exception {
        Event event = publishedEvent("QE-102 giảm còn hợp lệ", 10);
        EventPool pool = addPool(event.getId(), PoolScopeType.LOP, "K49CNTT1", 5);
        setPoolUsed(pool.getId(), 2);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, pool.getId(), null);
        register(event.getId(), userId("sv002"), RegistrationStatus.REGISTERED, null, null);
        register(event.getId(), extraStudentId, RegistrationStatus.REGISTERED, null, null);
        setRegisteredCount(event.getId(), 3);
        Map<String, Object> body = currentBody(event.getId());
        poolOf(body, 0).put("capacity", 3);
        body.put("quotaTotal", 6);

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quotaTotal").value(6))
                .andExpect(jsonPath("$.pools[0].capacity").value(3))
                .andExpect(jsonPath("$.pools[0].used").value(2))
                .andExpect(jsonPath("$.version").value(event.getVersion() + 1));

        assertThat(poolCapacity(pool.getId())).isEqualTo(3);
    }

    @Test
    @DisplayName("QE-102: yêu cầu sửa không gửi pools thì danh sách pool của sự kiện đã công bố được giữ nguyên")
    void poolsOmittedFromRequestAreKept() throws Exception {
        Event event = publishedEventWithRegistration("QE-102 không gửi pools");
        EventPool pool = addPool(event.getId(), PoolScopeType.ALL, "ALL", 5);
        Map<String, Object> body = currentBody(event.getId());
        body.remove("pools");
        body.put("title", "QE-102 đổi tiêu đề, giữ pool");

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pools[0].capacity").value(5));

        assertThat(poolCapacity(pool.getId())).isEqualTo(5);
        assertThat(jdbcClient.sql("SELECT count(*) FROM event_pools WHERE event_id = :id")
                .param("id", event.getId()).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    @DisplayName("QE-102: chỉ được đổi capacity của pool; đổi thứ tự ưu tiên, thêm hoặc bớt pool đều bị từ chối 409")
    void poolStructureIsLockedWhenEventHasRegistrations() throws Exception {
        Event event = publishedEventWithRegistration("QE-102 khóa cấu trúc pool");
        EventPool pool = addPool(event.getId(), PoolScopeType.LOP, "K49CNTT1", 5);

        Map<String, Object> priorityChanged = currentBody(event.getId());
        poolOf(priorityChanged, 0).put("priority", 2);
        String first = updateEvent(event.getId(),priorityChanged, ownerToken)
                .andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<String>>read(first, "$.details.fields")).containsExactly("pools[0].priority");

        Map<String, Object> poolAdded = currentBody(event.getId());
        poolsOf(poolAdded).add(new LinkedHashMap<>(Map.of(
                "scopeType", "ALL", "capacity", 5, "priority", 1, "allowOverflow", false, "isMandatory", false)));
        String second = updateEvent(event.getId(),poolAdded, ownerToken)
                .andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<String>>read(second, "$.details.fields")).containsExactly("pools");

        Map<String, Object> poolRemoved = currentBody(event.getId());
        poolRemoved.put("pools", List.of());
        String third = updateEvent(event.getId(),poolRemoved, ownerToken)
                .andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<String>>read(third, "$.details.fields")).containsExactly("pools");

        assertThat(poolCapacity(pool.getId())).isEqualTo(5);
        assertThat(jdbcClient.sql("SELECT priority FROM event_pools WHERE id = :id")
                .param("id", pool.getId()).query(Integer.class).single()).isEqualTo(1);
    }

    // ---------- Đôn hàng chờ khi tăng sức chứa ----------

    @Test
    @DisplayName("QE-102: tăng tổng số chỗ thì đôn hàng chờ theo đúng thứ tự, thông báo và ghi audit như QE-40")
    void increasingQuotaPromotesWaitingListInFifoOrder() throws Exception {
        Event event = publishedEvent("QE-102 đôn hàng chờ", 1);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, null, null);
        UUID firstWaitingId = register(event.getId(), userId("sv002"), RegistrationStatus.WAITING_LIST, null, 1L);
        register(event.getId(), extraStudentId, RegistrationStatus.WAITING_LIST, null, 2L);
        setRegisteredCount(event.getId(), 1);
        Map<String, Object> body = currentBody(event.getId());
        body.put("quotaTotal", 2);

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quotaTotal").value(2))
                .andExpect(jsonPath("$.registeredCount").value(2))
                .andExpect(jsonPath("$.remainingQuota").value(0));

        assertThat(registrationStatus(firstWaitingId)).isEqualTo("REGISTERED");
        assertThat(jdbcClient.sql("SELECT wait_order FROM registrations WHERE id = :id")
                .param("id", firstWaitingId).query(Long.class).optional()).isEmpty();
        assertThat(waitingStudents(event.getId())).containsExactly(extraStudentId);
        assertThat(column(event.getId(), "registered_count")).isEqualTo(2);
        assertThat(jdbcClient.sql("SELECT count(*) FROM outbox_events WHERE event_type = 'NOTIFY_WAITLIST_PROMOTED' "
                        + "AND payload->>'registrationId' = :regId").param("regId", firstWaitingId.toString())
                .query(Long.class).single()).isEqualTo(1L);
        List<Map<String, Object>> promotedAudits = jdbcClient.sql("""
                        SELECT actor_role, outcome, details FROM audit_logs
                        WHERE action = 'WAITLIST_PROMOTED' AND target_type = 'REGISTRATION' AND target_id = :regId
                        """).param("regId", firstWaitingId.toString()).query().listOfRows();
        assertThat(promotedAudits).hasSize(1);
        assertThat(promotedAudits.get(0)).containsEntry("actor_role", "SYSTEM").containsEntry("outcome", "SUCCESS");
        assertThat(detailsOf(auditRows(event.getId(), "EVENT_UPDATE").get(0))).containsEntry("promotedStudents", 1);
    }

    @Test
    @DisplayName("QE-102: tăng sức chứa một pool thì chỉ đôn hàng chờ của pool đó")
    void increasingPoolCapacityPromotesOnlyThatPoolsWaitlist() throws Exception {
        Event event = publishedEvent("QE-102 tăng sức chứa pool", 10);
        EventPool classPool = addPool(event.getId(), PoolScopeType.LOP, "K49CNTT1", 1, 1);
        addPool(event.getId(), PoolScopeType.ALL, "ALL", 1, 2);
        setPoolUsed(classPool.getId(), 1);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, classPool.getId(), null);
        UUID waitingId = register(event.getId(), userId("sv002"), RegistrationStatus.WAITING_LIST, classPool.getId(), 1L);
        setRegisteredCount(event.getId(), 1);
        Map<String, Object> body = currentBody(event.getId());
        poolOf(body, 0).put("capacity", 2);

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pools[0].capacity").value(2))
                .andExpect(jsonPath("$.pools[0].used").value(2))
                .andExpect(jsonPath("$.registeredCount").value(2));

        assertThat(registrationStatus(waitingId)).isEqualTo("REGISTERED");
        assertThat(poolUsed(classPool.getId())).isEqualTo(2);
    }

    @Test
    @DisplayName("QE-102: tăng sức chứa pool khác thì người chờ ở pool đầy không bị đôn")
    void increasingAnotherPoolDoesNotPromoteFullPoolsWaitlist() throws Exception {
        Event event = publishedEvent("QE-102 tăng pool khác", 10);
        EventPool classPool = addPool(event.getId(), PoolScopeType.LOP, "K49CNTT1", 1, 1);
        addPool(event.getId(), PoolScopeType.ALL, "ALL", 1, 2);
        setPoolUsed(classPool.getId(), 1);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, classPool.getId(), null);
        UUID waitingId = register(event.getId(), userId("sv002"), RegistrationStatus.WAITING_LIST, classPool.getId(), 1L);
        setRegisteredCount(event.getId(), 1);
        Map<String, Object> body = currentBody(event.getId());
        poolOf(body, 1).put("capacity", 5);

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registeredCount").value(1));

        assertThat(registrationStatus(waitingId)).isEqualTo("WAITING_LIST");
    }

    @Test
    @DisplayName("QE-102: người chờ không còn đủ điều kiện bị bỏ qua, người kế tiếp được đôn và có audit skip")
    void ineligibleWaitingStudentIsSkipped() throws Exception {
        Event event = publishedEvent("QE-102 bỏ qua người không đủ điều kiện", 1);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, null, null);
        // sv003 thuộc K49CNTT2, không nằm trong đối tượng của sự kiện
        UUID outsideId = register(event.getId(), userId("sv003"), RegistrationStatus.WAITING_LIST, null, 1L);
        UUID eligibleId = register(event.getId(), userId("sv002"), RegistrationStatus.WAITING_LIST, null, 2L);
        setRegisteredCount(event.getId(), 1);
        Map<String, Object> body = currentBody(event.getId());
        body.put("quotaTotal", 2);

        updateEvent(event.getId(),body, ownerToken).andExpect(status().isOk());

        assertThat(registrationStatus(outsideId)).isEqualTo("WAITING_LIST");
        assertThat(registrationStatus(eligibleId)).isEqualTo("REGISTERED");
        List<Map<String, Object>> skipped = jdbcClient.sql("""
                        SELECT actor_role, outcome, reason_code FROM audit_logs
                        WHERE action = 'WAITLIST_PROMOTE_SKIPPED' AND target_type = 'REGISTRATION' AND target_id = :regId
                        """).param("regId", outsideId.toString()).query().listOfRows();
        assertThat(skipped).hasSize(1);
        assertThat(skipped.get(0)).containsEntry("actor_role", "SYSTEM")
                .containsEntry("outcome", "REJECTED")
                .containsEntry("reason_code", "NOT_IN_AUDIENCE");
    }

    @Test
    @DisplayName("QE-102: quá mốc startAt trừ 12 giờ thì tăng sức chứa không đôn hàng chờ nữa (W2)")
    void capacityIncreaseNearStartDoesNotPromote() throws Exception {
        Instant startAt = Instant.now().plus(1, ChronoUnit.HOURS);
        Event event = save(EventLifecycleTestSupport.newEvent(ownerId, "QE-102 sắp bắt đầu", EventStatus.PUBLISHED,
                startAt.minus(2, ChronoUnit.HOURS), startAt.minus(15, ChronoUnit.MINUTES), startAt, Set.of(K49CNTT1)));
        event.setQuotaTotal(1);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, null, null);
        UUID waitingId = register(event.getId(), userId("sv002"), RegistrationStatus.WAITING_LIST, null, 1L);
        setRegisteredCount(event.getId(), 1);
        Map<String, Object> body = currentBody(event.getId());
        body.put("quotaTotal", 5);

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quotaTotal").value(5))
                .andExpect(jsonPath("$.registeredCount").value(1));

        assertThat(registrationStatus(waitingId)).isEqualTo("WAITING_LIST");
    }

    @Test
    @DisplayName("QE-102: lỗi khi phát thông báo đôn hàng chờ thì rollback toàn bộ lần sửa, gồm cả sức chứa vừa tăng")
    void outboxFailureRollsBackTheWholeEdit() throws Exception {
        Event event = publishedEvent("QE-102 rollback khi đôn hàng chờ lỗi", 1);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, null, null);
        UUID waitingId = register(event.getId(), userId("sv002"), RegistrationStatus.WAITING_LIST, null, 1L);
        setRegisteredCount(event.getId(), 1);
        Map<String, Object> body = currentBody(event.getId());
        body.put("title", "QE-102 tiêu đề sẽ bị hoàn tác");
        body.put("quotaTotal", 2);
        doThrow(new IllegalStateException("Simulated outbox failure"))
                .when(outboxPublisher).publish(eq("NOTIFY_WAITLIST_PROMOTED"), anyMap());

        updateEvent(event.getId(),body, ownerToken).andExpect(status().isInternalServerError());

        assertThat(column(event.getId(), "quota_total")).isEqualTo(1);
        assertThat(column(event.getId(), "title")).isEqualTo("QE-102 rollback khi đôn hàng chờ lỗi");
        assertThat(registrationStatus(waitingId)).isEqualTo("WAITING_LIST");
        assertThat(column(event.getId(), "registered_count")).isEqualTo(1);
        assertThat(auditRows(event.getId(), "EVENT_UPDATE")).isEmpty();
    }

    // ---------- Chưa có đăng ký, đã hủy, kiểm tra chung ----------

    @Test
    @DisplayName("QE-102: sự kiện đã công bố chưa có đăng ký sửa được toàn bộ và trở về bản nháp, phải xem trước và công bố lại")
    void publishedEventWithoutRegistrationsCanBeFullyEditedAndReturnsToDraft() throws Exception {
        Event event = publishedEvent("QE-102 sửa toàn bộ khi chưa có đăng ký", 50);
        Map<String, Object> body = currentBody(event.getId());
        body.put("location", "Hội trường C");
        body.put("startAt", Instant.parse((String) body.get("startAt")).plus(3, ChronoUnit.DAYS).toString());
        body.put("endAt", Instant.parse((String) body.get("endAt")).plus(3, ChronoUnit.DAYS).toString());

        String updated = updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.location").value("Hội trường C"))
                .andExpect(jsonPath("$.hasRegistrations").value(false))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(JsonPath.<Object>read(updated, "$.publishedAt")).isNull();
        assertThat(JsonPath.<Object>read(updated, "$.previewedVersion")).isNull();
        assertThat(column(event.getId(), "status")).isEqualTo("DRAFT");
        mockMvc.perform(get("/api/v1/events/{id}", event.getId())
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/events/{id}/publish", event.getId())
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirm\":true,\"previewVersion\":" + JsonPath.read(updated, "$.version") + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PREVIEW_REQUIRED"));

        Map<String, Object> details = detailsOf(auditRows(event.getId(), "EVENT_UPDATE").get(0));
        assertThat(details).containsEntry("statusFrom", "PUBLISHED").containsEntry("statusTo", "DRAFT");
        assertThat(details.get("changedFields")).isEqualTo(List.of("location", "startAt", "endAt", "status"));
    }

    @Test
    @DisplayName("QE-102: sự kiện đã hủy không sửa được (409 VERSION_CONFLICT) và ghi audit DENIED")
    void cancelledEventCannotBeEdited() throws Exception {
        Instant closeAt = Instant.now().plus(1, ChronoUnit.DAYS);
        Event event = save(EventLifecycleTestSupport.newEvent(ownerId, "QE-102 sự kiện đã hủy", EventStatus.CANCELLED,
                closeAt.minus(2, ChronoUnit.HOURS), closeAt.minus(15, ChronoUnit.MINUTES), closeAt, Set.of(K49CNTT1)));
        Map<String, Object> body = currentBody(event.getId());
        body.put("title", "QE-102 cố sửa sự kiện đã hủy");

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        assertThat(column(event.getId(), "title")).isEqualTo("QE-102 sự kiện đã hủy");
        assertUpdateDenied(event.getId(), "EVENT_CANCELLED");
    }

    @Test
    @DisplayName("QE-102: sửa sự kiện đã công bố với version sai trả 409 VERSION_CONFLICT và không đổi dữ liệu")
    void publishedEditRequiresMatchingVersion() throws Exception {
        Event event = publishedEventWithRegistration("QE-102 sai version");
        Map<String, Object> body = currentBody(event.getId());
        body.put("version", 99);
        body.put("title", "QE-102 tiêu đề không được lưu");

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        assertThat(column(event.getId(), "title")).isEqualTo("QE-102 sai version");
        assertUpdateDenied(event.getId(), "VERSION_CONFLICT");
    }

    @Test
    @DisplayName("QE-102: người không phải chủ sự kiện không sửa được sự kiện đã công bố (403) và không ghi audit")
    void otherOwnerCannotEditPublishedEvent() throws Exception {
        Event event = publishedEventWithRegistration("QE-102 của người khác");
        Map<String, Object> body = currentBody(event.getId());
        body.put("title", "QE-102 cố sửa sự kiện của người khác");

        updateEvent(event.getId(),body, otherOwnerToken)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(auditRows(event.getId(), "EVENT_UPDATE")).isEmpty();
    }

    @Test
    @DisplayName("QE-102: sửa bản nháp cũng được ghi audit EVENT_UPDATE với các trường đã đổi")
    void draftEditIsAudited() throws Exception {
        UUID eventId = createDraft(EventTestRequests.validEvent("QE-102 sửa bản nháp"));
        Map<String, Object> body = currentBody(eventId);
        body.put("title", "QE-102 bản nháp sau khi sửa");

        updateEvent(eventId, body, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.title").value("QE-102 bản nháp sau khi sửa"));

        List<Map<String, Object>> audits = auditRows(eventId, "EVENT_UPDATE");
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0)).containsEntry("outcome", "SUCCESS");
        assertThat(detailsOf(audits.get(0)).get("changedFields")).isEqualTo(List.of("title"));
    }

    @Test
    @DisplayName("QE-102: sửa sự kiện đã công bố vẫn phải qua kiểm tra dữ liệu (400 VALIDATION_FAILED)")
    void validationStillAppliesToPublishedEdit() throws Exception {
        Event event = publishedEventWithRegistration("QE-102 dữ liệu không hợp lệ");
        Map<String, Object> body = currentBody(event.getId());
        body.put("quotaTotal", 0);

        updateEvent(event.getId(),body, ownerToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(column(event.getId(), "quota_total")).isEqualTo(50);
    }

    @Test
    @DisplayName("QE-102: audit của lần sửa bản nháp chỉ ghi pools khi nội dung pool thực sự đổi")
    void draftEditReportsPoolsOnlyWhenPoolContentChanges() throws Exception {
        UUID eventId = createDraft(EventTestRequests.eventWithPools("QE-102 bản nháp có pool",
                EventTestRequests.pool("LOP", "K49CNTT1", 5, 1, false, false)));

        Map<String, Object> titleOnly = currentBody(eventId);
        titleOnly.put("title", "QE-102 bản nháp có pool, đổi tiêu đề");
        updateEvent(eventId, titleOnly, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pools[0].capacity").value(5));

        assertThat(detailsOf(auditRows(eventId, "EVENT_UPDATE").get(0)).get("changedFields"))
                .isEqualTo(List.of("title"));

        Map<String, Object> capacityChanged = currentBody(eventId);
        poolOf(capacityChanged, 0).put("capacity", 8);
        updateEvent(eventId, capacityChanged, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pools[0].capacity").value(8));

        List<Map<String, Object>> audits = auditRows(eventId, "EVENT_UPDATE");
        assertThat(audits).hasSize(2);
        assertThat(detailsOf(audits.get(1)).get("changedFields")).isEqualTo(List.of("pools"));
    }

    // ---------- Helpers ----------

    private UUID createDraft(Map<String, Object> body) throws Exception {
        String created = mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID eventId = UUID.fromString(JsonPath.read(created, "$.id"));
        createdEventIds.add(eventId);
        return eventId;
    }

    private String login(String loginId) {
        return authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
    }

    private UUID createStudent(String loginId) {
        String passwordHash = jdbcClient.sql("SELECT password_hash FROM app_user WHERE login_id = 'owner01'")
                .query(String.class).single();
        AppUser user = appUserRepository.saveAndFlush(new AppUser(UUID.randomUUID(), loginId, passwordHash,
                "QE-102 sinh viên " + loginId, "SV" + loginId.substring(loginId.length() - 8), K49CNTT1,
                Set.of("STUDENT")));
        createdUserIds.add(user.getId());
        return user.getId();
    }

    private Event publishedEvent(String title, int quotaTotal) {
        Instant closeAt = Instant.now().plus(1, ChronoUnit.DAYS);
        Event event = EventLifecycleTestSupport.newEvent(ownerId, title, EventStatus.PUBLISHED,
                closeAt.minus(2, ChronoUnit.HOURS), closeAt.minus(15, ChronoUnit.MINUTES), closeAt, Set.of(K49CNTT1));
        event.setQuotaTotal(quotaTotal);
        return save(event);
    }

    private Event publishedEventWithRegistration(String title) {
        Event event = publishedEvent(title, 50);
        register(event.getId(), userId("sv001"), RegistrationStatus.REGISTERED, null, null);
        setRegisteredCount(event.getId(), 1);
        return event;
    }

    private Event save(Event event) {
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private EventPool addPool(UUID eventId, PoolScopeType scopeType, String scopeRef, int capacity) {
        return addPool(eventId, scopeType, scopeRef, capacity, 1);
    }

    private EventPool addPool(UUID eventId, PoolScopeType scopeType, String scopeRef, int capacity, int priority) {
        return eventPoolRepository.saveAndFlush(
                new EventPool(eventId, scopeType, scopeRef, capacity, priority, false, false, null));
    }

    private UUID register(UUID eventId, UUID studentId, RegistrationStatus status, UUID poolId, Long waitOrder) {
        Registration registration = new Registration(UUID.randomUUID(), eventId, studentId, status, Instant.now(),
                Instant.now());
        registration.setPoolId(poolId);
        registration.setWaitOrder(waitOrder);
        registration.setWaitingAt(waitOrder == null ? null : Instant.now());
        registrationRepository.saveAndFlush(registration);
        return registration.getId();
    }

    private void setRegisteredCount(UUID eventId, int count) {
        jdbcClient.sql("UPDATE events SET registered_count = :count WHERE id = :id")
                .param("count", count).param("id", eventId).update();
    }

    private void setPoolUsed(UUID poolId, int used) {
        jdbcClient.sql("UPDATE event_pools SET used = :used WHERE id = :id").param("used", used).param("id", poolId).update();
    }

    // Lấy chi tiết hiện tại làm thân yêu cầu: đây cũng là cách form của FE gửi (đầy đủ trường kèm version).
    @SuppressWarnings("unchecked")
    private Map<String, Object> currentBody(UUID eventId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/events/{id}", eventId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> map = objectMapper.readValue(body, Map.class);
        map.remove("audienceClasses");
        return map;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> poolOf(Map<String, Object> body, int index) {
        return (Map<String, Object>) ((List<Object>) body.get("pools")).get(index);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> poolsOf(Map<String, Object> body) {
        return (List<Map<String, Object>>) body.get("pools");
    }

    private ResultActions updateEvent(UUID eventId, Map<String, Object> body, String token) throws Exception {
        return mockMvc.perform(put("/api/v1/events/{id}", eventId)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private void assertUpdateDenied(UUID eventId, String reasonCode, String... fields) {
        List<Map<String, Object>> audits = auditRows(eventId, "EVENT_UPDATE");
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0)).containsEntry("outcome", "DENIED").containsEntry("reason_code", reasonCode);
        if (fields.length > 0) {
            assertThat(detailsOf(audits.get(0)).get("fields")).isEqualTo(List.of(fields));
        }
    }

    private UUID userId(String loginId) {
        return jdbcClient.sql("SELECT id FROM app_user WHERE login_id = :login")
                .param("login", loginId).query(UUID.class).single();
    }

    private Object column(UUID eventId, String column) {
        return jdbcClient.sql("SELECT " + column + " AS value FROM events WHERE id = :id")
                .param("id", eventId).query().singleRow().get("value");
    }

    private Object poolCapacity(UUID poolId) {
        return jdbcClient.sql("SELECT capacity FROM event_pools WHERE id = :id").param("id", poolId).query(Integer.class).single();
    }

    private Object poolUsed(UUID poolId) {
        return jdbcClient.sql("SELECT used FROM event_pools WHERE id = :id").param("id", poolId).query(Integer.class).single();
    }

    private String registrationStatus(UUID registrationId) {
        return jdbcClient.sql("SELECT status FROM registrations WHERE id = :id")
                .param("id", registrationId).query(String.class).single();
    }

    private List<UUID> waitingStudents(UUID eventId) {
        return jdbcClient.sql("SELECT student_id FROM registrations WHERE event_id = :id AND status = 'WAITING_LIST'")
                .param("id", eventId).query(UUID.class).list();
    }

    private List<Map<String, Object>> auditRows(UUID eventId, String action) {
        return jdbcClient.sql("""
                        SELECT action, outcome, reason_code, details FROM audit_logs
                        WHERE target_type = 'EVENT' AND target_id = :id AND action = :action
                        ORDER BY occurred_at, id
                        """)
                .param("id", eventId.toString())
                .param("action", action)
                .query().listOfRows();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> detailsOf(Map<String, Object> audit) {
        return objectMapper.readValue(String.valueOf(audit.get("details")), Map.class);
    }
}
