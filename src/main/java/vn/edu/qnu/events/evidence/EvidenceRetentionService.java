package vn.edu.qnu.events.evidence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * QE-47 / QE-203 — Lưu trữ & xóa bản online của ảnh minh chứng quá 150 ngày kể từ {@code events.end_at}
 * (D-8, ARCH-A03), loại trừ SV có khiếu nại đang mở. Thứ tự cho mỗi minh chứng (A-RET-02):
 * <ol>
 *   <li>Trong một transaction giữ khóa dòng + khóa khiếu nại (SV, sự kiện): chép sang kho lưu trữ, đọc lại
 *       so SHA-256, ghi {@code backup_verified_at}.</li>
 *   <li>Xóa tệp online.</li>
 *   <li>Ghi {@code deleted_at}, {@code archived_at}.</li>
 * </ol>
 * Lỗi ở bất kỳ bước nào giữ nguyên bản online; lần chạy sau tiếp tục từ bước dở (idempotent).
 * Sau đó quét thư mục online tìm tệp mồ côi (A-QE42-03). Audit ghi sau khi transaction đã commit,
 * bọc try/catch (A-QE42-04); log và audit không chứa {@code storage_key}.
 */
@Service
public class EvidenceRetentionService {

    static final int RETENTION_DAYS = 150;
    static final String ACTOR_ROLE_SYSTEM = "SYSTEM";
    static final String TARGET_TYPE_EVIDENCE = "ATTENDANCE_EVIDENCE";
    static final String TARGET_TYPE_RUN = "EVIDENCE_RETENTION";
    static final String ACTION_ARCHIVED = "EVIDENCE_ARCHIVED";
    static final String ACTION_ARCHIVE_FAILED = "EVIDENCE_ARCHIVE_FAILED";
    static final String ACTION_RUN = "EVIDENCE_RETENTION_RUN";

    static final String REASON_ONLINE_FILE_MISSING = "ONLINE_FILE_MISSING";
    static final String REASON_ARCHIVE_VERIFY_FAILED = "ARCHIVE_VERIFY_FAILED";
    static final String REASON_STORAGE_ERROR = "STORAGE_ERROR";

    private static final Logger log = LoggerFactory.getLogger(EvidenceRetentionService.class);
    private static final Pattern SAFE_KEY = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]*$");
    private static final String TEMP_PREFIX = ".tmp-";
    private static final String TEMP_SUFFIX = ".part";

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final EvidenceStoragePort onlineStorage;
    private final EvidenceArchivePort archive;
    private final AuditService auditService;
    private final Clock clock;
    private final Path onlineRoot;
    private final int batchSize;
    private final Duration orphanGrace;

    public EvidenceRetentionService(
            JdbcTemplate jdbcTemplate,
            TransactionTemplate transactionTemplate,
            EvidenceStoragePort onlineStorage,
            EvidenceArchivePort archive,
            AuditService auditService,
            Clock clock,
            @Value("${app.storage.evidence-dir:./data/evidence}") String onlineDir,
            @Value("${app.retention.batch-size:500}") int batchSize,
            @Value("${app.retention.orphan-grace-hours:24}") long orphanGraceHours
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
        this.onlineStorage = onlineStorage;
        this.archive = archive;
        this.auditService = auditService;
        this.clock = clock;
        this.onlineRoot = Path.of(onlineDir).toAbsolutePath().normalize();
        this.batchSize = Math.max(1, batchSize);
        this.orphanGrace = Duration.ofHours(Math.max(1L, orphanGraceHours));
    }

    /** Kết quả một lần chạy (chỉ số đếm, không chứa khóa tệp). */
    public record RunResult(int candidates, int archived, int skipped, int failed,
                            int orphansArchived, int orphanFailures, int tempFilesRemoved) {
    }

    enum Outcome { ARCHIVED, SKIPPED, FAILED }

    private record Candidate(UUID id, UUID eventId, UUID studentId, String storageKey) {
    }

    private record ItemResult(Outcome outcome, String reasonCode) {
        static ItemResult archived() { return new ItemResult(Outcome.ARCHIVED, null); }
        static ItemResult skipped() { return new ItemResult(Outcome.SKIPPED, null); }
        static ItemResult failed(String reason) { return new ItemResult(Outcome.FAILED, reason); }
    }

    public RunResult runOnce() {
        Instant startedAt = Instant.now(clock);
        Instant cutoff = startedAt.minus(Duration.ofDays(RETENTION_DAYS));

        List<UUID> ids = jdbcTemplate.queryForList("""
                SELECT ev.id
                FROM attendance_evidences ev
                JOIN events e ON e.id = ev.event_id
                WHERE ev.deleted_at IS NULL
                  AND e.end_at < ?
                  AND NOT EXISTS (
                      SELECT 1 FROM appeals ap
                      WHERE ap.event_id = ev.event_id AND ap.student_id = ev.student_id AND ap.status = 'PENDING')
                ORDER BY e.end_at, ev.id
                LIMIT ?
                """, UUID.class, Timestamp.from(cutoff), batchSize);

        int archived = 0;
        int skipped = 0;
        int failed = 0;
        for (UUID id : ids) {
            switch (processEvidence(id, cutoff).outcome()) {
                case ARCHIVED -> archived++;
                case SKIPPED -> skipped++;
                case FAILED -> failed++;
            }
        }

        int[] orphan = scanOnlineDirectory(startedAt);
        RunResult result = new RunResult(ids.size(), archived, skipped, failed, orphan[0], orphan[1], orphan[2]);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("retentionDays", RETENTION_DAYS);
        details.put("cutoff", cutoff.toString());
        details.put("candidates", result.candidates());
        details.put("archived", result.archived());
        details.put("skipped", result.skipped());
        details.put("failed", result.failed());
        details.put("orphansArchived", result.orphansArchived());
        details.put("orphanFailures", result.orphanFailures());
        details.put("tempFilesRemoved", result.tempFilesRemoved());
        details.put("durationMs", Duration.between(startedAt, Instant.now(clock)).toMillis());
        audit(ACTION_RUN, TARGET_TYPE_RUN, null,
                result.failed() + result.orphanFailures() == 0 ? "SUCCESS" : "REJECTED", null, details);
        log.info("Evidence retention run: candidates={}, archived={}, skipped={}, failed={}, orphansArchived={}, "
                        + "orphanFailures={}, tempFilesRemoved={}",
                result.candidates(), result.archived(), result.skipped(), result.failed(),
                result.orphansArchived(), result.orphanFailures(), result.tempFilesRemoved());
        return result;
    }

    // ------------------------------------------------------------------ từng minh chứng

    private ItemResult processEvidence(UUID id, Instant cutoff) {
        Candidate[] holder = new Candidate[1];
        ItemResult result;
        try {
            // Bước 1: sao lưu + đọc lại xác minh trong transaction giữ khóa dòng.
            ItemResult verify = transactionTemplate.execute(status -> {
                Candidate c = lockCandidate(id, cutoff);
                if (c == null) {
                    return ItemResult.skipped();
                }
                holder[0] = c;
                lockAppeal(c.eventId(), c.studentId());
                if (hasPendingAppeal(c.eventId(), c.studentId())) {
                    return ItemResult.skipped();
                }
                String reason = backupAndVerify(c.storageKey());
                if (reason != null) {
                    return ItemResult.failed(reason);
                }
                jdbcTemplate.update("""
                        UPDATE attendance_evidences SET backup_verified_at = COALESCE(backup_verified_at, ?)
                        WHERE id = ?
                        """, Timestamp.from(Instant.now(clock)), id);
                return null;
            });
            if (verify != null) {
                result = verify;
            } else {
                // Bước 2: xóa bản online (đã có bản lưu trữ được xác minh).
                onlineStorage.delete(holder[0].storageKey());
                // Bước 3: đánh dấu đã lưu trữ & xóa online.
                Instant now = Instant.now(clock);
                jdbcTemplate.update("""
                        UPDATE attendance_evidences SET deleted_at = ?, archived_at = ?
                        WHERE id = ? AND deleted_at IS NULL AND backup_verified_at IS NOT NULL
                        """, Timestamp.from(now), Timestamp.from(now), id);
                result = ItemResult.archived();
            }
        } catch (RuntimeException ex) {
            log.error("Lưu trữ minh chứng thất bại [evidenceId={}]: {}", id, ex.getClass().getSimpleName());
            result = ItemResult.failed(REASON_STORAGE_ERROR);
        }

        Candidate c = holder[0];
        if (result.outcome() == Outcome.ARCHIVED) {
            audit(ACTION_ARCHIVED, TARGET_TYPE_EVIDENCE, id.toString(), "SUCCESS", null, itemDetails(c));
        } else if (result.outcome() == Outcome.FAILED) {
            log.warn("Giữ nguyên bản online của minh chứng [evidenceId={}], lý do {}", id, result.reasonCode());
            audit(ACTION_ARCHIVE_FAILED, TARGET_TYPE_EVIDENCE, id.toString(), "REJECTED", result.reasonCode(),
                    itemDetails(c));
        }
        return result;
    }

    private Candidate lockCandidate(UUID id, Instant cutoff) {
        List<Candidate> rows = jdbcTemplate.query("""
                SELECT ev.id, ev.event_id, ev.student_id, ev.storage_key
                FROM attendance_evidences ev
                JOIN events e ON e.id = ev.event_id
                WHERE ev.id = ? AND ev.deleted_at IS NULL AND e.end_at < ?
                FOR UPDATE OF ev SKIP LOCKED
                """, (RowMapper<Candidate>) (rs, n) -> new Candidate(
                        rs.getObject("id", UUID.class),
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("student_id", UUID.class),
                        rs.getString("storage_key")),
                id, Timestamp.from(cutoff));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /** Cùng khóa với AppealService/AppealReviewService để không xóa trong lúc SV đang nộp/escalate khiếu nại. */
    private void lockAppeal(UUID eventId, UUID studentId) {
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                (RowMapper<Object>) (rs, n) -> null,
                "appeal:" + eventId + ":" + studentId);
    }

    private boolean hasPendingAppeal(UUID eventId, UUID studentId) {
        Boolean exists = jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM appeals WHERE event_id = ? AND student_id = ? AND status = 'PENDING')
                """, Boolean.class, eventId, studentId);
        return Boolean.TRUE.equals(exists);
    }

    /**
     * Chép bản online sang kho lưu trữ (nếu chưa có bản trùng) và đọc lại so SHA-256.
     * Bản online đã mất nhưng kho lưu trữ có sẵn (lần chạy trước dừng sau khi xóa online) vẫn được coi là đã sao lưu.
     *
     * @return {@code null} nếu bản lưu trữ hợp lệ, ngược lại mã lý do.
     */
    private String backupAndVerify(String storageKey) {
        Optional<byte[]> online = onlineStorage.get(storageKey);
        if (online.isEmpty()) {
            return archive.exists(storageKey) ? null : REASON_ONLINE_FILE_MISSING;
        }
        byte[] expected = sha256(online.get());
        Optional<byte[]> existing = archive.get(storageKey);
        if (existing.isEmpty() || !MessageDigest.isEqual(expected, sha256(existing.get()))) {
            archive.put(storageKey, online.get());
        }
        Optional<byte[]> readBack = archive.get(storageKey);
        if (readBack.isEmpty() || !MessageDigest.isEqual(expected, sha256(readBack.get()))) {
            return REASON_ARCHIVE_VERIFY_FAILED;
        }
        return null;
    }

    private static Map<String, Object> itemDetails(Candidate c) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("retentionDays", RETENTION_DAYS);
        if (c != null) {
            details.put("eventId", c.eventId().toString());
            details.put("studentId", c.studentId().toString());
        }
        return details;
    }

    // ------------------------------------------------------------------ quét tệp mồ côi (A-QE42-03)

    /**
     * Tệp trong thư mục online cũ hơn {@code orphanGrace} mà không có dòng {@code attendance_evidences}
     * hoặc dòng đã {@code deleted_at}: sao lưu + đọc lại rồi xóa bản online. Tệp tạm {@code .tmp-*.part}
     * cũ (ghi dở khi tiến trình dừng) bị xóa. Ngưỡng thời gian tránh đụng tệp vừa ghi chưa kịp commit DB.
     *
     * @return {@code [orphansArchived, orphanFailures, tempFilesRemoved]}
     */
    private int[] scanOnlineDirectory(Instant now) {
        int[] counts = new int[3];
        if (!Files.isDirectory(onlineRoot, LinkOption.NOFOLLOW_LINKS)) {
            return counts;
        }
        Instant olderThan = now.minus(orphanGrace);
        // Đọc một lần sau khi đã xử lý lô retention; tệp xét ở đây đều cũ hơn ngưỡng nên dòng DB (nếu có) đã commit từ lâu.
        Set<String> liveKeys = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT storage_key FROM attendance_evidences WHERE deleted_at IS NULL", String.class));
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(onlineRoot)) {
            stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).forEach(files::add);
        } catch (IOException ex) {
            log.error("Không đọc được thư mục minh chứng online để quét tệp mồ côi: {}", ex.getClass().getSimpleName());
            counts[1]++;
            return counts;
        }
        for (Path file : files) {
            String name = file.getFileName().toString();
            try {
                if (!Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(olderThan)) {
                    continue;
                }
                if (name.startsWith(TEMP_PREFIX) && name.endsWith(TEMP_SUFFIX)) {
                    Files.deleteIfExists(file);
                    counts[2]++;
                    continue;
                }
                if (!SAFE_KEY.matcher(name).matches() || liveKeys.contains(name)) {
                    continue;
                }
                if (backupAndVerify(name) != null) {
                    counts[1]++;
                    continue;
                }
                onlineStorage.delete(name);
                counts[0]++;
            } catch (IOException | RuntimeException ex) {
                log.error("Xử lý tệp mồ côi thất bại: {}", ex.getClass().getSimpleName());
                counts[1]++;
            }
        }
        return counts;
    }

    // ------------------------------------------------------------------ tiện ích

    private void audit(String action, String targetType, String targetId, String outcome, String reasonCode,
                       Map<String, Object> details) {
        try {
            auditService.record(null, ACTOR_ROLE_SYSTEM, action, targetType, targetId, outcome, reasonCode, details);
        } catch (RuntimeException ex) {
            log.error("Không thể ghi audit {} [targetId={}]: {}", action, targetId, ex.getClass().getSimpleName());
        }
    }

    private static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
