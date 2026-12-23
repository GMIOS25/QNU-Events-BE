package vn.edu.qnu.events.event;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class EventPerspectiveIT {

    private static final UUID K49CNTT1 = EventTestRequests.K49CNTT1;
    private static final String DUAL_ROLE_LOGIN = "qe102_dual_";
    // Tọa độ Hội trường A - Trường Đại học Quy Nhơn, cùng với GpsAttendanceIT
    private static final double QNU_LAT = 13.758900;
    private static final double QNU_LON = 109.218300;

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
    private EvidenceStoragePort evidenceStorage;

    private String ownerToken;
    private String studentToken;
    private String dualRoleToken;
    private UUID ownerId;
    private UUID dualRoleId;
    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ownerToken = login("owner01");
        studentToken = login("sv001");
        ownerId = userId("owner01");
        dualRoleId = createDualRoleUser();
        dualRoleToken = tokenFor(dualRoleId);
    }

    @AfterEach
    void tearDown() {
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

    @Test
    @DisplayName("QE-102: người hai vai trò không gửi as thì vẫn nhận danh sách sự kiện của mình")
    void dualRoleUserKeepsOwnerListByDefault() throws Exception {
        Event ownDraft = event(dualRoleId, "QE-102 nháp của người hai vai trò", EventStatus.DRAFT);
        Event ownPublished = event(dualRoleId, "QE-102 đã công bố của người hai vai trò", EventStatus.PUBLISHED);
        Event otherPublished = event(ownerId, "QE-102 của người khác cho danh sách mặc định", EventStatus.PUBLISHED);

        List<String> ids = listIds(null, dualRoleToken);

        assertThat(ids).contains(ownDraft.getId().toString(), ownPublished.getId().toString())
                .doesNotContain(otherPublished.getId().toString());
    }

    @Test
    @DisplayName("QE-102: người hai vai trò gọi as=STUDENT thì nhận sự kiện đã công bố cho lớp mình, kèm trạng thái đăng ký")
    void dualRoleUserGetsStudentListWithAsStudent() throws Exception {
        // Danh sách sinh viên phân trang 20 dòng và không có thứ tự nghiệp vụ: lọc theo một tiền tố duy nhất để
        // sự kiện của test không bị đẩy khỏi trang đầu bởi sự kiện do lớp IT khác để lại.
        String marker = "QE102S" + System.nanoTime();
        Event ownDraft = event(dualRoleId, marker + " nháp bị ẩn khỏi góc nhìn sinh viên", EventStatus.DRAFT);
        Event ownPublished = event(dualRoleId, marker + " của mình trong danh sách sinh viên", EventStatus.PUBLISHED);
        Event otherPublished = event(ownerId, marker + " của người khác trong danh sách sinh viên", EventStatus.PUBLISHED);
        register(otherPublished.getId(), dualRoleId, RegistrationStatus.REGISTERED);

        List<Map<String, Object>> items = listItems("STUDENT", marker, dualRoleToken);
        List<String> ids = items.stream().map(item -> String.valueOf(item.get("id"))).toList();

        assertThat(ids).contains(ownPublished.getId().toString(), otherPublished.getId().toString())
                .doesNotContain(ownDraft.getId().toString());
        List<Map<String, Object>> othersEvent = items.stream()
                .filter(item -> otherPublished.getId().toString().equals(item.get("id")))
                .toList();

        assertThat(othersEvent).hasSize(1);
        assertThat(othersEvent.get(0)).containsEntry("myRegistrationStatus", "REGISTERED");
    }

    @Test
    @DisplayName("QE-102: người hai vai trò gọi as=OWNER thì nhận danh sách sự kiện của mình")
    void dualRoleUserGetsOwnerListWithAsOwner() throws Exception {
        Event ownDraft = event(dualRoleId, "QE-102 nháp trong danh sách as=OWNER", EventStatus.DRAFT);
        Event otherPublished = event(ownerId, "QE-102 của người khác không có trong as=OWNER", EventStatus.PUBLISHED);

        List<String> ids = listIds("OWNER", dualRoleToken);

        assertThat(ids).contains(ownDraft.getId().toString())
                .doesNotContain(otherPublished.getId().toString());
    }

    @Test
    @DisplayName("QE-102: người hai vai trò mở sự kiện của người khác thì nhận góc nhìn sinh viên thay vì 404")
    void dualRoleUserOpensOthersEventAsStudentByDefault() throws Exception {
        Event otherPublished = event(ownerId, "QE-102 sự kiện của người khác", EventStatus.PUBLISHED);
        register(otherPublished.getId(), dualRoleId, RegistrationStatus.REGISTERED);

        mockMvc.perform(get("/api/v1/events/{id}", otherPublished.getId())
                        .header("Authorization", "Bearer " + dualRoleToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.myRegistrationStatus").value("REGISTERED"))
                .andExpect(jsonPath("$.eligible").value(true));
    }

    @Test
    @DisplayName("QE-102: as=STUDENT trên sự kiện của chính mình thì ẩn tọa độ GPS như với sinh viên thường")
    void asStudentHidesGpsCoordinatesOnOwnEvent() throws Exception {
        Event ownGpsEvent = gpsEvent(dualRoleId, "QE-102 sự kiện GPS của người hai vai trò");

        mockMvc.perform(get("/api/v1/events/{id}", ownGpsEvent.getId()).param("as", "STUDENT")
                        .header("Authorization", "Bearer " + dualRoleToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerId").value(dualRoleId.toString()))
                .andExpect(jsonPath("$.gpsLat").value(nullValue()))
                .andExpect(jsonPath("$.gpsLng").value(nullValue()));
        mockMvc.perform(get("/api/v1/events/{id}", ownGpsEvent.getId())
                        .header("Authorization", "Bearer " + dualRoleToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gpsLat").value(QNU_LAT))
                .andExpect(jsonPath("$.gpsLng").value(QNU_LON));
    }

    @Test
    @DisplayName("QE-102: as=STUDENT thì không thấy bản nháp của chính mình")
    void asStudentHidesOwnDraft() throws Exception {
        Event ownDraft = event(dualRoleId, "QE-102 nháp nhìn từ góc sinh viên", EventStatus.DRAFT);

        mockMvc.perform(get("/api/v1/events/{id}", ownDraft.getId()).param("as", "STUDENT")
                        .header("Authorization", "Bearer " + dualRoleToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("QE-102: tài khoản không có vai trò được yêu cầu trong as thì nhận 403")
    void perspectiveRequiresTheMatchingRole() throws Exception {
        Event ownEvent = event(ownerId, "QE-102 sự kiện để kiểm tra as với vai trò thiếu", EventStatus.PUBLISHED);

        mockMvc.perform(get("/api/v1/events").param("as", "STUDENT")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get("/api/v1/events/{id}", ownEvent.getId()).param("as", "STUDENT")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get("/api/v1/events").param("as", "OWNER")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get("/api/v1/events/{id}", ownEvent.getId()).param("as", "OWNER")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("QE-102: as với giá trị ngoài OWNER và STUDENT trả 400 VALIDATION_FAILED")
    void unknownPerspectiveReturns400() throws Exception {
        mockMvc.perform(get("/api/v1/events").param("as", "ADMIN")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("QE-102: chi tiết sự kiện báo hasRegistrations để giao diện biết trường nào được sửa")
    void detailReportsWhetherEventHasRegistrations() throws Exception {
        Event ownPublished = event(ownerId, "QE-102 kiểm tra hasRegistrations", EventStatus.PUBLISHED);

        detail(ownPublished.getId(), null, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasRegistrations").value(false));

        register(ownPublished.getId(), userId("sv001"), RegistrationStatus.WAITING_LIST);

        detail(ownPublished.getId(), null, ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasRegistrations").value(true));
    }

    @Test
    @DisplayName("QE-215: sự kiện đã hết suất nhưng còn hạn đăng ký có registrationDeadline trong danh sách, đồng nhất với trang chi tiết")
    void listItemCarriesRegistrationDeadlineWhenFullAndWaitlistOpen() throws Exception {
        // Đã bắt đầu, đủ suất nên cổng đăng ký đóng, nhưng hàng chờ còn mở tới hạn đăng ký.
        String marker = "QE215S" + System.nanoTime();
        Instant deadline = Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        Event fullEvent = EventLifecycleTestSupport.newEvent(ownerId, marker + " đã hết suất, còn hạn đăng ký",
                EventStatus.PUBLISHED, deadline, attendanceOpenAt(), attendanceCloseAt(), Set.of(K49CNTT1));
        fullEvent.setStartAt(Instant.now().minus(30, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS));
        fullEvent.setQuotaTotal(1);
        fullEvent.setRegisteredCount(1);
        fullEvent = save(fullEvent);
        register(fullEvent.getId(), userId("sv001"), RegistrationStatus.REGISTERED);
        String waitingStudentToken = login("sv002");

        String detailBody = detail(fullEvent.getId(), "STUDENT", waitingStudentToken)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String detailDeadline = JsonPath.read(detailBody, "$.registrationDeadline");

        for (String token : List.of(waitingStudentToken, ownerToken)) {
            List<Map<String, Object>> items = listItems(null, marker, token);

            assertThat(items).hasSize(1);
            assertThat(items.getFirst())
                    .containsKey("registrationDeadline")
                    .containsEntry("registrationDeadline", detailDeadline)
                    .containsEntry("registrationOpen", false)
                    .containsEntry("remainingQuota", 0);
        }
    }

    // Tạo phiên và token trực tiếp (không đăng ký nhập) để không sinh audit_logs tham chiếu tài khoản, sau test xóa được.
    private UUID createDualRoleUser() {
        String passwordHash = jdbcClient.sql("SELECT password_hash FROM app_user WHERE login_id = 'owner01'")
                .query(String.class).single();
        AppUser user = appUserRepository.saveAndFlush(new AppUser(UUID.randomUUID(),
                DUAL_ROLE_LOGIN + UUID.randomUUID().toString().substring(0, 8), passwordHash,
                "QE-102 người hai vai trò", null, K49CNTT1,
                new HashSet<>(Set.of("EVENT_OWNER", "STUDENT"))));
        createdUserIds.add(user.getId());
        return user.getId();
    }

    private String tokenFor(UUID userId) {
        AuthSession session = authSessionRepository.saveAndFlush(
                new AuthSession(null, userId, Instant.now(), Instant.now().plus(1, ChronoUnit.DAYS)));
        return jwtService.createToken(userId, session.getId(), List.of("EVENT_OWNER", "STUDENT"), K49CNTT1,
                session.getExpiresAt());
    }

    private String login(String loginId) {
        return authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
    }

    private Event event(UUID eventOwnerId, String title, EventStatus status) {
        Event event = EventLifecycleTestSupport.newEvent(eventOwnerId, title, status, registrationDeadline(),
                attendanceOpenAt(), attendanceCloseAt(), Set.of(K49CNTT1));
        return save(event);
    }

    private Event gpsEvent(UUID eventOwnerId, String title) {
        Event event = EventLifecycleTestSupport.newEvent(eventOwnerId, title, EventStatus.PUBLISHED, registrationDeadline(),
                attendanceOpenAt(), attendanceCloseAt(), Set.of(K49CNTT1));
        event.setAttendanceMethod(AttendanceMethod.GPS);
        event.setGpsLat(QNU_LAT);
        event.setGpsLng(QNU_LON);
        event.setAllowedRadiusMeters(50);
        return save(event);
    }

    private Event save(Event event) {
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private static Instant attendanceCloseAt() {
        return Instant.now().plus(1, ChronoUnit.DAYS);
    }

    private static Instant attendanceOpenAt() {
        return attendanceCloseAt().minus(15, ChronoUnit.MINUTES);
    }

    private static Instant registrationDeadline() {
        return attendanceCloseAt().minus(2, ChronoUnit.HOURS);
    }

    private void register(UUID eventId, UUID studentId, RegistrationStatus status) {
        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), eventId, studentId, status,
                Instant.now(), Instant.now()));
    }

    private org.springframework.test.web.servlet.ResultActions detail(UUID eventId, String perspective, String token)
            throws Exception {
        var request = get("/api/v1/events/{id}", eventId).header("Authorization", "Bearer " + token);
        if (perspective != null) {
            request = request.param("as", perspective);
        }
        return mockMvc.perform(request);
    }

    private List<String> listIds(String perspective, String token) throws Exception {
        return listItems(perspective, token).stream().map(item -> String.valueOf(item.get("id"))).toList();
    }

    private List<Map<String, Object>> listItems(String perspective, String token) throws Exception {
        return listItems(perspective, null, token);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> listItems(String perspective, String keyword, String token) throws Exception {
        var request = get("/api/v1/events").header("Authorization", "Bearer " + token);
        if (perspective != null) {
            request = request.param("as", perspective);
        }
        if (keyword != null) {
            request = request.param("q", keyword);
        }
        String body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return JsonPath.read(body, "$.content[*]");
    }

    private UUID userId(String loginId) {
        return jdbcClient.sql("SELECT id FROM app_user WHERE login_id = :login")
                .param("login", loginId).query(UUID.class).single();
    }
}
