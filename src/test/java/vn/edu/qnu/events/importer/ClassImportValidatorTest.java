package vn.edu.qnu.events.importer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.ClassRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.DeptRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.SpecRef;
import vn.edu.qnu.events.importer.ClassImportValidator.ValidationOutcome;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.ImportReport.ImportRowWarning;
import vn.edu.qnu.events.importer.ValidatedClassRow.RowAction;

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

class ClassImportValidatorTest {

    private static final UUID DEPT_105_ID = UUID.fromString("24d2865f-ad8b-4c86-8a70-745045a98fbc");
    private static final UUID DEPT_114_ID = UUID.fromString("4c666978-2e9f-4dea-b7d9-f1709b0ca011");
    private static final UUID DEPT_115_ID = UUID.fromString("bccbbc59-d02a-4a3d-abbf-91529f97866a");
    private static final UUID DEPT_116_ID = UUID.fromString("8496601b-1021-497f-bf86-bbe763de6bb2");
    private static final UUID DEPT_201_ID = UUID.fromString("d0f597d3-f893-4967-b2da-70be84945ea7");

    private static final UUID SPEC_101_ID = UUID.fromString("97668d0c-7ebb-4a79-885b-3c064831d570");
    private static final UUID SPEC_105_ID = UUID.fromString("0d03377f-f79f-4f20-840e-ef1390b4dd40");
    private static final UUID SPEC_119_ID = UUID.fromString("5a868897-78e5-41b4-b05b-8b5babe628bb");
    private static final UUID SPEC_121_ID = UUID.fromString("77777777-0000-4000-8000-000000000121");
    private static final UUID SPEC_410_ID = UUID.fromString("9b13720a-817c-40c8-98b2-6224c5e16620");
    private static final UUID SPEC_412_ID = UUID.fromString("f1000000-0000-4000-8000-000000000412");
    private static final UUID SPEC_502_ID = UUID.fromString("f1000000-0000-4000-8000-000000000502");
    private static final UUID SPEC_503_ID = UUID.fromString("f1000000-0000-4000-8000-000000000503");

    private final StudentFileParser fileParser = new StudentFileParser();
    private final ClassImportValidator validator = new ClassImportValidator();

    @Test
    @DisplayName("Validates class-valid-sample.csv: 10 valid rows with exact UUIDs and cohort years")
    void validatesClassValidSample() throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of("docs/import-contract/samples/class-valid-sample.csv"));
        ParsedTable table = fileParser.parse(new MockMultipartFile(
                "file", "class-valid-sample.csv", "text/csv", bytes));
        ClassColumnMapping mapping = ClassColumnMapping.resolve(table.headers());

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Set.of()), ImportMode.UPSERT, false);

        assertThat(outcome.errors()).isEmpty();
        assertThat(outcome.validRows()).hasSize(10);
        assertThat(outcome.validRows().getFirst()).satisfies(r -> {
            assertThat(r.id()).isEqualTo(UUID.fromString("915d2d89-8562-500a-a0ab-7a4d0bc27601"));
            assertThat(r.code()).isEqualTo("K46_105_E");
            assertThat(r.cohortYear()).isEqualTo((short) 2023);
            assertThat(r.facultyName()).isEqualTo("Khoa Công nghệ thông tin");
        });
    }

    @Test
    @DisplayName("Validates class-invalid-sample.csv: exact 1 valid row and 7 expected errors even when 412/502/503 specs exist")
    void validatesClassInvalidSample() throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of("docs/import-contract/samples/class-invalid-sample.csv"));
        ParsedTable table = fileParser.parse(new MockMultipartFile(
                "file", "class-invalid-sample.csv", "text/csv", bytes));
        ClassColumnMapping mapping = ClassColumnMapping.resolve(table.headers());

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Set.of()), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).extracting(ValidatedClassRow::rowNumber)
                .containsExactly(2);
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        tuple(3, ImportErrorCode.ROW_UNRESOLVED_SPECIALIZATION),
                        tuple(4, ImportErrorCode.ROW_UNRESOLVED_SPECIALIZATION),
                        tuple(5, ImportErrorCode.ROW_UNRESOLVED_SPECIALIZATION),
                        tuple(6, ImportErrorCode.ROW_DUPLICATE_CLASS_IN_FILE),
                        tuple(7, ImportErrorCode.ROW_CLASS_CODE_TOO_LONG),
                        tuple(8, ImportErrorCode.ROW_DEPARTMENT_SPEC_MISMATCH),
                        tuple(9, ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND)
                );
    }

    @Test
    @DisplayName("Auto-generates ClassCode, emits WARN_CLASS_NAME_SPELLING_DIFF, and rejects >30 char auto codes")
    void autoGeneratesClassCodeAndEmitsSpellingDiffWarning() {
        List<String> headers = List.of(
                "ClassStudentName", "ClassCode", "DepartmentCode", "SpecializationCode",
                "InferredSpecializationCode", "IntakeNo", "ClassSection", "MatchMethod", "NeedsReview"
        );
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("Kỹ thuật cơ khi động lực K48", "", "116", "121", "121", "48", "",
                        "unaccented_name_department_student_code", "false")),
                new ParsedRow(3, List.of("Kỹ thuật cơ khi động lực K49", "", "116", "121", "121", "49", "A",
                        "exact_name_department_student_code", "false")),
                new ParsedRow(4, List.of("Lớp section quá dài K49", "", "105", "105", "105", "49",
                        "SECTION_NAME_EXCEEDS_THIRTY_CHARS", "exact_name_department_student_code", "false"))
        );
        ParsedTable table = new ParsedTable("classes.csv", headers, rows);
        ClassColumnMapping mapping = ClassColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(Map.of(), Set.of()), ImportMode.UPSERT, false);

        assertThat(outcome.validRows()).hasSize(2);
        assertThat(outcome.validRows().get(0).code()).isEqualTo("K48_121");
        assertThat(outcome.validRows().get(0).id()).isEqualTo(DeterministicUuidV5.fromName("qnu:class:K48_121"));
        assertThat(outcome.validRows().get(1).code()).isEqualTo("K49_121_A");

        assertThat(outcome.warnings()).extracting(ImportRowWarning::rowNumber, ImportRowWarning::warningCode)
                .containsExactly(
                        tuple(2, ImportErrorCode.WARN_CLASS_NAME_SPELLING_DIFF),
                        tuple(3, ImportErrorCode.WARN_CLASS_NAME_SPELLING_DIFF)
                );

        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(tuple(4, ImportErrorCode.ROW_CLASS_CODE_TOO_LONG));
    }

    @Test
    @DisplayName("Blocks hierarchy change on in-use class when allowHierarchyChange=false and permits when true")
    void enforcesHierarchyLockWhenClassInUse() {
        UUID classId = UUID.fromString("915d2d89-8562-500a-a0ab-7a4d0bc27601");
        ClassRef existingClass = new ClassRef(
                classId, "K46_105_E", "Công nghệ thông tin 46E", "Khoa Công nghệ thông tin",
                (short) 2023, DEPT_105_ID, SPEC_105_ID
        );
        AcademicCatalogReferenceData refData = sampleRefData(Map.of(classId, existingClass), Set.of(classId));

        List<String> headers = List.of(
                "ClassCode", "ClassStudentName", "DepartmentCode", "SpecializationCode", "IntakeNo"
        );
        ParsedTable table = new ParsedTable("reparent.csv", headers, List.of(
                new ParsedRow(2, List.of("K46_105_E", "Công nghệ thông tin 46E", "201", "101", "46"))
        ));
        ClassColumnMapping mapping = ClassColumnMapping.resolve(headers);

        ValidationOutcome blocked = validator.validateAll(table, mapping, refData, ImportMode.UPSERT, false);
        assertThat(blocked.validRows()).isEmpty();
        assertThat(blocked.errors()).extracting(ImportRowError::errorCode)
                .containsExactly(ImportErrorCode.ROW_CLASS_HIERARCHY_LOCKED);

        ValidationOutcome allowed = validator.validateAll(table, mapping, refData, ImportMode.UPSERT, true);
        assertThat(allowed.errors()).isEmpty();
        assertThat(allowed.validRows()).hasSize(1);
        assertThat(allowed.validRows().getFirst()).satisfies(r -> {
            assertThat(r.action()).isEqualTo(RowAction.UPDATE);
            assertThat(r.hierarchyChanged()).isTrue();
            assertThat(r.previousDepartmentId()).isEqualTo(DEPT_105_ID);
            assertThat(r.previousSpecializationId()).isEqualTo(SPEC_105_ID);
            assertThat(r.departmentId()).isEqualTo(DEPT_201_ID);
            assertThat(r.specializationId()).isEqualTo(SPEC_101_ID);
        });
    }

    private static AcademicCatalogReferenceData sampleRefData(
            Map<UUID, ClassRef> existingClassesById,
            Set<UUID> classIdsInUse
    ) {
        List<DeptRef> depts = List.of(
                new DeptRef(DEPT_105_ID, "105", "Khoa Công nghệ thông tin", "[105] Khoa Công nghệ thông tin", null, true),
                new DeptRef(DEPT_114_ID, "114", "Khoa Kinh tế và Kế toán", "[114] Khoa Kinh tế và Kế toán", null, true),
                new DeptRef(DEPT_115_ID, "115", "Khoa Tài chính - Ngân hàng và Quản trị kinh doanh",
                        "[115] Khoa Tài chính - Ngân hàng và Quản trị kinh doanh", null, true),
                new DeptRef(DEPT_116_ID, "116", "Khoa Kỹ thuật và Công nghệ", "[116] Khoa Kỹ thuật và Công nghệ", null, true),
                new DeptRef(DEPT_201_ID, "201", "Khoa Sư phạm", "[201] Khoa Sư phạm", null, true)
        );
        Map<UUID, DeptRef> deptsById = new HashMap<>();
        Map<String, DeptRef> deptsByCode = new HashMap<>();
        Map<String, DeptRef> deptsByName = new HashMap<>();
        for (DeptRef d : depts) {
            deptsById.put(d.id(), d);
            deptsByCode.put(d.code(), d);
            deptsByName.put(CatalogImportSupport.normalizeLookupKey(d.name()), d);
        }

        List<SpecRef> specs = List.of(
                new SpecRef(SPEC_101_ID, "101", "Sư phạm Toán học", "SPT", null, DEPT_201_ID, null, null, true),
                new SpecRef(SPEC_105_ID, "105", "Công nghệ thông tin", "CNTT", null, DEPT_105_ID, null, null, true),
                new SpecRef(SPEC_119_ID, "119", "Kỹ thuật phần mềm", "KTPM", null, DEPT_105_ID, null, null, true),
                new SpecRef(SPEC_121_ID, "121", "Kỹ thuật cơ khí động lực", "CKDL", null, DEPT_116_ID, null, null, true),
                new SpecRef(SPEC_410_ID, "410", "Trí tuệ nhân tạo", "TTNT", null, DEPT_105_ID, null, null, true),
                new SpecRef(SPEC_412_ID, "412", "Kinh tế số", "KTS", null, DEPT_114_ID, null, null, true),
                new SpecRef(SPEC_502_ID, "502", "Kế toán (Định hướng ACCA)", "KTACCA", null, DEPT_114_ID, null, null, true),
                new SpecRef(SPEC_503_ID, "503", "Tài chính - Ngân hàng (Tiếng Anh)", "TCNHTA", null, DEPT_115_ID, null, null, true)
        );
        Map<UUID, SpecRef> specsById = new HashMap<>();
        Map<String, SpecRef> specsByCode = new HashMap<>();
        for (SpecRef s : specs) {
            specsById.put(s.id(), s);
            specsByCode.put(s.code(), s);
        }

        Map<String, ClassRef> classesByCode = new HashMap<>();
        Map<String, ClassRef> classesByName = new HashMap<>();
        for (ClassRef c : existingClassesById.values()) {
            classesByCode.put(CatalogImportSupport.normalizeLookupKey(c.code()), c);
            classesByName.put(CatalogImportSupport.normalizeLookupKey(c.name()), c);
        }

        return new AcademicCatalogReferenceData(
                deptsById, deptsByCode, deptsByName,
                specsById, specsByCode,
                Map.of(), Map.of(),
                existingClassesById, classesByCode, classesByName,
                Set.of(), classIdsInUse
        );
    }
}
