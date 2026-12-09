package vn.edu.qnu.events.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Polls due outbox rows using PostgreSQL FOR UPDATE SKIP LOCKED and tracks retries/dead-letter transitions.
 */
@Service
public class OutboxPoller {

    private static final Logger log = LoggerFactory.getLogger(OutboxPoller.class);
    private static final long MAX_BACKOFF_SECONDS = 3600L;

    private final OutboxEventRepository outboxEventRepository;
    private final OutboxDispatchService dispatchService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final int batchSize;
    private final int maxRetries;
    private final long baseBackoffSeconds;

    public OutboxPoller(
            OutboxEventRepository outboxEventRepository,
            OutboxDispatchService dispatchService,
            TransactionTemplate transactionTemplate,
            Clock clock,
            @Value("${app.outbox.batch-size:20}") int batchSize,
            @Value("${app.outbox.max-retries:5}") int maxRetries,
            @Value("${app.outbox.base-backoff-seconds:5}") long baseBackoffSeconds
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.dispatchService = dispatchService;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
        this.batchSize = Math.max(1, batchSize);
        this.maxRetries = Math.max(1, maxRetries);
        this.baseBackoffSeconds = Math.max(1L, baseBackoffSeconds);
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-delay-ms:5000}")
    public void scheduledPoll() {
        pollOnce();
    }

    public int pollOnce() {
        Integer processedCount = transactionTemplate.execute(status -> {
            Instant now = Instant.now(clock);
            List<OutboxEvent> batch = outboxEventRepository.claimDueBatch(now, batchSize);
            if (batch.isEmpty()) {
                return 0;
            }
            for (OutboxEvent event : batch) {
                processClaimedEvent(event);
            }
            outboxEventRepository.saveAll(batch);
            return batch.size();
        });
        return processedCount != null ? processedCount : 0;
    }

    private void processClaimedEvent(OutboxEvent event) {
        Instant attemptTime = Instant.now(clock);
        try {
            dispatchService.dispatch(event.snapshot());
            event.markProcessed(attemptTime);
        } catch (RuntimeException ex) {
            Instant nextAttemptAt = computeNextAttemptAt(attemptTime, event.getRetryCount() + 1);
            event.recordFailure(nextAttemptAt, maxRetries);
            log.warn(
                    "Outbox dispatch failed for id={}, type={}, retryCount={}, status={}: {}",
                    event.getId(),
                    event.getEventType(),
                    event.getRetryCount(),
                    event.getStatus(),
                    ex.getMessage()
            );
        }
    }

    private Instant computeNextAttemptAt(Instant now, int nextRetryNumber) {
        int shift = Math.min(12, Math.max(0, nextRetryNumber - 1));
        long delaySeconds = Math.min(MAX_BACKOFF_SECONDS, baseBackoffSeconds * (1L << shift));
        return now.plusSeconds(delaySeconds);
    }
}
