package vn.edu.qnu.events.importer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.DeptRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.SpecRef;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.ImportReport.ImportRowWarning;
import vn.edu.qnu.events.importer.SpecializationImportValidator.ValidationOutcome;
import vn.edu.qnu.events.importer.ValidatedSpecializationRow.RowAction;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

class SpecializationImportValidatorTest {

    private static final UUID DEPT_105_ID = UUID.fromString("24d2865f-ad8b-4c86-8a70-745045a98fbc");
    private static final UUID DEPT_109_ID = UUID.fromString("9808f56b-ff6f-4d64-b55c-e0b9f8f0ed84");
    private static final UUID DEPT_114_ID = UUID.fromString("4c666978-2e9f-4dea-b7d9-f1709b0ca011");
    private static final UUID DEPT_115_ID = UUID.fromString("bccbbc59-d02a-4a3d-abbf-91529f97866a");
    private static final UUID DEPT_201_ID = UUID.fromString("d0f597d3-f893-4967-b2da-70be84945ea7");

    private final StudentFileParser fileParser = new StudentFileParser();
    private final SpecializationImportValidator validator = new SpecializationImportValidator();

    @Test
    @DisplayName("Validates specialization-valid-sample.csv: 10 valid rows including 1051 -> 105 parent")
    void validatesSpecializationValidSample() throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of("docs/import-contract/samples/specialization-valid-sample.csv"));
        ParsedTable table = fileParser.parse(new MockMultipartFile(
                "file", "specialization-valid-sample.csv", "text/csv", bytes));
        SpecializationColumnMapping mapping = SpecializationColumnMapping.resolve(table.headers());

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleDepartmentsRefData(), ImportMode.UPSERT, false);

        assertThat(outcome.errors()).isEmpty();
        assertThat(outcome.validRows()).hasSize(10);
        assertThat(outcome.validRows().get(2)).satisfies(spec1051 -> {
            assertThat(spec1051.code()).isEqualTo("1051");
            assertThat(spec1051.parentId()).isEqualTo(UUID.fromString("0d03377f-f79f-4f20-840e-ef1390b4dd40"));
        });
    }

    @Test
    @DisplayName("Validates specialization-invalid-sample.csv: exact 1 valid row and 7 expected errors")
    void validatesSpecializationInvalidSample() throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of("docs/import-contract/samples/specialization-invalid-sample.csv"));
        ParsedTable table = fileParser.parse(new MockMultipartFile(
                "file", "specialization-invalid-sample.csv", "text/csv", bytes));
        SpecializationColumnMapping mapping = SpecializationColumnMapping.resolve(table.headers());

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleDepartmentsRefData(), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).extracting(ValidatedSpecializationRow::rowNumber)
                .containsExactly(2);
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        tuple(3, ImportErrorCode.ROW_INVALID_SPEC_CODE_FORMAT),
                        tuple(4, ImportErrorCode.ROW_DUPLICATE_CODE_IN_FILE),
                        tuple(5, ImportErrorCode.ROW_MISSING_REQUIRED_FIELD),
                        tuple(6, ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND),
                        tuple(7, ImportErrorCode.ROW_DEPARTMENT_ID_CODE_MISMATCH),
                        tuple(8, ImportErrorCode.ROW_CIRCULAR_PARENT_REFERENCE),
                        tuple(9, ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED)
                );
    }

    @Test
    @DisplayName("2-pass resolution accepts child 1051 before parent 105, handles external group UUID warning, and cascades failed parent")
    void resolvesChildBeforeParentAndExternalGroupWarning() {
        UUID externalGroupId = UUID.fromString("3a55eaf5-24a2-4940-ad32-2f86f766cb60");
        UUID badParentUuid = UUID.fromString("11111111-2222-4333-8444-555555555555");

        List<String> headers = List.of(
                "SpecializationId", "SpecializationCode", "SpecializationName",
                "DepartmentCode", "ParentSpecializationId"
        );
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("", "1051", "Khoa học máy tính", "105", "105")),
                new ParsedRow(3, List.of("", "105", "Công nghệ thông tin", "105", "")),
                new ParsedRow(4, List.of("", "101", "Sư phạm Toán học", "201", externalGroupId.toString())),
                new ParsedRow(5, List.of(badParentUuid.toString(), "990", "", "105", "")),
                new ParsedRow(6, List.of("", "9901", "Con của ngành lỗi", "105", badParentUuid.toString()))
        );
        ParsedTable table = new ParsedTable("specs.csv", headers, rows);
        SpecializationColumnMapping mapping = SpecializationColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleDepartmentsRefData(), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).extracting(ValidatedSpecializationRow::code)
                .containsExactly("1051", "105", "101");
        assertThat(outcome.validRows().get(0).parentId())
                .isEqualTo(DeterministicUuidV5.fromName("qnu:specialization:105"));
        assertThat(outcome.validRows().get(2).parentId()).isNull();
        assertThat(outcome.validRows().get(2).externalGroupId()).isEqualTo(externalGroupId);

        assertThat(outcome.warnings()).extracting(ImportRowWarning::rowNumber, ImportRowWarning::warningCode)
                .containsExactly(tuple(4, ImportErrorCode.WARN_EXTERNAL_PARENT_GROUP));
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        tuple(5, ImportErrorCode.ROW_MISSING_REQUIRED_FIELD),
                        tuple(6, ImportErrorCode.ROW_PARENT_NOT_FOUND)
                );
    }

    @Test
    @DisplayName("Blocks department change on specialization in use when allowHierarchyChange=false and permits when true")
    void enforcesHierarchyProtectionWhenInUse() {
        UUID specId = UUID.fromString("0d03377f-f79f-4f20-840e-ef1390b4dd40");
        SpecRef existingSpec = new SpecRef(
                specId, "105", "Công nghệ thông tin", "CNTT", "Information Technology",
                DEPT_105_ID, null, null, true
        );

        AcademicCatalogReferenceData base = sampleDepartmentsRefData();
        AcademicCatalogReferenceData refData = new AcademicCatalogReferenceData(
                base.departmentsById(),
                base.departmentsByCode(),
                base.departmentsByNormalizedName(),
                Map.of(specId, existingSpec),
                Map.of("105", existingSpec),
                Map.of(), Map.of(),
                Map.of(), Map.of(), Map.of(),
                Set.of(specId),
                Set.of()
        );

        List<String> headers = List.of("SpecializationCode", "SpecializationName", "DepartmentCode");
        ParsedTable table = new ParsedTable("change-dept.csv", headers, List.of(
                new ParsedRow(2, List.of("105", "Công nghệ thông tin", "201"))
        ));
        SpecializationColumnMapping mapping = SpecializationColumnMapping.resolve(headers);

        ValidationOutcome blocked = validator.validateAll(table, mapping, refData, ImportMode.UPSERT, false);
        assertThat(blocked.validRows()).isEmpty();
        assertThat(blocked.errors()).extracting(ImportRowError::errorCode)
                .containsExactly(ImportErrorCode.ROW_ORG_HIERARCHY_CHANGE_BLOCKED);

        ValidationOutcome allowed = validator.validateAll(table, mapping, refData, ImportMode.UPSERT, true);
        assertThat(allowed.errors()).isEmpty();
        assertThat(allowed.validRows()).hasSize(1);
        assertThat(allowed.validRows().getFirst()).satisfies(r -> {
            assertThat(r.action()).isEqualTo(RowAction.UPDATE);
            assertThat(r.hierarchyChanged()).isTrue();
            assertThat(r.previousDepartmentId()).isEqualTo(DEPT_105_ID);
            assertThat(r.departmentId()).isEqualTo(DEPT_201_ID);
        });
    }

    private static AcademicCatalogReferenceData sampleDepartmentsRefData() {
        List<DeptRef> depts = List.of(
                new DeptRef(DEPT_105_ID, "105", "Khoa Công nghệ thông tin", "[105] Khoa Công nghệ thông tin", null, true),
                new DeptRef(DEPT_109_ID, "109", "Khoa Ngoại ngữ", "[109] Khoa Ngoại ngữ", null, true),
                new DeptRef(DEPT_114_ID, "114", "Khoa Kinh tế và Kế toán", "[114] Khoa Kinh tế và Kế toán", null, true),
                new DeptRef(DEPT_115_ID, "115", "Khoa Tài chính - Ngân hàng và Quản trị kinh doanh",
                        "[115] Khoa Tài chính - Ngân hàng và Quản trị kinh doanh", null, true),
                new DeptRef(DEPT_201_ID, "201", "Khoa Sư phạm", "[201] Khoa Sư phạm", null, true)
        );
        Map<UUID, DeptRef> byId = new HashMap<>();
        Map<String, DeptRef> byCode = new HashMap<>();
        Map<String, DeptRef> byName = new HashMap<>();
        for (DeptRef dept : depts) {
            byId.put(dept.id(), dept);
            byCode.put(dept.code(), dept);
            byName.put(CatalogImportSupport.normalizeLookupKey(dept.name()), dept);
        }
        return new AcademicCatalogReferenceData(
                byId, byCode, byName,
                Map.of(), Map.of(),
                Map.of(), Map.of(),
                Map.of(), Map.of(), Map.of(),
                Set.of(), Set.of()
        );
    }
}
