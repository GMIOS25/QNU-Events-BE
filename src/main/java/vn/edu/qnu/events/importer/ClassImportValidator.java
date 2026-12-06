package vn.edu.qnu.events.importer;

import org.springframework.stereotype.Component;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.ClassRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.DeptRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.SpecRef;
import vn.edu.qnu.events.importer.ClassColumnMapping.Field;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.ImportReport.ImportRowWarning;
import vn.edu.qnu.events.importer.ValidatedClassRow.RowAction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Row-level validator for {@code org_class} imports ({@code lop.csv} 18-column export and 8-column template):
 * auto-generates {@code K<IntakeNo>_<SpecCode>[_<Section>]} when {@code ClassCode} is blank,
 * blocks unresolved/needs-review specializations, emits {@code WARN_CLASS_NAME_SPELLING_DIFF},
 * and protects classes referenced by {@code app_user}/{@code event_audience} via {@code allowHierarchyChange}.
 */
@Component
public class ClassImportValidator {

    private static final int MAX_CLASS_CODE_LENGTH = 30;
    private static final int MAX_CLASS_NAME_LENGTH = 150;
    private static final String UNACCENTED_MATCH_METHOD = "unaccented_name_department_student_code";
    private static final Pattern CLASS_CODE_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{2,30}$");
    private static final Pattern SPEC_CODE_PATTERN = Pattern.compile("^[0-9]{3,4}$");
    private static final Pattern TRAILING_COHORT_SECTION_PATTERN = Pattern.compile("\\s+(?:K?\\d{2}[A-Za-z0-9]*)$");

    public record ValidationOutcome(
            List<ValidatedClassRow> validRows,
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
            ClassColumnMapping mapping,
            AcademicCatalogReferenceData refData,
            ImportMode importMode,
            boolean allowHierarchyChange
    ) {
        Objects.requireNonNull(table, "table must not be null");
        Objects.requireNonNull(mapping, "mapping must not be null");
        Objects.requireNonNull(refData, "refData must not be null");

        ImportMode effectiveMode = importMode != null ? importMode : ImportMode.UPSERT;
        List<ValidatedClassRow> validRows = new ArrayList<>();
        List<ImportRowError> errors = new ArrayList<>();
        List<ImportRowWarning> warnings = new ArrayList<>();

        Map<String, Integer> seenClassCodes = new HashMap<>();
        Map<String, Integer> seenClassNames = new HashMap<>();
        Map<UUID, String> seenUuidToCode = new HashMap<>();

        for (ParsedRow row : table.rows()) {
            validateSingleRow(row, table.headers(), mapping, refData, effectiveMode, allowHierarchyChange,
                    seenClassCodes, seenClassNames, seenUuidToCode, validRows, errors, warnings);
        }

        return new ValidationOutcome(validRows, errors, warnings);
    }

    private void validateSingleRow(
            ParsedRow row,
            List<String> headers,
            ClassColumnMapping mapping,
            AcademicCatalogReferenceData refData,
            ImportMode importMode,
            boolean allowHierarchyChange,
            Map<String, Integer> seenClassCodes,
            Map<String, Integer> seenClassNames,
            Map<UUID, String> seenUuidToCode,
            List<ValidatedClassRow> validRows,
            List<ImportRowError> errors,
            List<ImportRowWarning> warnings
    ) {
        int rowNumber = row.rowNumber();
        String explicitCode = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.CLASS_CODE));
        String className = CatalogImportSupport.normalizeWhitespaceNfc(mapping.rawValue(row, Field.CLASS_STUDENT_NAME));
        String formulaIdentifier = !explicitCode.isEmpty() ? explicitCode : className;

        ImportRowError formulaError = CatalogImportSupport.checkFormulaInjection(row, headers, formulaIdentifier);
        if (formulaError != null) {
            errors.add(formulaError);
            return;
        }

        if (className.isEmpty()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, formulaIdentifier, "ClassStudentName",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'ClassStudentName' (Tên lớp) không được để trống."));
            return;
        }
        if (className.length() > MAX_CLASS_NAME_LENGTH) {
            errors.add(CatalogImportSupport.rowError(rowNumber, formulaIdentifier, "ClassStudentName",
                    ImportErrorCode.ROW_FIELD_TOO_LONG, className,
                    "Tên lớp vượt quá giới hạn tối đa 150 ký tự."));
            return;
        }

        String rawId = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.CLASS_ID));
        UUID explicitUuid = null;
        if (!rawId.isEmpty()) {
            if (!CatalogImportSupport.isValidUuid(rawId)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, formulaIdentifier, "ClassId",
                        ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawId,
                        "ClassId '" + rawId + "' không đúng định dạng UUID."));
                return;
            }
            explicitUuid = UUID.fromString(rawId);
        }

        if (!explicitCode.isEmpty()) {
            if (explicitCode.length() > MAX_CLASS_CODE_LENGTH) {
                errors.add(CatalogImportSupport.rowError(rowNumber, explicitCode, "ClassCode",
                        ImportErrorCode.ROW_CLASS_CODE_TOO_LONG, explicitCode,
                        "Mã lớp '" + explicitCode + "' vượt quá giới hạn tối đa 30 ký tự."));
                return;
            }
            if (!CLASS_CODE_PATTERN.matcher(explicitCode).matches()) {
                errors.add(CatalogImportSupport.rowError(rowNumber, explicitCode, "ClassCode",
                        ImportErrorCode.ROW_INVALID_CODE_FORMAT, explicitCode,
                        "Mã lớp '" + explicitCode + "' chỉ được chứa chữ cái ASCII, chữ số, '_', '-'."));
                return;
            }
        }

        String rawIntakeNo = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.INTAKE_NO));
        if (rawIntakeNo.isEmpty()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, formulaIdentifier, "IntakeNo",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'IntakeNo' không được để trống."));
            return;
        }
        Short intakeNo = CatalogImportSupport.parseIntakeNo(rawIntakeNo);
        if (intakeNo == null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, formulaIdentifier, "IntakeNo",
                    ImportErrorCode.ROW_INVALID_INTAKE_NO, rawIntakeNo,
                    "Khóa học '" + rawIntakeNo + "' phải là số nguyên trong khoảng 40..60."));
            return;
        }
        short cohortYear = (short) (CatalogImportSupport.COHORT_BASE_YEAR + intakeNo);

        String rawNeedsReview = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.NEEDS_REVIEW));
        boolean needsReview = false;
        if (!rawNeedsReview.isEmpty()) {
            Boolean parsedReview = CatalogImportSupport.parseBooleanStrict(rawNeedsReview);
            if (parsedReview == null) {
                errors.add(CatalogImportSupport.rowError(rowNumber, formulaIdentifier, "NeedsReview",
                        ImportErrorCode.ROW_INVALID_FIELD_FORMAT, rawNeedsReview,
                        "Giá trị 'NeedsReview' phải là true hoặc false."));
                return;
            }
            needsReview = parsedReview;
        }

        String rawSpecCode = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.SPECIALIZATION_CODE));
        String rawInferredSpecCode = CatalogImportSupport.normalizeNfcTrim(
                mapping.rawValue(row, Field.INFERRED_SPECIALIZATION_CODE));

        if (rawSpecCode.isEmpty() && (needsReview || rawInferredSpecCode.isEmpty())) {
            errors.add(CatalogImportSupport.rowError(rowNumber, formulaIdentifier, "SpecializationCode",
                    ImportErrorCode.ROW_UNRESOLVED_SPECIALIZATION, rawInferredSpecCode,
                    "Lớp '" + className + "' chưa xác định mã ngành chính thức (SpecializationCode trống hoặc NeedsReview=true)."));
            return;
        }

        String effectiveSpecCode = !rawSpecCode.isEmpty() ? rawSpecCode : rawInferredSpecCode;
        if (!SPEC_CODE_PATTERN.matcher(effectiveSpecCode).matches()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, formulaIdentifier, "SpecializationCode",
                    ImportErrorCode.ROW_INVALID_SPEC_CODE_FORMAT, effectiveSpecCode,
                    "Mã ngành '" + effectiveSpecCode + "' phải gồm đúng 3 hoặc 4 chữ số."));
            return;
        }

        String classSection = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.CLASS_SECTION));
        String classCode = !explicitCode.isEmpty()
                ? explicitCode
                : "K" + intakeNo + "_" + effectiveSpecCode + (classSection.isEmpty() ? "" : "_" + classSection);
        if (classCode.length() > MAX_CLASS_CODE_LENGTH) {
            errors.add(CatalogImportSupport.rowError(rowNumber, classCode, "ClassCode",
                    ImportErrorCode.ROW_CLASS_CODE_TOO_LONG, classCode,
                    "Mã lớp sinh tự động '" + classCode + "' vượt quá giới hạn tối đa 30 ký tự."));
            return;
        }

        String normCodeKey = CatalogImportSupport.normalizeLookupKey(classCode);
        String normNameKey = CatalogImportSupport.normalizeLookupKey(className);
        Integer firstCodeRow = seenClassCodes.putIfAbsent(normCodeKey, rowNumber);
        if (firstCodeRow != null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, classCode, "ClassCode",
                    ImportErrorCode.ROW_DUPLICATE_CLASS_IN_FILE, classCode,
                    "Trùng mã lớp '" + classCode + "' với dòng " + firstCodeRow + " trong cùng tệp."));
            return;
        }
        Integer firstNameRow = seenClassNames.putIfAbsent(normNameKey, rowNumber);
        if (firstNameRow != null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, classCode, "ClassStudentName",
                    ImportErrorCode.ROW_DUPLICATE_CLASS_IN_FILE, className,
                    "Trùng tên lớp '" + className + "' với dòng " + firstNameRow + " trong cùng tệp."));
            return;
        }

        DeptResolution deptResolution = resolveDepartment(row, rowNumber, classCode, mapping, refData);
        if (deptResolution.error() != null) {
            errors.add(deptResolution.error());
            return;
        }
        DeptRef resolvedDept = deptResolution.department();

        SpecRef spec = refData.specializationsByCode().get(effectiveSpecCode);
        if (spec == null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, classCode, "SpecializationCode",
                    ImportErrorCode.ROW_UNRESOLVED_SPECIALIZATION, effectiveSpecCode,
                    "Không tìm thấy ngành mã '" + effectiveSpecCode + "' trong danh mục Ngành."));
            return;
        }

        if (spec.departmentId() != null && !spec.departmentId().equals(resolvedDept.id())) {
            errors.add(CatalogImportSupport.rowError(rowNumber, classCode, "SpecializationCode",
                    ImportErrorCode.ROW_DEPARTMENT_SPEC_MISMATCH, effectiveSpecCode,
                    "Ngành '" + effectiveSpecCode + "' không thuộc khoa '" + resolvedDept.code() + "'."));
            return;
        }

        ClassRef existing = refData.classesByNormalizedCode().get(normCodeKey);
        if (existing == null) {
            existing = refData.classesByNormalizedName().get(normNameKey);
        }

        if (explicitUuid != null) {
            ClassRef dbUuidOwner = refData.classesById().get(explicitUuid);
            if (dbUuidOwner != null && (existing == null || !dbUuidOwner.id().equals(existing.id()))) {
                errors.add(CatalogImportSupport.rowError(rowNumber, classCode, "ClassId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, rawId,
                        "ClassId '" + rawId + "' đã thuộc về lớp '" + dbUuidOwner.code() + "'."));
                return;
            }
            String fileUuidOwner = seenUuidToCode.get(explicitUuid);
            if (fileUuidOwner != null && !fileUuidOwner.equals(classCode)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, classCode, "ClassId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, rawId,
                        "ClassId '" + rawId + "' bị trùng với lớp '" + fileUuidOwner + "' trong cùng tệp."));
                return;
            }
        }

        UUID resolvedId;
        if (existing != null) {
            resolvedId = existing.id();
        } else if (explicitUuid != null) {
            resolvedId = explicitUuid;
        } else {
            resolvedId = DeterministicUuidV5.fromName("qnu:class:" + classCode);
            ClassRef generatedCollision = refData.classesById().get(resolvedId);
            if (generatedCollision != null) {
                errors.add(CatalogImportSupport.rowError(rowNumber, classCode, "ClassId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, resolvedId.toString(),
                        "UUID tự sinh trùng với lớp '" + generatedCollision.code() + "'."));
                return;
            }
        }

        String prevOwner = seenUuidToCode.putIfAbsent(resolvedId, classCode);
        if (prevOwner != null && !prevOwner.equals(classCode)) {
            errors.add(CatalogImportSupport.rowError(rowNumber, classCode, "ClassId",
                    ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, resolvedId.toString(),
                    "ClassId '" + resolvedId + "' xung đột với lớp '" + prevOwner + "'."));
            return;
        }

        String facultyName = resolvedDept.name();
        String matchMethod = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.MATCH_METHOD));

        if (existing != null) {
            if (importMode == ImportMode.CREATE_ONLY) {
                errors.add(CatalogImportSupport.rowError(rowNumber, classCode, "ClassCode",
                        ImportErrorCode.ROW_ALREADY_EXISTS, classCode,
                        "Lớp '" + classCode + "' đã tồn tại trong hệ thống (CREATE_ONLY)."));
                return;
            }
            if (importMode == ImportMode.SKIP_EXISTING) {
                validRows.add(new ValidatedClassRow(
                        rowNumber,
                        RowAction.SKIP,
                        existing.id(),
                        existing.code(),
                        existing.name(),
                        existing.facultyName(),
                        existing.cohortYear() != null ? existing.cohortYear() : cohortYear,
                        existing.departmentId(),
                        existing.specializationId(),
                        false,
                        existing.departmentId(),
                        existing.specializationId()
                ));
                return;
            }

            boolean deptChanged = (existing.departmentId() != null && !existing.departmentId().equals(resolvedDept.id()))
                    || (existing.departmentId() == null && !CatalogImportSupport.normalizeLookupKey(existing.facultyName())
                    .equals(CatalogImportSupport.normalizeLookupKey(facultyName)));
            boolean specChanged = existing.specializationId() != null && !existing.specializationId().equals(spec.id());
            boolean hierarchyModified = deptChanged || specChanged;
            boolean inUse = refData.classIdsInUse().contains(existing.id());

            if (hierarchyModified && inUse && !allowHierarchyChange) {
                String lockedField = deptChanged ? "DepartmentCode" : "SpecializationCode";
                String rejectedVal = deptChanged ? resolvedDept.code() : effectiveSpecCode;
                errors.add(CatalogImportSupport.rowError(rowNumber, classCode, lockedField,
                        ImportErrorCode.ROW_CLASS_HIERARCHY_LOCKED, rejectedVal,
                        "Lớp '" + classCode + "' đã có sinh viên hoặc sự kiện gắn; cần bật allowHierarchyChange=true để đổi Khoa/Ngành."));
                return;
            }

            boolean unchanged = Objects.equals(existing.code(), classCode)
                    && Objects.equals(existing.name(), className)
                    && Objects.equals(existing.facultyName(), facultyName)
                    && Objects.equals(existing.cohortYear(), cohortYear)
                    && Objects.equals(existing.departmentId(), resolvedDept.id())
                    && Objects.equals(existing.specializationId(), spec.id());

            validRows.add(new ValidatedClassRow(
                    rowNumber,
                    unchanged ? RowAction.UNCHANGED : RowAction.UPDATE,
                    existing.id(),
                    classCode,
                    className,
                    facultyName,
                    cohortYear,
                    resolvedDept.id(),
                    spec.id(),
                    hierarchyModified && inUse,
                    existing.departmentId(),
                    existing.specializationId()
            ));
        } else {
            validRows.add(new ValidatedClassRow(
                    rowNumber,
                    RowAction.CREATE,
                    resolvedId,
                    classCode,
                    className,
                    facultyName,
                    cohortYear,
                    resolvedDept.id(),
                    spec.id(),
                    false,
                    null,
                    null
            ));
        }

        if (hasSpellingDiffWarning(matchMethod, className, spec.name())) {
            warnings.add(new ImportRowWarning(
                    rowNumber,
                    classCode,
                    "ClassStudentName",
                    ImportErrorCode.WARN_CLASS_NAME_SPELLING_DIFF,
                    className,
                    "Tên lớp '" + className + "' có sai khác dấu tiếng Việt so với tên ngành chuẩn '"
                            + spec.name() + "'."
            ));
        }
    }

    private static boolean hasSpellingDiffWarning(String matchMethod, String className, String specName) {
        if (UNACCENTED_MATCH_METHOD.equalsIgnoreCase(matchMethod)) {
            return true;
        }
        if (specName == null || specName.isBlank()) {
            return false;
        }
        String classPrefix = TRAILING_COHORT_SECTION_PATTERN.matcher(className).replaceFirst("").trim();
        if (classPrefix.isEmpty()) {
            return false;
        }
        String classUnaccented = CatalogImportSupport.stripAccentsLower(classPrefix);
        String specUnaccented = CatalogImportSupport.stripAccentsLower(specName);
        if (!classUnaccented.equals(specUnaccented)) {
            return false;
        }
        String classAccented = CatalogImportSupport.normalizeLookupKey(classPrefix);
        String specAccented = CatalogImportSupport.normalizeLookupKey(specName);
        return !classAccented.equals(specAccented);
    }

    private DeptResolution resolveDepartment(
            ParsedRow row,
            int rowNumber,
            String classCode,
            ClassColumnMapping mapping,
            AcademicCatalogReferenceData refData
    ) {
        String rawDeptCode = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.DEPARTMENT_CODE));
        String rawDeptId = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.DEPARTMENT_ID));
        String rawFacultyName = CatalogImportSupport.normalizeWhitespaceNfc(mapping.rawValue(row, Field.FACULTY_NAME));

        if (rawDeptCode.isEmpty() && rawDeptId.isEmpty() && rawFacultyName.isEmpty()) {
            return new DeptResolution(null, CatalogImportSupport.rowError(
                    rowNumber, classCode, "DepartmentCode",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Thiếu thông tin khoa quản lý lớp (cần DepartmentCode, DepartmentId hoặc FacultyName)."));
        }

        DeptRef byId = null;
        if (!rawDeptId.isEmpty()) {
            if (!CatalogImportSupport.isValidUuid(rawDeptId)) {
                return new DeptResolution(null, CatalogImportSupport.rowError(
                        rowNumber, classCode, "DepartmentId",
                        ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawDeptId,
                        "DepartmentId '" + rawDeptId + "' không đúng định dạng UUID."));
            }
            byId = refData.departmentsById().get(UUID.fromString(rawDeptId));
            if (byId == null) {
                return new DeptResolution(null, CatalogImportSupport.rowError(
                        rowNumber, classCode, "DepartmentId",
                        ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND, rawDeptId,
                        "Không tìm thấy khoa với DepartmentId '" + rawDeptId + "'."));
            }
        }

        DeptRef byCode = null;
        if (!rawDeptCode.isEmpty()) {
            byCode = refData.departmentsByCode().get(rawDeptCode);
            if (byCode == null) {
                return new DeptResolution(null, CatalogImportSupport.rowError(
                        rowNumber, classCode, "DepartmentCode",
                        ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND, rawDeptCode,
                        "Không tìm thấy khoa mã '" + rawDeptCode + "' trong danh mục Khoa."));
            }
        }

        if (byId != null && byCode != null && !byId.id().equals(byCode.id())) {
            return new DeptResolution(null, CatalogImportSupport.rowError(
                    rowNumber, classCode, "DepartmentId",
                    ImportErrorCode.ROW_DEPARTMENT_ID_CODE_MISMATCH, rawDeptId,
                    "DepartmentId '" + rawDeptId + "' không khớp với DepartmentCode '" + rawDeptCode + "'."));
        }

        if (byCode != null) {
            return new DeptResolution(byCode, null);
        }
        if (byId != null) {
            return new DeptResolution(byId, null);
        }

        String normFaculty = CatalogImportSupport.normalizeLookupKey(
                CatalogImportSupport.stripDepartmentPrefix(rawFacultyName));
        DeptRef byName = refData.departmentsByNormalizedName().get(normFaculty);
        if (byName == null) {
            return new DeptResolution(null, CatalogImportSupport.rowError(
                    rowNumber, classCode, "FacultyName",
                    ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND, rawFacultyName,
                    "Không tìm thấy khoa '" + rawFacultyName + "' trong danh mục Khoa."));
        }
        return new DeptResolution(byName, null);
    }

    private record DeptResolution(DeptRef department, ImportRowError error) {
    }
}
