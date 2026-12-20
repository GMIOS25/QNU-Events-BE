package vn.edu.qnu.events.attendance;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import vn.edu.qnu.events.evidence.EvidenceFileValidator;
import vn.edu.qnu.events.evidence.EvidenceFileValidatorTest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class OfflinePayloadContractTest {
    private static final UUID EVENT_ID = UUID.fromString("2f24a531-7c9e-4c69-a071-2ce9db594be7");
    private static final Instant CAPTURED_AT = Instant.parse("2026-12-18T10:30:00Z");

    @ParameterizedTest(name = "{0}")
    @MethodSource("gpsWireCases")
    void gpsHashMatchesTheCanonicalWireFields(
            String scenario, double latitude, double longitude, double accuracy, Instant capturedAt, String canonicalFields
    ) throws NoSuchAlgorithmException {
        String canonical = "OFFLINE_GPS|" + EVENT_ID + "|" + canonicalFields;

        assertThat(OfflineSyncService.computeGpsPayloadSha256(EVENT_ID, latitude, longitude, accuracy, capturedAt))
                .isEqualTo(sha256(canonical.getBytes(StandardCharsets.UTF_8)));
    }

    private static Stream<Arguments> gpsWireCases() {
        return Stream.of(
                Arguments.of("negative zero is serialized as unsigned zero",
                        -0.0, 0.0, -0.0, CAPTURED_AT, "0.000000|0.000000|0.00|1797589800000"),
                Arguments.of("southern and eastern extrema",
                        -90, 180, 12, CAPTURED_AT, "-90.000000|180.000000|12.00|1797589800000"),
                Arguments.of("northern and western extrema",
                        90, -180, 100, CAPTURED_AT, "90.000000|-180.000000|100.00|1797589800000"),
                Arguments.of("trailing sub-microdegree digits below zero",
                        -0.0000004, 109, 5, CAPTURED_AT, "0.000000|109.000000|5.00|1797589800000"),
                Arguments.of("trailing sub-microdegree digits above zero",
                        13, 0.0000004, 1, CAPTURED_AT, "13.000000|0.000000|1.00|1797589800000"),
                Arguments.of("mixed coordinate signs and exact half-unit accuracy",
                        13.1234567, -109.7654321, 8.125, CAPTURED_AT, "13.123457|-109.765432|8.13|1797589800000"),
                Arguments.of("GPS binary rounding and millisecond precision",
                        13, 109, 1.005, CAPTURED_AT.plusMillis(27), "13.000000|109.000000|1.00|1797589800027"),
                Arguments.of("negative epoch keeps millisecond precision",
                        13, 109, 12.5, Instant.EPOCH.minusMillis(1), "13.000000|109.000000|12.50|-1"),
                Arguments.of("coordinates roll over at the decimal boundary",
                        12.9999999, -0.9999999, 9.999, CAPTURED_AT, "13.000000|-1.000000|10.00|1797589800000")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("gpsRadiusCases")
    void gpsVerificationComparesRawDistanceAndAccuracyIndependently(
            String scenario, int radius, double metersNorth, double accuracy, boolean withinRadius, boolean suspicious
    ) {
        double latitude = Math.toDegrees(metersNorth / GpsVerificationService.EARTH_RADIUS_METERS);
        var result = new GpsVerificationService().verify(new GpsCheckInRequest(latitude, 0.0, accuracy),
                0.0, 0.0, radius);

        assertThat(result.distanceMeters()).isCloseTo(metersNorth, offset(0.000001));
        assertThat(result.allowedRadiusMeters()).isEqualTo(radius);
        assertThat(result.isWithinRadius()).isEqualTo(withinRadius);
        assertThat(result.isSuspicious()).isEqualTo(suspicious);
        assertThat(result.suspiciousReason()).isEqualTo(
                suspicious ? GpsVerificationService.SUSPICIOUS_REASON_LOW_ACCURACY : null);
    }

    private static Stream<Arguments> gpsRadiusCases() {
        return Stream.of(
                Arguments.of("minimum radius, just inside", 10, 9.999, 99.999, true, false),
                Arguments.of("minimum radius, just outside", 10, 10.001, 100.0, false, false),
                Arguments.of("normal radius, just inside with low accuracy", 50, 49.999, 100.001, true, true),
                Arguments.of("normal radius, just outside with low accuracy", 50, 50.001, 100.001, false, true),
                Arguments.of("maximum radius, just inside", 500, 499.999, 0.0, true, false),
                Arguments.of("maximum radius, just outside", 500, 500.001, 99.0, false, false),
                Arguments.of("same spot, low accuracy", 50, 0.0, 250.0, true, true),
                Arguments.of("same spot, exact accuracy threshold", 50, 0.0, 100.0, true, false)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("evidenceImages")
    void validatesEvidenceFormatAndHashesUnmodifiedBytes(
            String scenario, String format, int width, int height, String mime, String extension
    ) throws IOException, NoSuchAlgorithmException {
        byte[] original = EvidenceFileValidatorTest.createValidImage(format, width, height);
        byte[] snapshot = original.clone();

        var result = new EvidenceFileValidator().validate(original);

        assertThat(result.valid()).isTrue();
        assertThat(result.mimeType()).isEqualTo(mime);
        assertThat(result.extension()).isEqualTo(extension);
        assertThat(result.fileSizeBytes()).isEqualTo(snapshot.length);
        assertThat(result.failureReason()).isNull();
        assertThat(original).containsExactly(snapshot);
        assertThat(OfflineSyncService.computeEvidencePayloadSha256(original)).isEqualTo(sha256(snapshot));
    }

    private static Stream<Arguments> evidenceImages() {
        return Stream.of(
                Arguments.of("portrait JPEG from camera", "jpeg", 14, 31, "image/jpeg", ".jpg"),
                Arguments.of("landscape JPEG from camera", "jpeg", 41, 12, "image/jpeg", ".jpg"),
                Arguments.of("portrait PNG from screenshot", "png", 14, 31, "image/png", ".png"),
                Arguments.of("landscape PNG from screenshot", "png", 41, 12, "image/png", ".png"),
                Arguments.of("wide PNG at the maximum permitted width", "png", 10_000, 1, "image/png", ".png"),
                Arguments.of("tall JPEG at the maximum permitted height", "jpeg", 1, 10_000, "image/jpeg", ".jpg")
        );
    }

    private static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
