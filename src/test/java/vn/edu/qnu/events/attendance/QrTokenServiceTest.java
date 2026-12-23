package vn.edu.qnu.events.attendance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QrTokenServiceTest {

    private QrTokenService qrTokenService;
    private final UUID eventId = UUID.randomUUID();
    private final int rotationSeconds = 10;
    private final int graceSeconds = 3;

    @BeforeEach
    void setUp() {
        qrTokenService = new QrTokenService("test-secret-key-at-least-32-chars-long-1234567890!");
    }

    @Test
    @DisplayName("1. Issue token định dạng đúng: qr1.<eventId>.<epoch>.<sig>")
    void issueTokenFormat() {
        Instant now = Instant.ofEpochSecond(1005); // epoch = 100
        String token = qrTokenService.issue(eventId, now, rotationSeconds);

        assertThat(token).startsWith("qr1." + eventId + ".100.");
        String[] parts = token.split("\\.");
        assertThat(parts).hasSize(4);
    }

    @Test
    @DisplayName("2. Verify thành công khi token thuộc epoch hiện tại")
    void verifyCurrentEpochSuccess() {
        Instant now = Instant.ofEpochSecond(1005);
        String token = qrTokenService.issue(eventId, now, rotationSeconds);

        var result = qrTokenService.verify(token, eventId, now, rotationSeconds, graceSeconds);
        assertThat(result.isValid()).isTrue();
        assertThat(result.epoch()).isEqualTo(100L);
    }

    @Test
    @DisplayName("3. Verify thành công khi token thuộc epoch trước nhưng vẫn trong grace (3s)")
    void verifyPreviousEpochWithinGraceSuccess() {
        Instant tokenTime = Instant.ofEpochSecond(1009); // epoch = 100
        String token = qrTokenService.issue(eventId, tokenTime, rotationSeconds);

        // Giờ hiện tại là 1012s -> epoch 101, trôi qua 2s (<= 3s grace)
        Instant verifyTime = Instant.ofEpochSecond(1012);
        var result = qrTokenService.verify(token, eventId, verifyTime, rotationSeconds, graceSeconds);

        assertThat(result.isValid()).isTrue();
        assertThat(result.epoch()).isEqualTo(100L);
    }

    @Test
    @DisplayName("4. Verify thất bại khi token thuộc epoch trước nhưng đã quá grace (3s) -> QR_EXPIRED")
    void verifyPreviousEpochPastGraceFails() {
        Instant tokenTime = Instant.ofEpochSecond(1009); // epoch = 100
        String token = qrTokenService.issue(eventId, tokenTime, rotationSeconds);

        // Giờ hiện tại là 1014s -> epoch 101, trôi qua 4s (> 3s grace)
        Instant verifyTime = Instant.ofEpochSecond(1014);
        var result = qrTokenService.verify(token, eventId, verifyTime, rotationSeconds, graceSeconds);

        assertThat(result.isValid()).isFalse();
        assertThat(result.errorCode()).isEqualTo(ErrorCode.QR_EXPIRED);
    }

    @Test
    @DisplayName("5. Token từ tương lai -> QR_FROM_FUTURE")
    void verifyFutureTokenFails() {
        Instant tokenTime = Instant.ofEpochSecond(1050); // epoch = 105
        String token = qrTokenService.issue(eventId, tokenTime, rotationSeconds);

        Instant verifyTime = Instant.ofEpochSecond(1000); // epoch = 100
        var result = qrTokenService.verify(token, eventId, verifyTime, rotationSeconds, graceSeconds);

        assertThat(result.isValid()).isFalse();
        assertThat(result.errorCode()).isEqualTo(ErrorCode.QR_FROM_FUTURE);
    }

    @Test
    @DisplayName("6. Chữ ký bị giả mạo / sửa đổi -> QR_BAD_SIGNATURE")
    void verifyTamperedSignatureFails() {
        Instant now = Instant.ofEpochSecond(1005);
        String token = qrTokenService.issue(eventId, now, rotationSeconds);
        String tamperedToken = token.substring(0, token.length() - 2) + "xx";

        var result = qrTokenService.verify(tamperedToken, eventId, now, rotationSeconds, graceSeconds);
        assertThat(result.isValid()).isFalse();
        assertThat(result.errorCode()).isEqualTo(ErrorCode.QR_BAD_SIGNATURE);
    }

    @Test
    @DisplayName("7. Sai event ID -> QR_WRONG_EVENT")
    void verifyWrongEventFails() {
        Instant now = Instant.ofEpochSecond(1005);
        String token = qrTokenService.issue(eventId, now, rotationSeconds);

        UUID anotherEventId = UUID.randomUUID();
        var result = qrTokenService.verify(token, anotherEventId, now, rotationSeconds, graceSeconds);

        assertThat(result.isValid()).isFalse();
        assertThat(result.errorCode()).isEqualTo(ErrorCode.QR_WRONG_EVENT);
    }

    @Test
    @DisplayName("8. Token sai định dạng / rỗng -> QR_MALFORMED")
    void verifyMalformedTokenFails() {
        Instant now = Instant.ofEpochSecond(1005);

        assertThat(qrTokenService.verify("", eventId, now, rotationSeconds, graceSeconds).errorCode())
                .isEqualTo(ErrorCode.QR_MALFORMED);
        assertThat(qrTokenService.verify("invalid.token", eventId, now, rotationSeconds, graceSeconds).errorCode())
                .isEqualTo(ErrorCode.QR_MALFORMED);
        assertThat(qrTokenService.verify("qr2." + eventId + ".100.sig", eventId, now, rotationSeconds, graceSeconds).errorCode())
                .isEqualTo(ErrorCode.QR_MALFORMED);
        assertThat(qrTokenService.verify("qr1.not-a-uuid.100.sig", eventId, now, rotationSeconds, graceSeconds).errorCode())
                .isEqualTo(ErrorCode.QR_MALFORMED);
        assertThat(qrTokenService.verify("qr1." + eventId + ".not-a-number.sig", eventId, now, rotationSeconds, graceSeconds).errorCode())
                .isEqualTo(ErrorCode.QR_MALFORMED);
    }

    @Test
    @DisplayName("9. Token khai event khác nhưng chữ ký giả -> QR_BAD_SIGNATURE trước khi xét event")
    void forgedWrongEventTokenFailsSignatureValidation() {
        Instant now = Instant.ofEpochSecond(1005);
        UUID anotherEventId = UUID.randomUUID();
        String forgedToken = "qr1." + anotherEventId + ".100.forged-signature";

        var result = qrTokenService.verify(forgedToken, eventId, now, rotationSeconds, graceSeconds);

        assertThat(result.isValid()).isFalse();
        assertThat(result.errorCode()).isEqualTo(ErrorCode.QR_BAD_SIGNATURE);
    }

    @Test
    @DisplayName("10. Fingerprint audit là 8 ký tự hex và không chứa token gốc")
    void tokenFingerprintIsShortSha256Prefix() {
        String token = qrTokenService.issue(eventId, Instant.ofEpochSecond(1005), rotationSeconds);

        String fingerprint = qrTokenService.fingerprint(token);

        assertThat(fingerprint).matches("[0-9a-f]{8}");
        assertThat(token).doesNotContain(fingerprint);
    }

    @Test
    @DisplayName("11. Secret ngắn hơn 32 byte bị từ chối")
    void shortSigningSecretIsRejected() {
        assertThatThrownBy(() -> new QrTokenService("too-short"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32 byte");
    }

    @Test
    @DisplayName("12. Token có dấu chấm thừa ở cuối -> QR_MALFORMED (BUG-08)")
    void tokenWithTrailingDotIsMalformed() {
        Instant now = Instant.ofEpochSecond(1005);
        String validToken = qrTokenService.issue(eventId, now, rotationSeconds);

        var result = qrTokenService.verify(validToken + ".", eventId, now, rotationSeconds, graceSeconds);
        assertThat(result.isValid()).isFalse();
        assertThat(result.errorCode()).isEqualTo(ErrorCode.QR_MALFORMED);
    }

    @Test
    @DisplayName("13. Khi graceSeconds = 0, token epoch trước bị từ chối ngay tại giây đầu tiên của epoch mới (BUG-08)")
    void zeroGraceRejectsPreviousEpochImmediately() {
        Instant tokenTime = Instant.ofEpochSecond(1009); // epoch = 100
        String token = qrTokenService.issue(eventId, tokenTime, rotationSeconds);

        // Giây 1010 là giây thứ 0 của epoch 101; grace = 0 phải từ chối
        Instant verifyTime = Instant.ofEpochSecond(1010);
        var result = qrTokenService.verify(token, eventId, verifyTime, rotationSeconds, 0);

        assertThat(result.isValid()).isFalse();
        assertThat(result.errorCode()).isEqualTo(ErrorCode.QR_EXPIRED);
    }

    @Test
    @DisplayName("14. Đọc cấu hình app.qr.epoch-seconds và grace-period-seconds & fallback khi vượt biên (QE-42)")
    void usesConfiguredEpochAndGraceSecondsWithSafeFallback() {
        QrTokenService custom = new QrTokenService(
                "test-secret-key-at-least-32-chars-long-1234567890!", 15, 5
        );
        assertThat(custom.getDefaultEpochSeconds()).isEqualTo(15);
        assertThat(custom.getDefaultGraceSeconds()).isEqualTo(5);
        assertThat(custom.resolveEpochSeconds(0)).isEqualTo(15);
        assertThat(custom.resolveGraceSeconds(-1)).isEqualTo(5);

        // Epoch 15s: t = 150 -> epoch 10; t = 170 -> epoch 11, 5s into epoch -> hợp lệ với grace = 5s
        String token = custom.issue(eventId, Instant.ofEpochSecond(150));
        assertThat(custom.verify(token, eventId, Instant.ofEpochSecond(170)).isValid()).isTrue();
        assertThat(custom.verify(token, eventId, Instant.ofEpochSecond(171)).errorCode())
                .isEqualTo(ErrorCode.QR_EXPIRED);

        QrTokenService outOfRange = new QrTokenService(
                "test-secret-key-at-least-32-chars-long-1234567890!", 999, 99
        );
        assertThat(outOfRange.getDefaultEpochSeconds()).isEqualTo(QrTokenService.DEFAULT_EPOCH_SECONDS);
        assertThat(outOfRange.getDefaultGraceSeconds()).isEqualTo(QrTokenService.DEFAULT_GRACE_SECONDS);
    }

    @Test
    @DisplayName("15. Environment prod fail-fast khi thiếu QR_SIGNING_SECRET; dev tự sinh secret và giữ config epoch/grace")
    void environmentConstructorFailsFastInProdAndUsesConfigInDev() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThatThrownBy(() -> new QrTokenService("", 12, 4, prodEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 byte");

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        QrTokenService devService = new QrTokenService("", 12, 4, devEnv);
        assertThat(devService.getDefaultEpochSeconds()).isEqualTo(12);
        assertThat(devService.getDefaultGraceSeconds()).isEqualTo(4);
        String token = devService.issue(eventId, Instant.ofEpochSecond(120));
        assertThat(devService.verify(token, eventId, Instant.ofEpochSecond(136)).isValid()).isTrue();
    }

    @Test
    @DisplayName("16. resolveEpochSeconds / resolveGraceSeconds fallback về config khi giá trị event vượt biên")
    void resolveEpochAndGraceFallBackForInvalidEventValues() {
        QrTokenService service = new QrTokenService(
                "test-secret-key-at-least-32-chars-long-1234567890!", 20, 4
        );

        assertThat(service.resolveEpochSeconds(4)).isEqualTo(20);
        assertThat(service.resolveEpochSeconds(121)).isEqualTo(20);
        assertThat(service.resolveEpochSeconds(30)).isEqualTo(30);

        assertThat(service.resolveGraceSeconds(-1)).isEqualTo(4);
        assertThat(service.resolveGraceSeconds(11)).isEqualTo(4);
        assertThat(service.resolveGraceSeconds(0)).isEqualTo(0);
    }

    @Test
    @DisplayName("17. issue/verify overload dùng config mặc định xử lý đúng chuyển tiếp epoch")
    void defaultOverloadRespectsConfiguredEpochBoundary() {
        QrTokenService service = new QrTokenService(
                "test-secret-key-at-least-32-chars-long-1234567890!", 10, 2
        );
        // epoch 100: [1000..1009], epoch 101: [1010..1019], grace=2 -> hợp lệ tới giây 1012, hết hạn tại 1013
        String token = service.issue(eventId, Instant.ofEpochSecond(1009));
        assertThat(service.verify(token, eventId, Instant.ofEpochSecond(1012)).isValid()).isTrue();
        assertThat(service.verify(token, eventId, Instant.ofEpochSecond(1013)).errorCode())
                .isEqualTo(ErrorCode.QR_EXPIRED);
    }

    @Test
    @DisplayName("18. verifyForOfflineSync chấp nhận token ký trong khung điểm danh kể cả khi đồng bộ muộn trong 24h (QE-33)")
    void verifyForOfflineSyncAcceptsTokenIssuedWithinAttendanceWindow() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        Instant issuedAt = Instant.parse("2026-12-10T09:15:05Z");
        String token = qrTokenService.issue(eventId, issuedAt, rotationSeconds);

        // Đồng bộ ngay trong khung điểm danh
        var inWindow = qrTokenService.verifyForOfflineSync(
                token, eventId, openAt, closeAt, Instant.parse("2026-12-10T09:40:00Z"), rotationSeconds, graceSeconds
        );
        assertThat(inWindow.isValid()).isTrue();
        assertThat(inWindow.epoch()).isEqualTo(issuedAt.getEpochSecond() / rotationSeconds);

        // Đồng bộ muộn 10 giờ sau khi đóng điểm danh (trong cửa sổ 24h)
        var lateSync = qrTokenService.verifyForOfflineSync(
                token, eventId, openAt, closeAt, Instant.parse("2026-12-10T20:00:00Z"), rotationSeconds, graceSeconds
        );
        assertThat(lateSync.isValid()).isTrue();
    }

    @Test
    @DisplayName("19. verifyForOfflineSync chặn token tương lai, trước giờ mở, sau giờ đóng, sai chữ ký và sai sự kiện (QE-33)")
    void verifyForOfflineSyncRejectsFutureOutOfWindowTamperedAndWrongEventTokens() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        Instant serverNow = Instant.parse("2026-12-10T09:00:00Z");

        String futureToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T09:30:00Z"), rotationSeconds);
        assertThat(qrTokenService.verifyForOfflineSync(
                futureToken, eventId, openAt, closeAt, serverNow, rotationSeconds, graceSeconds
        ).errorCode()).isEqualTo(ErrorCode.QR_FROM_FUTURE);

        String beforeOpenToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T07:50:00Z"), rotationSeconds);
        assertThat(qrTokenService.verifyForOfflineSync(
                beforeOpenToken, eventId, openAt, closeAt, serverNow, rotationSeconds, graceSeconds
        ).errorCode()).isEqualTo(ErrorCode.QR_EXPIRED);

        String afterCloseToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T10:05:00Z"), rotationSeconds);
        assertThat(qrTokenService.verifyForOfflineSync(
                afterCloseToken, eventId, openAt, closeAt, Instant.parse("2026-12-10T11:00:00Z"), rotationSeconds, graceSeconds
        ).errorCode()).isEqualTo(ErrorCode.QR_EXPIRED);

        String validToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T08:30:00Z"), rotationSeconds);
        String tampered = validToken.substring(0, validToken.length() - 2) + "zz";
        assertThat(qrTokenService.verifyForOfflineSync(
                tampered, eventId, openAt, closeAt, serverNow, rotationSeconds, graceSeconds
        ).errorCode()).isEqualTo(ErrorCode.QR_BAD_SIGNATURE);

        assertThat(qrTokenService.verifyForOfflineSync(
                validToken, UUID.randomUUID(), openAt, closeAt, serverNow, rotationSeconds, graceSeconds
        ).errorCode()).isEqualTo(ErrorCode.QR_WRONG_EVENT);
    }

    @Test
    @DisplayName("20. verifyForOfflineSync chặn token epoch ngay trước giờ mở dù grace 3s tràn qua attendanceOpenAt (QE-76 / A-QE76-01)")
    void verifyForOfflineSyncRejectsPreOpenEpochEvenWhenGraceOverlapsOpenAt() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        Instant serverNow = Instant.parse("2026-12-10T09:00:00Z");

        // Epoch ngay trước openAt (07:59:50..07:59:59); grace 3s kéo dài tới 08:00:03 nhưng máy chiếu không bao giờ phát trước 08:00:00
        String preOpenToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T07:59:59Z"), rotationSeconds);
        assertThat(qrTokenService.verifyForOfflineSync(
                preOpenToken, eventId, openAt, closeAt, serverNow, rotationSeconds, graceSeconds
        ).errorCode()).isEqualTo(ErrorCode.QR_EXPIRED);

        // Đúng biên openAt và đúng biên closeAt phải hợp lệ
        String atOpenToken = qrTokenService.issue(eventId, openAt, rotationSeconds);
        assertThat(qrTokenService.verifyForOfflineSync(
                atOpenToken, eventId, openAt, closeAt, serverNow, rotationSeconds, graceSeconds
        ).isValid()).isTrue();

        String atCloseToken = qrTokenService.issue(eventId, closeAt, rotationSeconds);
        assertThat(qrTokenService.verifyForOfflineSync(
                atCloseToken, eventId, openAt, closeAt, Instant.parse("2026-12-10T10:30:00Z"), rotationSeconds, graceSeconds
        ).isValid()).isTrue();

        // Epoch ngay sau closeAt (10:00:10) phải bị từ chối QR_EXPIRED
        String postCloseToken = qrTokenService.issue(eventId, closeAt.plusSeconds(rotationSeconds), rotationSeconds);
        assertThat(qrTokenService.verifyForOfflineSync(
                postCloseToken, eventId, openAt, closeAt, Instant.parse("2026-12-10T10:30:00Z"), rotationSeconds, graceSeconds
        ).errorCode()).isEqualTo(ErrorCode.QR_EXPIRED);
    }

    @Test
    @DisplayName("21. verifyForOfflineSync chặn epoch âm và chặn token tương lai +1 epoch chống Prefetch (QE-76)")
    void verifyForOfflineSyncRejectsNegativeEpochAndNextEpochPrefetch() {
        Instant openAt = Instant.parse("2026-12-10T08:00:00Z");
        Instant closeAt = Instant.parse("2026-12-10T10:00:00Z");
        Instant serverNow = Instant.parse("2026-12-10T08:30:05Z");

        String nextEpochToken = qrTokenService.issue(eventId, Instant.parse("2026-12-10T08:30:10Z"), rotationSeconds);
        assertThat(qrTokenService.verifyForOfflineSync(
                nextEpochToken, eventId, openAt, closeAt, serverNow, rotationSeconds, graceSeconds
        ).errorCode()).isEqualTo(ErrorCode.QR_FROM_FUTURE);

        // issue với Instant âm để sinh chữ ký hợp lệ cho epoch âm -> phải bị chặn QR_MALFORMED
        String negativeEpochToken = qrTokenService.issue(eventId, Instant.ofEpochSecond(-10), rotationSeconds);
        assertThat(qrTokenService.verifyForOfflineSync(
                negativeEpochToken, eventId, openAt, closeAt, serverNow, rotationSeconds, graceSeconds
        ).errorCode()).isEqualTo(ErrorCode.QR_MALFORMED);
    }

    @Test
    @DisplayName("22. Từ chối placeholder secret >= 32 byte ở cả prod và dev mà không lộ secret (SEC3-02 / QE-217)")
    void rejectsPlaceholderSigningSecretWithoutLeakingValue() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");

        String placeholder = "REPLACE_WITH_AT_LEAST_32_BYTE_RANDOM_SECRET";
        assertThatThrownBy(() -> new QrTokenService(placeholder))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("placeholder")
                .hasMessageNotContaining(placeholder);
        assertThatThrownBy(() -> new QrTokenService(placeholder, 10, 3, prodEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("placeholder")
                .hasMessageNotContaining(placeholder);
        assertThatThrownBy(() -> new QrTokenService("CHANGE_ME_123456789012345678901234567890", 10, 3, devEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("placeholder");
    }
}

