package vn.edu.qnu.events.attendance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.event.AttendanceMethod;
import vn.edu.qnu.events.event.Event;
import vn.edu.qnu.events.event.EventRepository;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.evidence.AttendanceEvidence;
import vn.edu.qnu.events.evidence.AttendanceEvidenceRepository;
import vn.edu.qnu.events.evidence.EvidenceFileValidator;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;
import vn.edu.qnu.events.registration.RegistrationRepository;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Engine đồng bộ điểm danh ngoại tuyến theo mô hình Student Store-and-Forward 24h (UC019 / QE-33 / D-6).
 *
 * <p>Nguyên tắc bảo mật và nhất quán bắt buộc:
 * <ul>
 *   <li>Server-authoritative (R9): xác thực lại danh tính từ JWT, đăng ký {@code REGISTERED}, cấu hình sự kiện,
 *       cờ {@code events.allow_offline_sync}, cửa sổ 24 giờ sau {@code attendance_close_at}, chữ ký HMAC QR động
 *       và khoảng cách Haversine GPS hoàn toàn trên máy chủ; không tin đồng hồ client.</li>
 *   <li>Idempotent cấp từng mục (A-QE8-02): lưu mỗi {@code clientAttemptId} vào {@code attendance_attempts} kèm
 *       {@code payload_hash} SHA-256; gửi lặp batch trả lại kết quả cũ mà không tăng lượt hoặc tạo điểm danh trùng.</li>
 *   <li>Tuần tự hóa đồng thời (A-QE8-01): khóa {@code pg_advisory_xact_lock(eventId:studentId)} trong từng giao dịch
 *       ngắn của từng mục và chỉ ghi {@code AuditService.record} sau khi giao dịch chính đã commit.</li>
 * </ul>
 */
@Service
public class OfflineSyncService {

    private static final Logger log = LoggerFactory.getLogger(OfflineSyncService.class);
    private static final int MAX_COUNTED_ATTEMPTS = 3;
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 100;
    public static final long DEFAULT_OFFLINE_SYNC_WINDOW_HOURS = 24L;
    public static final int DEFAULT_MAX_BATCH_SIZE = 20;
    public static final long DEFAULT_CLOCK_SKEW_SECONDS = 300L;
    private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");

    static final String REASON_IDEMPOTENCY_PAYLOAD_MISMATCH = "IDEMPOTENCY_PAYLOAD_MISMATCH";
    static final String REASON_OFFLINE_SYNC_DISABLED = "OFFLINE_SYNC_DISABLED";
    static final String REASON_PAYLOAD_INTEGRITY_MISMATCH = "PAYLOAD_INTEGRITY_MISMATCH";
    static final String REASON_CLIENT_TIMESTAMP_IN_FUTURE = "CLIENT_TIMESTAMP_IN_FUTURE";
    static final String REASON_CAPTURED_OUTSIDE_ATTENDANCE_WINDOW = "CAPTURED_OUTSIDE_ATTENDANCE_WINDOW";

    private final EventRepository eventRepository;
    private final RegistrationRepository registrationRepository;
    private final AttendanceRepository attendanceRepository;
    private final AttendanceAttemptRepository attemptRepository;
    private final AttendanceAttemptService attemptService;
    private final QrTokenService qrTokenService;
    private final GpsVerificationService gpsVerificationService;
    private final AttendanceEvidenceRepository evidenceRepository;
    private final EvidenceFileValidator evidenceFileValidator;
    private final EvidenceStoragePort evidenceStoragePort;
    private final AuditService auditService;
    private final Clock clock;
    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;
    private final long offlineSyncMaxWindowHours;
    private final int maxBatchSize;
    private final long clockSkewSeconds;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Autowired
    public OfflineSyncService(
            EventRepository eventRepository,
            RegistrationRepository registrationRepository,
            AttendanceRepository attendanceRepository,
            AttendanceAttemptRepository attemptRepository,
            AttendanceAttemptService attemptService,
            QrTokenService qrTokenService,
            GpsVerificationService gpsVerificationService,
            AttendanceEvidenceRepository evidenceRepository,
            EvidenceFileValidator evidenceFileValidator,
            EvidenceStoragePort evidenceStoragePort,
            AuditService auditService,
            Clock clock,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            @Value("${app.attendance.offline-sync-max-window-hours:24}") long offlineSyncMaxWindowHours,
            @Value("${app.attendance.offline-sync-max-batch-size:20}") int maxBatchSize,
            @Value("${app.attendance.offline-sync-clock-skew-seconds:300}") long clockSkewSeconds
    ) {
        if (offlineSyncMaxWindowHours < 1) {
            throw new IllegalArgumentException("app.attendance.offline-sync-max-window-hours phải >= 1.");
        }
        if (maxBatchSize < 1 || maxBatchSize > 100) {
            throw new IllegalArgumentException("app.attendance.offline-sync-max-batch-size phải nằm trong [1, 100].");
        }
        if (clockSkewSeconds < 0) {
            throw new IllegalArgumentException("app.attendance.offline-sync-clock-skew-seconds phải >= 0.");
        }
        this.eventRepository = eventRepository;
        this.registrationRepository = registrationRepository;
        this.attendanceRepository = attendanceRepository;
        this.attemptRepository = attemptRepository;
        this.attemptService = attemptService;
        this.qrTokenService = qrTokenService;
        this.gpsVerificationService = gpsVerificationService;
        this.evidenceRepository = evidenceRepository;
        this.evidenceFileValidator = evidenceFileValidator != null ? evidenceFileValidator : new EvidenceFileValidator();
        this.evidenceStoragePort = evidenceStoragePort;
        this.auditService = auditService;
        this.clock = clock;
        this.entityManager = entityManager;
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
        this.offlineSyncMaxWindowHours = offlineSyncMaxWindowHours;
        this.maxBatchSize = maxBatchSize;
        this.clockSkewSeconds = clockSkewSeconds;
    }

    public OfflineSyncBatchResponse syncBatch(
            UUID eventId,
            String batchIdempotencyKey,
            OfflineSyncBatchRequest request,
            Map<String, byte[]> filesByPartName,
            String traceId
    ) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("STUDENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        validateKeyHeader(batchIdempotencyKey);
        List<ValidatedItem> validatedItems = validateBatchRequest(request);

        // Xác nhận sự kiện tồn tại trước khi xử lý batch
        eventRepository.findById(eventId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        UUID studentId = currentUser.userId();
        Map<String, byte[]> safeFiles = filesByPartName != null ? filesByPartName : Map.of();
        List<OfflineSyncItemResult> results = new ArrayList<>(validatedItems.size());

        for (ValidatedItem item : validatedItems) {
            byte[] fileBytes = item.method() == OfflineSyncMethod.EVIDENCE
                    ? resolveEvidenceFileBytes(item.request(), safeFiles)
                    : null;
            OfflineSyncItemResult itemResult = processSingleItem(eventId, studentId, item, fileBytes, traceId);
            results.add(itemResult);
        }

        return new OfflineSyncBatchResponse(results);
    }

    private OfflineSyncItemResult processSingleItem(
            UUID eventId,
            UUID studentId,
            ValidatedItem item,
            byte[] fileBytes,
            String traceId
    ) {
        OfflineSyncMethod method = item.method();
        String clientAttemptId = item.clientAttemptId();
        String clientPayloadSha256 = item.payloadSha256Lower();
        String serverCanonicalSha256 = computeServerCanonicalPayloadSha256(eventId, item, fileBytes);
        String attemptPayloadHash = computeAttemptPayloadHash(
                eventId, method, clientPayloadSha256, serverCanonicalSha256, item.request().capturedAt()
        );

        // Fast-path idempotency replay trước khi mở transaction / khóa advisory lock
        Optional<AttendanceAttempt> fastCached = attemptRepository
                .findByEventIdAndStudentIdAndIdempotencyKey(eventId, studentId, clientAttemptId);
        if (fastCached.isPresent()) {
            return replayOrMismatch(
                    fastCached.get(), eventId, studentId, clientAttemptId, method, attemptPayloadHash
            );
        }

        EvidenceFileValidator.ValidationResult fileValidation = null;
        UUID preGeneratedEvidenceId = null;
        AtomicReference<String> writtenStorageKey = new AtomicReference<>(null);
        AtomicBoolean shouldCleanupWrittenFile = new AtomicBoolean(false);

        if (method == OfflineSyncMethod.EVIDENCE) {
            if (evidenceRepository == null || evidenceStoragePort == null) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "Hệ thống lưu trữ minh chứng chưa được cấu hình.");
            }
            fileValidation = evidenceFileValidator.validate(fileBytes);
            preGeneratedEvidenceId = UUID.randomUUID();
            if (fileValidation.valid()) {
                Instant preCheckNow = Instant.now(clock);
                Optional<Event> preCheckEvent = eventRepository.findById(eventId);
                if (preCheckEvent.isPresent()
                        && canPreWriteOfflineEvidence(preCheckEvent.get(), studentId, preCheckNow)) {
                    String candidateKey = evidenceFileValidator.generateStorageKey(
                            preGeneratedEvidenceId, fileValidation.extension()
                    );
                    evidenceStoragePort.put(candidateKey, fileBytes);
                    writtenStorageKey.set(candidateKey);
                }
            }
        }

        final EvidenceFileValidator.ValidationResult finalFileValidation = fileValidation;
        final UUID finalEvidenceId = preGeneratedEvidenceId;

        ItemExecution execution;
        try {
            execution = executeInTransaction(() -> {
                acquireStudentEventLock(eventId, studentId);

                Optional<AttendanceAttempt> cached = attemptRepository
                        .findByEventIdAndStudentIdAndIdempotencyKey(eventId, studentId, clientAttemptId);
                if (cached.isPresent()) {
                    shouldCleanupWrittenFile.set(true);
                    return ItemExecution.of(replayOrMismatch(
                            cached.get(), eventId, studentId, clientAttemptId, method, attemptPayloadHash
                    ));
                }

                Event event = eventRepository.findById(eventId)
                        .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
                entityManager.refresh(event);

                Instant serverNow = Instant.now(clock);
                boolean isLateSync = serverNow.isAfter(event.getAttendanceCloseAt());
                ItemContext ctx = new ItemContext(
                        eventId,
                        studentId,
                        method,
                        clientAttemptId,
                        attemptPayloadHash,
                        serverNow,
                        isLateSync,
                        traceId
                );

                ItemExecution evaluated = evaluateAndExecuteItem(
                        ctx,
                        event,
                        item,
                        serverCanonicalSha256,
                        fileBytes,
                        finalFileValidation,
                        finalEvidenceId,
                        writtenStorageKey,
                        shouldCleanupWrittenFile
                );
                return evaluated;
            });
        } catch (ApiException ex) {
            cleanupEvidenceFile(writtenStorageKey.get(), false);
            throw ex;
        } catch (TransactionException ex) {
            cleanupEvidenceFile(writtenStorageKey.get(), true);
            throw ex;
        } catch (RuntimeException ex) {
            cleanupEvidenceFile(writtenStorageKey.get(), true);
            throw ex;
        }

        if (shouldCleanupWrittenFile.get()) {
            cleanupEvidenceFile(writtenStorageKey.get(), false);
        }

        recordAuditOutsideTransaction(execution.audit());
        return execution.result();
    }

    private ItemExecution evaluateAndExecuteItem(
            ItemContext ctx,
            Event event,
            ValidatedItem item,
            String serverCanonicalSha256,
            byte[] fileBytes,
            EvidenceFileValidator.ValidationResult fileValidation,
            UUID preGeneratedEvidenceId,
            AtomicReference<String> writtenStorageKey,
            AtomicBoolean shouldCleanupWrittenFile
    ) {
        Map<String, Object> baseAuditDetails = new HashMap<>();
        baseAuditDetails.put("eventId", ctx.eventId().toString());
        baseAuditDetails.put("method", ctx.method().name());
        baseAuditDetails.put("clientAttemptId", ctx.clientAttemptId());
        baseAuditDetails.put("isOfflineLateSync", ctx.isLateSync());

        // 1. Trạng thái sự kiện
        if (event.getStatus() != EventStatus.PUBLISHED) {
            shouldCleanupWrittenFile.set(true);
            return rejectItem(ctx, ErrorCode.EVENT_NOT_PUBLISHED, false, "REJECTED", baseAuditDetails, Map.of(), null, "NOT_CHECKED_IN");
        }

        // 2. Cờ bật/tắt đồng bộ ngoại tuyến theo sự kiện (D-6)
        if (!event.isAllowOfflineSync()) {
            shouldCleanupWrittenFile.set(true);
            return rejectItem(
                    ctx,
                    ErrorCode.FORBIDDEN,
                    false,
                    "DENIED",
                    baseAuditDetails,
                    Map.of("reason", REASON_OFFLINE_SYNC_DISABLED),
                    "Sự kiện này không cho phép đồng bộ điểm danh ngoại tuyến.",
                    resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
            );
        }

        // 3. Quyền đăng ký chính thức (REGISTERED); nếu đã bị NoShowRestrictionJob chuyển sang NO_SHOW sau hạn đồng bộ
        // thì ưu tiên trả 422 OFFLINE_SYNC_WINDOW_EXPIRED để lý do rõ ràng hơn thay vì 403 NOT_REGISTERED.
        Instant syncDeadline = resolveSyncDeadline(event, ctx.method());
        boolean hasRegistration = registrationRepository.findActiveByEventAndStudent(ctx.eventId(), ctx.studentId())
                .map(registration -> registration.getStatus() == RegistrationStatus.REGISTERED)
                .orElse(false);
        if (!hasRegistration) {
            shouldCleanupWrittenFile.set(true);
            boolean wasMarkedNoShow = registrationRepository.findLatestByEventAndStudent(ctx.eventId(), ctx.studentId())
                    .map(registration -> registration.getStatus() == RegistrationStatus.NO_SHOW)
                    .orElse(false);
            if (wasMarkedNoShow && ctx.serverNow().isAfter(syncDeadline)) {
                return rejectSyncWindowExpired(ctx, syncDeadline, baseAuditDetails);
            }
            return rejectItem(ctx, ErrorCode.NOT_REGISTERED, false, "DENIED", baseAuditDetails, Map.of(), null, "NOT_CHECKED_IN");
        }

        // 4. Bất biến chống trùng ACCEPTED (INV-ATT-01)
        if (attendanceRepository.existsByEventIdAndStudentIdAndStatus(ctx.eventId(), ctx.studentId(), "ACCEPTED")) {
            shouldCleanupWrittenFile.set(true);
            return rejectItem(ctx, ErrorCode.ALREADY_CHECKED_IN, false, "REJECTED", baseAuditDetails, Map.of(), null, "ACCEPTED");
        }

        // 5. Kiểm tra phương thức tương thích với cấu hình sự kiện
        if (ctx.method() == OfflineSyncMethod.OFFLINE_QR && event.getAttendanceMethod() != AttendanceMethod.DYNAMIC_QR) {
            return rejectItem(
                    ctx,
                    ErrorCode.VALIDATION_FAILED,
                    false,
                    "REJECTED",
                    baseAuditDetails,
                    Map.of(),
                    "Sự kiện không sử dụng phương thức điểm danh QR động.",
                    resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
            );
        }
        if (ctx.method() == OfflineSyncMethod.OFFLINE_GPS) {
            if (event.getAttendanceMethod() != AttendanceMethod.GPS) {
                return rejectItem(
                        ctx,
                        ErrorCode.VALIDATION_FAILED,
                        false,
                        "REJECTED",
                        baseAuditDetails,
                        Map.of(),
                        "Sự kiện không sử dụng phương thức điểm danh GPS.",
                        resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
                );
            }
            try {
                gpsVerificationService.validateEventConfiguration(
                        event.getGpsLat(), event.getGpsLng(), event.getAllowedRadiusMeters()
                );
            } catch (IllegalStateException ex) {
                return rejectItem(
                        ctx,
                        ErrorCode.GPS_NOT_CONFIGURED,
                        false,
                        "REJECTED",
                        baseAuditDetails,
                        Map.of(),
                        null,
                        resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
                );
            }
        }
        if (ctx.method() == OfflineSyncMethod.EVIDENCE
                && attendanceRepository.existsByEventIdAndStudentIdAndStatus(ctx.eventId(), ctx.studentId(), "PENDING")) {
            shouldCleanupWrittenFile.set(true);
            return rejectItem(
                    ctx,
                    ErrorCode.VERSION_CONFLICT,
                    false,
                    "REJECTED",
                    baseAuditDetails,
                    Map.of(),
                    "Bạn đã có một hồ sơ minh chứng đang chờ Ban cán sự duyệt.",
                    "PENDING"
            );
        }

        // 6. Giới hạn 3 lượt thử tự động (chỉ áp dụng cho OFFLINE_QR / OFFLINE_GPS, không áp dụng EVIDENCE — A-04)
        if (ctx.method().isAutomaticMethod()) {
            long failedAttempts = attemptRepository.countByEventIdAndStudentIdAndCountedTrue(ctx.eventId(), ctx.studentId());
            if (failedAttempts >= MAX_COUNTED_ATTEMPTS) {
                Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
                auditDetails.put("failedAttempts", failedAttempts);
                return rejectItem(
                        ctx,
                        ErrorCode.ATTEMPT_LIMIT_REACHED,
                        false,
                        "DENIED",
                        auditDetails,
                        Map.of(),
                        null,
                        resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
                );
            }
        }

        // 7. Cửa sổ thời gian điểm danh và hạn đồng bộ ngoại tuyến 24h (A-QE8-07 / D-6)
        if (ctx.serverNow().isBefore(event.getAttendanceOpenAt()) || event.isAttendanceManuallyClosedAt(ctx.serverNow())) {
            shouldCleanupWrittenFile.set(true);
            return rejectItem(
                    ctx,
                    ErrorCode.ATTENDANCE_NOT_OPEN,
                    false,
                    "REJECTED",
                    baseAuditDetails,
                    Map.of(),
                    null,
                    resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
            );
        }

        if (ctx.serverNow().isAfter(syncDeadline)) {
            shouldCleanupWrittenFile.set(true);
            return rejectSyncWindowExpired(ctx, syncDeadline, baseAuditDetails);
        }

        // 8. Kiểm tra dữ liệu GPS cơ bản trước khi so hash (tránh NPE/NaN)
        GpsCheckInRequest gpsRequest = null;
        if (ctx.method() == OfflineSyncMethod.OFFLINE_GPS) {
            gpsRequest = new GpsCheckInRequest(
                    item.request().latitude(),
                    item.request().longitude(),
                    item.request().accuracyMeters()
            );
            try {
                gpsVerificationService.validateStudentRequest(gpsRequest);
            } catch (IllegalArgumentException ex) {
                return rejectItem(
                        ctx,
                        ErrorCode.VALIDATION_FAILED,
                        false,
                        "REJECTED",
                        baseAuditDetails,
                        Map.of(),
                        ex.getMessage(),
                        resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
                );
            }
        }

        // 8b. Kiểm tra thiếu/rỗng tệp đính kèm cho mục EVIDENCE trước khi so hash (QE-78 / A-QE78-01)
        if (ctx.method() == OfflineSyncMethod.EVIDENCE && (fileBytes == null || fileBytes.length == 0)) {
            shouldCleanupWrittenFile.set(true);
            Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
            auditDetails.put("validationReason", "MISSING_FILE_PART");
            return rejectItem(
                    ctx,
                    ErrorCode.INVALID_EVIDENCE_FILE,
                    false,
                    "REJECTED",
                    auditDetails,
                    Map.of(),
                    "Thiếu tệp ảnh minh chứng đính kèm cho mục đồng bộ ngoại tuyến.",
                    resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
            );
        }

        // 9. Kiểm tra dấu vết toàn vẹn payloadSha256 (phát hiện sửa/hỏng dữ liệu cục bộ; không thay thế xác thực server — NFR-SEC-010)
        if (serverCanonicalSha256 == null || !constantTimeEqualsAscii(serverCanonicalSha256, item.payloadSha256Lower())) {
            shouldCleanupWrittenFile.set(true);
            boolean counted = ctx.method().isAutomaticMethod();
            Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
            auditDetails.put("integrityCheck", "MISMATCH");
            return rejectItem(
                    ctx,
                    ErrorCode.VALIDATION_FAILED,
                    counted,
                    "REJECTED",
                    auditDetails,
                    Map.of("reason", REASON_PAYLOAD_INTEGRITY_MISMATCH),
                    "Dữ liệu điểm danh ngoại tuyến không khớp mã kiểm tra toàn vẹn (payloadSha256).",
                    resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
            );
        }

        // 10. Xác thực nghiệp vụ theo từng phương thức
        return switch (ctx.method()) {
            case OFFLINE_QR -> verifyAndRecordOfflineQr(ctx, event, item.request().token(), baseAuditDetails);
            case OFFLINE_GPS -> verifyAndRecordOfflineGps(ctx, event, item.request().capturedAt(), gpsRequest, baseAuditDetails);
            case EVIDENCE -> verifyAndRecordOfflineEvidence(
                    ctx, fileBytes, fileValidation, preGeneratedEvidenceId, writtenStorageKey, shouldCleanupWrittenFile, baseAuditDetails
            );
        };
    }

    private ItemExecution verifyAndRecordOfflineQr(
            ItemContext ctx,
            Event event,
            String rawToken,
            Map<String, Object> baseAuditDetails
    ) {
        String normalizedToken = rawToken != null ? rawToken.trim() : "";
        int rotationSeconds = qrTokenService.resolveEpochSeconds(event.getQrRotationSeconds());
        int graceSeconds = qrTokenService.resolveGraceSeconds(event.getQrGraceSeconds());
        QrTokenService.VerificationResult verification = qrTokenService.verifyForOfflineSync(
                normalizedToken,
                ctx.eventId(),
                event.getAttendanceOpenAt(),
                event.getAttendanceCloseAt(),
                ctx.serverNow(),
                rotationSeconds,
                graceSeconds
        );
        String tokenFingerprint = qrTokenService.fingerprint(normalizedToken);
        if (!verification.isValid()) {
            Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
            auditDetails.put("tokenHash", tokenFingerprint);
            return rejectItem(
                    ctx,
                    verification.errorCode(),
                    true,
                    "REJECTED",
                    auditDetails,
                    Map.of(),
                    null,
                    resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
            );
        }

        Attendance attendance = new Attendance(
                UUID.randomUUID(), ctx.eventId(), ctx.studentId(), ctx.method().name(), "ACCEPTED", ctx.serverNow()
        );
        attendance.setOfflineLateSync(ctx.isLateSync());
        attendance.setCreatedAt(ctx.serverNow());
        attendanceRepository.saveAndFlush(attendance);

        int supersededPendingCount = supersedePendingEvidences(ctx.eventId(), ctx.studentId(), ctx.serverNow());

        OfflineSyncItemResult result = new OfflineSyncItemResult(
                ctx.clientAttemptId(),
                "ACCEPTED",
                "ACCEPTED",
                null,
                null,
                null,
                ctx.isLateSync(),
                HttpStatus.OK.value(),
                false,
                attendance.getId(),
                null,
                ctx.serverNow(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
        attemptService.recordAttempt(
                ctx.eventId(),
                ctx.studentId(),
                ctx.method().name(),
                ctx.clientAttemptId(),
                ctx.attemptPayloadHash(),
                "ACCEPTED",
                null,
                false,
                HttpStatus.OK.value(),
                serialize(result)
        );
        attemptRepository.flush();

        Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
        auditDetails.put("epoch", verification.epoch());
        auditDetails.put("tokenHash", tokenFingerprint);
        if (supersededPendingCount > 0) {
            auditDetails.put("supersededPendingCount", supersededPendingCount);
        }
        AuditEntry audit = new AuditEntry(
                ctx.studentId(),
                "STUDENT",
                "ATTENDANCE_OFFLINE_SYNC_ACCEPT",
                "ATTENDANCE",
                attendance.getId().toString(),
                "SUCCESS",
                null,
                auditDetails,
                ctx.traceId()
        );
        return ItemExecution.of(result, audit);
    }

    private ItemExecution verifyAndRecordOfflineGps(
            ItemContext ctx,
            Event event,
            Instant capturedAt,
            GpsCheckInRequest gpsRequest,
            Map<String, Object> baseAuditDetails
    ) {
        if (capturedAt.isAfter(ctx.serverNow().plusSeconds(clockSkewSeconds))) {
            Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
            auditDetails.put("reason", REASON_CLIENT_TIMESTAMP_IN_FUTURE);
            return rejectItem(
                    ctx,
                    ErrorCode.VALIDATION_FAILED,
                    true,
                    "REJECTED",
                    auditDetails,
                    Map.of("reason", REASON_CLIENT_TIMESTAMP_IN_FUTURE),
                    "Thời điểm ghi nhận vị trí trên thiết bị vượt quá thời gian máy chủ cho phép.",
                    resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
            );
        }

        if (capturedAt.isBefore(event.getAttendanceOpenAt()) || capturedAt.isAfter(event.getAttendanceCloseAt())) {
            Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
            auditDetails.put("reason", REASON_CAPTURED_OUTSIDE_ATTENDANCE_WINDOW);
            return rejectItem(
                    ctx,
                    ErrorCode.ATTENDANCE_NOT_OPEN,
                    true,
                    "REJECTED",
                    auditDetails,
                    Map.of("reason", REASON_CAPTURED_OUTSIDE_ATTENDANCE_WINDOW),
                    "Thời điểm ghi nhận vị trí ngoại tuyến nằm ngoài khung giờ điểm danh của sự kiện.",
                    resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
            );
        }

        GpsVerificationService.VerificationResult verification = gpsVerificationService.verify(
                gpsRequest,
                event.getGpsLat(),
                event.getGpsLng(),
                event.getAllowedRadiusMeters()
        );
        if (!verification.isWithinRadius()) {
            Map<String, Object> extraDetails = Map.of(
                    "distanceMeters", verification.distanceMeters(),
                    "allowedRadiusMeters", verification.allowedRadiusMeters()
            );
            Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
            auditDetails.put("distanceMeters", verification.distanceMeters());
            auditDetails.put("allowedRadiusMeters", verification.allowedRadiusMeters());
            auditDetails.put("accuracyMeters", gpsRequest.accuracyMeters());
            return rejectItem(
                    ctx,
                    ErrorCode.GPS_OUT_OF_RANGE,
                    true,
                    "REJECTED",
                    auditDetails,
                    extraDetails,
                    null,
                    resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
            );
        }

        Attendance attendance = new Attendance(
                UUID.randomUUID(), ctx.eventId(), ctx.studentId(), ctx.method().name(), "ACCEPTED", ctx.serverNow()
        );
        attendance.setGpsLat(gpsRequest.latitude());
        attendance.setGpsLng(gpsRequest.longitude());
        attendance.setGpsAccuracy(gpsRequest.accuracyMeters());
        attendance.setCheckinDistanceMeters(verification.distanceMeters());
        attendance.setSuspiciousFlag(verification.isSuspicious());
        attendance.setSuspiciousReason(verification.suspiciousReason());
        attendance.setOfflineLateSync(ctx.isLateSync());
        attendance.setCreatedAt(ctx.serverNow());
        attendanceRepository.saveAndFlush(attendance);

        int supersededPendingCount = supersedePendingEvidences(ctx.eventId(), ctx.studentId(), ctx.serverNow());

        // Không lộ suspicious_flag về response sinh viên (A-QE55-02)
        OfflineSyncItemResult result = new OfflineSyncItemResult(
                ctx.clientAttemptId(),
                "ACCEPTED",
                "ACCEPTED",
                null,
                null,
                null,
                ctx.isLateSync(),
                HttpStatus.OK.value(),
                false,
                attendance.getId(),
                null,
                ctx.serverNow(),
                null,
                null,
                verification.distanceMeters(),
                verification.allowedRadiusMeters(),
                null,
                null,
                null,
                null
        );
        attemptService.recordAttempt(
                ctx.eventId(),
                ctx.studentId(),
                ctx.method().name(),
                ctx.clientAttemptId(),
                ctx.attemptPayloadHash(),
                "ACCEPTED",
                null,
                false,
                HttpStatus.OK.value(),
                serialize(result)
        );
        attemptRepository.flush();

        // Không ghi tọa độ GPS thô vào audit_logs (A-AUD-04)
        Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
        auditDetails.put("distanceMeters", verification.distanceMeters());
        auditDetails.put("allowedRadiusMeters", verification.allowedRadiusMeters());
        auditDetails.put("accuracyMeters", gpsRequest.accuracyMeters());
        auditDetails.put("suspicious", verification.isSuspicious());
        if (verification.suspiciousReason() != null) {
            auditDetails.put("suspiciousReason", verification.suspiciousReason());
        }
        if (supersededPendingCount > 0) {
            auditDetails.put("supersededPendingCount", supersededPendingCount);
        }
        AuditEntry audit = new AuditEntry(
                ctx.studentId(),
                "STUDENT",
                "ATTENDANCE_OFFLINE_SYNC_ACCEPT",
                "ATTENDANCE",
                attendance.getId().toString(),
                "SUCCESS",
                null,
                auditDetails,
                ctx.traceId()
        );
        return ItemExecution.of(result, audit);
    }

    private ItemExecution verifyAndRecordOfflineEvidence(
            ItemContext ctx,
            byte[] fileBytes,
            EvidenceFileValidator.ValidationResult fileValidation,
            UUID preGeneratedEvidenceId,
            AtomicReference<String> writtenStorageKey,
            AtomicBoolean shouldCleanupWrittenFile,
            Map<String, Object> baseAuditDetails
    ) {
        if (fileValidation == null || !fileValidation.valid()) {
            shouldCleanupWrittenFile.set(true);
            Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
            if (fileValidation != null && fileValidation.failureReason() != null) {
                auditDetails.put("validationReason", fileValidation.failureReason());
            }
            return rejectItem(
                    ctx,
                    ErrorCode.INVALID_EVIDENCE_FILE,
                    false,
                    "REJECTED",
                    auditDetails,
                    Map.of(),
                    null,
                    resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
            );
        }

        UUID evidenceId = preGeneratedEvidenceId != null ? preGeneratedEvidenceId : UUID.randomUUID();
        String storageKey = writtenStorageKey.get();
        if (storageKey == null) {
            storageKey = evidenceFileValidator.generateStorageKey(evidenceId, fileValidation.extension());
            evidenceStoragePort.put(storageKey, fileBytes);
            writtenStorageKey.set(storageKey);
        }

        Attendance attendance = new Attendance(
                UUID.randomUUID(), ctx.eventId(), ctx.studentId(), ctx.method().name(), "PENDING", ctx.serverNow()
        );
        attendance.setOfflineLateSync(ctx.isLateSync());
        attendance.setCreatedAt(ctx.serverNow());
        attendanceRepository.saveAndFlush(attendance);

        AttendanceEvidence evidence = new AttendanceEvidence(
                evidenceId,
                attendance.getId(),
                ctx.eventId(),
                ctx.studentId(),
                ctx.studentId(),
                false,
                storageKey,
                fileValidation.mimeType(),
                fileValidation.fileSizeBytes(),
                ctx.serverNow()
        );
        evidenceRepository.saveAndFlush(evidence);

        OfflineSyncItemResult result = new OfflineSyncItemResult(
                ctx.clientAttemptId(),
                "PENDING",
                "PENDING",
                null,
                null,
                "Ảnh minh chứng đã đồng bộ và đang chờ Ban cán sự lớp duyệt.",
                ctx.isLateSync(),
                HttpStatus.CREATED.value(),
                false,
                attendance.getId(),
                evidence.getId(),
                null,
                ctx.serverNow(),
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
        attemptService.recordAttempt(
                ctx.eventId(),
                ctx.studentId(),
                ctx.method().name(),
                ctx.clientAttemptId(),
                ctx.attemptPayloadHash(),
                "ACCEPTED",
                null,
                false,
                HttpStatus.CREATED.value(),
                serialize(result)
        );
        attemptRepository.flush();

        // Không ghi storageKey vào audit_logs (R7 / A-AUD-04)
        Map<String, Object> auditDetails = new HashMap<>(baseAuditDetails);
        auditDetails.put("attendanceId", attendance.getId().toString());
        auditDetails.put("evidenceId", evidence.getId().toString());
        auditDetails.put("mimeType", fileValidation.mimeType());
        auditDetails.put("fileSizeBytes", fileValidation.fileSizeBytes());
        AuditEntry audit = new AuditEntry(
                ctx.studentId(),
                "STUDENT",
                "ATTENDANCE_OFFLINE_SYNC_ACCEPT",
                "ATTENDANCE",
                attendance.getId().toString(),
                "SUCCESS",
                null,
                auditDetails,
                ctx.traceId()
        );
        return ItemExecution.of(result, audit);
    }

    private ItemExecution rejectItem(
            ItemContext ctx,
            ErrorCode errorCode,
            boolean counted,
            String auditOutcome,
            Map<String, Object> auditDetails,
            Map<String, Object> extraDetails,
            String customMessage,
            String currentAttendanceStatus
    ) {
        long currentFailed = attemptRepository.countByEventIdAndStudentIdAndCountedTrue(ctx.eventId(), ctx.studentId());
        long totalFailedAfterThis = counted ? currentFailed + 1 : currentFailed;
        long remainingAttempts = Math.max(0, MAX_COUNTED_ATTEMPTS - totalFailedAfterThis);
        boolean canRetry = remainingAttempts > 0
                && errorCode != ErrorCode.ATTEMPT_LIMIT_REACHED
                && errorCode != ErrorCode.ALREADY_CHECKED_IN;

        boolean includeAttemptMeta = counted || errorCode == ErrorCode.ATTEMPT_LIMIT_REACHED;
        String resolvedMessage = (customMessage != null && !customMessage.isBlank())
                ? customMessage
                : errorCode.getDefaultMessage();
        String detailReason = extraDetails != null && extraDetails.get("reason") instanceof String r ? r : null;
        Instant syncDeadlineAt = null;
        if (extraDetails != null && extraDetails.get("syncDeadlineAt") instanceof String s) {
            syncDeadlineAt = Instant.parse(s);
        }

        OfflineSyncItemResult result = new OfflineSyncItemResult(
                ctx.clientAttemptId(),
                "REJECTED",
                currentAttendanceStatus,
                errorCode.name(),
                detailReason,
                resolvedMessage,
                ctx.isLateSync(),
                errorCode.getHttpStatus().value(),
                false,
                null,
                null,
                null,
                null,
                syncDeadlineAt,
                extraDetails != null && extraDetails.get("distanceMeters") instanceof Number n ? n.doubleValue() : null,
                extraDetails != null && extraDetails.get("allowedRadiusMeters") instanceof Number n ? n.intValue() : null,
                includeAttemptMeta ? totalFailedAfterThis : null,
                includeAttemptMeta ? MAX_COUNTED_ATTEMPTS : null,
                includeAttemptMeta ? remainingAttempts : null,
                includeAttemptMeta ? canRetry : null
        );

        attemptService.recordAttempt(
                ctx.eventId(),
                ctx.studentId(),
                ctx.method().name(),
                ctx.clientAttemptId(),
                ctx.attemptPayloadHash(),
                "REJECTED",
                errorCode.name(),
                counted,
                errorCode.getHttpStatus().value(),
                serialize(result)
        );
        attemptRepository.flush();

        Map<String, Object> safeAuditDetails = new HashMap<>(auditDetails);
        safeAuditDetails.put("reasonCode", errorCode.name());
        safeAuditDetails.put("counted", counted);
        AuditEntry audit = new AuditEntry(
                ctx.studentId(),
                "STUDENT",
                "ATTENDANCE_OFFLINE_SYNC_REJECT",
                "EVENT",
                ctx.eventId().toString(),
                auditOutcome,
                errorCode.name(),
                safeAuditDetails,
                ctx.traceId()
        );

        return ItemExecution.of(result, audit);
    }

    private Instant resolveSyncDeadline(Event event, OfflineSyncMethod method) {
        return method == OfflineSyncMethod.EVIDENCE
                ? AttendanceService.resolveEvidenceDeadline(event)
                : event.getAttendanceCloseAt().plus(offlineSyncMaxWindowHours, ChronoUnit.HOURS);
    }

    private ItemExecution rejectSyncWindowExpired(
            ItemContext ctx,
            Instant syncDeadline,
            Map<String, Object> baseAuditDetails
    ) {
        boolean counted = ctx.method().isAutomaticMethod();
        String expiredMessage = ctx.method() == OfflineSyncMethod.EVIDENCE
                ? "Đã quá thời hạn đồng bộ ảnh minh chứng ngoại tuyến cho sự kiện này."
                : ErrorCode.OFFLINE_SYNC_WINDOW_EXPIRED.getDefaultMessage();
        return rejectItem(
                ctx,
                ErrorCode.OFFLINE_SYNC_WINDOW_EXPIRED,
                counted,
                "REJECTED",
                baseAuditDetails,
                Map.of("syncDeadlineAt", syncDeadline.toString()),
                expiredMessage,
                resolveCurrentAttendanceStatus(ctx.eventId(), ctx.studentId())
        );
    }

    private OfflineSyncItemResult replayOrMismatch(
            AttendanceAttempt attempt,
            UUID eventId,
            UUID studentId,
            String clientAttemptId,
            OfflineSyncMethod expectedMethod,
            String expectedPayloadHash
    ) {
        if (!expectedMethod.name().equals(attempt.getMethod())) {
            return new OfflineSyncItemResult(
                    clientAttemptId,
                    "REJECTED",
                    resolveCurrentAttendanceStatus(eventId, studentId),
                    ErrorCode.VALIDATION_FAILED.name(),
                    REASON_IDEMPOTENCY_PAYLOAD_MISMATCH,
                    "clientAttemptId đã được sử dụng cho phương thức điểm danh khác.",
                    false,
                    HttpStatus.BAD_REQUEST.value(),
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null
            );
        }
        if (attempt.getPayloadHash() != null
                && expectedPayloadHash != null
                && !expectedPayloadHash.equals(attempt.getPayloadHash())) {
            return new OfflineSyncItemResult(
                    clientAttemptId,
                    "REJECTED",
                    resolveCurrentAttendanceStatus(eventId, studentId),
                    ErrorCode.VALIDATION_FAILED.name(),
                    REASON_IDEMPOTENCY_PAYLOAD_MISMATCH,
                    "clientAttemptId đã được sử dụng với dữ liệu điểm danh khác.",
                    false,
                    HttpStatus.BAD_REQUEST.value(),
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null
            );
        }
        try {
            OfflineSyncItemResult cached = objectMapper.readValue(
                    attempt.getResponseBody(), OfflineSyncItemResult.class
            );
            return cached.asReplayed();
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Không thể đọc lại kết quả đồng bộ ngoại tuyến đã lưu.", ex);
        }
    }

    private String resolveCurrentAttendanceStatus(UUID eventId, UUID studentId) {
        if (attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED")) {
            return "ACCEPTED";
        }
        if (attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "PENDING")) {
            return "PENDING";
        }
        return "NOT_CHECKED_IN";
    }

    private boolean canPreWriteOfflineEvidence(Event event, UUID studentId, Instant now) {
        if (event.getStatus() != EventStatus.PUBLISHED || !event.isAllowOfflineSync()) {
            return false;
        }
        Instant effectiveDeadline = AttendanceService.resolveEvidenceDeadline(event);
        if (now.isBefore(event.getAttendanceOpenAt()) || event.isAttendanceManuallyClosedAt(now)
                || now.isAfter(effectiveDeadline)) {
            return false;
        }
        boolean hasRegistration = registrationRepository.findActiveByEventAndStudent(event.getId(), studentId)
                .map(registration -> registration.getStatus() == RegistrationStatus.REGISTERED)
                .orElse(false);
        if (!hasRegistration) {
            return false;
        }
        if (attendanceRepository.existsByEventIdAndStudentIdAndStatus(event.getId(), studentId, "ACCEPTED")) {
            return false;
        }
        return !attendanceRepository.existsByEventIdAndStudentIdAndStatus(event.getId(), studentId, "PENDING");
    }

    private int supersedePendingEvidences(UUID eventId, UUID studentId, Instant now) {
        List<Attendance> pendingAttendances = attendanceRepository
                .findAllByEventIdAndStudentIdAndStatus(eventId, studentId, "PENDING");
        if (pendingAttendances == null || pendingAttendances.isEmpty()) {
            return 0;
        }
        List<UUID> pendingIds = pendingAttendances.stream()
                .map(Attendance::getId)
                .toList();
        for (Attendance pending : pendingAttendances) {
            pending.setStatus("REJECTED");
        }
        attendanceRepository.saveAllAndFlush(pendingAttendances);

        if (evidenceRepository != null) {
            List<AttendanceEvidence> pendingEvidences = evidenceRepository.findByAttendanceIdIn(pendingIds);
            boolean anyUpdated = false;
            for (AttendanceEvidence evidence : pendingEvidences) {
                if (evidence.getReviewedAt() == null) {
                    evidence.setReviewedAt(now);
                    evidence.setReviewedBy(null);
                    evidence.setRejectionReason(AttendanceService.SUPERSEDED_BY_ACCEPTED);
                    anyUpdated = true;
                }
            }
            if (anyUpdated) {
                evidenceRepository.saveAllAndFlush(pendingEvidences);
            }
        }
        return pendingAttendances.size();
    }

    private void cleanupEvidenceFile(String storageKey, boolean checkMetadataBeforeDelete) {
        if (storageKey == null || evidenceStoragePort == null) {
            return;
        }
        try {
            if (checkMetadataBeforeDelete && evidenceRepository != null && evidenceRepository.existsByStorageKey(storageKey)) {
                return;
            }
            evidenceStoragePort.delete(storageKey);
        } catch (RuntimeException ex) {
            log.warn("Không thể dọn tệp minh chứng ngoại tuyến sau lỗi: {}", ex.getMessage());
        }
    }

    private void validateKeyHeader(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Header Idempotency-Key là bắt buộc.");
        }
        if (idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Header Idempotency-Key không được vượt quá 100 ký tự.");
        }
    }

    private List<ValidatedItem> validateBatchRequest(OfflineSyncBatchRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Danh sách bản ghi đồng bộ ngoại tuyến (items) không được để trống.",
                    Map.of("fields", Map.of("items", "Cần ít nhất 1 bản ghi trong danh sách items."))
            );
        }
        if (request.items().size() > maxBatchSize) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Số lượng bản ghi trong một batch không được vượt quá " + maxBatchSize + ".",
                    Map.of("fields", Map.of("items", "Tối đa " + maxBatchSize + " bản ghi cho mỗi lần đồng bộ."))
            );
        }

        Map<String, String> fieldErrors = new HashMap<>();
        Set<String> seenIds = new HashSet<>();
        List<ValidatedItem> validated = new ArrayList<>(request.items().size());

        for (int i = 0; i < request.items().size(); i++) {
            OfflineSyncItemRequest item = request.items().get(i);
            String prefix = "items[" + i + "]";
            if (item == null) {
                fieldErrors.put(prefix, "Phần tử không được null.");
                continue;
            }

            String clientAttemptId = item.clientAttemptId() != null ? item.clientAttemptId().trim() : "";
            if (clientAttemptId.isEmpty() || clientAttemptId.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
                fieldErrors.put(prefix + ".clientAttemptId", "clientAttemptId bắt buộc và tối đa 100 ký tự.");
            } else if (!seenIds.add(clientAttemptId)) {
                fieldErrors.put(prefix + ".clientAttemptId", "clientAttemptId bị trùng trong cùng một batch.");
            }

            OfflineSyncMethod method = OfflineSyncMethod.parse(item.method());
            if (method == null) {
                fieldErrors.put(prefix + ".method", "method phải là OFFLINE_QR, OFFLINE_GPS hoặc EVIDENCE.");
            }

            if (item.capturedAt() == null) {
                fieldErrors.put(prefix + ".capturedAt", "capturedAt là bắt buộc (ISO-8601).");
            }

            String payloadSha = item.payloadSha256() != null ? item.payloadSha256().trim() : "";
            if (!SHA256_HEX_PATTERN.matcher(payloadSha).matches()) {
                fieldErrors.put(prefix + ".payloadSha256", "payloadSha256 phải là chuỗi hex SHA-256 gồm 64 ký tự.");
            }

            if (fieldErrors.isEmpty()) {
                validated.add(new ValidatedItem(item, clientAttemptId, method, payloadSha.toLowerCase(Locale.ROOT)));
            }
        }

        if (!fieldErrors.isEmpty()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Dữ liệu batch đồng bộ ngoại tuyến không hợp lệ.",
                    Map.of("fields", fieldErrors)
            );
        }
        return validated;
    }

    private static byte[] resolveEvidenceFileBytes(OfflineSyncItemRequest item, Map<String, byte[]> filesByPartName) {
        String ref = (item.fileRef() != null && !item.fileRef().isBlank())
                ? item.fileRef().trim()
                : "file_" + item.clientAttemptId().trim();
        return filesByPartName.get(ref);
    }

    /**
     * Tính mã kiểm tra toàn vẹn chuẩn hóa (canonical SHA-256) khớp 1-1 với Frontend {@code payloadHash.ts}.
     */
    public static String computeQrPayloadSha256(UUID eventId, String rawToken) {
        String normalizedToken = rawToken != null ? rawToken.trim() : "";
        return sha256Hex("OFFLINE_QR|" + eventId + "|" + normalizedToken);
    }

    public static String computeGpsPayloadSha256(
            UUID eventId,
            double latitude,
            double longitude,
            double accuracyMeters,
            Instant capturedAt
    ) {
        String canonical = "OFFLINE_GPS|"
                + eventId + "|"
                + formatFixed(latitude, 6) + "|"
                + formatFixed(longitude, 6) + "|"
                + formatFixed(accuracyMeters, 2) + "|"
                + capturedAt.toEpochMilli();
        return sha256Hex(canonical);
    }

    public static String computeEvidencePayloadSha256(byte[] fileBytes) {
        return sha256HexBytes(fileBytes != null ? fileBytes : new byte[0]);
    }

    private static String computeServerCanonicalPayloadSha256(
            UUID eventId,
            ValidatedItem item,
            byte[] fileBytes
    ) {
        OfflineSyncItemRequest req = item.request();
        return switch (item.method()) {
            case OFFLINE_QR -> computeQrPayloadSha256(eventId, req.token());
            case OFFLINE_GPS -> {
                if (req.latitude() == null || !Double.isFinite(req.latitude())
                        || req.longitude() == null || !Double.isFinite(req.longitude())
                        || req.accuracyMeters() == null || !Double.isFinite(req.accuracyMeters())) {
                    yield null;
                }
                yield computeGpsPayloadSha256(
                        eventId, req.latitude(), req.longitude(), req.accuracyMeters(), req.capturedAt()
                );
            }
            case EVIDENCE -> computeEvidencePayloadSha256(fileBytes);
        };
    }

    private static String computeAttemptPayloadHash(
            UUID eventId,
            OfflineSyncMethod method,
            String clientPayloadSha256Lower,
            String serverCanonicalSha256,
            Instant capturedAt
    ) {
        String actualPart = serverCanonicalSha256 != null ? serverCanonicalSha256 : "INVALID";
        return sha256Hex(
                "OFFLINE_SYNC|" + eventId + "|" + method.name() + "|"
                        + clientPayloadSha256Lower + "|" + actualPart + "|" + capturedAt.toEpochMilli()
        );
    }

    private static String formatFixed(double value, int decimals) {
        double normalized = value == 0.0 ? 0.0 : value;
        BigDecimal scaled = new BigDecimal(normalized).setScale(decimals, RoundingMode.HALF_UP);
        if (scaled.signum() == 0) {
            scaled = BigDecimal.ZERO.setScale(decimals, RoundingMode.UNNECESSARY);
        }
        return scaled.toPlainString();
    }

    private static boolean constantTimeEqualsAscii(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static String sha256Hex(String input) {
        return sha256HexBytes(input.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256HexBytes(byte[] input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 không khả dụng", e);
        }
    }

    private void acquireStudentEventLock(UUID eventId, UUID studentId) {
        entityManager.createNativeQuery("""
                        SELECT pg_advisory_xact_lock(
                            hashtextextended(CAST(?1 AS text) || ':' || CAST(?2 AS text), 0)
                        )
                        """)
                .setParameter(1, eventId.toString())
                .setParameter(2, studentId.toString())
                .getSingleResult();
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        T value = transactionTemplate.execute(status -> action.get());
        if (value == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        return value;
    }

    private void recordAuditOutsideTransaction(AuditEntry audit) {
        if (audit == null) {
            return;
        }
        try {
            auditService.record(
                    audit.actorId(),
                    audit.actorRole(),
                    audit.action(),
                    audit.targetType(),
                    audit.targetId(),
                    audit.outcome(),
                    audit.reasonCode(),
                    audit.details(),
                    audit.requestId()
            );
        } catch (RuntimeException ex) {
            log.error(
                    "Không thể ghi audit sau khi đồng bộ ngoại tuyến đã commit [action={}, targetType={}, targetId={}, traceId={}]: {}",
                    audit.action(),
                    audit.targetType(),
                    audit.targetId(),
                    audit.requestId(),
                    ex.getMessage()
            );
        }
    }

    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Không thể tuần tự hóa kết quả đồng bộ ngoại tuyến", e);
        }
    }

    private record ValidatedItem(
            OfflineSyncItemRequest request,
            String clientAttemptId,
            OfflineSyncMethod method,
            String payloadSha256Lower
    ) {}

    private record ItemContext(
            UUID eventId,
            UUID studentId,
            OfflineSyncMethod method,
            String clientAttemptId,
            String attemptPayloadHash,
            Instant serverNow,
            boolean isLateSync,
            String traceId
    ) {}

    private record AuditEntry(
            UUID actorId,
            String actorRole,
            String action,
            String targetType,
            String targetId,
            String outcome,
            String reasonCode,
            Map<String, Object> details,
            String requestId
    ) {}

    private record ItemExecution(OfflineSyncItemResult result, AuditEntry audit) {
        static ItemExecution of(OfflineSyncItemResult result) {
            return new ItemExecution(result, null);
        }

        static ItemExecution of(OfflineSyncItemResult result, AuditEntry audit) {
            return new ItemExecution(result, audit);
        }
    }
}
