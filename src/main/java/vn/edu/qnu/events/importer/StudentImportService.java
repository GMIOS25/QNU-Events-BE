package vn.edu.qnu.events.importer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.ImportReport.ImportRowWarning;
import vn.edu.qnu.events.importer.ImportReport.ImportSummary;
import vn.edu.qnu.events.importer.StudentImportRepository.NewStudentInsert;
import vn.edu.qnu.events.importer.ValidatedStudentRow.RowAction;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Orchestrates QNU student CSV/XLSX import (preview and commit) and template download.
 */
@Service
public class StudentImportService {

    private static final Logger log = LoggerFactory.getLogger(StudentImportService.class);

    private static final String ENTITY_TYPE_STUDENT = "STUDENT";
    private static final String ACTOR_ROLE_ADMIN = "SYSTEM_ADMIN";
    private static final String AUDIT_ACTION_BATCH = "USER_IMPORT_BATCH";
    private static final String AUDIT_ACTION_TRANSFER = "STUDENT_CLASS_TRANSFER";
    private static final String AUDIT_TARGET_BATCH = "STUDENT_IMPORT";
    private static final String AUDIT_TARGET_USER = "USER";
    private static final int WRITE_CHUNK_SIZE = 200;

    private final StudentFileParser studentFileParser;
    private final QnuEmailGenerator qnuEmailGenerator;
    private final StudentRowValidator studentRowValidator;
    private final StudentImportRepository studentImportRepository;
    private final UnmatchablePasswordHashGenerator unmatchablePasswordHashGenerator;
    private final StudentTemplateGenerator studentTemplateGenerator;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public StudentImportService(
            StudentFileParser studentFileParser,
            QnuEmailGenerator qnuEmailGenerator,
            StudentRowValidator studentRowValidator,
            StudentImportRepository studentImportRepository,
            UnmatchablePasswordHashGenerator unmatchablePasswordHashGenerator,
            StudentTemplateGenerator studentTemplateGenerator,
            AuditService auditService,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.studentFileParser = studentFileParser;
        this.qnuEmailGenerator = qnuEmailGenerator;
        this.studentRowValidator = studentRowValidator;
        this.studentImportRepository = studentImportRepository;
        this.unmatchablePasswordHashGenerator = unmatchablePasswordHashGenerator;
        this.studentTemplateGenerator = studentTemplateGenerator;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * Parses, validates, and optionally commits student records from CSV/XLSX upload.
     */
    public ImportReport importStudents(
            MultipartFile file,
            String importModeRaw,
            boolean dryRun,
            boolean allowClassTransfer,
            String requestId
    ) {
        long startNanos = System.nanoTime();
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.isSystemAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        ImportMode mode = ImportMode.parse(importModeRaw);
        ParsedTable table = studentFileParser.parse(file);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(table.headers());

        Set<String> candidateStudentCodes = new HashSet<>();
        Set<String> candidateLowerEmails = new HashSet<>();
        collectLookupCandidates(table, mapping, candidateStudentCodes, candidateLowerEmails);

        ImportReferenceData refData = studentImportRepository.loadReferenceData(
                candidateStudentCodes,
                candidateLowerEmails
        );

        StudentRowValidator.ValidationOutcome outcome = studentRowValidator.validateAll(
                table,
                mapping,
                refData,
                mode,
                allowClassTransfer
        );

        List<ImportRowError> errors = new ArrayList<>(outcome.errors());
        List<ImportRowWarning> warnings = new ArrayList<>(outcome.warnings());

        int createdCount = 0;
        int updatedCount = 0;
        int unchangedCount = 0;

        if (dryRun) {
            for (ValidatedStudentRow row : outcome.validRows()) {
                switch (row.action()) {
                    case CREATE -> createdCount++;
                    case UPDATE -> updatedCount++;
                    case UNCHANGED, SKIP -> unchangedCount++;
                }
            }
        } else {
            Instant now = Instant.now(clock);
            String batchId = UUID.randomUUID().toString();
            List<ValidatedStudentRow> writeableRows = new ArrayList<>();
            for (ValidatedStudentRow row : outcome.validRows()) {
                if (row.action() == RowAction.CREATE || row.action() == RowAction.UPDATE) {
                    writeableRows.add(row);
                } else {
                    unchangedCount++;
                }
            }

            List<ClassTransferAudit> transfers = new ArrayList<>();
            Set<Integer> failedCommitRows = new HashSet<>();

            for (int i = 0; i < writeableRows.size(); i += WRITE_CHUNK_SIZE) {
                List<ValidatedStudentRow> chunk = writeableRows.subList(
                        i, Math.min(i + WRITE_CHUNK_SIZE, writeableRows.size())
                );
                ChunkWriteResult chunkResult = executeWriteChunk(chunk, now, errors, failedCommitRows);
                createdCount += chunkResult.createdCount();
                updatedCount += chunkResult.updatedCount();
                transfers.addAll(chunkResult.transfers());
            }

            if (!failedCommitRows.isEmpty()) {
                warnings.removeIf(w -> failedCommitRows.contains(w.rowNumber()));
            }
            errors.sort(Comparator.comparingInt(ImportRowError::rowNumber));
            warnings.sort(Comparator.comparingInt(ImportRowWarning::rowNumber));

            recordBatchAudit(
                    currentUser.userId(),
                    batchId,
                    table.fileName(),
                    mode,
                    allowClassTransfer,
                    table.rows().size(),
                    createdCount,
                    updatedCount,
                    unchangedCount,
                    errors.size(),
                    warnings.size(),
                    requestId
            );
            for (ClassTransferAudit transfer : transfers) {
                recordTransferAudit(currentUser.userId(), batchId, transfer, requestId);
            }
        }

        int validRowsCount = createdCount + updatedCount + unchangedCount;
        long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);

        ImportSummary summary = new ImportSummary(
                table.rows().size(),
                validRowsCount,
                createdCount,
                updatedCount,
                unchangedCount,
                errors.size(),
                warnings.size()
        );

        return new ImportReport(
                ENTITY_TYPE_STUDENT,
                table.fileName(),
                dryRun,
                mode,
                Instant.now(clock),
                durationMs,
                summary,
                List.copyOf(errors),
                List.copyOf(warnings)
        );
    }

    /**
     * Generates a downloadable CSV or XLSX template for student import.
     */
    public byte[] generateTemplate(String format) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.isSystemAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        String normalized = format == null ? "csv" : format.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "csv" -> studentTemplateGenerator.generateCsvTemplate();
            case "xlsx" -> studentTemplateGenerator.generateXlsxTemplate();
            default -> throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Định dạng mẫu không hợp lệ: '" + format + "'. Chỉ hỗ trợ 'csv' hoặc 'xlsx'.",
                    Map.of("fields", Map.of("format", "Chỉ chấp nhận 'csv' hoặc 'xlsx'."))
            );
        };
    }

    private void collectLookupCandidates(
            ParsedTable table,
            StudentColumnMapping mapping,
            Set<String> candidateStudentCodes,
            Set<String> candidateLowerEmails
    ) {
        for (ParsedRow row : table.rows()) {
            String studentId = mapping.rawValue(row, StudentColumnMapping.Field.STUDENT_ID).trim();
            if (!studentId.isEmpty()) {
                candidateStudentCodes.add(studentId);
            }
            String explicitQnuEmail = mapping.rawValue(row, StudentColumnMapping.Field.QNU_EMAIL).trim();
            if (!explicitQnuEmail.isEmpty()) {
                candidateLowerEmails.add(explicitQnuEmail.toLowerCase(Locale.ROOT));
            }
            String effectiveName = resolveCandidateName(row, mapping);
            if (!studentId.isEmpty() && !effectiveName.isEmpty()) {
                candidateLowerEmails.add(qnuEmailGenerator.generate(effectiveName, studentId).toLowerCase(Locale.ROOT));
            }
        }
    }

    private static String resolveCandidateName(ParsedRow row, StudentColumnMapping mapping) {
        String studentName = mapping.rawValue(row, StudentColumnMapping.Field.STUDENT_NAME).trim();
        if (!studentName.isEmpty()) {
            return studentName;
        }
        String lastName = mapping.rawValue(row, StudentColumnMapping.Field.LAST_NAME).trim();
        String firstName = mapping.rawValue(row, StudentColumnMapping.Field.FIRST_NAME).trim();
        if (!lastName.isEmpty() && !firstName.isEmpty()) {
            return lastName + " " + firstName;
        }
        return !lastName.isEmpty() ? lastName : firstName;
    }

    private ChunkWriteResult executeWriteChunk(
            List<ValidatedStudentRow> chunk,
            Instant now,
            List<ImportRowError> errors,
            Set<Integer> failedCommitRows
    ) {
        List<NewStudentInsert> inserts = new ArrayList<>();
        List<ValidatedStudentRow> updates = new ArrayList<>();
        List<ClassTransferAudit> chunkTransfers = new ArrayList<>();

        for (ValidatedStudentRow row : chunk) {
            if (row.action() == RowAction.CREATE) {
                inserts.add(new NewStudentInsert(
                        UUID.randomUUID(),
                        row,
                        unmatchablePasswordHashGenerator.generate()
                ));
            } else if (row.action() == RowAction.UPDATE) {
                updates.add(row);
                if (row.classTransferred()) {
                    chunkTransfers.add(new ClassTransferAudit(
                            row.existingUserId(),
                            row.studentCode(),
                            row.previousClassId(),
                            row.targetClassId()
                    ));
                }
            }
        }

        try {
            transactionTemplate.executeWithoutResult(status -> {
                studentImportRepository.insertNewStudentsBatch(inserts, now);
                studentImportRepository.updateExistingStudentsBatch(updates, now);
            });
            return new ChunkWriteResult(inserts.size(), updates.size(), chunkTransfers);
        } catch (DataIntegrityViolationException batchEx) {
            log.warn("Chunk commit conflict detected ({} rows), falling back to per-row commits: {}",
                    chunk.size(), mostSpecificMessage(batchEx));
            return fallbackPerRowCommit(chunk, now, errors, failedCommitRows);
        }
    }

    private ChunkWriteResult fallbackPerRowCommit(
            List<ValidatedStudentRow> chunk,
            Instant now,
            List<ImportRowError> errors,
            Set<Integer> failedCommitRows
    ) {
        int created = 0;
        int updated = 0;
        List<ClassTransferAudit> transfers = new ArrayList<>();

        for (ValidatedStudentRow row : chunk) {
            try {
                transactionTemplate.executeWithoutResult(status -> {
                    if (row.action() == RowAction.CREATE) {
                        studentImportRepository.insertNewStudent(
                                row,
                                unmatchablePasswordHashGenerator.generate(),
                                now
                        );
                    } else if (row.action() == RowAction.UPDATE) {
                        studentImportRepository.updateExistingStudent(row, now);
                    }
                });
                if (row.action() == RowAction.CREATE) {
                    created++;
                } else if (row.action() == RowAction.UPDATE) {
                    updated++;
                    if (row.classTransferred()) {
                        transfers.add(new ClassTransferAudit(
                                row.existingUserId(),
                                row.studentCode(),
                                row.previousClassId(),
                                row.targetClassId()
                        ));
                    }
                }
            } catch (DataIntegrityViolationException rowEx) {
                failedCommitRows.add(row.rowNumber());
                errors.add(toCommitConflictError(row, rowEx));
            }
        }

        return new ChunkWriteResult(created, updated, transfers);
    }

    private static ImportRowError toCommitConflictError(ValidatedStudentRow row, DataIntegrityViolationException ex) {
        String cause = mostSpecificMessage(ex).toLowerCase(Locale.ROOT);
        if (cause.contains("uq_app_user_email_lower") || cause.contains("(lower(email))")) {
            return new ImportRowError(
                    row.rowNumber(),
                    row.studentCode(),
                    "QnuEmail",
                    ImportErrorCode.ROW_DUPLICATE_QNU_EMAIL,
                    row.resolvedQnuEmail(),
                    "Email QNU '" + row.resolvedQnuEmail() + "' đã xung đột với tài khoản khác trong hệ thống."
            );
        }
        if (cause.contains("login_id")) {
            return new ImportRowError(
                    row.rowNumber(),
                    row.studentCode(),
                    "StudentID",
                    ImportErrorCode.ROW_DUPLICATE_LOGIN_ID,
                    row.studentCode(),
                    "Mã đăng nhập '" + row.studentCode() + "' đã bị tài khoản khác sử dụng."
            );
        }
        return new ImportRowError(
                row.rowNumber(),
                row.studentCode(),
                "StudentID",
                ImportErrorCode.ROW_STUDENT_ALREADY_EXISTS,
                row.studentCode(),
                "Mã sinh viên '" + row.studentCode() + "' đã tồn tại hoặc xung đột dữ liệu khi lưu."
        );
    }

    private static String mostSpecificMessage(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() != null ? current.getMessage() : "";
    }

    private void recordBatchAudit(
            UUID actorId,
            String batchId,
            String fileName,
            ImportMode mode,
            boolean allowClassTransfer,
            int totalRows,
            int createdCount,
            int updatedCount,
            int unchangedCount,
            int errorCount,
            int warningCount,
            String requestId
    ) {
        Map<String, Object> details = new HashMap<>();
        details.put("batchId", batchId);
        details.put("fileName", fileName);
        details.put("importMode", mode.name());
        details.put("allowClassTransfer", allowClassTransfer);
        details.put("totalRows", totalRows);
        details.put("createdCount", createdCount);
        details.put("updatedCount", updatedCount);
        details.put("unchangedCount", unchangedCount);
        details.put("errorCount", errorCount);
        details.put("warningCount", warningCount);

        recordAuditSafely(
                actorId,
                AUDIT_ACTION_BATCH,
                AUDIT_TARGET_BATCH,
                batchId,
                details,
                requestId
        );
    }

    private void recordTransferAudit(
            UUID actorId,
            String batchId,
            ClassTransferAudit transfer,
            String requestId
    ) {
        Map<String, Object> details = new HashMap<>();
        details.put("studentCode", transfer.studentCode());
        details.put("fromClassId", transfer.fromClassId() != null ? transfer.fromClassId().toString() : null);
        details.put("toClassId", transfer.toClassId().toString());
        details.put("batchId", batchId);

        recordAuditSafely(
                actorId,
                AUDIT_ACTION_TRANSFER,
                AUDIT_TARGET_USER,
                transfer.userId().toString(),
                details,
                requestId
        );
    }

    private void recordAuditSafely(
            UUID actorId,
            String action,
            String targetType,
            String targetId,
            Map<String, Object> details,
            String requestId
    ) {
        try {
            auditService.record(
                    actorId,
                    ACTOR_ROLE_ADMIN,
                    action,
                    targetType,
                    targetId,
                    "SUCCESS",
                    null,
                    details,
                    requestId
            );
        } catch (RuntimeException ex) {
            // Write transactions already committed; log safely without PII or secrets.
            log.error(
                    "Không thể ghi audit sau khi import đã commit [action={}, targetType={}, targetId={}, traceId={}]: {}",
                    action,
                    targetType,
                    targetId,
                    requestId,
                    ex.getMessage()
            );
        }
    }

    private record ClassTransferAudit(UUID userId, String studentCode, UUID fromClassId, UUID toClassId) {}

    private record ChunkWriteResult(int createdCount, int updatedCount, List<ClassTransferAudit> transfers) {}
}
