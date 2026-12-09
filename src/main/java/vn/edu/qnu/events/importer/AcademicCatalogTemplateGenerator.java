package vn.edu.qnu.events.importer;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Generates standardized CSV (UTF-8 BOM) and XLSX (Text {@code @} formatted code/UUID columns)
 * templates for all 4 academic catalogs ({@code DEPARTMENT}, {@code SPECIALIZATION}, {@code INTAKE_PROGRAM}, {@code CLASS}).
 */
@Component
public class AcademicCatalogTemplateGenerator {

    private record TemplateSpec(
            String sheetName,
            List<String> headers,
            List<String> exampleRow,
            Set<Integer> textColumnIndices
    ) {
    }

    private static final Map<CatalogEntityType, TemplateSpec> SPECS = Map.of(
            CatalogEntityType.DEPARTMENT, new TemplateSpec(
                    "Departments",
                    List.of("DepartmentCode", "DepartmentId", "DepartmentName", "Parent", "ParentID", "IsAcademicFaculty"),
                    List.of("105", "24d2865f-ad8b-4c86-8a70-745045a98fbc", "[105] Khoa Công nghệ thông tin", "", "", "true"),
                    Set.of(0, 1, 3, 4)
            ),
            CatalogEntityType.SPECIALIZATION, new TemplateSpec(
                    "Specializations",
                    List.of(
                            "SpecializationCode", "SpecializationName", "DepartmentCode", "DepartmentId",
                            "SpecializationId", "ParentSpecializationId", "Abbreviation", "EnglishName", "IsActive"
                    ),
                    List.of(
                            "105", "Công nghệ thông tin", "105", "24d2865f-ad8b-4c86-8a70-745045a98fbc",
                            "0d03377f-f79f-4f20-840e-ef1390b4dd40", "", "CNTT", "Information Technology", "true"
                    ),
                    Set.of(0, 2, 3, 4, 5)
            ),
            CatalogEntityType.INTAKE_PROGRAM, new TemplateSpec(
                    "IntakePrograms",
                    List.of(
                            "IntakeProgramCode", "IntakeProgramName", "IntakeNo", "StartYear",
                            "SpecializationCode", "DepartmentCode", "ProgramLevelCode", "TrainingModeCode",
                            "IntakeProgramId", "DepartmentName"
                    ),
                    List.of(
                            "105DHCQK48", "Công nghệ thông tin", "48", "2025",
                            "105", "105", "DH", "CQ",
                            "ec806e76-83f0-44d6-b97e-4460e746dd76", "Khoa Công nghệ thông tin"
                    ),
                    Set.of(0, 4, 5, 8)
            ),
            CatalogEntityType.CLASS, new TemplateSpec(
                    "Classes",
                    List.of(
                            "ClassStudentName", "ClassCode", "ClassId", "DepartmentCode",
                            "FacultyName", "SpecializationCode", "IntakeNo", "ClassSection"
                    ),
                    List.of(
                            "Công nghệ thông tin 46E", "K46_105_E", "915d2d89-8562-500a-a0ab-7a4d0bc27601", "105",
                            "Khoa Công nghệ thông tin", "105", "46", "E"
                    ),
                    Set.of(1, 2, 3, 5)
            )
    );

    public byte[] generateCsvTemplate(CatalogEntityType entityType) {
        TemplateSpec spec = specFor(entityType);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
             CSVPrinter printer = new CSVPrinter(writer, CSVFormat.DEFAULT)) {
            writer.write('\uFEFF');
            printer.printRecord(spec.headers());
            printer.printRecord(spec.exampleRow());
            printer.flush();
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to generate CSV template for " + entityType, ex);
        }
    }

    public byte[] generateXlsxTemplate(CatalogEntityType entityType) {
        TemplateSpec spec = specFor(entityType);
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet(spec.sheetName());

            DataFormat dataFormat = workbook.createDataFormat();
            CellStyle textStyle = workbook.createCellStyle();
            textStyle.setDataFormat(dataFormat.getFormat("@"));

            for (int colIdx : spec.textColumnIndices()) {
                sheet.setDefaultColumnStyle(colIdx, textStyle);
            }

            Row headerRow = sheet.createRow(0);
            for (int col = 0; col < spec.headers().size(); col++) {
                Cell cell = headerRow.createCell(col);
                cell.setCellValue(spec.headers().get(col));
                if (spec.textColumnIndices().contains(col)) {
                    cell.setCellStyle(textStyle);
                }
            }

            Row sampleRow = sheet.createRow(1);
            for (int col = 0; col < spec.exampleRow().size(); col++) {
                Cell cell = sampleRow.createCell(col);
                cell.setCellValue(spec.exampleRow().get(col));
                if (spec.textColumnIndices().contains(col)) {
                    cell.setCellStyle(textStyle);
                }
            }

            for (int col = 0; col < spec.headers().size(); col++) {
                int widthChars = spec.textColumnIndices().contains(col) ? 32 : 24;
                sheet.setColumnWidth(col, widthChars * 256);
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to generate XLSX template for " + entityType, ex);
        }
    }

    private static TemplateSpec specFor(CatalogEntityType entityType) {
        if (entityType == null || !SPECS.containsKey(entityType)) {
            throw new IllegalArgumentException("Unsupported catalog entityType: " + entityType);
        }
        return SPECS.get(entityType);
    }
}
