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
import java.util.Set;

/**
 * Generates standardized CSV (UTF-8 with BOM) and XLSX templates for student import.
 */
@Component
public class StudentTemplateGenerator {

    private static final List<String> TEMPLATE_HEADERS = List.of(
            "StudentID",
            "StudentName",
            "ClassId",
            "ClassStudentName",
            "DepartmentCode",
            "DepartmentName",
            "SpecializationCode",
            "IntakeNo",
            "Email",
            "BirthDay",
            "Genders",
            "StudyStatusID",
            "QnuEmail"
    );

    private static final List<String> EXAMPLE_ROW = List.of(
            "4651050001",
            "Võ Hoài An",
            "915d2d89-8562-500a-a0ab-7a4d0bc27601",
            "Công nghệ thông tin 46E",
            "105",
            "Khoa Công nghệ thông tin",
            "105",
            "46",
            "anhoaivo101@gmail.com",
            "01/03/2005",
            "Nữ",
            "1",
            "an4651050001@st.qnu.edu.vn"
    );

    private static final Set<Integer> TEXT_FORMAT_COLUMN_INDICES = Set.of(0, 2, 4, 6, 9);

    public byte[] generateCsvTemplate() {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
             CSVPrinter printer = new CSVPrinter(writer, CSVFormat.DEFAULT)) {
            writer.write('\uFEFF');
            printer.printRecord(TEMPLATE_HEADERS);
            printer.printRecord(EXAMPLE_ROW);
            printer.flush();
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to generate student CSV template", ex);
        }
    }

    public byte[] generateXlsxTemplate() {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Students");

            DataFormat dataFormat = workbook.createDataFormat();
            CellStyle textStyle = workbook.createCellStyle();
            textStyle.setDataFormat(dataFormat.getFormat("@"));

            for (int colIdx : TEXT_FORMAT_COLUMN_INDICES) {
                sheet.setDefaultColumnStyle(colIdx, textStyle);
            }

            Row headerRow = sheet.createRow(0);
            for (int col = 0; col < TEMPLATE_HEADERS.size(); col++) {
                Cell cell = headerRow.createCell(col);
                cell.setCellValue(TEMPLATE_HEADERS.get(col));
                if (TEXT_FORMAT_COLUMN_INDICES.contains(col)) {
                    cell.setCellStyle(textStyle);
                }
            }

            Row sampleRow = sheet.createRow(1);
            for (int col = 0; col < EXAMPLE_ROW.size(); col++) {
                Cell cell = sampleRow.createCell(col);
                cell.setCellValue(EXAMPLE_ROW.get(col));
                if (TEXT_FORMAT_COLUMN_INDICES.contains(col)) {
                    cell.setCellStyle(textStyle);
                }
            }

            for (int col = 0; col < TEMPLATE_HEADERS.size(); col++) {
                int widthChars = (col == 2 || col == 8 || col == 12) ? 38 : 22;
                sheet.setColumnWidth(col, widthChars * 256);
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to generate student XLSX template", ex);
        }
    }
}
