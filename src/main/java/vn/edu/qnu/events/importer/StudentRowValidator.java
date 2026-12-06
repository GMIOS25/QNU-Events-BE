package vn.edu.qnu.events.importer;

import org.springframework.stereotype.Component;
import vn.edu.qnu.events.importer.ImportReferenceData.ClassRef;
import vn.edu.qnu.events.importer.ImportReferenceData.ExistingLoginRef;
import vn.edu.qnu.events.importer.ImportReferenceData.ExistingStudentRef;
import vn.edu.qnu.events.importer.ImportReferenceData.IntakeProgramKey;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.ImportReport.ImportRowWarning;
import vn.edu.qnu.events.importer.StudentColumnMapping.Field;
import vn.edu.qnu.events.importer.ValidatedStudentRow.RowAction;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Row-level validation, cross-field checking, deduplication, coalescing, and warning engine
 * for QNU student imports (Profile A 45-column export and Profile B standard template).
 */
@Component
public class StudentRowValidator {

    private static final int MAX_FULL_NAME_LENGTH = 150;
    private static final int MAX_DEPARTMENT_CODE_LENGTH = 30;
    private static final int MAX_PERSONAL_EMAIL_LENGTH = 150;
    private static final int MAX_QNU_EMAIL_LENGTH = 255;
    private static final int MIN_BIRTH_YEAR = 1970;
    private static final int MAX_BIRTH_YEAR = 2015;
    private static final short MIN_INTAKE_NO = 40;
    private static final short MAX_INTAKE_NO = 60;
    private static final short COHORT_BASE_YEAR = 1977;

    private static final Pattern STUDENT_ID_PATTERN = Pattern.compile("^[0-9]{10}$");
    private static final Pattern STUDENT_NAME_PATTERN = Pattern.compile("^[\\p{L}\\p{M}\\s'\\-.]+$");
    private static final Pattern CONTAINS_LETTER_PATTERN = Pattern.compile("\\p{L}");
    private static final Pattern CONTAINS_DIGIT_PATTERN = Pattern.compile("\\p{Nd}");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );
    private static final Pattern DEPT_PREFIX_PATTERN = Pattern.compile("^\\[[^\\]]+\\]\\s*");
    private static final Pattern SPEC_CODE_PATTERN = Pattern.compile("^[0-9]{3,4}$");
    private static final Pattern ID_CARD_PATTERN = Pattern.compile("^[0-9]{9}$|^[0-9]{12}$");
    private static final Pattern INTAKE_DIGITS_PATTERN = Pattern.compile("^[0-9]{1,3}$");

    private static final DateTimeFormatter DMY_STRICT = DateTimeFormatter.ofPattern("dd/MM/uuuu")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter ISO_STRICT = DateTimeFormatter.ofPattern("uuuu-MM-dd")
            .withResolverStyle(ResolverStyle.STRICT);

    private final QnuEmailGenerator qnuEmailGenerator;

    public StudentRowValidator(QnuEmailGenerator qnuEmailGenerator) {
        this.qnuEmailGenerator = Objects.requireNonNull(qnuEmailGenerator, "qnuEmailGenerator must not be null");
    }

    /**
     * Result of validating all rows in a parsed table, preserving physical row order.
     */
    public record ValidationOutcome(
            List<ValidatedStudentRow> validRows,
            List<ImportRowError> errors,
            List<ImportRowWarning> warnings
    ) {
        public ValidationOutcome {
            validRows = validRows == null ? List.of() : List.copyOf(validRows);
            errors = errors == null ? List.of() : List.copyOf(errors);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    /**
     * Validates every row fail-fast in physical file order so that
     * {@code outcome.validRows().size() + outcome.errors().size() == table.rows().size()}.
     */
    public ValidationOutcome validateAll(
            ParsedTable table,
            StudentColumnMapping mapping,
            ImportReferenceData refData,
            ImportMode importMode,
            boolean allowClassTransfer
    ) {
        Objects.requireNonNull(table, "table must not be null");
        Objects.requireNonNull(mapping, "mapping must not be null");
        Objects.requireNonNull(refData, "refData must not be null");

        ImportMode effectiveMode = importMode != null ? importMode : ImportMode.UPSERT;
        List<ValidatedStudentRow> validRows = new ArrayList<>();
        List<ImportRowError> errors = new ArrayList<>();
        List<ImportRowWarning> warnings = new ArrayList<>();

        Map<String, Integer> seenStudentIds = new HashMap<>();
        Map<String, Integer> seenQnuEmails = new HashMap<>();

        for (ParsedRow row : table.rows()) {
            validateSingleRow(
                    row,
                    table.headers(),
                    mapping,
                    refData,
                    effectiveMode,
                    allowClassTransfer,
                    seenStudentIds,
                    seenQnuEmails,
                    validRows,
                    errors,
                    warnings
            );
        }

        return new ValidationOutcome(validRows, errors, warnings);
    }

    private void validateSingleRow(
            ParsedRow row,
            List<String> headers,
            StudentColumnMapping mapping,
            ImportReferenceData refData,
            ImportMode importMode,
            boolean allowClassTransfer,
            Map<String, Integer> seenStudentIds,
            Map<String, Integer> seenQnuEmails,
            List<ValidatedStudentRow> validRows,
            List<ImportRowError> errors,
            List<ImportRowWarning> warnings
    ) {
        int rowNumber = row.rowNumber();
        String studentCode = mapping.rawValue(row, Field.STUDENT_ID).trim();

        // 1. Formula injection scan across ALL raw values BEFORE trimming
        ImportRowError formulaError = checkFormulaInjection(row, headers, studentCode);
        if (formulaError != null) {
            errors.add(formulaError);
            return;
        }

        // 2. StudentID validation & intra-file uniqueness
        if (studentCode.isEmpty()) {
            errors.add(rowError(rowNumber, "", "StudentID",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'StudentID' (Mã sinh viên) không được để trống."));
            return;
        }
        if (!STUDENT_ID_PATTERN.matcher(studentCode).matches()) {
            errors.add(rowError(rowNumber, studentCode, "StudentID",
                    ImportErrorCode.ROW_INVALID_STUDENT_ID_FORMAT, studentCode,
                    "Mã sinh viên phải gồm đúng 10 chữ số (0-9)."));
            return;
        }
        Integer firstRow = seenStudentIds.putIfAbsent(studentCode, rowNumber);
        if (firstRow != null) {
            errors.add(rowError(rowNumber, studentCode, "StudentID",
                    ImportErrorCode.ROW_DUPLICATE_STUDENT_ID_IN_FILE, studentCode,
                    "Trùng mã sinh viên '" + studentCode + "' với dòng " + firstRow + " trong cùng tệp."));
            return;
        }

        // 3. StudentName validation
        NameResolution nameResolution = resolveAndValidateName(row, rowNumber, studentCode, mapping);
        if (nameResolution.error() != null) {
            errors.add(nameResolution.error());
            return;
        }
        String fullName = nameResolution.fullName();

        // 4. Class lookup
        ClassResolution classResolution = resolveAndValidateClass(row, rowNumber, studentCode, mapping, refData);
        if (classResolution.error() != null) {
            errors.add(classResolution.error());
            return;
        }
        ClassRef targetClass = classResolution.targetClass();

        // 5. Department cross-check
        String rawDeptCode = mapping.rawValue(row, Field.DEPARTMENT_CODE).trim();
        ImportRowError deptError = validateDepartment(row, rowNumber, studentCode, rawDeptCode, mapping, targetClass);
        if (deptError != null) {
            errors.add(deptError);
            return;
        }

        // 6. Specialization cross-check
        String rawSpecCode = mapping.rawValue(row, Field.SPECIALIZATION_CODE).trim();
        ImportRowError specError = validateSpecialization(rowNumber, studentCode, rawSpecCode, targetClass);
        if (specError != null) {
            errors.add(specError);
            return;
        }

        // 7. Optional fields
        OptionalFieldsResult optionalFields = parseAndValidateOptionalFields(row, rowNumber, studentCode, mapping);
        if (optionalFields.error() != null) {
            errors.add(optionalFields.error());
            return;
        }

        // 8. Login ID collision
        ExistingLoginRef loginRef = refData.existingByLoginId().get(studentCode);
        if (loginRef != null && (loginRef.studentCode() == null || !studentCode.equals(loginRef.studentCode()))) {
            errors.add(rowError(rowNumber, studentCode, "StudentID",
                    ImportErrorCode.ROW_DUPLICATE_LOGIN_ID, studentCode,
                    "Mã đăng nhập '" + studentCode + "' đã được sử dụng bởi một tài khoản khác."));
            return;
        }

        // 9. Existing student / ImportMode / Class transfer check
        ExistingStudentRef existing = refData.existingByStudentCode().get(studentCode);
        if (existing != null) {
            if (importMode == ImportMode.CREATE_ONLY) {
                errors.add(rowError(rowNumber, studentCode, "StudentID",
                        ImportErrorCode.ROW_STUDENT_ALREADY_EXISTS, studentCode,
                        "Sinh viên '" + studentCode + "' đã tồn tại trong hệ thống."));
                return;
            }
            if (importMode == ImportMode.SKIP_EXISTING) {
                validRows.add(new ValidatedStudentRow(
                        rowNumber,
                        RowAction.SKIP,
                        existing.userId(),
                        studentCode,
                        fullName,
                        targetClass.id(),
                        existing.classId(),
                        false,
                        normalizeLower(existing.email()),
                        existing.status(),
                        false,
                        existing.personalEmail(),
                        existing.birthDate(),
                        existing.gender(),
                        existing.idCard(),
                        existing.studyStatusCode(),
                        existing.intakeNo(),
                        existing.specializationCode(),
                        existing.departmentCode()
                ));
                return;
            }
            if (existing.classId() != null && !existing.classId().equals(targetClass.id()) && !allowClassTransfer) {
                String classField = !classResolution.rawClassName().isEmpty() ? "ClassStudentName" : "ClassId";
                String rejectedClass = !classResolution.rawClassName().isEmpty()
                        ? classResolution.rawClassName()
                        : classResolution.rawClassId();
                errors.add(rowError(rowNumber, studentCode, classField,
                        ImportErrorCode.ROW_CLASS_CHANGE_REQUIRES_CONFIRMATION, rejectedClass,
                        "Sinh viên '" + studentCode + "' đã thuộc lớp khác; cần bật allowClassTransfer=true để chuyển lớp."));
                return;
            }
        }

        // 10. QNU Email resolution & uniqueness
        QnuEmailResolution emailResolution = resolveAndValidateQnuEmail(
                row, rowNumber, studentCode, fullName, mapping, existing, refData, seenQnuEmails
        );
        if (emailResolution.error() != null) {
            errors.add(emailResolution.error());
            return;
        }
        String resolvedQnuEmail = emailResolution.email();

        // 11. Coalesce & diff for existing student (UPSERT) or new student (CREATE)
        ValidatedStudentRow validated = buildValidatedRow(
                rowNumber,
                studentCode,
                fullName,
                targetClass,
                existing,
                resolvedQnuEmail,
                optionalFields,
                rawSpecCode,
                rawDeptCode
        );
        validRows.add(validated);

        // 12. Non-blocking warnings for valid CREATE / UPDATE / UNCHANGED rows
        collectWarnings(row, mapping, refData, targetClass, validated, warnings);
    }

    private ImportRowError checkFormulaInjection(ParsedRow row, List<String> headers, String identifier) {
        List<String> rawValues = row.rawValues();
        for (int i = 0; i < rawValues.size(); i++) {
            String raw = rawValues.get(i);
            if (raw != null && !raw.isEmpty()) {
                String trimmed = raw.trim();
                String stripped = raw.strip();
                if (isFormulaTrigger(raw.charAt(0))
                        || (!trimmed.isEmpty() && isFormulaTrigger(trimmed.charAt(0)))
                        || (!stripped.isEmpty() && isFormulaTrigger(stripped.charAt(0)))) {
                    String fieldName = resolveHeaderName(headers, i);
                    return rowError(
                            row.rowNumber(),
                            identifier,
                            fieldName,
                            ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED,
                            raw,
                            "Giá trị trường '" + fieldName + "' chứa ký tự công thức bảng tính không an toàn."
                    );
                }
            }
        }
        return null;
    }

    private static boolean isFormulaTrigger(char c) {
        return c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r';
    }

    private static String resolveHeaderName(List<String> headers, int index) {
        if (headers != null && index >= 0 && index < headers.size()) {
            String rawHeader = headers.get(index);
            if (rawHeader != null) {
                String cleaned = rawHeader.replace("\uFEFF", "").trim();
                if (!cleaned.isEmpty()) {
                    return cleaned;
                }
            }
        }
        return "Column" + (index + 1);
    }

    private NameResolution resolveAndValidateName(
            ParsedRow row,
            int rowNumber,
            String studentCode,
            StudentColumnMapping mapping
    ) {
        String rawName = mapping.rawValue(row, Field.STUDENT_NAME).trim();
        if (rawName.isEmpty()) {
            String lastName = mapping.rawValue(row, Field.LAST_NAME).trim();
            String firstName = mapping.rawValue(row, Field.FIRST_NAME).trim();
            if (!lastName.isEmpty() && !firstName.isEmpty()) {
                rawName = lastName + " " + firstName;
            } else if (!lastName.isEmpty()) {
                rawName = lastName;
            } else {
                rawName = firstName;
            }
        }

        if (rawName.isEmpty()) {
            return new NameResolution(null, rowError(rowNumber, studentCode, "StudentName",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'StudentName' (Họ và tên) không được để trống."));
        }
        if (containsControlCharacters(rawName)) {
            return new NameResolution(null, rowError(rowNumber, studentCode, "StudentName",
                    ImportErrorCode.ROW_INVALID_STUDENT_NAME, rawName,
                    "Họ và tên sinh viên chứa ký tự điều khiển không hợp lệ."));
        }

        String normalized = collapseWhitespace(Normalizer.normalize(rawName, Normalizer.Form.NFC)).trim();
        if (normalized.isEmpty()) {
            return new NameResolution(null, rowError(rowNumber, studentCode, "StudentName",
                    ImportErrorCode.ROW_MISSING_REQUIRED_FIELD, "",
                    "Trường bắt buộc 'StudentName' (Họ và tên) không được để trống."));
        }
        if (normalized.length() > MAX_FULL_NAME_LENGTH) {
            return new NameResolution(null, rowError(rowNumber, studentCode, "StudentName",
                    ImportErrorCode.ROW_FIELD_TOO_LONG, normalized,
                    "Họ và tên vượt quá giới hạn tối đa 150 ký tự."));
        }
        if (normalized.length() < 2
                || CONTAINS_DIGIT_PATTERN.matcher(normalized).find()
                || !STUDENT_NAME_PATTERN.matcher(normalized).matches()
                || !CONTAINS_LETTER_PATTERN.matcher(normalized).find()) {
            return new NameResolution(null, rowError(rowNumber, studentCode, "StudentName",
                    ImportErrorCode.ROW_INVALID_STUDENT_NAME, normalized,
                    "Họ và tên sinh viên không hợp lệ (tối thiểu 2 ký tự, không chứa chữ số hoặc ký tự đặc biệt)."));
        }
        return new NameResolution(normalized, null);
    }

    private ClassResolution resolveAndValidateClass(
            ParsedRow row,
            int rowNumber,
            String studentCode,
            StudentColumnMapping mapping,
            ImportReferenceData refData
    ) {
        String rawClassId = mapping.rawValue(row, Field.CLASS_ID).trim();
        String rawClassName = mapping.rawValue(row, Field.CLASS_NAME).trim();
        if (rawClassId.isEmpty() && rawClassName.isEmpty()) {
            return new ClassResolution(null, rawClassId, rawClassName, rowError(rowNumber, studentCode, "ClassStudentName",
                    ImportErrorCode.ROW_MISSING_CLASS_REFERENCE, "",
                    "Thiếu thông tin lớp sinh hoạt (cần cung cấp ClassId hoặc ClassStudentName)."));
        }

        ClassRef byId = null;
        if (!rawClassId.isEmpty()) {
            if (!UUID_PATTERN.matcher(rawClassId).matches()) {
                return new ClassResolution(null, rawClassId, rawClassName, rowError(rowNumber, studentCode, "ClassId",
                        ImportErrorCode.ROW_INVALID_UUID_FORMAT, rawClassId,
                        "ClassId '" + rawClassId + "' không đúng định dạng UUID."));
            }
            byId = refData.classesById().get(UUID.fromString(rawClassId));
            if (byId == null) {
                return new ClassResolution(null, rawClassId, rawClassName, rowError(rowNumber, studentCode, "ClassId",
                        ImportErrorCode.ROW_CLASS_NOT_FOUND, rawClassId,
                        "Không tìm thấy lớp với ClassId '" + rawClassId + "' trong danh mục hệ thống."));
            }
        }

        ClassRef byName = null;
        if (!rawClassName.isEmpty()) {
            String normalizedKey = ImportReferenceData.normalizeLookupKey(rawClassName);
            byName = refData.classesByNormalizedCode().get(normalizedKey);
            if (byName == null) {
                byName = refData.classesByNormalizedName().get(normalizedKey);
            }
            if (byName == null) {
                return new ClassResolution(null, rawClassId, rawClassName, rowError(rowNumber, studentCode, "ClassStudentName",
                        ImportErrorCode.ROW_CLASS_NOT_FOUND, rawClassName,
                        "Không tìm thấy lớp '" + rawClassName + "' trong danh mục hệ thống."));
            }
        }

        if (byId != null && byName != null && !byId.id().equals(byName.id())) {
            return new ClassResolution(null, rawClassId, rawClassName, rowError(rowNumber, studentCode, "ClassStudentName",
                    ImportErrorCode.ROW_CLASS_ID_NAME_MISMATCH, rawClassName,
                    "ClassId và ClassStudentName trỏ tới hai lớp khác nhau."));
        }

        return new ClassResolution(byId != null ? byId : byName, rawClassId, rawClassName, null);
    }

    private ImportRowError validateDepartment(
            ParsedRow row,
            int rowNumber,
            String studentCode,
            String rawDeptCode,
            StudentColumnMapping mapping,
            ClassRef targetClass
    ) {
        if (!rawDeptCode.isEmpty()) {
            if (rawDeptCode.length() > MAX_DEPARTMENT_CODE_LENGTH) {
                return rowError(rowNumber, studentCode, "DepartmentCode",
                        ImportErrorCode.ROW_FIELD_TOO_LONG, rawDeptCode,
                        "Mã khoa vượt quá giới hạn tối đa 30 ký tự.");
            }
            if (targetClass.departmentCode() != null
                    && !targetClass.departmentCode().trim().equalsIgnoreCase(rawDeptCode)) {
                return rowError(rowNumber, studentCode, "DepartmentCode",
                        ImportErrorCode.ROW_DEPARTMENT_CLASS_MISMATCH, rawDeptCode,
                        "Khoa '" + rawDeptCode + "' không khớp với khoa của lớp '"
                                + targetClass.name() + "' ('" + targetClass.departmentCode() + "').");
            }
        }

        String rawDeptName = mapping.rawValue(row, Field.DEPARTMENT_NAME).trim();
        if (!rawDeptName.isEmpty()) {
            String inputNorm = normalizeDepartmentName(rawDeptName);
            String classDeptNorm = normalizeDepartmentName(targetClass.departmentName());
            String classFacultyNorm = normalizeDepartmentName(targetClass.facultyName());
            boolean hasTargetDept = !classDeptNorm.isEmpty() || !classFacultyNorm.isEmpty();
            boolean matchesDept = !classDeptNorm.isEmpty() && inputNorm.equals(classDeptNorm);
            boolean matchesFaculty = !classFacultyNorm.isEmpty() && inputNorm.equals(classFacultyNorm);
            if (hasTargetDept && !matchesDept && !matchesFaculty) {
                return rowError(rowNumber, studentCode, "DepartmentName",
                        ImportErrorCode.ROW_DEPARTMENT_CLASS_MISMATCH, rawDeptName,
                        "Tên khoa '" + rawDeptName + "' không khớp với khoa của lớp '" + targetClass.name() + "'.");
            }
        }
        return null;
    }

    private ImportRowError validateSpecialization(
            int rowNumber,
            String studentCode,
            String rawSpecCode,
            ClassRef targetClass
    ) {
        if (rawSpecCode.isEmpty()) {
            return null;
        }
        if (!SPEC_CODE_PATTERN.matcher(rawSpecCode).matches()) {
            return rowError(rowNumber, studentCode, "SpecializationCode",
                    ImportErrorCode.ROW_INVALID_FIELD_FORMAT, rawSpecCode,
                    "Mã ngành '" + rawSpecCode + "' phải gồm 3 hoặc 4 chữ số.");
        }
        if (targetClass.specializationCode() == null || targetClass.specializationCode().isBlank()) {
            return null;
        }
        if (!matchesClassSpecialization(rawSpecCode, targetClass)) {
            return rowError(rowNumber, studentCode, "SpecializationCode",
                    ImportErrorCode.ROW_SPECIALIZATION_CLASS_MISMATCH, rawSpecCode,
                    "Mã ngành '" + rawSpecCode + "' không khớp với ngành của lớp '"
                            + targetClass.name() + "' ('" + targetClass.specializationCode() + "').");
        }
        return null;
    }

    private static boolean matchesClassSpecialization(String inputSpecCode, ClassRef targetClass) {
        String classSpec = targetClass.specializationCode().trim();
        String classParent = targetClass.parentSpecializationCode() != null
                ? targetClass.parentSpecializationCode().trim()
                : null;
        if (inputSpecCode.equals(classSpec)) {
            return true;
        }
        if (classParent != null && !classParent.isEmpty() && inputSpecCode.equals(classParent)) {
            return true;
        }
        return inputSpecCode.length() == 4
                && classSpec.length() == 3
                && inputSpecCode.startsWith(classSpec);
    }

    private OptionalFieldsResult parseAndValidateOptionalFields(
            ParsedRow row,
            int rowNumber,
            String studentCode,
            StudentColumnMapping mapping
    ) {
        String rawPersonalEmail = mapping.rawValue(row, Field.PERSONAL_EMAIL).trim();
        String personalEmail = null;
        if (!rawPersonalEmail.isEmpty()) {
            if (rawPersonalEmail.length() > MAX_PERSONAL_EMAIL_LENGTH) {
                return OptionalFieldsResult.error(rowError(rowNumber, studentCode, "Email",
                        ImportErrorCode.ROW_FIELD_TOO_LONG, rawPersonalEmail,
                        "Địa chỉ email cá nhân vượt quá giới hạn tối đa 150 ký tự."));
            }
            if (!qnuEmailGenerator.isValidPersonalEmail(rawPersonalEmail)) {
                return OptionalFieldsResult.error(rowError(rowNumber, studentCode, "Email",
                        ImportErrorCode.ROW_INVALID_EMAIL, rawPersonalEmail,
                        "Địa chỉ email '" + rawPersonalEmail + "' không đúng định dạng chuẩn."));
            }
            personalEmail = rawPersonalEmail;
        }

        String rawBirthDay = mapping.rawValue(row, Field.BIRTH_DAY).trim();
        LocalDate birthDate = null;
        if (!rawBirthDay.isEmpty()) {
            birthDate = parseBirthDate(rawBirthDay);
            if (birthDate == null) {
                return OptionalFieldsResult.error(rowError(rowNumber, studentCode, "BirthDay",
                        ImportErrorCode.ROW_INVALID_BIRTH_DATE, rawBirthDay,
                        "Ngày sinh '" + rawBirthDay + "' không hợp lệ (định dạng dd/MM/yyyy hoặc yyyy-MM-dd, năm 1970-2015)."));
            }
        }

        String rawGenders = mapping.rawValue(row, Field.GENDERS).trim();
        String rawGenderBool = mapping.rawValue(row, Field.GENDER_BOOL).trim();
        String gender = null;
        if (!rawGenders.isEmpty()) {
            gender = normalizeGenderText(rawGenders);
            if (gender == null) {
                return OptionalFieldsResult.error(rowError(rowNumber, studentCode, "Genders",
                        ImportErrorCode.ROW_INVALID_FIELD_FORMAT, rawGenders,
                        "Giới tính '" + rawGenders + "' không hợp lệ (chỉ chấp nhận Nam, Nữ, Khác)."));
            }
        } else if (!rawGenderBool.isEmpty()) {
            gender = normalizeGenderBool(rawGenderBool);
            if (gender == null) {
                return OptionalFieldsResult.error(rowError(rowNumber, studentCode, "Gender",
                        ImportErrorCode.ROW_INVALID_FIELD_FORMAT, rawGenderBool,
                        "Giá trị giới tính boolean '" + rawGenderBool + "' không hợp lệ."));
            }
        }

        String rawIdCard = mapping.rawValue(row, Field.ID_CARD).trim();
        String idCard = null;
        if (!rawIdCard.isEmpty()) {
            if (!ID_CARD_PATTERN.matcher(rawIdCard).matches()) {
                return OptionalFieldsResult.error(rowError(rowNumber, studentCode, "IDCard",
                        ImportErrorCode.ROW_INVALID_FIELD_FORMAT, rawIdCard,
                        "Số CMND/CCCD '" + rawIdCard + "' phải gồm đúng 9 hoặc 12 chữ số."));
            }
            idCard = rawIdCard;
        }

        String rawIntakeNo = mapping.rawValue(row, Field.INTAKE_NO).trim();
        Short intakeNo = null;
        if (!rawIntakeNo.isEmpty()) {
            intakeNo = parseIntakeNo(rawIntakeNo);
            if (intakeNo == null) {
                return OptionalFieldsResult.error(rowError(rowNumber, studentCode, "IntakeNo",
                        ImportErrorCode.ROW_INVALID_FIELD_FORMAT, rawIntakeNo,
                        "Khóa học '" + rawIntakeNo + "' phải là số nguyên trong khoảng 40..60."));
            }
        }

        String rawStudyStatus = mapping.rawValue(row, Field.STUDY_STATUS_ID).trim();
        ParsedStudyStatus studyStatus = null;
        if (!rawStudyStatus.isEmpty()) {
            studyStatus = parseStudyStatus(rawStudyStatus);
            if (studyStatus == null) {
                return OptionalFieldsResult.error(rowError(rowNumber, studentCode, "StudyStatusID",
                        ImportErrorCode.ROW_INVALID_STUDY_STATUS, rawStudyStatus,
                        "Trạng thái học tập '" + rawStudyStatus + "' không hợp lệ."));
            }
        }

        return new OptionalFieldsResult(
                personalEmail, birthDate, gender, idCard, intakeNo, studyStatus, null
        );
    }

    private QnuEmailResolution resolveAndValidateQnuEmail(
            ParsedRow row,
            int rowNumber,
            String studentCode,
            String fullName,
            StudentColumnMapping mapping,
            ExistingStudentRef existing,
            ImportReferenceData refData,
            Map<String, Integer> seenQnuEmails
    ) {
        String rawQnuEmail = mapping.rawValue(row, Field.QNU_EMAIL).trim();
        String resolvedEmail;
        if (!rawQnuEmail.isEmpty()) {
            if (rawQnuEmail.length() > MAX_QNU_EMAIL_LENGTH) {
                return new QnuEmailResolution(null, rowError(rowNumber, studentCode, "QnuEmail",
                        ImportErrorCode.ROW_FIELD_TOO_LONG, rawQnuEmail,
                        "Email QNU vượt quá giới hạn tối đa 255 ký tự."));
            }
            if (!qnuEmailGenerator.isValidAllowedQnuEmail(rawQnuEmail)) {
                return new QnuEmailResolution(null, rowError(rowNumber, studentCode, "QnuEmail",
                        ImportErrorCode.ROW_INVALID_EMAIL, rawQnuEmail,
                        "Email QNU '" + rawQnuEmail + "' không đúng định dạng hoặc không thuộc tên miền QNU cho phép."));
            }
            resolvedEmail = rawQnuEmail.toLowerCase(Locale.ROOT);
        } else if (existing != null && existing.email() != null && !existing.email().isBlank()) {
            resolvedEmail = existing.email().trim().toLowerCase(Locale.ROOT);
        } else {
            resolvedEmail = qnuEmailGenerator.generate(fullName, studentCode);
        }

        UUID existingUserId = existing != null ? existing.userId() : null;
        UUID ownerId = refData.userIdByLowerEmail().get(resolvedEmail);
        if (ownerId != null && !Objects.equals(ownerId, existingUserId)) {
            return new QnuEmailResolution(null, rowError(rowNumber, studentCode, "QnuEmail",
                    ImportErrorCode.ROW_DUPLICATE_QNU_EMAIL, resolvedEmail,
                    "Email QNU '" + resolvedEmail + "' đã thuộc về một tài khoản khác trong hệ thống."));
        }

        Integer firstEmailRow = seenQnuEmails.putIfAbsent(resolvedEmail, rowNumber);
        if (firstEmailRow != null) {
            return new QnuEmailResolution(null, rowError(rowNumber, studentCode, "QnuEmail",
                    ImportErrorCode.ROW_DUPLICATE_QNU_EMAIL, resolvedEmail,
                    "Email QNU '" + resolvedEmail + "' bị trùng với dòng " + firstEmailRow + " trong cùng tệp."));
        }

        return new QnuEmailResolution(resolvedEmail, null);
    }

    private ValidatedStudentRow buildValidatedRow(
            int rowNumber,
            String studentCode,
            String fullName,
            ClassRef targetClass,
            ExistingStudentRef existing,
            String resolvedQnuEmail,
            OptionalFieldsResult opt,
            String rawSpecCode,
            String rawDeptCode
    ) {
        String personalEmail = coalesce(opt.personalEmail(), existing != null ? existing.personalEmail() : null);
        LocalDate birthDate = coalesce(opt.birthDate(), existing != null ? existing.birthDate() : null);
        String gender = coalesce(opt.gender(), existing != null ? existing.gender() : null);
        String idCard = coalesce(opt.idCard(), existing != null ? existing.idCard() : null);
        Short intakeNo = coalesce(opt.intakeNo(), existing != null ? existing.intakeNo() : null);
        String specCode = coalesce(!rawSpecCode.isEmpty() ? rawSpecCode : null,
                existing != null ? existing.specializationCode() : null);
        String deptCode = coalesce(!rawDeptCode.isEmpty() ? rawDeptCode : null,
                existing != null ? existing.departmentCode() : null);

        Short studyStatusCode;
        String targetUserStatus;
        if (opt.studyStatus() != null) {
            studyStatusCode = opt.studyStatus().code();
            // Never auto-unlock an existing LOCKED user when re-importing CSV
            if (existing != null && "LOCKED".equalsIgnoreCase(existing.status())) {
                targetUserStatus = "LOCKED";
            } else {
                targetUserStatus = opt.studyStatus().userStatus();
            }
        } else if (existing != null) {
            targetUserStatus = existing.status() != null
                    ? existing.status().toUpperCase(Locale.ROOT)
                    : "ACTIVE";
            studyStatusCode = existing.studyStatusCode() != null
                    ? existing.studyStatusCode()
                    : ("LOCKED".equals(targetUserStatus) ? (short) 4 : (short) 1);
        } else {
            studyStatusCode = (short) 1;
            targetUserStatus = "ACTIVE";
        }

        boolean shouldLockActiveUser = existing != null
                && "ACTIVE".equalsIgnoreCase(existing.status())
                && "LOCKED".equalsIgnoreCase(targetUserStatus);
        boolean classTransferred = existing != null && !Objects.equals(existing.classId(), targetClass.id());

        RowAction action;
        if (existing == null) {
            action = RowAction.CREATE;
        } else if (isUnchanged(
                existing,
                fullName,
                targetClass.id(),
                resolvedQnuEmail,
                shouldLockActiveUser,
                personalEmail,
                birthDate,
                gender,
                idCard,
                studyStatusCode,
                intakeNo,
                specCode,
                deptCode
        )) {
            action = RowAction.UNCHANGED;
        } else {
            action = RowAction.UPDATE;
        }

        return new ValidatedStudentRow(
                rowNumber,
                action,
                existing != null ? existing.userId() : null,
                studentCode,
                fullName,
                targetClass.id(),
                existing != null ? existing.classId() : null,
                classTransferred,
                resolvedQnuEmail,
                targetUserStatus,
                shouldLockActiveUser,
                personalEmail,
                birthDate,
                gender,
                idCard,
                studyStatusCode,
                intakeNo,
                specCode,
                deptCode
        );
    }

    private static boolean isUnchanged(
            ExistingStudentRef existing,
            String fullName,
            UUID targetClassId,
            String resolvedQnuEmail,
            boolean shouldLockActiveUser,
            String personalEmail,
            LocalDate birthDate,
            String gender,
            String idCard,
            Short studyStatusCode,
            Short intakeNo,
            String specCode,
            String deptCode
    ) {
        return existing.hasProfileRow()
                && !shouldLockActiveUser
                && Objects.equals(fullName, existing.fullName())
                && Objects.equals(targetClassId, existing.classId())
                && Objects.equals(resolvedQnuEmail, normalizeLower(existing.email()))
                && Objects.equals(personalEmail, existing.personalEmail())
                && Objects.equals(birthDate, existing.birthDate())
                && Objects.equals(gender, existing.gender())
                && Objects.equals(idCard, existing.idCard())
                && Objects.equals(studyStatusCode, existing.studyStatusCode())
                && Objects.equals(intakeNo, existing.intakeNo())
                && Objects.equals(specCode, existing.specializationCode())
                && Objects.equals(deptCode, existing.departmentCode());
    }

    private void collectWarnings(
            ParsedRow row,
            StudentColumnMapping mapping,
            ImportReferenceData refData,
            ClassRef targetClass,
            ValidatedStudentRow validated,
            List<ImportRowWarning> warnings
    ) {
        int rowNumber = validated.rowNumber();
        String studentCode = validated.studentCode();
        Short effectiveIntakeNo = validated.intakeNo() != null
                ? validated.intakeNo()
                : inferIntakeFromStudentCode(studentCode);

        if (effectiveIntakeNo != null && targetClass.cohortYear() != null) {
            short effectiveCohortYear = (short) (COHORT_BASE_YEAR + effectiveIntakeNo);
            if (effectiveCohortYear != targetClass.cohortYear()) {
                warnings.add(new ImportRowWarning(
                        rowNumber,
                        studentCode,
                        "IntakeNo",
                        ImportErrorCode.WARN_COHORT_CLASS_DIFF,
                        String.valueOf(effectiveIntakeNo),
                        "Khóa học suy ra (" + effectiveIntakeNo + " / năm " + effectiveCohortYear
                                + ") khác với khóa của lớp '" + targetClass.name()
                                + "' (năm " + targetClass.cohortYear() + ")."
                ));
            }
        }

        if (targetClass.specializationCode() != null && !targetClass.specializationCode().isBlank()) {
            String targetSpec3 = resolveThreeDigitClassSpec(targetClass);
            String mssvSpec = studentCode.substring(3, 6);
            if (targetSpec3 != null && !mssvSpec.equals(targetSpec3)) {
                warnings.add(new ImportRowWarning(
                        rowNumber,
                        studentCode,
                        "StudentID",
                        ImportErrorCode.WARN_STUDENT_ID_SPEC_DIFF,
                        mssvSpec,
                        "Mã ngành trong MSSV ('" + mssvSpec + "') khác với mã ngành của lớp '"
                                + targetClass.name() + "' ('" + targetSpec3 + "')."
                ));
            }
        }

        boolean missingIntakeProgramCol = mapping.hasColumn(Field.INTAKE_PROGRAM_ID)
                && mapping.rawValue(row, Field.INTAKE_PROGRAM_ID).trim().isEmpty();
        boolean dataIssuesMissingProgram = mapping.rawValue(row, Field.DATA_ISSUES)
                .toUpperCase(Locale.ROOT)
                .contains("MISSING_INTAKE_PROGRAM");
        boolean missingInCatalog = refData.hasAnyIntakePrograms()
                && effectiveIntakeNo != null
                && targetClass.specializationId() != null
                && !refData.intakeProgramKeys().contains(
                        new IntakeProgramKey(effectiveIntakeNo, targetClass.specializationId()));

        if (missingIntakeProgramCol || dataIssuesMissingProgram || missingInCatalog) {
            String rawValue = mapping.hasColumn(Field.INTAKE_PROGRAM_ID)
                    ? mapping.rawValue(row, Field.INTAKE_PROGRAM_ID).trim()
                    : "";
            warnings.add(new ImportRowWarning(
                    rowNumber,
                    studentCode,
                    "IntakeProgramId",
                    ImportErrorCode.WARN_MISSING_INTAKE_PROGRAM,
                    rawValue,
                    "Chưa có chương trình đào tạo theo ngành/khóa tương ứng; sinh viên vẫn được nhập theo lớp '"
                            + targetClass.name() + "'."
            ));
        }
    }

    private static String resolveThreeDigitClassSpec(ClassRef targetClass) {
        String classSpec = targetClass.specializationCode().trim();
        if (classSpec.length() == 3) {
            return classSpec;
        }
        if (classSpec.length() == 4) {
            String parent = targetClass.parentSpecializationCode();
            if (parent != null && !parent.isBlank()) {
                return parent.trim();
            }
            return classSpec.substring(0, 3);
        }
        return null;
    }

    private static Short inferIntakeFromStudentCode(String studentCode) {
        short prefix = Short.parseShort(studentCode.substring(0, 2));
        return (prefix >= MIN_INTAKE_NO && prefix <= MAX_INTAKE_NO) ? prefix : null;
    }

    private static LocalDate parseBirthDate(String raw) {
        LocalDate parsed = tryParseDate(raw, DMY_STRICT);
        if (parsed == null) {
            parsed = tryParseDate(raw, ISO_STRICT);
        }
        if (parsed == null) {
            return null;
        }
        int year = parsed.getYear();
        return (year >= MIN_BIRTH_YEAR && year <= MAX_BIRTH_YEAR) ? parsed : null;
    }

    private static LocalDate tryParseDate(String raw, DateTimeFormatter formatter) {
        try {
            return LocalDate.parse(raw, formatter);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static String normalizeGenderText(String raw) {
        String norm = ImportReferenceData.normalizeLookupKey(raw);
        return switch (norm) {
            case "nam" -> "Nam";
            case "nữ" -> "Nữ";
            case "khác" -> "Khác";
            default -> null;
        };
    }

    private static String normalizeGenderBool(String raw) {
        String norm = raw.toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "true", "1" -> "Nam";
            case "false", "0" -> "Nữ";
            default -> null;
        };
    }

    private static Short parseIntakeNo(String raw) {
        if (!INTAKE_DIGITS_PATTERN.matcher(raw).matches()) {
            return null;
        }
        short val = Short.parseShort(raw);
        return (val >= MIN_INTAKE_NO && val <= MAX_INTAKE_NO) ? val : null;
    }

    private static ParsedStudyStatus parseStudyStatus(String raw) {
        return switch (raw.toUpperCase(Locale.ROOT)) {
            case "1", "ACTIVE" -> new ParsedStudyStatus((short) 1, "ACTIVE");
            case "2" -> new ParsedStudyStatus((short) 2, "LOCKED");
            case "3" -> new ParsedStudyStatus((short) 3, "LOCKED");
            case "4", "LOCKED" -> new ParsedStudyStatus((short) 4, "LOCKED");
            case "7" -> new ParsedStudyStatus((short) 7, "LOCKED");
            default -> null;
        };
    }

    private static String normalizeDepartmentName(String name) {
        if (name == null || name.isBlank()) {
            return "";
        }
        String nfc = Normalizer.normalize(name, Normalizer.Form.NFC).trim();
        String stripped = DEPT_PREFIX_PATTERN.matcher(nfc).replaceFirst("");
        return ImportReferenceData.normalizeLookupKey(stripped);
    }

    private static boolean containsControlCharacters(String value) {
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            if (Character.isISOControl(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    private static String collapseWhitespace(String value) {
        return WHITESPACE_PATTERN.matcher(value).replaceAll(" ");
    }

    private static String normalizeLower(String value) {
        return (value == null || value.isBlank()) ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    private static <T> T coalesce(T primary, T fallback) {
        return primary != null ? primary : fallback;
    }

    private static ImportRowError rowError(
            int rowNumber,
            String identifier,
            String field,
            String errorCode,
            String rejectedValue,
            String message
    ) {
        return new ImportRowError(rowNumber, identifier, field, errorCode, rejectedValue, message);
    }

    private record NameResolution(String fullName, ImportRowError error) {
    }

    private record ClassResolution(ClassRef targetClass, String rawClassId, String rawClassName, ImportRowError error) {
    }

    private record ParsedStudyStatus(short code, String userStatus) {
    }

    private record OptionalFieldsResult(
            String personalEmail,
            LocalDate birthDate,
            String gender,
            String idCard,
            Short intakeNo,
            ParsedStudyStatus studyStatus,
            ImportRowError error
    ) {
        static OptionalFieldsResult error(ImportRowError error) {
            return new OptionalFieldsResult(null, null, null, null, null, null, error);
        }
    }

    private record QnuEmailResolution(String email, ImportRowError error) {
    }
}
