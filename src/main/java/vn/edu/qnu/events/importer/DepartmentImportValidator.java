package vn.edu.qnu.events.importer;

import org.springframework.stereotype.Component;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.DeptRef;
import vn.edu.qnu.events.importer.CatalogHierarchySupport.CycleCascadeResult;
import vn.edu.qnu.events.importer.CatalogHierarchySupport.HierarchyNode;
import vn.edu.qnu.events.importer.DepartmentColumnMapping.Field;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.ImportReport.ImportRowWarning;
import vn.edu.qnu.events.importer.ValidatedDepartmentRow.RowAction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 2-pass validator for {@code org_department} imports ({@code REQ-DATA-009}):
 * Pass 1 validates row formats, NFC/[code] normalization, UUID v5 generation, and intra-file/DB uniqueness;
 * Pass 2 resolves intra-file + DB parent links regardless of row order and detects hierarchy cycles.
 */
@Component
public class DepartmentImportValidator {

    private static final int MAX_NAME_LENGTH = 150;
    private static final int MAX_RAW_NAME_LENGTH = 180;
    private static final Pattern DEPT_CODE_PATTERN = Pattern.compile("^[A-Z0-9ĐÐ_-]{2,30}$");

    public record ValidationOutcome(
            List<ValidatedDepartmentRow> validRows,
            List<ImportRowError> errors,
            List<ImportRowWarning> warnings
    ) {
        public ValidationOutcome {
            validRows = validRows == null ? List.of() : List.copyOf(validRows);
            errors = errors == null ? List.of() : List.copyOf(errors);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    public ValidationOutcome validateAll(
            ParsedTable table,
            DepartmentColumnMapping mapping,
            AcademicCatalogReferenceData refData,
            ImportMode importMode
    ) {
        Objects.requireNonNull(table, "table must not be null");
        Objects.requireNonNull(mapping, "mapping must not be null");
        Objects.requireNonNull(refData, "refData must not be null");

        ImportMode effectiveMode = importMode != null ? importMode : ImportMode.UPSERT;
        List<ImportRowError> errors = new ArrayList<>();
        List<Pass1Candidate> pass1Candidates = new ArrayList<>();

        Map<String, Integer> seenCodes = new HashMap<>();
        Map<UUID, String> seenUuidToCode = new HashMap<>();

        for (ParsedRow row : table.rows()) {
            validatePass1(row, table.headers(), mapping, refData, effectiveMode,
                    seenCodes, seenUuidToCode, pass1Candidates, errors);
        }

        // Build candidate lookup maps (Pass-1 valid rows U DB rows)
        Map<String, CandidateLookup> lookupByCode = new HashMap<>();
        Map<UUID, CandidateLookup> lookupById = new HashMap<>();
        Map<UUID, UUID> dbParentById = new HashMap<>();
        for (DeptRef dbDept : refData.departmentsById().values()) {
            CandidateLookup lookup = new CandidateLookup(dbDept.id(), dbDept.code());
            lookupByCode.put(dbDept.code(), lookup);
            lookupById.put(dbDept.id(), lookup);
            dbParentById.put(dbDept.id(), dbDept.parentId());
        }
        for (Pass1Candidate candidate : pass1Candidates) {
            if (candidate.actionHint() == RowAction.SKIP) {
                continue;
            }
            CandidateLookup lookup = new CandidateLookup(candidate.id(), candidate.code());
            lookupByCode.put(candidate.code(), lookup);
            lookupById.put(candidate.id(), lookup);
        }

        // Pass 2a: Resolve parent references across Pass-1 valid rows U DB
        List<Pass2Resolved> pass2Resolved = new ArrayList<>();
        List<HierarchyNode> hierarchyNodes = new ArrayList<>();
        List<ValidatedDepartmentRow> skipRows = new ArrayList<>();

        for (Pass1Candidate candidate : pass1Candidates) {
            if (candidate.actionHint() == RowAction.SKIP) {
                DeptRef dbDept = candidate.existing();
                skipRows.add(new ValidatedDepartmentRow(
                        candidate.rowNumber(),
                        RowAction.SKIP,
                        dbDept.id(),
                        dbDept.code(),
                        dbDept.name(),
                        dbDept.rawName(),
                        dbDept.parentId(),
                        dbDept.isAcademicFaculty(),
                        false
                ));
                continue;
            }

            ParentResolution parentResolution = resolveParent(candidate, lookupByCode, lookupById);
            if (parentResolution.error() != null) {
                errors.add(parentResolution.error());
                continue;
            }

            UUID parentId = parentResolution.parentId();
            Pass2Resolved resolved = new Pass2Resolved(candidate, parentId);
            pass2Resolved.add(resolved);
            hierarchyNodes.add(new HierarchyNode(
                    candidate.rowNumber(),
                    candidate.code(),
                    candidate.id(),
                    parentId,
                    !candidate.parentCode().isEmpty() ? "Parent" : "ParentID",
                    !candidate.parentCode().isEmpty() ? candidate.parentCode() : candidate.rawParentId()
            ));
        }

        // Pass 2b: Cycle detection and failed-parent cascade
        CycleCascadeResult cascadeResult = CatalogHierarchySupport.detectCyclesAndCascade(
                hierarchyNodes,
                dbParentById,
                new HashSet<>(refData.departmentsById().keySet())
        );
        errors.addAll(cascadeResult.errors());

        List<ValidatedDepartmentRow> validRows = new ArrayList<>(skipRows);
        for (Pass2Resolved resolved : pass2Resolved) {
            if (cascadeResult.failedRowNumbers().contains(resolved.candidate().rowNumber())) {
                continue;
            }
            validRows.add(toValidatedRow(resolved.candidate(), resolved.parentId()));
        }

        validRows.sort(Comparator.comparingInt(ValidatedDepartmentRow::rowNumber));
        errors.sort(Comparator.comparingInt(ImportRowError::rowNumber));
        return new ValidationOutcome(validRows, errors, List.of());
    }

    private void validatePass1(
            ParsedRow row,
            List<String> headers,
            DepartmentColumnMapping mapping,
            AcademicCatalogReferenceData refData,
            ImportMode importMode,
            Map<String, Integer> seenCodes,
            Map<UUID, String> seenUuidToCode,
            List<Pass1Candidate> candidates,
            List<ImportRowError> errors
    ) {
        int rowNumber = row.rowNumber();
        String code = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.DEPARTMENT_CODE));

        ImportRowError formulaError = CatalogImportSupport.checkFormulaInjection(row, headers, code);
        if (formulaError != null) {
            errors.add(formulaError);
            return;
        }

        if (code.isEmpty()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, "", "DepartmentCode",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'DepartmentCode' (Mã khoa/đơn vị) không được để trống."));
            return;
        }
        if (!DEPT_CODE_PATTERN.matcher(code).matches()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentCode",
                    ImportErrorCode.ROW_INVALID_CODE_FORMAT, code,
                    "Mã khoa '" + code + "' không hợp lệ (2-30 ký tự chữ in hoa, số, '_', '-')."));
            return;
        }
        Integer firstRow = seenCodes.putIfAbsent(code, rowNumber);
        if (firstRow != null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentCode",
                    ImportErrorCode.ROW_DUPLICATE_CODE_IN_FILE, code,
                    "Trùng mã khoa '" + code + "' với dòng " + firstRow + " trong cùng tệp."));
            return;
        }

        String rawId = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.DEPARTMENT_ID));
        UUID explicitUuid = null;
        if (!rawId.isEmpty()) {
            if (!CatalogImportSupport.isValidUuid(rawId)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentId",
                        ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawId,
                        "DepartmentId '" + rawId + "' không đúng định dạng UUID."));
                return;
            }
            explicitUuid = UUID.fromString(rawId);
        }

        String rawName = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.DEPARTMENT_NAME));
        String cleanName = CatalogImportSupport.stripDepartmentPrefix(rawName);
        if (rawName.isEmpty() || cleanName.isEmpty()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentName",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, rawName,
                    "Trường bắt buộc 'DepartmentName' (Tên khoa/đơn vị) không được để trống."));
            return;
        }
        if (CatalogImportSupport.containsControlCharacters(rawName)) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentName",
                    ImportErrorCode.ROW_INVALID_FIELD_FORMAT, rawName,
                    "Tên khoa/đơn vị chứa ký tự điều khiển không hợp lệ."));
            return;
        }
        if (rawName.length() > MAX_RAW_NAME_LENGTH || cleanName.length() > MAX_NAME_LENGTH) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentName",
                    ImportErrorCode.ROW_FIELD_TOO_LONG, rawName,
                    "Tên khoa/đơn vị vượt quá độ dài tối đa cho phép."));
            return;
        }

        boolean isAcademicFaculty = true;
        String rawAcademic = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.IS_ACADEMIC_FACULTY));
        if (!rawAcademic.isEmpty()) {
            Boolean parsed = CatalogImportSupport.parseBooleanStrict(rawAcademic);
            if (parsed == null) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "IsAcademicFaculty",
                        ImportErrorCode.ROW_INVALID_FIELD_FORMAT, rawAcademic,
                        "Giá trị 'IsAcademicFaculty' phải là true hoặc false."));
                return;
            }
            isAcademicFaculty = parsed;
        }

        String parentCode = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.PARENT_CODE));
        String rawParentId = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.PARENT_ID));
        UUID parentUuid = null;
        if (!rawParentId.isEmpty()) {
            if (!CatalogImportSupport.isValidUuid(rawParentId)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "ParentID",
                        ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawParentId,
                        "ParentID '" + rawParentId + "' không đúng định dạng UUID."));
                return;
            }
            parentUuid = UUID.fromString(rawParentId);
        }

        DeptRef existingByCode = refData.departmentsByCode().get(code);
        if (explicitUuid != null) {
            DeptRef dbUuidOwner = refData.departmentsById().get(explicitUuid);
            if (dbUuidOwner != null && !dbUuidOwner.code().equals(code)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, rawId,
                        "DepartmentId '" + rawId + "' đã thuộc về đơn vị mã '" + dbUuidOwner.code() + "'."));
                return;
            }
            String fileUuidOwner = seenUuidToCode.get(explicitUuid);
            if (fileUuidOwner != null && !fileUuidOwner.equals(code)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, rawId,
                        "DepartmentId '" + rawId + "' bị trùng với đơn vị mã '" + fileUuidOwner + "' trong cùng tệp."));
                return;
            }
        }

        UUID resolvedId;
        if (existingByCode != null) {
            // Always preserve existing DB id on UPSERT by code to keep FK integrity intact.
            resolvedId = existingByCode.id();
        } else if (explicitUuid != null) {
            resolvedId = explicitUuid;
        } else {
            resolvedId = DeterministicUuidV5.fromName("qnu:department:" + code);
            DeptRef generatedCollision = refData.departmentsById().get(resolvedId);
            if (generatedCollision != null && !generatedCollision.code().equals(code)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, resolvedId.toString(),
                        "UUID tự sinh trùng với đơn vị mã '" + generatedCollision.code() + "'."));
                return;
            }
        }

        String previousOwner = seenUuidToCode.putIfAbsent(resolvedId, code);
        if (previousOwner != null && !previousOwner.equals(code)) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentId",
                    ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, resolvedId.toString(),
                    "DepartmentId '" + resolvedId + "' xung đột với mã '" + previousOwner + "'."));
            return;
        }

        if (existingByCode != null && importMode == ImportMode.CREATE_ONLY) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentCode",
                    ImportErrorCode.ROW_ALREADY_EXISTS, code,
                    "Đơn vị mã '" + code + "' đã tồn tại trong hệ thống (chế độ CREATE_ONLY)."));
            return;
        }

        RowAction actionHint = existingByCode == null
                ? RowAction.CREATE
                : (importMode == ImportMode.SKIP_EXISTING ? RowAction.SKIP : RowAction.UPDATE);

        candidates.add(new Pass1Candidate(
                rowNumber,
                actionHint,
                existingByCode,
                resolvedId,
                code,
                cleanName,
                rawName,
                isAcademicFaculty,
                parentCode,
                rawParentId,
                parentUuid
        ));
    }

    private ParentResolution resolveParent(
            Pass1Candidate candidate,
            Map<String, CandidateLookup> lookupByCode,
            Map<UUID, CandidateLookup> lookupById
    ) {
        String parentCode = candidate.parentCode();
        UUID parentUuid = candidate.parentUuid();
        if (parentCode.isEmpty() && parentUuid == null) {
            return new ParentResolution(null, null);
        }

        CandidateLookup byCode = !parentCode.isEmpty() ? lookupByCode.get(parentCode) : null;
        CandidateLookup byId = parentUuid != null ? lookupById.get(parentUuid) : null;

        if (!parentCode.isEmpty() && parentUuid != null) {
            if (byCode == null) {
                return new ParentResolution(null, CatalogImportSupport.rowError(
                        candidate.rowNumber(), candidate.code(), "Parent",
                        ImportErrorCode.ROW_PARENT_NOT_FOUND, parentCode,
                        "Không tìm thấy đơn vị cha mã '" + parentCode + "'."));
            }
            if (byId == null || !byCode.id().equals(byId.id())) {
                return new ParentResolution(null, CatalogImportSupport.rowError(
                        candidate.rowNumber(), candidate.code(), "ParentID",
                        ImportErrorCode.ROW_PARENT_NOT_FOUND, candidate.rawParentId(),
                        "ParentID '" + candidate.rawParentId() + "' không tồn tại hoặc không khớp với Parent '"
                                + parentCode + "'."));
            }
            return new ParentResolution(byCode.id(), null);
        }

        if (!parentCode.isEmpty()) {
            if (byCode == null) {
                return new ParentResolution(null, CatalogImportSupport.rowError(
                        candidate.rowNumber(), candidate.code(), "Parent",
                        ImportErrorCode.ROW_PARENT_NOT_FOUND, parentCode,
                        "Không tìm thấy đơn vị cha mã '" + parentCode + "'."));
            }
            return new ParentResolution(byCode.id(), null);
        }

        if (byId == null) {
            return new ParentResolution(null, CatalogImportSupport.rowError(
                    candidate.rowNumber(), candidate.code(), "ParentID",
                    ImportErrorCode.ROW_PARENT_NOT_FOUND, candidate.rawParentId(),
                    "Không tìm thấy đơn vị cha với ParentID '" + candidate.rawParentId() + "'."));
        }
        return new ParentResolution(byId.id(), null);
    }

    private static ValidatedDepartmentRow toValidatedRow(Pass1Candidate candidate, UUID resolvedParentId) {
        DeptRef existing = candidate.existing();
        if (existing == null) {
            return new ValidatedDepartmentRow(
                    candidate.rowNumber(),
                    RowAction.CREATE,
                    candidate.id(),
                    candidate.code(),
                    candidate.cleanName(),
                    candidate.rawName(),
                    resolvedParentId,
                    candidate.isAcademicFaculty(),
                    false
            );
        }

        boolean nameChanged = !Objects.equals(existing.name(), candidate.cleanName());
        boolean unchanged = !nameChanged
                && Objects.equals(existing.rawName(), candidate.rawName())
                && Objects.equals(existing.parentId(), resolvedParentId)
                && existing.isAcademicFaculty() == candidate.isAcademicFaculty();

        return new ValidatedDepartmentRow(
                candidate.rowNumber(),
                unchanged ? RowAction.UNCHANGED : RowAction.UPDATE,
                existing.id(),
                candidate.code(),
                candidate.cleanName(),
                candidate.rawName(),
                resolvedParentId,
                candidate.isAcademicFaculty(),
                nameChanged
        );
    }

    private record CandidateLookup(UUID id, String code) {
    }

    private record Pass1Candidate(
            int rowNumber,
            RowAction actionHint,
            DeptRef existing,
            UUID id,
            String code,
            String cleanName,
            String rawName,
            boolean isAcademicFaculty,
            String parentCode,
            String rawParentId,
            UUID parentUuid
    ) {
    }

    private record Pass2Resolved(Pass1Candidate candidate, UUID parentId) {
    }

    private record ParentResolution(UUID parentId, ImportRowError error) {
    }
}
