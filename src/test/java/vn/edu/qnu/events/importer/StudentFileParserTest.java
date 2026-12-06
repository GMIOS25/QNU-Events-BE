package vn.edu.qnu.events.importer;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StudentFileParserTest {

    private final StudentFileParser parser = new StudentFileParser();
    private final StudentTemplateGenerator templateGenerator = new StudentTemplateGenerator();

    @Test
    @DisplayName("CSV: Đọc tệp UTF-8 có BOM, giữ nguyên tiếng Việt NFC, số 0 đầu và giá trị thô chưa trim")
    void parseCsvWithBomPreservesVietnameseLeadingZerosAndRawValues() {
        String csv = "\uFEFFStudentID,StudentName,ClassStudentName,IDCard,Email,Note\r\n"
                + "0151050001,\"  Võ Hoài An  \",Công nghệ thông tin 46E,052305001122,\"Số 08, Huỳnh Thúc Kháng\",\t=1+1\r\n";
        MockMultipartFile file = csvFile("students.csv", csv.getBytes(StandardCharsets.UTF_8));

        ParsedTable table = parser.parse(file);
        StudentColumnMapping mapping = StudentColumnMapping.resolve(table.headers());

        assertThat(table.fileName()).isEqualTo("students.csv");
        assertThat(table.headers()).containsExactly("StudentID", "StudentName", "ClassStudentName", "IDCard", "Email", "Note");
        assertThat(table.rows()).hasSize(1);

        ParsedRow row = table.rows().get(0);
        assertThat(row.rowNumber()).isEqualTo(2);
        assertThat(mapping.rawValue(row, StudentColumnMapping.Field.STUDENT_ID)).isEqualTo("0151050001");
        assertThat(mapping.rawValue(row, StudentColumnMapping.Field.STUDENT_NAME)).isEqualTo("  Võ Hoài An  ");
        assertThat(mapping.rawValue(row, StudentColumnMapping.Field.ID_CARD)).isEqualTo("052305001122");
        assertThat(mapping.rawValue(row, StudentColumnMapping.Field.PERSONAL_EMAIL)).isEqualTo("Số 08, Huỳnh Thúc Kháng");
        assertThat(row.rawValues().get(5)).isEqualTo("\t=1+1");
    }

    @Test
    @DisplayName("CSV: Hỗ trợ Profile A (45 cột QNU export) và Profile B (12 cột chuẩn) cùng tệp mẫu hợp lệ")
    void parseCsvSupportsProfileA45ColsAndProfileB12ColsAndSampleFixture() throws IOException {
        List<String> profileAHeaders = List.of(
                "StudentID", "StudentName", "LastName", "FirstName", "BirthDay", "BirthPlace",
                "Genders", "Gender", "EthnicName", "ReligionName", "PermanentResidence",
                "StudentNameWithID", "IDCard", "Email", "GraduateLevelName", "GraduateLevelID",
                "StudyTypeID", "StudentTypeName", "StudyStatusID", "StudyStatusName",
                "CourseID", "CourseName", "CourseTime", "DepartmentId", "DepartmentCode",
                "DepartmentName", "SpecializationId", "SpecializationCode", "SpecializationName",
                "IntakeId", "IntakeNo", "IntakeProgramId", "IntakeProgramCode", "ProgramId",
                "ProgramLevelCode", "TrainingModeCode", "ClassId", "ClassStudentName",
                "InferredSpecializationCode", "IntakeMatchMethod", "SpecializationMatchMethod",
                "NeedsReview", "DataIssues", "SourceFile", "SourceFiles"
        );
        assertThat(profileAHeaders).hasSize(45);

        String[] row45 = new String[45];
        Arrays.fill(row45, "");
        row45[0] = "4651050001";
        row45[1] = "Võ Hoài An";
        row45[2] = "Võ Hoài";
        row45[3] = "An";
        row45[4] = "01/03/2005";
        row45[6] = "Nữ";
        row45[7] = "false";
        row45[12] = "052305001122";
        row45[13] = "anhoaivo101@gmail.com";
        row45[18] = "1";
        row45[24] = "105";
        row45[25] = "Khoa Công nghệ thông tin";
        row45[27] = "105";
        row45[30] = "46";
        row45[36] = "915d2d89-8562-500a-a0ab-7a4d0bc27601";
        row45[37] = "Công nghệ thông tin 46E";
        row45[42] = "";

        String csv45 = String.join(",", profileAHeaders) + "\n" + String.join(",", row45) + "\n";
        ParsedTable table45 = parser.parse(csvFile("sv_k46.csv", csv45.getBytes(StandardCharsets.UTF_8)));
        StudentColumnMapping mapping45 = StudentColumnMapping.resolve(table45.headers());
        assertThat(table45.headers()).hasSize(45);
        assertThat(mapping45.rawValue(table45.rows().get(0), StudentColumnMapping.Field.STUDENT_ID)).isEqualTo("4651050001");
        assertThat(mapping45.rawValue(table45.rows().get(0), StudentColumnMapping.Field.GENDER_BOOL)).isEqualTo("false");
        assertThat(mapping45.hasColumn(StudentColumnMapping.Field.INTAKE_PROGRAM_ID)).isTrue();
        assertThat(mapping45.hasColumn(StudentColumnMapping.Field.DATA_ISSUES)).isTrue();

        String csv12 = "StudentID,StudentName,ClassId,ClassStudentName,DepartmentCode,DepartmentName,"
                + "SpecializationCode,IntakeNo,Email,BirthDay,Genders,StudyStatusID\n"
                + "4651050001,Võ Hoài An,915d2d89-8562-500a-a0ab-7a4d0bc27601,Công nghệ thông tin 46E,"
                + "105,Khoa Công nghệ thông tin,105,46,an@gmail.com,01/03/2005,Nữ,1\n";
        ParsedTable table12 = parser.parse(csvFile("template12.csv", csv12.getBytes(StandardCharsets.UTF_8)));
        StudentColumnMapping mapping12 = StudentColumnMapping.resolve(table12.headers());
        assertThat(table12.headers()).hasSize(12);
        assertThat(mapping12.rawValue(table12.rows().get(0), StudentColumnMapping.Field.CLASS_NAME))
                .isEqualTo("Công nghệ thông tin 46E");

        Path validSamplePath = Path.of("docs/import-contract/samples/student-valid-sample.csv");
        if (Files.exists(validSamplePath)) {
            ParsedTable sampleTable = parser.parse(csvFile("student-valid-sample.csv", Files.readAllBytes(validSamplePath)));
            assertThat(sampleTable.rows()).hasSize(10);
            assertThat(sampleTable.rows().get(0).rowNumber()).isEqualTo(2);
            assertThat(sampleTable.rows().get(9).rowNumber()).isEqualTo(11);
        }
    }

    @Test
    @DisplayName("CSV: Bỏ qua dòng trống hoàn toàn nhưng giữ nguyên số thứ tự dòng vật lý")
    void parseCsvSkipsBlankRowsWhilePreservingPhysicalRowNumbers() {
        String csv = "StudentID,StudentName,ClassStudentName\r\n"
                + "4651050001,Võ Hoài An,CNTT 46E\r\n"
                + "\r\n"
                + " , , \r\n"
                + "4651050002,Nguyễn Ngọc Anh,CNTT 46E\r\n"
                + "\r\n";

        ParsedTable table = parser.parse(csvFile("blank-lines.csv", csv.getBytes(StandardCharsets.UTF_8)));

        assertThat(table.rows()).hasSize(2);
        assertThat(table.rows().get(0).rowNumber()).isEqualTo(2);
        assertThat(table.rows().get(1).rowNumber()).isEqualTo(5);
    }

    @Test
    @DisplayName("CSV: Từ chối cấu trúc CSV lỗi (nháy kép không đóng hoặc ký tự sau nháy đóng sai RFC 4180)")
    void parseCsvRejectsMalformedQuotes() {
        String unclosedQuote = "StudentID,StudentName,ClassStudentName\n4651050001,\"Võ Hoài An,CNTT 46E\n";
        String trailingAfterQuote = "StudentID,StudentName,ClassStudentName\n4651050001,\"Vo\" An,CNTT 46E\n";

        assertThatThrownBy(() -> parser.parse(csvFile("unclosed.csv", unclosedQuote.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_MALFORMED_CSV);

        assertThatThrownBy(() -> parser.parse(csvFile("trailing-quote.csv", trailingAfterQuote.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_MALFORMED_CSV);
    }

    @Test
    @DisplayName("CSV: Từ chối dòng lệch số cột so với header theo chuẩn RFC 4180 với FILE_MALFORMED_CSV")
    void parseCsvRejectsRaggedColumnCounts() {
        String fewerColumns = "StudentID,StudentName,ClassStudentName\n"
                + "4651050001,Võ Hoài An,CNTT 46E\n"
                + "4651050002,Nguyễn Văn Bình\n";
        String extraColumns = "StudentID,StudentName,ClassStudentName\n"
                + "4651050001,Võ Hoài An,CNTT 46E,ExtraCol\n";

        assertThatThrownBy(() -> parser.parse(csvFile("fewer-cols.csv", fewerColumns.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_MALFORMED_CSV);

        assertThatThrownBy(() -> parser.parse(csvFile("extra-cols.csv", extraColumns.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_MALFORMED_CSV);
    }

    @Test
    @DisplayName("CSV: Từ chối byte không hợp lệ UTF-8, NUL bytes và ký tự lỗi \\uFFFD")
    void parseCsvRejectsInvalidEncodingAndNulBytes() {
        byte[] invalidUtf8 = new byte[]{'S', 't', 'u', 'd', 'e', 'n', 't', (byte) 0xFF, (byte) 0xFE, '\n'};
        byte[] withNul = "StudentID,StudentName,ClassStudentName\n4651050001,An\0,CNTT\n".getBytes(StandardCharsets.UTF_8);
        byte[] withReplacement = "StudentID,StudentName,ClassStudentName\n4651050001,An\uFFFD,CNTT\n".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> parser.parse(csvFile("win1258.csv", invalidUtf8)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_INVALID_ENCODING);

        assertThatThrownBy(() -> parser.parse(csvFile("nul.csv", withNul)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_INVALID_ENCODING);

        assertThatThrownBy(() -> parser.parse(csvFile("fffd.csv", withReplacement)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_INVALID_ENCODING);
    }

    @Test
    @DisplayName("Tệp rỗng, chỉ có header, giả mạo định dạng hoặc đuôi tệp không hỗ trợ bị từ chối đúng mã lỗi")
    void parseRejectsEmptyHeaderOnlyAndUnsupportedMediaTypes() {
        assertThatThrownBy(() -> parser.parse(null))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_EMPTY);

        assertThatThrownBy(() -> parser.parse(csvFile("empty.csv", new byte[0])))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_EMPTY);

        String headerOnly = "\uFEFFStudentID,StudentName,ClassStudentName\n\n";
        assertThatThrownBy(() -> parser.parse(csvFile("header-only.csv", headerOnly.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_EMPTY);

        byte[] ole2Magic = new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
        byte[] zipMagic = new byte[]{0x50, 0x4B, 0x03, 0x04, 0x14, 0x00};
        byte[] pdfMagic = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);

        assertThatThrownBy(() -> parser.parse(new MockMultipartFile("file", "legacy.xls", "application/vnd.ms-excel", ole2Magic)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE);

        assertThatThrownBy(() -> parser.parse(new MockMultipartFile("file", "doc.pdf", "application/pdf", pdfMagic)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE);

        assertThatThrownBy(() -> parser.parse(csvFile("zip-disguised.csv", zipMagic)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE);

        assertThatThrownBy(() -> parser.parse(csvFile("xls-disguised.csv", ole2Magic)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE);

        assertThatThrownBy(() -> parser.parse(csvFile("pdf-disguised.csv", pdfMagic)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    @DisplayName("CSV: Cho phép đúng 10.000 dòng (kèm dòng trống cuối tệp) và từ chối 10.001 dòng với HTTP 422")
    void parseCsvEnforcesTenThousandRowLimit() {
        StringBuilder valid10k = new StringBuilder("StudentID,StudentName,ClassStudentName\n");
        for (int i = 0; i < StudentFileParser.MAX_DATA_ROWS; i++) {
            valid10k.append(String.format("465105%04d,Sinh Vien %d,CNTT 46E\n", i, i));
        }
        valid10k.append("\n\n");

        ParsedTable parsed10k = parser.parse(csvFile("10000.csv", valid10k.toString().getBytes(StandardCharsets.UTF_8)));
        assertThat(parsed10k.rows()).hasSize(StudentFileParser.MAX_DATA_ROWS);

        String overLimit = valid10k + "4651099999,Sinh Vien Vuot,CNTT 46E\n";
        assertThatThrownBy(() -> parser.parse(csvFile("10001.csv", overLimit.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(ImportFileException.class)
                .satisfies(ex -> {
                    ImportFileException ife = (ImportFileException) ex;
                    assertThat(ife.getErrorCode()).isEqualTo(ImportErrorCode.FILE_ROW_LIMIT_EXCEEDED);
                    assertThat(ife.getErrorCode().getHttpStatus().value()).isEqualTo(422);
                });
    }

    @Test
    @DisplayName("Từ chối tệp vượt quá giới hạn 10MB với FILE_TOO_LARGE (HTTP 413)")
    void parseRejectsFilesOverTenMegabytes() {
        byte[] oversized = new byte[(int) StudentFileParser.MAX_FILE_SIZE_BYTES + 1];
        Arrays.fill(oversized, (byte) 'a');
        MockMultipartFile file = csvFile("oversized.csv", oversized);

        assertThatThrownBy(() -> parser.parse(file))
                .isInstanceOf(ImportFileException.class)
                .satisfies(ex -> {
                    ImportFileException ife = (ImportFileException) ex;
                    assertThat(ife.getErrorCode()).isEqualTo(ImportErrorCode.FILE_TOO_LARGE);
                    assertThat(ife.getErrorCode().getHttpStatus().value()).isEqualTo(413);
                });
    }

    @Test
    @DisplayName("XLSX: Ưu tiên chọn sheet Students -> SinhVien -> index 0 (không phân biệt hoa thường)")
    void parseXlsxSelectsExpectedSheet() throws IOException {
        byte[] withStudents = buildWorkbookBytes(wb -> {
            Sheet summary = wb.createSheet("Summary");
            createRow(summary, 0, "ColA", "ColB");
            createRow(summary, 1, "x", "y");

            Sheet sinhVien = wb.createSheet("SinhVien");
            createRow(sinhVien, 0, "StudentID", "StudentName", "ClassStudentName");
            createRow(sinhVien, 1, "4651050099", "Tu SinhVien", "CNTT 46E");

            Sheet students = wb.createSheet("students");
            createRow(students, 0, "StudentID", "StudentName", "ClassStudentName");
            createRow(students, 1, "4651050001", "Tu Students", "CNTT 46E");
        });
        ParsedTable pickedStudents = parser.parse(xlsxFile("students.xlsx", withStudents));
        assertThat(pickedStudents.rows().get(0).rawValues().get(1)).isEqualTo("Tu Students");

        byte[] withSinhVien = buildWorkbookBytes(wb -> {
            Sheet first = wb.createSheet("Other");
            createRow(first, 0, "WrongHeader");
            createRow(first, 1, "WrongValue");

            Sheet sinhVien = wb.createSheet("sinhVien");
            createRow(sinhVien, 0, "StudentID", "StudentName", "ClassStudentName");
            createRow(sinhVien, 1, "4651050002", "Tu SinhVien", "CNTT 46E");
        });
        ParsedTable pickedSinhVien = parser.parse(xlsxFile("sinhvien.xlsx", withSinhVien));
        assertThat(pickedSinhVien.rows().get(0).rawValues().get(1)).isEqualTo("Tu SinhVien");

        byte[] fallbackIndexZero = buildWorkbookBytes(wb -> {
            Sheet sheet0 = wb.createSheet("SheetDauTien");
            createRow(sheet0, 0, "StudentID", "StudentName", "ClassStudentName");
            createRow(sheet0, 1, "4651050003", "Tu Index 0", "CNTT 46E");

            Sheet sheet1 = wb.createSheet("Second");
            createRow(sheet1, 0, "StudentID", "StudentName", "ClassStudentName");
            createRow(sheet1, 1, "4651050004", "Tu Index 1", "CNTT 46E");
        });
        ParsedTable pickedZero = parser.parse(xlsxFile("fallback.xlsx", fallbackIndexZero));
        assertThat(pickedZero.rows().get(0).rawValues().get(1)).isEqualTo("Tu Index 0");
    }

    @Test
    @DisplayName("XLSX: Bảo toàn số 0 đầu (ô Text và định dạng số 0000000000), số nguyên General và ngày dd/MM/yyyy")
    void parseXlsxPreservesLeadingZerosNumericIntegersAndDates() throws IOException {
        byte[] xlsxBytes = buildWorkbookBytes(wb -> {
            Sheet sheet = wb.createSheet("Students");
            createRow(sheet, 0, "StudentID", "StudentName", "ClassStudentName", "IDCard", "BirthDay");

            DataFormat fmt = wb.createDataFormat();
            CellStyle tenDigitStyle = wb.createCellStyle();
            tenDigitStyle.setDataFormat(fmt.getFormat("0000000000"));
            CellStyle dateStyle = wb.createCellStyle();
            dateStyle.setDataFormat(fmt.getFormat("dd/MM/yyyy"));

            Row row1 = sheet.createRow(1);
            row1.createCell(0).setCellValue("0151050001"); // Text cell leading zero
            row1.createCell(1).setCellValue("Nguyễn Văn A");
            row1.createCell(2).setCellValue("CNTT 46E");
            Cell numeric12General = row1.createCell(3);
            numeric12General.setCellValue(123456789012.0); // 12-digit General integer
            Cell dateCell = row1.createCell(4);
            dateCell.setCellValue(LocalDate.of(2005, 3, 1));
            dateCell.setCellStyle(dateStyle);

            Row row2 = sheet.createRow(2);
            Cell paddedNumeric = row2.createCell(0);
            paddedNumeric.setCellValue(151050002.0); // Custom 0000000000 format
            paddedNumeric.setCellStyle(tenDigitStyle);
            row2.createCell(1).setCellValue("Trần Thị B");
            row2.createCell(2).setCellValue("CNTT 46E");
            row2.createCell(3).setCellValue("052305001122");
            row2.createCell(4).setCellValue("15/06/2006");

            // Row 3 completely blank
            sheet.createRow(3);

            Row row4 = sheet.createRow(4);
            row4.createCell(0).setCellValue(4651050001.0); // 10-digit General numeric
            row4.createCell(1).setCellValue("Lê Văn C");
            row4.createCell(2).setCellValue("CNTT 46E");
        });

        ParsedTable table = parser.parse(xlsxFile("formats.xlsx", xlsxBytes));

        assertThat(table.rows()).hasSize(3);
        assertThat(table.rows().get(0).rowNumber()).isEqualTo(2);
        assertThat(table.rows().get(0).rawValues()).containsExactly(
                "0151050001", "Nguyễn Văn A", "CNTT 46E", "123456789012", "01/03/2005"
        );

        assertThat(table.rows().get(1).rowNumber()).isEqualTo(3);
        assertThat(table.rows().get(1).rawValues()).containsExactly(
                "0151050002", "Trần Thị B", "CNTT 46E", "052305001122", "15/06/2006"
        );

        assertThat(table.rows().get(2).rowNumber()).isEqualTo(5);
        assertThat(table.rows().get(2).rawValues()).containsExactly(
                "4651050001", "Lê Văn C", "CNTT 46E", "", ""
        );
    }

    @Test
    @DisplayName("XLSX: Giữ nguyên công thức dưới dạng '=...' mà không chạy FormulaEvaluator")
    void parseXlsxPreservesFormulaWithoutEvaluation() throws IOException {
        byte[] xlsxBytes = buildWorkbookBytes(wb -> {
            Sheet sheet = wb.createSheet("Students");
            createRow(sheet, 0, "StudentID", "StudentName", "ClassStudentName");

            Row formulaRow = sheet.createRow(1);
            formulaRow.createCell(0).setCellValue("4651050001");
            Cell sumFormula = formulaRow.createCell(1, CellType.FORMULA);
            sumFormula.setCellFormula("SUM(1,2)");
            Cell divZeroFormula = formulaRow.createCell(2, CellType.FORMULA);
            divZeroFormula.setCellFormula("1/0");

            Row stringPayloadRow = sheet.createRow(2);
            stringPayloadRow.createCell(0).setCellValue("4651050002");
            stringPayloadRow.createCell(1).setCellValue("=CMD|' /C calc'!A0");
            stringPayloadRow.createCell(2).setCellValue("CNTT 46E");
        });

        ParsedTable table = parser.parse(xlsxFile("formula.xlsx", xlsxBytes));

        assertThat(table.rows()).hasSize(2);
        assertThat(table.rows().get(0).rawValues().get(1)).isEqualTo("=SUM(1,2)");
        assertThat(table.rows().get(0).rawValues().get(2)).isEqualTo("=1/0");
        assertThat(table.rows().get(1).rawValues().get(1)).isEqualTo("=CMD|' /C calc'!A0");
    }

    @Test
    @DisplayName("XLSX: Từ chối tệp hỏng, ZIP giả mạo .xlsx, và .xls OLE2 đổi đuôi thành .xlsx")
    void parseXlsxRejectsCorruptZipAndOle2Files() throws IOException {
        byte[] corruptBytes = "not a zip archive".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> parser.parse(xlsxFile("corrupt.xlsx", corruptBytes)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_CORRUPTED);

        ByteArrayOutputStream zipOut = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(zipOut)) {
            zos.putNextEntry(new ZipEntry("hello.txt"));
            zos.write("not an xlsx".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        assertThatThrownBy(() -> parser.parse(xlsxFile("fake-zip.xlsx", zipOut.toByteArray())))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_CORRUPTED);

        byte[] ole2Magic = new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
        assertThatThrownBy(() -> parser.parse(xlsxFile("legacy-renamed.xlsx", ole2Magic)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE);

        byte[] headerOnlyXlsx = buildWorkbookBytes(wb -> {
            Sheet sheet = wb.createSheet("Students");
            createRow(sheet, 0, "StudentID", "StudentName", "ClassStudentName");
        });
        assertThatThrownBy(() -> parser.parse(xlsxFile("empty-rows.xlsx", headerOnlyXlsx)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_EMPTY);
    }

    @Test
    @DisplayName("XLSX: Cấu hình ZipSecureFile.setMaxEntrySize(64MB) và từ chối entry giải nén vượt ngưỡng (Zip Bomb)")
    void parseXlsxEnforcesZipBombMaxEntrySize() throws IOException {
        assertThat(ZipSecureFile.getMaxEntrySize())
                .isEqualTo(StudentFileParser.MAX_XLSX_UNCOMPRESSED_ENTRY_SIZE_BYTES);

        ByteArrayOutputStream zipBombOut = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(zipBombOut)) {
            zos.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] block = new byte[64 * 1024];
            Arrays.fill(block, (byte) ' ');
            long totalToWrite = StudentFileParser.MAX_XLSX_UNCOMPRESSED_ENTRY_SIZE_BYTES + 65_536L;
            long written = 0;
            while (written < totalToWrite) {
                int len = (int) Math.min(block.length, totalToWrite - written);
                zos.write(block, 0, len);
                written += len;
            }
            zos.closeEntry();
        }
        byte[] bombBytes = zipBombOut.toByteArray();
        assertThat(bombBytes.length).isLessThan((int) StudentFileParser.MAX_FILE_SIZE_BYTES);

        assertThatThrownBy(() -> parser.parse(xlsxFile("zip-bomb.xlsx", bombBytes)))
                .isInstanceOf(ImportFileException.class)
                .extracting(ex -> ((ImportFileException) ex).getErrorCode())
                .isEqualTo(ImportErrorCode.FILE_CORRUPTED);
    }

    @Test
    @DisplayName("StudentColumnMapping: Ánh xạ đầy đủ alias không phân biệt hoa thường và báo thiếu cột bắt buộc")
    void columnMappingResolvesAliasesAndReportsMissingRequiredColumns() {
        List<String> aliasedHeaders = List.of(
                "\uFEFF mssv ", "HO_DEM", "ten", "class_id", "ten_lop", "ma_khoa", "ten_khoa",
                "ma_nganh", "khoa_hoc", "personal_email", "ngay_sinh", "gioi_tinh", "gender",
                "cccd", "status", "school_email", "intake_program_id", "data_issues"
        );
        StudentColumnMapping mapping = StudentColumnMapping.resolve(aliasedHeaders);

        assertThat(mapping.hasColumn(StudentColumnMapping.Field.STUDENT_ID)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.LAST_NAME)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.FIRST_NAME)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.CLASS_ID)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.CLASS_NAME)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.DEPARTMENT_CODE)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.DEPARTMENT_NAME)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.SPECIALIZATION_CODE)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.INTAKE_NO)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.PERSONAL_EMAIL)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.BIRTH_DAY)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.GENDERS)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.GENDER_BOOL)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.ID_CARD)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.STUDY_STATUS_ID)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.QNU_EMAIL)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.INTAKE_PROGRAM_ID)).isTrue();
        assertThat(mapping.hasColumn(StudentColumnMapping.Field.DATA_ISSUES)).isTrue();

        ParsedRow shortRow = new ParsedRow(2, List.of(" 4651050001 ", "Võ Hoài"));
        assertThat(mapping.rawValue(shortRow, StudentColumnMapping.Field.STUDENT_ID)).isEqualTo(" 4651050001 ");
        assertThat(mapping.rawValue(shortRow, StudentColumnMapping.Field.CLASS_ID)).isEmpty();
        assertThat(mapping.rawValue(shortRow, StudentColumnMapping.Field.STUDENT_NAME)).isEmpty();

        assertThatThrownBy(() -> StudentColumnMapping.resolve(List.of("LastName", "Email")))
                .isInstanceOf(ImportFileException.class)
                .satisfies(ex -> {
                    ImportFileException ife = (ImportFileException) ex;
                    assertThat(ife.getErrorCode()).isEqualTo(ImportErrorCode.FILE_MISSING_REQUIRED_COLUMNS);
                    assertThat(ife.getDetails().get("missingColumns"))
                            .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                            .containsExactly("StudentID", "StudentName", "ClassId/ClassStudentName");
                });
    }

    @Test
    @DisplayName("StudentTemplateGenerator: Tạo CSV (có BOM) và XLSX (sheet Students, format @) hợp lệ khi parse lại")
    void templateGeneratorProducesValidCsvAndXlsxTemplates() throws IOException {
        byte[] csvBytes = templateGenerator.generateCsvTemplate();
        assertThat(csvBytes.length).isGreaterThan(3);
        assertThat(csvBytes[0]).isEqualTo((byte) 0xEF);
        assertThat(csvBytes[1]).isEqualTo((byte) 0xBB);
        assertThat(csvBytes[2]).isEqualTo((byte) 0xBF);

        ParsedTable csvTable = parser.parse(csvFile("qnu-students-template.csv", csvBytes));
        assertThat(csvTable.headers()).hasSize(13);
        assertThat(csvTable.rows()).hasSize(1);
        StudentColumnMapping csvMapping = StudentColumnMapping.resolve(csvTable.headers());
        assertThat(csvMapping.hasColumn(StudentColumnMapping.Field.QNU_EMAIL)).isTrue();
        assertThat(csvMapping.rawValue(csvTable.rows().get(0), StudentColumnMapping.Field.STUDENT_ID))
                .isEqualTo("4651050001");

        byte[] xlsxBytes = templateGenerator.generateXlsxTemplate();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            Sheet sheet = wb.getSheet("Students");
            assertThat(sheet).isNotNull();
            assertThat(sheet.getRow(1).getCell(0).getCellStyle().getDataFormatString()).isEqualTo("@");
            assertThat(sheet.getRow(1).getCell(4).getCellStyle().getDataFormatString()).isEqualTo("@");
            assertThat(sheet.getRow(1).getCell(6).getCellStyle().getDataFormatString()).isEqualTo("@");
        }

        ParsedTable xlsxTable = parser.parse(xlsxFile("qnu-students-template.xlsx", xlsxBytes));
        assertThat(xlsxTable.headers()).hasSize(13);
        assertThat(xlsxTable.rows()).hasSize(1);
        StudentColumnMapping xlsxMapping = StudentColumnMapping.resolve(xlsxTable.headers());
        assertThat(xlsxMapping.rawValue(xlsxTable.rows().get(0), StudentColumnMapping.Field.STUDENT_ID))
                .isEqualTo("4651050001");
    }

    @Test
    @DisplayName("ImportMode: Parse mặc định UPSERT, không phân biệt hoa thường và từ chối giá trị lạ")
    void importModeParseBehavior() {
        assertThat(ImportMode.parse(null)).isEqualTo(ImportMode.UPSERT);
        assertThat(ImportMode.parse("")).isEqualTo(ImportMode.UPSERT);
        assertThat(ImportMode.parse("   ")).isEqualTo(ImportMode.UPSERT);
        assertThat(ImportMode.parse("upsert")).isEqualTo(ImportMode.UPSERT);
        assertThat(ImportMode.parse(" CREATE_ONLY ")).isEqualTo(ImportMode.CREATE_ONLY);
        assertThat(ImportMode.parse("skip_existing")).isEqualTo(ImportMode.SKIP_EXISTING);

        assertThatThrownBy(() -> ImportMode.parse("REPLACE_ALL"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("XLSX: Overload parse(file, preferredSheetNames) chọn đúng sheet chỉ định và fallback sheet đầu tiên")
    void parseXlsxSelectsPreferredSheetOrFallsBackToFirst() throws IOException {
        byte[] bytes = buildWorkbookBytes(wb -> {
            Sheet summary = wb.createSheet("Summary");
            createRow(summary, 0, "Note");
            createRow(summary, 1, "Skip me");

            Sheet depts = wb.createSheet("khoa");
            createRow(depts, 0, "DepartmentCode", "DepartmentName");
            createRow(depts, 1, "000", "Trường Đại học Quy Nhơn");
        });

        ParsedTable preferred = parser.parse(
                xlsxFile("departments.xlsx", bytes),
                CatalogEntityType.DEPARTMENT.getPreferredSheetNames()
        );
        assertThat(preferred.headers()).containsExactly("DepartmentCode", "DepartmentName");
        assertThat(preferred.rows()).hasSize(1);
        assertThat(preferred.rows().getFirst().rawValues()).containsExactly("000", "Trường Đại học Quy Nhơn");

        ParsedTable fallback = parser.parse(
                xlsxFile("departments.xlsx", bytes),
                List.of("NonExistentSheet")
        );
        assertThat(fallback.headers()).containsExactly("Note");
        assertThat(fallback.rows().getFirst().rawValues()).containsExactly("Skip me");
    }

    private static MockMultipartFile csvFile(String filename, byte[] bytes) {
        return new MockMultipartFile("file", filename, "text/csv", bytes);
    }

    private static MockMultipartFile xlsxFile(String filename, byte[] bytes) {
        return new MockMultipartFile(
                "file",
                filename,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                bytes
        );
    }

    private static byte[] buildWorkbookBytes(WorkbookConfigurer configurer) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            configurer.configure(workbook);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private static void createRow(Sheet sheet, int rowIndex, String... values) {
        Row row = sheet.createRow(rowIndex);
        for (int i = 0; i < values.length; i++) {
            row.createCell(i).setCellValue(values[i]);
        }
    }

    @FunctionalInterface
    private interface WorkbookConfigurer {
        void configure(XSSFWorkbook workbook);
    }
}
