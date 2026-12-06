package vn.edu.qnu.events.attendance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.AppUser;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.common.ApiError;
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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Supplier;

@Service
public class AttendanceService {

    private static final Logger log = LoggerFactory.getLogger(AttendanceService.class);
    private static final int MAX_COUNTED_ATTEMPTS = 3;
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 100;
    private static final long DEFAULT_EVIDENCE_WINDOW_HOURS = 24L;
    private static final String IDEMPOTENCY_PAYLOAD_MISMATCH = "IDEMPOTENCY_PAYLOAD_MISMATCH";
    static final String SELF_PROXY_NOT_ALLOWED = "SELF_PROXY_NOT_ALLOWED";
    static final String SUPERSEDED_BY_ACCEPTED = "SUPERSEDED_BY_ACCEPTED";
    static final String TARGET_OUT_OF_SCOPE_MESSAGE =
            "Không tìm thấy sinh viên đã đăng ký chính thức cho sự kiện này.";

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
    private final AppUserRepository appUserRepository;
    private final AuditService auditService;
    private final Clock clock;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;

    public AttendanceService(
            EventRepository eventRepository,
            RegistrationRepository registrationRepository,
            AttendanceRepository attendanceRepository,
            AttendanceAttemptRepository attemptRepository,
            AttendanceAttemptService attemptService,
            QrTokenService qrTokenService,
            GpsVerificationService gpsVerificationService,
            AuditService auditService,
            Clock clock,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager
    ) {
        this(
                eventRepository,
                registrationRepository,
                attendanceRepository,
                attemptRepository,
                attemptService,
                qrTokenService,
                gpsVerificationService,
                null,
                new EvidenceFileValidator(),
                null,
                auditService,
                clock,
                entityManager,
                transactionManager
        );
    }

    public AttendanceService(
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
            PlatformTransactionManager transactionManager
    ) {
        this(
                eventRepository,
                registrationRepository,
                attendanceRepository,
                attemptRepository,
                attemptService,
                qrTokenService,
                gpsVerificationService,
                evidenceRepository,
                evidenceFileValidator,
                evidenceStoragePort,
                null,
                auditService,
                clock,
                entityManager,
                transactionManager
        );
    }

    @Autowired
    public AttendanceService(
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
            AppUserRepository appUserRepository,
            AuditService auditService,
            Clock clock,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager
    ) {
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
        this.appUserRepository = appUserRepository;
        this.auditService = auditService;
        this.clock = clock;
        this.entityManager = entityManager;
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
    }

    @Transactional(readOnly = true)
    public EventQrResponse getQrToken(UUID eventId) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("EVENT_OWNER")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        if (!event.getOwnerId().equals(currentUser.userId())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        if (event.getStatus() != EventStatus.PUBLISHED) {
            throw new ApiException(ErrorCode.EVENT_NOT_PUBLISHED);
        }

        if (event.getAttendanceMethod() != AttendanceMethod.DYNAMIC_QR) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Sự kiện không sử dụng phương thức điểm danh QR động.");
        }

        Instant now = Instant.now(clock);
        if (event.isAttendanceManuallyClosedAt(now) || now.isBefore(event.getAttendanceOpenAt())
                || now.isAfter(event.getAttendanceCloseAt())) {
            throw new ApiException(ErrorCode.ATTENDANCE_NOT_OPEN);
        }

        int rotationSeconds = qrTokenService.resolveEpochSeconds(event.getQrRotationSeconds());
        long epoch = now.getEpochSecond() / rotationSeconds;
        Instant epochEnd = Instant.ofEpochSecond((epoch + 1) * rotationSeconds);
        Instant validUntil = epochEnd.isBefore(event.getAttendanceCloseAt())
                ? epochEnd
                : event.getAttendanceCloseAt();
        String token = qrTokenService.issue(eventId, now, rotationSeconds);

        return new EventQrResponse(token, epoch, validUntil, rotationSeconds, now);
    }

    @Transactional(readOnly = true)
    public MyAttendanceResponse getMyAttendance(UUID eventId) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("STUDENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        if (currentUser.classId() == null) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        eventRepository.findPublishedByIdAndClass(eventId, currentUser.classId())
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        UUID studentId = currentUser.userId();
        long attemptCount = attemptRepository.countByEventIdAndStudentIdAndCountedTrue(eventId, studentId);
        long remainingAttempts = Math.max(0, MAX_COUNTED_ATTEMPTS - attemptCount);

        Optional<Attendance> accepted = attendanceRepository
                .findByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED");
        if (accepted.isPresent()) {
            return new MyAttendanceResponse(
                    "ACCEPTED",
                    accepted.get().getRecordedAt(),
                    attemptCount,
                    MAX_COUNTED_ATTEMPTS,
                    remainingAttempts,
                    false
            );
        }

        Optional<Attendance> pending = attendanceRepository
                .findTopByEventIdAndStudentIdAndStatusOrderByRecordedAtDescCreatedAtDesc(eventId, studentId, "PENDING");
        if (pending.isPresent()) {
            Attendance pendingAtt = pending.get();
            Optional<AttendanceEvidence> pendingEvidence = evidenceRepository != null
                    ? evidenceRepository.findTopByAttendanceIdOrderByCreatedAtDesc(pendingAtt.getId())
                    : Optional.empty();
            return new MyAttendanceResponse(
                    "PENDING",
                    null,
                    attemptCount,
                    MAX_COUNTED_ATTEMPTS,
                    remainingAttempts,
                    remainingAttempts > 0,
                    pendingEvidence.map(AttendanceEvidence::getId).orElse(null),
                    pendingEvidence.map(AttendanceEvidence::getCreatedAt).orElse(pendingAtt.getRecordedAt()),
                    null,
                    pendingEvidence.map(AttendanceEvidence::isProxy).orElse(null)
            );
        }

        Optional<Attendance> rejected = attendanceRepository
                .findTopByEventIdAndStudentIdAndStatusOrderByRecordedAtDescCreatedAtDesc(eventId, studentId, "REJECTED");
        if (rejected.isPresent()) {
            Attendance rejectedAtt = rejected.get();
            Optional<AttendanceEvidence> rejectedEvidence = evidenceRepository != null
                    ? evidenceRepository.findTopByAttendanceIdOrderByCreatedAtDesc(rejectedAtt.getId())
                    : Optional.empty();
            String reason = rejectedEvidence.map(AttendanceEvidence::getRejectionReason).orElse(null);
            if (!SUPERSEDED_BY_ACCEPTED.equals(reason)) {
                return new MyAttendanceResponse(
                        "REJECTED",
                        null,
                        attemptCount,
                        MAX_COUNTED_ATTEMPTS,
                        remainingAttempts,
                        remainingAttempts > 0,
                        rejectedEvidence.map(AttendanceEvidence::getId).orElse(null),
                        rejectedEvidence.map(AttendanceEvidence::getCreatedAt).orElse(rejectedAtt.getRecordedAt()),
                        reason,
                        rejectedEvidence.map(AttendanceEvidence::isProxy).orElse(null)
                );
            }
        }

        return new MyAttendanceResponse(
                "NOT_CHECKED_IN",
                null,
                attemptCount,
                MAX_COUNTED_ATTEMPTS,
                remainingAttempts,
                remainingAttempts > 0
        );
    }

    public CheckInResult checkInWithQr(
            UUID eventId,
            String idempotencyKey,
            CheckInRequest request,
            String traceId
    ) {
        String method = "DYNAMIC_QR";
        String rawToken = request != null ? request.token() : null;
        String payloadHash = computeQrPayloadHash(rawToken);

        return executeStudentCheckIn(
                eventId,
                method,
                AttendanceMethod.DYNAMIC_QR,
                idempotencyKey,
                payloadHash,
                traceId,
                (ctx, event) -> verifyAndRecordQr(ctx, event, rawToken)
        );
    }

    public CheckInResult checkInWithGps(
            UUID eventId,
            String idempotencyKey,
            GpsCheckInRequest request,
            String traceId
    ) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("STUDENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        validateIdempotencyKey(idempotencyKey);

        try {
            gpsVerificationService.validateStudentRequest(request);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, ex.getMessage());
        }

        String method = "GPS";
        String payloadHash = computeGpsPayloadHash(request);

        return executeStudentCheckIn(
                eventId,
                method,
                AttendanceMethod.GPS,
                idempotencyKey,
                payloadHash,
                traceId,
                (ctx, event) -> verifyAndRecordGps(ctx, event, request)
        );
    }

    public CheckInResult checkInWithEvidence(
            UUID eventId,
            String idempotencyKey,
            byte[] fileBytes,
            String traceId
    ) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("STUDENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        validateIdempotencyKey(idempotencyKey);

        if (evidenceRepository == null || evidenceStoragePort == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Hệ thống lưu trữ minh chứng chưa được cấu hình.");
        }

        String method = "EVIDENCE";
        UUID studentId = currentUser.userId();
        String payloadHash = computeEvidencePayloadHash(fileBytes);

        Optional<AttendanceAttempt> fastCached = findCachedAttempt(eventId, studentId, idempotencyKey);
        if (fastCached.isPresent()) {
            return cachedResult(fastCached.get(), method, payloadHash, true);
        }

        EvidenceFileValidator.ValidationResult fileValidation = evidenceFileValidator.validate(fileBytes);
        UUID evidenceId = UUID.randomUUID();
        AtomicReference<String> writtenStorageKey = new AtomicReference<>(null);
        AtomicBoolean shouldCleanupWrittenFile = new AtomicBoolean(false);

        if (fileValidation.valid()) {
            Instant preCheckNow = Instant.now(clock);
            Optional<Event> preCheckEvent = eventRepository.findById(eventId);
            if (preCheckEvent.isPresent() && canPreWriteEvidence(preCheckEvent.get(), studentId, preCheckNow)) {
                String candidateKey = evidenceFileValidator.generateStorageKey(evidenceId, fileValidation.extension());
                evidenceStoragePort.put(candidateKey, fileBytes);
                writtenStorageKey.set(candidateKey);
            }
        }

        CheckInExecution execution;
        try {
            execution = executeInTransaction(() -> {
                Optional<AttendanceAttempt> cached = findCachedAttempt(eventId, studentId, idempotencyKey);
                if (cached.isPresent()) {
                    shouldCleanupWrittenFile.set(true);
                    return CheckInExecution.of(cachedResult(cached.get(), method, payloadHash, true));
                }

                Event event = eventRepository.findById(eventId)
                        .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

                acquireStudentEventLock(eventId, studentId);

                cached = findCachedAttempt(eventId, studentId, idempotencyKey);
                if (cached.isPresent()) {
                    shouldCleanupWrittenFile.set(true);
                    return CheckInExecution.of(cachedResult(cached.get(), method, payloadHash, true));
                }

                entityManager.refresh(event);
                Instant now = Instant.now(clock);
                CheckInContext ctx = new CheckInContext(
                        eventId, studentId, method, idempotencyKey, payloadHash, now, traceId
                );
                Map<String, Object> baseDetails = Map.of("eventId", eventId.toString());

                if (event.getStatus() != EventStatus.PUBLISHED) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(ctx, ErrorCode.EVENT_NOT_PUBLISHED, false, "REJECTED", baseDetails);
                }

                Instant effectiveDeadline = resolveEvidenceDeadline(event);
                if (event.isAttendanceManuallyClosedAt(now) || now.isBefore(event.getAttendanceOpenAt())
                        || now.isAfter(effectiveDeadline)) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(ctx, ErrorCode.ATTENDANCE_NOT_OPEN, false, "REJECTED", baseDetails);
                }

                boolean hasRegistration = registrationRepository.findActiveByEventAndStudent(eventId, studentId)
                        .map(registration -> registration.getStatus() == RegistrationStatus.REGISTERED)
                        .orElse(false);
                if (!hasRegistration) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(ctx, ErrorCode.NOT_REGISTERED, false, "DENIED", baseDetails);
                }

                if (attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "ACCEPTED")) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(ctx, ErrorCode.ALREADY_CHECKED_IN, false, "REJECTED", baseDetails);
                }

                if (attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, studentId, "PENDING")) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(ctx, ErrorCode.VERSION_CONFLICT, false, "REJECTED", baseDetails);
                }

                if (!fileValidation.valid()) {
                    shouldCleanupWrittenFile.set(true);
                    Map<String, Object> fileAuditDetails = new HashMap<>(baseDetails);
                    if (fileValidation.failureReason() != null) {
                        fileAuditDetails.put("validationReason", fileValidation.failureReason());
                    }
                    return reject(ctx, ErrorCode.INVALID_EVIDENCE_FILE, false, "REJECTED", fileAuditDetails);
                }

                String storageKey = writtenStorageKey.get();
                if (storageKey == null) {
                    storageKey = evidenceFileValidator.generateStorageKey(evidenceId, fileValidation.extension());
                    evidenceStoragePort.put(storageKey, fileBytes);
                    writtenStorageKey.set(storageKey);
                }

                Attendance attendance = new Attendance(
                        UUID.randomUUID(), eventId, studentId, method, "PENDING", now
                );
                attendance.setCreatedAt(now);
                attendanceRepository.saveAndFlush(attendance);

                AttendanceEvidence evidence = new AttendanceEvidence(
                        evidenceId,
                        attendance.getId(),
                        eventId,
                        studentId,
                        studentId,
                        false,
                        storageKey,
                        fileValidation.mimeType(),
                        fileValidation.fileSizeBytes(),
                        now
                );
                evidenceRepository.saveAndFlush(evidence);

                EvidenceCheckInResponse response = new EvidenceCheckInResponse(
                        attendance.getId(),
                        evidence.getId(),
                        "PENDING"
                );
                String responseBody = serialize(response);
                AttendanceAttempt attempt = attemptService.recordAttempt(
                        eventId,
                        studentId,
                        method,
                        idempotencyKey,
                        payloadHash,
                        "ACCEPTED",
                        null,
                        false,
                        HttpStatus.CREATED.value(),
                        responseBody
                );

                CheckInResult result = persistedResult(attempt);
                AuditEntry auditEntry = new AuditEntry(
                        studentId,
                        "STUDENT",
                        "ATTENDANCE_EVIDENCE_SUBMIT",
                        "ATTENDANCE",
                        attendance.getId().toString(),
                        "SUCCESS",
                        null,
                        Map.of(
                                "eventId", eventId.toString(),
                                "attendanceId", attendance.getId().toString(),
                                "evidenceId", evidence.getId().toString(),
                                "mimeType", fileValidation.mimeType(),
                                "fileSizeBytes", fileValidation.fileSizeBytes()
                        ),
                        traceId
                );

                return CheckInExecution.of(result, auditEntry);
            });
        } catch (ApiException ex) {
            cleanupEvidenceFile(writtenStorageKey.get(), false);
            throw ex;
        } catch (TransactionException ex) {
            // Trạng thái commit có thể mơ hồ: chỉ xóa tệp nếu xác nhận chưa được gắn vào DB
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

    public CheckInResult checkInWithProxyEvidence(
            UUID eventId,
            String idempotencyKey,
            String rawTargetStudentId,
            String rawStudentCode,
            byte[] fileBytes,
            String traceId
    ) {
        return checkInWithProxyEvidence(
                eventId, idempotencyKey, rawTargetStudentId, rawStudentCode, null, fileBytes, traceId
        );
    }

    public CheckInResult checkInWithProxyEvidence(
            UUID eventId,
            String idempotencyKey,
            String rawTargetStudentId,
            String rawStudentCode,
            String rawReason,
            byte[] fileBytes,
            String traceId
    ) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("STUDENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        validateIdempotencyKey(idempotencyKey);

        if (rawReason != null && !rawReason.isBlank()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Trường reason không được hỗ trợ cho điểm danh hộ trong phiên bản hiện tại.",
                    Map.of("fields", Map.of("reason", "Trường reason không được lưu và không được chấp nhận ở phiên bản hiện tại."))
            );
        }

        if (evidenceRepository == null || evidenceStoragePort == null || appUserRepository == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Hệ thống lưu trữ minh chứng hộ chưa được cấu hình.");
        }

        // Bước 1: Kiểm tra cú pháp đầu vào trước (chưa tra cứu bảng người dùng để chống dò MSSV)
        ParsedProxyTargetInput targetInput = parseProxyTargetInput(rawTargetStudentId, rawStudentCode);

        // Bước 2: Kiểm tra sự kiện và quyền tham gia (REGISTERED) của người nộp TRƯỚC KHI tra cứu MSSV mục tiêu
        UUID submitterId = currentUser.userId();
        Event preCheckEvent = eventRepository.findById(eventId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (preCheckEvent.getStatus() != EventStatus.PUBLISHED) {
            throw new ApiException(ErrorCode.EVENT_NOT_PUBLISHED);
        }
        boolean submitterPreRegistered = registrationRepository.findActiveByEventAndStudent(eventId, submitterId)
                .map(registration -> registration.getStatus() == RegistrationStatus.REGISTERED)
                .orElse(false);
        if (!submitterPreRegistered) {
            throw new ApiException(
                    ErrorCode.NOT_REGISTERED,
                    "Bạn chưa có suất đăng ký chính thức cho sự kiện này nên không thể điểm danh hộ.",
                    Map.of("reason", "SUBMITTER_NOT_REGISTERED")
            );
        }

        // Bước 3: Tra cứu sinh viên mục tiêu và thống nhất lỗi 404 cho mọi mục tiêu ngoài phạm vi sự kiện
        String method = "PROXY_EVIDENCE";
        AppUser targetStudent = resolveProxyTargetStudent(eventId, submitterId, targetInput);
        UUID targetStudentId = targetStudent.getId();
        String payloadHash = computeProxyEvidencePayloadHash(targetStudentId, fileBytes);

        Optional<AttendanceAttempt> fastCached = findCachedAttempt(eventId, submitterId, idempotencyKey);
        if (fastCached.isPresent()) {
            return cachedResult(fastCached.get(), method, payloadHash, true);
        }

        EvidenceFileValidator.ValidationResult fileValidation = evidenceFileValidator.validate(fileBytes);
        UUID evidenceId = UUID.randomUUID();
        AtomicReference<String> writtenStorageKey = new AtomicReference<>(null);
        AtomicBoolean shouldCleanupWrittenFile = new AtomicBoolean(false);

        if (fileValidation.valid()) {
            Instant preCheckNow = Instant.now(clock);
            if (canPreWriteProxyEvidence(preCheckEvent, targetStudentId, preCheckNow)) {
                String candidateKey = evidenceFileValidator.generateStorageKey(evidenceId, fileValidation.extension());
                evidenceStoragePort.put(candidateKey, fileBytes);
                writtenStorageKey.set(candidateKey);
            }
        }

        CheckInExecution execution;
        try {
            execution = executeInTransaction(() -> {
                Optional<AttendanceAttempt> cached = findCachedAttempt(eventId, submitterId, idempotencyKey);
                if (cached.isPresent()) {
                    shouldCleanupWrittenFile.set(true);
                    return CheckInExecution.of(cachedResult(cached.get(), method, payloadHash, true));
                }

                Event event = eventRepository.findById(eventId)
                        .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

                // Khóa 2 cặp (event, submitter) và (event, target) theo thứ tự UUID chuẩn hóa để chống deadlock chéo
                acquireStudentEventLocks(eventId, submitterId, targetStudentId);

                cached = findCachedAttempt(eventId, submitterId, idempotencyKey);
                if (cached.isPresent()) {
                    shouldCleanupWrittenFile.set(true);
                    return CheckInExecution.of(cachedResult(cached.get(), method, payloadHash, true));
                }

                entityManager.refresh(event);
                Instant now = Instant.now(clock);
                CheckInContext ctx = new CheckInContext(
                        eventId, submitterId, method, idempotencyKey, payloadHash, now, traceId
                );
                Map<String, Object> baseDetails = Map.of(
                        "eventId", eventId.toString(),
                        "targetStudentId", targetStudentId.toString(),
                        "submittedBy", submitterId.toString(),
                        "isProxy", true
                );

                if (event.getStatus() != EventStatus.PUBLISHED) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(ctx, ErrorCode.EVENT_NOT_PUBLISHED, false, "REJECTED", baseDetails);
                }

                Instant effectiveDeadline = resolveEvidenceDeadline(event);
                if (event.isAttendanceManuallyClosedAt(now) || now.isBefore(event.getAttendanceOpenAt())
                        || now.isAfter(effectiveDeadline)) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(ctx, ErrorCode.ATTENDANCE_NOT_OPEN, false, "REJECTED", baseDetails);
                }

                boolean submitterRegistered = registrationRepository.findActiveByEventAndStudent(eventId, submitterId)
                        .map(registration -> registration.getStatus() == RegistrationStatus.REGISTERED)
                        .orElse(false);
                if (!submitterRegistered) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(
                            ctx,
                            ErrorCode.NOT_REGISTERED,
                            false,
                            "DENIED",
                            baseDetails,
                            Map.of("reason", "SUBMITTER_NOT_REGISTERED"),
                            "Bạn chưa có suất đăng ký chính thức cho sự kiện này nên không thể điểm danh hộ."
                    );
                }

                boolean targetRegistered = registrationRepository.findActiveByEventAndStudent(eventId, targetStudentId)
                        .map(registration -> registration.getStatus() == RegistrationStatus.REGISTERED)
                        .orElse(false);
                if (!targetRegistered) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(
                            ctx,
                            ErrorCode.NOT_FOUND,
                            false,
                            "DENIED",
                            baseDetails,
                            Map.of(),
                            TARGET_OUT_OF_SCOPE_MESSAGE
                    );
                }

                if (attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, targetStudentId, "ACCEPTED")) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(
                            ctx,
                            ErrorCode.ALREADY_CHECKED_IN,
                            false,
                            "REJECTED",
                            baseDetails,
                            Map.of(),
                            "Sinh viên này đã được ghi nhận điểm danh hợp lệ cho sự kiện."
                    );
                }

                if (attendanceRepository.existsByEventIdAndStudentIdAndStatus(eventId, targetStudentId, "PENDING")) {
                    shouldCleanupWrittenFile.set(true);
                    return reject(
                            ctx,
                            ErrorCode.VERSION_CONFLICT,
                            false,
                            "REJECTED",
                            baseDetails,
                            Map.of(),
                            "Sinh viên này đã có một hồ sơ minh chứng đang chờ Ban cán sự duyệt."
                    );
                }

                if (!fileValidation.valid()) {
                    shouldCleanupWrittenFile.set(true);
                    Map<String, Object> fileAuditDetails = new HashMap<>(baseDetails);
                    if (fileValidation.failureReason() != null) {
                        fileAuditDetails.put("validationReason", fileValidation.failureReason());
                    }
                    return reject(ctx, ErrorCode.INVALID_EVIDENCE_FILE, false, "REJECTED", fileAuditDetails);
                }

                String storageKey = writtenStorageKey.get();
                if (storageKey == null) {
                    storageKey = evidenceFileValidator.generateStorageKey(evidenceId, fileValidation.extension());
                    evidenceStoragePort.put(storageKey, fileBytes);
                    writtenStorageKey.set(storageKey);
                }

                Attendance attendance = new Attendance(
                        UUID.randomUUID(), eventId, targetStudentId, method, "PENDING", now
                );
                attendance.setCreatedAt(now);
                attendanceRepository.saveAndFlush(attendance);

                AttendanceEvidence evidence = new AttendanceEvidence(
                        evidenceId,
                        attendance.getId(),
                        eventId,
                        targetStudentId,
                        submitterId,
                        true,
                        storageKey,
                        fileValidation.mimeType(),
                        fileValidation.fileSizeBytes(),
                        now
                );
                evidenceRepository.saveAndFlush(evidence);

                ProxyEvidenceCheckInResponse response = new ProxyEvidenceCheckInResponse(
                        attendance.getId(),
                        evidence.getId(),
                        "PENDING",
                        true
                );
                String responseBody = serialize(response);
                AttendanceAttempt attempt = attemptService.recordAttempt(
                        eventId,
                        submitterId,
                        method,
                        idempotencyKey,
                        payloadHash,
                        "ACCEPTED",
                        null,
                        false,
                        HttpStatus.CREATED.value(),
                        responseBody
                );

                CheckInResult result = persistedResult(attempt);
                AuditEntry auditEntry = new AuditEntry(
                        submitterId,
                        "STUDENT",
                        "ATTENDANCE_PROXY_SUBMIT",
                        "ATTENDANCE",
                        attendance.getId().toString(),
                        "SUCCESS",
                        null,
                        Map.of(
                                "eventId", eventId.toString(),
                                "attendanceId", attendance.getId().toString(),
                                "evidenceId", evidence.getId().toString(),
                                "targetStudentId", targetStudentId.toString(),
                                "submittedBy", submitterId.toString(),
                                "isProxy", true,
                                "mimeType", fileValidation.mimeType(),
                                "fileSizeBytes", fileValidation.fileSizeBytes()
                        ),
                        traceId
                );

                return CheckInExecution.of(result, auditEntry);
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

    private ParsedProxyTargetInput parseProxyTargetInput(String rawTargetStudentId, String rawStudentCode) {
        String trimmedTargetId = rawTargetStudentId != null ? rawTargetStudentId.trim() : "";
        String trimmedStudentCode = rawStudentCode != null ? rawStudentCode.trim() : "";
        if (trimmedTargetId.isEmpty() && trimmedStudentCode.isEmpty()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Vui lòng cung cấp mã sinh viên (studentCode) hoặc targetStudentId cần điểm danh hộ.",
                    Map.of("fields", Map.of("studentCode", "Thiếu thông tin sinh viên cần điểm danh hộ."))
            );
        }

        UUID parsedTargetId = null;
        if (!trimmedTargetId.isEmpty()) {
            try {
                parsedTargetId = UUID.fromString(trimmedTargetId);
            } catch (IllegalArgumentException ex) {
                throw new ApiException(
                        ErrorCode.VALIDATION_FAILED,
                        "Mã định danh targetStudentId không đúng định dạng UUID.",
                        Map.of("fields", Map.of("targetStudentId", "Giá trị targetStudentId phải là UUID hợp lệ."))
                );
            }
        }
        return new ParsedProxyTargetInput(parsedTargetId, trimmedStudentCode);
    }

    private AppUser resolveProxyTargetStudent(UUID eventId, UUID submitterId, ParsedProxyTargetInput input) {
        AppUser byId = null;
        if (input.targetStudentId() != null) {
            byId = appUserRepository.findById(input.targetStudentId())
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, TARGET_OUT_OF_SCOPE_MESSAGE));
        }

        AppUser byCode = null;
        if (!input.studentCode().isEmpty()) {
            byCode = appUserRepository.findByStudentCode(input.studentCode())
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, TARGET_OUT_OF_SCOPE_MESSAGE));
        }

        if (byId != null && byCode != null && !byId.getId().equals(byCode.getId())) {
            requireRegisteredProxyTarget(eventId, byId);
            requireRegisteredProxyTarget(eventId, byCode);
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "targetStudentId và studentCode không khớp cùng một sinh viên.",
                    Map.of("fields", Map.of("studentCode", "targetStudentId và studentCode trỏ tới hai tài khoản khác nhau."))
            );
        }

        AppUser target = byId != null ? byId : byCode;
        requireRegisteredProxyTarget(eventId, target);

        if (target.getId().equals(submitterId)) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Không thể tự điểm danh hộ cho chính mình. Vui lòng dùng chức năng nộp ảnh minh chứng cá nhân.",
                    Map.of("reason", SELF_PROXY_NOT_ALLOWED)
            );
        }

        return target;
    }

    private void requireRegisteredProxyTarget(UUID eventId, AppUser target) {
        if (target == null || target.getRoles() == null || !target.getRoles().contains("STUDENT")) {
            throw new ApiException(ErrorCode.NOT_FOUND, TARGET_OUT_OF_SCOPE_MESSAGE);
        }
        boolean targetRegistered = registrationRepository.findActiveByEventAndStudent(eventId, target.getId())
                .map(registration -> registration.getStatus() == RegistrationStatus.REGISTERED)
                .orElse(false);
        if (!targetRegistered) {
            throw new ApiException(ErrorCode.NOT_FOUND, TARGET_OUT_OF_SCOPE_MESSAGE);
        }

    }

    private record ParsedProxyTargetInput(UUID targetStudentId, String studentCode) {}

    private CheckInResult executeStudentCheckIn(
            UUID eventId,
            String method,
            AttendanceMethod expectedMethod,
            String idempotencyKey,
            String payloadHash,
            String traceId,
            BiFunction<CheckInContext, Event, CheckInExecution> methodSpecificCheckIn
    ) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.hasRole("STUDENT")) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        validateIdempotencyKey(idempotencyKey);

        UUID studentId = currentUser.userId();

        // Giải phóng DB connection + advisory lock #1 TRƯỚC khi auditService.record (REQUIRES_NEW)
        // mở connection #2 để tránh cạn HikariCP pool dưới tải đồng thời (A-QE8-01).
        CheckInExecution execution = executeInTransaction(() -> {
            Optional<AttendanceAttempt> cached = findCachedAttempt(eventId, studentId, idempotencyKey);
            if (cached.isPresent()) {
                return CheckInExecution.of(cachedResult(cached.get(), method, payloadHash));
            }

            Event event = eventRepository.findById(eventId)
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

            // Serialize only requests for the same event/student pair. This closes the
            // check-then-insert races for both idempotency and accepted attendance.
            acquireStudentEventLock(eventId, studentId);

            cached = findCachedAttempt(eventId, studentId, idempotencyKey);
            if (cached.isPresent()) {
                return CheckInExecution.of(cachedResult(cached.get(), method, payloadHash));
            }

            entityManager.refresh(event);
            Instant now = Instant.now(clock);
            CheckInContext ctx = new CheckInContext(
                    eventId, studentId, method, idempotencyKey, payloadHash, now, traceId
            );

            Optional<CheckInExecution> rejected = evaluateCommonGates(ctx, event, expectedMethod);
            if (rejected.isPresent()) {
                return rejected.get();
            }

            return methodSpecificCheckIn.apply(ctx, event);
        });

        recordAuditOutsideTransaction(execution.audit());
        return execution.result();
    }

    private Optional<CheckInExecution> evaluateCommonGates(
            CheckInContext ctx,
            Event event,
            AttendanceMethod expectedMethod
    ) {
        Map<String, Object> baseDetails = Map.of("eventId", ctx.eventId().toString());

        if (event.getStatus() != EventStatus.PUBLISHED) {
            return Optional.of(reject(ctx, ErrorCode.EVENT_NOT_PUBLISHED, false, "REJECTED", baseDetails));
        }

        if (event.getAttendanceMethod() != expectedMethod) {
            return Optional.of(reject(ctx, ErrorCode.VALIDATION_FAILED, false, "REJECTED", baseDetails));
        }

        if (expectedMethod == AttendanceMethod.GPS) {
            try {
                gpsVerificationService.validateEventConfiguration(
                        event.getGpsLat(), event.getGpsLng(), event.getAllowedRadiusMeters()
                );
            } catch (IllegalStateException ex) {
                return Optional.of(reject(ctx, ErrorCode.GPS_NOT_CONFIGURED, false, "REJECTED", baseDetails));
            }
        }

        if (event.isAttendanceManuallyClosedAt(ctx.now()) || ctx.now().isBefore(event.getAttendanceOpenAt())
                || ctx.now().isAfter(event.getAttendanceCloseAt())) {
            return Optional.of(reject(ctx, ErrorCode.ATTENDANCE_NOT_OPEN, false, "REJECTED", baseDetails));
        }

        boolean hasRegistration = registrationRepository.findActiveByEventAndStudent(ctx.eventId(), ctx.studentId())
                .map(registration -> registration.getStatus() == RegistrationStatus.REGISTERED)
                .orElse(false);
        if (!hasRegistration) {
            return Optional.of(reject(ctx, ErrorCode.NOT_REGISTERED, false, "DENIED", baseDetails));
        }

        if (attendanceRepository.existsByEventIdAndStudentIdAndStatus(ctx.eventId(), ctx.studentId(), "ACCEPTED")) {
            return Optional.of(reject(ctx, ErrorCode.ALREADY_CHECKED_IN, false, "REJECTED", baseDetails));
        }

        long failedAttempts = attemptRepository.countByEventIdAndStudentIdAndCountedTrue(ctx.eventId(), ctx.studentId());
        if (failedAttempts >= MAX_COUNTED_ATTEMPTS) {
            return Optional.of(reject(
                    ctx,
                    ErrorCode.ATTEMPT_LIMIT_REACHED,
                    false,
                    "DENIED",
                    Map.of("eventId", ctx.eventId().toString(), "failedAttempts", failedAttempts)
            ));
        }

        return Optional.empty();
    }

    private CheckInExecution verifyAndRecordQr(CheckInContext ctx, Event event, String rawToken) {
        int rotationSeconds = qrTokenService.resolveEpochSeconds(event.getQrRotationSeconds());
        int graceSeconds = qrTokenService.resolveGraceSeconds(event.getQrGraceSeconds());
        QrTokenService.VerificationResult verification = qrTokenService.verify(
                rawToken, ctx.eventId(), ctx.now(), rotationSeconds, graceSeconds
        );
        if (!verification.isValid()) {
            return reject(
                    ctx,
                    verification.errorCode(),
                    true,
                    "REJECTED",
                    Map.of(
                            "eventId", ctx.eventId().toString(),
                            "tokenHash", qrTokenService.fingerprint(rawToken)
                    )
            );
        }

        Attendance attendance = new Attendance(
                UUID.randomUUID(), ctx.eventId(), ctx.studentId(), ctx.method(), "ACCEPTED", ctx.now()
        );
        attendance.setCreatedAt(ctx.now());
        attendanceRepository.saveAndFlush(attendance);

        int supersededPendingCount = supersedePendingEvidences(ctx.eventId(), ctx.studentId(), ctx.now());

        CheckInResponse response = new CheckInResponse("ACCEPTED", ctx.now());
        String responseBody = serialize(response);
        AttendanceAttempt attempt = attemptService.recordAttempt(
                ctx.eventId(), ctx.studentId(), ctx.method(), ctx.idempotencyKey(), ctx.payloadHash(),
                "ACCEPTED", null, false, HttpStatus.OK.value(), responseBody
        );

        CheckInResult result = persistedResult(attempt);
        Map<String, Object> acceptAuditDetails = new HashMap<>();
        acceptAuditDetails.put("eventId", ctx.eventId().toString());
        acceptAuditDetails.put("epoch", verification.epoch());
        acceptAuditDetails.put("tokenHash", qrTokenService.fingerprint(rawToken));
        if (supersededPendingCount > 0) {
            acceptAuditDetails.put("supersededPendingCount", supersededPendingCount);
        }
        AuditEntry auditEntry = new AuditEntry(
                ctx.studentId(),
                "STUDENT",
                "ATTENDANCE_QR_ACCEPT",
                "ATTENDANCE",
                attendance.getId().toString(),
                "SUCCESS",
                null,
                acceptAuditDetails,
                ctx.traceId()
        );

        return CheckInExecution.of(result, auditEntry);
    }

    private CheckInExecution verifyAndRecordGps(CheckInContext ctx, Event event, GpsCheckInRequest request) {
        GpsVerificationService.VerificationResult verification = gpsVerificationService.verify(
                request,
                event.getGpsLat(),
                event.getGpsLng(),
                event.getAllowedRadiusMeters()
        );

        if (!verification.isWithinRadius()) {
            Map<String, Object> extraDetails = Map.of(
                    "distanceMeters", verification.distanceMeters(),
                    "allowedRadiusMeters", verification.allowedRadiusMeters()
            );
            Map<String, Object> auditDetails = new HashMap<>();
            auditDetails.put("eventId", ctx.eventId().toString());
            auditDetails.put("distanceMeters", verification.distanceMeters());
            auditDetails.put("allowedRadiusMeters", verification.allowedRadiusMeters());
            auditDetails.put("accuracyMeters", request.accuracyMeters());
            return reject(ctx, ErrorCode.GPS_OUT_OF_RANGE, true, "REJECTED", auditDetails, extraDetails);
        }

        Attendance attendance = new Attendance(
                UUID.randomUUID(), ctx.eventId(), ctx.studentId(), ctx.method(), "ACCEPTED", ctx.now()
        );
        attendance.setGpsLat(request.latitude());
        attendance.setGpsLng(request.longitude());
        attendance.setGpsAccuracy(request.accuracyMeters());
        attendance.setCheckinDistanceMeters(verification.distanceMeters());
        attendance.setSuspiciousFlag(verification.isSuspicious());
        attendance.setSuspiciousReason(verification.suspiciousReason());
        attendance.setCreatedAt(ctx.now());
        attendanceRepository.saveAndFlush(attendance);

        int supersededPendingCount = supersedePendingEvidences(ctx.eventId(), ctx.studentId(), ctx.now());

        GpsCheckInResponse response = new GpsCheckInResponse(
                "ACCEPTED",
                ctx.now(),
                verification.distanceMeters(),
                verification.allowedRadiusMeters()
        );
        String responseBody = serialize(response);
        AttendanceAttempt attempt = attemptService.recordAttempt(
                ctx.eventId(), ctx.studentId(), ctx.method(), ctx.idempotencyKey(), ctx.payloadHash(),
                "ACCEPTED", null, false, HttpStatus.OK.value(), responseBody
        );

        CheckInResult result = persistedResult(attempt);

        Map<String, Object> acceptAuditDetails = new HashMap<>();
        acceptAuditDetails.put("eventId", ctx.eventId().toString());
        acceptAuditDetails.put("distanceMeters", verification.distanceMeters());
        acceptAuditDetails.put("allowedRadiusMeters", verification.allowedRadiusMeters());
        acceptAuditDetails.put("accuracyMeters", request.accuracyMeters());
        acceptAuditDetails.put("suspicious", verification.isSuspicious());
        if (verification.suspiciousReason() != null) {
            acceptAuditDetails.put("suspiciousReason", verification.suspiciousReason());
        }
        if (supersededPendingCount > 0) {
            acceptAuditDetails.put("supersededPendingCount", supersededPendingCount);
        }

        AuditEntry auditEntry = new AuditEntry(
                ctx.studentId(),
                "STUDENT",
                "ATTENDANCE_GPS_ACCEPT",
                "ATTENDANCE",
                attendance.getId().toString(),
                "SUCCESS",
                null,
                acceptAuditDetails,
                ctx.traceId()
        );

        return CheckInExecution.of(result, auditEntry);
    }

    private void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Header Idempotency-Key là bắt buộc.");
        }
        if (idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Header Idempotency-Key không được vượt quá 100 ký tự."
            );
        }
    }

    private Optional<AttendanceAttempt> findCachedAttempt(
            UUID eventId,
            UUID studentId,
            String idempotencyKey
    ) {
        return attemptRepository.findByEventIdAndStudentIdAndIdempotencyKey(
                eventId, studentId, idempotencyKey
        );
    }

    private CheckInResult cachedResult(
            AttendanceAttempt attempt,
            String expectedMethod,
            String expectedPayloadHash
    ) {
        return cachedResult(attempt, expectedMethod, expectedPayloadHash, true);
    }

    private CheckInResult cachedResult(
            AttendanceAttempt attempt,
            String expectedMethod,
            String expectedPayloadHash,
            boolean replayMode
    ) {
        if (!expectedMethod.equals(attempt.getMethod())) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Idempotency-Key đã được sử dụng cho phương thức điểm danh khác.",
                    Map.of("reason", IDEMPOTENCY_PAYLOAD_MISMATCH)
            );
        }
        if (attempt.getPayloadHash() != null
                && expectedPayloadHash != null
                && !expectedPayloadHash.equals(attempt.getPayloadHash())) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Idempotency-Key đã được sử dụng với dữ liệu điểm danh khác.",
                    Map.of("reason", IDEMPOTENCY_PAYLOAD_MISMATCH)
            );
        }
        HttpStatus status = HttpStatus.resolve(attempt.getHttpStatus());
        if (status == null) {
            throw new IllegalStateException("HTTP status đã lưu không hợp lệ: " + attempt.getHttpStatus());
        }
        if (replayMode && status == HttpStatus.CREATED) {
            status = HttpStatus.OK;
        }
        return new CheckInResult(status, attempt.getResponseBody());
    }

    private CheckInExecution reject(
            CheckInContext ctx,
            ErrorCode errorCode,
            boolean counted,
            String auditOutcome,
            Map<String, Object> auditDetails
    ) {
        return reject(ctx, errorCode, counted, auditOutcome, auditDetails, Map.of());
    }

    private CheckInExecution reject(
            CheckInContext ctx,
            ErrorCode errorCode,
            boolean counted,
            String auditOutcome,
            Map<String, Object> auditDetails,
            Map<String, Object> extraErrorDetails
    ) {
        return reject(ctx, errorCode, counted, auditOutcome, auditDetails, extraErrorDetails, null);
    }

    private CheckInExecution reject(
            CheckInContext ctx,
            ErrorCode errorCode,
            boolean counted,
            String auditOutcome,
            Map<String, Object> auditDetails,
            Map<String, Object> extraErrorDetails,
            String customMessage
    ) {
        long currentFailed = attemptRepository.countByEventIdAndStudentIdAndCountedTrue(ctx.eventId(), ctx.studentId());
        long totalFailedAfterThis = counted ? currentFailed + 1 : currentFailed;
        long remainingAttempts = Math.max(0, MAX_COUNTED_ATTEMPTS - totalFailedAfterThis);
        boolean canRetry = remainingAttempts > 0
                && errorCode != ErrorCode.ATTEMPT_LIMIT_REACHED
                && errorCode != ErrorCode.ALREADY_CHECKED_IN;

        String resolvedMethod = (ctx.method() != null && !ctx.method().isBlank()) ? ctx.method() : "DYNAMIC_QR";

        Map<String, Object> errorDetails = new HashMap<>();
        if (counted || errorCode == ErrorCode.ATTEMPT_LIMIT_REACHED) {
            errorDetails.put("method", resolvedMethod);
            errorDetails.put("attemptCount", totalFailedAfterThis);
            errorDetails.put("maxAttempts", MAX_COUNTED_ATTEMPTS);
            errorDetails.put("remainingAttempts", remainingAttempts);
            errorDetails.put("canRetry", canRetry);
        }
        if (extraErrorDetails != null && !extraErrorDetails.isEmpty()) {
            errorDetails.putAll(extraErrorDetails);
        }

        ApiError error = new ApiError(
                errorCode.name(),
                (customMessage != null && !customMessage.isBlank()) ? customMessage : errorCode.getDefaultMessage(),
                errorDetails,
                ctx.traceId(),
                ctx.now()
        );
        String responseBody = serialize(error);

        AttendanceAttempt attempt = attemptService.recordAttempt(
                ctx.eventId(),
                ctx.studentId(),
                resolvedMethod,
                ctx.idempotencyKey(),
                ctx.payloadHash(),
                "REJECTED",
                errorCode.name(),
                counted,
                errorCode.getHttpStatus().value(),
                responseBody
        );

        CheckInResult result = persistedResult(attempt);

        Map<String, Object> safeDetails = new HashMap<>(auditDetails);
        safeDetails.put("reasonCode", errorCode.name());
        String auditAction = switch (resolvedMethod) {
            case "DYNAMIC_QR" -> "ATTENDANCE_QR_REJECT";
            case "PROXY_EVIDENCE" -> "ATTENDANCE_PROXY_REJECT";
            default -> "ATTENDANCE_" + resolvedMethod + "_REJECT";
        };
        AuditEntry auditEntry = new AuditEntry(
                ctx.studentId(),
                "STUDENT",
                auditAction,
                "EVENT",
                ctx.eventId().toString(),
                auditOutcome,
                errorCode.name(),
                safeDetails,
                ctx.traceId()
        );

        return CheckInExecution.of(result, auditEntry);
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
            // Giao dịch điểm danh chính đã commit (A-QE8-01): không trả 500 lệch trạng thái về FE;
            // ghi nhận lỗi có cấu trúc (không lộ bí mật / storageKey / nội dung tệp) để cảnh báo vận hành.
            log.error(
                    "Không thể ghi audit sau khi giao dịch điểm danh đã commit [action={}, targetType={}, targetId={}, traceId={}]: {}",
                    audit.action(),
                    audit.targetType(),
                    audit.targetId(),
                    audit.requestId(),
                    ex.getMessage()
            );
        }
    }

    private CheckInResult persistedResult(AttendanceAttempt attempt) {
        attemptRepository.flush();
        entityManager.detach(attempt);
        AttendanceAttempt stored = attemptRepository.findById(attempt.getId())
                .orElseThrow(() -> new IllegalStateException("Không tìm thấy attempt vừa lưu"));
        return cachedResult(stored, stored.getMethod(), stored.getPayloadHash(), false);
    }

    static Instant resolveEvidenceDeadline(Event event) {
        if (event.getEvidenceDeadline() != null) {
            return event.getEvidenceDeadline();
        }
        return event.getAttendanceCloseAt().plus(DEFAULT_EVIDENCE_WINDOW_HOURS, ChronoUnit.HOURS);
    }

    private boolean canPreWriteEvidence(Event event, UUID studentId, Instant now) {
        if (event.getStatus() != EventStatus.PUBLISHED) {
            return false;
        }
        Instant effectiveDeadline = resolveEvidenceDeadline(event);
        if (event.isAttendanceManuallyClosedAt(now) || now.isBefore(event.getAttendanceOpenAt())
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

    private boolean canPreWriteProxyEvidence(Event event, UUID targetStudentId, Instant now) {
        // Sự kiện PUBLISHED cùng đăng ký REGISTERED của cả B và A đã được xác nhận ngay trước bước này
        Instant effectiveDeadline = resolveEvidenceDeadline(event);
        if (event.isAttendanceManuallyClosedAt(now) || now.isBefore(event.getAttendanceOpenAt())
                || now.isAfter(effectiveDeadline)) {
            return false;
        }
        if (attendanceRepository.existsByEventIdAndStudentIdAndStatus(event.getId(), targetStudentId, "ACCEPTED")) {
            return false;
        }
        return !attendanceRepository.existsByEventIdAndStudentIdAndStatus(event.getId(), targetStudentId, "PENDING");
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
                    evidence.setRejectionReason(SUPERSEDED_BY_ACCEPTED);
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
            if (checkMetadataBeforeDelete && evidenceRepository != null) {
                if (evidenceRepository.existsByStorageKey(storageKey)) {
                    return;
                }
            }
            evidenceStoragePort.delete(storageKey);
        } catch (RuntimeException ex) {
            log.warn("Không thể dọn tệp minh chứng sau lỗi: {}", ex.getMessage());
        }
    }

    private void acquireStudentEventLocks(UUID eventId, UUID firstStudentId, UUID secondStudentId) {
        if (firstStudentId.equals(secondStudentId)) {
            acquireStudentEventLock(eventId, firstStudentId);
            return;
        }
        UUID first = firstStudentId.toString().compareTo(secondStudentId.toString()) <= 0
                ? firstStudentId
                : secondStudentId;
        UUID second = first.equals(firstStudentId) ? secondStudentId : firstStudentId;
        acquireStudentEventLock(eventId, first);
        acquireStudentEventLock(eventId, second);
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

    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Không thể lưu response điểm danh", e);
        }
    }

    static String computeGpsPayloadHash(GpsCheckInRequest request) {
        String canonical = "GPS|"
                + canonicalNumber(request.latitude()) + "|"
                + canonicalNumber(request.longitude()) + "|"
                + canonicalNumber(request.accuracyMeters());
        return sha256Hex(canonical);
    }

    static String computeQrPayloadHash(String rawToken) {
        return sha256Hex("DYNAMIC_QR|" + (rawToken != null ? rawToken : ""));
    }

    static String computeEvidencePayloadHash(byte[] fileBytes) {
        String contentHash = sha256HexBytes(fileBytes != null ? fileBytes : new byte[0]);
        return sha256Hex("EVIDENCE|" + contentHash);
    }

    static String computeProxyEvidencePayloadHash(UUID targetStudentId, byte[] fileBytes) {
        String contentHash = sha256HexBytes(fileBytes != null ? fileBytes : new byte[0]);
        return sha256Hex("PROXY_EVIDENCE|" + targetStudentId + "|" + contentHash);
    }

    private static String canonicalNumber(Double value) {
        if (value == null) {
            return "null";
        }
        BigDecimal bd = BigDecimal.valueOf(value).stripTrailingZeros();
        return bd.compareTo(BigDecimal.ZERO) == 0 ? "0" : bd.toPlainString();
    }

    private static String sha256Hex(String input) {
        return sha256HexBytes(input.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256HexBytes(byte[] input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 không khả dụng", e);
        }
    }

    private record CheckInContext(
            UUID eventId,
            UUID studentId,
            String method,
            String idempotencyKey,
            String payloadHash,
            Instant now,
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

    private record CheckInExecution(CheckInResult result, AuditEntry audit) {
        static CheckInExecution of(CheckInResult result) {
            return new CheckInExecution(result, null);
        }

        static CheckInExecution of(CheckInResult result, AuditEntry audit) {
            return new CheckInExecution(result, audit);
        }
    }
}
