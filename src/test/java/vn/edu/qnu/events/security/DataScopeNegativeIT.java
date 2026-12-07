package vn.edu.qnu.events.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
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
import vn.edu.qnu.events.student.OrgClassRepository;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-165: các ca phủ định theo phạm vi dữ liệu (đúng vai trò nhưng sai chủ sở hữu/lớp) chưa có IT ở module gốc.
 * Các ca còn lại được tham chiếu trong docs/security/sprint2-role-negative-checklist.md §3.
 *
 * <p>Mỗi ca có đối chứng dương (đúng chủ/đúng lớp → 200) để bảo đảm lỗi đến từ kiểm phạm vi, không do dữ liệu hỏng.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DataScopeNegativeIT {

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
    private JdbcTemplate jdbcTemplate;

    private final List<UUID> createdEventIds = new ArrayList<>();

    private UUID owner01Id;
    private UUID k49Cntt1Id;

    @BeforeEach
    void setUp() {
        owner01Id = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        k49Cntt1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        createdEventIds.forEach(id -> jdbcTemplate.update("DELETE FROM registrations WHERE event_id = ?", id));
        createdEventIds.forEach(eventRepository::deleteById);
        createdEventIds.clear();
    }

    private String token(String loginId) {
        return "Bearer " + authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
    }

    /** Sự kiện của owner01, dành cho lớp K49CNTT1, QR động, đang trong cửa sổ điểm danh. */
    private Event publishedQrEventOpenNow() {
        return publishedEvent(Instant.now().minus(10, ChronoUnit.MINUTES));
    }

    /** Sự kiện của owner01, dành cho lớp K49CNTT1, QR động, cửa sổ điểm danh từ 5 phút trước đến 70 phút sau startAt. */
    private Event publishedEvent(Instant startAt) {
        Instant now = Instant.now();
        Event event = new Event(
                UUID.randomUUID(),
                owner01Id,
                "QE-165 sự kiện kiểm phạm vi",
                "Mô tả",
                "Hội trường A",
                startAt,
                startAt.plus(2, ChronoUnit.HOURS),
                startAt.minus(1, ChronoUnit.DAYS),
                startAt.minus(5, ChronoUnit.MINUTES),
                startAt.plus(70, ChronoUnit.MINUTES),
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                100,
                "Hội thảo khoa học",
                5,
                Set.of(k49Cntt1Id)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(now.minus(1, ChronoUnit.DAYS));
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    @Test
    @DisplayName("EVENT_OWNER lấy QR sự kiện của Owner khác -> 403 FORBIDDEN, không trả token; chủ sự kiện -> 200")
    void otherOwnerCannotGetQrToken() throws Exception {
        Event event = publishedQrEventOpenNow();

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/qr").header("Authorization", token("owner02")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.token").doesNotExist());

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/qr").header("Authorization", token("owner01")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    @DisplayName("SV lớp khác gọi attendance/me của sự kiện không dành cho lớp mình -> 404 NOT_FOUND; SV đúng lớp -> 200")
    void studentOutsideAudienceGetsNotFoundForMyAttendance() throws Exception {
        Event event = publishedQrEventOpenNow();

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/attendance/me").header("Authorization", token("sv003")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/attendance/me").header("Authorization", token("sv001")))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("SV hủy đăng ký khi không có đăng ký (cùng lớp hoặc khác lớp) -> 404 NOT_FOUND, đăng ký của SV khác không bị đụng tới")
    void studentCannotCancelRegistrationTheyDoNotHave() throws Exception {
        Event event = publishedEvent(Instant.now().plus(3, ChronoUnit.DAYS));
        UUID sv001Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
        Instant registeredAt = Instant.now().minus(1, ChronoUnit.HOURS);
        UUID registrationId = registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), event.getId(), sv001Id, RegistrationStatus.REGISTERED, registeredAt, registeredAt)).getId();

        for (String other : List.of("sv002", "sv003")) {
            mockMvc.perform(delete("/api/v1/events/" + event.getId() + "/registrations/me")
                            .header("Authorization", token(other)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }

        assertThat(registrationRepository.findById(registrationId).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.REGISTERED);
        mockMvc.perform(get("/api/v1/events/" + event.getId() + "/registrations/me").header("Authorization", token("sv001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(registrationId.toString()))
                .andExpect(jsonPath("$.status").value("REGISTERED"));
    }
}
