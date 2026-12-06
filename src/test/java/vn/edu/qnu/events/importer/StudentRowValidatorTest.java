package vn.edu.qnu.events.importer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import vn.edu.qnu.events.importer.ImportReferenceData.ClassRef;
import vn.edu.qnu.events.importer.ImportReferenceData.ExistingLoginRef;
import vn.edu.qnu.events.importer.ImportReferenceData.ExistingStudentRef;
import vn.edu.qnu.events.importer.ImportReferenceData.IntakeProgramKey;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.StudentRowValidator.ValidationOutcome;
import vn.edu.qnu.events.importer.ValidatedStudentRow.RowAction;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class StudentRowValidatorTest {

    private static final UUID DEPT_105_ID = UUID.fromString("10000000-0000-0000-0000-000000000105");
    private static final UUID DEPT_201_ID = UUID.fromString("10000000-0000-0000-0000-000000000201");
    private static final UUID SPEC_105_ID = UUID.fromString("20000000-0000-0000-0000-000000000105");
    private static final UUID SPEC_101_ID = UUID.fromString("20000000-0000-0000-0000-000000000101");
    private static final UUID SPEC_1051_ID = UUID.fromString("20000000-0000-0000-0000-000000001051");

    private static final UUID CLASS_CNTT_46E_ID = UUID.fromString("915d2d89-8562-500a-a0ab-7a4d0bc27601");
    private static final UUID CLASS_SPT_46_ID = UUID.fromString("d0d65dbf-dd99-5a30-ae58-bf889a83d1d3");
    private static final UUID CLASS_SPT_48B_ID = UUID.fromString("7818b324-1c31-53da-8f56-faf06d9e0bb4");
    private static final UUID CLASS_SPT_48A_ID = UUID.fromString("fef4a0f6-b65e-5264-885f-ab3fc056d5e8");
    private static final UUID CLASS_SPT_49B_ID = UUID.fromString("b1d2765a-7a6b-521f-897a-cafb22da71d5");
    private static final UUID CLASS_SPT_49A_ID = UUID.fromString("bc65c97d-9695-5f7d-910f-f93e49683889");
    private static final UUID CLASS_CNTT_48A_ID = UUID.fromString("2e5165f3-d6c5-5ffe-993e-53cef30514ea");
    private static final UUID CLASS_SUBSPEC_46_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private final QnuEmailGenerator emailGenerator = new QnuEmailGenerator();
    private final StudentRowValidator validator = new StudentRowValidator(emailGenerator);
    private final StudentFileParser fileParser = new StudentFileParser();

    @Test
    @DisplayName("Validate file mẫu hợp lệ student-valid-sample.csv: 10 dòng CREATE, 0 lỗi")
    void validatesSampleValidCsv() throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of("docs/import-contract/samples/student-valid-sample.csv"));
        ParsedTable table = fileParser.parse(new MockMultipartFile(
                "file", "student-valid-sample.csv", "text/csv", bytes));
        StudentColumnMapping mapping = StudentColumnMapping.resolve(table.headers());
        ImportReferenceData refData = sampleRefData(Map.of(), Map.of(), Map.of());

        ValidationOutcome outcome = validator.validateAll(table, mapping, refData, ImportMode.UPSERT, false);

        assertThat(outcome.errors()).isEmpty();
        assertThat(outcome.validRows()).hasSize(10);
        assertThat(outcome.validRows()).allMatch(r -> r.action() == RowAction.CREATE);

        ValidatedStudentRow first = outcome.validRows().getFirst();
        assertThat(first.studentCode()).isEqualTo("4651050001");
        assertThat(first.resolvedQnuEmail()).isEqualTo("an4651050001@st.qnu.edu.vn");
        assertThat(first.personalEmail()).isEqualTo("anhoaivo101@gmail.com");
        assertThat(first.birthDate()).isEqualTo(LocalDate.of(2005, 3, 1));
        assertThat(first.gender()).isEqualTo("Nữ");
        assertThat(first.idCard()).isEqualTo("052305001122");
        assertThat(first.targetUserStatus()).isEqualTo("ACTIVE");

        ValidatedStudentRow second = outcome.validRows().get(1);
        assertThat(second.personalEmail()).isNull();

        ValidatedStudentRow last = outcome.validRows().getLast();
        assertThat(last.studentCode()).isEqualTo("4851050001");
        assertThat(last.studyStatusCode()).isEqualTo((short) 4);
        assertThat(last.targetUserStatus()).isEqualTo("LOCKED");
    }

    @Test
    @DisplayName("Validate file mẫu lỗi student-invalid-sample.csv: 3 hợp lệ, 9 lỗi đúng mã và cảnh báo thiếu CTĐT dòng 12")
    void validatesSampleInvalidCsv() throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of("docs/import-contract/samples/student-invalid-sample.csv"));
        ParsedTable table = fileParser.parse(new MockMultipartFile(
                "file", "student-invalid-sample.csv", "text/csv", bytes));
        StudentColumnMapping mapping = StudentColumnMapping.resolve(table.headers());
        ImportReferenceData refData = sampleRefData(Map.of(), Map.of(), Map.of());

        ValidationOutcome outcome = validator.validateAll(table, mapping, refData, ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).extracting(ValidatedStudentRow::rowNumber)
                .containsExactly(2, 12, 13);
        assertThat(outcome.errors()).hasSize(9);
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(3, ImportErrorCode.ROW_INVALID_STUDENT_ID_FORMAT),
                        org.assertj.core.groups.Tuple.tuple(4, ImportErrorCode.ROW_MISSING_REQUIRED_FIELD),
                        org.assertj.core.groups.Tuple.tuple(5, ImportErrorCode.ROW_DUPLICATE_STUDENT_ID_IN_FILE),
                        org.assertj.core.groups.Tuple.tuple(6, ImportErrorCode.ROW_MISSING_CLASS_REFERENCE),
                        org.assertj.core.groups.Tuple.tuple(7, ImportErrorCode.ROW_CLASS_NOT_FOUND),
                        org.assertj.core.groups.Tuple.tuple(8, ImportErrorCode.ROW_DEPARTMENT_CLASS_MISMATCH),
                        org.assertj.core.groups.Tuple.tuple(9, ImportErrorCode.ROW_INVALID_EMAIL),
                        org.assertj.core.groups.Tuple.tuple(10, ImportErrorCode.ROW_INVALID_BIRTH_DATE),
                        org.assertj.core.groups.Tuple.tuple(11, ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED)
                );

        assertThat(outcome.warnings())
                .extracting(w -> w.rowNumber(), w -> w.warningCode())
                .containsExactly(org.assertj.core.groups.Tuple.tuple(12, ImportErrorCode.WARN_MISSING_INTAKE_PROGRAM));
    }

    @Test
    @DisplayName("Chặn Formula Injection với =, +, -, @, \\t, \\r trước khi trim kể cả ở cột phụ")
    void rejectsFormulaInjectionBeforeTrimOnAnyColumn() {
        List<String> headers = List.of("StudentID", "StudentName", "ClassStudentName", "Notes");
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("4651050001", "Võ Hoài An", "Công nghệ thông tin 46E", "\t=1+1")),
                new ParsedRow(3, List.of("4651050002", "Võ Hoài Bình", "Công nghệ thông tin 46E", "\rCMD")),
                new ParsedRow(4, List.of("4651050003", "+Võ Hoài Cường", "Công nghệ thông tin 46E", "ok")),
                new ParsedRow(5, List.of("4651050004", "-Võ Hoài Dũng", "Công nghệ thông tin 46E", "ok")),
                new ParsedRow(6, List.of("4651050005", "@SUM(A1)", "Công nghệ thông tin 46E", "ok"))
        );
        ParsedTable table = new ParsedTable("formula.csv", headers, rows);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Map.of(), Map.of()), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).isEmpty();
        assertThat(outcome.errors()).hasSize(5);
        assertThat(outcome.errors()).extracting(ImportRowError::field, ImportRowError::errorCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Notes", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple("Notes", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple("StudentName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple("StudentName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple("StudentName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED)
                );
    }

    @Test
    @DisplayName("Chặn Formula Injection ẩn sau khoảng trắng đầu (ASCII & Unicode) trong khi vẫn cho phép khoảng trắng lành mạnh")
    void rejectsLeadingWhitespaceFormulaInjectionBypassesWhileAllowingBenignSpaces() {
        List<String> headers = List.of(
                "StudentID", "StudentName", "ClassStudentName", "DepartmentCode", "Email", "QnuEmail", "Notes"
        );
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("4651050001", "Võ Hoài An", "K46_105_E", "105", "an@gmail.com", " =1+1@st.qnu.edu.vn", "ok")),
                new ParsedRow(3, List.of("4651050002", "Võ Hoài Bình", "K46_105_E", "105", " +1+1@gmail.com", "", "ok")),
                new ParsedRow(4, List.of("4651050003", " =CMD|' /C calc'!A0", "K46_105_E", "105", "c@gmail.com", "", "ok")),
                new ParsedRow(5, List.of("4651050004", " -An", "K46_105_E", "105", "d@gmail.com", "", "ok")),
                new ParsedRow(6, List.of("4651050005", "Lê Văn E", "K46_105_E", "105", "e@gmail.com", "", "  @SUM(A1)")),
                new ParsedRow(7, List.of("4651050006", "Lê Văn F", "K46_105_E", "  =105", "f@gmail.com", "", "ok")),
                new ParsedRow(8, List.of("4651050007", "Lê Văn G", "K46_105_E", "105", "g@gmail.com", "", "\u2003=1+1")),
                new ParsedRow(9, List.of("4651050008", "Lê Văn H", "K46_105_E", "105", "h@gmail.com", "", " \t=1+1")),
                new ParsedRow(10, List.of("4651050009", "  Võ Hoài An  ", " K46_105_E ", " 105 ", "  ok@gmail.com ", "  an4651050009@st.qnu.edu.vn  ", "  ghi chú lành mạnh "))
        );
        ParsedTable table = new ParsedTable("formula-leading-space.csv", headers, rows);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Map.of(), Map.of()), ImportMode.UPSERT, false);

        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::field, ImportRowError::errorCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(2, "QnuEmail", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple(3, "Email", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple(4, "StudentName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple(5, "StudentName", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple(6, "Notes", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple(7, "DepartmentCode", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple(8, "Notes", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED),
                        org.assertj.core.groups.Tuple.tuple(9, "Notes", ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED)
                );
        assertThat(outcome.validRows()).hasSize(1);
        ValidatedStudentRow valid = outcome.validRows().getFirst();
        assertThat(valid.rowNumber()).isEqualTo(10);
        assertThat(valid.fullName()).isEqualTo("Võ Hoài An");
        assertThat(valid.personalEmail()).isEqualTo("ok@gmail.com");
        assertThat(valid.resolvedQnuEmail()).isEqualTo("an4651050009@st.qnu.edu.vn");
    }

    @Test
    @DisplayName("Email cá nhân >150 ký tự và QnuEmail >255 ký tự trả ROW_FIELD_TOO_LONG thay vì ROW_INVALID_EMAIL")
    void rejectsOverlongPersonalAndQnuEmailWithRowFieldTooLong() {
        String over150Email = "a".repeat(141) + "@gmail.com";
        String over255QnuEmail = "a".repeat(242) + "@st.qnu.edu.vn";
        assertThat(over150Email).hasSize(151);
        assertThat(over255QnuEmail).hasSize(256);

        List<String> headers = List.of("StudentID", "StudentName", "ClassStudentName", "Email", "QnuEmail");
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("4651050001", "Võ Hoài An", "K46_105_E", over150Email, "")),
                new ParsedRow(3, List.of("4651050002", "Võ Hoài Bình", "K46_105_E", "binh@gmail.com", over255QnuEmail)),
                new ParsedRow(4, List.of("4651050003", "Võ Hoài Cường", "K46_105_E", "not-an-email", ""))
        );
        ParsedTable table = new ParsedTable("overlong-email.csv", headers, rows);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Map.of(), Map.of()), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).isEmpty();
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::field, ImportRowError::errorCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(2, "Email", ImportErrorCode.ROW_FIELD_TOO_LONG),
                        org.assertj.core.groups.Tuple.tuple(3, "QnuEmail", ImportErrorCode.ROW_FIELD_TOO_LONG),
                        org.assertj.core.groups.Tuple.tuple(4, "Email", ImportErrorCode.ROW_INVALID_EMAIL)
                );
    }

    @Test
    @DisplayName("Kiểm tra StudentID: giữ số 0 đầu, từ chối ký hiệu khoa học, ghi nhận trùng ngay cả khi dòng đầu lỗi sau đó")
    void validatesStudentIdFormatLeadingZerosAndDuplicateTracking() {
        List<String> headers = List.of("StudentID", "StudentName", "ClassStudentName", "BirthDay");
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of(" 0151050001 ", "Nguyễn Đắc Độ", "Công nghệ thông tin 46E", "31/02/2005")),
                new ParsedRow(3, List.of("0151050001", "Nguyễn Đắc Độ", "Công nghệ thông tin 46E", "01/03/2005")),
                new ParsedRow(4, List.of("4.65105E+09", "Trần Văn A", "Công nghệ thông tin 46E", "01/03/2005")),
                new ParsedRow(5, List.of("", "Trần Văn B", "Công nghệ thông tin 46E", "01/03/2005")),
                new ParsedRow(6, List.of("0151050009", "Lê Văn C", "Công nghệ thông tin 46E", "01/03/2005"))
        );
        ParsedTable table = new ParsedTable("ids.csv", headers, rows);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Map.of(), Map.of()), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).hasSize(1);
        assertThat(outcome.validRows().getFirst().studentCode()).isEqualTo("0151050009");
        assertThat(outcome.validRows().getFirst().resolvedQnuEmail()).isEqualTo("c0151050009@st.qnu.edu.vn");

        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(2, ImportErrorCode.ROW_INVALID_BIRTH_DATE),
                        org.assertj.core.groups.Tuple.tuple(3, ImportErrorCode.ROW_DUPLICATE_STUDENT_ID_IN_FILE),
                        org.assertj.core.groups.Tuple.tuple(4, ImportErrorCode.ROW_INVALID_STUDENT_ID_FORMAT),
                        org.assertj.core.groups.Tuple.tuple(5, ImportErrorCode.ROW_MISSING_REQUIRED_FIELD)
                );
        assertThat(outcome.errors().get(1).message()).contains("dòng 2");
    }

    @Test
    @DisplayName("Kiểm tra StudentName: fallback LastName+FirstName, NFC, độ dài >150, ký tự điều khiển và số")
    void validatesStudentNameFallbackNormalizationAndInvalidCases() {
        List<String> headers = List.of("StudentID", "StudentName", "LastName", "FirstName", "ClassStudentName");
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("4651050001", "", "  H'Hen  ", " Niê ", "K46_105_E")),
                new ParsedRow(3, List.of("4651050002", "A".repeat(151), "", "", "K46_105_E")),
                new ParsedRow(4, List.of("4651050003", "A", "", "", "K46_105_E")),
                new ParsedRow(5, List.of("4651050004", "Nguyễn Văn 1", "", "", "K46_105_E")),
                new ParsedRow(6, List.of("4651050005", "Nguyễn\nVăn A", "", "", "K46_105_E")),
                new ParsedRow(7, List.of("4651050006", "Nguyễn $ Văn", "", "", "K46_105_E"))
        );
        ParsedTable table = new ParsedTable("names.csv", headers, rows);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Map.of(), Map.of()), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).hasSize(1);
        assertThat(outcome.validRows().getFirst().fullName()).isEqualTo("H'Hen Niê");
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(3, ImportErrorCode.ROW_FIELD_TOO_LONG),
                        org.assertj.core.groups.Tuple.tuple(4, ImportErrorCode.ROW_INVALID_STUDENT_NAME),
                        org.assertj.core.groups.Tuple.tuple(5, ImportErrorCode.ROW_INVALID_STUDENT_NAME),
                        org.assertj.core.groups.Tuple.tuple(6, ImportErrorCode.ROW_INVALID_STUDENT_NAME),
                        org.assertj.core.groups.Tuple.tuple(7, ImportErrorCode.ROW_INVALID_STUDENT_NAME)
                );
    }

    @Test
    @DisplayName("Kiểm tra đối chiếu Lớp, Khoa (tiền tố [mã]) và Chuyên ngành (3/4 chữ số)")
    void validatesClassDepartmentAndSpecializationCrossChecks() {
        List<String> headers = List.of(
                "StudentID", "StudentName", "ClassId", "ClassStudentName",
                "DepartmentCode", "DepartmentName", "SpecializationCode"
        );
        List<ParsedRow> rows = List.of(
                // Valid: matches class code/id, dept name with [105] prefix, 4-digit sub-spec 1051 under 105
                new ParsedRow(2, List.of("4651050001", "Võ Hoài An", CLASS_CNTT_46E_ID.toString(),
                        "Công nghệ thông tin 46E", "105", "[105] Khoa Công nghệ thông tin", "1051")),
                // Valid: class is sub-spec 1051 (parent 105), input is parent 105
                new ParsedRow(3, List.of("4651050002", "Võ Hoài Bình", CLASS_SUBSPEC_46_ID.toString(),
                        "", "105", "", "105")),
                // Error: invalid UUID format (short segments rejected too)
                new ParsedRow(4, List.of("4651050003", "Lê Văn C", "1-2-3-4-5", "", "", "", "")),
                // Error: ClassId and ClassStudentName point to different classes
                new ParsedRow(5, List.of("4651050004", "Lê Văn D", CLASS_CNTT_46E_ID.toString(),
                        "Sư phạm Toán học 46", "", "", "")),
                // Error: DepartmentName mismatch
                new ParsedRow(6, List.of("4651050005", "Lê Văn E", "", "K46_105_E",
                        "", "[201] Khoa Sư phạm", "")),
                // Error: DepartmentCode > 30 chars
                new ParsedRow(7, List.of("4651050006", "Lê Văn F", "", "K46_105_E",
                        "D".repeat(31), "", "")),
                // Error: SpecializationCode bad format
                new ParsedRow(8, List.of("4651050007", "Lê Văn G", "", "K46_105_E",
                        "", "", "10A")),
                // Error: SpecializationCode mismatch
                new ParsedRow(9, List.of("4651050008", "Lê Văn H", "", "K46_105_E",
                        "", "", "119"))
        );
        ParsedTable table = new ParsedTable("org.csv", headers, rows);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Map.of(), Map.of()), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).extracting(ValidatedStudentRow::rowNumber)
                .containsExactly(2, 3);
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(4, ImportErrorCode.ROW_INVALID_UUID_FORMAT),
                        org.assertj.core.groups.Tuple.tuple(5, ImportErrorCode.ROW_CLASS_ID_NAME_MISMATCH),
                        org.assertj.core.groups.Tuple.tuple(6, ImportErrorCode.ROW_DEPARTMENT_CLASS_MISMATCH),
                        org.assertj.core.groups.Tuple.tuple(7, ImportErrorCode.ROW_FIELD_TOO_LONG),
                        org.assertj.core.groups.Tuple.tuple(8, ImportErrorCode.ROW_INVALID_FIELD_FORMAT),
                        org.assertj.core.groups.Tuple.tuple(9, ImportErrorCode.ROW_SPECIALIZATION_CLASS_MISMATCH)
                );
    }

    @Test
    @DisplayName("Kiểm tra các trường tùy chọn: BirthDay ISO/DMY, Genders/Gender boolean, IDCard, IntakeNo, StudyStatusID")
    void validatesOptionalFieldsParsingAndErrors() {
        List<String> headers = List.of(
                "StudentID", "StudentName", "ClassStudentName",
                "BirthDay", "Genders", "Gender", "IDCard", "IntakeNo", "StudyStatusID"
        );
        List<ParsedRow> rows = List.of(
                // Valid: ISO date, Gender boolean fallback ("false" -> Nữ), 9-digit IDCard, StudyStatusID=LOCKED
                new ParsedRow(2, List.of("4651050001", "Võ Hoài An", "K46_105_E",
                        "2005-03-01", "", "false", "012345678", "46", "LOCKED")),
                // Valid: Genders overrides Gender boolean, Khác normalized
                new ParsedRow(3, List.of("4651050002", "Trần Bình", "K46_105_E",
                        "01/01/1970", "khác", "true", "052205001122", "60", "ACTIVE")),
                // Invalid birth year (< 1970)
                new ParsedRow(4, List.of("4651050003", "Lê C", "K46_105_E",
                        "31/12/1969", "Nam", "", "", "", "")),
                // Invalid birth year (> 2015)
                new ParsedRow(5, List.of("4651050004", "Lê D", "K46_105_E",
                        "2016-01-01", "Nam", "", "", "", "")),
                // Invalid Gender text
                new ParsedRow(6, List.of("4651050005", "Lê E", "K46_105_E",
                        "01/03/2005", "Unknown", "", "", "", "")),
                // Invalid IDCard length
                new ParsedRow(7, List.of("4651050006", "Lê F", "K46_105_E",
                        "01/03/2005", "Nam", "", "1234567890", "", "")),
                // Invalid IntakeNo out of 40..60
                new ParsedRow(8, List.of("4651050007", "Lê G", "K46_105_E",
                        "01/03/2005", "Nam", "", "", "39", "")),
                // Invalid StudyStatusID
                new ParsedRow(9, List.of("4651050008", "Lê H", "K46_105_E",
                        "01/03/2005", "Nam", "", "", "46", "5"))
        );
        ParsedTable table = new ParsedTable("opt.csv", headers, rows);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Map.of(), Map.of()), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).hasSize(2);
        ValidatedStudentRow r1 = outcome.validRows().get(0);
        assertThat(r1.birthDate()).isEqualTo(LocalDate.of(2005, 3, 1));
        assertThat(r1.gender()).isEqualTo("Nữ");
        assertThat(r1.idCard()).isEqualTo("012345678");
        assertThat(r1.studyStatusCode()).isEqualTo((short) 4);
        assertThat(r1.targetUserStatus()).isEqualTo("LOCKED");

        ValidatedStudentRow r2 = outcome.validRows().get(1);
        assertThat(r2.gender()).isEqualTo("Khác");
        assertThat(r2.studyStatusCode()).isEqualTo((short) 1);
        assertThat(r2.targetUserStatus()).isEqualTo("ACTIVE");

        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(4, ImportErrorCode.ROW_INVALID_BIRTH_DATE),
                        org.assertj.core.groups.Tuple.tuple(5, ImportErrorCode.ROW_INVALID_BIRTH_DATE),
                        org.assertj.core.groups.Tuple.tuple(6, ImportErrorCode.ROW_INVALID_FIELD_FORMAT),
                        org.assertj.core.groups.Tuple.tuple(7, ImportErrorCode.ROW_INVALID_FIELD_FORMAT),
                        org.assertj.core.groups.Tuple.tuple(8, ImportErrorCode.ROW_INVALID_FIELD_FORMAT),
                        org.assertj.core.groups.Tuple.tuple(9, ImportErrorCode.ROW_INVALID_STUDY_STATUS)
                );
    }

    @Test
    @DisplayName("Kiểm tra ImportMode, Login ID collision, No Silent Overwrite (LOCKED), Coalesce và Chuyển lớp")
    void validatesModesCollisionsCoalesceAndClassTransfer() {
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        UUID u3 = UUID.randomUUID();
        UUID otherOwnerId = UUID.randomUUID();

        ExistingStudentRef lockedStudent = new ExistingStudentRef(
                u1, "4651050001", "4651050001", "Võ Hoài An",
                CLASS_CNTT_46E_ID, "LOCKED", "an4651050001@st.qnu.edu.vn", true, true,
                "an@gmail.com", LocalDate.of(2005, 3, 1), "Nữ", "052305001122",
                (short) 1, (short) 46, "105", "105"
        );
        ExistingStudentRef activeStudent = new ExistingStudentRef(
                u2, "4651050002", "4651050002", "Trần Bình",
                CLASS_CNTT_46E_ID, "ACTIVE", "binh4651050002@st.qnu.edu.vn", false, true,
                "binh@gmail.com", LocalDate.of(2005, 4, 1), "Nam", "052205002233",
                (short) 1, (short) 46, "105", "105"
        );
        ExistingStudentRef activeMissingProfile = new ExistingStudentRef(
                u3, "4651050003", "4651050003", "Lê Cường",
                CLASS_CNTT_46E_ID, "ACTIVE", null, false, false,
                null, null, null, null,
                null, null, null, null
        );

        Map<String, ExistingStudentRef> byCode = Map.of(
                "4651050001", lockedStudent,
                "4651050002", activeStudent,
                "4651050003", activeMissingProfile
        );
        Map<String, ExistingLoginRef> byLogin = Map.of(
                "4651050001", new ExistingLoginRef(u1, "4651050001", "4651050001"),
                "4651050002", new ExistingLoginRef(u2, "4651050002", "4651050002"),
                "4651050003", new ExistingLoginRef(u3, "4651050003", "4651050003"),
                "4651050099", new ExistingLoginRef(otherOwnerId, "4651050099", null)
        );
        Map<String, UUID> byEmail = Map.of(
                "an4651050001@st.qnu.edu.vn", u1,
                "binh4651050002@st.qnu.edu.vn", u2,
                "taken@st.qnu.edu.vn", otherOwnerId
        );
        ImportReferenceData refData = sampleRefData(byCode, byLogin, byEmail);

        List<String> headers = List.of("StudentID", "StudentName", "ClassStudentName", "StudyStatusID", "QnuEmail");
        List<ParsedRow> rows = List.of(
                // Locked user with StudyStatusID=1 and blank optionals -> UNCHANGED, stays LOCKED, preserves profile
                new ParsedRow(2, List.of("4651050001", "Võ Hoài An", "K46_105_E", "1", "")),
                // Active user transferring class without confirmation -> error when allowClassTransfer=false
                new ParsedRow(3, List.of("4651050002", "Trần Bình", "K48_105_A", "4", "")),
                // Active user missing profile row + missing email -> UPDATE (fills profile + generates email)
                new ParsedRow(4, List.of("4651050003", "Lê Cường", "K46_105_E", "", "")),
                // Login ID already owned by non-student account -> ROW_DUPLICATE_LOGIN_ID
                new ParsedRow(5, List.of("4651050099", "Phạm D", "K46_105_E", "", "")),
                // QnuEmail belongs to another DB user -> ROW_DUPLICATE_QNU_EMAIL
                new ParsedRow(6, List.of("4651050004", "Đỗ E", "K46_105_E", "", "taken@st.qnu.edu.vn")),
                // QnuEmail domain not allowed -> ROW_INVALID_EMAIL
                new ParsedRow(7, List.of("4651050005", "Ngô F", "K46_105_E", "", "ngo@evil-st.qnu.edu.vn"))
        );
        ParsedTable table = new ParsedTable("upsert.csv", headers, rows);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(headers);

        ValidationOutcome noTransfer = validator.validateAll(table, mapping, refData, ImportMode.UPSERT, false);
        assertThat(noTransfer.validRows()).hasSize(2);
        ValidatedStudentRow keptLocked = noTransfer.validRows().get(0);
        assertThat(keptLocked.action()).isEqualTo(RowAction.UNCHANGED);
        assertThat(keptLocked.targetUserStatus()).isEqualTo("LOCKED");
        assertThat(keptLocked.shouldLockActiveUser()).isFalse();
        assertThat(keptLocked.personalEmail()).isEqualTo("an@gmail.com");

        ValidatedStudentRow filledProfile = noTransfer.validRows().get(1);
        assertThat(filledProfile.action()).isEqualTo(RowAction.UPDATE);
        assertThat(filledProfile.resolvedQnuEmail()).isEqualTo("cuong4651050003@st.qnu.edu.vn");

        assertThat(noTransfer.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(3, ImportErrorCode.ROW_CLASS_CHANGE_REQUIRES_CONFIRMATION),
                        org.assertj.core.groups.Tuple.tuple(5, ImportErrorCode.ROW_DUPLICATE_LOGIN_ID),
                        org.assertj.core.groups.Tuple.tuple(6, ImportErrorCode.ROW_DUPLICATE_QNU_EMAIL),
                        org.assertj.core.groups.Tuple.tuple(7, ImportErrorCode.ROW_INVALID_EMAIL)
                );

        // With allowClassTransfer=true, row 3 updates, transfers class, and locks active user
        ParsedTable transferOnly = new ParsedTable("transfer.csv", headers, List.of(rows.get(1)));
        ValidationOutcome allowed = validator.validateAll(transferOnly, mapping, refData, ImportMode.UPSERT, true);
        assertThat(allowed.errors()).isEmpty();
        assertThat(allowed.validRows()).hasSize(1);
        ValidatedStudentRow transferred = allowed.validRows().getFirst();
        assertThat(transferred.action()).isEqualTo(RowAction.UPDATE);
        assertThat(transferred.classTransferred()).isTrue();
        assertThat(transferred.previousClassId()).isEqualTo(CLASS_CNTT_46E_ID);
        assertThat(transferred.targetClassId()).isEqualTo(CLASS_CNTT_48A_ID);
        assertThat(transferred.shouldLockActiveUser()).isTrue();
        assertThat(transferred.targetUserStatus()).isEqualTo("LOCKED");

        // CREATE_ONLY rejects existing student
        ParsedTable singleExisting = new ParsedTable("create_only.csv", headers, List.of(rows.getFirst()));
        ValidationOutcome createOnly = validator.validateAll(
                singleExisting, mapping, refData, ImportMode.CREATE_ONLY, false);
        assertThat(createOnly.validRows()).isEmpty();
        assertThat(createOnly.errors()).extracting(ImportRowError::errorCode)
                .containsExactly(ImportErrorCode.ROW_STUDENT_ALREADY_EXISTS);

        // SKIP_EXISTING produces RowAction.SKIP even when class differs
        ParsedTable skipTable = new ParsedTable("skip.csv", headers, List.of(rows.get(1)));
        ValidationOutcome skipExisting = validator.validateAll(
                skipTable, mapping, refData, ImportMode.SKIP_EXISTING, false);
        assertThat(skipExisting.errors()).isEmpty();
        assertThat(skipExisting.validRows()).hasSize(1);
        assertThat(skipExisting.validRows().getFirst().action()).isEqualTo(RowAction.SKIP);
    }

    @Test
    @DisplayName("Phát hiện trùng QnuEmail trong cùng tệp (không phân biệt hoa thường)")
    void rejectsIntraFileDuplicateQnuEmail() {
        List<String> headers = List.of("StudentID", "StudentName", "ClassStudentName", "QnuEmail");
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("4651050001", "Võ Hoài An", "K46_105_E", "")),
                new ParsedRow(3, List.of("4651050002", "Trần Bình", "K46_105_E", "AN4651050001@ST.QNU.EDU.VN"))
        );
        ParsedTable table = new ParsedTable("dup_email.csv", headers, rows);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Map.of(), Map.of()), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).hasSize(1);
        assertThat(outcome.errors()).hasSize(1);
        assertThat(outcome.errors().getFirst().errorCode()).isEqualTo(ImportErrorCode.ROW_DUPLICATE_QNU_EMAIL);
        assertThat(outcome.errors().getFirst().rowNumber()).isEqualTo(3);
    }

    @Test
    @DisplayName("Sinh đủ 3 loại cảnh báo WARN_COHORT_CLASS_DIFF, WARN_STUDENT_ID_SPEC_DIFF, WARN_MISSING_INTAKE_PROGRAM")
    void emitsAllWarningTypesOnValidRows() {
        List<String> headers = List.of(
                "StudentID", "StudentName", "ClassStudentName", "IntakeNo", "IntakeProgramId", "DataIssues"
        );
        // Student code 47-5-119-0001 (cohort 47 -> 2024, spec 119) placed in K46_105_E (cohortYear 2023, spec 105)
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("4751190001", "Nguyễn Cảnh Báo", "K46_105_E", "47", "", "")),
                new ParsedRow(3, List.of("4651050001", "Võ Hoài An", "K46_105_E", "46", "IP-46-105", "MISSING_INTAKE_PROGRAM"))
        );
        ParsedTable table = new ParsedTable("warnings.csv", headers, rows);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Map.of(), Map.of()), ImportMode.UPSERT, false);

        assertThat(outcome.errors()).isEmpty();
        assertThat(outcome.validRows()).hasSize(2);
        assertThat(outcome.warnings()).extracting(w -> w.rowNumber(), w -> w.warningCode())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(2, ImportErrorCode.WARN_COHORT_CLASS_DIFF),
                        org.assertj.core.groups.Tuple.tuple(2, ImportErrorCode.WARN_STUDENT_ID_SPEC_DIFF),
                        org.assertj.core.groups.Tuple.tuple(2, ImportErrorCode.WARN_MISSING_INTAKE_PROGRAM),
                        org.assertj.core.groups.Tuple.tuple(3, ImportErrorCode.WARN_MISSING_INTAKE_PROGRAM)
                );
    }

    private static ImportReferenceData sampleRefData(
            Map<String, ExistingStudentRef> existingByCode,
            Map<String, ExistingLoginRef> existingByLogin,
            Map<String, UUID> userIdByLowerEmail
    ) {
        List<ClassRef> classes = List.of(
                new ClassRef(CLASS_CNTT_46E_ID, "K46_105_E", "Công nghệ thông tin 46E",
                        "Khoa Công nghệ thông tin", (short) 2023,
                        DEPT_105_ID, "105", "Khoa Công nghệ thông tin",
                        SPEC_105_ID, "105", null),
                new ClassRef(CLASS_SPT_46_ID, "K46_101", "Sư phạm Toán học 46",
                        "Khoa Sư phạm", (short) 2023,
                        DEPT_201_ID, "201", "Khoa Sư phạm",
                        SPEC_101_ID, "101", null),
                new ClassRef(CLASS_SPT_48B_ID, "K48_101_B", "Sư phạm Toán học K48B",
                        "Khoa Sư phạm", (short) 2025,
                        DEPT_201_ID, "201", "Khoa Sư phạm",
                        SPEC_101_ID, "101", null),
                new ClassRef(CLASS_SPT_48A_ID, "K48_101_A", "Sư phạm Toán học K48A",
                        "Khoa Sư phạm", (short) 2025,
                        DEPT_201_ID, "201", "Khoa Sư phạm",
                        SPEC_101_ID, "101", null),
                new ClassRef(CLASS_SPT_49B_ID, "K49_101_B", "Sư phạm Toán học K49B",
                        "Khoa Sư phạm", (short) 2026,
                        DEPT_201_ID, "201", "Khoa Sư phạm",
                        SPEC_101_ID, "101", null),
                new ClassRef(CLASS_SPT_49A_ID, "K49_101_A", "Sư phạm Toán học K49A",
                        "Khoa Sư phạm", (short) 2026,
                        DEPT_201_ID, "201", "Khoa Sư phạm",
                        SPEC_101_ID, "101", null),
                new ClassRef(CLASS_CNTT_48A_ID, "K48_105_A", "Công nghệ thông tin K48A",
                        "Khoa Công nghệ thông tin", (short) 2025,
                        DEPT_105_ID, "105", "Khoa Công nghệ thông tin",
                        SPEC_105_ID, "105", null),
                new ClassRef(CLASS_SUBSPEC_46_ID, "K46_1051_A", "Kỹ thuật dữ liệu 46A",
                        "Khoa Công nghệ thông tin", (short) 2023,
                        DEPT_105_ID, "105", "Khoa Công nghệ thông tin",
                        SPEC_1051_ID, "1051", "105")
        );

        Map<UUID, ClassRef> byId = new HashMap<>();
        Map<String, ClassRef> byCode = new HashMap<>();
        Map<String, ClassRef> byName = new HashMap<>();
        for (ClassRef c : classes) {
            byId.put(c.id(), c);
            byCode.put(ImportReferenceData.normalizeLookupKey(c.code()), c);
            byName.put(ImportReferenceData.normalizeLookupKey(c.name()), c);
        }

        Set<IntakeProgramKey> intakePrograms = Set.of(
                new IntakeProgramKey((short) 46, SPEC_105_ID),
                new IntakeProgramKey((short) 46, SPEC_101_ID),
                new IntakeProgramKey((short) 48, SPEC_101_ID),
                new IntakeProgramKey((short) 48, SPEC_105_ID)
        );

        return new ImportReferenceData(
                byId,
                byCode,
                byName,
                intakePrograms,
                existingByCode,
                existingByLogin,
                userIdByLowerEmail
        );
    }
}
