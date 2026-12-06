package vn.edu.qnu.events.importer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.DeptRef;
import vn.edu.qnu.events.importer.DepartmentImportValidator.ValidationOutcome;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.ValidatedDepartmentRow.RowAction;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

class DepartmentImportValidatorTest {

    private final StudentFileParser fileParser = new StudentFileParser();
    private final DepartmentImportValidator validator = new DepartmentImportValidator();

    @Test
    @DisplayName("Validates department-valid-sample.csv: 12 valid rows, [code] prefix stripped while raw_name preserved")
    void validatesDepartmentValidSample() throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of("docs/import-contract/samples/department-valid-sample.csv"));
        ParsedTable table = fileParser.parse(new MockMultipartFile(
                "file", "department-valid-sample.csv", "text/csv", bytes));
        DepartmentColumnMapping mapping = DepartmentColumnMapping.resolve(table.headers());

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, AcademicCatalogReferenceData.empty(), ImportMode.UPSERT);

        assertThat(outcome.errors()).isEmpty();
        assertThat(outcome.validRows()).hasSize(12);
        assertThat(outcome.validRows()).allMatch(r -> r.action() == RowAction.CREATE);

        ValidatedDepartmentRow cntt = outcome.validRows().get(1);
        assertThat(cntt.code()).isEqualTo("105");
        assertThat(cntt.id()).isEqualTo(UUID.fromString("24d2865f-ad8b-4c86-8a70-745045a98fbc"));
        assertThat(cntt.name()).isEqualTo("Khoa Công nghệ thông tin");
        assertThat(cntt.rawName()).isEqualTo("[105] Khoa Công nghệ thông tin");
    }

    @Test
    @DisplayName("Validates department-invalid-sample.csv: exact 2 valid rows and 7 expected errors")
    void validatesDepartmentInvalidSample() throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of("docs/import-contract/samples/department-invalid-sample.csv"));
        ParsedTable table = fileParser.parse(new MockMultipartFile(
                "file", "department-invalid-sample.csv", "text/csv", bytes));
        DepartmentColumnMapping mapping = DepartmentColumnMapping.resolve(table.headers());

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, AcademicCatalogReferenceData.empty(), ImportMode.UPSERT);

        assertThat(outcome.validRows()).extracting(ValidatedDepartmentRow::rowNumber)
                .containsExactly(2, 10);
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        tuple(3, ImportErrorCode.ROW_MISSING_REQUIRED_FIELD),
                        tuple(4, ImportErrorCode.ROW_DUPLICATE_CODE_IN_FILE),
                        tuple(5, ImportErrorCode.ROW_INVALID_UUID_FORMAT),
                        tuple(6, ImportErrorCode.ROW_MISSING_REQUIRED_FIELD),
                        tuple(7, ImportErrorCode.ROW_PARENT_NOT_FOUND),
                        tuple(8, ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                        tuple(9, ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED)
                );
    }

    @Test
    @DisplayName("2-pass resolution resolves 3-level child-before-parent and preserves leading zeros + UUID v5")
    void resolvesChildBeforeParentWithLeadingZerosAndUuidV5() {
        List<String> headers = List.of("DepartmentCode", "DepartmentName", "Parent");
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("105A", "Bộ môn Hệ thống thông tin", "105")),
                new ParsedRow(3, List.of("105", "[105] Khoa Công nghệ thông tin", "000")),
                new ParsedRow(4, List.of("000", "Trường Đại học Quy Nhơn", "")),
                new ParsedRow(5, List.of("001", "Ban Giám hiệu", "000"))
        );
        ParsedTable table = new ParsedTable("departments.csv", headers, rows);
        DepartmentColumnMapping mapping = DepartmentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, AcademicCatalogReferenceData.empty(), ImportMode.UPSERT);

        assertThat(outcome.errors()).isEmpty();
        assertThat(outcome.validRows()).hasSize(4);

        UUID id105A = DeterministicUuidV5.fromName("qnu:department:105A");
        UUID id105 = DeterministicUuidV5.fromName("qnu:department:105");
        UUID id000 = DeterministicUuidV5.fromName("qnu:department:000");

        assertThat(outcome.validRows().get(0)).satisfies(r -> {
            assertThat(r.id()).isEqualTo(id105A);
            assertThat(r.parentId()).isEqualTo(id105);
        });
        assertThat(outcome.validRows().get(1)).satisfies(r -> {
            assertThat(r.id()).isEqualTo(id105);
            assertThat(r.parentId()).isEqualTo(id000);
        });
        assertThat(outcome.validRows().get(2).code()).isEqualTo("000");
        assertThat(outcome.validRows().get(3).code()).isEqualTo("001");
        assertThat(outcome.validRows().get(3).parentId()).isEqualTo(id000);
    }

    @Test
    @DisplayName("Detects intra-file and cross-DB cycles and cascades ROW_PARENT_NOT_FOUND to dependents")
    void detectsCyclesAndCascadesToDependents() {
        UUID dbAId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        UUID dbBId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
        DeptRef dbA = new DeptRef(dbAId, "DBA", "Dept A", "Dept A", dbBId, true);
        DeptRef dbB = new DeptRef(dbBId, "DBB", "Dept B", "Dept B", null, true);

        AcademicCatalogReferenceData refData = new AcademicCatalogReferenceData(
                Map.of(dbAId, dbA, dbBId, dbB),
                Map.of("DBA", dbA, "DBB", dbB),
                Map.of(),
                Map.of(), Map.of(),
                Map.of(), Map.of(),
                Map.of(), Map.of(), Map.of(),
                Set.of(), Set.of()
        );

        List<String> headers = List.of("DepartmentCode", "DepartmentName", "Parent");
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("DBB", "Dept B", "DBA")),
                new ParsedRow(3, List.of("CYC1", "Cycle 1", "CYC2")),
                new ParsedRow(4, List.of("CYC2", "Cycle 2", "CYC1")),
                new ParsedRow(5, List.of("CHILD", "Dependent of cyclic", "CYC2")),
                new ParsedRow(6, List.of("ROOT_OK", "Valid Root", ""))
        );
        ParsedTable table = new ParsedTable("cycles.csv", headers, rows);
        DepartmentColumnMapping mapping = DepartmentColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(table, mapping, refData, ImportMode.UPSERT);

        assertThat(outcome.validRows()).extracting(ValidatedDepartmentRow::code)
                .containsExactly("ROOT_OK");
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        tuple(2, ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                        tuple(3, ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                        tuple(4, ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                        tuple(5, ImportErrorCode.ROW_PARENT_NOT_FOUND)
                );
    }

    @Test
    @DisplayName("UPSERT preserves DB id, flags nameChanged on rename, and handles CREATE_ONLY / SKIP_EXISTING / UUID conflict")
    void upsertRenameFlagAndModes() {
        UUID existingId = UUID.fromString("24d2865f-ad8b-4c86-8a70-745045a98fbc");
        DeptRef existing = new DeptRef(existingId, "105", "Khoa CNTT cũ", "[105] Khoa CNTT cũ", null, true);
        AcademicCatalogReferenceData refData = new AcademicCatalogReferenceData(
                Map.of(existingId, existing),
                Map.of("105", existing),
                Map.of(),
                Map.of(), Map.of(),
                Map.of(), Map.of(),
                Map.of(), Map.of(), Map.of(),
                Set.of(), Set.of()
        );

        List<String> headers = List.of("DepartmentCode", "DepartmentId", "DepartmentName");
        ParsedTable renameTable = new ParsedTable("rename.csv", headers, List.of(
                new ParsedRow(2, List.of("105", "", "[105] Khoa Công nghệ thông tin"))
        ));
        DepartmentColumnMapping mapping = DepartmentColumnMapping.resolve(headers);

        ValidationOutcome upsert = validator.validateAll(renameTable, mapping, refData, ImportMode.UPSERT);
        assertThat(upsert.validRows()).hasSize(1);
        assertThat(upsert.validRows().getFirst()).satisfies(r -> {
            assertThat(r.action()).isEqualTo(RowAction.UPDATE);
            assertThat(r.id()).isEqualTo(existingId);
            assertThat(r.nameChanged()).isTrue();
            assertThat(r.name()).isEqualTo("Khoa Công nghệ thông tin");
        });

        ValidationOutcome createOnly = validator.validateAll(renameTable, mapping, refData, ImportMode.CREATE_ONLY);
        assertThat(createOnly.validRows()).isEmpty();
        assertThat(createOnly.errors()).extracting(ImportRowError::errorCode)
                .containsExactly(ImportErrorCode.ROW_ALREADY_EXISTS);

        ValidationOutcome skip = validator.validateAll(renameTable, mapping, refData, ImportMode.SKIP_EXISTING);
        assertThat(skip.validRows()).hasSize(1);
        assertThat(skip.validRows().getFirst().action()).isEqualTo(RowAction.SKIP);

        ParsedTable uuidConflictTable = new ParsedTable("conflict.csv", headers, List.of(
                new ParsedRow(2, List.of("999", existingId.toString(), "Khoa Trùng UUID"))
        ));
        ValidationOutcome conflict = validator.validateAll(uuidConflictTable, mapping, refData, ImportMode.UPSERT);
        assertThat(conflict.errors()).extracting(ImportRowError::errorCode)
                .containsExactly(ImportErrorCode.ROW_DUPLICATE_UUID_CONFLICT);
    }

    @Test
    @DisplayName("Missing required header throws FILE_MISSING_REQUIRED_COLUMNS with missingColumns details")
    void missingHeaderThrowsFileMissingRequiredColumns() {
        assertThatThrownBy(() -> DepartmentColumnMapping.resolve(List.of("DepartmentCode", "Parent")))
                .isInstanceOf(ImportFileException.class)
                .satisfies(ex -> {
                    ImportFileException ife = (ImportFileException) ex;
                    assertThat(ife.getErrorCode()).isEqualTo(ImportErrorCode.FILE_MISSING_REQUIRED_COLUMNS);
                    assertThat(ife.getDetails().get("missingColumns")).isEqualTo(List.of("DepartmentName"));
                });
    }
}
