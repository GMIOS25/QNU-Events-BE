package vn.edu.qnu.events.notification;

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
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class NotificationIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private JdbcClient jdbcClient;

    private String sv1Token;
    private String sv2Token;
    private String ownerToken;

    private UUID sv1Id;
    private UUID sv2Id;
    private UUID ownerId;

    @BeforeEach
    void setUp() {
        cleanUpTestRows();
        sv1Token = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        sv2Token = authService.login(new LoginRequest("sv002", "Demo@12345")).accessToken();
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();

        sv1Id = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
        sv2Id = appUserRepository.findByLoginId("sv002").orElseThrow().getId();
        ownerId = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        cleanUpTestRows();
    }

    private void cleanUpTestRows() {
        jdbcClient.sql("DELETE FROM notifications WHERE title LIKE 'NotificationIT:%'").update();
    }

    @Test
    @DisplayName("GET /api/v1/me/notifications trả 401 khi chưa đăng nhập và mở cho mọi vai trò đã đăng nhập")
    void listNotificationsRequiresAuthAndWorksForMultipleRoles() throws Exception {
        mockMvc.perform(get("/api/v1/me/notifications"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        notificationRepository.save(new Notification(
                ownerId,
                "NOTIFY_APPEAL_DECIDED",
                "NotificationIT: Owner Notice",
                "Đơn phúc khảo cần xử lý",
                Map.of("appealId", "a1")
        ));

        mockMvc.perform(get("/api/v1/me/notifications")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].title").value("NotificationIT: Owner Notice"))
                .andExpect(jsonPath("$.unreadCount").value(1));
    }

    @Test
    @DisplayName("Sinh viên xem thông báo, lọc unreadOnly, đánh dấu 1 hoặc tất cả đã đọc và cô lập cross-user 404")
    void studentReadsMarksOneAndMarksAllWithCrossUserIsolation() throws Exception {
        Notification n1 = notificationRepository.save(new Notification(
                sv1Id,
                "NOTIFY_WAITLIST_PROMOTED",
                "NotificationIT: Được đôn suất",
                "Bạn đã được đôn lên REGISTERED",
                Map.of("eventId", UUID.randomUUID().toString())
        ));
        Notification n2 = notificationRepository.save(new Notification(
                sv1Id,
                "NOTIFY_NO_SHOW_RESTRICTED",
                "NotificationIT: Cảnh báo No-show",
                "Khóa đăng ký 7 ngày",
                Map.of("restrictionDays", 7)
        ));
        Notification sv2Notif = notificationRepository.save(new Notification(
                sv2Id,
                "NOTIFY_EVENT_CANCELLED",
                "NotificationIT: SV2 Private",
                "Không được truy cập bởi SV1",
                Map.of()
        ));

        // 1. SV1 sees both unread notifications
        mockMvc.perform(get("/api/v1/me/notifications?unreadOnly=true&page=0&size=10")
                        .header("Authorization", "Bearer " + sv1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.unreadCount").value(2));

        // 2. SV2 cannot mark SV1's notification read (404 NOT_FOUND to avoid ID enumeration)
        mockMvc.perform(patch("/api/v1/me/notifications/{id}/read", n1.getId())
                        .header("Authorization", "Bearer " + sv2Token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        // 3. SV1 marks n1 as read -> unreadCount becomes 1; idempotent on second call
        mockMvc.perform(patch("/api/v1/me/notifications/{id}/read", n1.getId())
                        .header("Authorization", "Bearer " + sv1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(n1.getId().toString()))
                .andExpect(jsonPath("$.readAt").isNotEmpty());

        mockMvc.perform(patch("/api/v1/me/notifications/{id}/read", n1.getId())
                        .header("Authorization", "Bearer " + sv1Token))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/me/notifications?unreadOnly=true")
                        .header("Authorization", "Bearer " + sv1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value(n2.getId().toString()))
                .andExpect(jsonPath("$.unreadCount").value(1));

        // 4. SV1 marks all remaining unread -> updatedCount == 1, SV2's notification stays unread
        mockMvc.perform(patch("/api/v1/me/notifications/read-all")
                        .header("Authorization", "Bearer " + sv1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(1));

        mockMvc.perform(get("/api/v1/me/notifications")
                        .header("Authorization", "Bearer " + sv1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));

        Notification sv2Reloaded = notificationRepository.findById(sv2Notif.getId()).orElseThrow();
        assertThat(sv2Reloaded.getReadAt()).isNull();
    }

    @Test
    @DisplayName("Unsupported HTTP methods on /api/v1/me/notifications** return 403 FORBIDDEN, not 500")
    void unsupportedHttpMethodsReturnForbidden() throws Exception {
        mockMvc.perform(post("/api/v1/me/notifications")
                        .header("Authorization", "Bearer " + sv1Token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(delete("/api/v1/me/notifications/{id}/read", UUID.randomUUID())
                        .header("Authorization", "Bearer " + sv1Token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
