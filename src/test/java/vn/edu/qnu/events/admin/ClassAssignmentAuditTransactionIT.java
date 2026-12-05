package vn.edu.qnu.events.admin;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import vn.edu.qnu.events.audit.AuditLog;
import vn.edu.qnu.events.audit.AuditLogRepository;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.support.TestUsers;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=5")
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ClassAssignmentAuditTransactionIT {

    private static final String BASE_PATH = "/api/v1/admin/class-assignments";

    @TestConfiguration
    static class AuditProbeConfig {

        @Bean
        @Primary
        ProbingAuditService probingAuditService(AuditLogRepository auditLogRepository, Clock clock) {
            return new ProbingAuditService(auditLogRepository, clock);
        }
    }

    static class ProbingAuditService extends AuditService {

        private final List<Boolean> probeResults = new ArrayList<>();
        private BiFunction<String, UUID, Boolean> probe;

        ProbingAuditService(AuditLogRepository auditLogRepository, Clock clock) {
            super(auditLogRepository, clock);
        }

        void setProbe(BiFunction<String, UUID, Boolean> probe) {
            this.probe = probe;
        }

        List<Boolean> probeResults() {
            return probeResults;
        }

        @Override
        public AuditLog record(
                UUID actorId,
                String actorRole,
                String action,
                String targetType,
                String targetId,
                String outcome,
                String reasonCode,
                Map<String, Object> details
        ) {
            probeResults.add(probe.apply(action, UUID.fromString(targetId)));
            return super.record(actorId, actorRole, action, targetType, targetId, outcome, reasonCode, details);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private ProbingAuditService auditService;

    @Autowired
    private BcsClassAssignmentRepository bcsClassAssignmentRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private String adminToken;
    private UUID classId;
    private UUID targetUserId;
    private final List<UUID> classIds = new ArrayList<>();
    private final List<UUID> userIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        classId = TestUsers.createOrgClass(jdbcClient, "QE103T" + System.nanoTime(), "Lớp test QE-103 audit");
        classIds.add(classId);
        targetUserId = TestUsers.createUser(jdbcClient, "qe103t" + System.nanoTime(), null, classId);
        userIds.add(targetUserId);
        adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
    }

    @AfterEach
    void tearDown() {
        jdbcClient.sql("DELETE FROM bcs_class_assignment WHERE user_id IN (:userIds) OR class_id IN (:classIds)")
                .param("userIds", userIds).param("classIds", classIds).update();
        for (UUID userId : userIds) {
            jdbcClient.sql("DELETE FROM user_role WHERE user_id = :userId").param("userId", userId).update();
            jdbcClient.sql("DELETE FROM app_user WHERE id = :userId").param("userId", userId).update();
        }
        for (UUID id : classIds) {
            jdbcClient.sql("DELETE FROM org_class WHERE id = :id").param("id", id).update();
        }
    }

    @Test
    @DisplayName("QE-103: audit phân công được ghi sau khi giao dịch phân công commit, không bên trong giao dịch đó")
    void auditIsRecordedAfterTheAssignmentTransactionCommits() throws Exception {
        // Probe chạy trên kết nối của giao dịch audit: chỉ thấy thay đổi nếu giao dịch phân công đã commit
        auditService.setProbe((action, id) -> switch (action) {
            case "CLASS_ASSIGNMENT_GRANT" -> bcsClassAssignmentRepository.existsById(id);
            case "CLASS_ASSIGNMENT_REVOKE" -> bcsClassAssignmentRepository.findById(id)
                    .map(assignment -> assignment.getRevokedAt() != null)
                    .orElse(false);
            default -> false;
        });

        String body = assign()
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");

        revoke(id).andExpect(status().isNoContent());

        assertThat(auditService.probeResults()).containsExactly(true, true);
        assertThat(auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc("BCS_CLASS_ASSIGNMENT", id))
                .extracting(AuditLog::getAction)
                .containsExactly("CLASS_ASSIGNMENT_GRANT", "CLASS_ASSIGNMENT_REVOKE");
    }

    private ResultActions assign() throws Exception {
        return mockMvc.perform(post(BASE_PATH + "/bcs")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + targetUserId + "\",\"classId\":\"" + classId + "\"}"));
    }

    private ResultActions revoke(String id) throws Exception {
        return mockMvc.perform(delete(BASE_PATH + "/bcs/" + id)
                .header("Authorization", "Bearer " + adminToken));
    }
}
