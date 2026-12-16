package vn.edu.qnu.events.event;

import com.jayway.jsonpath.JsonPath;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.qnu.events.admin.AdvisorClassAssignment;
import vn.edu.qnu.events.admin.AdvisorClassAssignmentRepository;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Ngữ cảnh riêng (bộ đếm SQL) phải giữ pool nhỏ và đóng lại sau lớp: mỗi ngữ cảnh mặc định chiếm 30 trong
// tổng 100 kết nối của Postgres, bộ IT giữ nhiều ngữ cảnh cùng lúc nên ngữ cảnh sau sẽ không kết nối được.
@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=5")
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EventCalendarQueryIT {

    private static final String PATH = "/api/v1/events/calendar";
    private static final UUID K49CNTT1 = EventTestRequests.K49CNTT1;
    private static final UUID K49CNTT2 = EventTestRequests.K49CNTT2;
    // Cửa sổ xa trong tương lai để dữ liệu demo và của các IT khác không lọt vào kết quả.
    private static final Instant FROM = Instant.parse("2040-01-02T00:00:00Z");
    private static final Instant TO = FROM.plus(42, ChronoUnit.DAYS);
    private static final int MANY_EVENTS = 12;

    @TestConfiguration
    static class SqlProbeConfiguration {

        @Bean
        HibernatePropertiesCustomizer calendarStatementInspector() {
            return properties -> properties.put(
                    "hibernate.session_factory.statement_inspector", CalendarSqlCollector.INSTANCE);
        }
    }

    // Chỉ đếm câu SQL chạm bảng của lịch: bỏ qua truy vấn phiên và vai trò của tầng bảo mật, và của tiến trình nền.
    static final class CalendarSqlCollector implements StatementInspector {

        private static final CalendarSqlCollector INSTANCE = new CalendarSqlCollector();
        private static final Pattern CALENDAR_TABLES =
                Pattern.compile("(?<![a-z_])(events|event_audience|registrations)(?![a-z_])");

        private final List<String> statements = new CopyOnWriteArrayList<>();

        @Override
        public String inspect(String sql) {
            statements.add(sql);
            return sql;
        }

        private void clear() {
            statements.clear();
        }

        private List<String> drainCalendarQueries() {
            List<String> calendarQueries = statements.stream()
                    .filter(sql -> CALENDAR_TABLES.matcher(sql.toLowerCase(Locale.ROOT)).find())
                    .toList();
            statements.clear();
            return calendarQueries;
        }
    }

    private record CalendarPage(List<Map<String, Object>> items, List<String> queries) {
    }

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
    private UUID ownerId;
    private UUID studentId;
    private UUID adminId;
    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ownerToken = login("owner01");
        studentToken = login("sv001");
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
    }

    @Test
    @DisplayName("QE-105: lịch của chủ sự kiện với nhiều sự kiện chỉ đọc một câu SQL, không nạp danh sách lớp từng sự kiện, không đọc cột mô tả")
    void ownerCalendarReadsManyEventsWithOneQuery() throws Exception {
        for (int i = 0; i < MANY_EVENTS; i++) {
            event(ownerId, "QE-105 truy vấn " + i, i % 3 == 0 ? EventStatus.DRAFT : EventStatus.PUBLISHED, i, K49CNTT1);
        }

        CalendarPage page = calendar(ownerToken, null);

        assertThat(page.items()).hasSize(MANY_EVENTS);
        assertThat(page.queries()).hasSize(1);
        assertThat(page.queries().get(0).toLowerCase(Locale.ROOT))
                .doesNotContain("description")
                .doesNotContain("participation_conditions");
    }

    @Test
    @DisplayName("QE-105: lịch của sinh viên với nhiều sự kiện chỉ đọc hai câu SQL (sự kiện và đăng ký), không nạp danh sách lớp từng sự kiện")
    void studentCalendarReadsManyEventsWithTwoQueries() throws Exception {
        List<UUID> eventIds = new ArrayList<>();
        for (int i = 0; i < MANY_EVENTS; i++) {
            eventIds.add(event(ownerId, "QE-105 truy vấn " + i, EventStatus.PUBLISHED, i, K49CNTT1).getId());
        }
        register(eventIds.get(0), RegistrationStatus.REGISTERED);
        register(eventIds.get(1), RegistrationStatus.WAITING_LIST);

        CalendarPage page = calendar(studentToken, null);

        assertThat(page.items()).hasSize(MANY_EVENTS);
        assertThat(page.queries()).hasSize(2);
        assertThat(page.queries()).anySatisfy(sql -> assertThat(sql.toLowerCase(Locale.ROOT))
                .contains("from events")
                .contains("join event_audience"));
        assertThat(page.queries()).anySatisfy(sql -> assertThat(sql.toLowerCase(Locale.ROOT))
                .contains("from registrations"));
    }

    @Test
    @DisplayName("QE-105: lịch của sinh viên không có sự kiện nào trong cửa sổ thì không truy vấn bảng đăng ký")
    void studentCalendarWithoutMatchingEventsSkipsRegistrationQuery() throws Exception {
        CalendarPage page = calendar(studentToken, null);

        assertThat(page.items()).isEmpty();
        assertThat(page.queries()).hasSize(1);
        assertThat(page.queries().get(0).toLowerCase(Locale.ROOT)).contains("from events");
    }

    @Test
    @DisplayName("QE-105: sự kiện thuộc hai lớp do cùng một CVHT phụ trách chỉ xuất hiện một lần trong lịch")
    void eventSharedByTwoAdvisedClassesAppearsOnce() throws Exception {
        UUID advisorId = newAdvisor(K49CNTT1, K49CNTT2);
        event(ownerId, "QE-105 chung hai lớp", EventStatus.PUBLISHED, 1, Set.of(K49CNTT1, K49CNTT2));
        event(ownerId, "QE-105 riêng lớp một", EventStatus.PUBLISHED, 2, K49CNTT1);

        CalendarPage page = calendar(tokenFor(advisorId, "CVHT"), "CVHT");

        assertThat(page.items()).extracting(item -> item.get("title"))
                .containsExactly("QE-105 chung hai lớp", "QE-105 riêng lớp một");
        assertThat(page.queries()).hasSize(1);
    }

    private String login(String loginId) {
        return authService.login(new LoginRequest(loginId, demoPassword)).accessToken();
    }

    // Tạo phiên và token trực tiếp (không đăng nhập) để không sinh audit_logs tham chiếu tài khoản, sau test xóa được.
    private UUID newAdvisor(UUID... classIds) {
        UUID advisorId = TestUsers.createUser(jdbcClient, "qe105q_" + UUID.randomUUID().toString().substring(0, 8),
                "CVHT", null);
        createdUserIds.add(advisorId);
        for (UUID classId : classIds) {
            advisorClassAssignmentRepository.saveAndFlush(
                    new AdvisorClassAssignment(advisorId, classId, adminId, Instant.now()));
        }
        return advisorId;
    }

    private String tokenFor(UUID userId, String... roles) {
        AuthSession session = authSessionRepository.saveAndFlush(
                new AuthSession(null, userId, Instant.now(), Instant.now().plus(1, ChronoUnit.DAYS)));
        return jwtService.createToken(userId, session.getId(), List.of(roles), null, session.getExpiresAt());
    }

    private Event event(UUID eventOwnerId, String title, EventStatus status, int dayOffset, UUID classId) {
        return event(eventOwnerId, title, status, dayOffset, Set.of(classId));
    }

    private Event event(UUID eventOwnerId, String title, EventStatus status, int dayOffset, Set<UUID> classIds) {
        Instant startAt = FROM.plus(dayOffset, ChronoUnit.DAYS).plus(9, ChronoUnit.HOURS);
        Event event = EventLifecycleTestSupport.newEvent(eventOwnerId, title, status,
                startAt.minus(2, ChronoUnit.HOURS), startAt.minus(15, ChronoUnit.MINUTES), startAt, classIds);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private void register(UUID eventId, RegistrationStatus status) {
        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), eventId, studentId, status,
                Instant.now(), Instant.now()));
    }

    private UUID userId(String loginId) {
        return jdbcClient.sql("SELECT id FROM app_user WHERE login_id = :login")
                .param("login", loginId).query(UUID.class).single();
    }

    // Gọi lịch trong cửa sổ MONTH và trả về cả số câu SQL chạm bảng của lịch mà yêu cầu này phát ra.
    private CalendarPage calendar(String token, String perspective) throws Exception {
        CalendarSqlCollector.INSTANCE.clear();
        MockHttpServletRequestBuilder request = get(PATH)
                .param("view", "MONTH")
                .param("from", FROM.toString())
                .param("to", TO.toString())
                .header("Authorization", "Bearer " + token);
        if (perspective != null) {
            request = request.param("as", perspective);
        }
        String body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new CalendarPage(JsonPath.read(body, "$[*]"), CalendarSqlCollector.INSTANCE.drainCalendarQueries());
    }
}
