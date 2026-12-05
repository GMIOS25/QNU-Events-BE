package vn.edu.qnu.events.evidence;

import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;
import java.util.UUID;

/**
 * Validates uploaded attendance evidence images strictly from raw binary content:
 * <ul>
 *   <li>Size strictly less than 5 MiB ({@code 5 * 1024 * 1024} bytes).</li>
 *   <li>Magic bytes match JPEG or PNG (ignores client filename extension and Content-Type header).</li>
 *   <li>Header dimensions and total pixel count are bounded BEFORE decoding pixels (prevents decompression bombs / OOM).</li>
 *   <li>Full image decode verifies the image is readable and non-corrupt.</li>
 * </ul>
 */
@Component
public class EvidenceFileValidator {

    /** Strict upper bound: valid files must satisfy {@code 0 < length < 5_242_880} (5 MiB). */
    public static final int MAX_FILE_SIZE_BYTES_EXCLUSIVE = 5 * 1024 * 1024;
    public static final int MAX_IMAGE_DIMENSION = 10_000;
    public static final long MAX_IMAGE_PIXELS = 25_000_000L;

    public static final String MIME_JPEG = "image/jpeg";
    public static final String MIME_PNG = "image/png";

    private static final byte[] PNG_MAGIC = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    public ValidationResult validate(byte[] content) {
        if (content == null || content.length == 0) {
            return ValidationResult.invalid("Tệp minh chứng rỗng hoặc không tồn tại.");
        }
        if (content.length >= MAX_FILE_SIZE_BYTES_EXCLUSIVE) {
            return ValidationResult.invalid("Dung lượng ảnh minh chứng phải nhỏ hơn 5 MB.");
        }

        DetectedFormat detected = detectMagicFormat(content);
        if (detected == null) {
            return ValidationResult.invalid("Ảnh minh chứng phải có định dạng JPEG hoặc PNG hợp lệ.");
        }

        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            if (iis == null) {
                return ValidationResult.invalid("Không thể đọc dữ liệu ảnh minh chứng.");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                return ValidationResult.invalid("Định dạng ảnh minh chứng không được hỗ trợ.");
            }
            ImageReader reader = readers.next();
            try {
                String formatName = reader.getFormatName();
                if (!matchesDetectedFormat(detected, formatName)) {
                    return ValidationResult.invalid("Định dạng thực tế của ảnh không khớp JPEG hoặc PNG.");
                }
                reader.setInput(iis, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0
                        || width > MAX_IMAGE_DIMENSION
                        || height > MAX_IMAGE_DIMENSION
                        || (long) width * (long) height > MAX_IMAGE_PIXELS) {
                    return ValidationResult.invalid("Kích thước ảnh vượt quá giới hạn cho phép.");
                }

                BufferedImage decoded = reader.read(0);
                if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) {
                    return ValidationResult.invalid("Ảnh minh chứng bị hỏng và không thể giải mã.");
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException ex) {
            return ValidationResult.invalid("Ảnh minh chứng bị hỏng hoặc không thể đọc được.");
        }

        return ValidationResult.valid(detected.mimeType, detected.extension, content.length);
    }

    public String generateStorageKey(UUID evidenceId, String extension) {
        UUID safeId = evidenceId != null ? evidenceId : UUID.randomUUID();
        String safeExt = ".png".equals(extension) ? ".png" : ".jpg";
        return "ev_" + safeId + safeExt;
    }

    private static DetectedFormat detectMagicFormat(byte[] content) {
        if (content.length >= 3
                && (content[0] & 0xFF) == 0xFF
                && (content[1] & 0xFF) == 0xD8
                && (content[2] & 0xFF) == 0xFF) {
            return DetectedFormat.JPEG;
        }
        if (content.length >= PNG_MAGIC.length) {
            boolean matchesPng = true;
            for (int i = 0; i < PNG_MAGIC.length; i++) {
                if (content[i] != PNG_MAGIC[i]) {
                    matchesPng = false;
                    break;
                }
            }
            if (matchesPng) {
                return DetectedFormat.PNG;
            }
        }
        return null;
    }

    private static boolean matchesDetectedFormat(DetectedFormat detected, String readerFormatName) {
        if (readerFormatName == null) {
            return false;
        }
        String normalized = readerFormatName.trim().toLowerCase(Locale.ROOT);
        return switch (detected) {
            case JPEG -> "jpeg".equals(normalized) || "jpg".equals(normalized);
            case PNG -> "png".equals(normalized);
        };
    }

    private enum DetectedFormat {
        JPEG(MIME_JPEG, ".jpg"),
        PNG(MIME_PNG, ".png");

        final String mimeType;
        final String extension;

        DetectedFormat(String mimeType, String extension) {
            this.mimeType = mimeType;
            this.extension = extension;
        }
    }

    public record ValidationResult(
            boolean valid,
            String mimeType,
            String extension,
            int fileSizeBytes,
            String failureReason
    ) {
        public static ValidationResult valid(String mimeType, String extension, int fileSizeBytes) {
            return new ValidationResult(true, mimeType, extension, fileSizeBytes, null);
        }

        public static ValidationResult invalid(String failureReason) {
            return new ValidationResult(false, null, null, 0, failureReason);
        }
    }
}
