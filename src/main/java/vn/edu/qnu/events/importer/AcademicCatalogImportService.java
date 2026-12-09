package vn.edu.qnu.events.importer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Orchestrates UC026 CSV/XLSX imports (dry-run preview and transactional commit), audit logging,
 * and CSV/XLSX template downloads for Departments, Specializations, IntakePrograms, and Classes.
 */
@Service
public class AcademicCatalogImportService {

    private static final Logger log = LoggerFactory.getLogger(AcademicCatalogImportService.class);

    private static final String ACTOR_ROLE_ADMIN = "SYSTEM_ADMIN";
    private static final String AUDIT_ACTION_BATCH = "CATALOG_IMPORT_BATCH";
    private static final String AUDIT_ACTION_HIERARCHY = "ORG_HIERARCHY_CHANGE";
    private static final String AUDIT_TARGET_BATCH = "CATALOG_IMPORT";

    private final StudentFileParser studentFileParser;
    private final DepartmentImportValidator departmentValidator;
    private final SpecializationImportValidator specializationValidator;
    private final IntakeProgramImportValidator intakeProgramValidator;
    private final ClassImportValidator classValidator;
    private final AcademicCatalogImportRepository catalogRepository;
    private final AcademicCatalogTemplateGenerator templateGenerator;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public AcademicCatalogImportService(
            StudentFileParser studentFileParser,
            DepartmentImportValidator departmentValidator,
            SpecializationImportValidator specializationValidator,
            IntakeProgramImportValidator intakeProgramValidator,
            ClassImportValidator classValidator,
            AcademicCatalogImportRepository catalogRepository,
            AcademicCatalogTemplateGenerator templateGenerator,
            AuditService auditService,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.studentFileParser = studentFileParser;
        this.departmentValidator = departmentValidator;
        this.specializationValidator = specializationValidator;
        this.intakeProgramValidator = intakeProgramValidator;
        this.classValidator = classValidator;
        this.catalogRepository = catalogRepository;
        this.templateGenerator = templateGenerator;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public ImportReport importDepartments(
            MultipartFile file,
            String importModeRaw,
            boolean dryRun,
            String requestId
    ) {
        return importCatalog(CatalogEntityType.DEPARTMENT, file, importModeRaw, dryRun, false, requestId);
    }

    public ImportReport importSpecializations(
            MultipartFile file,
            String importModeRaw,
            boolean dryRun,
            boolean allowHierarchyChange,
            String requestId
    ) {
        return importCatalog(
                CatalogEntityType.SPECIALIZATION, file, importModeRaw, dryRun, allowHierarchyChange, requestId
        );
    }

    public ImportReport importIntakePrograms(
            MultipartFile file,
            String importModeRaw,
            boolean dryRun,
            String requestId
    ) {
        return importCatalog(CatalogEntityType.INTAKE_PROGRAM, file, importModeRaw, dryRun, false, requestId);
    }

    public ImportReport importClasses(
            MultipartFile file,
            String importModeRaw,
            boolean dryRun,
            boolean allowHierarchyChange,
            String requestId
    ) {
        return importCatalog(CatalogEntityType.CLASS, file, importModeRaw, dryRun, allowHierarchyChange, requestId);
    }

    public ImportReport importCatalog(
            CatalogEntityType entityType,
            MultipartFile file,
            String importModeRaw,
            boolean dryRun,
            boolean allowHierarchyChange,
            String requestId
    ) {
        Objects.requireNonNull(entityType, "entityType must not be null");
        long startNanos = System.nanoTime();
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.isSystemAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        ImportMode mode = ImportMode.parse(importModeRaw);
        ParsedTable table = studentFileParser.parse(file, entityType.getPreferredSheetNames());

        return switch (entityType) {
            case DEPARTMENT -> processDepartments(
                    currentUser.userId(), table, mode, dryRun, requestId, startNanos
            );
            case SPECIALIZATION -> processSpecializations(
                    currentUser.userId(), table, mode, dryRun, allowHierarchyChange, requestId, startNanos
            );
            case INTAKE_PROGRAM -> processIntakePrograms(
                    currentUser.userId(), table, mode, dryRun, requestId, startNanos
            );
            case CLASS -> processClasses(
                    currentUser.userId(), table, mode, dryRun, allowHierarchyChange, requestId, startNanos
            );
        };
    }

    public byte[] generateTemplate(CatalogEntityType entityType, String format) {
        Objects.requireNonNull(entityType, "entityType must not be null");
        String normalized = format == null ? "csv" : format.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "csv" -> templateGenerator.generateCsvTemplate(entityType);
            case "xlsx" -> templateGenerator.generateXlsxTemplate(entityType);
            default -> throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Định dạng mẫu không hợp lệ: '" + format + "'. Chỉ hỗ trợ 'csv' hoặc 'xlsx'.",
                    Map.of("fields", Map.of("format", "Chỉ chấp nhận 'csv' hoặc 'xlsx'."))
            );
        };
    }

    private ImportReport processDepartments(
            UUID actorId,
            ParsedTable table,
            ImportMode mode,
            boolean dryRun,
            String requestId,
            long startNanos
    ) {
        DepartmentColumnMapping mapping = DepartmentColumnMapping.resolve(table.headers());
        AcademicCatalogReferenceData refData = catalogRepository.loadReferenceData();
        DepartmentImportValidator.ValidationOutcome outcome = departmentValidator.validateAll(
                table, mapping, refData, mode
        );

        int createdCount = 0;
        int updatedCount = 0;
        int unchangedCount = 0;
        for (ValidatedDepartmentRow row : outcome.validRows()) {
            switch (row.action()) {
                case CREATE -> createdCount++;
                case UPDATE -> updatedCount++;
                case UNCHANGED, SKIP -> unchangedCount++;
            }
        }

        if (!dryRun) {
            Instant now = Instant.now(clock);
            String batchId = UUID.randomUUID().toString();
            transactionTemplate.executeWithoutResult(
                    status -> catalogRepository.persistDepartments(outcome.validRows(), now)
            );
            recordBatchAudit(
                    actorId, batchId, CatalogEntityType.DEPARTMENT, table.fileName(), mode, false,
                    table.rows().size(), createdCount, updatedCount, unchangedCount,
                    outcome.errors().size(), outcome.warnings().size(), requestId
            );
        }

        return buildReport(
                CatalogEntityType.DEPARTMENT, table, dryRun, mode,
                createdCount, updatedCount, unchangedCount,
                outcome.errors(), outcome.warnings(), startNanos
        );
    }

    private ImportReport processSpecializations(
            UUID actorId,
            ParsedTable table,
            ImportMode mode,
            boolean dryRun,
            boolean allowHierarchyChange,
            String requestId,
            long startNanos
    ) {
        SpecializationColumnMapping mapping = SpecializationColumnMapping.resolve(table.headers());
        AcademicCatalogReferenceData refData = catalogRepository.loadReferenceData();
        SpecializationImportValidator.ValidationOutcome outcome = specializationValidator.validateAll(
                table, mapping, refData, mode, allowHierarchyChange
        );

        int createdCount = 0;
        int updatedCount = 0;
        int unchangedCount = 0;
        for (ValidatedSpecializationRow row : outcome.validRows()) {
            switch (row.action()) {
                case CREATE -> createdCount++;
                case UPDATE -> updatedCount++;
                case UNCHANGED, SKIP -> unchangedCount++;
            }
        }

        if (!dryRun) {
            Instant now = Instant.now(clock);
            String batchId = UUID.randomUUID().toString();
            transactionTemplate.executeWithoutResult(
                    status -> catalogRepository.persistSpecializations(outcome.validRows(), now)
            );
            recordBatchAudit(
                    actorId, batchId, CatalogEntityType.SPECIALIZATION, table.fileName(), mode, allowHierarchyChange,
                    table.rows().size(), createdCount, updatedCount, unchangedCount,
                    outcome.errors().size(), outcome.warnings().size(), requestId
            );
            for (ValidatedSpecializationRow row : outcome.validRows()) {
                if (row.action() == ValidatedSpecializationRow.RowAction.UPDATE && row.hierarchyChanged()) {
                    Map<String, Object> details = new HashMap<>();
                    details.put("entityType", CatalogEntityType.SPECIALIZATION.getReportEntityType());
                    details.put("code", row.code());
                    details.put("previousDepartmentId",
                            row.previousDepartmentId() != null ? row.previousDepartmentId().toString() : null);
                    details.put("newDepartmentId",
                            row.departmentId() != null ? row.departmentId().toString() : null);
                    details.put("batchId", batchId);
                    recordAuditSafely(
                            actorId, AUDIT_ACTION_HIERARCHY, "SPECIALIZATION", row.id().toString(), details, requestId
                    );
                }
            }
        }

        return buildReport(
                CatalogEntityType.SPECIALIZATION, table, dryRun, mode,
                createdCount, updatedCount, unchangedCount,
                outcome.errors(), outcome.warnings(), startNanos
        );
    }

    private ImportReport processIntakePrograms(
            UUID actorId,
            ParsedTable table,
            ImportMode mode,
            boolean dryRun,
            String requestId,
            long startNanos
    ) {
        IntakeProgramColumnMapping mapping = IntakeProgramColumnMapping.resolve(table.headers());
        AcademicCatalogReferenceData refData = catalogRepository.loadReferenceData();
        IntakeProgramImportValidator.ValidationOutcome outcome = intakeProgramValidator.validateAll(
                table, mapping, refData, mode
        );

        int createdCount = 0;
        int updatedCount = 0;
        int unchangedCount = 0;
        for (ValidatedIntakeProgramRow row : outcome.validRows()) {
            switch (row.action()) {
                case CREATE -> createdCount++;
                case UPDATE -> updatedCount++;
                case UNCHANGED, SKIP -> unchangedCount++;
            }
        }

        if (!dryRun) {
            Instant now = Instant.now(clock);
            String batchId = UUID.randomUUID().toString();
            transactionTemplate.executeWithoutResult(
                    status -> catalogRepository.persistIntakePrograms(outcome.validRows(), now)
            );
            recordBatchAudit(
                    actorId, batchId, CatalogEntityType.INTAKE_PROGRAM, table.fileName(), mode, false,
                    table.rows().size(), createdCount, updatedCount, unchangedCount,
                    outcome.errors().size(), outcome.warnings().size(), requestId
            );
        }

        return buildReport(
                CatalogEntityType.INTAKE_PROGRAM, table, dryRun, mode,
                createdCount, updatedCount, unchangedCount,
                outcome.errors(), outcome.warnings(), startNanos
        );
    }

    private ImportReport processClasses(
            UUID actorId,
            ParsedTable table,
            ImportMode mode,
            boolean dryRun,
            boolean allowHierarchyChange,
            String requestId,
            long startNanos
    ) {
        ClassColumnMapping mapping = ClassColumnMapping.resolve(table.headers());
        AcademicCatalogReferenceData refData = catalogRepository.loadReferenceData();
        ClassImportValidator.ValidationOutcome outcome = classValidator.validateAll(
                table, mapping, refData, mode, allowHierarchyChange
        );

        int createdCount = 0;
        int updatedCount = 0;
        int unchangedCount = 0;
        for (ValidatedClassRow row : outcome.validRows()) {
            switch (row.action()) {
                case CREATE -> createdCount++;
                case UPDATE -> updatedCount++;
                case UNCHANGED, SKIP -> unchangedCount++;
            }
        }

        if (!dryRun) {
            Instant now = Instant.now(clock);
            String batchId = UUID.randomUUID().toString();
            transactionTemplate.executeWithoutResult(
                    status -> catalogRepository.persistClasses(outcome.validRows(), now)
            );
            recordBatchAudit(
                    actorId, batchId, CatalogEntityType.CLASS, table.fileName(), mode, allowHierarchyChange,
                    table.rows().size(), createdCount, updatedCount, unchangedCount,
                    outcome.errors().size(), outcome.warnings().size(), requestId
            );
            for (ValidatedClassRow row : outcome.validRows()) {
                if (row.action() == ValidatedClassRow.RowAction.UPDATE && row.hierarchyChanged()) {
                    Map<String, Object> details = new HashMap<>();
                    details.put("entityType", CatalogEntityType.CLASS.getReportEntityType());
                    details.put("code", row.code());
                    details.put("previousDepartmentId",
                            row.previousDepartmentId() != null ? row.previousDepartmentId().toString() : null);
                    details.put("newDepartmentId",
                            row.departmentId() != null ? row.departmentId().toString() : null);
                    details.put("previousSpecializationId",
                            row.previousSpecializationId() != null ? row.previousSpecializationId().toString() : null);
                    details.put("newSpecializationId",
                            row.specializationId() != null ? row.specializationId().toString() : null);
                    details.put("batchId", batchId);
                    recordAuditSafely(
                            actorId, AUDIT_ACTION_HIERARCHY, "CLASS", row.id().toString(), details, requestId
                    );
                }
            }
        }

        return buildReport(
                CatalogEntityType.CLASS, table, dryRun, mode,
                createdCount, updatedCount, unchangedCount,
                outcome.errors(), outcome.warnings(), startNanos
        );
    }

    private ImportReport buildReport(
            CatalogEntityType entityType,
            ParsedTable table,
            boolean dryRun,
            ImportMode mode,
            int createdCount,
            int updatedCount,
            int unchangedCount,
            List<ImportRowError> errors,
            List<ImportRowWarning> warnings,
            long startNanos
    ) {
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
                entityType.getReportEntityType(),
                table.fileName(),
                dryRun,
                mode,
                Instant.now(clock),
                durationMs,
                summary,
                errors,
                warnings
        );
    }

    private void recordBatchAudit(
            UUID actorId,
            String batchId,
            CatalogEntityType entityType,
            String fileName,
            ImportMode mode,
            boolean allowHierarchyChange,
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
        details.put("entityType", entityType.getReportEntityType());
        details.put("fileName", fileName);
        details.put("importMode", mode.name());
        details.put("allowHierarchyChange", allowHierarchyChange);
        details.put("totalRows", totalRows);
        details.put("createdCount", createdCount);
        details.put("updatedCount", updatedCount);
        details.put("unchangedCount", unchangedCount);
        details.put("errorCount", errorCount);
        details.put("warningCount", warningCount);

        recordAuditSafely(actorId, AUDIT_ACTION_BATCH, AUDIT_TARGET_BATCH, batchId, details, requestId);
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
            log.error(
                    "Không thể ghi audit sau khi import danh mục đã commit [action={}, targetType={}, targetId={}, traceId={}]: {}",
                    action,
                    targetType,
                    targetId,
                    requestId,
                    ex.getMessage()
            );
        }
    }
}
