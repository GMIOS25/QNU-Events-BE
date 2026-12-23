package vn.edu.qnu.events.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.qnu.events.attendance.Attendance;
import vn.edu.qnu.events.attendance.AttendanceRepository;
import vn.edu.qnu.events.attendance.QrTokenService;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.evidence.AttendanceEvidence;
import vn.edu.qnu.events.evidence.AttendanceEvidenceRepository;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.Registration;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-51 / Subsumed QE-50 (NFR-QUAL-009, NFR-SEC-015):
 * Kiểm thử tích hợp phủ định phân quyền &amp; phạm vi dữ liệu toàn hệ thống cho cả 5 vai trò
 * ({@code STUDENT}, {@code CLASS_REPRESENTATIVE}, {@code CVHT}, {@code EVENT_OWNER}, {@code SYSTEM_ADMIN})
 * sử dụng JWT thật từ {@link AuthService#login(LoginRequest)} trên PostgreSQL 17 thật.
 *
 * <p>Mỗi ca phủ định đi kèm đối chứng dương (positive control) để xác nhận việc từ chối đến từ
 * kiểm soát phân quyền/phạm vi dữ liệu chứ không do dữ liệu fixture hỏng.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class RbacFiveRoleNegativeIT {

    private static final String DEMO_PASSWORD = "Demo@12345";
    private static final double QNU_LAT = 13.758900;
    private static final double QNU_LNG = 109.218300;
    private static final byte[] MIN_JPEG = new byte[]{
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01,
            0x01, 0x01, 0x00, 0x48, 0x00, 0x48, 0x00, 0x00,
            (byte) 0xFF, (byte) 0xD9
    };

    private static final String STUDENT = "STUDENT";
    private static final String BCS = "CLASS_REPRESENTATIVE";
    private static final String CVHT = "CVHT";
    private static final String OWNER = "EVENT_OWNER";
    private static final String ADMIN = "SYSTEM_ADMIN";
    private static final List<String> ALL_ROLES = List.of(STUDENT, BCS, CVHT, OWNER, ADMIN);

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthService authService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private OrgClassRepository orgClassRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private RegistrationRepository registrationRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private AttendanceEvidenceRepository evidenceRepository;
    @Autowired private EvidenceStoragePort evidenceStoragePort;
    @Autowired private QrTokenService qrTokenService;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private UUID k49Class1Id;
    private UUID k49Class2Id;
    private UUID owner01Id;
    private UUID owner02Id;
    private UUID sv001Id;
    private UUID sv002Id;
    private UUID sv003Id;
    private UUID cvht01Id;
    private UUID admin01Id;

    private String sv001Token;
    private String sv002Token;
    private String sv003Token;
    private String owner01Token;
    private String owner02Token;
    private String cvht01Token;
    private String admin01Token;
    private String pureBcsToken;
    private UUID pureBcsUserId;

    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdBcsAssignmentIds = new ArrayList<>();
    private final List<UUID> createdAdvisorAssignmentIds = new ArrayList<>();
    private final List<UUID> createdNotificationIds = new ArrayList<>();
    private final List<UUID> createdDepartmentIds = new ArrayList<>();
    private final List<String> createdStorageKeys = new ArrayList<>();

    @BeforeEach
    void setUp() {
        k49Class1Id = orgClassRepository.findByCode("K49CNTT1").orElseThrow().getId();
        k49Class2Id = orgClassRepository.findByCode("K49CNTT2").orElseThrow().getId();

        owner01Id = userId("owner01");
        owner02Id = userId("owner02");
        sv001Id = userId("sv001");
        sv002Id = userId("sv002");
        sv003Id = userId("sv003");
        cvht01Id = userId("cvht01");
        admin01Id = userId("admin01");

        // Đăng nhập mỗi tài khoản demo tối đa 1 lần để tránh chạm giới hạn MAX_ACTIVE_SESSIONS = 5
        sv001Token = loginToken("sv001");
        sv002Token = loginToken("sv002");
        sv003Token = loginToken("sv003");
        owner01Token = loginToken("owner01");
        owner02Token = loginToken("owner02");
        cvht01Token = loginToken("cvht01");
        admin01Token = loginToken("admin01");

        AppUser pureBcs = createTempUser("qe51_pbcs", Set.of(BCS), k49Class1Id, null);
        pureBcsUserId = pureBcs.getId();
        pureBcsToken = loginToken(pureBcs.getLoginId());
    }

    @AfterEach
    void tearDown() {
        for (String key : createdStorageKeys) {
            try {
                evidenceStoragePort.delete(key);
            } catch (RuntimeException ignored) {
            }
        }
        createdStorageKeys.clear();

        for (UUID notifId : createdNotificationIds) {
            jdbcTemplate.update("DELETE FROM notifications WHERE id = ?", notifId);
        }
        createdNotificationIds.clear();

        for (UUID eventId : createdEventIds) {
            jdbcTemplate.update("DELETE FROM student_restrictions WHERE source_event_id = ?", eventId);
            jdbcTemplate.update("UPDATE appeals SET parent_appeal_id = NULL WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM appeals WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM attendance_evidences WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM attendance_attempts WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM attendances WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM registrations WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM event_pools WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM event_audience WHERE event_id = ?", eventId);
            jdbcTemplate.update("DELETE FROM events WHERE id = ?", eventId);
        }
        createdEventIds.clear();

        for (UUID id : createdBcsAssignmentIds) {
            jdbcTemplate.update("DELETE FROM bcs_class_assignment WHERE id = ?", id);
        }
        createdBcsAssignmentIds.clear();

        for (UUID id : createdAdvisorAssignmentIds) {
            jdbcTemplate.update("DELETE FROM advisor_class_assignment WHERE id = ?", id);
        }
        createdAdvisorAssignmentIds.clear();

        for (UUID uid : createdUserIds) {
            jdbcTemplate.update("DELETE FROM credential_tokens WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM auth_session WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM notifications WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM bcs_class_assignment WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM advisor_class_assignment WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM user_role WHERE user_id = ?", uid);
            // Không xóa audit_logs (trigger bất biến); user đã có audit được giữ ở trạng thái LOCKED và gỡ FK lớp/đơn vị
            int deleted = jdbcTemplate.update(
                    "DELETE FROM app_user WHERE id = ? AND NOT EXISTS (SELECT 1 FROM audit_logs WHERE actor_id = ?)",
                    uid, uid
            );
            if (deleted == 0) {
                jdbcTemplate.update(
                        "UPDATE app_user SET class_id = NULL, unit_id = NULL, status = 'LOCKED' WHERE id = ?",
                        uid
                );
            }
        }
        createdUserIds.clear();

        for (UUID deptId : createdDepartmentIds) {
            jdbcTemplate.update(
                    "DELETE FROM org_department WHERE id = ? AND NOT EXISTS (SELECT 1 FROM app_user WHERE unit_id = ?)",
                    deptId, deptId
            );
        }
        createdDepartmentIds.clear();
    }

    // =========================================================================
    // RBAC-NEG-01: Real-JWT 5-Role Negative Matrix Sweep (24 Sprint 3 + core)
    // =========================================================================
    private record Probe(HttpMethod method, String path, Set<String> allowedRoles, String jsonBody) {
        static Probe of(HttpMethod m, String p, String... roles) {
            return new Probe(m, p, Set.of(roles), null);
        }

        static Probe json(HttpMethod m, String p, String body, String... roles) {
            return new Probe(m, p, Set.of(roles), body);
        }
    }

    @Test
    @DisplayName("RBAC-NEG-01: Quét JWT thật trên 5 vai trò + khách cho 24 endpoint Sprint 3 và endpoint cốt lõi Sprint 1-2")
    void rbacNeg01_realJwtFiveRoleSweepAcrossSprint3AndCoreEndpoints() throws Exception {
        UUID sampleId = UUID.randomUUID();
        String nowIso = Instant.now().minus(1, ChronoUnit.DAYS).toString();
        String endIso = Instant.now().plus(2, ChronoUnit.DAYS).toString();
        String calendarQuery = "?view=WEEK&from=" + nowIso + "&to=" + endIso;

        List<Probe> probes = List.of(
                // 24 Sprint 3 endpoints
                Probe.of(HttpMethod.GET, "/api/v1/events/calendar" + calendarQuery, STUDENT, CVHT, OWNER),
                Probe.of(HttpMethod.GET, "/api/v1/events/" + sampleId + "/participants", OWNER),
                Probe.of(HttpMethod.GET, "/api/v1/events/" + sampleId + "/export", OWNER, ADMIN),
                Probe.of(HttpMethod.GET, "/api/v1/admin/exports/events", ADMIN),
                Probe.of(HttpMethod.GET, "/api/v1/exports/departments", OWNER, ADMIN),
                Probe.of(HttpMethod.GET, "/api/v1/admin/users", ADMIN),
                Probe.of(HttpMethod.GET, "/api/v1/admin/users/" + sampleId, ADMIN),
                Probe.json(HttpMethod.POST, "/api/v1/admin/users/" + sampleId + "/grant-role",
                        "{\"role\":\"STUDENT\",\"reason\":\"test\"}", ADMIN),
                Probe.json(HttpMethod.POST, "/api/v1/admin/users/" + sampleId + "/revoke-role",
                        "{\"role\":\"STUDENT\",\"reason\":\"test\"}", ADMIN),
                Probe.json(HttpMethod.POST, "/api/v1/admin/users/" + sampleId + "/lock",
                        "{\"reason\":\"test\"}", ADMIN),
                Probe.json(HttpMethod.POST, "/api/v1/admin/users/" + sampleId + "/unlock",
                        "{\"reason\":\"test\"}", ADMIN),
                Probe.of(HttpMethod.POST, "/api/v1/admin/users/" + sampleId + "/activation-link", ADMIN),
                Probe.of(HttpMethod.POST, "/api/v1/admin/users/" + sampleId + "/reset-link", ADMIN),
                Probe.of(HttpMethod.GET, "/api/v1/admin/departments", ADMIN),
                Probe.of(HttpMethod.GET, "/api/v1/admin/audit-logs", ADMIN),
                Probe.of(HttpMethod.GET, "/api/v1/admin/audit-logs/actions", ADMIN),
                Probe.json(HttpMethod.POST, "/api/v1/events/" + sampleId + "/attendance/offline-sync",
                        "{\"items\":[]}", STUDENT),
                Probe.of(HttpMethod.GET, "/api/v1/me/restrictions", STUDENT),
                Probe.json(HttpMethod.POST, "/api/v1/restrictions/" + sampleId + "/lift",
                        "{\"reason\":\"test\"}", OWNER),
                // Core Sprint 1-2 endpoints representing every role boundary
                Probe.of(HttpMethod.GET, "/api/v1/events", STUDENT, OWNER),
                Probe.of(HttpMethod.GET, "/api/v1/events/" + sampleId, STUDENT, OWNER),
                Probe.json(HttpMethod.POST, "/api/v1/events", "{}", OWNER),
                Probe.of(HttpMethod.GET, "/api/v1/events/" + sampleId + "/qr", OWNER),
                Probe.of(HttpMethod.GET, "/api/v1/classes", OWNER, ADMIN),
                Probe.of(HttpMethod.GET, "/api/v1/admin/class-assignments?type=BCS", ADMIN),
                Probe.of(HttpMethod.GET, "/api/v1/admin/imports/students/template", ADMIN),
                Probe.of(HttpMethod.GET, "/api/v1/me/history", STUDENT),
                Probe.of(HttpMethod.GET, "/api/v1/review/evidences", BCS),
                Probe.of(HttpMethod.POST, "/api/v1/review/evidences/" + sampleId + "/approve", BCS),
                Probe.of(HttpMethod.GET, "/api/v1/review/evidences/" + sampleId + "/file", STUDENT, BCS, CVHT, OWNER),
                Probe.of(HttpMethod.GET, "/api/v1/me/appeals", STUDENT),
                Probe.of(HttpMethod.GET, "/api/v1/advisor/appeals", CVHT),
                Probe.of(HttpMethod.GET, "/api/v1/owner/appeals", OWNER)
        );

        Map<String, String> tokenByRole = Map.of(
                STUDENT, sv001Token,
                BCS, pureBcsToken,
                CVHT, cvht01Token,
                OWNER, owner01Token,
                ADMIN, admin01Token
        );

        for (Probe probe : probes) {
            // 1. Anonymous -> 401 UNAUTHENTICATED
            MockHttpServletRequestBuilder anonReq = request(probe.method(), probe.path());
            if (probe.jsonBody() != null) {
                anonReq.contentType(MediaType.APPLICATION_JSON).content(probe.jsonBody());
            }
            mockMvc.perform(anonReq)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                    .andExpect(jsonPath("$.traceId").isNotEmpty());

            // 2. Every role NOT in allowedRoles -> 403 FORBIDDEN (ApiError envelope, no stacktrace)
            for (String role : ALL_ROLES) {
                MockHttpServletRequestBuilder req = request(probe.method(), probe.path())
                        .header("Authorization", "Bearer " + tokenByRole.get(role));
                if (probe.jsonBody() != null) {
                    req.contentType(MediaType.APPLICATION_JSON).content(probe.jsonBody());
                }
                MockHttpServletResponse resp = mockMvc.perform(req).andReturn().getResponse();
                if (!probe.allowedRoles().contains(role)) {
                    assertThat(resp.getStatus())
                            .as("Expected 403 for role=%s on %s %s", role, probe.method(), probe.path())
                            .isEqualTo(403);
                    JsonNode err = objectMapper.readTree(resp.getContentAsString());
                    assertThat(err.path("code").asText()).isEqualTo("FORBIDDEN");
                    assertThat(err.path("traceId").asText()).isNotBlank();
                    assertThat(resp.getContentAsString()).doesNotContain("Exception", "vn.edu.qnu");
                } else {
                    assertThat(resp.getStatus())
                            .as("Allowed role=%s should pass RBAC layer (not 401/403) on %s %s",
                                    role, probe.method(), probe.path())
                            .isNotIn(401, 403);
                }
            }
        }

        // 3. Undeclared HTTP methods on sensitive resources -> 403 denyAll for every role
        record UndeclaredRoute(HttpMethod method, String path) {}
        List<UndeclaredRoute> undeclared = List.of(
                new UndeclaredRoute(HttpMethod.POST, "/api/v1/admin/audit-logs"),
                new UndeclaredRoute(HttpMethod.DELETE, "/api/v1/admin/audit-logs"),
                new UndeclaredRoute(HttpMethod.DELETE, "/api/v1/me/history"),
                new UndeclaredRoute(HttpMethod.PATCH, "/api/v1/admin/users/" + sampleId)
        );
        for (String role : ALL_ROLES) {
            for (UndeclaredRoute route : undeclared) {
                mockMvc.perform(request(route.method(), route.path())
                                .header("Authorization", "Bearer " + tokenByRole.get(role)))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            }
        }
    }

    // =========================================================================
    // RBAC-NEG-02: Auth Tampering, Session Revocation & Instant Role/Lock
    // =========================================================================
    @Test
    @DisplayName("RBAC-NEG-02: Giả mạo JWT, logout/logout-all, khóa tài khoản, gỡ role và đổi mật khẩu có hiệu lực tức thì")
    void rbacNeg02_authTamperingAndInstantRevocation() throws Exception {
        // 1. Missing / Basic / malformed / tampered role payload -> 401 UNAUTHENTICATED
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Basic dXNlcjpwYXNz"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer not.a.valid.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        String[] parts = sv001Token.split("\\.");
        assertThat(parts).hasSize(3);
        String payloadJson = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String escalatedPayload = payloadJson.replace("STUDENT", "SYSTEM_ADMIN");
        String tamperedJwt = parts[0] + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(escalatedPayload.getBytes(StandardCharsets.UTF_8))
                + "." + parts[2];
        mockMvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + tamperedJwt))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        // 2. logout revokes current session immediately
        AppUser logoutUser = createTempUser("qe51_logout", Set.of(STUDENT), k49Class1Id, null);
        String tLogout = loginToken(logoutUser.getLoginId());
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + tLogout))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + tLogout))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + tLogout))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        // 3. logout-all revokes all active sessions
        String s1 = loginToken(logoutUser.getLoginId());
        String s2 = loginToken(logoutUser.getLoginId());
        mockMvc.perform(post("/api/v1/auth/logout-all").header("Authorization", "Bearer " + s1))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + s1))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + s2))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        // 4. Admin lock revokes active JWT immediately and blocks new login (403)
        AppUser lockUser = createTempUser("qe51_lock", Set.of(STUDENT), k49Class1Id, null);
        String lockToken = loginToken(lockUser.getLoginId());
        mockMvc.perform(post("/api/v1/admin/users/" + lockUser.getId() + "/lock")
                        .header("Authorization", "Bearer " + admin01Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"QE-51 test lock\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + lockToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("loginId", lockUser.getLoginId(), "password", DEMO_PASSWORD))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 5. Admin revoke-role revokes old JWT and removes role on re-login
        AppUser dualUser = createTempUser("qe51_revrole", Set.of(STUDENT, OWNER), k49Class1Id, null);
        String dualOldToken = loginToken(dualUser.getLoginId());
        mockMvc.perform(post("/api/v1/admin/users/" + dualUser.getId() + "/revoke-role")
                        .header("Authorization", "Bearer " + admin01Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"EVENT_OWNER\",\"reason\":\"QE-51 revoke owner\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + dualOldToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        String dualNewToken = loginToken(dualUser.getLoginId());
        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", "Bearer " + dualNewToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 6. change-password revokes old JWT immediately
        AppUser pwUser = createTempUser("qe51_chpw", Set.of(STUDENT), k49Class1Id, null);
        String pwOldToken = loginToken(pwUser.getLoginId());
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header("Authorization", "Bearer " + pwOldToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", DEMO_PASSWORD,
                                "newPassword", "NewStrong@12345"
                        ))))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + pwOldToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    // =========================================================================
    // RBAC-NEG-03: STUDENT Data-Scope, GPS Masking & Anti-IDOR Isolation
    // =========================================================================
    @Test
    @DisplayName("RBAC-NEG-03: Cô lập dữ liệu STUDENT (sai lớp, DRAFT/CANCELLED, ẩn GPS, Anti-IDOR, proxy file)")
    void rbacNeg03_studentDataScopeAndAntiIdorIsolation() throws Exception {
        Event draftEvent = createEvent(owner01Id, "QE51 Draft", EventStatus.DRAFT, AttendanceMethod.DYNAMIC_QR,
                Set.of(k49Class1Id), Instant.now().plus(2, ChronoUnit.DAYS), true, false);
        Event pubGpsClass1 = createEvent(owner01Id, "QE51 GPS Class1", EventStatus.PUBLISHED, AttendanceMethod.GPS,
                Set.of(k49Class1Id), Instant.now().plus(2, ChronoUnit.DAYS), true, true);
        Event cancelledEvent = createEvent(owner01Id, "QE51 Cancelled", EventStatus.CANCELLED, AttendanceMethod.DYNAMIC_QR,
                Set.of(k49Class1Id), Instant.now().plus(2, ChronoUnit.DAYS), true, false);
        Event pastEvent = createEvent(owner01Id, "QE51 Past", EventStatus.PUBLISHED, AttendanceMethod.EVIDENCE,
                Set.of(k49Class1Id), Instant.now().minus(3, ChronoUnit.DAYS), true, false);

        Registration sv1Reg = saveRegistration(pubGpsClass1.getId(), sv001Id, RegistrationStatus.REGISTERED);
        saveRegistration(pastEvent.getId(), sv001Id, RegistrationStatus.REGISTERED);

        Attendance sv1Att = saveAttendance(pastEvent.getId(), sv001Id, "EVIDENCE", "REJECTED");
        AttendanceEvidence sv1Ev = saveEvidenceWithFile(pastEvent.getId(), sv1Att.getId(), sv001Id, sv001Id, false, Instant.now());
        // Proxy evidence submitted by sv002 for sv001
        Attendance sv1ProxyAtt = saveAttendance(pubGpsClass1.getId(), sv001Id, "PROXY_EVIDENCE", "PENDING");
        AttendanceEvidence proxyEv = saveEvidenceWithFile(pubGpsClass1.getId(), sv1ProxyAtt.getId(), sv001Id, sv002Id, true, null);

        UUID sv1AppealId = insertAppeal(pastEvent.getId(), sv001Id, sv1Att.getId(), 1, "CVHT",
                "EVIDENCE_REJECTED", "REJECTED", Instant.now());
        UUID sv1NotifId = insertNotification(sv001Id, "QE51 notif private");
        insertRestriction(sv001Id, pastEvent.getId(), Instant.now().plus(7, ChronoUnit.DAYS), null);

        // Positive control: sv001 sees pubGpsClass1 without exact GPS coordinates
        mockMvc.perform(get("/api/v1/events/" + pubGpsClass1.getId()).header("Authorization", "Bearer " + sv001Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(pubGpsClass1.getId().toString()))
                .andExpect(jsonPath("$.gpsLat").value(nullValue()))
                .andExpect(jsonPath("$.gpsLng").value(nullValue()));

        // sv003 (K49CNTT2) cannot see DRAFT, CANCELLED or K49CNTT1 event in list, calendar or detail
        String sv3Events = mockMvc.perform(get("/api/v1/events?size=100").header("Authorization", "Bearer " + sv003Token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(sv3Events).doesNotContain(draftEvent.getId().toString(), pubGpsClass1.getId().toString(), cancelledEvent.getId().toString());

        String sv3Cal = mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().plus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .header("Authorization", "Bearer " + sv003Token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(sv3Cal).doesNotContain(draftEvent.getId().toString(), pubGpsClass1.getId().toString(), cancelledEvent.getId().toString());

        for (Event hidden : List.of(draftEvent, pubGpsClass1, cancelledEvent)) {
            mockMvc.perform(get("/api/v1/events/" + hidden.getId()).header("Authorization", "Bearer " + sv003Token))
                    .andExpect(status().isNotFound());
        }
        mockMvc.perform(post("/api/v1/events/" + pubGpsClass1.getId() + "/registrations")
                        .header("Authorization", "Bearer " + sv003Token)
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_IN_AUDIENCE"));
        mockMvc.perform(get("/api/v1/events/" + pubGpsClass1.getId() + "/attendance/me")
                        .header("Authorization", "Bearer " + sv003Token))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/v1/events/" + pubGpsClass1.getId() + "/registrations/me")
                        .header("Authorization", "Bearer " + sv003Token))
                .andExpect(status().isNotFound());
        assertThat(registrationRepository.findById(sv1Reg.getId()).orElseThrow().getStatus())
                .isEqualTo(RegistrationStatus.REGISTERED);

        // Positive control for sv001 private data
        mockMvc.perform(get("/api/v1/me/restrictions").header("Authorization", "Bearer " + sv001Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sourceEventId").value(pastEvent.getId().toString()));
        mockMvc.perform(get("/api/v1/me/appeals").header("Authorization", "Bearer " + sv001Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id == '" + sv1AppealId + "')]").exists());

        // Anti-IDOR: sv002 passing sv001's IDs in query params / header cannot read sv001 data
        String sv2Hist = mockMvc.perform(get("/api/v1/me/history")
                        .param("studentId", sv001Id.toString())
                        .param("userId", sv001Id.toString())
                        .header("X-Student-Id", sv001Id.toString())
                        .header("Authorization", "Bearer " + sv002Token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(sv2Hist).doesNotContain(pastEvent.getId().toString());

        String sv2Res = mockMvc.perform(get("/api/v1/me/restrictions")
                        .param("studentId", sv001Id.toString())
                        .header("X-Student-Id", sv001Id.toString())
                        .header("Authorization", "Bearer " + sv002Token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(sv2Res).isEqualTo("[]");

        String sv2App = mockMvc.perform(get("/api/v1/me/appeals")
                        .param("studentId", sv001Id.toString())
                        .header("X-Student-Id", sv001Id.toString())
                        .header("Authorization", "Bearer " + sv002Token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(sv2App).doesNotContain(sv1AppealId.toString());

        // Cross-student resource access -> 404
        mockMvc.perform(get("/api/v1/review/evidences/" + sv1Ev.getId() + "/file")
                        .header("Authorization", "Bearer " + sv002Token))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/appeals/" + sv1AppealId + "/escalate")
                        .header("Authorization", "Bearer " + sv002Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Thử phúc khảo đơn của người khác\"}"))
                .andExpect(status().isNotFound());
        // Unregistered student (sv003) using sv001's attendanceId -> 403 NOT_REGISTERED
        mockMvc.perform(post("/api/v1/events/" + pastEvent.getId() + "/appeals")
                        .header("Authorization", "Bearer " + sv003Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "EVIDENCE_REJECTED",
                                "attendanceId", sv1Att.getId().toString(),
                                "reason", "Thử dùng attendanceId của sv001 khi chưa đăng ký"
                        ))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_REGISTERED"));

        // Registered student (sv002) using sv001's attendanceId -> 404 NOT_FOUND
        saveRegistration(pastEvent.getId(), sv002Id, RegistrationStatus.REGISTERED);
        mockMvc.perform(post("/api/v1/events/" + pastEvent.getId() + "/appeals")
                        .header("Authorization", "Bearer " + sv002Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "category", "EVIDENCE_REJECTED",
                                "attendanceId", sv1Att.getId().toString(),
                                "reason", "Thử dùng attendanceId của sv001"
                        ))))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch("/api/v1/me/notifications/" + sv1NotifId + "/read")
                        .header("Authorization", "Bearer " + sv002Token))
                .andExpect(status().isNotFound());

        // Proxy submitter (sv002) cannot view proxy evidence file; owner student (sv001) can with Cache-Control: no-store
        mockMvc.perform(get("/api/v1/review/evidences/" + proxyEv.getId() + "/file")
                        .header("Authorization", "Bearer " + sv002Token))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/review/evidences/" + proxyEv.getId() + "/file")
                        .header("Authorization", "Bearer " + sv001Token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")));
    }

    // =========================================================================
    // RBAC-NEG-04: CLASS_REPRESENTATIVE Scope & Immediate Revocation
    // =========================================================================
    @Test
    @DisplayName("RBAC-NEG-04: Phạm vi BCS thuần & kiêm nhiệm, khác lớp 403/404 và thu hồi phân công tức thì")
    void rbacNeg04_bcsScopeAndImmediateRevocation() throws Exception {
        Event event = createEvent(owner01Id, "QE51 BCS Scope", EventStatus.PUBLISHED, AttendanceMethod.EVIDENCE,
                Set.of(k49Class1Id, k49Class2Id), Instant.now().plus(1, ChronoUnit.HOURS), true, false);
        Attendance att1 = saveAttendance(event.getId(), sv001Id, "EVIDENCE", "PENDING");
        AttendanceEvidence ev1 = saveEvidenceWithFile(event.getId(), att1.getId(), sv001Id, sv001Id, false, null);
        Attendance att2 = saveAttendance(event.getId(), sv003Id, "EVIDENCE", "PENDING");
        AttendanceEvidence ev2 = saveEvidenceWithFile(event.getId(), att2.getId(), sv003Id, sv003Id, false, null);

        // 1. Pure BCS is forbidden on /events and /events/{id} (QE-214: only STUDENT and EVENT_OWNER use these endpoints)
        mockMvc.perform(get("/api/v1/events").header("Authorization", "Bearer " + pureBcsToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get("/api/v1/events/" + event.getId()).header("Authorization", "Bearer " + pureBcsToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 2. Assign pure BCS to K49CNTT1 -> sees sv001 (class1) only, blocked from sv003 (class2)
        UUID assignmentId = insertBcsAssignment(pureBcsUserId, k49Class1Id);
        String listBody = mockMvc.perform(get("/api/v1/review/evidences")
                        .param("eventId", event.getId().toString())
                        .header("Authorization", "Bearer " + pureBcsToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(listBody).contains(ev1.getId().toString()).doesNotContain(ev2.getId().toString());

        mockMvc.perform(get("/api/v1/review/evidences/" + ev1.getId() + "/file")
                        .header("Authorization", "Bearer " + pureBcsToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/review/evidences/" + ev2.getId() + "/file")
                        .header("Authorization", "Bearer " + pureBcsToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/review/evidences/" + ev2.getId() + "/approve")
                        .header("Authorization", "Bearer " + pureBcsToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/review/evidences/" + ev2.getId() + "/reject")
                        .header("Authorization", "Bearer " + pureBcsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Ngoài lớp\"}"))
                .andExpect(status().isForbidden());
        assertThat(attendanceRepository.findById(att2.getId()).orElseThrow().getStatus()).isEqualTo("PENDING");

        // 3. Immediate revocation (A-QE103-02): same active JWT loses access immediately
        mockMvc.perform(delete("/api/v1/admin/class-assignments/bcs/" + assignmentId)
                        .header("Authorization", "Bearer " + admin01Token))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/review/evidences")
                        .param("eventId", event.getId().toString())
                        .header("Authorization", "Bearer " + pureBcsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(post("/api/v1/review/evidences/" + ev1.getId() + "/approve")
                        .header("Authorization", "Bearer " + pureBcsToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/review/evidences/" + ev1.getId() + "/file")
                        .header("Authorization", "Bearer " + pureBcsToken))
                .andExpect(status().isNotFound());

        // 4. Class assignment without BCS role grants zero access (A-QE103-01)
        AppUser studentOnly = createTempUser("qe51_nobcsrole", Set.of(STUDENT), k49Class1Id, null);
        insertBcsAssignment(studentOnly.getId(), k49Class1Id);
        String stOnlyToken = loginToken(studentOnly.getLoginId());
        mockMvc.perform(get("/api/v1/review/evidences").header("Authorization", "Bearer " + stOnlyToken))
                .andExpect(status().isForbidden());
    }

    // =========================================================================
    // RBAC-NEG-05: CVHT Scope, Cross-Class, Wrong-Round & Immediate Revocation
    // =========================================================================
    @Test
    @DisplayName("RBAC-NEG-05: Phạm vi CVHT (khác lớp, sai vòng, file chưa có đơn, lịch và thu hồi tức thì)")
    void rbacNeg05_cvhtScopeAndImmediateRevocation() throws Exception {
        AppUser tempCvht = createTempUser("qe51_cvht", Set.of(CVHT), k49Class1Id, null);
        UUID advAssignId = insertAdvisorAssignment(tempCvht.getId(), k49Class1Id);
        String tempCvhtToken = loginToken(tempCvht.getLoginId());

        Event class1Pub = createEvent(owner01Id, "QE51 CVHT C1", EventStatus.PUBLISHED, AttendanceMethod.EVIDENCE,
                Set.of(k49Class1Id), Instant.now().plus(2, ChronoUnit.DAYS), true, false);
        Event class1Draft = createEvent(owner01Id, "QE51 CVHT C1 Draft", EventStatus.DRAFT, AttendanceMethod.EVIDENCE,
                Set.of(k49Class1Id), Instant.now().plus(2, ChronoUnit.DAYS), true, false);
        Event class2Pub = createEvent(owner01Id, "QE51 CVHT C2", EventStatus.PUBLISHED, AttendanceMethod.EVIDENCE,
                Set.of(k49Class2Id), Instant.now().plus(2, ChronoUnit.DAYS), true, false);

        // Evidence file without CVHT appeal -> 404 (A-EVD-03)
        Attendance attNoAppeal = saveAttendance(class1Pub.getId(), sv001Id, "EVIDENCE", "PENDING");
        AttendanceEvidence evNoAppeal = saveEvidenceWithFile(class1Pub.getId(), attNoAppeal.getId(), sv001Id, sv001Id, false, null);

        // Class 1 student with CVHT round-1 appeal -> positive control 200
        Attendance attC1 = saveAttendance(class2Pub.getId(), sv001Id, "EVIDENCE", "REJECTED");
        AttendanceEvidence evC1 = saveEvidenceWithFile(class2Pub.getId(), attC1.getId(), sv001Id, sv001Id, false, Instant.now());
        UUID c1CvhtAppeal = insertAppeal(class2Pub.getId(), sv001Id, attC1.getId(), 1, "CVHT",
                "EVIDENCE_REJECTED", "PENDING", null);
        // Same class 1 student with OWNER-assigned appeal (NO_SHOW_WAIVER) -> CVHT must get 404
        UUID c1OwnerAppeal = insertAppeal(class1Pub.getId(), sv001Id, null, 1, "EVENT_OWNER",
                "NO_SHOW_WAIVER", "PENDING", null);
        // Class 2 student with CVHT appeal -> out-of-class CVHT must get 404
        Attendance attC2 = saveAttendance(class2Pub.getId(), sv003Id, "EVIDENCE", "REJECTED");
        AttendanceEvidence evC2 = saveEvidenceWithFile(class2Pub.getId(), attC2.getId(), sv003Id, sv003Id, false, Instant.now());
        UUID c2CvhtAppeal = insertAppeal(class2Pub.getId(), sv003Id, attC2.getId(), 1, "CVHT",
                "EVIDENCE_REJECTED", "PENDING", null);

        // Queue & decide isolation
        String queueBody = mockMvc.perform(get("/api/v1/advisor/appeals?size=50")
                        .header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(queueBody)
                .contains(c1CvhtAppeal.toString())
                .doesNotContain(c1OwnerAppeal.toString(), c2CvhtAppeal.toString());

        for (UUID forbiddenAppeal : List.of(c1OwnerAppeal, c2CvhtAppeal)) {
            mockMvc.perform(post("/api/v1/advisor/appeals/" + forbiddenAppeal + "/decide")
                            .header("Authorization", "Bearer " + tempCvhtToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"decision\":\"ACCEPTED\",\"note\":\"Ngoài phạm vi\"}"))
                    .andExpect(status().isNotFound());
        }

        // Evidence file rules for CVHT (A-EVD-03)
        mockMvc.perform(get("/api/v1/review/evidences/" + evNoAppeal.getId() + "/file")
                        .header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/review/evidences/" + evC2.getId() + "/file")
                        .header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/review/evidences/" + evC1.getId() + "/file")
                        .header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isOk());

        // Calendar & event detail rules
        String calBody = mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().plus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(calBody)
                .contains(class1Pub.getId().toString())
                .doesNotContain(class1Draft.getId().toString(), class2Pub.getId().toString());
        mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().plus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .param("as", "OWNER")
                        .header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().plus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .param("as", "STUDENT")
                        .header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isForbidden());
        // QE-214: CVHT reads assigned-class events through the calendar only; list and detail are forbidden
        mockMvc.perform(get("/api/v1/events").header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get("/api/v1/events/" + class1Pub.getId()).header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Immediate revocation (A-QE103-02)
        mockMvc.perform(delete("/api/v1/admin/class-assignments/advisor/" + advAssignId)
                        .header("Authorization", "Bearer " + admin01Token))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/advisor/appeals").header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(post("/api/v1/advisor/appeals/" + c1CvhtAppeal + "/decide")
                        .header("Authorization", "Bearer " + tempCvhtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"note\":\"Sau thu hồi\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/review/evidences/" + evC1.getId() + "/file")
                        .header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isNotFound());
        String calAfterRevoke = mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().plus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .header("Authorization", "Bearer " + tempCvhtToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(calAfterRevoke).isEqualTo("[]");

        // Advisor assignment without CVHT role grants zero access (A-QE103-01)
        AppUser noCvhtRole = createTempUser("qe51_nocvht", Set.of(STUDENT), k49Class1Id, null);
        insertAdvisorAssignment(noCvhtRole.getId(), k49Class1Id);
        mockMvc.perform(get("/api/v1/advisor/appeals").header("Authorization", "Bearer " + loginToken(noCvhtRole.getLoginId())))
                .andExpect(status().isForbidden());
    }

    // =========================================================================
    // RBAC-NEG-06: EVENT_OWNER Cross-Owner Negative Matrix (all resources)
    // =========================================================================
    @Test
    @DisplayName("RBAC-NEG-06: Chủ sự kiện B bị chặn toàn diện trên sự kiện/QR/participants/export/file/appeal/restriction của Chủ A")
    void rbacNeg06_crossOwnerNegativeMatrixAcrossAllOwnerResources() throws Exception {
        Event draft = createEvent(owner01Id, "QE51 O1 Draft", EventStatus.DRAFT, AttendanceMethod.DYNAMIC_QR,
                Set.of(k49Class1Id), Instant.now().plus(3, ChronoUnit.DAYS), true, false);
        Event pub = createEvent(owner01Id, "QE51 O1 Published GPS", EventStatus.PUBLISHED, AttendanceMethod.GPS,
                Set.of(k49Class1Id), Instant.now().minus(10, ChronoUnit.MINUTES), true, true);
        saveRegistration(pub.getId(), sv001Id, RegistrationStatus.REGISTERED);
        Attendance att = saveAttendance(pub.getId(), sv001Id, "EVIDENCE", "PENDING");
        AttendanceEvidence ev = saveEvidenceWithFile(pub.getId(), att.getId(), sv001Id, sv001Id, false, null);
        UUID ownerAppealId = insertAppeal(pub.getId(), sv001Id, null, 1, "EVENT_OWNER", "NO_SHOW_WAIVER", "PENDING", null);
        UUID cvhtAppealId = insertAppeal(pub.getId(), sv002Id, null, 1, "CVHT", "ATTENDANCE_MISSING", "PENDING", null);
        UUID restrictionId = insertRestriction(sv001Id, pub.getId(), Instant.now().plus(7, ChronoUnit.DAYS), null);

        // Positive controls for owner01
        mockMvc.perform(get("/api/v1/events/" + pub.getId()).header("Authorization", "Bearer " + owner01Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gpsLat").value(QNU_LAT))
                .andExpect(jsonPath("$.gpsLng").value(QNU_LNG));
        mockMvc.perform(get("/api/v1/events/" + pub.getId() + "/participants").header("Authorization", "Bearer " + owner01Token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/events/" + pub.getId() + "/export?format=csv").header("Authorization", "Bearer " + owner01Token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/review/evidences/" + ev.getId() + "/file").header("Authorization", "Bearer " + owner01Token))
                .andExpect(status().isOk());

        // owner02 blocked on list/calendar/detail/write/state/cancel/delete/qr/participants/export/file/appeals/restrictions
        String o2List = mockMvc.perform(get("/api/v1/events?size=100").header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(o2List).doesNotContain(draft.getId().toString(), pub.getId().toString());
        String o2Cal = mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().minus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(o2Cal).doesNotContain(draft.getId().toString(), pub.getId().toString());
        mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().minus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .param("as", "STUDENT")
                        .header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/events/" + pub.getId()).header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/events/" + draft.getId() + "/preview").header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/events/" + draft.getId() + "/publish")
                        .header("Authorization", "Bearer " + owner02Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirm\":true,\"previewVersion\":0}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/events/" + draft.getId())
                        .header("Authorization", "Bearer " + owner02Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventUpsertJson("Hijack Title", draft.getVersion(), false)))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/events/" + pub.getId() + "/state")
                        .header("Authorization", "Bearer " + owner02Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"CLOSE_REG\"}"))
                .andExpect(status().isForbidden());
        // Cancel checks ownership BEFORE validating reason (A-QE32-04)
        mockMvc.perform(post("/api/v1/events/" + pub.getId() + "/cancel")
                        .header("Authorization", "Bearer " + owner02Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/events/" + draft.getId())
                        .header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/events/" + pub.getId() + "/qr")
                        .header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.token").doesNotExist());
        mockMvc.perform(get("/api/v1/events/" + pub.getId() + "/participants")
                        .header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isNotFound());
        // Export checks ownership BEFORE filter validation (A-QE63-01) and writes EVENT_EXPORT_DENIED
        mockMvc.perform(get("/api/v1/events/" + pub.getId() + "/export?format=invalid_fmt")
                        .header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/events/" + pub.getId() + "/export?format=xlsx")
                        .header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isNotFound());
        Integer deniedExports = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'EVENT_EXPORT_DENIED' AND actor_id = ? AND target_id = ?",
                Integer.class, owner02Id, pub.getId().toString()
        );
        assertThat(deniedExports).isGreaterThanOrEqualTo(2);

        mockMvc.perform(get("/api/v1/review/evidences/" + ev.getId() + "/file")
                        .header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isNotFound());
        String o2Appeals = mockMvc.perform(get("/api/v1/owner/appeals?size=50")
                        .header("Authorization", "Bearer " + owner02Token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(o2Appeals).doesNotContain(ownerAppealId.toString());
        mockMvc.perform(post("/api/v1/owner/appeals/" + ownerAppealId + "/decide")
                        .header("Authorization", "Bearer " + owner02Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"note\":\"Chéo chủ sự kiện\"}"))
                .andExpect(status().isNotFound());

        // owner01 cannot decide a CVHT-assigned round-1 appeal on their own event
        mockMvc.perform(post("/api/v1/owner/appeals/" + cvhtAppealId + "/decide")
                        .header("Authorization", "Bearer " + owner01Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"note\":\"Chưa tới vòng Owner\"}"))
                .andExpect(status().isNotFound());

        // owner02 cannot lift owner01's student restriction (checked before reason validation, A-QE14-03)
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner02Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        Integer deniedLifts = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'RESTRICTION_LIFT' AND outcome = 'DENIED' AND actor_id = ? AND target_id = ?",
                Integer.class, owner02Id, restrictionId.toString()
        );
        assertThat(deniedLifts).isGreaterThanOrEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT lifted_at FROM student_restrictions WHERE id = ?", Timestamp.class, restrictionId))
                .isNull();

        // Positive control: owner01 lifts their own event restriction
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + owner01Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Gỡ hợp lệ bởi chủ sự kiện\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LIFTED"));
    }

    // =========================================================================
    // RBAC-NEG-07: SYSTEM_ADMIN Separation of Duties & Self-Protection Guards
    // =========================================================================
    @Test
    @DisplayName("RBAC-NEG-07: SYSTEM_ADMIN tách biệt nghiệp vụ (trừ export QE-63) và bảo vệ tự khóa/tự gỡ/unitId/token")
    void rbacNeg07_adminSeparationAndProtectionGuards() throws Exception {
        Event pub = createEvent(owner01Id, "QE51 Admin Export", EventStatus.PUBLISHED, AttendanceMethod.DYNAMIC_QR,
                Set.of(k49Class1Id), Instant.now().plus(2, ChronoUnit.DAYS), true, false);
        UUID restrictionId = insertRestriction(sv001Id, pub.getId(), Instant.now().plus(7, ChronoUnit.DAYS), null);

        // Positive controls for Admin export lookups (QE-63)
        mockMvc.perform(get("/api/v1/admin/exports/events").header("Authorization", "Bearer " + admin01Token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/exports/departments").header("Authorization", "Bearer " + admin01Token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/events/" + pub.getId() + "/export?format=csv")
                        .header("Authorization", "Bearer " + admin01Token))
                .andExpect(status().isOk());

        // Admin blocked from lifting restriction directly (EVENT_OWNER only)
        mockMvc.perform(post("/api/v1/restrictions/" + restrictionId + "/lift")
                        .header("Authorization", "Bearer " + admin01Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Admin thử gỡ\"}"))
                .andExpect(status().isForbidden());

        // Self-lock & self-revoke SYSTEM_ADMIN blocked (A-QE35-06)
        mockMvc.perform(post("/api/v1/admin/users/" + admin01Id + "/lock")
                        .header("Authorization", "Bearer " + admin01Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Tự khóa\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details.reason").value("SELF_LOCK"));
        mockMvc.perform(post("/api/v1/admin/users/" + admin01Id + "/revoke-role")
                        .header("Authorization", "Bearer " + admin01Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"SYSTEM_ADMIN\",\"reason\":\"Tự gỡ admin\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details.reason").value("SELF_ADMIN_REVOKE"));

        // Revoking last role blocked (400)
        AppUser singleRole = createTempUser("qe51_lastrole", Set.of(STUDENT), k49Class1Id, null);
        mockMvc.perform(post("/api/v1/admin/users/" + singleRole.getId() + "/revoke-role")
                        .header("Authorization", "Bearer " + admin01Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"STUDENT\",\"reason\":\"Gỡ vai trò cuối\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // Granting EVENT_OWNER without or with unknown unitId blocked (400, A-QE35-04)
        mockMvc.perform(post("/api/v1/admin/users/" + singleRole.getId() + "/grant-role")
                        .header("Authorization", "Bearer " + admin01Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"EVENT_OWNER\",\"reason\":\"Thiếu unitId\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.unitId").exists());
        mockMvc.perform(post("/api/v1/admin/users/" + singleRole.getId() + "/grant-role")
                        .header("Authorization", "Bearer " + admin01Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"EVENT_OWNER\",\"unitId\":\"" + UUID.randomUUID() + "\",\"reason\":\"Sai unitId\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.unitId").exists());

        // Revoking BCS assignment through ADVISOR path -> 404 (A-QE103-03)
        UUID bcsAssignId = insertBcsAssignment(pureBcsUserId, k49Class1Id);
        mockMvc.perform(delete("/api/v1/admin/class-assignments/advisor/" + bcsAssignId)
                        .header("Authorization", "Bearer " + admin01Token))
                .andExpect(status().isNotFound());

        // Activation link rejected if password already set (A-QE73-05)
        mockMvc.perform(post("/api/v1/admin/users/" + singleRole.getId() + "/activation-link")
                        .header("Authorization", "Bearer " + admin01Token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.reason").value("PASSWORD_ALREADY_SET"));

        // Reset link rejected for LOCKED account
        AppUser locked = createTempUser("qe51_locked_rst", Set.of(STUDENT), k49Class1Id, null);
        jdbcTemplate.update("UPDATE app_user SET status = 'LOCKED' WHERE id = ?", locked.getId());
        mockMvc.perform(post("/api/v1/admin/users/" + locked.getId() + "/reset-link")
                        .header("Authorization", "Bearer " + admin01Token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.reason").value("USER_LOCKED"));
    }

    // =========================================================================
    // RBAC-NEG-08: Multi-Role Perspective & Boundary Enforcement
    // =========================================================================
    @Test
    @DisplayName("RBAC-NEG-08: Người kiêm nhiệm hai vai trò tuân thủ tham số ?as= và không vượt rào vòng/lớp/sở hữu")
    void rbacNeg08_multiRolePerspectiveAndBoundaryEnforcement() throws Exception {
        AppUser ownerStudent = createTempUser("qe51_ownst", Set.of(OWNER, STUDENT), k49Class1Id, null);
        String ownStToken = loginToken(ownerStudent.getLoginId());

        Event ownDraft = createEvent(ownerStudent.getId(), "QE51 Dual Draft", EventStatus.DRAFT, AttendanceMethod.DYNAMIC_QR,
                Set.of(k49Class1Id), Instant.now().plus(2, ChronoUnit.DAYS), true, false);
        Event ownGps = createEvent(ownerStudent.getId(), "QE51 Dual GPS", EventStatus.PUBLISHED, AttendanceMethod.GPS,
                Set.of(k49Class1Id), Instant.now().plus(2, ChronoUnit.DAYS), true, true);
        Event o1Class1 = createEvent(owner01Id, "QE51 O1 C1", EventStatus.PUBLISHED, AttendanceMethod.GPS,
                Set.of(k49Class1Id), Instant.now().plus(2, ChronoUnit.DAYS), true, true);
        Event o1Class2 = createEvent(owner01Id, "QE51 O1 C2", EventStatus.PUBLISHED, AttendanceMethod.DYNAMIC_QR,
                Set.of(k49Class2Id), Instant.now().plus(2, ChronoUnit.DAYS), true, false);

        // EVENT_OWNER + STUDENT viewing own GPS event with ?as=STUDENT hides GPS coordinates
        mockMvc.perform(get("/api/v1/events/" + ownGps.getId()).param("as", "STUDENT")
                        .header("Authorization", "Bearer " + ownStToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gpsLat").value(nullValue()))
                .andExpect(jsonPath("$.gpsLng").value(nullValue()));
        // Viewing own DRAFT as STUDENT -> 404
        mockMvc.perform(get("/api/v1/events/" + ownDraft.getId()).param("as", "STUDENT")
                        .header("Authorization", "Bearer " + ownStToken))
                .andExpect(status().isNotFound());
        // Viewing own GPS event as OWNER -> shows GPS coordinates
        mockMvc.perform(get("/api/v1/events/" + ownGps.getId()).param("as", "OWNER")
                        .header("Authorization", "Bearer " + ownStToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gpsLat").value(QNU_LAT))
                .andExpect(jsonPath("$.gpsLng").value(QNU_LNG));
        // Viewing owner01's K49CNTT1 event: ?as=OWNER -> 404, ?as=STUDENT -> 200 (no GPS); K49CNTT2 -> 404
        mockMvc.perform(get("/api/v1/events/" + o1Class1.getId()).param("as", "OWNER")
                        .header("Authorization", "Bearer " + ownStToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/events/" + o1Class1.getId()).param("as", "STUDENT")
                        .header("Authorization", "Bearer " + ownStToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gpsLat").value(nullValue()))
                .andExpect(jsonPath("$.gpsLng").value(nullValue()));
        mockMvc.perform(get("/api/v1/events/" + o1Class2.getId()).param("as", "STUDENT")
                        .header("Authorization", "Bearer " + ownStToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().plus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .param("as", "CVHT")
                        .header("Authorization", "Bearer " + ownStToken))
                .andExpect(status().isForbidden());

        // CVHT + EVENT_OWNER dual role
        AppUser cvhtOwner = createTempUser("qe51_cvhtown", Set.of(CVHT, OWNER), k49Class1Id, null);
        insertAdvisorAssignment(cvhtOwner.getId(), k49Class1Id);
        String coToken = loginToken(cvhtOwner.getLoginId());

        mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().plus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .param("as", "STUDENT")
                        .header("Authorization", "Bearer " + coToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().plus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .param("as", "CVHT")
                        .header("Authorization", "Bearer " + coToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/events/calendar")
                        .param("view", "WEEK")
                        .param("from", Instant.now().plus(1, ChronoUnit.DAYS).toString())
                        .param("to", Instant.now().plus(5, ChronoUnit.DAYS).toString())
                        .param("as", "OWNER")
                        .header("Authorization", "Bearer " + coToken))
                .andExpect(status().isOk());

        Event coEvent = createEvent(cvhtOwner.getId(), "QE51 CO Event", EventStatus.PUBLISHED, AttendanceMethod.EVIDENCE,
                Set.of(k49Class1Id), Instant.now().plus(1, ChronoUnit.DAYS), true, false);
        UUID ownerAssigned = insertAppeal(coEvent.getId(), sv001Id, null, 1, "EVENT_OWNER", "NO_SHOW_WAIVER", "PENDING", null);
        UUID cvhtAssigned = insertAppeal(coEvent.getId(), sv002Id, null, 1, "CVHT", "ATTENDANCE_MISSING", "PENDING", null);

        // Cannot cross-decide assigned_role even when holding both roles
        mockMvc.perform(post("/api/v1/advisor/appeals/" + ownerAssigned + "/decide")
                        .header("Authorization", "Bearer " + coToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"note\":\"Sai kênh\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/owner/appeals/" + cvhtAssigned + "/decide")
                        .header("Authorization", "Bearer " + coToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"note\":\"Sai kênh\"}"))
                .andExpect(status().isNotFound());
    }

    // =========================================================================
    // RBAC-NEG-09: Offline Sync Role & Scope Negative Matrix
    // =========================================================================
    @Test
    @DisplayName("RBAC-NEG-09: Offline Sync chặn vai trò sai (403) và từ chối sv ngoài lớp / DRAFT / CANCELLED / tắt offline")
    void rbacNeg09_offlineSyncRoleAndScopeNegative() throws Exception {
        Instant openAt = Instant.now().minus(10, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Event pubOfflineOn = createEvent(owner01Id, "QE51 OffSync On", EventStatus.PUBLISHED, AttendanceMethod.DYNAMIC_QR,
                Set.of(k49Class1Id), openAt, true, false);
        Event pubOfflineOff = createEvent(owner01Id, "QE51 OffSync Off", EventStatus.PUBLISHED, AttendanceMethod.DYNAMIC_QR,
                Set.of(k49Class1Id), openAt, false, false);
        Event draftEv = createEvent(owner01Id, "QE51 OffSync Draft", EventStatus.DRAFT, AttendanceMethod.DYNAMIC_QR,
                Set.of(k49Class1Id), openAt, true, false);
        Event cancelledEv = createEvent(owner01Id, "QE51 OffSync Cancel", EventStatus.CANCELLED, AttendanceMethod.DYNAMIC_QR,
                Set.of(k49Class1Id), openAt, true, false);
        saveRegistration(pubOfflineOff.getId(), sv001Id, RegistrationStatus.REGISTERED);
        saveRegistration(draftEv.getId(), sv001Id, RegistrationStatus.REGISTERED);
        saveRegistration(cancelledEv.getId(), sv001Id, RegistrationStatus.REGISTERED);

        // Non-student roles & anonymous rejected at security layer
        String emptyBatch = "{\"items\":[]}";
        mockMvc.perform(post("/api/v1/events/" + pubOfflineOn.getId() + "/attendance/offline-sync")
                        .contentType(MediaType.APPLICATION_JSON).content(emptyBatch))
                .andExpect(status().isUnauthorized());
        for (String token : List.of(pureBcsToken, cvht01Token, owner01Token, admin01Token)) {
            mockMvc.perform(post("/api/v1/events/" + pubOfflineOn.getId() + "/attendance/offline-sync")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(emptyBatch))
                    .andExpect(status().isForbidden());
        }

        // Unknown event -> 404
        String validPayload = offlineQrBatch(UUID.randomUUID(), pubOfflineOn);
        mockMvc.perform(post("/api/v1/events/" + UUID.randomUUID() + "/attendance/offline-sync")
                        .header("Authorization", "Bearer " + sv001Token)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload))
                .andExpect(status().isNotFound());

        // sv003 (unregistered / wrong class) -> item REJECTED 403 NOT_REGISTERED
        mockMvc.perform(post("/api/v1/events/" + pubOfflineOn.getId() + "/attendance/offline-sync")
                        .header("Authorization", "Bearer " + sv003Token)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offlineQrBatch(pubOfflineOn.getId(), pubOfflineOn)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("REJECTED"))
                .andExpect(jsonPath("$.results[0].reasonCode").value("NOT_REGISTERED"))
                .andExpect(jsonPath("$.results[0].httpStatus").value(403));

        // allow_offline_sync = false -> item REJECTED 403 FORBIDDEN / OFFLINE_SYNC_DISABLED
        mockMvc.perform(post("/api/v1/events/" + pubOfflineOff.getId() + "/attendance/offline-sync")
                        .header("Authorization", "Bearer " + sv001Token)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offlineQrBatch(pubOfflineOff.getId(), pubOfflineOff)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].outcome").value("REJECTED"))
                .andExpect(jsonPath("$.results[0].reasonCode").value("FORBIDDEN"))
                .andExpect(jsonPath("$.results[0].detailReason").value("OFFLINE_SYNC_DISABLED"))
                .andExpect(jsonPath("$.results[0].httpStatus").value(403));

        // DRAFT and CANCELLED -> item REJECTED 409 EVENT_NOT_PUBLISHED
        for (Event ev : List.of(draftEv, cancelledEv)) {
            mockMvc.perform(post("/api/v1/events/" + ev.getId() + "/attendance/offline-sync")
                            .header("Authorization", "Bearer " + sv001Token)
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(offlineQrBatch(ev.getId(), ev)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.results[0].outcome").value("REJECTED"))
                    .andExpect(jsonPath("$.results[0].reasonCode").value("EVENT_NOT_PUBLISHED"))
                    .andExpect(jsonPath("$.results[0].httpStatus").value(409));
        }

        // Verify 0 attendances written for rejected offline sync probes
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attendances WHERE event_id IN (?, ?, ?, ?)",
                Integer.class, pubOfflineOn.getId(), pubOfflineOff.getId(), draftEv.getId(), cancelledEv.getId()
        );
        assertThat(count).isZero();
    }

    // =========================================================================
    // RBAC-NEG-10: Security Headers & Zero Leakage on Denied Responses
    // =========================================================================
    @Test
    @DisplayName("RBAC-NEG-10: Phản hồi 401/403/404 của cả 5 vai trò có đủ header bảo mật và không rò dữ liệu nhạy cảm")
    void rbacNeg10_securityHeadersAndZeroSensitiveLeakageOnDeniedResponses() throws Exception {
        UUID randomId = UUID.randomUUID();
        List<MockHttpServletRequestBuilder> deniedCalls = List.of(
                get("/api/v1/me/restrictions"),                                                                // 401 anon
                get("/api/v1/admin/users").header("Authorization", "Bearer " + sv001Token),                    // 403 STUDENT
                get("/api/v1/advisor/appeals").header("Authorization", "Bearer " + pureBcsToken),              // 403 BCS
                get("/api/v1/owner/appeals").header("Authorization", "Bearer " + cvht01Token),                 // 403 CVHT
                get("/api/v1/admin/audit-logs").header("Authorization", "Bearer " + owner01Token),             // 403 OWNER
                get("/api/v1/me/history").header("Authorization", "Bearer " + admin01Token),                   // 403 ADMIN
                get("/api/v1/review/evidences/" + randomId + "/file").header("Authorization", "Bearer " + sv001Token) // 404
        );

        for (MockHttpServletRequestBuilder call : deniedCalls) {
            MvcResult result = mockMvc.perform(call).andReturn();
            MockHttpServletResponse resp = result.getResponse();
            assertThat(resp.getStatus()).isIn(401, 403, 404);
            assertThat(resp.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
            assertThat(resp.getHeader("X-Frame-Options")).isEqualTo("DENY");
            assertThat(resp.getHeader("Cache-Control")).contains("no-store");
            assertThat(resp.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
            assertThat(resp.getHeader("Content-Security-Policy")).isEqualTo("default-src 'none'; frame-ancestors 'none'");
            String body = resp.getContentAsString();
            assertThat(body).doesNotContain(
                    "Exception", "vn.edu.qnu", "SQL", "storageKey", "passwordHash", "googleSub", "gpsLat", "gpsLng"
            );
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================
    private UUID userId(String loginId) {
        return appUserRepository.findByLoginId(loginId).orElseThrow().getId();
    }

    private String loginToken(String loginId) {
        return authService.login(new LoginRequest(loginId, DEMO_PASSWORD)).accessToken();
    }

    private AppUser createTempUser(String prefix, Set<String> roles, UUID classId, UUID unitId) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String loginId = prefix + "_" + suffix;
        String studentCode = roles.contains(STUDENT)
                ? "4997" + String.format("%06d", Math.abs(loginId.hashCode()) % 1_000_000)
                : null;
        AppUser user = new AppUser(
                UUID.randomUUID(),
                loginId,
                passwordEncoder.encode(DEMO_PASSWORD),
                "QE-51 " + prefix,
                studentCode,
                classId,
                roles
        );
        user.setEmail(loginId + "@example.test");
        AppUser saved = appUserRepository.saveAndFlush(user);
        if (unitId != null) {
            jdbcTemplate.update("UPDATE app_user SET unit_id = ? WHERE id = ?", unitId, saved.getId());
        }
        createdUserIds.add(saved.getId());
        return saved;
    }

    private Event createEvent(
            UUID ownerId,
            String title,
            EventStatus status,
            AttendanceMethod method,
            Set<UUID> audienceClassIds,
            Instant startAt,
            boolean allowOfflineSync,
            boolean withGps
    ) {
        Instant now = Instant.now();
        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title,
                "Mô tả kiểm thử QE-51",
                "Hội trường QNU",
                startAt,
                startAt.plus(2, ChronoUnit.HOURS),
                startAt.plus(1, ChronoUnit.HOURS),
                startAt.minus(10, ChronoUnit.MINUTES),
                startAt.plus(90, ChronoUnit.MINUTES),
                method,
                10,
                3,
                50,
                "Hội thảo khoa học",
                5,
                audienceClassIds
        );
        event.setStatus(status);
        event.setAllowOfflineSync(allowOfflineSync);
        if (withGps) {
            event.setGpsLat(QNU_LAT);
            event.setGpsLng(QNU_LNG);
            event.setAllowedRadiusMeters(50);
        }
        if (status == EventStatus.PUBLISHED || status == EventStatus.CANCELLED) {
            event.setPreviewedVersion(0);
            event.setPublishedAt(now.minus(1, ChronoUnit.DAYS));
            event.setPublishedBy(ownerId);
        }
        if (status == EventStatus.CANCELLED) {
            event.setCancelReason("Hủy để kiểm thử phủ định RBAC QE-51");
            event.setCancelledAt(now.minus(2, ChronoUnit.HOURS));
            event.setCancelledBy(ownerId);
        }
        Event saved = eventRepository.saveAndFlush(event);
        createdEventIds.add(saved.getId());
        return saved;
    }

    private Registration saveRegistration(UUID eventId, UUID studentId, RegistrationStatus status) {
        Instant now = Instant.now().minus(30, ChronoUnit.MINUTES);
        Registration r = registrationRepository.saveAndFlush(new Registration(
                UUID.randomUUID(), eventId, studentId, status, now, now
        ));
        if (status == RegistrationStatus.REGISTERED) {
            jdbcTemplate.update("UPDATE events SET registered_count = registered_count + 1 WHERE id = ?", eventId);
        }
        return r;
    }

    private Attendance saveAttendance(UUID eventId, UUID studentId, String method, String status) {
        return attendanceRepository.saveAndFlush(new Attendance(
                UUID.randomUUID(), eventId, studentId, method, status, Instant.now()
        ));
    }

    private AttendanceEvidence saveEvidenceWithFile(
            UUID eventId,
            UUID attendanceId,
            UUID studentId,
            UUID submittedBy,
            boolean isProxy,
            Instant reviewedAt
    ) {
        UUID evId = UUID.randomUUID();
        String storageKey = "qe51_" + evId + ".jpg";
        evidenceStoragePort.put(storageKey, MIN_JPEG);
        createdStorageKeys.add(storageKey);

        AttendanceEvidence ev = new AttendanceEvidence(
                evId, attendanceId, eventId, studentId, submittedBy, isProxy,
                storageKey, "image/jpeg", MIN_JPEG.length, Instant.now()
        );
        if (reviewedAt != null) {
            ev.setReviewedBy(cvht01Id);
            ev.setReviewedAt(reviewedAt);
            ev.setRejectionReason("Minh chứng mờ (fixture QE-51)");
        }
        return evidenceRepository.saveAndFlush(ev);
    }

    private UUID insertAppeal(
            UUID eventId,
            UUID studentId,
            UUID attendanceId,
            int round,
            String assignedRole,
            String category,
            String status,
            Instant decidedAt
    ) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbcTemplate.update("""
                        INSERT INTO appeals (
                            id, event_id, student_id, attendance_id, round, assigned_role,
                            category, status, reason, t0_anchor_at, deadline_at,
                            decided_by, decided_role, decision_note, decided_at, created_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                id, eventId, studentId, attendanceId, (short) round, assignedRole,
                category, status, "Lý do khiếu nại QE-51",
                Timestamp.from(now.minus(1, ChronoUnit.DAYS)),
                Timestamp.from(now.plus(4, ChronoUnit.DAYS)),
                decidedAt != null ? cvht01Id : null,
                decidedAt != null ? "CVHT" : null,
                decidedAt != null ? "Từ chối fixture" : null,
                decidedAt != null ? Timestamp.from(decidedAt) : null,
                Timestamp.from(now)
        );
        return id;
    }

    private UUID insertRestriction(UUID studentId, UUID sourceEventId, Instant bannedUntil, Instant liftedAt) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO student_restrictions (id, student_id, source_event_id, banned_until, lifted_at, created_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """,
                id, studentId, sourceEventId, Timestamp.from(bannedUntil),
                liftedAt != null ? Timestamp.from(liftedAt) : null,
                Timestamp.from(Instant.now())
        );
        return id;
    }

    private UUID insertNotification(UUID userId, String title) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO notifications (id, user_id, type, title, body, payload, created_at)
                        VALUES (?, ?, 'EVENT_CANCELLED', ?, 'Nội dung QE-51', '{}'::jsonb, ?)
                        """,
                id, userId, title, Timestamp.from(Instant.now())
        );
        createdNotificationIds.add(id);
        return id;
    }

    private UUID insertBcsAssignment(UUID userId, UUID classId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO bcs_class_assignment (id, user_id, class_id, assigned_by, assigned_at)
                        VALUES (?, ?, ?, ?, ?)
                        """,
                id, userId, classId, admin01Id, Timestamp.from(Instant.now())
        );
        createdBcsAssignmentIds.add(id);
        return id;
    }

    private UUID insertAdvisorAssignment(UUID userId, UUID classId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO advisor_class_assignment (id, user_id, class_id, assigned_by, assigned_at)
                        VALUES (?, ?, ?, ?, ?)
                        """,
                id, userId, classId, admin01Id, Timestamp.from(Instant.now())
        );
        createdAdvisorAssignmentIds.add(id);
        return id;
    }

    private String eventUpsertJson(String title, Integer version, boolean includeGps) throws Exception {
        return objectMapper.writeValueAsString(Map.ofEntries(
                Map.entry("title", title),
                Map.entry("description", "Mô tả"),
                Map.entry("location", "Hội trường A"),
                Map.entry("startAt", Instant.now().plus(3, ChronoUnit.DAYS).toString()),
                Map.entry("endAt", Instant.now().plus(3, ChronoUnit.DAYS).plus(2, ChronoUnit.HOURS).toString()),
                Map.entry("registrationDeadline", Instant.now().plus(2, ChronoUnit.DAYS).toString()),
                Map.entry("attendanceOpenAt", Instant.now().plus(3, ChronoUnit.DAYS).minus(10, ChronoUnit.MINUTES).toString()),
                Map.entry("attendanceCloseAt", Instant.now().plus(3, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS).toString()),
                Map.entry("attendanceMethod", includeGps ? "GPS" : "DYNAMIC_QR"),
                Map.entry("quotaTotal", 50),
                Map.entry("audienceClassIds", List.of(k49Class1Id.toString())),
                Map.entry("activityType", "Hội thảo khoa học"),
                Map.entry("activityPoints", 5),
                Map.entry("version", version)
        ));
    }

    private String offlineQrBatch(UUID eventId, Event event) throws Exception {
        String token = qrTokenService.issue(eventId, Instant.now(), event.getQrRotationSeconds());
        String canonical = "OFFLINE_QR|" + eventId + "|" + token.trim();
        String sha = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8))
        );
        return objectMapper.writeValueAsString(Map.of(
                "items", List.of(Map.of(
                        "clientAttemptId", "qe51-off-" + UUID.randomUUID().toString().substring(0, 8),
                        "payloadSha256", sha,
                        "method", "OFFLINE_QR",
                        "capturedAt", Instant.now().toString(),
                        "token", token
                ))
        ));
    }
}
