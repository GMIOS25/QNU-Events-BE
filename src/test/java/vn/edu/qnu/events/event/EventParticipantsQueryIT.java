package vn.edu.qnu.events.event;

import com.jayway.jsonpath.JsonPath;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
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
class EventParticipantsQueryIT {

    private static final String PATH = "/api/v1/events/{id}/participants";
    private static final UUID K49CNTT1 = EventTestRequests.K49CNTT1;
    private static final Instant START_AT = Instant.parse("2040-01-02T09:00:00Z");
    private static final int MANY_STUDENTS = 30;

    @TestConfiguration
    static class SqlProbeConfiguration {

        @Bean
        HibernatePropertiesCustomizer participantsStatementInspector() {
            return properties -> properties.put(
                    "hibernate.session_factory.statement_inspector", ParticipantsSqlCollector.INSTANCE);
        }

        // StatementInspector của Hibernate chỉ thấy câu SQL do JPA sinh ra, không thấy câu do JdbcClient chạy,
        // nên câu JDBC được đếm bằng một lớp bọc JdbcClient vẫn chạy đúng SQL thật.
        @Bean
        static BeanPostProcessor countingJdbcClient() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (!(bean instanceof JdbcClient delegate)) {
                        return bean;
                    }
                    return new JdbcClient() {
                        @Override
                        public StatementSpec sql(String sql) {
                            ParticipantsSqlCollector.INSTANCE.record(sql);
                            return delegate.sql(sql);
                        }
                    };
                }
            };
        }
    }

    // Chỉ đếm câu SQL chạm bảng của danh sách người tham gia: bỏ qua truy vấn phiên và vai trò của tầng bảo mật,
    // và của tiến trình nền.
    static final class ParticipantsSqlCollector implements StatementInspector {

        private static final ParticipantsSqlCollector INSTANCE = new ParticipantsSqlCollector();
        private static final Pattern ROSTER_TABLES =
                Pattern.compile("(?<![a-z_])(events|registrations|attendances|org_class)(?![a-z_])");

        private final List<String> statements = new CopyOnWriteArrayList<>();

        @Override
        public String inspect(String sql) {
            record(sql);
            return sql;
        }

        private void record(String sql) {
            statements.add(sql);
        }

        private void clear() {
            statements.clear();
        }

        private List<String> drainRosterQueries() {
            List<String> rosterQueries = statements.stream()
                    .filter(sql -> ROSTER_TABLES.matcher(sql.toLowerCase(Locale.ROOT)).find())
                    .toList();
            statements.clear();
            return rosterQueries;
        }
    }

    private record Roster(List<Map<String, Object>> rows, List<String> queries) {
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
    private AppUserRepository appUserRepository;

    @Autowired
    private EvidenceStoragePort evidenceStorage;

    @Value("${app.seed.demo-password}")
    private String demoPassword;

    private String ownerToken;
    private UUID ownerId;
    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // Mật khẩu lấy từ cấu hình seed để test không chứa literal mật khẩu.
        ownerToken = authService.login(new LoginRequest("owner01", demoPassword)).accessToken();
        ownerId = jdbcClient.sql("SELECT id FROM app_user WHERE login_id = 'owner01'").query(UUID.class).single();
    }

    @AfterEach
    void tearDown() {
        for (UUID eventId : createdEventIds) {
            EventLifecycleTestSupport.deleteEventRows(jdbcClient, evidenceStorage, eventId);
        }
        if (!createdUserIds.isEmpty()) {
            jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:ids)")
                    .param("ids", createdUserIds).update();
            for (UUID userId : createdUserIds) {
                jdbcClient.sql("DELETE FROM user_role WHERE user_id = :id").param("id", userId).update();
                jdbcClient.sql("DELETE FROM app_user WHERE id = :id").param("id", userId).update();
            }
        }
    }

    @Test
    @DisplayName("QE-75: danh sách người tham gia luôn đọc đúng bốn câu SQL (quyền sở hữu, đếm, trang dữ liệu, bộ đếm) dù sự kiện có nhiều sinh viên, và không đọc cột nhạy cảm")
    void rosterReadsConstantNumberOfQueries() throws Exception {
        Event smallEvent = event();
        Event largeEvent = event();
        for (int i = 0; i < 3; i++) {
            register(smallEvent.getId(), newStudent(), RegistrationStatus.REGISTERED, START_AT.plusSeconds(i), null);
        }
        for (int i = 0; i < MANY_STUDENTS; i++) {
            UUID studentId = newStudent();
            boolean waiting = i % 5 == 0;
            register(largeEvent.getId(), studentId,
                    waiting ? RegistrationStatus.WAITING_LIST : RegistrationStatus.REGISTERED,
                    START_AT.plusSeconds(i), waiting ? (long) i : null);
            if (i % 3 == 0) {
                attendance(largeEvent.getId(), studentId, "DYNAMIC_QR", "ACCEPTED", START_AT.plusSeconds(i));
            }
        }

        Roster small = roster(smallEvent.getId());
        Roster large = roster(largeEvent.getId());

        assertThat(small.rows()).hasSize(3);
        assertThat(large.rows()).hasSize(20);
        assertThat(small.queries()).hasSize(4);
        assertThat(large.queries()).hasSize(4);
        List<String> lowered = large.queries().stream().map(sql -> sql.toLowerCase(Locale.ROOT)).toList();
        assertThat(lowered).anySatisfy(sql -> assertThat(sql).contains("from events").contains("owner_id"));
        assertThat(lowered).filteredOn(sql -> sql.contains("limit :limit offset :offset")).hasSize(1);
        assertThat(lowered).allSatisfy(sql -> assertThat(sql)
                .doesNotContain("password_hash")
                .doesNotContain("email")
                .doesNotContain("google_sub")
                .doesNotContain("gps_lat"));
    }

    private Event event() {
        Event event = EventLifecycleTestSupport.newEvent(ownerId, "QE-75 truy vấn danh sách", EventStatus.PUBLISHED,
                START_AT.minus(2, ChronoUnit.HOURS),
                START_AT.minus(15, ChronoUnit.MINUTES), START_AT, Set.of(K49CNTT1));
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    // Tạo tài khoản trực tiếp (không đăng nhập) để không sinh audit_logs tham chiếu tài khoản, sau test xóa được.
    private UUID newStudent() {
        String passwordHash = jdbcClient.sql("SELECT password_hash FROM app_user WHERE login_id = 'owner01'")
                .query(String.class).single();
        AppUser user = appUserRepository.saveAndFlush(new AppUser(UUID.randomUUID(),
                "qe75q_" + UUID.randomUUID().toString().substring(0, 8), passwordHash,
                "Sinh viên test QE-75", "QE75Q" + createdUserIds.size(), null, new HashSet<>(Set.of("STUDENT"))));
        createdUserIds.add(user.getId());
        return user.getId();
    }

    private void register(UUID eventId, UUID studentId, RegistrationStatus status, Instant registeredAt, Long waitOrder) {
        Registration registration = new Registration(UUID.randomUUID(), eventId, studentId, status, registeredAt,
                registeredAt);
        registration.setWaitOrder(waitOrder);
        registrationRepository.saveAndFlush(registration);
    }

    private void attendance(UUID eventId, UUID studentId, String method, String status, Instant recordedAt) {
        jdbcClient.sql("""
                        INSERT INTO attendances (id, event_id, student_id, method, status, recorded_at, created_at)
                        VALUES (:id, :eventId, :studentId, :method, :status, :recordedAt, :recordedAt)
                        """)
                .param("id", UUID.randomUUID())
                .param("eventId", eventId)
                .param("studentId", studentId)
                .param("method", method)
                .param("status", status)
                .param("recordedAt", Timestamp.from(recordedAt))
                .update();
    }

    // Gọi danh sách với tham số mặc định và trả về cả số câu SQL chạm bảng của danh sách mà yêu cầu này phát ra.
    private Roster roster(UUID eventId) throws Exception {
        ParticipantsSqlCollector.INSTANCE.clear();
        MockHttpServletRequestBuilder request = get(PATH, eventId)
                .header("Authorization", "Bearer " + ownerToken);
        String body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new Roster(JsonPath.read(body, "$.content"), ParticipantsSqlCollector.INSTANCE.drainRosterQueries());
    }
}
