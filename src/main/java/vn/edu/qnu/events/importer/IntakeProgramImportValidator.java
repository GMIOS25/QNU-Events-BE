package vn.edu.qnu.events.importer;

import org.springframework.stereotype.Component;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.DeptRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.IntakeProgramRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.SpecRef;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.ImportReport.ImportRowWarning;
import vn.edu.qnu.events.importer.IntakeProgramColumnMapping.Field;
import vn.edu.qnu.events.importer.ValidatedIntakeProgramRow.RowAction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates {@code intake_program} imports ({@code khoahoc.csv} 24-column export and standard template):
 * cross-checks {@code IntakeProgramCode} prefix/suffix against {@code SpecializationCode} and {@code IntakeNo},
 * derives/validates {@code StartYear = 1977 + IntakeNo (±1)}, and verifies {@code Department <-> Specialization} alignment.
 */
@Component
public class IntakeProgramImportValidator {

    private static final int MAX_CODE_LENGTH = 40;
    private static final int MAX_NAME_LENGTH = 150;
    private static final int MAX_LEVEL_MODE_LENGTH = 10;
    private static final String DEFAULT_PROGRAM_LEVEL = "DH";
    private static final String DEFAULT_TRAINING_MODE = "CQ";
    private static final Pattern PROGRAM_CODE_PATTERN = Pattern.compile("^(\\d{3,4})[A-Z]{2,4}K(\\d{2})$");

    public record ValidationOutcome(
            List<ValidatedIntakeProgramRow> validRows,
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
            IntakeProgramColumnMapping mapping,
            AcademicCatalogReferenceData refData,
            ImportMode importMode
    ) {
        Objects.requireNonNull(table, "table must not be null");
        Objects.requireNonNull(mapping, "mapping must not be null");
        Objects.requireNonNull(refData, "refData must not be null");

        ImportMode effectiveMode = importMode != null ? importMode : ImportMode.UPSERT;
        List<ValidatedIntakeProgramRow> validRows = new ArrayList<>();
        List<ImportRowError> errors = new ArrayList<>();

        Map<String, Integer> seenCodes = new HashMap<>();
        Map<UUID, String> seenUuidToCode = new HashMap<>();

        for (ParsedRow row : table.rows()) {
            validateSingleRow(row, table.headers(), mapping, refData, effectiveMode,
                    seenCodes, seenUuidToCode, validRows, errors);
        }

        return new ValidationOutcome(validRows, errors, List.of());
    }

    private void validateSingleRow(
            ParsedRow row,
            List<String> headers,
            IntakeProgramColumnMapping mapping,
            AcademicCatalogReferenceData refData,
            ImportMode importMode,
            Map<String, Integer> seenCodes,
            Map<UUID, String> seenUuidToCode,
            List<ValidatedIntakeProgramRow> validRows,
            List<ImportRowError> errors
    ) {
        int rowNumber = row.rowNumber();
        String code = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.INTAKE_PROGRAM_CODE));

        ImportRowError formulaError = CatalogImportSupport.checkFormulaInjection(row, headers, code);
        if (formulaError != null) {
            errors.add(formulaError);
            return;
        }

        if (code.isEmpty()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, "", "IntakeProgramCode",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'IntakeProgramCode' không được để trống."));
            return;
        }
        Matcher codeMatcher = PROGRAM_CODE_PATTERN.matcher(code);
        if (code.length() > MAX_CODE_LENGTH || !codeMatcher.matches()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramCode",
                    ImportErrorCode.ROW_INVALID_PROGRAM_CODE_FORMAT, code,
                    "Mã chương trình khóa học '" + code + "' không khớp mẫu ^\\d{3,4}[A-Z]{2,4}K\\d{2}$ (<= 40 ký tự)."));
            return;
        }
        Integer firstRow = seenCodes.putIfAbsent(code, rowNumber);
        if (firstRow != null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramCode",
                    ImportErrorCode.ROW_DUPLICATE_CODE_IN_FILE, code,
                    "Trùng mã chương trình '" + code + "' với dòng " + firstRow + " trong cùng tệp."));
            return;
        }

        String rawId = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.INTAKE_PROGRAM_ID));
        UUID explicitUuid = null;
        if (!rawId.isEmpty()) {
            if (!CatalogImportSupport.isValidUuid(rawId)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramId",
                        ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawId,
                        "IntakeProgramId '" + rawId + "' không đúng định dạng UUID."));
                return;
            }
            explicitUuid = UUID.fromString(rawId);
        }

        String name = CatalogImportSupport.normalizeWhitespaceNfc(mapping.rawValue(row, Field.INTAKE_PROGRAM_NAME));
        if (name.isEmpty()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramName",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'IntakeProgramName' không được để trống."));
            return;
        }
        if (name.length() > MAX_NAME_LENGTH) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramName",
                    ImportErrorCode.ROW_FIELD_TOO_LONG, name,
                    "Tên chương trình đào tạo vượt quá giới hạn tối đa 150 ký tự."));
            return;
        }

        String rawIntakeNo = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.INTAKE_NO));
        if (rawIntakeNo.isEmpty()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeNo",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'IntakeNo' không được để trống."));
            return;
        }
        Short intakeNo = CatalogImportSupport.parseIntakeNo(rawIntakeNo);
        if (intakeNo == null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeNo",
                    ImportErrorCode.ROW_INVALID_INTAKE_NO, rawIntakeNo,
                    "Khóa học '" + rawIntakeNo + "' phải là số nguyên trong khoảng 40..60."));
            return;
        }

        short expectedStartYear = (short) (CatalogImportSupport.COHORT_BASE_YEAR + intakeNo);
        String rawStartYear = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.START_YEAR));
        short startYear;
        if (rawStartYear.isEmpty()) {
            startYear = expectedStartYear;
        } else {
            Short parsedStartYear = CatalogImportSupport.parseStartYear(rawStartYear);
            if (parsedStartYear == null || Math.abs(parsedStartYear - expectedStartYear) > 1) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "StartYear",
                        ImportErrorCode.ROW_INVALID_START_YEAR, rawStartYear,
                        "Năm nhập học '" + rawStartYear + "' không hợp lệ hoặc lệch quá 1 năm so với khóa "
                                + intakeNo + " (" + expectedStartYear + ")."));
                return;
            }
            startYear = parsedStartYear;
        }

        String specCode = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.SPECIALIZATION_CODE));
        if (specCode.isEmpty()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationCode",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'SpecializationCode' không được để trống."));
            return;
        }

        String deptCode = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.DEPARTMENT_CODE));
        if (deptCode.isEmpty()) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentCode",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'DepartmentCode' không được để trống."));
            return;
        }

        String codeSpecPrefix = codeMatcher.group(1);
        if (!codeSpecPrefix.equals(specCode)) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramCode",
                    ImportErrorCode.ROW_PROGRAM_CODE_SPEC_MISMATCH, code,
                    "Tiền tố ngành '" + codeSpecPrefix + "' trong IntakeProgramCode không khớp với SpecializationCode '"
                            + specCode + "'."));
            return;
        }

        short codeIntakeSuffix = Short.parseShort(codeMatcher.group(2));
        if (codeIntakeSuffix != intakeNo) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramCode",
                    ImportErrorCode.ROW_PROGRAM_CODE_INTAKE_MISMATCH, code,
                    "Hậu tố khóa 'K" + codeMatcher.group(2) + "' trong IntakeProgramCode không khớp với IntakeNo '"
                            + intakeNo + "'."));
            return;
        }

        String programLevelCode = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.PROGRAM_LEVEL_CODE));
        if (programLevelCode.isEmpty()) {
            programLevelCode = DEFAULT_PROGRAM_LEVEL;
        } else if (programLevelCode.length() > MAX_LEVEL_MODE_LENGTH) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "ProgramLevelCode",
                    ImportErrorCode.ROW_FIELD_TOO_LONG, programLevelCode,
                    "Mã bậc đào tạo vượt quá 10 ký tự."));
            return;
        }

        String trainingModeCode = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.TRAINING_MODE_CODE));
        if (trainingModeCode.isEmpty()) {
            trainingModeCode = DEFAULT_TRAINING_MODE;
        } else if (trainingModeCode.length() > MAX_LEVEL_MODE_LENGTH) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "TrainingModeCode",
                    ImportErrorCode.ROW_FIELD_TOO_LONG, trainingModeCode,
                    "Mã loại hình đào tạo vượt quá 10 ký tự."));
            return;
        }

        String rawSpecId = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.SPECIALIZATION_ID));
        if (!rawSpecId.isEmpty() && !CatalogImportSupport.isValidUuid(rawSpecId)) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationId",
                    ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawSpecId,
                    "SpecializationId '" + rawSpecId + "' không đúng định dạng UUID."));
            return;
        }
        String rawDeptId = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.DEPARTMENT_ID));
        if (!rawDeptId.isEmpty() && !CatalogImportSupport.isValidUuid(rawDeptId)) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentId",
                    ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawDeptId,
                    "DepartmentId '" + rawDeptId + "' không đúng định dạng UUID."));
            return;
        }

        SpecRef spec = refData.specializationsByCode().get(specCode);
        if (spec == null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "SpecializationCode",
                    ImportErrorCode.ROW_SPECIALIZATION_NOT_FOUND, specCode,
                    "Không tìm thấy ngành mã '" + specCode + "' trong danh mục hệ thống."));
            return;
        }

        DeptRef dept = refData.departmentsByCode().get(deptCode);
        if (dept == null) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentCode",
                    ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND, deptCode,
                    "Không tìm thấy khoa mã '" + deptCode + "' trong danh mục hệ thống."));
            return;
        }

        if (spec.departmentId() != null && !spec.departmentId().equals(dept.id())) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentCode",
                    ImportErrorCode.ROW_DEPARTMENT_SPEC_MISMATCH, deptCode,
                    "Ngành '" + specCode + "' thuộc khoa khác với DepartmentCode '" + deptCode + "'."));
            return;
        }

        String rawDeptName = CatalogImportSupport.normalizeNfcTrim(mapping.rawValue(row, Field.DEPARTMENT_NAME));
        if (!rawDeptName.isEmpty()) {
            String normalizedInputDeptName = CatalogImportSupport.normalizeLookupKey(
                    CatalogImportSupport.stripDepartmentPrefix(rawDeptName));
            String normalizedTargetDeptName = CatalogImportSupport.normalizeLookupKey(dept.name());
            if (!normalizedInputDeptName.equals(normalizedTargetDeptName)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "DepartmentName",
                        ImportErrorCode.ROW_DEPARTMENT_SPEC_MISMATCH, rawDeptName,
                        "Tên khoa '" + rawDeptName + "' không khớp với khoa '" + dept.name() + "'."));
                return;
            }
        }

        IntakeProgramRef existingByCode = refData.intakeProgramsByCode().get(code);
        if (explicitUuid != null) {
            IntakeProgramRef dbOwner = refData.intakeProgramsById().get(explicitUuid);
            if (dbOwner != null && !dbOwner.code().equals(code)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, rawId,
                        "IntakeProgramId '" + rawId + "' đã thuộc về CTĐT mã '" + dbOwner.code() + "'."));
                return;
            }
            String fileOwner = seenUuidToCode.get(explicitUuid);
            if (fileOwner != null && !fileOwner.equals(code)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, rawId,
                        "IntakeProgramId '" + rawId + "' bị trùng với mã '" + fileOwner + "' trong cùng tệp."));
                return;
            }
        }

        UUID resolvedId;
        if (existingByCode != null) {
            resolvedId = existingByCode.id();
        } else if (explicitUuid != null) {
            resolvedId = explicitUuid;
        } else {
            resolvedId = DeterministicUuidV5.fromName("qnu:intake-program:" + code);
            IntakeProgramRef generatedCollision = refData.intakeProgramsById().get(resolvedId);
            if (generatedCollision != null && !generatedCollision.code().equals(code)) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramId",
                        ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, resolvedId.toString(),
                        "UUID tự sinh trùng với CTĐT mã '" + generatedCollision.code() + "'."));
                return;
            }
        }

        String prevOwner = seenUuidToCode.putIfAbsent(resolvedId, code);
        if (prevOwner != null && !prevOwner.equals(code)) {
            errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramId",
                    ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT, resolvedId.toString(),
                    "IntakeProgramId '" + resolvedId + "' xung đột với mã '" + prevOwner + "'."));
            return;
        }

        if (existingByCode != null) {
            if (importMode == ImportMode.CREATE_ONLY) {
                errors.add(CatalogImportSupport.rowError(rowNumber, code, "IntakeProgramCode",
                        ImportErrorCode.ROW_ALREADY_EXISTS, code,
                        "Chương trình khóa học '" + code + "' đã tồn tại trong hệ thống (CREATE_ONLY)."));
                return;
            }
            if (importMode == ImportMode.SKIP_EXISTING) {
                validRows.add(new ValidatedIntakeProgramRow(
                        rowNumber,
                        RowAction.SKIP,
                        existingByCode.id(),
                        existingByCode.code(),
                        existingByCode.name(),
                        existingByCode.intakeNo(),
                        existingByCode.startYear(),
                        existingByCode.programLevelCode(),
                        existingByCode.trainingModeCode(),
                        existingByCode.departmentId(),
                        existingByCode.specializationId()
                ));
                return;
            }

            boolean unchanged = Objects.equals(existingByCode.name(), name)
                    && existingByCode.intakeNo() == intakeNo
                    && existingByCode.startYear() == startYear
                    && Objects.equals(existingByCode.programLevelCode(), programLevelCode)
                    && Objects.equals(existingByCode.trainingModeCode(), trainingModeCode)
                    && Objects.equals(existingByCode.departmentId(), dept.id())
                    && Objects.equals(existingByCode.specializationId(), spec.id());

            validRows.add(new ValidatedIntakeProgramRow(
                    rowNumber,
                    unchanged ? RowAction.UNCHANGED : RowAction.UPDATE,
                    existingByCode.id(),
                    code,
                    name,
                    intakeNo,
                    startYear,
                    programLevelCode,
                    trainingModeCode,
                    dept.id(),
                    spec.id()
            ));
            return;
        }

        validRows.add(new ValidatedIntakeProgramRow(
                rowNumber,
                RowAction.CREATE,
                resolvedId,
                code,
                name,
                intakeNo,
                startYear,
                programLevelCode,
                trainingModeCode,
                dept.id(),
                spec.id()
        ));
    }
}
