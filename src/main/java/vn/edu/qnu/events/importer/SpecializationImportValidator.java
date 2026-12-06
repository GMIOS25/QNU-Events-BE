package vn.edu.qnu.events.importer;

import org.springframework.stereotype.Component;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.DeptRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.SpecRef;
import vn.edu.qnu.events.importer.CatalogHierarchySupport.CycleCascadeResult;
import vn.edu.qnu.events.importer.CatalogHierarchySupport.HierarchyNode;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.ImportReport.ImportRowWarning;
import vn.edu.qnu.events.importer.SpecializationColumnMapping.Field;
import vn.edu.qnu.events.importer.ValidatedSpecializationRow.RowAction;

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
 * 2-pass validator for {@code org_specialization} imports ({@code REQ-DATA-009}, {@code REQ-DATA-010}):
 * handles 19-column and template formats, UUID or 3/4-digit code parents regardless of row order,
 * external group fallback ({@code WARN_EXTERNAL_PARENT_GROUP}), cycle detection, and hierarchy change locks.
 */
@Component
public class SpecializationImportValidator {

    private static final int MAX_NAME_LENGTH = 150;
    private static final int MAX_ABBREVIATION_LENGTH = 30;
    private static final int MAX_ENGLISH_NAME_LENGTH = 150;
    private static final Pattern SPEC_CODE_PATTERN = Pattern.compile("^[0-9]{3,4}$");

    public record ValidationOutcome(
            List<ValidatedSpecializationRow> validRows,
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
            SpecializationColumnMapping mapping,
            AcademicCatalogReferenceData refData,
            ImportMode importMode,
            boolean allowHierarchyChange
    ) {
        Objects.requireNonNull(table, "table must not be null");
        Objects.requireNonNull(mapping, "mapping must not be null");
        Objects.requireNonNull(refData, "refData must not be null");

        ImportMode effectiveMode = importMode != null ? importMode : ImportMode.UPSERT;
        List<ImportRowError> errors = new ArrayList<>();
        List<ImportRowWarning> warnings = new ArrayList<>();
        List<Pass1Candidate> pass1Candidates = new ArrayList<>();

        Map<String, Integer> seenCodes = new HashMap<>();
        Map<UUID, String> seenUuidToCode = new HashMap<>();
        Set<UUID> failedFileUuids = new HashSet<>();

        for (ParsedRow row : table.rows()) {
            validatePass1(row, table.headers(), mapping, refData, effectiveMode, allowHierarchyChange,
                    seenCodes, seenUuidToCode, failedFileUuids, pass1Candidates, errors);
        }

        // Build lookup maps across Pass-1 valid rows U DB
        Map<String, CandidateLookup> lookupByCode = new HashMap<>();
        Map<UUID, CandidateLookup> lookupById = new HashMap<>();
        Map<UUID, UUID> dbParentById = new HashMap<>();
        for (SpecRef dbSpec : refData.specializationsById().values()) {
            CandidateLookup lookup = new CandidateLookup(dbSpec.id(), dbSpec.code());
            lookupByCode.put(dbSpec.code(), lookup);
            lookupById.put(dbSpec.id(), lookup);
            dbParentById.put(dbSpec.id(), dbSpec.parentId());
        }
        for (Pass1Candidate candidate : pass1Candidates) {
            if (candidate.actionHint() == RowAction.SKIP) {
                continue;
            }
            CandidateLookup lookup = new CandidateLookup(candidate.id(), candidate.code());
            lookupByCode.put(candidate.code(), lookup);
            lookupById.put(candidate.id(), lookup);
        }

        // Pass 2a: Resolve parent specialization (UUID, 3/4-digit code, or external group UUID)
        List<Pass2Resolved> pass2Resolved = new ArrayList<>();
        List<HierarchyNode> hierarchyNodes = new ArrayList<>();
        List<ValidatedSpecializationRow> skipRows = new ArrayList<>();
        Map<Integer, ImportRowWarning> candidateWarnings = new HashMap<>();

        for (Pass1Candidate candidate : pass1Candidates) {
            if (candidate.actionHint() == RowAction.SKIP) {
                SpecRef existing = candidate.existing();
                skipRows.add(new ValidatedSpecializationRow(
                        candidate.rowNumber(),
                        RowAction.SKIP,
                        existing.id(),
                        existing.code(),
                        existing.name(),
                        existing.abbreviation(),
                        existing.englishName(),
                        existing.departmentId(),
                        existing.parentId(),
                        existing.externalGroupId(),
                        existing.isActive(),
                        false,
                        existing.departmentId()
                ));
                continue;
            }

            ParentResolution resolution = resolveParent(
                    candidate, lookupByCode, lookupById, failedFileUuids, refData.specializationsById().keySet()
            );
            if (resolution.error() != null) {
                errors.add(resolution.error());
                continue;
            }
            if (resolution.warning() != null) {
                candidateWarnings.put(candidate.rowNumber(), resolution.warning());
            }

            pass2Resolved.add(new Pass2Resolved(candidate, resolution.parentId(), resolution.externalGroupId()));
            hierarchyNodes.add(new HierarchyNode(
                    candidate.rowNumber(),
                    candidate.code(),
                    candidate.id(),
                    resolution.parentId(),
                    "ParentSpecializationId",
                    candidate.rawParent()
            ));
        }

        // Pass 2b: Cycle detection and failed-parent cascade
        CycleCascadeResult cascadeResult = CatalogHierarchySupport.detectCyclesAndCascade(
                hierarchyNodes,
                dbParentById,
                new HashSet<>(refData.specializationsById().keySet())
        );
        errors.addAll(cascadeResult.errors());

        List<ValidatedSpecializationRow> validRows = new ArrayList<>(skipRows);
        for (Pass2Resolved resolved : pass2Resolved) {
            int rowNum = resolved.candidate().rowNumber();
            if (cascadeResult.failedRowNumbers().contains(rowNum)) {
                continue;
            }
            validRows.add(toValidatedRow(resolved.candidate(), resolved.parentId(), resolved.externalGroupId()));
            ImportRowWarning warning = candidateWarnings.get(rowNum);
            if (warning != null) {
                warnings.add(warning);
            }
        }

        validRows.sort(Comparator.comparingInt(ValidatedSpecializationRow::rowNumber));
        errors.sort(Comparator.comparingInt(ImportRowError::rowNumber));
        warnings.sort(Comparator.comparingInt(ImportRowWarning::rowNumber));
        return new ValidationOutcome(validRows, errors, warnings);
    }

    private void validatePass1(
            ParsedRow row,
            List<String> headers,
            SpecializationColumnMapping mapping,
            AcademicCatalogReferenceData refData,
            ImportMode importMode,
            boolean allowHierarchyChange,
            Map<String, Integer> seenCodes,
            Map<UUID, String> seenUuidToCode,
            Set<UUID> failedFileUuids,
            List<Pass1Candidate> candidates,
            List<ImportRowError> errors
    ) {
        int rowNumber = row.rowNumber();
        String code = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.SPECIALIZATION_CODE));
        String rawId = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.SPECIALIZATION_ID));
        UUID explicitUuid = CatalogImportSupport.parseUuidOrNull(rawId);

        ImportRowError formulaError = CatalogImportSupport.checkFormulaInjection(row, headers, code);
        if (formulaError != null) {
            recordFailedUuid(explicitUuid, code, failedFileUuids);
            errors.add(formulaError);
            return;
        }

        if (code.isEmpty()) {
            recordFailedUuid(explicitUuid, null, failedFileUuids);
            errors.add(CatalogImportSupport.rowError(rowNumber, "", "SpecializationCode",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'SpecializationCode' (Mã ngành) không được để trống."));
            return;
        }
        if (!SPEC_CODE_PATTERN.matcher(code).matches()) {
            recordFailedUuid(explicitUuid, null, failedFileUuids);
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationCode",
                    ImportErrorCode.ROW_INVALID_SPEC_CODE_FORMAT, code,
                    "Mã ngành '" + code + "' phải gồm đúng 3 hoặc 4 chữ số."));
            return;
        }
        Integer firstRow = seenCodes.putIfAbsent(code, rowNumber);
        if (firstRow != null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationCode",
                    ImportErrorCode.ROW_DUPLICATE_CODE_IN_FILE, code,
                    "Trùng mã ngành '" + code + "' với dòng " + firstRow + " trong cùng tệp."));
            return;
        }

        if (!rawId.isEmpty() && explicitUuid == null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationId",
                    ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawId,
                    "SpecializationId '" + rawId + "' không đúng định dạng UUID."));
            return;
        }

        String name = CatalogImportSupport.normalizeWhitespaceNfc(mapping.rawValue(row, Field.SPECIALIZATION_NAME));
        if (name.isEmpty()) {
            recordFailedUuid(explicitUuid, code, failedFileUuids);
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationName",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'SpecializationName' (Tên ngành) không được để trống."));
            return;
        }
        if (CatalogImportSupport.containsControlCharacters(name)) {
            recordFailedUuid(explicitUuid, code, failedFileUuids);
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationName",
                    ImportErrorCode.ROW_INVALID_FIELD_FORMAT, name,
                    "Tên ngành chứa ký tự điều khiển không hợp lệ."));
            return;
        }
        if (name.length() > MAX_NAME_LENGTH) {
            recordFailedUuid(explicitUuid, code, failedFileUuids);
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationName",
                    ImportErrorCode.ROW_FIELD_TOO_LONG, name,
                    "Tên ngành vượt quá giới hạn tối đa 150 ký tự."));
            return;
        }

        String abbreviation = CatalogImportSupport.emptyToNull(
                CatalogImportSupport.normalizeWhitespaceNfc(mapping.rawValue(row, Field.ABBREVIATION)));
        if (abbreviation != null && abbreviation.length() > MAX_ABBREVIATION_LENGTH) {
            recordFailedUuid(explicitUuid, code, failedFileUuids);
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "Abbreviation",
                    ImportErrorCode.ROW_FIELD_TOO_LONG, abbreviation,
                    "Tên viết tắt ngành vượt quá 30 ký tự."));
            return;
        }

        String englishName = CatalogImportSupport.emptyToNull(
                CatalogImportSupport.normalizeWhitespaceNfc(mapping.rawValue(row, Field.ENGLISH_NAME)));
        if (englishName != null && englishName.length() > MAX_ENGLISH_NAME_LENGTH) {
            recordFailedUuid(explicitUuid, code, failedFileUuids);
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "EnglishName",
                    ImportErrorCode.ROW_FIELD_TOO_LONG, englishName,
                    "Tên tiếng Anh ngành vượt quá 150 ký tự."));
            return;
        }

        boolean isActive = true;
        String rawIsActive = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.IS_ACTIVE));
        if (!rawIsActive.isEmpty()) {
            Boolean parsed = CatalogImportSupport.parseBooleanStrict(rawIsActive);
            if (parsed == null) {
                recordFailedUuid(explicitUuid, code, failedFileUuids);
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "IsActive",
                        ImportErrorCode.ROW_INVALID_FIELD_FORMAT, rawIsActive,
                        "Trường 'IsActive' phải là true hoặc false."));
                return;
            }
            isActive = parsed;
        }

        // Validate DepartmentCode / DepartmentId
        DeptResolution deptResolution = resolveDepartment(row, rowNumber, code, mapping, refData);
        if (deptResolution.error() != null) {
            recordFailedUuid(explicitUuid, code, failedFileUuids);
            errors.add(deptResolution.error());
            return;
        }
        DeptRef resolvedDept = deptResolution.department();

        // Validate ParentSpecializationId syntax
        String rawParent = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.PARENT_SPECIALIZATION_ID));
        UUID parentUuid = null;
        String parentCode = null;
        if (!rawParent.isEmpty()) {
            if (CatalogImportSupport.isValidUuid(rawParent)) {
                parentUuid = UUID.fromString(rawParent);
            } else if (SPEC_CODE_PATTERN.matcher(rawParent).matches()) {
                parentCode = rawParent;
            } else {
                recordFailedUuid(explicitUuid, code, failedFileUuids);
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "ParentSpecializationId",
                        ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawParent,
                        "ParentSpecializationId '" + rawParent + "' phải là UUID hoặc mã ngành 3-4 chữ số."));
                return;
            }
        }

        SpecRef existingByCode = refData.specializationsByCode().get(code);
        if (explicitUuid != null) {
            SpecRef dbOwner = refData.specializationsById().get(explicitUuid);
            if (dbOwner != null && !dbOwner.code().equals(code)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, rawId,
                        "SpecializationId '" + rawId + "' đã thuộc về ngành mã '" + dbOwner.code() + "'."));
                return;
            }
            String fileOwner = seenUuidToCode.get(explicitUuid);
            if (fileOwner != null && !fileOwner.equals(code)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, rawId,
                        "SpecializationId '" + rawId + "' bị trùng với ngành mã '" + fileOwner + "' trong cùng tệp."));
                return;
            }
        }

        UUID resolvedId;
        if (existingByCode != null) {
            resolvedId = existingByCode.id();
        } else if (explicitUuid != null) {
            resolvedId = explicitUuid;
        } else {
            resolvedId = DeterministicUuidV5.fromName("qnu:specialization:" + code);
            SpecRef generatedCollision = refData.specializationsById().get(resolvedId);
            if (generatedCollision != null && !generatedCollision.code().equals(code)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, resolvedId.toString(),
                        "UUID tự sinh trùng với ngành mã '" + generatedCollision.code() + "'."));
                return;
            }
        }

        String previousOwner = seenUuidToCode.putIfAbsent(resolvedId, code);
        if (previousOwner != null && !previousOwner.equals(code)) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationId",
                    ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, resolvedId.toString(),
                    "SpecializationId '" + resolvedId + "' xung đột với mã '" + previousOwner + "'."));
            return;
        }

        if (existingByCode != null && importMode == ImportMode.CREATE_ONLY) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationCode",
                    ImportErrorCode.ROW_ALREADY_EXISTS, code,
                    "Ngành mã '" + code + "' đã tồn tại trong hệ thống (chế độ CREATE_ONLY)."));
            return;
        }

        boolean hierarchyChanged = false;
        if (existingByCode != null && importMode == ImportMode.UPSERT) {
            boolean deptChanged = existingByCode.departmentId() != null
                    && !existingByCode.departmentId().equals(resolvedDept.id());
            if (deptChanged) {
                if (refData.specializationIdsInUse().contains(existingByCode.id()) && !allowHierarchyChange) {
                    errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentCode",
                            ImportErrorCode.ROW_ORG_HIERARCHY_CHANGE_BLOCKED, resolvedDept.code(),
                            "Ngành '" + code + "' đã có lớp/sinh viên sử dụng; cần bật allowHierarchyChange=true để đổi khoa."));
                    return;
                }
                hierarchyChanged = refData.specializationIdsInUse().contains(existingByCode.id());
            }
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
                name,
                abbreviation,
                englishName,
                resolvedDept.id(),
                isActive,
                rawParent,
                parentUuid,
                parentCode,
                hierarchyChanged
        ));
    }

    private DeptResolution resolveDepartment(
            ParsedRow row,
            int rowNumber,
            String specCode,
            SpecializationColumnMapping mapping,
            AcademicCatalogReferenceData refData
    ) {
        String rawDeptCode = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.DEPARTMENT_CODE));
        String rawDeptId = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.DEPARTMENT_ID));

        if (rawDeptCode.isEmpty() && rawDeptId.isEmpty()) {
            return new DeptResolution(null, CatalogImportSupport.rowError(
                    rowNumber, specCode, "DepartmentCode",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Thiếu thông tin khoa quản lý ngành (cần DepartmentCode hoặc DepartmentId)."));
        }

        DeptRef byId = null;
        if (!rawDeptId.isEmpty()) {
            if (!CatalogImportSupport.isValidUuid(rawDeptId)) {
                return new DeptResolution(null, CatalogImportSupport.rowError(
                        rowNumber, specCode, "DepartmentId",
                        ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawDeptId,
                        "DepartmentId '" + rawDeptId + "' không đúng định dạng UUID."));
            }
            byId = refData.departmentsById().get(UUID.fromString(rawDeptId));
            if (byId == null) {
                return new DeptResolution(null, CatalogImportSupport.rowError(
                        rowNumber, specCode, "DepartmentId",
                        ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND, rawDeptId,
                        "Không tìm thấy khoa với DepartmentId '" + rawDeptId + "'."));
            }
        }

        DeptRef byCode = null;
        if (!rawDeptCode.isEmpty()) {
            byCode = refData.departmentsByCode().get(rawDeptCode);
            if (byCode == null) {
                return new DeptResolution(null, CatalogImportSupport.rowError(
                        rowNumber, specCode, "DepartmentCode",
                        ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND, rawDeptCode,
                        "Không tìm thấy khoa mã '" + rawDeptCode + "' trong danh mục hệ thống."));
            }
        }

        if (byId != null && byCode != null && !byId.id().equals(byCode.id())) {
            return new DeptResolution(null, CatalogImportSupport.rowError(
                    rowNumber, specCode, "DepartmentId",
                    ImportErrorCode.ROW_DEPARTMENT_ID_CODE_MISMATCH, rawDeptId,
                    "DepartmentId '" + rawDeptId + "' không khớp với DepartmentCode '" + rawDeptCode + "'."));
        }

        return new DeptResolution(byId != null ? byId : byCode, null);
    }

    private ParentResolution resolveParent(
            Pass1Candidate candidate,
            Map<String, CandidateLookup> lookupByCode,
            Map<UUID, CandidateLookup> lookupById,
            Set<UUID> failedFileUuids,
            Set<UUID> dbSpecIds
    ) {
        if (candidate.parentUuid() == null && candidate.parentCode() == null) {
            return new ParentResolution(null, null, null, null);
        }

        if (candidate.parentCode() != null) {
            CandidateLookup byCode = lookupByCode.get(candidate.parentCode());
            if (byCode == null) {
                return new ParentResolution(null, null, CatalogImportSupport.rowError(
                        candidate.rowNumber(), candidate.code(), "ParentSpecializationId",
                        ImportErrorCode.ROW_PARENT_NOT_FOUND, candidate.parentCode(),
                        "Không tìm thấy ngành cha mã '" + candidate.parentCode() + "'."), null);
            }
            return new ParentResolution(byCode.id(), null, null, null);
        }

        UUID parentUuid = candidate.parentUuid();
        CandidateLookup byId = lookupById.get(parentUuid);
        if (byId != null) {
            return new ParentResolution(byId.id(), null, null, null);
        }

        if (failedFileUuids.contains(parentUuid) && !dbSpecIds.contains(parentUuid)) {
            return new ParentResolution(null, null, CatalogImportSupport.rowError(
                    candidate.rowNumber(), candidate.code(), "ParentSpecializationId",
                    ImportErrorCode.ROW_PARENT_NOT_FOUND, candidate.rawParent(),
                    "Ngành cha '" + candidate.rawParent() + "' trong tệp không hợp lệ nên không thể tham chiếu."), null);
        }

        // External group UUID (e.g. faculty cluster ID from QNU nganh.csv) -> store external_group_id + warn
        ImportRowWarning warning = new ImportRowWarning(
                candidate.rowNumber(),
                candidate.code(),
                "ParentSpecializationId",
                ImportErrorCode.WARN_EXTERNAL_PARENT_GROUP,
                parentUuid.toString(),
                "ParentSpecializationId '" + parentUuid
                        + "' là nhóm lĩnh vực ngoài danh mục ngành; lưu vào external_group_id."
        );
        return new ParentResolution(null, parentUuid, null, warning);
    }

    private static void recordFailedUuid(UUID explicitUuid, String validCode, Set<UUID> failedFileUuids) {
        if (explicitUuid != null) {
            failedFileUuids.add(explicitUuid);
        }
        if (validCode != null && SPEC_CODE_PATTERN.matcher(validCode).matches()) {
            failedFileUuids.add(DeterministicUuidV5.fromName("qnu:specialization:" + validCode));
        }
    }

    private static ValidatedSpecializationRow toValidatedRow(
            Pass1Candidate candidate,
            UUID resolvedParentId,
            UUID externalGroupId
    ) {
        SpecRef existing = candidate.existing();
        if (existing == null) {
            return new ValidatedSpecializationRow(
                    candidate.rowNumber(),
                    RowAction.CREATE,
                    candidate.id(),
                    candidate.code(),
                    candidate.name(),
                    candidate.abbreviation(),
                    candidate.englishName(),
                    candidate.departmentId(),
                    resolvedParentId,
                    externalGroupId,
                    candidate.isActive(),
                    false,
                    null
            );
        }

        boolean unchanged = Objects.equals(existing.name(), candidate.name())
                && Objects.equals(existing.abbreviation(), candidate.abbreviation())
                && Objects.equals(existing.englishName(), candidate.englishName())
                && Objects.equals(existing.departmentId(), candidate.departmentId())
                && Objects.equals(existing.parentId(), resolvedParentId)
                && Objects.equals(existing.externalGroupId(), externalGroupId)
                && existing.isActive() == candidate.isActive();

        return new ValidatedSpecializationRow(
                candidate.rowNumber(),
                unchanged ? RowAction.UNCHANGED : RowAction.UPDATE,
                existing.id(),
                candidate.code(),
                candidate.name(),
                candidate.abbreviation(),
                candidate.englishName(),
                candidate.departmentId(),
                resolvedParentId,
                externalGroupId,
                candidate.isActive(),
                candidate.hierarchyChanged(),
                existing.departmentId()
        );
    }

    private record CandidateLookup(UUID id, String code) {
    }

    private record Pass1Candidate(
            int rowNumber,
            RowAction actionHint,
            SpecRef existing,
            UUID id,
            String code,
            String name,
            String abbreviation,
            String englishName,
            UUID departmentId,
            boolean isActive,
            String rawParent,
            UUID parentUuid,
            String parentCode,
            boolean hierarchyChanged
    ) {
    }

    private record Pass2Resolved(Pass1Candidate candidate, UUID parentId, UUID externalGroupId) {
    }

    private record DeptResolution(DeptRef department, ImportRowError error) {
    }

    private record ParentResolution(
            UUID parentId,
            UUID externalGroupId,
            ImportRowError error,
            ImportRowWarning warning
    ) {
    }
}
