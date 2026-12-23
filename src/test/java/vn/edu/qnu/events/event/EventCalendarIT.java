package vn.edu.qnu.events.event;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.qnu.events.admin.AdvisorClassAssignment;
import vn.edu.qnu.events.admin.AdvisorClassAssignmentRepository;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.AuthSession;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.JwtService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;
import vn.edu.qnu.events.support.TestUsers;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventCalendarIT {

    private static final String PATH = "/api/v1/events/calendar";
    private static final UUID K49CNTT1 = EventTestRequests.K49CNTT1;
    private static final UUID K49CNTT2 = EventTestRequests.K49CNTT2;
    // Cửa sổ xa trong tương lai để dữ liệu demo và của các IT khác không lọt vào kết quả.
    private static final Instant WEEK_START = Instant.parse("2040-01-02T00:00:00Z");
    private static final Instant WEEK_END = WEEK_START.plus(7, ChronoUnit.DAYS);
    private static final String CANCEL_REASON = "Hết kinh phí tổ chức";
    private static final List<String> ITEM_FIELDS = List.of("id", "title", "location", "startAt", "endAt",
            "status", "activityType", "activityPoints", "cancelReason", "myRegistrationStatus");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private AuthSessionRepository authSessionRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private AdvisorClassAssignmentRepository advisorClassAssignmentRepository;

    @Autowired
    private EvidenceStoragePort evidenceStorage;

    @Value("${app.seed.demo-password}")
    private String demoPassword;

    private String ownerToken;
    private String studentToken;
    private String adminToken;
    private UUID ownerId;
    private UUID studentId;
    private UUID adminId;
    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdClassIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ownerToken = login("owner01");
        studentToken = login("sv001");
        adminToken = login("admin01");
        ownerId = userId("owner01");
        studentId = userId("sv001");
        adminId = userId("admin01");
    }

    @AfterEach
    void tearDown() {
        for (UUID eventId : createdEventIds) {
            EventLifecycleTestSupport.deleteEventRows(jdbcClient, evidenceStorage, eventId);
        }
        if (!createdUserIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM advisor_class_assignment WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds).update();
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds).update();
            for (UUID userId : createdUserIds) {
                jdbcClient.sql("DELETE FROM user_role WHERE user_id = :id").param("id", userId).update();
                jdbcClient.sql("DELETE FROM app_user WHERE id = :id").param("id", userId).update();
            }
        }
        for (UUID classId : createdClassIds) {
            jdbcClient.sql("DELETE FROM org_class WHERE id = :id").param("id", classId).update();
        }
    }

    // A. Tham số và quyền truy cập

    @Test
    @DisplayName("QE-105: thiếu view, from hoặc to thì trả 400 VALIDATION_FAILED")
    void missingRequiredParameterReturns400() throws Exception {
        assertBadRequest(get(PATH).param("from", WEEK_START.toString()).param("to", WEEK_END.toString())
                .header("Authorization", "Bearer " + ownerToken));
        assertBadRequest(get(PATH).param("view", "WEEK").param("to", WEEK_END.toString())
                .header("Authorization", "Bearer " + ownerToken));
        assertBadRequest(get(PATH).param("view", "WEEK").param("from", WEEK_START.toString())
                .header("Authorization", "Bearer " + ownerToken));
    }

    @Test
    @DisplayName("QE-105: view ngoài WEEK/MONTH, from không phải thời điểm, as ngoài OWNER/STUDENT/CVHT thì trả 400 kèm details.fields")
    void invalidParameterValueReturns400() throws Exception {
        assertBadRequest(calendar("DAY", WEEK_START, WEEK_END, null, ownerToken))
                .andExpect(jsonPath("$.details.fields.view").exists());
        assertBadRequest(calendar("WEEK", "khong-phai-thoi-diem", WEEK_END.toString(), null, ownerToken))
                .andExpect(jsonPath("$.details.fields.from").exists());
        assertBadRequest(calendar("WEEK", WEEK_START, WEEK_END, "ADMIN", ownerToken))
                .andExpect(jsonPath("$.details.fields.as").exists());
    }

    @Test
    @DisplayName("QE-105: to bằng hoặc trước from thì trả 400 kèm details.fields.to")
    void windowEndingAtOrBeforeStartReturns400() throws Exception {
        assertBadRequest(calendar("WEEK", WEEK_START, WEEK_START, null, ownerToken))
                .andExpect(jsonPath("$.details.fields.to").exists());
        assertBadRequest(calendar("WEEK", WEEK_START, WEEK_START.minusSeconds(1), null, ownerToken))
                .andExpect(jsonPath("$.details.fields.to").exists());
    }

    @Test
    @DisplayName("QE-105: WEEK quá 7 ngày hoặc MONTH quá 42 ngày thì trả 400 kèm details.fields.to")
    void windowLongerThanViewLimitReturns400() throws Exception {
        assertBadRequest(calendar("WEEK", WEEK_START, WEEK_END.plusSeconds(1), null, ownerToken))
                .andExpect(jsonPath("$.details.fields.to").exists());
        assertBadRequest(calendar("MONTH", WEEK_START, WEEK_START.plus(42, ChronoUnit.DAYS).plusSeconds(1), null,
                ownerToken)).andExpect(jsonPath("$.details.fields.to").exists());
    }

    @Test
    @DisplayName("QE-105: WEEK đủ 7 ngày và MONTH đủ 42 ngày được chấp nhận")
    void windowUpToViewLimitIsAccepted() throws Exception {
        assertThat(items(calendar("WEEK", WEEK_START, WEEK_END, null, ownerToken))).isEmpty();
        assertThat(items(calendar("MONTH", WEEK_START, WEEK_START.plus(42, ChronoUnit.DAYS), null, ownerToken)))
                .isEmpty();
    }

    @Test
    @DisplayName("QE-105: khách chưa đăng nhập nhận 401")
    void anonymousGets401() throws Exception {
        mockMvc.perform(get(PATH).param("view", "WEEK").param("from", WEEK_START.toString())
                        .param("to", WEEK_END.toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("QE-105: SYSTEM_ADMIN không có vai trò trong hợp đồng lịch nên nhận 403")
    void systemAdminGets403() throws Exception {
        mockMvc.perform(week(adminToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // B. Chủ sự kiện

    @Test
    @DisplayName("QE-105: chủ sự kiện thấy mọi sự kiện của mình trong cửa sổ, kể cả DRAFT và CANCELLED, sắp theo giờ bắt đầu")
    void ownerSeesOwnEventsOfEveryStatusSortedByStart() throws Exception {
        event(ownerId, "QE-105 bản nháp", EventStatus.DRAFT, at(2, 8), K49CNTT1);
        Event cancelled = cancelledEvent(ownerId, "QE-105 đã hủy", at(3, 10), K49CNTT1);
        event(ownerId, "QE-105 đã công bố", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);
        event(ownerId, "QE-105 cho lớp khác", EventStatus.PUBLISHED, at(1, 10), K49CNTT2);
        event(userId("owner02"), "QE-105 của người khác", EventStatus.PUBLISHED, at(1, 7), K49CNTT1);

        List<Map<String, Object>> items = items(week(ownerToken));

        assertThat(titles(items)).containsExactly(
                "QE-105 đã công bố", "QE-105 cho lớp khác", "QE-105 bản nháp", "QE-105 đã hủy");
        Map<String, Object> cancelledItem = items.get(3);
        assertThat(cancelledItem.keySet()).containsExactlyInAnyOrderElementsOf(ITEM_FIELDS);
        assertThat(cancelledItem).containsEntry("id", cancelled.getId().toString())
                .containsEntry("location", "Hội trường B")
                .containsEntry("status", "CANCELLED")
                .containsEntry("activityType", "Workshop")
                .containsEntry("activityPoints", 5)
                .containsEntry("cancelReason", CANCEL_REASON)
                .containsEntry("myRegistrationStatus", null);
        assertThat(instant(cancelledItem, "startAt")).isEqualTo(at(3, 10));
        assertThat(instant(cancelledItem, "endAt")).isEqualTo(at(3, 12));
        assertThat(items.get(0)).containsEntry("status", "PUBLISHED").containsEntry("cancelReason", null);
    }

    @Test
    @DisplayName("QE-105: cửa sổ là [from, to) — sự kiện vượt biên được tính, sự kiện chạm biên bằng giờ kết thúc hoặc giờ bắt đầu thì không")
    void windowIncludesOnlyEventsOverlappingIt() throws Exception {
        event(ownerId, "Bắt đầu trước tuần", EventStatus.PUBLISHED, WEEK_START.minus(1, ChronoUnit.HOURS), K49CNTT1);
        event(ownerId, "Kết thúc sau tuần", EventStatus.PUBLISHED, WEEK_END.minus(30, ChronoUnit.MINUTES), K49CNTT1);
        event(ownerId, "Kết thúc đúng đầu tuần", EventStatus.PUBLISHED, WEEK_START.minus(2, ChronoUnit.HOURS),
                K49CNTT1);
        event(ownerId, "Bắt đầu đúng cuối tuần", EventStatus.PUBLISHED, WEEK_END, K49CNTT1);
        event(ownerId, "Bắt đầu đúng đầu tuần", EventStatus.PUBLISHED, WEEK_START, K49CNTT1);
        event(ownerId, "Tuần trước", EventStatus.PUBLISHED, WEEK_START.minus(3, ChronoUnit.DAYS), K49CNTT1);

        assertThat(titles(items(week(ownerToken)))).containsExactly(
                "Bắt đầu trước tuần", "Bắt đầu đúng đầu tuần", "Kết thúc sau tuần");
    }

    // C. Sinh viên

    @Test
    @DisplayName("QE-105: sinh viên thấy sự kiện PUBLISHED cho lớp mình kèm trạng thái đăng ký, không thấy DRAFT và lớp khác")
    void studentSeesPublishedEventsOfOwnClassWithRegistrationStatus() throws Exception {
        Event registered = event(ownerId, "QE-105 đã đăng ký", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);
        Event waiting = event(ownerId, "QE-105 đang chờ", EventStatus.PUBLISHED, at(2, 9), K49CNTT1);
        event(ownerId, "QE-105 chưa đăng ký", EventStatus.PUBLISHED, at(3, 9), K49CNTT1);
        event(ownerId, "QE-105 của lớp khác", EventStatus.PUBLISHED, at(1, 10), K49CNTT2);
        event(ownerId, "QE-105 bản nháp", EventStatus.DRAFT, at(1, 11), K49CNTT1);
        register(registered.getId(), studentId, RegistrationStatus.REGISTERED);
        register(waiting.getId(), studentId, RegistrationStatus.WAITING_LIST);

        List<Map<String, Object>> items = items(week(studentToken));

        assertThat(titles(items)).containsExactly("QE-105 đã đăng ký", "QE-105 đang chờ", "QE-105 chưa đăng ký");
        assertThat(items.get(0)).containsEntry("status", "PUBLISHED")
                .containsEntry("myRegistrationStatus", "REGISTERED")
                .containsEntry("cancelReason", null);
        assertThat(items.get(1)).containsEntry("myRegistrationStatus", "WAITING_LIST");
        assertThat(items.get(2)).containsEntry("myRegistrationStatus", null);
        assertThat(titles(items(calendar("WEEK", WEEK_START, WEEK_END, "STUDENT", studentToken))))
                .isEqualTo(titles(items));
    }

    @Test
    @DisplayName("QE-105: sinh viên chỉ thấy sự kiện CANCELLED của lớp mình khi còn dòng đăng ký REGISTERED/WAITING_LIST, kèm lý do hủy")
    void studentSeesCancelledEventOnlyWhileStillRegistered() throws Exception {
        Event stillRegistered = cancelledEvent(ownerId, "QE-105 hủy khi tôi đã đăng ký", at(1, 9), K49CNTT1);
        Event stillWaiting = cancelledEvent(ownerId, "QE-105 hủy khi tôi đang chờ", at(2, 9), K49CNTT1);
        cancelledEvent(ownerId, "QE-105 hủy mà tôi không đăng ký", at(3, 9), K49CNTT1);
        Event registrationCancelledByMe = cancelledEvent(ownerId, "QE-105 hủy sau khi tôi hủy đăng ký", at(4, 9),
                K49CNTT1);
        Event otherClass = cancelledEvent(ownerId, "QE-105 hủy của lớp khác", at(5, 9), K49CNTT2);
        register(stillRegistered.getId(), studentId, RegistrationStatus.REGISTERED);
        register(stillWaiting.getId(), studentId, RegistrationStatus.WAITING_LIST);
        register(registrationCancelledByMe.getId(), studentId, RegistrationStatus.CANCELLED);
        register(otherClass.getId(), studentId, RegistrationStatus.REGISTERED);

        List<Map<String, Object>> items = items(week(studentToken));

        assertThat(titles(items)).containsExactly("QE-105 hủy khi tôi đã đăng ký", "QE-105 hủy khi tôi đang chờ");
        assertThat(items.get(0)).containsEntry("status", "CANCELLED")
                .containsEntry("cancelReason", CANCEL_REASON)
                .containsEntry("myRegistrationStatus", "REGISTERED");
        assertThat(items.get(1)).containsEntry("status", "CANCELLED")
                .containsEntry("cancelReason", CANCEL_REASON)
                .containsEntry("myRegistrationStatus", "WAITING_LIST");
    }

    @Test
    @DisplayName("QE-105: sinh viên chưa có lớp thì nhận danh sách rỗng")
    void studentWithoutClassGetsEmptyCalendar() throws Exception {
        String token = tokenFor(newUser("qe105_noclass_", null, "STUDENT"), null, "STUDENT");
        event(ownerId, "QE-105 cho lớp 1", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);
        event(ownerId, "QE-105 cho lớp 2", EventStatus.PUBLISHED, at(1, 9), K49CNTT2);

        assertThat(items(week(token))).isEmpty();
    }

    @Test
    @DisplayName("QE-105: Ban cán sự lớp vẫn xem lịch theo góc nhìn sinh viên, gọi as=CVHT thì nhận 403")
    void classRepresentativeIsTreatedAsStudent() throws Exception {
        UUID bcsId = newUser("qe105_bcs_", K49CNTT1, "STUDENT", "CLASS_REPRESENTATIVE");
        String token = tokenFor(bcsId, K49CNTT1, "STUDENT", "CLASS_REPRESENTATIVE");
        Event registered = event(ownerId, "QE-105 sự kiện của lớp", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);
        event(ownerId, "QE-105 bản nháp", EventStatus.DRAFT, at(1, 10), K49CNTT1);
        register(registered.getId(), bcsId, RegistrationStatus.REGISTERED);

        List<Map<String, Object>> items = items(week(token));
        assertThat(items).hasSize(1);
        assertThat(items.get(0)).containsEntry("title", "QE-105 sự kiện của lớp")
                .containsEntry("myRegistrationStatus", "REGISTERED");
        mockMvc.perform(calendar("WEEK", WEEK_START, WEEK_END, "CVHT", token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // D. Cố vấn học tập

    @Test
    @DisplayName("QE-105: CVHT thấy sự kiện PUBLISHED và CANCELLED của các lớp được phân công, không thấy DRAFT và lớp khác")
    void advisorSeesPublishedAndCancelledEventsOfAssignedClasses() throws Exception {
        UUID advisorId = newUser("qe105_cvht_", null, "CVHT");
        assign(advisorId, K49CNTT1);
        assign(advisorId, K49CNTT2);
        String token = tokenFor(advisorId, null, "CVHT");
        event(ownerId, "QE-105 công bố lớp 1", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);
        cancelledEvent(ownerId, "QE-105 hủy lớp 1", at(2, 9), K49CNTT1);
        event(ownerId, "QE-105 công bố lớp 2", EventStatus.PUBLISHED, at(3, 9), K49CNTT2);
        event(ownerId, "QE-105 bản nháp lớp 1", EventStatus.DRAFT, at(4, 9), K49CNTT1);
        event(ownerId, "QE-105 công bố lớp chưa phân công", EventStatus.PUBLISHED, at(5, 9), newClass());

        List<Map<String, Object>> items = items(week(token));

        assertThat(titles(items)).containsExactly("QE-105 công bố lớp 1", "QE-105 hủy lớp 1", "QE-105 công bố lớp 2");
        assertThat(items.get(1)).containsEntry("status", "CANCELLED")
                .containsEntry("cancelReason", CANCEL_REASON)
                .containsEntry("myRegistrationStatus", null);
        assertThat(titles(items(calendar("WEEK", WEEK_START, WEEK_END, "CVHT", token)))).isEqualTo(titles(items));
    }

    @Test
    @DisplayName("QE-105: CVHT không còn thấy sự kiện của lớp sau khi phân công bị thu hồi")
    void revokedAdvisorAssignmentNoLongerGrantsAccess() throws Exception {
        UUID advisorId = newUser("qe105_cvht_", null, "CVHT");
        assign(advisorId, K49CNTT1);
        AdvisorClassAssignment revoked = assign(advisorId, K49CNTT2);
        revoked.revoke(Instant.now());
        advisorClassAssignmentRepository.saveAndFlush(revoked);
        event(ownerId, "QE-105 công bố lớp 1", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);
        event(ownerId, "QE-105 công bố lớp 2", EventStatus.PUBLISHED, at(2, 9), K49CNTT2);

        assertThat(titles(items(week(tokenFor(advisorId, null, "CVHT")))))
                .containsExactly("QE-105 công bố lớp 1");
    }

    @Test
    @DisplayName("QE-105: CVHT chưa được phân công lớp thì nhận danh sách rỗng")
    void advisorWithoutAssignmentGetsEmptyCalendar() throws Exception {
        event(ownerId, "QE-105 công bố lớp 1", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);

        assertThat(items(week(tokenFor(newUser("qe105_cvht_", null, "CVHT"), null, "CVHT")))).isEmpty();
    }

    @Test
    @DisplayName("QE-105: người vừa CVHT vừa STUDENT bỏ qua as thì theo góc nhìn CVHT, gọi as=STUDENT thì theo góc nhìn sinh viên")
    void advisorWhoIsAlsoStudentDefaultsToAdvisorScope() throws Exception {
        UUID advisorStudentId = newUser("qe105_cvhtsv_", K49CNTT1, "CVHT", "STUDENT");
        assign(advisorStudentId, K49CNTT2);
        String token = tokenFor(advisorStudentId, K49CNTT1, "CVHT", "STUDENT");
        event(ownerId, "QE-105 cho lớp được phân công", EventStatus.PUBLISHED, at(1, 9), K49CNTT2);
        Event ownClassEvent = event(ownerId, "QE-105 cho lớp của mình", EventStatus.PUBLISHED, at(2, 9), K49CNTT1);
        register(ownClassEvent.getId(), advisorStudentId, RegistrationStatus.REGISTERED);

        assertThat(titles(items(week(token)))).containsExactly("QE-105 cho lớp được phân công");

        List<Map<String, Object>> asStudent = items(calendar("WEEK", WEEK_START, WEEK_END, "STUDENT", token));
        assertThat(titles(asStudent)).containsExactly("QE-105 cho lớp của mình");
        assertThat(asStudent.get(0)).containsEntry("myRegistrationStatus", "REGISTERED");
    }

    @Test
    @DisplayName("QE-214: CVHT chỉ xem sự kiện của lớp được phân công qua lịch; danh sách và chi tiết sự kiện trả 403")
    void advisorReadsAssignedClassEventsOnlyThroughCalendar() throws Exception {
        UUID advisorId = newUser("qe214_cvht_", null, "CVHT");
        assign(advisorId, K49CNTT1);
        String token = tokenFor(advisorId, null, "CVHT");
        Event published = event(ownerId, "QE-214 sự kiện của lớp được cố vấn", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);

        assertThat(titles(items(week(token)))).containsExactly("QE-214 sự kiện của lớp được cố vấn");

        assertForbidden(get("/api/v1/events").header("Authorization", "Bearer " + token));
        assertForbidden(get("/api/v1/events/{id}", published.getId()).header("Authorization", "Bearer " + token));
    }

    @Test
    @DisplayName("QE-214: Ban cán sự lớp không kiêm sinh viên nhận 403 ở danh sách và chi tiết sự kiện")
    void classRepresentativeWithoutStudentRoleCannotListOrReadEvents() throws Exception {
        String token = tokenFor(newUser("qe214_bcs_", K49CNTT1, "CLASS_REPRESENTATIVE"), K49CNTT1, "CLASS_REPRESENTATIVE");
        Event published = event(ownerId, "QE-214 sự kiện để kiểm tra BCS thuần", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);

        assertForbidden(get("/api/v1/events").header("Authorization", "Bearer " + token));
        assertForbidden(get("/api/v1/events/{id}", published.getId()).header("Authorization", "Bearer " + token));
    }

    @Test
    @DisplayName("QE-214: CVHT kiêm sinh viên vẫn xem được danh sách và chi tiết sự kiện theo góc nhìn sinh viên")
    void advisorWhoIsAlsoStudentKeepsStudentAccessToListAndDetail() throws Exception {
        // Danh sách sinh viên phân trang 20 dòng và không có thứ tự nghiệp vụ: lọc theo một tiền tố duy nhất.
        String marker = "QE214S" + System.nanoTime();
        UUID advisorStudentId = newUser("qe214_cvhtsv_", K49CNTT1, "CVHT", "STUDENT");
        String token = tokenFor(advisorStudentId, K49CNTT1, "CVHT", "STUDENT");
        Event published = event(ownerId, marker + " sự kiện cho CVHT kiêm sinh viên", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);

        String body = mockMvc.perform(get("/api/v1/events").param("q", marker)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<String>>read(body, "$.content[*].id")).containsExactly(published.getId().toString());
        mockMvc.perform(get("/api/v1/events/{id}", published.getId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    // E. Người có nhiều vai trò

    @Test
    @DisplayName("QE-105: người hai vai trò bỏ qua as thì thấy sự kiện của mình, as=STUDENT thì thấy lịch sinh viên")
    void dualRoleUserDefaultsToOwnerScopeAndCanSwitchToStudent() throws Exception {
        UUID dualRoleId = newUser("qe105_dual_", K49CNTT1, "EVENT_OWNER", "STUDENT");
        String token = tokenFor(dualRoleId, K49CNTT1, "EVENT_OWNER", "STUDENT");
        event(dualRoleId, "QE-105 nháp của người hai vai trò", EventStatus.DRAFT, at(1, 9), K49CNTT1);
        Event others = event(ownerId, "QE-105 của người khác", EventStatus.PUBLISHED, at(2, 9), K49CNTT1);
        register(others.getId(), dualRoleId, RegistrationStatus.REGISTERED);

        assertThat(titles(items(week(token)))).containsExactly("QE-105 nháp của người hai vai trò");

        List<Map<String, Object>> asStudent = items(calendar("WEEK", WEEK_START, WEEK_END, "STUDENT", token));
        assertThat(titles(asStudent)).containsExactly("QE-105 của người khác");
        assertThat(asStudent.get(0)).containsEntry("myRegistrationStatus", "REGISTERED");
        assertThat(titles(items(calendar("WEEK", WEEK_START, WEEK_END, "OWNER", token))))
                .containsExactly("QE-105 nháp của người hai vai trò");
    }

    @Test
    @DisplayName("QE-105: tài khoản không có vai trò được yêu cầu trong as thì nhận 403")
    void perspectiveRequiresTheMatchingRole() throws Exception {
        event(ownerId, "QE-105 sự kiện để kiểm tra as", EventStatus.PUBLISHED, at(1, 9), K49CNTT1);

        assertForbidden(calendar("WEEK", WEEK_START, WEEK_END, "STUDENT", ownerToken));
        assertForbidden(calendar("WEEK", WEEK_START, WEEK_END, "CVHT", ownerToken));
        assertForbidden(calendar("WEEK", WEEK_START, WEEK_END, "OWNER", studentToken));
        assertForbidden(calendar("WEEK", WEEK_START, WEEK_END, "CVHT", studentToken));
    }

    // Đăng nhập tài khoản demo, mật khẩu lấy từ cấu hình seed để test không chứa literal mật khẩu.
    private String login(String loginId) {
        return authService.login(new LoginRequest(loginId, demoPassword)).accessToken();
    }

    // Tạo phiên và token trực tiếp (không đăng nhập) để không sinh audit_logs tham chiếu tài khoản, sau test xóa được.
    private UUID newUser(String loginPrefix, UUID classId, String... roles) {
        String passwordHash = jdbcClient.sql("SELECT password_hash FROM app_user WHERE login_id = 'owner01'")
                .query(String.class).single();
        AppUser user = appUserRepository.saveAndFlush(new AppUser(UUID.randomUUID(),
                loginPrefix + UUID.randomUUID().toString().substring(0, 8), passwordHash,
                "Người dùng test QE-105", null, classId, new HashSet<>(Arrays.asList(roles))));
        createdUserIds.add(user.getId());
        return user.getId();
    }

    private String tokenFor(UUID userId, UUID classId, String... roles) {
        AuthSession session = authSessionRepository.saveAndFlush(
                new AuthSession(null, userId, Instant.now(), Instant.now().plus(1, ChronoUnit.DAYS)));
        return jwtService.createToken(userId, session.getId(), List.of(roles), classId, session.getExpiresAt());
    }

    private UUID newClass() {
        UUID classId = TestUsers.createOrgClass(jdbcClient, "QE105C" + System.nanoTime(), "Lớp test QE-105");
        createdClassIds.add(classId);
        return classId;
    }

    private AdvisorClassAssignment assign(UUID advisorId, UUID classId) {
        return advisorClassAssignmentRepository.saveAndFlush(
                new AdvisorClassAssignment(advisorId, classId, adminId, Instant.now()));
    }

    private void register(UUID eventId, UUID student, RegistrationStatus status) {
        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), eventId, student, status,
                Instant.now(), Instant.now()));
    }

    private static Instant at(int dayOffset, int hour) {
        return WEEK_START.plus(dayOffset, ChronoUnit.DAYS).plus(hour, ChronoUnit.HOURS);
    }

    private Event event(UUID eventOwnerId, String title, EventStatus status, Instant startAt, UUID classId) {
        return event(eventOwnerId, title, status, startAt, Set.of(classId));
    }

    private Event event(UUID eventOwnerId, String title, EventStatus status, Instant startAt, Set<UUID> classIds) {
        Event event = new Event(UUID.randomUUID(), eventOwnerId, title, "Mô tả cho test QE-105", "Hội trường B",
                startAt, startAt.plus(2, ChronoUnit.HOURS), startAt.minus(2, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES), startAt,
                AttendanceMethod.DYNAMIC_QR, 10, 3, 50, "Workshop", 5, classIds);
        event.setStatus(status);
        if (status == EventStatus.PUBLISHED) {
            event.setPublishedAt(Instant.now());
        }
        return save(event);
    }

    private Event cancelledEvent(UUID eventOwnerId, String title, Instant startAt, UUID classId) {
        Event event = new Event(UUID.randomUUID(), eventOwnerId, title, "Mô tả cho test QE-105", "Hội trường B",
                startAt, startAt.plus(2, ChronoUnit.HOURS), startAt.minus(2, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES), startAt,
                AttendanceMethod.DYNAMIC_QR, 10, 3, 50, "Workshop", 5, Set.of(classId));
        event.setStatus(EventStatus.CANCELLED);
        event.setCancelReason(CANCEL_REASON);
        event.setCancelledAt(Instant.now());
        return save(event);
    }

    private Event save(Event event) {
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private UUID userId(String loginId) {
        return jdbcClient.sql("SELECT id FROM app_user WHERE login_id = :login")
                .param("login", loginId).query(UUID.class).single();
    }

    private MockHttpServletRequestBuilder calendar(
            String view, String from, String to, String perspective, String token) {
        MockHttpServletRequestBuilder request = get(PATH)
                .param("view", view)
                .param("from", from)
                .param("to", to)
                .header("Authorization", "Bearer " + token);
        if (perspective != null) {
            request = request.param("as", perspective);
        }
        return request;
    }

    private MockHttpServletRequestBuilder calendar(
            String view, Instant from, Instant to, String perspective, String token) {
        return calendar(view, from.toString(), to.toString(), perspective, token);
    }

    private MockHttpServletRequestBuilder week(String token) {
        return calendar("WEEK", WEEK_START, WEEK_END, null, token);
    }

    private ResultActions assertBadRequest(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    private void assertForbidden(MockHttpServletRequestBuilder request) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    private List<Map<String, Object>> items(MockHttpServletRequestBuilder request) throws Exception {
        String body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.read(body, "$[*]");
    }

    private static List<String> titles(List<Map<String, Object>> items) {
        return items.stream().map(item -> (String) item.get("title")).toList();
    }

    private static Instant instant(Map<String, Object> item, String field) {
        return Instant.parse(String.valueOf(item.get(field)));
    }
}
