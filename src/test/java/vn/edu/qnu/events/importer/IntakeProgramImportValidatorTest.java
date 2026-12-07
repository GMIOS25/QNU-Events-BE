package vn.edu.qnu.events.importer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.DeptRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.IntakeProgramRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.SpecRef;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.IntakeProgramImportValidator.ValidationOutcome;
import vn.edu.qnu.events.importer.ValidatedIntakeProgramRow.RowAction;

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

class IntakeProgramImportValidatorTest {

    private static final UUID DEPT_101_ID = UUID.fromString("1e05a8fb-7c1c-4c29-9adc-39113d3f70c0");
    private static final UUID DEPT_105_ID = UUID.fromString("24d2865f-ad8b-4c86-8a70-745045a98fbc");
    private static final UUID DEPT_109_ID = UUID.fromString("9808f56b-ff6f-4d64-b55c-e0b9f8f0ed84");
    private static final UUID DEPT_115_ID = UUID.fromString("bccbbc59-d02a-4a3d-abbf-91529f97866a");
    private static final UUID DEPT_201_ID = UUID.fromString("d0f597d3-f893-4967-b2da-70be84945ea7");

    private static final UUID SPEC_101_ID = UUID.fromString("97668d0c-7ebb-4a79-885b-3c064831d570");
    private static final UUID SPEC_105_ID = UUID.fromString("0d03377f-f79f-4f20-840e-ef1390b4dd40");
    private static final UUID SPEC_119_ID = UUID.fromString("5a868897-78e5-41b4-b05b-8b5babe628bb");
    private static final UUID SPEC_409_ID = UUID.fromString("ae25e3dd-1331-4934-be41-5373308a878e");
    private static final UUID SPEC_410_ID = UUID.fromString("9b13720a-817c-40c8-98b2-6224c5e16620");
    private static final UUID SPEC_411_ID = UUID.fromString("ce55c627-2ff7-495d-896d-5fe8c4cb4e14");
    private static final UUID SPEC_752_ID = UUID.fromString("640019d5-9060-4cdd-8504-c0b56d33e96c");

    private final StudentFileParser fileParser = new StudentFileParser();
    private final IntakeProgramImportValidator validator = new IntakeProgramImportValidator();

    @Test
    @DisplayName("intake-program-valid-sample.csv yields 7+1 ROW_SPECIALIZATION_NOT_FOUND for 411, then 8/8 once 411 exists")
    void validatesIntakeProgramValidSampleWithAndWithoutSpec411() throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of("docs/import-contract/samples/intake-program-valid-sample.csv"));
        ParsedTable table = fileParser.parse(new MockMultipartFile(
                "file", "intake-program-valid-sample.csv", "text/csv", bytes));
        IntakeProgramColumnMapping mapping = IntakeProgramColumnMapping.resolve(table.headers());

        ValidationOutcome without411 = validator.validateAll(
                table, mapping, sampleRefData(false, Map.of()), ImportMode.UPSERT);
        assertThat(without411.validRows()).hasSize(7);
        assertThat(without411.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(tuple(9, ImportErrorCode.ROW_SPECIALIZATION_NOT_FOUND));

        ValidationOutcome with411 = validator.validateAll(
                table, mapping, sampleRefData(true, Map.of()), ImportMode.UPSERT);
        assertThat(with411.errors()).isEmpty();
        assertThat(with411.validRows()).hasSize(8);
        assertThat(with411.validRows().get(4).id())
                .isEqualTo(UUID.fromString("5a868897-78e5-41b4-b05b-8b5babe628bb"));
    }

    @Test
    @DisplayName("Validates intake-program-invalid-sample.csv: exact 1 valid row and 7 expected errors")
    void validatesIntakeProgramInvalidSample() throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of("docs/import-contract/samples/intake-program-invalid-sample.csv"));
        ParsedTable table = fileParser.parse(new MockMultipartFile(
                "file", "intake-program-invalid-sample.csv", "text/csv", bytes));
        IntakeProgramColumnMapping mapping = IntakeProgramColumnMapping.resolve(table.headers());

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(false, Map.of()), ImportMode.UPSERT);

        assertThat(outcome.validRows()).extracting(ValidatedIntakeProgramRow::rowNumber)
                .containsExactly(2);
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        tuple(3, ImportErrorCode.ROW_INVALID_PROGRAM_CODE_FORMAT),
                        tuple(4, ImportErrorCode.ROW_DUPLICATE_CODE_IN_FILE),
                        tuple(5, ImportErrorCode.ROW_PROGRAM_CODE_SPEC_MISMATCH),
                        tuple(6, ImportErrorCode.ROW_PROGRAM_CODE_INTAKE_MISMATCH),
                        tuple(7, ImportErrorCode.ROW_INVALID_START_YEAR),
                        tuple(8, ImportErrorCode.ROW_SPECIALIZATION_NOT_FOUND),
                        tuple(9, ImportErrorCode.ROW_DEPARTMENT_SPEC_MISMATCH)
                );
    }

    @Test
    @DisplayName("Derives StartYear = 1977 + IntakeNo and defaults DH/CQ, enforces IntakeNo 40..60 and ImportMode")
    void defaultsStartYearAndLevelModeAndValidatesModes() {
        List<String> headers = List.of(
                "IntakeProgramCode", "IntakeProgramName", "IntakeNo", "StartYear",
                "SpecializationCode", "DepartmentCode", "ProgramLevelCode", "TrainingModeCode"
        );
        List<ParsedRow> rows = List.of(
                new ParsedRow(2, List.of("105DHCQK49", "Công nghệ thông tin", "49", "", "105", "105", "", "")),
                new ParsedRow(3, List.of("105DHCQK39", "Ngoài phạm vi", "39", "", "105", "105", "DH", "CQ")),
                new ParsedRow(4, List.of("105DHCQK48", "Sai khoa", "48", "2025", "105", "999", "DH", "CQ"))
        );
        ParsedTable table = new ParsedTable("intake.csv", headers, rows);
        IntakeProgramColumnMapping mapping = IntakeProgramColumnMapping.resolve(headers);

        ValidationOutcome outcome = validator.validateAll(
                table, mapping, sampleRefData(false, Map.of()), ImportMode.UPSERT);

        assertThat(outcome.validRows()).hasSize(1);
        assertThat(outcome.validRows().getFirst()).satisfies(r -> {
            assertThat(r.id()).isEqualTo(DeterministicUuidV5.fromName("qnu:intake-program:105DHCQK49"));
            assertThat(r.startYear()).isEqualTo((short) 2026);
            assertThat(r.programLevelCode()).isEqualTo("DH");
            assertThat(r.trainingModeCode()).isEqualTo("CQ");
        });
        assertThat(outcome.errors()).extracting(ImportRowError::rowNumber, ImportRowError::errorCode)
                .containsExactly(
                        tuple(3, ImportErrorCode.ROW_INVALID_INTAKE_NO),
                        tuple(4, ImportErrorCode.ROW_DEPARTMENT_NOT_FOUND)
                );

        UUID existingId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");
        IntakeProgramRef existing = new IntakeProgramRef(
                existingId, "105DHCQK49", "Công nghệ thông tin", (short) 49, (short) 2026,
                "DH", "CQ", DEPT_105_ID, SPEC_105_ID
        );
        ParsedTable singleTable = new ParsedTable("single.csv", headers, List.of(rows.getFirst()));
        AcademicCatalogReferenceData withExisting = sampleRefData(false, Map.of("105DHCQK49", existing));

        assertThat(validator.validateAll(singleTable, mapping, withExisting, ImportMode.UPSERT)
                .validRows().getFirst().action()).isEqualTo(RowAction.UNCHANGED);
        assertThat(validator.validateAll(singleTable, mapping, withExisting, ImportMode.CREATE_ONLY)
                .errors()).extracting(ImportRowError::errorCode)
                .containsExactly(ImportErrorCode.ROW_ALREADY_EXISTS);
        assertThat(validator.validateAll(singleTable, mapping, withExisting, ImportMode.SKIP_EXISTING)
                .validRows().getFirst().action()).isEqualTo(RowAction.SKIP);
    }

    private static AcademicCatalogReferenceData sampleRefData(
            boolean includeSpec411,
            Map<String, IntakeProgramRef> existingProgramsByCode
    ) {
        List<DeptRef> depts = List.of(
                new DeptRef(DEPT_101_ID, "101", "Khoa Toán và Thống kê", "[101] Khoa Toán và Thống kê", null, true),
                new DeptRef(DEPT_105_ID, "105", "Khoa Công nghệ thông tin", "[105] Khoa Công nghệ thông tin", null, true),
                new DeptRef(DEPT_109_ID, "109", "Khoa Ngoại ngữ", "[109] Khoa Ngoại ngữ", null, true),
                new DeptRef(DEPT_115_ID, "115", "Khoa Tài chính - Ngân hàng và Quản trị kinh doanh",
                        "[115] Khoa Tài chính - Ngân hàng và Quản trị kinh doanh", null, true),
                new DeptRef(DEPT_201_ID, "201", "Khoa Sư phạm", "[201] Khoa Sư phạm", null, true)
        );
        Map<UUID, DeptRef> deptsById = new HashMap<>();
        Map<String, DeptRef> deptsByCode = new HashMap<>();
        for (DeptRef d : depts) {
            deptsById.put(d.id(), d);
            deptsByCode.put(d.code(), d);
        }

        List<SpecRef> specs = new java.util.ArrayList<>(List.of(
                new SpecRef(SPEC_101_ID, "101", "Sư phạm Toán học", "SPT", null, DEPT_201_ID, null, null, true),
                new SpecRef(SPEC_105_ID, "105", "Công nghệ thông tin", "CNTT", null, DEPT_105_ID, null, null, true),
                new SpecRef(SPEC_119_ID, "119", "Kỹ thuật phần mềm", "KTPM", null, DEPT_105_ID, null, null, true),
                new SpecRef(SPEC_409_ID, "409", "Logistics và quản lý chuỗi cung ứng", "LOG", null, DEPT_115_ID, null, null, true),
                new SpecRef(SPEC_410_ID, "410", "Trí tuệ nhân tạo", "TTNT", null, DEPT_105_ID, null, null, true),
                new SpecRef(SPEC_752_ID, "752", "Ngôn ngữ Trung Quốc", "NNTQ", null, DEPT_109_ID, null, null, true)
        ));
        if (includeSpec411) {
            specs.add(new SpecRef(SPEC_411_ID, "411", "Khoa học dữ liệu", "KHDL", null, DEPT_101_ID, null, null, true));
        }

        Map<UUID, SpecRef> specsById = new HashMap<>();
        Map<String, SpecRef> specsByCode = new HashMap<>();
        for (SpecRef s : specs) {
            specsById.put(s.id(), s);
            specsByCode.put(s.code(), s);
        }

        Map<UUID, IntakeProgramRef> programsById = new HashMap<>();
        for (IntakeProgramRef p : existingProgramsByCode.values()) {
            programsById.put(p.id(), p);
        }

        return new AcademicCatalogReferenceData(
                deptsById, deptsByCode, Map.of(),
                specsById, specsByCode,
                programsById, existingProgramsByCode,
                Map.of(), Map.of(), Map.of(),
                Set.of(), Set.of()
        );
    }
}
