package vn.edu.qnu.events.attendance;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import vn.edu.qnu.events.common.ErrorCode;

import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class OfflineQrEpochBoundaryTest {
    private static final UUID EVENT_ID = UUID.fromString("2f24a531-7c9e-4c69-a071-2ce9db594be7");
    private static final Instant BASE = Instant.parse("2026-12-18T10:30:00Z");
    private final QrTokenService tokens = new QrTokenService("test-fixture-not-a-production-secret-123456");

    @ParameterizedTest(name = "{0}")
    @MethodSource("windowCases")
    void checksIssuedQrAgainstTheOfflineWindow(
            String scenario,
            int rotationSeconds,
            int graceSeconds,
            Instant issuedAt,
            Instant opensAt,
            Instant closesAt,
            Instant serverNow,
            ErrorCode expectedError
    ) {
        String token = tokens.issue(EVENT_ID, issuedAt, rotationSeconds);
        var result = tokens.verifyForOfflineSync(
                token, EVENT_ID, opensAt, closesAt, serverNow, rotationSeconds, graceSeconds);

        assertThat(result.isValid()).isEqualTo(expectedError == null);
        assertThat(result.errorCode()).isEqualTo(expectedError);
        if (expectedError == null) {
            assertThat(result.epoch())
                    .isEqualTo(Math.floorDiv(issuedAt.getEpochSecond(), tokens.resolveEpochSeconds(rotationSeconds)));
        } else {
            assertThat(result.epoch()).isNull();
        }
    }

    private static Stream<Arguments> windowCases() {
        return Stream.of(
                row("opening at an epoch boundary", 10, 3, 0, 0, 20, 20, null),
                row("closing at an epoch boundary", 10, 3, 20, 0, 20, 20, null),
                row("first second of epoch after closing", 10, 3, 30, 0, 29, 60, ErrorCode.QR_EXPIRED),
                row("last second of epoch before opening", 10, 3, 9, 10, 30, 40, ErrorCode.QR_EXPIRED),
                row("opening partway through the first eligible epoch", 10, 3, 7, 7, 26, 30, null),
                row("closing partway through the last eligible epoch", 10, 3, 26, 7, 26, 30, null),
                row("open and close in the same epoch", 10, 3, 3, 2, 4, 11, null),
                row("equal opening and closing at a valid timestamp", 10, 3, 10, 10, 10, 11, null),
                row("missing opening timestamp", 10, 3, 10, null, 20, 30, ErrorCode.QR_EXPIRED),
                row("missing closing timestamp", 10, 3, 10, 0, null, 30, ErrorCode.QR_EXPIRED),
                row("reversed attendance window inside one epoch", 10, 3, 5, 8, 4, 30, ErrorCode.QR_EXPIRED),
                row("future epoch inside an otherwise valid window", 10, 3, 20, 0, 30, 19, ErrorCode.QR_FROM_FUTURE),
                row("current epoch accepted immediately after rotation", 10, 3, 20, 0, 30, 20, null),
                row("no grace rejects previous opening epoch", 10, 0, 9, 10, 30, 10, ErrorCode.QR_EXPIRED),
                row("maximum online grace still excludes pre-opening epoch", 10, 10, 9, 10, 30, 10, ErrorCode.QR_EXPIRED),
                row("minimum rotation keeps the closing epoch", 5, 0, 15, 3, 15, 15, null),
                row("minimum rotation rejects the next epoch", 5, 0, 20, 3, 15, 30, ErrorCode.QR_EXPIRED),
                row("maximum rotation keeps the final epoch", 120, 10, 119, 1, 119, 120, null),
                row("maximum rotation rejects the next epoch", 120, 10, 120, 1, 119, 240, ErrorCode.QR_EXPIRED),
                row("invalid low rotation uses configured epoch length", 4, 3, 10, 10, 19, 50, null),
                row("invalid high rotation uses configured epoch length", 121, 3, 20, 10, 19, 50, ErrorCode.QR_EXPIRED),
                row("narrow window with immediate sync after capture", 5, 3, 1, 1, 2, 1, null)
        );
    }

    private static Arguments row(String name, int rotation, int grace,
                                 int issuedOffset, Integer openOffset, Integer closeOffset, int nowOffset,
                                 ErrorCode expectedError) {
        Instant open = openOffset == null ? null : BASE.plusSeconds(openOffset);
        Instant close = closeOffset == null ? null : BASE.plusSeconds(closeOffset);
        return Arguments.of(name, rotation, grace, BASE.plusSeconds(issuedOffset), open, close,
                BASE.plusSeconds(nowOffset), expectedError);
    }
}
