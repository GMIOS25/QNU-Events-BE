package vn.edu.qnu.events.admin;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.qnu.events.audit.AuditLog;
import vn.edu.qnu.events.audit.AuditLogRepository;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.AuthSessionRepository;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.support.TestUsers;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AdminUserIT {

    private static final String BASE_PATH = "/api/v1/admin/users";
    private static final List<String> MANAGED_ACTIONS = List.of("GRANT_ROLE", "REVOKE_ROLE", "LOCK", "UNLOCK");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private AuthSessionRepository authSessionRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Value("${app.seed.demo-password}")
    private String demoPassword;

    private final List<UUID> userIds = new ArrayList<>();
    private final List<UUID> unitIds = new ArrayList<>();
    private final List<UUID> classIds = new ArrayList<>();

    private UUID adminId;
    private UUID classId;
    private UUID unitAId;
    private UUID targetUserId;
    private String targetLogin;
    private String reason;
    private String adminToken;
    private String studentToken;
    private String ownerToken;
    private String targetToken;

    @BeforeEach
    void setUp() {
        classId = TestUsers.createOrgClass(jdbcClient, "QE35C" + System.nanoTime(), "Lớp test QE-35");
        classIds.add(classId);
        unitAId = newDepartment("Khoa QE-35 A");
        // Lý do duy nhất mỗi lần chạy: audit_logs chỉ ghi thêm, assertion phải lọc được đúng dòng của lần này
        reason = "QE-35 kiểm thử " + System.nanoTime();
        targetLogin = "qe35t" + System.nanoTime();
        targetUserId = newTestUser(targetLogin, "STUDENT");

        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
        adminToken = login("admin01");
        studentToken = login("sv001");
        ownerToken = login("owner01");
        targetToken = login(targetLogin);
    }

    @AfterEach
    void tearDown() {
        jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:userIds)").param("userIds", userIds).update();
        jdbcClient.sql("DELETE FROM user_role WHERE user_id IN (:userIds)").param("userIds", userIds).update();
        for (UUID userId : userIds) {
            // audit_logs chỉ ghi thêm và tham chiếu người thao tác: tài khoản đã ghi audit (ví dụ lần đăng nhập bị
            // từ chối của tài khoản đã khóa) phải giữ lại, chỉ gỡ lớp và đơn vị để dọn được dữ liệu khác của test
            jdbcClient.sql("""
                            UPDATE app_user SET class_id = NULL, unit_id = NULL, status = 'ACTIVE'
                            WHERE id = :userId AND EXISTS (SELECT 1 FROM audit_logs WHERE actor_id = :userId)
                            """)
                    .param("userId", userId)
                    .update();
            jdbcClient.sql("""
                            DELETE FROM app_user WHERE id = :userId
                              AND NOT EXISTS (SELECT 1 FROM audit_logs WHERE actor_id = :userId)
                            """)
                    .param("userId", userId)
                    .update();
        }
        for (UUID id : unitIds) {
            jdbcClient.sql("DELETE FROM org_department WHERE id = :id").param("id", id).update();
        }
        for (UUID id : classIds) {
            jdbcClient.sql("DELETE FROM org_class WHERE id = :id").param("id", id).update();
        }
    }

    @Test
    @DisplayName("QE-35: chưa đăng nhập thì không xem được danh sách, chi tiết và không đổi được tài khoản (401)")
    void anonymousCannotListDetailOrChangeAccounts() throws Exception {
        list(targetLogin, "", null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        detail(targetUserId, null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        for (String action : List.of("grant-role", "revoke-role")) {
            postAction(targetUserId, action, roleBody("STUDENT", null, reason), null)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        for (String action : List.of("lock", "unlock")) {
            postAction(targetUserId, action, reasonBody(reason), null)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }

        assertThat(rolesOf(targetUserId)).containsExactly("STUDENT");
        assertThat(statusOf(targetUserId)).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("QE-35: STUDENT và EVENT_OWNER không xem được danh sách và không đổi được tài khoản (403)")
    void nonAdminRolesCannotManageAccounts() throws Exception {
        for (String token : List.of(studentToken, ownerToken)) {
            list(targetLogin, "", token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            detail(targetUserId, token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            postAction(targetUserId, "grant-role", roleBody("EVENT_OWNER", unitAId, reason), token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            postAction(targetUserId, "revoke-role", roleBody("STUDENT", null, reason), token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            postAction(targetUserId, "lock", reasonBody(reason), token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            postAction(targetUserId, "unlock", reasonBody(reason), token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        assertThat(rolesOf(targetUserId)).containsExactly("STUDENT");
        assertThat(statusOf(targetUserId)).isEqualTo("ACTIVE");
        assertThat(managedAudits(targetUserId)).isEmpty();
    }

    @Test
    @DisplayName("QE-35: tài khoản không tồn tại trả 404 ở chi tiết và cả bốn thao tác")
    void unknownUserReturns404() throws Exception {
        UUID unknown = UUID.randomUUID();

        detail(unknown, adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        postAction(unknown, "grant-role", roleBody("EVENT_OWNER", unitAId, reason), adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        postAction(unknown, "revoke-role", roleBody("STUDENT", null, reason), adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        postAction(unknown, "lock", reasonBody(reason), adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        postAction(unknown, "unlock", reasonBody(reason), adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("QE-35: danh sách trả đủ trạng thái, vai trò, phạm vi và không có bí mật")
    void listReturnsAccountFieldsWithoutSecrets() throws Exception {
        String studentCode = "QE35S" + System.nanoTime();
        describe(targetUserId, studentCode, "Trần Thị QE35 Danh Sách", targetLogin + "@st.qnu.edu.vn");

        String body = list(targetLogin, "", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.content[0].id").value(targetUserId.toString()))
                .andExpect(jsonPath("$.content[0].loginId").value(targetLogin))
                .andExpect(jsonPath("$.content[0].studentCode").value(studentCode))
                .andExpect(jsonPath("$.content[0].fullName").value("Trần Thị QE35 Danh Sách"))
                .andExpect(jsonPath("$.content[0].email").value(targetLogin + "@st.qnu.edu.vn"))
                .andExpect(jsonPath("$.content[0].classId").value(classId.toString()))
                .andExpect(jsonPath("$.content[0].className").value("Lớp test QE-35"))
                .andExpect(jsonPath("$.content[0].roles", contains("STUDENT")))
                .andExpect(jsonPath("$.content[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.content[0].unitId").value(nullValue()))
                .andExpect(jsonPath("$.content[0].unitName").value(nullValue()))
                .andExpect(jsonPath("$.content[0].lastChange").value(nullValue()))
                .andExpect(jsonPath("$.content[0].updatedAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("passwordHash", "password_hash", "googleSub", "$2a$");
    }

    @Test
    @DisplayName("QE-35: tìm được tài khoản theo mã sinh viên, tên đăng nhập, tên và email")
    void listSearchesByStudentCodeLoginIdFullNameAndEmail() throws Exception {
        String stamp = String.valueOf(System.nanoTime());
        String loginId = "qe35s" + stamp;
        UUID userId = newTestUser(loginId, "STUDENT");
        describe(userId, "QE35K" + stamp, "Nguyễn Văn QE35 Tìm Kiếm", loginId + "@QNU.edu.vn");

        for (String keyword : List.of("qe35k" + stamp, loginId, "văn qe35 tìm", stamp + "@qnu.edu")) {
            list(keyword, "", adminToken)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(1)))
                    .andExpect(jsonPath("$.content[0].id").value(userId.toString()));
        }

        list("không có ai tên thế này", "", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    @DisplayName("QE-35: ký tự đại diện trong từ khóa tìm kiếm được coi là ký tự thường")
    void searchKeywordTreatsWildcardsAsLiteralCharacters() throws Exception {
        String stamp = String.valueOf(System.nanoTime());
        newTestUser("qe35w" + stamp + "a", "STUDENT");
        newTestUser("qe35w" + stamp + "_b", "STUDENT");

        list("qe35w" + stamp + "_", "", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].loginId").value("qe35w" + stamp + "_b"));
        list("qe35w" + stamp + "%", "", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    @DisplayName("QE-35: danh sách lọc được theo vai trò và theo trạng thái")
    void listFiltersByRoleAndStatus() throws Exception {
        String prefix = "qe35f" + System.nanoTime();
        newTestUser(prefix + "a", "STUDENT");
        UUID ownerId = newTestUser(prefix + "b", "STUDENT", "EVENT_OWNER");
        UUID lockedId = newTestUser(prefix + "c", "STUDENT");
        jdbcClient.sql("UPDATE app_user SET status = 'LOCKED' WHERE id = :id").param("id", lockedId).update();

        list(prefix, "role=EVENT_OWNER", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value(ownerId.toString()));
        list(prefix, "role=SYSTEM_ADMIN", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        list(prefix, "status=LOCKED", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(lockedId.toString()))
                .andExpect(jsonPath("$.content[0].status").value("LOCKED"));
        list(prefix, "status=ACTIVE&role=STUDENT", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    @DisplayName("QE-35: danh sách mặc định 20 dòng mỗi trang theo tên đăng nhập, size tối đa 100")
    void listPaginatesAtTwentyRowsAndCapsSizeAtHundred() throws Exception {
        String prefix = "qe35p" + System.nanoTime();
        for (int i = 0; i < 23; i++) {
            newTestUser(prefix + String.format("%02d", i), "STUDENT");
        }

        list(prefix, "", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(20)))
                .andExpect(jsonPath("$.content[0].loginId").value(prefix + "00"))
                .andExpect(jsonPath("$.totalElements").value(23))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.number").value(0));
        list(prefix, "page=1", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(3)))
                .andExpect(jsonPath("$.number").value(1));
        list(prefix, "size=500", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.content", hasSize(23)));
    }

    @Test
    @DisplayName("QE-35: bộ lọc vai trò hoặc trạng thái không hợp lệ trả 400")
    void invalidFiltersReturn400() throws Exception {
        for (String query : List.of("role=SUPERUSER", "role=student", "status=DISABLED", "status=active")) {
            list(targetLogin, query, adminToken)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    @DisplayName("QE-35: chi tiết tài khoản cho biết người và thời điểm thay đổi gần nhất")
    void detailReportsLatestChangeWithActorAndTime() throws Exception {
        detail(targetUserId, adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(targetUserId.toString()))
                .andExpect(jsonPath("$.roles", contains("STUDENT")))
                .andExpect(jsonPath("$.lastChange").value(nullValue()));

        // Thao tác bị từ chối không được coi là một thay đổi
        postAction(targetUserId, "revoke-role", roleBody("STUDENT", null, reason), adminToken)
                .andExpect(status().isBadRequest());
        detail(targetUserId, adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastChange").value(nullValue()));

        Instant before = Instant.now();
        postAction(targetUserId, "grant-role", roleBody("CLASS_REPRESENTATIVE", null, reason), adminToken)
                .andExpect(status().isOk());
        Instant after = Instant.now();

        String body = detail(targetUserId, adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles", contains("CLASS_REPRESENTATIVE", "STUDENT")))
                .andExpect(jsonPath("$.lastChange.action").value("GRANT_ROLE"))
                .andExpect(jsonPath("$.lastChange.actorLoginId").value("admin01"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(Instant.parse(JsonPath.read(body, "$.lastChange.at"))).isBetween(before, after);

        postAction(targetUserId, "lock", reasonBody(reason), adminToken).andExpect(status().isOk());
        detail(targetUserId, adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"))
                .andExpect(jsonPath("$.lastChange.action").value("LOCK"));
    }

    @Test
    @DisplayName("QE-35: cấp vai trò lưu vai trò và phạm vi, thu hồi phiên cũ và bắt đăng nhập lại để nhận quyền mới")
    void grantRoleStoresRoleAndScopeAndRevokesOpenSessions() throws Exception {
        login(targetLogin);
        int versionBefore = authVersionOf(targetUserId);
        assertThat(authSessionRepository.findByUserIdAndRevokedAtIsNull(targetUserId)).hasSize(2);

        postAction(targetUserId, "grant-role", roleBody("EVENT_OWNER", unitAId, reason), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.revokedSessions").value(2))
                .andExpect(jsonPath("$.user.id").value(targetUserId.toString()))
                .andExpect(jsonPath("$.user.roles", contains("EVENT_OWNER", "STUDENT")))
                .andExpect(jsonPath("$.user.unitId").value(unitAId.toString()))
                .andExpect(jsonPath("$.user.unitName").value("Khoa QE-35 A"));

        assertThat(rolesOf(targetUserId)).containsExactly("EVENT_OWNER", "STUDENT");
        assertThat(unitOf(targetUserId)).isEqualTo(unitAId);
        assertThat(authVersionOf(targetUserId)).isEqualTo(versionBefore + 1);
        assertThat(authSessionRepository.findByUserIdAndRevokedAtIsNull(targetUserId)).isEmpty();

        me(targetToken)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        me(login(targetLogin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles", hasItem("EVENT_OWNER")));
    }

    @Test
    @DisplayName("QE-35: cấp và gỡ vai trò được ghi audit với lý do, trước/sau, số phiên bị thu hồi và không có bí mật")
    void roleChangesAreAuditedWithBeforeAndAfter() throws Exception {
        postAction(targetUserId, "grant-role", roleBody("EVENT_OWNER", unitAId, reason), adminToken)
                .andExpect(status().isOk());
        login(targetLogin);
        postAction(targetUserId, "revoke-role", roleBody("EVENT_OWNER", null, reason), adminToken)
                .andExpect(status().isOk());

        List<AuditLog> audits = managedAudits(targetUserId);
        assertThat(audits).extracting(AuditLog::getAction).containsExactly("GRANT_ROLE", "REVOKE_ROLE");
        assertThat(audits).allSatisfy(log -> {
            assertThat(log.getActorId()).isEqualTo(adminId);
            assertThat(log.getActorRole()).isEqualTo("SYSTEM_ADMIN");
            assertThat(log.getOutcome()).isEqualTo("SUCCESS");
            assertThat(log.getDetails()).containsEntry("reason", reason);
            assertThat(log.getDetails().keySet())
                    .noneMatch(key -> key.toLowerCase(Locale.ROOT).contains("password") || key.contains("Hash"));
        });

        AuditLog grant = audits.get(0);
        assertThat(grant.getReasonCode()).isNull();
        assertThat(grant.getDetails())
                .containsEntry("role", "EVENT_OWNER")
                .containsEntry("unitId", unitAId.toString())
                .containsEntry("revokedSessions", 1);
        assertThat(nested(grant.getDetails(), "before"))
                .containsEntry("roles", List.of("STUDENT"))
                .containsEntry("status", "ACTIVE");
        assertThat(nested(grant.getDetails(), "after"))
                .containsEntry("roles", List.of("EVENT_OWNER", "STUDENT"));

        AuditLog revoke = audits.get(1);
        assertThat(revoke.getDetails())
                .containsEntry("role", "EVENT_OWNER")
                .containsEntry("revokedSessions", 1);
        assertThat(nested(revoke.getDetails(), "after"))
                .containsEntry("roles", List.of("STUDENT"));
    }

    @Test
    @DisplayName("QE-35: cấp EVENT_OWNER phải kèm đơn vị đang tồn tại; thiếu hoặc sai thì từ chối và không đổi gì")
    void grantingEventOwnerRequiresAnExistingUnit() throws Exception {
        int versionBefore = authVersionOf(targetUserId);

        postAction(targetUserId, "grant-role", roleBody("EVENT_OWNER", null, reason), adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.unitId").isNotEmpty());
        postAction(targetUserId, "grant-role", roleBody("EVENT_OWNER", UUID.randomUUID(), reason), adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.unitId").isNotEmpty());

        assertThat(rolesOf(targetUserId)).containsExactly("STUDENT");
        assertThat(unitOf(targetUserId)).isNull();
        assertThat(authVersionOf(targetUserId)).isEqualTo(versionBefore);
        me(targetToken).andExpect(status().isOk());
        assertThat(managedAudits(targetUserId)).isEmpty();
    }

    @Test
    @DisplayName("QE-35: các vai trò khác EVENT_OWNER không cần đơn vị")
    void otherRolesDoNotRequireUnit() throws Exception {
        for (String role : List.of("CLASS_REPRESENTATIVE", "CVHT", "SYSTEM_ADMIN", "STUDENT")) {
            postAction(targetUserId, "grant-role", roleBody(role, null, reason), adminToken)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.user.roles", hasItem(role)))
                    .andExpect(jsonPath("$.user.unitId").value(nullValue()));
        }

        assertThat(rolesOf(targetUserId)).containsExactly("CLASS_REPRESENTATIVE", "CVHT", "STUDENT", "SYSTEM_ADMIN");
    }

    @Test
    @DisplayName("QE-35: cấp lại vai trò đang có với cùng phạm vi thì không đổi gì và không thu hồi phiên")
    void grantingAHeldRoleChangesNothing() throws Exception {
        int versionBefore = authVersionOf(targetUserId);

        postAction(targetUserId, "grant-role", roleBody("STUDENT", null, reason), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(false))
                .andExpect(jsonPath("$.revokedSessions").value(0))
                .andExpect(jsonPath("$.user.roles", contains("STUDENT")));

        assertThat(authVersionOf(targetUserId)).isEqualTo(versionBefore);
        assertThat(authSessionRepository.findByUserIdAndRevokedAtIsNull(targetUserId)).hasSize(1);
        me(targetToken).andExpect(status().isOk());
        assertThat(managedAudits(targetUserId)).isEmpty();
    }

    @Test
    @DisplayName("QE-35: cấp lại EVENT_OWNER với đơn vị khác thì đổi phạm vi và thu hồi phiên")
    void grantingAHeldRoleWithAnotherUnitUpdatesScope() throws Exception {
        UUID unitBId = newDepartment("Khoa QE-35 B");
        postAction(targetUserId, "grant-role", roleBody("EVENT_OWNER", unitAId, reason), adminToken)
                .andExpect(status().isOk());
        String tokenA = login(targetLogin);

        postAction(targetUserId, "grant-role", roleBody("EVENT_OWNER", unitBId, reason), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.revokedSessions").value(1))
                .andExpect(jsonPath("$.user.unitId").value(unitBId.toString()));

        assertThat(unitOf(targetUserId)).isEqualTo(unitBId);
        me(tokenA)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    @Test
    @DisplayName("QE-35: gỡ vai trò xóa vai trò, thu hồi phiên và không cấp lại sau khi đăng nhập lại")
    void revokeRoleRemovesRoleAndIsNotRestoredAfterRelogin() throws Exception {
        addRole(targetUserId, "EVENT_OWNER");
        int versionBefore = authVersionOf(targetUserId);

        postAction(targetUserId, "revoke-role", roleBody("EVENT_OWNER", null, reason), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.revokedSessions").value(1))
                .andExpect(jsonPath("$.user.roles", contains("STUDENT")));

        assertThat(rolesOf(targetUserId)).containsExactly("STUDENT");
        assertThat(authVersionOf(targetUserId)).isEqualTo(versionBefore + 1);
        me(targetToken)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        me(login(targetLogin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles", hasItem("STUDENT")))
                .andExpect(jsonPath("$.roles", not(hasItem("EVENT_OWNER"))));
    }

    @Test
    @DisplayName("QE-35: gỡ vai trò mà tài khoản không có thì không đổi gì và không thu hồi phiên")
    void revokingARoleTheAccountDoesNotHaveChangesNothing() throws Exception {
        postAction(targetUserId, "revoke-role", roleBody("CVHT", null, reason), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(false))
                .andExpect(jsonPath("$.revokedSessions").value(0))
                .andExpect(jsonPath("$.user.roles", contains("STUDENT")));

        me(targetToken).andExpect(status().isOk());
        assertThat(managedAudits(targetUserId)).isEmpty();
    }

    @Test
    @DisplayName("QE-35: không gỡ được vai trò cuối cùng của tài khoản")
    void lastRoleCannotBeRevoked() throws Exception {
        postAction(targetUserId, "revoke-role", roleBody("STUDENT", null, reason), adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.role").isNotEmpty());

        assertThat(rolesOf(targetUserId)).containsExactly("STUDENT");
        me(targetToken).andExpect(status().isOk());
        assertThat(managedAudits(targetUserId)).singleElement().satisfies(log -> {
            assertThat(log.getAction()).isEqualTo("REVOKE_ROLE");
            assertThat(log.getOutcome()).isEqualTo("DENIED");
            assertThat(log.getReasonCode()).isEqualTo("LAST_ROLE");
            assertThat(log.getActorId()).isEqualTo(adminId);
        });
    }

    @Test
    @DisplayName("QE-35: khóa tài khoản thu hồi phiên, chặn đăng nhập và được ghi audit")
    void lockRevokesSessionsAndBlocksLogin() throws Exception {
        int versionBefore = authVersionOf(targetUserId);

        postAction(targetUserId, "lock", reasonBody(reason), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.revokedSessions").value(1))
                .andExpect(jsonPath("$.user.status").value("LOCKED"));

        assertThat(statusOf(targetUserId)).isEqualTo("LOCKED");
        assertThat(authVersionOf(targetUserId)).isEqualTo(versionBefore + 1);
        assertThat(authSessionRepository.findByUserIdAndRevokedAtIsNull(targetUserId)).isEmpty();
        me(targetToken)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        loginRequest(targetLogin)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(managedAudits(targetUserId)).singleElement().satisfies(log -> {
            assertThat(log.getAction()).isEqualTo("LOCK");
            assertThat(log.getOutcome()).isEqualTo("SUCCESS");
            assertThat(log.getDetails()).containsEntry("reason", reason).containsEntry("revokedSessions", 1);
            assertThat(nested(log.getDetails(), "before")).containsEntry("status", "ACTIVE");
            assertThat(nested(log.getDetails(), "after")).containsEntry("status", "LOCKED");
        });
    }

    @Test
    @DisplayName("QE-35: mở khóa cho đăng nhập lại nhưng không khôi phục các phiên đã thu hồi")
    void unlockRestoresLoginButNotOldSessions() throws Exception {
        postAction(targetUserId, "lock", reasonBody(reason), adminToken).andExpect(status().isOk());
        int versionWhenLocked = authVersionOf(targetUserId);

        postAction(targetUserId, "unlock", reasonBody(reason), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.revokedSessions").value(0))
                .andExpect(jsonPath("$.user.status").value("ACTIVE"));

        assertThat(statusOf(targetUserId)).isEqualTo("ACTIVE");
        assertThat(authVersionOf(targetUserId)).isEqualTo(versionWhenLocked);
        me(targetToken)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        me(login(targetLogin)).andExpect(status().isOk());
        assertThat(managedAudits(targetUserId)).extracting(AuditLog::getAction).containsExactly("LOCK", "UNLOCK");
    }

    @Test
    @DisplayName("QE-35: khóa tài khoản đã khóa thì không đổi gì")
    void lockingALockedAccountChangesNothing() throws Exception {
        postAction(targetUserId, "lock", reasonBody(reason), adminToken).andExpect(status().isOk());

        postAction(targetUserId, "lock", reasonBody(reason), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(false))
                .andExpect(jsonPath("$.revokedSessions").value(0));

        assertThat(managedAudits(targetUserId)).extracting(AuditLog::getAction).containsExactly("LOCK");
    }

    @Test
    @DisplayName("QE-35: SYSTEM_ADMIN không khóa được chính mình")
    void adminCannotLockOwnAccount() throws Exception {
        postAction(adminId, "lock", reasonBody(reason), adminToken)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.details.reason").value("SELF_LOCK"));

        assertThat(statusOf(adminId)).isEqualTo("ACTIVE");
        me(adminToken).andExpect(status().isOk());
        assertThat(managedAudits(adminId)).singleElement().satisfies(log -> {
            assertThat(log.getAction()).isEqualTo("LOCK");
            assertThat(log.getOutcome()).isEqualTo("DENIED");
            assertThat(log.getReasonCode()).isEqualTo("SELF_LOCK");
        });
    }

    @Test
    @DisplayName("QE-35: SYSTEM_ADMIN không gỡ được vai trò SYSTEM_ADMIN của chính mình")
    void adminCannotRevokeOwnAdminRole() throws Exception {
        postAction(adminId, "revoke-role", roleBody("SYSTEM_ADMIN", null, reason), adminToken)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.details.reason").value("SELF_ADMIN_REVOKE"));

        assertThat(rolesOf(adminId)).contains("SYSTEM_ADMIN");
        me(adminToken).andExpect(status().isOk());
        assertThat(managedAudits(adminId)).singleElement().satisfies(log -> {
            assertThat(log.getAction()).isEqualTo("REVOKE_ROLE");
            assertThat(log.getOutcome()).isEqualTo("DENIED");
            assertThat(log.getReasonCode()).isEqualTo("SELF_ADMIN_REVOKE");
        });
    }

    @Test
    @DisplayName("QE-35: thiếu vai trò hoặc lý do, lý do quá dài thì trả 400 kèm lỗi theo từng trường")
    void invalidBodiesReturn400WithFieldDetails() throws Exception {
        postAction(targetUserId, "grant-role", "{}", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.role").isNotEmpty())
                .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());
        postAction(targetUserId, "revoke-role", "{}", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.role").isNotEmpty())
                .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());
        for (String action : List.of("lock", "unlock")) {
            postAction(targetUserId, action, "{}", adminToken)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());
        }
        postAction(targetUserId, "grant-role", roleBody("STUDENT", null, "   "), adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());
        postAction(targetUserId, "lock", reasonBody("x".repeat(501)), adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.fields.reason").isNotEmpty());

        assertThat(rolesOf(targetUserId)).containsExactly("STUDENT");
        assertThat(statusOf(targetUserId)).isEqualTo("ACTIVE");
        assertThat(managedAudits(targetUserId)).isEmpty();
    }

    @Test
    @DisplayName("QE-35: vai trò ngoài năm vai trò của hệ thống trả 400")
    void unknownRoleReturns400() throws Exception {
        postAction(targetUserId, "grant-role", roleBody("SUPERUSER", null, reason), adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        postAction(targetUserId, "revoke-role", roleBody("event_owner", null, reason), adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(managedAudits(targetUserId)).isEmpty();
    }

    @Test
    @DisplayName("QE-35: id tài khoản sai định dạng trả 400")
    void malformedUserIdReturns400() throws Exception {
        detailText("not-a-uuid", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        postActionText("not-a-uuid", "lock", reasonBody(reason), adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("QE-35: phương thức HTTP không hỗ trợ trên đường dẫn tài khoản trả 403, không trả 500")
    void unsupportedMethodsReturnForbidden() throws Exception {
        String path = BASE_PATH + "/" + targetUserId;
        for (MockHttpServletRequestBuilder request : List.<MockHttpServletRequestBuilder>of(
                put(path), patch(path), delete(path), post(BASE_PATH), delete(BASE_PATH))) {
            mockMvc.perform(request.header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        assertThat(rolesOf(targetUserId)).containsExactly("STUDENT");
        assertThat(statusOf(targetUserId)).isEqualTo("ACTIVE");
    }

    private UUID newDepartment(String name) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO org_department (id, code, name) VALUES (:id, :code, :name)")
                .param("id", id)
                .param("code", "QE35D" + System.nanoTime())
                .param("name", name)
                .update();
        unitIds.add(id);
        return id;
    }

    private UUID newTestUser(String loginId, String... roles) {
        UUID id = TestUsers.createUser(jdbcClient, loginId, roles.length > 0 ? roles[0] : null, classId);
        jdbcClient.sql("""
                        UPDATE app_user SET password_hash = (SELECT password_hash FROM app_user WHERE login_id = 'admin01')
                        WHERE id = :id
                        """)
                .param("id", id)
                .update();
        for (int i = 1; i < roles.length; i++) {
            addRole(id, roles[i]);
        }
        userIds.add(id);
        return id;
    }

    private void addRole(UUID userId, String role) {
        jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:userId, :role)")
                .param("userId", userId)
                .param("role", role)
                .update();
    }

    private void describe(UUID userId, String studentCode, String fullName, String email) {
        jdbcClient.sql("""
                        UPDATE app_user SET student_code = :studentCode, full_name = :fullName, email = :email
                        WHERE id = :id
                        """)
                .param("id", userId)
                .param("studentCode", studentCode)
                .param("fullName", fullName)
                .param("email", email)
                .update();
    }

    private String login(String loginId) {
        return authService.login(new LoginRequest(loginId, demoPassword)).accessToken();
    }

    private ResultActions loginRequest(String loginId) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"" + demoPassword + "\"}"));
    }

    private ResultActions me(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token));
    }

    private ResultActions list(String keyword, String extraQuery, String token) throws Exception {
        var request = get(BASE_PATH).param("q", keyword);
        for (String parameter : extraQuery.split("&")) {
            if (!parameter.isBlank()) {
                String[] pair = parameter.split("=", 2);
                request.param(pair[0], pair[1]);
            }
        }
        return send(request, token);
    }

    private ResultActions detail(UUID userId, String token) throws Exception {
        return detailText(userId.toString(), token);
    }

    private ResultActions detailText(String userId, String token) throws Exception {
        return send(get(BASE_PATH + "/" + userId), token);
    }

    private ResultActions postAction(UUID userId, String action, String body, String token) throws Exception {
        return postActionText(userId.toString(), action, body, token);
    }

    private ResultActions postActionText(String userId, String action, String body, String token) throws Exception {
        return send(post(BASE_PATH + "/" + userId + "/" + action)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body), token);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token) throws Exception {
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private static String roleBody(String role, UUID unitId, String reason) {
        String unit = unitId == null ? "" : ",\"unitId\":\"" + unitId + "\"";
        return "{\"role\":\"" + role + "\"" + unit + ",\"reason\":\"" + reason + "\"}";
    }

    private static String reasonBody(String reason) {
        return "{\"reason\":\"" + reason + "\"}";
    }

    private List<String> rolesOf(UUID userId) {
        return jdbcClient.sql("SELECT role FROM user_role WHERE user_id = :userId ORDER BY role")
                .param("userId", userId).query(String.class).list();
    }

    private String statusOf(UUID userId) {
        return jdbcClient.sql("SELECT status FROM app_user WHERE id = :userId")
                .param("userId", userId).query(String.class).single();
    }

    private UUID unitOf(UUID userId) {
        return jdbcClient.sql("SELECT unit_id FROM app_user WHERE id = :userId")
                .param("userId", userId).query(UUID.class).list().getFirst();
    }

    private int authVersionOf(UUID userId) {
        return jdbcClient.sql("SELECT auth_version FROM app_user WHERE id = :userId")
                .param("userId", userId).query(Integer.class).single();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> nested(Map<String, Object> details, String key) {
        return (Map<String, Object>) details.get(key);
    }

    private List<AuditLog> managedAudits(UUID userId) {
        return auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc("USER", userId.toString())
                .stream()
                .filter(log -> MANAGED_ACTIONS.contains(log.getAction()))
                .filter(log -> reason.equals(log.getDetails().get("reason")))
                .toList();
    }
}
