package vn.edu.qnu.events.evidence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Lịch chạy job retention minh chứng (QE-203). Mặc định TẮT: chỉ bật khi kho lưu trữ
 * ({@code APP_RETENTION_ARCHIVE_DIR}) nằm trên volume bền vững riêng (A-RET-04).
 */
@Component
@ConditionalOnProperty(name = "app.retention.enabled", havingValue = "true")
public class EvidenceRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(EvidenceRetentionJob.class);

    private final EvidenceRetentionService retentionService;

    public EvidenceRetentionJob(EvidenceRetentionService retentionService) {
        this.retentionService = retentionService;
    }

    @Scheduled(cron = "${app.retention.cron:0 30 2 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void scheduledRun() {
        try {
            retentionService.runOnce();
        } catch (RuntimeException ex) {
            log.error("Job retention minh chứng dừng bất thường: {}", ex.getClass().getSimpleName());
        }
    }
}
