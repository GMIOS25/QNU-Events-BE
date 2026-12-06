package vn.edu.qnu.events.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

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
        createdEventIds.forEach(eventRepository::deleteById);
        createdEventIds.clear();
    }

    private String token(String loginId) {
        return "Bearer " + authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
    }

    /** Sự kiện của owner01, dành cho lớp K49CNTT1, QR động, đang trong cửa sổ điểm danh. */
    private Event publishedQrEventOpenNow() {
        Instant now = Instant.now();
        Instant startAt = now.minus(10, ChronoUnit.MINUTES);
        Event event = new Event(
                UUID.randomUUID(),
                owner01Id,
                "QE-165 sự kiện kiểm phạm vi",
                "Mô tả",
                "Hội trường A",
                startAt,
                startAt.plus(2, ChronoUnit.HOURS),
                startAt.minus(1, ChronoUnit.DAYS),
                now.minus(15, ChronoUnit.MINUTES),
                now.plus(1, ChronoUnit.HOURS),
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
}
