package SeleniumTest.config;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Deterministic Sprint 1 + Sprint 2 event payload & synthetic fixture builders for Selenium UI tests.
 * Zero real student PII: all codes and names are synthetic.
 */
public final class SeleniumTestDataFactory {

    public static final double QNU_VENUE_LAT = 13.758900;
    public static final double QNU_VENUE_LNG = 109.218300;
    public static final int DEFAULT_GPS_RADIUS_METERS = 60;

    private SeleniumTestDataFactory() {
    }

    public static String uniqueTitle(String prefix) {
        return prefix + " [" + UUID.randomUUID().toString().substring(0, 8) + "]";
    }

    public static String uniqueStudentCode() {
        int suffix = ThreadLocalRandom.current().nextInt(100_000, 999_999);
        return "4999" + suffix;
    }

    public static String uniqueDeptCode() {
        return "SELD" + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase();
    }

    public static Map<String, Object> validFutureEventPayload(String title, int quotaTotal, List<String> classIds) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant startAt = now.plus(1, ChronoUnit.DAYS);
        Instant endAt = startAt.plus(3, ChronoUnit.HOURS);
        return buildEventPayload(
                title,
                "Mô tả chi tiết sự kiện kiểm thử tự động Selenium",
                "Hội trường A - Trường ĐH Quy Nhơn",
                startAt,
                endAt,
                startAt.minus(30, ChronoUnit.MINUTES),
                startAt.minus(15, ChronoUnit.MINUTES),
                endAt.plus(30, ChronoUnit.MINUTES),
                "DYNAMIC_QR",
                quotaTotal,
                classIds,
                "Hội thảo khoa học",
                5
        );
    }

    public static Map<String, Object> futureOver24hEventPayload(String title, int quotaTotal, List<String> classIds) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant startAt = now.plus(36, ChronoUnit.HOURS);
        Instant endAt = startAt.plus(2, ChronoUnit.HOURS);
        return buildEventPayload(
                title,
                "Sự kiện tương lai > 24h phục vụ hủy đăng ký trước mốc 12h",
                "Hội trường A - ĐH Quy Nhơn",
                startAt,
                endAt,
                startAt.minus(2, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES),
                endAt.plus(30, ChronoUnit.MINUTES),
                "DYNAMIC_QR",
                quotaTotal,
                classIds,
                "Hội thảo khoa học",
                5
        );
    }

    public static Map<String, Object> nearStartWithin12hEventPayload(String title, int quotaTotal, List<String> classIds) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant startAt = now.plus(6, ChronoUnit.HOURS);
        Instant endAt = startAt.plus(2, ChronoUnit.HOURS);
        return buildEventPayload(
                title,
                "Sự kiện diễn ra trong vòng 12h để kiểm thử khóa hủy",
                "Hội trường C - ĐH Quy Nhơn",
                startAt,
                endAt,
                startAt.minus(1, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES),
                endAt.plus(30, ChronoUnit.MINUTES),
                "DYNAMIC_QR",
                quotaTotal,
                classIds,
                "Workshop",
                5
        );
    }

    public static Map<String, Object> activeNowEventPayload(String title, int quotaTotal, List<String> classIds) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        return buildEventPayload(
                title,
                "Sự kiện đang mở đăng ký và điểm danh Dynamic QR",
                "Hội trường B - ĐH Quy Nhơn",
                now.minus(10, ChronoUnit.MINUTES),
                now.plus(2, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.HOURS),
                now.minus(10, ChronoUnit.MINUTES),
                now.plus(2, ChronoUnit.HOURS),
                "DYNAMIC_QR",
                quotaTotal,
                classIds,
                "Hội thảo khoa học",
                10
        );
    }

    public static Map<String, Object> gpsActiveNowEventPayload(
            String title,
            int quotaTotal,
            List<String> classIds,
            double gpsLat,
            double gpsLng,
            int allowedRadiusMeters
    ) {
        Map<String, Object> payload = activeNowEventPayload(title, quotaTotal, classIds);
        payload.put("attendanceMethod", "GPS");
        payload.put("gpsLat", gpsLat);
        payload.put("gpsLng", gpsLng);
        payload.put("allowedRadiusMeters", allowedRadiusMeters);
        return payload;
    }

    public static Map<String, Object> evidenceActiveNowEventPayload(
            String title,
            int quotaTotal,
            List<String> classIds
    ) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Map<String, Object> payload = activeNowEventPayload(title, quotaTotal, classIds);
        payload.put("attendanceMethod", "EVIDENCE");
        payload.put("evidenceDeadline", now.plus(24, ChronoUnit.HOURS).toString());
        return payload;
    }

    public static Map<String, Object> pastEndedEventPayload(String title, int quotaTotal, List<String> classIds) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant startAt = now.minus(4, ChronoUnit.HOURS);
        Instant endAt = now.minus(2, ChronoUnit.HOURS);
        return buildEventPayload(
                title,
                "Sự kiện đã kết thúc phục vụ kiểm thử khiếu nại 2 vòng",
                "Hội trường A - ĐH Quy Nhơn",
                startAt,
                endAt,
                startAt.minus(1, ChronoUnit.HOURS),
                startAt.minus(15, ChronoUnit.MINUTES),
                now.minus(1, ChronoUnit.HOURS),
                "DYNAMIC_QR",
                quotaTotal,
                classIds,
                "Hội thảo khoa học",
                5
        );
    }

    public static Map<String, Object> registrationExpiredEventPayload(String title, int quotaTotal, List<String> classIds) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        return buildEventPayload(
                title,
                "Sự kiện đã hết hạn đăng ký",
                "Phòng C201 - ĐH Quy Nhơn",
                now.plus(1, ChronoUnit.HOURS),
                now.plus(3, ChronoUnit.HOURS),
                now.minus(5, ChronoUnit.MINUTES),
                now.plus(45, ChronoUnit.MINUTES),
                now.plus(3, ChronoUnit.HOURS),
                "DYNAMIC_QR",
                quotaTotal,
                classIds,
                "Phong trào Đoàn - Hội",
                5
        );
    }

    public static Map<String, Object> poolSpec(
            String scopeType,
            String scopeRef,
            int capacity,
            int priority,
            boolean allowOverflow,
            boolean isMandatory
    ) {
        Map<String, Object> pool = new LinkedHashMap<>();
        pool.put("scopeType", scopeType);
        pool.put("scopeRef", scopeRef);
        pool.put("capacity", capacity);
        pool.put("priority", priority);
        pool.put("allowOverflow", allowOverflow);
        pool.put("isMandatory", isMandatory);
        return pool;
    }

    public static Map<String, Object> buildEventPayload(
            String title,
            String description,
            String location,
            Instant startAt,
            Instant endAt,
            Instant registrationDeadline,
            Instant attendanceOpenAt,
            Instant attendanceCloseAt,
            String attendanceMethod,
            int quotaTotal,
            List<String> audienceClassIds,
            String activityType,
            int activityPoints
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("description", description);
        payload.put("location", location);
        payload.put("startAt", startAt != null ? startAt.toString() : null);
        payload.put("endAt", endAt != null ? endAt.toString() : null);
        payload.put("registrationDeadline", registrationDeadline != null ? registrationDeadline.toString() : null);
        payload.put("attendanceOpenAt", attendanceOpenAt != null ? attendanceOpenAt.toString() : null);
        payload.put("attendanceCloseAt", attendanceCloseAt != null ? attendanceCloseAt.toString() : null);
        if (attendanceMethod != null) {
            payload.put("attendanceMethod", attendanceMethod);
        }
        payload.put("quotaTotal", quotaTotal);
        payload.put("audienceClassIds", audienceClassIds);
        payload.put("activityType", activityType);
        payload.put("activityPoints", activityPoints);
        return payload;
    }

    /**
     * Generates a real, ImageIO-decodable JPEG image in memory (valid FF D8 FF magic bytes & non-zero dimensions).
     */
    public static byte[] createValidJpegBytes(int width, int height) {
        return createValidImageBytes("jpg", width, height);
    }

    /**
     * Generates a real, ImageIO-decodable PNG image in memory (valid 89 50 4E 47 magic bytes & non-zero dimensions).
     */
    public static byte[] createValidPngBytes(int width, int height) {
        return createValidImageBytes("png", width, height);
    }

    private static byte[] createValidImageBytes(String format, int width, int height) {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(new Color(7, 137, 183));
            g.fillRect(0, 0, width, height);
            g.setColor(Color.WHITE);
            g.fillRect(4, 4, Math.max(4, width - 8), Math.max(4, height - 8));
        } finally {
            g.dispose();
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (!ImageIO.write(img, format, out)) {
                throw new IllegalStateException("No ImageIO writer for format: " + format);
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw new RuntimeException("Failed to generate synthetic image bytes", ex);
        }
    }

    public static Path writeTempFile(String prefix, String suffix, byte[] content) {
        try {
            Path file = Files.createTempFile(prefix, suffix);
            Files.write(file, content);
            return file;
        } catch (IOException ex) {
            throw new RuntimeException("Failed to create temp test file", ex);
        }
    }
}
