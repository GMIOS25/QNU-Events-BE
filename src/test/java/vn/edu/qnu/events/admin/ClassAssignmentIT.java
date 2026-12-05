package vn.edu.qnu.events.admin;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import vn.edu.qnu.events.audit.AuditLog;
import vn.edu.qnu.events.audit.AuditLogRepository;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.support.TestUsers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class ClassAssignmentIT {

    private static final String BASE_PATH = "/api/v1/admin/class-assignments";
    private static final String BCS_TABLE = "bcs_class_assignment";
    private static final String ADVISOR_TABLE = "advisor_class_assignment";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private BcsClassAssignmentRepository bcsClassAssignmentRepository;

    @Autowired
    private AdvisorClassAssignmentRepository advisorClassAssignmentRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private String adminToken;
    private String studentToken;
    private String ownerToken;
    private String advisorToken;
    private UUID adminId;
    private UUID classId;
    private UUID targetUserId;
    private final List<UUID> classIds = new ArrayList<>();
    private final List<UUID> userIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        classId = newTestClass();
        targetUserId = newTestUser(classId);
        String advisorLoginId = "qe103a" + System.nanoTime();
        newAdvisorUser(advisorLoginId, classId);

        adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
        studentToken = authService.login(new LoginRequest("sv001", "Demo@12345")).accessToken();
        ownerToken = authService.login(new LoginRequest("owner01", "Demo@12345")).accessToken();
        advisorToken = authService.login(new LoginRequest(advisorLoginId, "Demo@12345")).accessToken();
        adminId = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        jdbcClient.sql("DELETE FROM bcs_class_assignment WHERE user_id IN (:userIds) OR class_id IN (:classIds)")
                .param("userIds", userIds).param("classIds", classIds).update();
        jdbcClient.sql("DELETE FROM advisor_class_assignment WHERE user_id IN (:userIds) OR class_id IN (:classIds)")
                .param("userIds", userIds).param("classIds", classIds).update();
        jdbcClient.sql("DELETE FROM auth_session WHERE user_id IN (:userIds)").param("userIds", userIds).update();
        for (UUID userId : userIds) {
            jdbcClient.sql("DELETE FROM user_role WHERE user_id = :userId").param("userId", userId).update();
            jdbcClient.sql("DELETE FROM app_user WHERE id = :userId").param("userId", userId).update();
        }
        for (UUID id : classIds) {
            jdbcClient.sql("DELETE FROM org_class WHERE id = :id").param("id", id).update();
        }
    }

    private UUID newTestClass() {
        UUID id = TestUsers.createOrgClass(jdbcClient, "QE103C" + System.nanoTime(), "Lớp test QE-103");
        classIds.add(id);
        return id;
    }

    private UUID newTestUser(UUID ownClassId) {
        UUID id = TestUsers.createUser(jdbcClient, "qe103u" + System.nanoTime(), null, ownClassId);
        userIds.add(id);
        return id;
    }

    // MigrationIT xoá tài khoản seed cvht01 khi chạy trước lớp test này, nên tự tạo user CVHT
    private void newAdvisorUser(String loginId, UUID ownClassId) {
        UUID id = TestUsers.createUser(jdbcClient, loginId, "CVHT", ownClassId);
        jdbcClient.sql("""
                        UPDATE app_user SET password_hash = (SELECT password_hash FROM app_user WHERE login_id = 'admin01')
                        WHERE id = :id
                        """)
                .param("id", id)
                .update();
        userIds.add(id);
    }

    @Test
    @DisplayName("QE-103: chưa đăng nhập thì không gán được lớp cho BCS (401)")
    void anonymousCannotAssignBcsClass() throws Exception {
        postAssign("bcs", null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("QE-103: STUDENT, EVENT_OWNER và CVHT không gán được lớp cho BCS (403)")
    void nonAdminRolesCannotAssignBcsClass() throws Exception {
        for (String token : List.of(studentToken, ownerToken, advisorToken)) {
            postAssign("bcs", token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        assertThat(countRows(BCS_TABLE)).isZero();
    }

    @Test
    @DisplayName("QE-103: SYSTEM_ADMIN gán lớp cho BCS trả 201 và lưu đúng người gán, chưa thu hồi")
    void adminAssignsBcsClass() throws Exception {
        postAssign("bcs", adminToken)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.userId").value(targetUserId.toString()))
                .andExpect(jsonPath("$.classId").value(classId.toString()))
                .andExpect(jsonPath("$.assignedAt").isNotEmpty());

        List<Map<String, Object>> rows = activeRows(BCS_TABLE);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0))
                .containsEntry("assigned_by", adminId)
                .containsEntry("revoked_at", null);
    }

    @Test
    @DisplayName("QE-103: SYSTEM_ADMIN gán lớp cố vấn trả 201 và lưu đúng người gán, chưa thu hồi")
    void adminAssignsAdvisorClass() throws Exception {
        postAssign("advisor", adminToken)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.userId").value(targetUserId.toString()))
                .andExpect(jsonPath("$.classId").value(classId.toString()))
                .andExpect(jsonPath("$.assignedAt").isNotEmpty());

        List<Map<String, Object>> rows = activeRows(ADVISOR_TABLE);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0))
                .containsEntry("assigned_by", adminId)
                .containsEntry("revoked_at", null);
        assertThat(countRows(BCS_TABLE)).isZero();
    }

    @Test
    @DisplayName("QE-103: chưa đăng nhập thì không thu hồi được phân công BCS (401)")
    void anonymousCannotRevokeBcsClass() throws Exception {
        revoke("bcs", UUID.randomUUID().toString(), null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("QE-103: STUDENT, EVENT_OWNER và CVHT không thu hồi được phân công BCS (403)")
    void nonAdminRolesCannotRevokeBcsClass() throws Exception {
        String id = assignAndGetId("bcs");

        for (String token : List.of(studentToken, ownerToken, advisorToken)) {
            revoke("bcs", id, token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        assertThat(bcsClassAssignmentRepository.existsByUserIdAndClassIdAndRevokedAtIsNull(targetUserId, classId))
                .isTrue();
    }

    @Test
    @DisplayName("QE-103: SYSTEM_ADMIN thu hồi phân công BCS trả 204 và phân công hết hiệu lực ngay")
    void adminRevokesBcsAssignment() throws Exception {
        String id = assignAndGetId("bcs");

        revoke("bcs", id, adminToken)
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(bcsClassAssignmentRepository.existsByUserIdAndClassIdAndRevokedAtIsNull(targetUserId, classId))
                .isFalse();
        assertThat(activeRows(BCS_TABLE)).isEmpty();
        assertThat(jdbcClient.sql("SELECT revoked_at FROM " + BCS_TABLE + " WHERE id = :id")
                .param("id", UUID.fromString(id))
                .query(java.time.Instant.class)
                .single())
                .isNotNull();
    }

    @Test
    @DisplayName("QE-103: SYSTEM_ADMIN thu hồi phân công cố vấn trả 204 và phân công hết hiệu lực ngay")
    void adminRevokesAdvisorAssignment() throws Exception {
        String id = assignAndGetId("advisor");

        revoke("advisor", id, adminToken).andExpect(status().isNoContent());

        assertThat(advisorClassAssignmentRepository.existsByUserIdAndClassIdAndRevokedAtIsNull(targetUserId, classId))
                .isFalse();
        assertThat(activeRows(ADVISOR_TABLE)).isEmpty();
    }

    @Test
    @DisplayName("QE-103: thu hồi lặp một phân công đã thu hồi trả 404")
    void revokingTwiceReturns404() throws Exception {
        String id = assignAndGetId("bcs");
        revoke("bcs", id, adminToken).andExpect(status().isNoContent());

        revoke("bcs", id, adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("QE-103: thu hồi id không tồn tại trả 404")
    void revokingUnknownAssignmentReturns404() throws Exception {
        revoke("advisor", UUID.randomUUID().toString(), adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("QE-103: không thu hồi phân công BCS qua đường dẫn của cố vấn")
    void bcsAssignmentCannotBeRevokedThroughAdvisorPath() throws Exception {
        String bcsId = assignAndGetId("bcs");

        revoke("advisor", bcsId, adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        assertThat(bcsClassAssignmentRepository.existsByUserIdAndClassIdAndRevokedAtIsNull(targetUserId, classId))
                .isTrue();
    }

    @Test
    @DisplayName("QE-103: gán lại cùng người dùng và lớp sau khi thu hồi tạo phân công mới còn hiệu lực")
    void reassignAfterRevokeCreatesNewActiveAssignment() throws Exception {
        String oldId = assignAndGetId("bcs");
        revoke("bcs", oldId, adminToken).andExpect(status().isNoContent());

        String newId = assignAndGetId("bcs");

        assertThat(newId).isNotEqualTo(oldId);
        assertThat(countRows(BCS_TABLE)).isEqualTo(2);
        assertThat(jdbcClient.sql("SELECT COUNT(*) FROM " + BCS_TABLE
                        + " WHERE user_id = :userId AND class_id = :classId AND revoked_at IS NULL")
                .param("userId", targetUserId)
                .param("classId", classId)
                .query(Integer.class)
                .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("QE-103: gán trùng một người dùng với một lớp đang còn hiệu lực trả 409 VERSION_CONFLICT")
    void duplicateActiveAssignmentReturns409() throws Exception {
        assignAndGetId("advisor");

        postAssign("advisor", adminToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        assertThat(countRows(ADVISOR_TABLE)).isEqualTo(1);
    }

    @Test
    @DisplayName("QE-103: gán lớp cho người dùng không tồn tại trả 404")
    void assigningUnknownUserReturns404() throws Exception {
        postAssignBody("bcs", "{\"userId\":\"" + UUID.randomUUID() + "\",\"classId\":\"" + classId + "\"}", adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        assertThat(countRows(BCS_TABLE)).isZero();
    }

    @Test
    @DisplayName("QE-103: gán cho một lớp không tồn tại trả 404")
    void assigningUnknownClassReturns404() throws Exception {
        postAssignBody("advisor", "{\"userId\":\"" + targetUserId + "\",\"classId\":\"" + UUID.randomUUID() + "\"}",
                        adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        assertThat(countRows(ADVISOR_TABLE)).isZero();
    }

    @Test
    @DisplayName("QE-103: thiếu userId hoặc classId trả 400 kèm lỗi theo từng trường")
    void missingFieldsReturn400WithFieldDetails() throws Exception {
        postAssignBody("bcs", "{}", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.userId").isNotEmpty())
                .andExpect(jsonPath("$.details.fields.classId").isNotEmpty());
    }

    @Test
    @DisplayName("QE-103: userId sai định dạng UUID trả 400")
    void malformedUserIdReturns400() throws Exception {
        postAssignBody("bcs", "{\"userId\":\"not-a-uuid\",\"classId\":\"" + classId + "\"}", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("QE-103: gán lớp BCS được ghi audit CLASS_ASSIGNMENT_GRANT với đủ người thao tác và phạm vi")
    void grantingBcsClassIsAudited() throws Exception {
        String id = assignAndGetId("bcs");

        assertThat(auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc("BCS_CLASS_ASSIGNMENT", id))
                .singleElement()
                .satisfies(log -> {
                    assertThat(log.getAction()).isEqualTo("CLASS_ASSIGNMENT_GRANT");
                    assertThat(log.getActorId()).isEqualTo(adminId);
                    assertThat(log.getActorRole()).isEqualTo("SYSTEM_ADMIN");
                    assertThat(log.getOutcome()).isEqualTo("SUCCESS");
                    assertThat(log.getDetails())
                            .containsEntry("userId", targetUserId.toString())
                            .containsEntry("classId", classId.toString());
                });
    }

    @Test
    @DisplayName("QE-103: thu hồi phân công cố vấn được ghi audit CLASS_ASSIGNMENT_REVOKE")
    void revokingAdvisorAssignmentIsAudited() throws Exception {
        String id = assignAndGetId("advisor");
        revoke("advisor", id, adminToken).andExpect(status().isNoContent());

        assertThat(auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc("ADVISOR_CLASS_ASSIGNMENT", id))
                .extracting(AuditLog::getAction)
                .containsExactlyInAnyOrder("CLASS_ASSIGNMENT_GRANT", "CLASS_ASSIGNMENT_REVOKE");
        assertThat(auditLogRepository.findByActionOrderByOccurredAtDesc("CLASS_ASSIGNMENT_REVOKE"))
                .filteredOn(log -> id.equals(log.getTargetId()))
                .singleElement()
                .satisfies(log -> {
                    assertThat(log.getActorId()).isEqualTo(adminId);
                    assertThat(log.getActorRole()).isEqualTo("SYSTEM_ADMIN");
                    assertThat(log.getOutcome()).isEqualTo("SUCCESS");
                    assertThat(log.getDetails())
                            .containsEntry("userId", targetUserId.toString())
                            .containsEntry("classId", classId.toString());
                });
    }

    @Test
    @DisplayName("QE-103: chưa đăng nhập hoặc không phải SYSTEM_ADMIN thì không xem được danh sách phân công")
    void onlySystemAdminCanListAssignments() throws Exception {
        getAssignments("type=BCS", null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        for (String token : List.of(studentToken, ownerToken, advisorToken)) {
            getAssignments("type=BCS", token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    @Test
    @DisplayName("QE-103: danh sách chỉ trả phân công còn hiệu lực và đúng loại đã chọn")
    void listReturnsOnlyActiveAssignmentsOfRequestedType() throws Exception {
        UUID otherUser = newTestUser(classId);
        String activeBcsId = assign("bcs", targetUserId, classId);
        String revokedBcsId = assign("bcs", otherUser, classId);
        revoke("bcs", revokedBcsId, adminToken).andExpect(status().isNoContent());
        assign("advisor", otherUser, classId);

        getAssignments("type=BCS", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value(activeBcsId))
                .andExpect(jsonPath("$.content[0].userId").value(targetUserId.toString()))
                .andExpect(jsonPath("$.content[0].classId").value(classId.toString()))
                .andExpect(jsonPath("$.content[0].assignedAt").isNotEmpty())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1));
    }

    @Test
    @DisplayName("QE-103: danh sách lọc được theo người dùng và theo lớp")
    void listFiltersByUserAndClass() throws Exception {
        UUID userA = newTestUser(classId);
        UUID userB = newTestUser(classId);
        UUID classX = newTestClass();
        UUID classY = newTestClass();
        assign("advisor", userA, classX);
        assign("advisor", userA, classY);
        assign("advisor", userB, classX);

        getAssignments("type=ADVISOR&userId=" + userA, adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.totalElements").value(2));

        getAssignments("type=ADVISOR&classId=" + classX, adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.totalElements").value(2));

        getAssignments("type=ADVISOR&userId=" + userA + "&classId=" + classX, adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].userId").value(userA.toString()))
                .andExpect(jsonPath("$.content[0].classId").value(classX.toString()));
    }

    @Test
    @DisplayName("QE-103: danh sách phân trang theo page và size")
    void listSupportsPaging() throws Exception {
        UUID otherClass = newTestClass();
        assign("bcs", targetUserId, classId);
        assign("bcs", targetUserId, otherClass);
        assign("bcs", newTestUser(classId), classId);

        getAssignments("type=BCS&page=0&size=2", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.number").value(0));

        getAssignments("type=BCS&page=1&size=2", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.number").value(1));
    }

    @Test
    @DisplayName("QE-103: danh sách bắt buộc có type là BCS hoặc ADVISOR, sai thì trả 400")
    void listRequiresValidType() throws Exception {
        getAssignments("", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        getAssignments("type=XYZ", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("QE-103: phương thức HTTP không hỗ trợ trên đường dẫn phân công trả 403, không trả 500")
    void unsupportedMethodsReturnForbidden() throws Exception {
        mockMvc.perform(put(BASE_PATH + "/bcs")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(delete(BASE_PATH)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(patch(BASE_PATH + "/advisor/" + UUID.randomUUID())
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("QE-103: SYSTEM_ADMIN xem được danh sách lớp để nạp dropdown ở màn phân công")
    void systemAdminCanListClasses() throws Exception {
        mockMvc.perform(get("/api/v1/classes").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'K49CNTT1')].id", hasItem("00000000-0000-0000-0000-000000000001")));
    }

    @Test
    @DisplayName("QE-103: STUDENT vẫn không xem được danh sách lớp (403)")
    void studentCannotListClasses() throws Exception {
        mockMvc.perform(get("/api/v1/classes").header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("QE-103: page âm hoặc size ngoài khoảng 1..100 bị kẹp về giá trị hợp lệ thay vì trả 500")
    void listClampsOutOfRangePagingParameters() throws Exception {
        assign("bcs", targetUserId, classId);

        getAssignments("type=BCS&page=-1&size=0", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(0))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.totalElements").value(1));

        getAssignments("type=BCS&page=0&size=1000", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100));
    }

    private String assignAndGetId(String type) throws Exception {
        return assign(type, targetUserId, classId);
    }

    private String assign(String type, UUID userId, UUID assignedClassId) throws Exception {
        String body = postAssignBody(type,
                "{\"userId\":\"" + userId + "\",\"classId\":\"" + assignedClassId + "\"}", adminToken)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private ResultActions getAssignments(String query, String token) throws Exception {
        var request = get(BASE_PATH + (query.isEmpty() ? "" : "?" + query));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private ResultActions revoke(String type, String id, String token) throws Exception {
        var request = delete(BASE_PATH + "/" + type + "/" + id);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private ResultActions postAssign(String type, String token) throws Exception {
        return postAssignBody(type, "{\"userId\":\"" + targetUserId + "\",\"classId\":\"" + classId + "\"}", token);
    }

    private ResultActions postAssignBody(String type, String json, String token) throws Exception {
        var request = post(BASE_PATH + "/" + type)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private List<Map<String, Object>> activeRows(String table) {
        return jdbcClient.sql("SELECT assigned_by, revoked_at FROM " + table
                        + " WHERE user_id = :userId AND class_id = :classId AND revoked_at IS NULL")
                .param("userId", targetUserId)
                .param("classId", classId)
                .query()
                .listOfRows();
    }

    private int countRows(String table) {
        return jdbcClient.sql("SELECT COUNT(*) FROM " + table + " WHERE class_id = :classId")
                .param("classId", classId)
                .query(Integer.class)
                .single();
    }
}
