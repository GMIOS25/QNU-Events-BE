package vn.edu.qnu.events.attendance;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;
import vn.edu.qnu.events.student.OrgClass;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.hikari.maximum-pool-size=2",
        "spring.datasource.hikari.connection-timeout=3000",
        "app.scheduling.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AttendanceServicePoolIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private OrgClassRepository orgClassRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    @Autowired
    private QrTokenService qrTokenService;

    @Autowired
    private JdbcClient jdbcClient;

    private String sv1Token;
    private String sv2Token;
    private String sv3Token;
    private UUID sv1Id;
    private UUID sv2Id;
    private UUID sv3Id;
    private UUID ownerId;
    private UUID testEventId;

    @BeforeEach
    void setUp() {
        sv1Token = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        sv2Token = authService.login(new LoginRequest("sv002", "Demo@12345")).accessToken();
        sv3Token = authService.login(new LoginRequest("sv003", "Demo@12345")).accessToken();
        sv1Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
        sv2Id = appUserRepository.findByLoginId("sv002").orElseThrow().getId();
        sv3Id = appUserRepository.findByLoginId("sv003").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        Set<UUID> allClasses = orgClassRepository.findAll().stream()
                .map(OrgClass::getId)
                .collect(Collectors.toSet());

        testEventId = UUID.randomUUID();
        Instant now = Instant.now();
        Event event = new Event(
                testEventId,
                ownerId,
                "Pool Boundary Test Event " + testEventId,
                "HikariCP TX release test",
                "Pool Test Room",
                now.minus(10, ChronoUnit.MINUTES),
                now.plus(2, ChronoUnit.HOURS),
                now.minus(1, ChronoUnit.HOURS),
                now.minus(10, ChronoUnit.MINUTES),
                now.plus(2, ChronoUnit.HOURS),
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                50,
                "WORKSHOP",
                5,
                allClasses
        );
        event.setStatus(EventStatus.PUBLISHED);
        eventRepository.saveAndFlush(event);

        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), testEventId, sv1Id, RegistrationStatus.REGISTERED, now, now));
        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), testEventId, sv2Id, RegistrationStatus.REGISTERED, now, now));
        registrationRepository.saveAndFlush(new Registration(UUID.randomUUID(), testEventId, sv3Id, RegistrationStatus.REGISTERED, now, now));
    }

    @AfterEach
    void tearDown() {
        if (testEventId != null) {
            jdbcClient.sql("DELETE FROM attendance_attempts WHERE event_id = :eid").param("eid", testEventId).update();
            jdbcClient.sql("DELETE FROM attendances WHERE event_id = :eid").param("eid", testEventId).update();
            jdbcClient.sql("DELETE FROM registrations WHERE event_id = :eid").param("eid", testEventId).update();
            jdbcClient.sql("DELETE FROM event_audience WHERE event_id = :eid").param("eid", testEventId).update();
            jdbcClient.sql("DELETE FROM events WHERE id = :eid").param("eid", testEventId).update();
        }
    }

    @Test
    @DisplayName("3 luồng checkInWithQr đồng thời vượt qua maximum-pool-size=2 mà không deadlock REQUIRES_NEW")
    void concurrentCheckInExceedingPoolSizeTwoDoesNotDeadlock() throws Exception {
        String validQr = qrTokenService.issue(testEventId, Instant.now(), 10);

        try (ExecutorService executor = Executors.newFixedThreadPool(3)) {
            CountDownLatch ready = new CountDownLatch(3);
            CountDownLatch start = new CountDownLatch(1);

            Callable<Integer> sv1AcceptTask = () -> {
                ready.countDown();
                start.await();
                return mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", testEventId)
                                .header("Authorization", "Bearer " + sv1Token)
                                .header("Idempotency-Key", "pool-accept-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"token\":\"" + validQr + "\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("ACCEPTED"))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            };

            Callable<Integer> sv2RejectTask = () -> {
                ready.countDown();
                start.await();
                return mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", testEventId)
                                .header("Authorization", "Bearer " + sv2Token)
                                .header("Idempotency-Key", "pool-reject-2-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"token\":\"qr1." + testEventId + ".1.bad\"}"))
                        .andExpect(status().isUnprocessableEntity())
                        .andExpect(jsonPath("$.code").value("QR_BAD_SIGNATURE"))
                        .andExpect(jsonPath("$.details.remainingAttempts").value(2))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            };

            Callable<Integer> sv3RejectTask = () -> {
                ready.countDown();
                start.await();
                return mockMvc.perform(post("/api/v1/events/{id}/attendance/qr", testEventId)
                                .header("Authorization", "Bearer " + sv3Token)
                                .header("Idempotency-Key", "pool-reject-3-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"token\":\"qr1." + testEventId + ".2.bad\"}"))
                        .andExpect(status().isUnprocessableEntity())
                        .andExpect(jsonPath("$.code").value("QR_BAD_SIGNATURE"))
                        .andExpect(jsonPath("$.details.remainingAttempts").value(2))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            };

            Future<Integer> f1 = executor.submit(sv1AcceptTask);
            Future<Integer> f2 = executor.submit(sv2RejectTask);
            Future<Integer> f3 = executor.submit(sv3RejectTask);

            ready.await();
            start.countDown();

            assertThat(f1.get()).isEqualTo(200);
            assertThat(f2.get()).isEqualTo(422);
            assertThat(f3.get()).isEqualTo(422);
        }

        Long auditCount = jdbcClient.sql("SELECT count(*) FROM audit_logs WHERE (target_id = :eid OR details::text LIKE :pattern)")
                .param("eid", testEventId.toString())
                .param("pattern", "%" + testEventId + "%")
                .query(Long.class)
                .single();
        assertThat(auditCount).isEqualTo(3L);
    }
}
