package vn.edu.qnu.events.registration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.AuthSession;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.JwtService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.outbox.OutboxPublisher;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.sql.Types;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-40: Lỗi khi ghi Outbox NOTIFY_WAITLIST_PROMOTED phải rollback toàn bộ giao dịch hủy + hoàn suất + đôn waitlist.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = { "app.scheduling.enabled=false", "spring.datasource.hikari.maximum-pool-size=5" })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RegistrationCancelRollbackIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private AuthSessionRepository authSessionRepository;

    @Autowired
    private OrgClassRepository orgClassRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private NamedParameterJdbcTemplate jdbcTemplate;

    @Autowired
    private RegistrationIdempotencyCache idempotencyCache;

    @MockitoSpyBean
    private OutboxPublisher outboxPublisher;

    private UUID ownerId;
    private UUID classId;

    private final Set<UUID> createdEventIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdUserIds = ConcurrentHashMap.newKeySet();

    @BeforeEach
    void setUp() {
        idempotencyCache.clear();
        reset(outboxPublisher);
        authService.login(new LoginRequest("owner01", "Demo@12345"));
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        classId = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        reset(outboxPublisher);
        RegistrationItCleanup.cleanup(jdbcTemplate, createdEventIds, createdUserIds);
        createdEventIds.clear();
        createdUserIds.clear();
        idempotencyCache.clear();
    }

    @Test
    @DisplayName("QE-40: Lỗi OutboxPublisher khi đôn waitlist rollback toàn bộ trạng thái hủy, hoàn pool và đôn")
    void cancelRollsBackEntireTransactionWhenOutboxPublishFails() throws Exception {
        Instant now = Instant.now();
        Instant startAt = now.plus(1, ChronoUnit.DAYS);
        Instant endAt = startAt.plus(2, ChronoUnit.HOURS);

        Event event = eventRepository.saveAndFlush(new Event(
                UUID.randomUUID(),
                ownerId,
                "QE-40 Rollback " + UUID.randomUUID().toString().substring(0, 6),
                "Mô tả",
                "Hội trường A",
                startAt,
                endAt,
                startAt.minus(2, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES),
                endAt.plus(30, ChronoUnit.MINUTES),
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                1,
                "Workshop",
                5,
                Set.of(classId)
        ));
        createdEventIds.add(event.getId());
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(now);
        event = eventRepository.saveAndFlush(event);

        UUID poolId = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO event_pools (
                            id, event_id, scope_type, scope_ref, capacity, used,
                            priority, allow_overflow, is_mandatory
                        ) VALUES (
                            :id, :eventId, 'LOP', 'K49CNTT1', 1, 0, 1, false, true
                        )
                        """,
                new MapSqlParameterSource()
                        .addValue("id", poolId, Types.OTHER)
                        .addValue("eventId", event.getId(), Types.OTHER)
        );

        String holderToken = createStudentToken("q40_rb_h_" + UUID.randomUUID().toString().substring(0, 6));
        String waiterToken = createStudentToken("q40_rb_w_" + UUID.randomUUID().toString().substring(0, 6));

        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + holderToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        mockMvc.perform(post("/api/v1/events/" + event.getId() + "/registrations")
                        .header("Authorization", "Bearer " + waiterToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"));

        doThrow(new IllegalStateException("Simulated outbox failure"))
                .when(outboxPublisher).publish(eq("NOTIFY_WAITLIST_PROMOTED"), anyMap());

        mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + holderToken))
                .andExpect(status().isInternalServerError());

        // Rollback verification: holder vẫn REGISTERED, waiter vẫn WAITING_LIST, pool.used = 1, registered_count = 1, 0 outbox
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + holderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + waiterToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_LIST"));

        Integer poolUsed = jdbcTemplate.queryForObject(
                "SELECT used FROM event_pools WHERE id = :id",
                new MapSqlParameterSource("id", poolId),
                Integer.class
        );
        assertThat(poolUsed).isEqualTo(1);
        assertThat(eventRepository.findById(event.getId()).orElseThrow().getRegisteredCount()).isEqualTo(1);

        Integer outboxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = 'NOTIFY_WAITLIST_PROMOTED' AND payload->>'eventId' = :eventId",
                new MapSqlParameterSource("eventId", event.getId().toString()),
                Integer.class
        );
        assertThat(outboxCount).isEqualTo(0);
    }

    private String createStudentToken(String loginId) {
        UUID userId = UUID.randomUUID();
        AppUser user = appUserRepository.save(new AppUser(
                userId,
                loginId,
                passwordEncoder.encode("Demo@12345"),
                "Student " + loginId,
                "SV_" + UUID.randomUUID().toString().substring(0, 8),
                classId,
                Set.of("STUDENT")
        ));
        createdUserIds.add(userId);
        AuthSession session = authSessionRepository.save(new AuthSession(
                null,
                userId,
                Instant.now(),
                Instant.now().plus(1, ChronoUnit.DAYS)
        ));
        return jwtService.createToken(user.getId(), session.getId(), List.of("STUDENT"), classId, session.getExpiresAt());
    }
}
