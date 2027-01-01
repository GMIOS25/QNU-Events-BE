package vn.edu.qnu.events.registration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.scheduling.enabled=false",
        "spring.datasource.hikari.maximum-pool-size=12"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OwnerRestrictionsIT {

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
    private PasswordEncoder passwordEncoder;

    @Autowired
    private NamedParameterJdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private String owner1Token;
    private String owner2Token;
    private String cvht1Token;
    private String adminToken;
    private UUID owner1Id;
    private UUID owner2Id;
    private UUID k49Class1Id;

    private final Set<UUID> createdEventIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdUserIds = ConcurrentHashMap.newKeySet();

    @BeforeEach
    void setUp() {
        RegistrationItCleanup.isolatePreExistingEvents(jdbcTemplate);
        jdbcTemplate.getJdbcOperations().update("DELETE FROM student_restrictions");
        owner1Token = login("owner01");
        owner2Token = login("owner02");
        cvht1Token = login("cvht01");
        adminToken = login("admin01");
        owner1Id = appUserRepository.findByLoginId("owner01").orElseThrow().getId();
        owner2Id = appUserRepository.findByLoginId("owner02").orElseThrow().getId();
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        RegistrationItCleanup.cleanup(jdbcTemplate, createdEventIds, createdUserIds);
        createdEventIds.clear();
        createdUserIds.clear();
    }

    @Test
    @DisplayName("QE-226: GET /api/v1/owner/restrictions chặn chưa đăng nhập (401) và vai trò khác EVENT_OWNER (403)")
    void requiresEventOwnerRole() throws Exception {
        AppUser student = createStudent("q226_st", "Nguyễn Văn An", "49226001");
        AppUser pureBcs = createUser("q226_bcs", "BCS Thuần", null, null, Set.of("CLASS_REPRESENTATIVE"));

        mockMvc.perform(get("/api/v1/owner/restrictions"))
                .andExpect(status().isUnauthorized());

        for (String token : List.of(login(student.getLoginId()), login(pureBcs.getLoginId()), cvht1Token, adminToken)) {
            mockMvc.perform(get("/api/v1/owner/restrictions")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    @Test
    @DisplayName("QE-226: cô lập chéo giữa hai EVENT_OWNER trên cùng 1 sinh viên và trả đủ trường DTO")
    void strictlyIsolatesRestrictionsBetweenOwnersForSharedStudent() throws Exception {
        AppUser sharedStudent = createStudent("q226_shared", "Lê Thị Minh", "49226002");
        Event owner1Event = createEvent(owner1Id, "Sự kiện Owner 1");
        Event owner2Event = createEvent(owner2Id, "Sự kiện Owner 2");

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        UUID owner1Restriction = insertRestriction(
                sharedStudent.getId(), owner1Event.getId(), now.plus(7, ChronoUnit.DAYS), null, null, null, null);
        UUID owner2Restriction = insertRestriction(
                sharedStudent.getId(), owner2Event.getId(), now.plus(7, ChronoUnit.DAYS), null, null, null, null);

        JsonNode o1Body = fetchPage(owner1Token, null, null, null);
        assertThat(o1Body.get("totalElements").asLong()).isEqualTo(1L);
        JsonNode row = o1Body.get("content").get(0);
        assertThat(row.get("id").asText()).isEqualTo(owner1Restriction.toString());
        assertThat(row.get("studentId").asText()).isEqualTo(sharedStudent.getId().toString());
        assertThat(row.get("studentCode").asText()).isEqualTo("49226002");
        assertThat(row.get("studentFullName").asText()).isEqualTo("Lê Thị Minh");
        assertThat(row.get("className").asText()).isNotBlank();
        assertThat(row.get("sourceEventId").asText()).isEqualTo(owner1Event.getId().toString());
        assertThat(row.get("sourceEventTitle").asText()).isEqualTo("Sự kiện Owner 1");
        assertThat(row.get("status").asText()).isEqualTo("ACTIVE");
        assertThat(row.get("createdAt").asText()).isNotBlank();

        JsonNode o2Body = fetchPage(owner2Token, "ALL", null, null);
        assertThat(o2Body.get("totalElements").asLong()).isEqualTo(1L);
        assertThat(o2Body.get("content").get(0).get("id").asText()).isEqualTo(owner2Restriction.toString());
    }

    @Test
    @DisplayName("QE-226: lọc status chính xác cho ACTIVE_OR_PAUSED (mặc định), ALL, ACTIVE, PAUSED, LIFTED, EXPIRED và 400 nếu sai")
    void filtersByAllStatusValuesAccurately() throws Exception {
        AppUser svActive = createStudent("q226_act", "SV Active", "49226011");
        AppUser svPaused = createStudent("q226_pau", "SV Paused", "49226012");
        AppUser svLifted = createStudent("q226_lif", "SV Lifted", "49226013");
        AppUser svExpired = createStudent("q226_exp", "SV Expired", "49226014");
        Event event = createEvent(owner1Id, "Sự kiện lọc trạng thái");

        Instant now = Instant.now();
        UUID activeId = insertRestriction(
                svActive.getId(), event.getId(), now.plus(5, ChronoUnit.DAYS), null, null, null, null);
        UUID appealId = insertAppeal(event.getId(), svPaused.getId());
        // PAUSED với banned_until trong quá khứ vẫn phải được phân loại là PAUSED (khớp resolveStatus)
        UUID pausedId = insertRestriction(
                svPaused.getId(), event.getId(), now.minus(1, ChronoUnit.HOURS), appealId, null, null, null);
        UUID liftedId = insertRestriction(
                svLifted.getId(), event.getId(), now.plus(3, ChronoUnit.DAYS), null,
                owner1Id, "Đã xác nhận tham gia", now.minus(30, ChronoUnit.MINUTES));
        UUID expiredId = insertRestriction(
                svExpired.getId(), event.getId(), now.minus(2, ChronoUnit.DAYS), null, null, null, null);

        assertThat(idsOf(fetchPage(owner1Token, null, null, null)))
                .containsExactly(activeId.toString(), pausedId.toString());
        assertThat(idsOf(fetchPage(owner1Token, "ACTIVE_OR_PAUSED", null, null)))
                .containsExactly(activeId.toString(), pausedId.toString());
        assertThat(idsOf(fetchPage(owner1Token, "ALL", null, null)))
                .containsExactlyInAnyOrder(
                        activeId.toString(), pausedId.toString(), liftedId.toString(), expiredId.toString());
        assertThat(idsOf(fetchPage(owner1Token, "ACTIVE", null, null)))
                .containsExactly(activeId.toString());
        assertThat(idsOf(fetchPage(owner1Token, "PAUSED", null, null)))
                .containsExactly(pausedId.toString());
        assertThat(idsOf(fetchPage(owner1Token, "LIFTED", null, null)))
                .containsExactly(liftedId.toString());
        assertThat(idsOf(fetchPage(owner1Token, "EXPIRED", null, null)))
                .containsExactly(expiredId.toString());

        mockMvc.perform(get("/api/v1/owner/restrictions")
                        .header("Authorization", "Bearer " + owner1Token)
                        .param("status", "UNKNOWN_STATUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.status").isNotEmpty());
    }

    @Test
    @DisplayName("QE-226: escape ký tự wildcard SQL ILIKE (%, _, \\), tìm theo MSSV/tên/sự kiện và giới hạn size <= 100")
    void escapesLikeWildcardsSearchesFieldsAndCapsPageSize() throws Exception {
        AppUser svPlain = createStudent("q226_w1", "Trần Quốc Bảo", "49226021");
        AppUser svOther = createStudent("q226_w2", "Phạm Mỹ Linh", "49226022");
        Event plainEvent = createEvent(owner1Id, "Sự kiện AxB thường");
        Event percentEvent = createEvent(owner1Id, "Hội thảo 100% thực hành");
        Event underscoreEvent = createEvent(owner1Id, "Sự kiện A_B đặc biệt");

        Instant future = Instant.now().plus(7, ChronoUnit.DAYS);
        UUID plainId = insertRestriction(svPlain.getId(), plainEvent.getId(), future, null, null, null, null);
        UUID percentId = insertRestriction(svOther.getId(), percentEvent.getId(), future, null, null, null, null);
        UUID underscoreId = insertRestriction(svOther.getId(), underscoreEvent.getId(), future, null, null, null, null);

        assertThat(idsOf(fetchPage(owner1Token, "ALL", "%", null))).containsExactly(percentId.toString());
        assertThat(idsOf(fetchPage(owner1Token, "ALL", "_", null))).containsExactly(underscoreId.toString());
        assertThat(idsOf(fetchPage(owner1Token, "ALL", "\\", null))).isEmpty();

        assertThat(idsOf(fetchPage(owner1Token, "ALL", "49226021", null))).containsExactly(plainId.toString());
        assertThat(idsOf(fetchPage(owner1Token, "ALL", "quốc bảo", null))).containsExactly(plainId.toString());
        assertThat(idsOf(fetchPage(owner1Token, "ALL", "100% thực", null))).containsExactly(percentId.toString());

        JsonNode capped = fetchPage(owner1Token, "ALL", null, "500");
        assertThat(capped.get("size").asInt()).isEqualTo(100);
        assertThat(capped.get("totalElements").asLong()).isEqualTo(3L);
    }

    private JsonNode fetchPage(String token, String status, String q, String size) throws Exception {
        var req = get("/api/v1/owner/restrictions")
                .header("Authorization", "Bearer " + token);
        if (status != null) {
            req.param("status", status);
        }
        if (q != null) {
            req.param("q", q);
        }
        if (size != null) {
            req.param("size", size);
        }
        MvcResult result = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static List<String> idsOf(JsonNode page) {
        List<String> ids = new ArrayList<>();
        page.get("content").forEach(node -> ids.add(node.get("id").asText()));
        return ids;
    }

    private String login(String loginId) {
        return authService.login(new LoginRequest(loginId, "Demo@12345")).accessToken();
    }

    private AppUser createStudent(String prefix, String fullName, String studentCode) {
        return createUser(prefix, fullName, studentCode, k49Class1Id, Set.of("STUDENT"));
    }

    private AppUser createUser(String prefix, String fullName, String studentCode, UUID classId, Set<String> roles) {
        String loginId = prefix + "_" + UUID.randomUUID().toString().substring(0, 6);
        AppUser user = new AppUser(
                UUID.randomUUID(),
                loginId,
                passwordEncoder.encode("Demo@12345"),
                fullName,
                studentCode,
                classId,
                roles
        );
        user.setEmail(loginId + "@st.qnu.edu.vn");
        AppUser saved = appUserRepository.saveAndFlush(user);
        createdUserIds.add(saved.getId());
        return saved;
    }

    private Event createEvent(UUID ownerId, String title) {
        Instant closeAt = Instant.now().minus(48, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        Instant endAt = closeAt.minus(15, ChronoUnit.MINUTES);
        Instant startAt = endAt.minus(2, ChronoUnit.HOURS);
        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title,
                "Mô tả kiểm thử QE-226",
                "Hội trường A",
                startAt,
                endAt,
                startAt.minus(1, ChronoUnit.HOURS),
                startAt.minus(10, ChronoUnit.MINUTES),
                closeAt,
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                50,
                "WORKSHOP",
                5,
                Set.of(k49Class1Id)
        );
        event.setStatus(EventStatus.PUBLISHED);
        event.setPublishedAt(startAt.minus(2, ChronoUnit.DAYS));
        event.setPublishedBy(ownerId);
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private UUID insertAppeal(UUID eventId, UUID studentId) {
        UUID id = UUID.randomUUID();
        Instant t0 = Instant.now().minus(1, ChronoUnit.DAYS);
        jdbcTemplate.update("""
                INSERT INTO appeals (
                    id, event_id, student_id, round, assigned_role, category, status,
                    reason, t0_anchor_at, deadline_at
                ) VALUES (
                    :id, :eventId, :studentId, 1, 'CVHT', 'ATTENDANCE_MISSING', 'PENDING',
                    'Lý do khiếu nại tạm dừng chế tài QE-226', :t0, :deadline
                )
                """,
                new MapSqlParameterSource()
                        .addValue("id", id, Types.OTHER)
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("studentId", studentId, Types.OTHER)
                        .addValue("t0", Timestamp.from(t0), Types.TIMESTAMP)
                        .addValue("deadline", Timestamp.from(t0.plus(5, ChronoUnit.DAYS)), Types.TIMESTAMP)
        );
        return id;
    }

    private UUID insertRestriction(
            UUID studentId,
            UUID eventId,
            Instant bannedUntil,
            UUID pausedByAppealId,
            UUID liftedBy,
            String liftedReason,
            Instant liftedAt
    ) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO student_restrictions (
                    id, student_id, source_event_id, banned_until,
                    paused_by_appeal_id, lifted_by, lifted_reason, lifted_at
                ) VALUES (
                    :id, :studentId, :eventId, :bannedUntil,
                    :pausedByAppealId, :liftedBy, :liftedReason, :liftedAt
                )
                """,
                new MapSqlParameterSource()
                        .addValue("id", id, Types.OTHER)
                        .addValue("studentId", studentId, Types.OTHER)
                        .addValue("eventId", eventId, Types.OTHER)
                        .addValue("bannedUntil", Timestamp.from(bannedUntil), Types.TIMESTAMP)
                        .addValue("pausedByAppealId", pausedByAppealId, Types.OTHER)
                        .addValue("liftedBy", liftedBy, Types.OTHER)
                        .addValue("liftedReason", liftedReason, Types.VARCHAR)
                        .addValue("liftedAt", liftedAt != null ? Timestamp.from(liftedAt) : null, Types.TIMESTAMP)
        );
        return id;
    }
}
