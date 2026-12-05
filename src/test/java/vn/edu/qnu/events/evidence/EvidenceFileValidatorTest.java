package vn.edu.qnu.events.evidence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;

public class EvidenceFileValidatorTest {

    private final EvidenceFileValidator validator = new EvidenceFileValidator();

    @Test
    @DisplayName("Chấp nhận ảnh JPEG hợp lệ và chuẩn hóa MIME image/jpeg")
    void acceptsValidJpeg() throws Exception {
        byte[] jpeg = createValidImage("jpg", 32, 32);

        EvidenceFileValidator.ValidationResult result = validator.validate(jpeg);

        assertThat(result.valid()).isTrue();
        assertThat(result.mimeType()).isEqualTo("image/jpeg");
        assertThat(result.extension()).isEqualTo(".jpg");
        assertThat(result.fileSizeBytes()).isEqualTo(jpeg.length);
    }

    @Test
    @DisplayName("Chấp nhận ảnh PNG hợp lệ và chuẩn hóa MIME image/png")
    void acceptsValidPng() throws Exception {
        byte[] png = createValidImage("png", 32, 32);

        EvidenceFileValidator.ValidationResult result = validator.validate(png);

        assertThat(result.valid()).isTrue();
        assertThat(result.mimeType()).isEqualTo("image/png");
        assertThat(result.extension()).isEqualTo(".png");
        assertThat(result.fileSizeBytes()).isEqualTo(png.length);
    }

    @Test
    @DisplayName("Từ chối null, rỗng, và tệp giả mạo đổi đuôi (plain text / PDF)")
    void rejectsNullEmptyAndFakeImages() {
        assertThat(validator.validate(null).valid()).isFalse();
        assertThat(validator.validate(new byte[0]).valid()).isFalse();
        assertThat(validator.validate("not an image".getBytes(StandardCharsets.UTF_8)).valid()).isFalse();
        assertThat(validator.validate("%PDF-1.7 fake pdf".getBytes(StandardCharsets.UTF_8)).valid()).isFalse();
    }

    @Test
    @DisplayName("Từ chối tệp có magic bytes JPEG nhưng nội dung bị hỏng không giải mã được")
    void rejectsCorruptedImageWithValidMagicHeader() {
        byte[] corruptedJpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x11, 0x22, 0x33};

        EvidenceFileValidator.ValidationResult result = validator.validate(corruptedJpeg);

        assertThat(result.valid()).isFalse();
    }

    @Test
    @DisplayName("Kiểm tra biên dung lượng: 5_242_879 bytes hợp lệ, đúng 5_242_880 bytes (5 MiB) bị từ chối")
    void enforcesStrictFiveMiBSizeBoundary() throws Exception {
        byte[] basePng = createValidImage("png", 4, 4);
        byte[] maxValidPng = padPngToExactSize(basePng, EvidenceFileValidator.MAX_FILE_SIZE_BYTES_EXCLUSIVE - 1);
        byte[] exactFiveMiBPng = padPngToExactSize(basePng, EvidenceFileValidator.MAX_FILE_SIZE_BYTES_EXCLUSIVE);

        assertThat(maxValidPng).hasSize(EvidenceFileValidator.MAX_FILE_SIZE_BYTES_EXCLUSIVE - 1);
        assertThat(exactFiveMiBPng).hasSize(EvidenceFileValidator.MAX_FILE_SIZE_BYTES_EXCLUSIVE);

        assertThat(validator.validate(maxValidPng).valid()).isTrue();
        assertThat(validator.validate(exactFiveMiBPng).valid()).isFalse();
    }

    @Test
    @DisplayName("Chặn ảnh vượt giới hạn kích thước / tổng số pixel (decompression bomb) ngay từ header trước khi giải mã")
    void rejectsOversizedPixelDimensionsBeforeDecoding() throws Exception {
        byte[] widePngHeader = createMinimalPngHeaderOnly(EvidenceFileValidator.MAX_IMAGE_DIMENSION + 1, 10);
        byte[] highPixelCountPngHeader = createMinimalPngHeaderOnly(6_000, 5_000); // 30M pixels > 25M

        assertThat(validator.validate(widePngHeader).valid()).isFalse();
        assertThat(validator.validate(highPixelCountPngHeader).valid()).isFalse();
    }

    @Test
    @DisplayName("generateStorageKey tạo khóa an toàn chỉ gồm ký tự cho phép, không phụ thuộc tên file client")
    void generatesSafeStorageKey() {
        UUID id = UUID.randomUUID();

        String jpgKey = validator.generateStorageKey(id, ".jpg");
        String pngKey = validator.generateStorageKey(id, ".png");

        assertThat(jpgKey).isEqualTo("ev_" + id + ".jpg").matches("^[a-zA-Z0-9._-]+$");
        assertThat(pngKey).isEqualTo("ev_" + id + ".png").matches("^[a-zA-Z0-9._-]+$");
    }

    @Test
    @DisplayName("Từ chối các định dạng không phải JPEG/PNG (GIF, WebP, BMP, MP4)")
    void rejectsUnsupportedImageAndVideoMagicHeaders() {
        byte[] gif89a = "GIF89a\u0001\u0000\u0001\u0000".getBytes(StandardCharsets.ISO_8859_1);
        byte[] webp = "RIFF\u0024\u0000\u0000\u0000WEBPVP8 ".getBytes(StandardCharsets.ISO_8859_1);
        byte[] bmp = new byte[]{'B', 'M', 0x36, 0x00, 0x00, 0x00, 0x00, 0x00};
        byte[] mp4 = new byte[]{0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'm', 'p', '4', '2'};

        assertThat(validator.validate(gif89a).valid()).isFalse();
        assertThat(validator.validate(webp).valid()).isFalse();
        assertThat(validator.validate(bmp).valid()).isFalse();
        assertThat(validator.validate(mp4).valid()).isFalse();
    }

    @Test
    @DisplayName("Từ chối tệp có magic bytes PNG nhưng thân tệp bị cắt cụt / hỏng")
    void rejectsCorruptedPngWithValidMagicHeader() {
        byte[] truncatedPng = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01};

        assertThat(validator.validate(truncatedPng).valid()).isFalse();
    }

    @Test
    @DisplayName("Từ chối ảnh có chiều rộng hoặc chiều cao bằng 0 hay chiều cao vượt ngưỡng")
    void rejectsZeroOrExcessiveHeightDimensionsInHeader() throws Exception {
        byte[] zeroWidth = createMinimalPngHeaderOnly(0, 100);
        byte[] zeroHeight = createMinimalPngHeaderOnly(100, 0);
        byte[] tallHeader = createMinimalPngHeaderOnly(10, EvidenceFileValidator.MAX_IMAGE_DIMENSION + 1);

        assertThat(validator.validate(zeroWidth).valid()).isFalse();
        assertThat(validator.validate(zeroHeight).valid()).isFalse();
        assertThat(validator.validate(tallHeader).valid()).isFalse();
    }

    @Test
    @DisplayName("Chấp nhận ảnh hợp lệ 1x1 tối thiểu cho cả JPEG và PNG")
    void acceptsMinimalOneByOneImages() throws Exception {
        assertThat(validator.validate(createValidImage("jpg", 1, 1)).valid()).isTrue();
        assertThat(validator.validate(createValidImage("png", 1, 1)).valid()).isTrue();
    }

    @Test
    @DisplayName("Từ chối tệp vượt quá 5 MiB (5_242_881 bytes và 6 MiB)")
    void rejectsFilesAboveFiveMiB() {
        byte[] slightlyOver = new byte[EvidenceFileValidator.MAX_FILE_SIZE_BYTES_EXCLUSIVE + 1];
        slightlyOver[0] = (byte) 0xFF;
        slightlyOver[1] = (byte) 0xD8;
        slightlyOver[2] = (byte) 0xFF;

        byte[] sixMiB = new byte[6 * 1024 * 1024];
        sixMiB[0] = (byte) 0xFF;
        sixMiB[1] = (byte) 0xD8;
        sixMiB[2] = (byte) 0xFF;

        assertThat(validator.validate(slightlyOver).valid()).isFalse();
        assertThat(validator.validate(sixMiB).valid()).isFalse();
    }

    @Test
    @DisplayName("generateStorageKey xử lý an toàn khi evidenceId null hoặc extension lạ (chống path traversal)")
    void generateStorageKeySanitizesNullIdAndUnknownExtension() {
        String keyWithNullId = validator.generateStorageKey(null, ".png");
        String keyWithMaliciousExt = validator.generateStorageKey(UUID.randomUUID(), "../../etc/passwd");

        assertThat(keyWithNullId).startsWith("ev_").endsWith(".png").matches("^[a-zA-Z0-9._-]+$");
        assertThat(keyWithMaliciousExt).startsWith("ev_").endsWith(".jpg").matches("^[a-zA-Z0-9._-]+$");
    }

    public static byte[] createValidImage(String format, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean written = ImageIO.write(image, format, out);
        if (!written) {
            throw new IllegalStateException("Unable to encode test image format: " + format);
        }
        return out.toByteArray();
    }

    /**
     * Inserts a valid PNG ancillary {@code tEXt} chunk right before {@code IEND} so the output is a
     * valid decodable PNG with the exact requested byte length.
     */
    public static byte[] padPngToExactSize(byte[] validPng, int targetSize) throws IOException {
        int iendChunkLength = 12; // 4 len + 4 "IEND" + 4 CRC
        int overhead = 12; // 4 len + 4 "tEXt" + 4 CRC
        int payloadLen = targetSize - validPng.length - overhead;
        if (payloadLen < 0) {
            throw new IllegalArgumentException("Target size too small");
        }
        byte[] payload = new byte[payloadLen];
        if (payloadLen >= 2) {
            payload[0] = 'p';
            payload[1] = 0; // NUL separator for tEXt keyword/value
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(targetSize);
        out.write(validPng, 0, validPng.length - iendChunkLength);
        writePngChunk(out, "tEXt", payload);
        out.write(validPng, validPng.length - iendChunkLength, iendChunkLength);
        return out.toByteArray();
    }

    private static byte[] createMinimalPngHeaderOnly(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(ihdr);
        dos.writeInt(width);
        dos.writeInt(height);
        dos.writeByte(8); // bit depth
        dos.writeByte(2); // color type RGB
        dos.writeByte(0); // compression
        dos.writeByte(0); // filter
        dos.writeByte(0); // interlace
        dos.flush();
        writePngChunk(out, "IHDR", ihdr.toByteArray());
        writePngChunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) throws IOException {
        DataOutputStream dos = new DataOutputStream(out);
        dos.writeInt(data.length);
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        dos.write(typeBytes);
        dos.write(data);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        dos.writeInt((int) crc.getValue());
    }
}
