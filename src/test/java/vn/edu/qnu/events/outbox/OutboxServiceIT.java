package vn.edu.qnu.events.outbox;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.notification.Notification;
import vn.edu.qnu.events.notification.NotificationRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "app.scheduling.enabled=false",
        "spring.datasource.hikari.maximum-pool-size=5"
})
@ActiveProfiles("dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutboxServiceIT {

    @TestConfiguration
    static class TestOutboxHandlersConfig {

        @Bean
        OutboxEventHandler testFailingOutboxHandler(NotificationRepository notificationRepository) {
            return new OutboxEventHandler() {
                @Override
                public Set<String> supportedEventTypes() {
                    return Set.of("TEST_FAILING_EVENT");
                }

                @Override
                public void handle(OutboxEvent event) {
                    UUID userId = UUID.fromString(String.valueOf(event.getPayload().get("userId")));
                    notificationRepository.save(new Notification(
                            userId,
                            "TEST_SHOULD_ROLLBACK",
                            "Partial notification should roll back",
                            "Rollback body",
                            Map.of()
                    ));
                    throw new IllegalStateException("Simulated downstream failure for outbox test");
                }
            };
        }

        @Bean
        CountingOutboxHandler testCountingOutboxHandler() {
            return new CountingOutboxHandler();
        }
    }

    static class CountingOutboxHandler implements OutboxEventHandler {
        private final AtomicInteger count = new AtomicInteger();

        @Override
        public Set<String> supportedEventTypes() {
            return Set.of("TEST_CONCURRENT_EVENT");
        }

        @Override
        public void handle(OutboxEvent event) {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            count.incrementAndGet();
        }

        int getCount() {
            return count.get();
        }

        void reset() {
            count.set(0);
        }
    }

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private OutboxPoller outboxPoller;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private CountingOutboxHandler countingOutboxHandler;

    private UUID studentId;

    @BeforeEach
    void setUp() {
        countingOutboxHandler.reset();
        cleanUpTestRows();
        studentId = appUserRepository.findByLoginId("sv001").orElseThrow().getId();
    }

    @AfterEach
    void tearDown() {
        cleanUpTestRows();
    }

    private void cleanUpTestRows() {
        jdbcClient.sql("DELETE FROM notifications WHERE title LIKE 'OutboxIT:%' OR type = 'TEST_SHOULD_ROLLBACK'").update();
        jdbcClient.sql("DELETE FROM outbox_events WHERE event_type LIKE 'TEST_%' OR payload::text LIKE '%OutboxIT:%'").update();
    }

    @Test
    @DisplayName("OutboxPublisher ghi PENDING trong TX và OutboxPoller chuyển sang notifications + PROCESSED")
    void publishInCommittedTransactionAndPollOnceCreatesNotification() {
        UUID eventId = UUID.randomUUID();
        UUID outboxId = transactionTemplate.execute(status -> outboxPublisher.publish(
                "NOTIFY_EVENT_CANCELLED",
                Map.of(
                        "userId", studentId.toString(),
                        "eventId", eventId.toString(),
                        "title", "OutboxIT: Sự kiện bị hủy",
                        "body", "Sự kiện hội thảo đã bị hủy do bảo trì hội trường."
                )
        ));

        OutboxEvent pending = outboxEventRepository.findById(outboxId).orElseThrow();
        assertThat(pending.getStatus()).isEqualTo(OutboxStatus.PENDING);

        int processed = outboxPoller.pollOnce();
        assertThat(processed).isGreaterThanOrEqualTo(1);

        OutboxEvent completed = outboxEventRepository.findById(outboxId).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(OutboxStatus.PROCESSED);
        assertThat(completed.getProcessedAt()).isNotNull();

        List<Notification> created = notificationRepository.findAll().stream()
                .filter(n -> n.getUserId().equals(studentId) && "OutboxIT: Sự kiện bị hủy".equals(n.getTitle()))
                .toList();
        assertThat(created).hasSize(1);
        assertThat(created.getFirst().getType()).isEqualTo("NOTIFY_EVENT_CANCELLED");
        assertThat(created.getFirst().getBody()).isEqualTo("Sự kiện hội thảo đã bị hủy do bảo trì hội trường.");
        assertThat(created.getFirst().getReadAt()).isNull();
    }

    @Test
    @DisplayName("Lỗi handler tăng retry_count với backoff tới DEAD_LETTER và rollback partial notification mà không mất dữ liệu TX gốc")
    void failingHandlerRetriesUntilDeadLetterWithoutRollingBackCommittedData() {
        UUID controlNotifId = transactionTemplate.execute(status -> {
            Notification committedBusinessRow = notificationRepository.save(new Notification(
                    studentId,
                    "NOTIFY_APPEAL_DECIDED",
                    "OutboxIT: Business data already committed",
                    "Should remain committed",
                    Map.of()
            ));
            outboxPublisher.publish("TEST_FAILING_EVENT", Map.of("userId", studentId.toString()));
            return committedBusinessRow.getId();
        });

        UUID outboxId = jdbcClient.sql("SELECT id FROM outbox_events WHERE event_type = 'TEST_FAILING_EVENT' ORDER BY created_at DESC LIMIT 1")
                .query(UUID.class)
                .single();

        // Attempt 1..4 stay PENDING with increasing retry_count and future next_attempt_at
        for (int expectedRetry = 1; expectedRetry <= 4; expectedRetry++) {
            Instant before = Instant.now();
            outboxPoller.pollOnce();

            OutboxEvent retried = outboxEventRepository.findById(outboxId).orElseThrow();
            assertThat(retried.getStatus()).isEqualTo(OutboxStatus.PENDING);
            assertThat(retried.getRetryCount()).isEqualTo((short) expectedRetry);
            assertThat(retried.getNextAttemptAt()).isAfter(before);

            // Make due for next attempt in test
            jdbcClient.sql("UPDATE outbox_events SET next_attempt_at = now() - interval '1 second' WHERE id = :id")
                    .param("id", outboxId)
                    .update();
        }

        // 5th failure crosses maxRetries (=5) -> DEAD_LETTER
        outboxPoller.pollOnce();
        OutboxEvent deadLettered = outboxEventRepository.findById(outboxId).orElseThrow();
        assertThat(deadLettered.getStatus()).isEqualTo(OutboxStatus.DEAD_LETTER);
        assertThat(deadLettered.getRetryCount()).isEqualTo((short) 5);

        // Partial writes inside failed handler were rolled back, original business row remained untouched
        assertThat(notificationRepository.findById(controlNotifId)).isPresent();
        Long rolledBackCount = jdbcClient.sql("SELECT count(*) FROM notifications WHERE type = 'TEST_SHOULD_ROLLBACK'")
                .query(Long.class)
                .single();
        assertThat(rolledBackCount).isZero();
    }

    @Test
    @DisplayName("Hai OutboxPoller chạy song song chỉ xử lý mỗi bản ghi outbox tối đa 1 lần (SKIP LOCKED)")
    void concurrentPollersProcessEachOutboxRowAtMostOnce() throws Exception {
        for (int i = 0; i < 5; i++) {
            int idx = i;
            transactionTemplate.executeWithoutResult(status ->
                    outboxPublisher.publish("TEST_CONCURRENT_EVENT", Map.of("index", idx))
            );
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);

            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                start.await();
                return outboxPoller.pollOnce();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                start.await();
                return outboxPoller.pollOnce();
            });

            ready.await();
            start.countDown();

            int totalClaimed = f1.get() + f2.get();
            assertThat(totalClaimed).isEqualTo(5);
        }

        assertThat(countingOutboxHandler.getCount()).isEqualTo(5);
        Long unprocessed = jdbcClient.sql("SELECT count(*) FROM outbox_events WHERE event_type = 'TEST_CONCURRENT_EVENT' AND status <> 'PROCESSED'")
                .query(Long.class)
                .single();
        assertThat(unprocessed).isZero();
    }

    @Test
    @DisplayName("OutboxPublisher bỏ qua an toàn giá trị null trong payload map")
    void publishIgnoresNullMapValuesSafely() {
        java.util.Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("userId", studentId.toString());
        payload.put("title", "OutboxIT: Nullable field");
        payload.put("optionalNote", null);

        UUID id = transactionTemplate.execute(status -> outboxPublisher.publish("NOTIFY_EVENT_CANCELLED", payload));
        OutboxEvent saved = outboxEventRepository.findById(id).orElseThrow();
        assertThat(saved.getPayload()).containsEntry("userId", studentId.toString());
        assertThat(saved.getPayload()).doesNotContainKey("optionalNote");
    }
}
