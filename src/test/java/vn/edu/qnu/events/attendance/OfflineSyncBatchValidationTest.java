package vn.edu.qnu.events.attendance;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.evidence.AttendanceEvidenceRepository;
import vn.edu.qnu.events.evidence.EvidenceFileValidator;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.RegistrationRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class OfflineSyncBatchValidationTest {
    private static final UUID EVENT_ID = UUID.fromString("2f24a531-7c9e-4c69-a071-2ce9db594be7");
    private static final UUID STUDENT_ID = UUID.fromString("8e149c1f-9733-42f8-87a3-2ef6c00a25e4");
    private static final Instant CAPTURED_AT = Instant.parse("2026-12-18T10:30:00Z");
    private static final String VALID_DIGEST = "ab".repeat(32);

    private final EventRepository events = mock(EventRepository.class);
    private final AttendanceAttemptRepository attempts = mock(AttendanceAttemptRepository.class);
    private final EvidenceStoragePort evidenceStorage = mock(EvidenceStoragePort.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final OfflineSyncService service = new OfflineSyncService(
            events, mock(RegistrationRepository.class), mock(AttendanceRepository.class), attempts,
            mock(AttendanceAttemptService.class), mock(QrTokenService.class), new GpsVerificationService(),
            mock(AttendanceEvidenceRepository.class), new EvidenceFileValidator(), evidenceStorage,
            mock(AuditService.class), Clock.systemUTC(), mock(EntityManager.class),
            transactions, 24, 20, 300
    );

    @BeforeEach
    void authenticateStudent() {
        authenticate("STUDENT");
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"\t ", "\r\n"})
    void rejectsMissingBatchKeyBeforeProcessing(String key) {
        ApiException failure = call(key, new OfflineSyncBatchRequest(List.of(validItem("one"))));

        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(failure).hasMessageContaining("Idempotency-Key");
        assertNoBatchSideEffects();
    }

    @Test
    void rejectsBatchKeyOneCharacterAboveLimit() {
        ApiException failure = call("k".repeat(101), new OfflineSyncBatchRequest(List.of(validItem("one"))));

        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(failure).hasMessageContaining("100");
        assertNoBatchSideEffects();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidRequests")
    void reportsTheInvalidFieldBeforeProcessing(String scenario, OfflineSyncBatchRequest request, String field) {
        ApiException failure = call("valid-batch-key", request);

        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(failure.getDetails().get("fields")).isInstanceOfSatisfying(Map.class,
                errors -> assertThat(errors.keySet()).containsExactly(field));
        assertNoBatchSideEffects();
    }

    @Test
    void returnsAllInvalidFieldsInTheCorrectItem() {
        var invalid = item(null, "bad-digest", "SCAN", null);
        ApiException failure = call("valid-batch-key",
                new OfflineSyncBatchRequest(List.of(validItem("valid-first"), invalid)));

        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(failure.getDetails().get("fields")).isInstanceOfSatisfying(Map.class,
                errors -> assertThat(errors.keySet()).containsExactlyInAnyOrder(
                        "items[1].clientAttemptId", "items[1].payloadSha256",
                        "items[1].method", "items[1].capturedAt"));
        assertNoBatchSideEffects();
    }

    @Test
    void reportsMissingEventAfterAcceptingMaximumBatchAndKeyLengths() {
        List<OfflineSyncItemRequest> items = IntStream.range(0, 20)
                .mapToObj(index -> validItem(index + "-".repeat(98)))
                .toList();
        ApiException failure = call("k".repeat(100), new OfflineSyncBatchRequest(items));

        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        verify(events).findById(EVENT_ID);
        verifyNoInteractions(attempts, evidenceStorage, transactions);
    }

    @Test
    void acceptsSupportedMethodAndDigestCaseBeforeEventLookup() {
        List<OfflineSyncItemRequest> items = List.of(
                item("qr", "AB".repeat(32), " offline_qr ", CAPTURED_AT),
                item("gps", VALID_DIGEST, "Offline_Gps", CAPTURED_AT),
                item("image", VALID_DIGEST, "evidence", CAPTURED_AT)
        );
        ApiException failure = call("valid-batch-key", new OfflineSyncBatchRequest(items));

        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        verify(events).findById(EVENT_ID);
        verifyNoInteractions(attempts, evidenceStorage, transactions);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLASS_REPRESENTATIVE", "CVHT", "SYSTEM_ADMIN"})
    void nonStudentsAreRejectedBeforeValidationOrWrites(String role) {
        authenticate(role);

        assertThat(call(null, null).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        assertNoBatchSideEffects();
    }

    @Test
    void unauthenticatedRequestsCannotReachValidation() {
        SecurityContextHolder.clearContext();

        assertThat(call(null, null).getErrorCode()).isEqualTo(ErrorCode.UNAUTHENTICATED);
        assertNoBatchSideEffects();
    }

    private static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of("missing body", null, "items"),
                Arguments.of("missing item list", new OfflineSyncBatchRequest(null), "items"),
                Arguments.of("empty item list", new OfflineSyncBatchRequest(List.of()), "items"),
                Arguments.of("21 items exceed batch capacity", new OfflineSyncBatchRequest(
                        IntStream.range(0, 21).mapToObj(i -> validItem("attempt-" + i)).toList()), "items"),
                Arguments.of("null second item",
                        new OfflineSyncBatchRequest(Arrays.asList(validItem("first"), null)), "items[1]"),
                Arguments.of("duplicate IDs after trimming",
                        new OfflineSyncBatchRequest(List.of(validItem("first"), validItem(" first "))),
                        "items[1].clientAttemptId"),
                invalidItem("missing attempt ID", item(null, VALID_DIGEST, "OFFLINE_QR", CAPTURED_AT), "clientAttemptId"),
                invalidItem("attempt ID above 100 characters",
                        item("a".repeat(101), VALID_DIGEST, "OFFLINE_QR", CAPTURED_AT), "clientAttemptId"),
                invalidItem("missing method", item("one", VALID_DIGEST, null, CAPTURED_AT), "method"),
                invalidItem("online method is unsupported in offline batch",
                        item("one", VALID_DIGEST, "DYNAMIC_QR", CAPTURED_AT), "method"),
                invalidItem("missing captured time", item("one", VALID_DIGEST, "OFFLINE_QR", null), "capturedAt"),
                invalidItem("missing hash", item("one", null, "OFFLINE_QR", CAPTURED_AT), "payloadSha256"),
                invalidItem("63-digit hash",
                        item("one", "a".repeat(63), "OFFLINE_QR", CAPTURED_AT), "payloadSha256"),
                invalidItem("65-digit hash",
                        item("one", "a".repeat(65), "OFFLINE_QR", CAPTURED_AT), "payloadSha256"),
                invalidItem("non-hex digit inside an otherwise correctly sized hash",
                        item("one", "a".repeat(63) + "g", "OFFLINE_QR", CAPTURED_AT), "payloadSha256")
        );
    }

    private static Arguments invalidItem(String scenario, OfflineSyncItemRequest item, String field) {
        return Arguments.of(scenario, new OfflineSyncBatchRequest(List.of(item)), "items[0]." + field);
    }

    private static OfflineSyncItemRequest validItem(String id) {
        return item(id, VALID_DIGEST, "OFFLINE_QR", CAPTURED_AT);
    }

    private static OfflineSyncItemRequest item(String id, String hash, String method, Instant capturedAt) {
        return new OfflineSyncItemRequest(id, hash, method, capturedAt, "fixture-token", null, null, null);
    }

    private static void authenticate(String role) {
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                STUDENT_ID.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private ApiException call(String key, OfflineSyncBatchRequest request) {
        return catchThrowableOfType(
                () -> service.syncBatch(EVENT_ID, key, request, Map.of(), "unit-test"), ApiException.class);
    }

    private void assertNoBatchSideEffects() {
        verifyNoInteractions(events, attempts, evidenceStorage, transactions);
    }
}
