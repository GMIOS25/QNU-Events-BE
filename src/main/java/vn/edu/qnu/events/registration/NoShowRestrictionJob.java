package vn.edu.qnu.events.registration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled worker that evaluates overdue events for 7-day No-show restrictions ({@code QE-14}).
 */
@Component
@ConditionalOnProperty(name = "app.noshow.enabled", havingValue = "true", matchIfMissing = true)
public class NoShowRestrictionJob {

    private static final Logger log = LoggerFactory.getLogger(NoShowRestrictionJob.class);

    private final NoShowRestrictionService noShowRestrictionService;

    public NoShowRestrictionJob(NoShowRestrictionService noShowRestrictionService) {
        this.noShowRestrictionService = noShowRestrictionService;
    }

    @Scheduled(cron = "${app.noshow.cron:0 */15 * * * *}", zone = "Asia/Ho_Chi_Minh")
    public void scheduledRun() {
        try {
            noShowRestrictionService.runOnce();
        } catch (RuntimeException ex) {
            log.error("Job xử lý No-show dừng bất thường: {}", ex.getClass().getSimpleName());
        }
    }
}
