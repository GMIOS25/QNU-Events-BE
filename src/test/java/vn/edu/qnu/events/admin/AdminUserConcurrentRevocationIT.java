package vn.edu.qnu.events.admin;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditLog;
import vn.edu.qnu.events.audit.AuditLogRepository;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;
import vn.edu.qnu.events.support.TestUsers;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AdminUserConcurrentRevocationIT {

    private static final String BASE_PATH = "/api/v1/admin/users";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Value("${app.seed.demo-password}")
    private String demoPassword;

    private UUID admin01Id;
    private UUID peerAdminId;
    private String peerAdminToken;
    private String reason;

    @BeforeEach
    void setUp() {
        peerAdminId = TestUsers.createUser(jdbcClient, "qe35x" + System.nanoTime(), "SYSTEM_ADMIN", null);
        jdbcClient.sql("""
                        UPDATE app_user SET password_hash = (SELECT password_hash FROM app_user WHERE login_id = 'admin01')
                        WHERE id = :id
                        """)
                .param("id", peerAdminId)
                .update();
        admin01Id = appUserRepository.findByLoginId("admin01").orElseThrow().getId();
        peerAdminToken = authService.login(new LoginRequest(
                jdbcClient.sql("SELECT login_id FROM app_user WHERE id = :id").param("id", peerAdminId)
                        .query(String.class).single(),
                demoPassword)).accessToken();
        reason = "QE-35 kiểm thử đồng thời " + System.nanoTime();
    }

    @AfterEach
    void tearDown() {
        // Phòng hờ khi bảo vệ bị lỗi: trả lại vai trò của admin01 để các lớp test khác không bị kéo theo
        jdbcClient.sql("INSERT INTO user_role (user_id, role) VALUES (:userId, 'SYSTEM_ADMIN') ON CONFLICT DO NOTHING")
                .param("userId", admin01Id)
                .update();
        jdbcClient.sql("DELETE FROM auth_session WHERE user_id = :userId").param("userId", peerAdminId).update();
        jdbcClient.sql("DELETE FROM user_role WHERE user_id = :userId").param("userId", peerAdminId).update();
        // audit_logs chỉ ghi thêm và tham chiếu người thao tác, nên tài khoản đã ghi audit được giữ lại
        jdbcClient.sql("""
                        DELETE FROM app_user WHERE id = :userId
                          AND NOT EXISTS (SELECT 1 FROM audit_logs WHERE actor_id = :userId)
                        """)
                .param("userId", peerAdminId)
                .update();
    }

    @Test
    @DisplayName("QE-35: hai SYSTEM_ADMIN cùng lúc gỡ vai trò của nhau thì hệ thống vẫn giữ lại ít nhất một SYSTEM_ADMIN")
    void simultaneousMutualRevocationKeepsOneSystemAdmin() throws Exception {
        CountDownLatch peerLocked = new CountDownLatch(1);
        CountDownLatch peerRelease = new CountDownLatch(1);
        TransactionTemplate peerTransaction = new TransactionTemplate(transactionManager);

        // Giả lập giao dịch của admin01 ở đúng khoảng nguy hiểm: đã gỡ vai trò của admin X, đang giữ khóa các dòng
        // vai trò SYSTEM_ADMIN và chưa commit.
        CompletableFuture<Void> peer = CompletableFuture.runAsync(() -> peerTransaction.executeWithoutResult(status -> {
            jdbcClient.sql("SELECT user_id FROM user_role WHERE role = 'SYSTEM_ADMIN' FOR UPDATE")
                    .query(UUID.class).list();
            jdbcClient.sql("DELETE FROM user_role WHERE user_id = :userId AND role = 'SYSTEM_ADMIN'")
                    .param("userId", peerAdminId)
                    .update();
            peerLocked.countDown();
            await(peerRelease);
        }));
        assertThat(peerLocked.await(10, TimeUnit.SECONDS)).isTrue();

        // Admin X (token cấp trước khi bị gỡ) gỡ vai trò của admin01 trong lúc giao dịch kia chưa commit.
        CompletableFuture<Integer> response = CompletableFuture.supplyAsync(() -> revokeAsPeerAdmin());

        awaitRowLockWait();
        peerRelease.countDown();
        peer.get(10, TimeUnit.SECONDS);

        assertThat(response.get(10, TimeUnit.SECONDS)).isEqualTo(403);
        assertThat(jdbcClient.sql("SELECT count(*) FROM user_role WHERE role = 'SYSTEM_ADMIN'")
                .query(Integer.class).single()).isGreaterThanOrEqualTo(1);
        assertThat(jdbcClient.sql("SELECT count(*) FROM user_role WHERE user_id = :userId AND role = 'SYSTEM_ADMIN'")
                .param("userId", admin01Id)
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(deniedRevocationsOfAdmin01()).singleElement().satisfies(log -> {
            assertThat(log.getActorId()).isEqualTo(peerAdminId);
            assertThat(log.getOutcome()).isEqualTo("DENIED");
            assertThat(log.getReasonCode()).isEqualTo("LAST_SYSTEM_ADMIN");
        });
    }

    private int revokeAsPeerAdmin() {
        try {
            return mockMvc.perform(post(BASE_PATH + "/" + admin01Id + "/revoke-role")
                            .header("Authorization", "Bearer " + peerAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"SYSTEM_ADMIN\",\"reason\":\"" + reason + "\"}"))
                    .andReturn().getResponse().getStatus();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private List<AuditLog> deniedRevocationsOfAdmin01() {
        return auditLogRepository.findByTargetTypeAndTargetIdOrderByOccurredAtAsc("USER", admin01Id.toString())
                .stream()
                .filter(log -> "REVOKE_ROLE".equals(log.getAction()) && reason.equals(log.getDetails().get("reason")))
                .toList();
    }

    // Chờ tới khi có một giao dịch đang đứng chờ khóa: lúc đó yêu cầu của admin X mới thực sự đang bị chặn.
    private void awaitRowLockWait() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbcClient.sql("SELECT count(*) FROM pg_locks WHERE NOT granted")
                    .query(Integer.class).single();
            if (waiting > 0) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Yêu cầu gỡ vai trò không đứng chờ khóa như kỳ vọng");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Không nhận được tín hiệu kết thúc giao dịch giả lập");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
