package vn.edu.qnu.events.importer.export;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import vn.edu.qnu.events.importer.export.EventAttendanceExportStore.EventExportHeader;
import vn.edu.qnu.events.importer.export.EventAttendanceExportWriter.ExportSession;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EventAttendanceExportWriterTest {

    private final EventAttendanceExportWriter writer = new EventAttendanceExportWriter();

    private static EventExportHeader sampleEvent(String title, String status, int points) {
        return new EventExportHeader(
                UUID.fromString("11111111-1111-1111-1111-111111111111"),
                UUID.fromString("22222222-2222-2222-2222-222222222222"),
                title,
                status,
                "Hội thảo khoa học",
                points
        );
    }

    @Test
    void writesUtf8BomCsvWithVietnameseTextLeadingZerosNullsPointsAndFormulaNeutralization() throws Exception {
        EventExportHeader event = sampleEvent("=Hội thảo Khoa học - ĐH Quy Nhơn", "PUBLISHED", 5);
        byte[] csvBytes;
        try (ExportSession session = writer.openSession(ExportFormat.CSV, event)) {
            session.writeRow(1L, new EventAttendanceExportRow(
                    "0046510501",
                    "Nguyễn Thị Minh Ánh",
                    "K49_CNTT1",
                    "Công nghệ thông tin 49A",
                    "Khoa Công nghệ thông tin",
                    "REGISTERED",
                    Instant.parse("2026-12-18T02:30:45Z"),
                    "ACCEPTED",
                    "DYNAMIC_QR",
                    Instant.parse("2026-12-18T03:05:10Z")
            ));
            session.writeRow(2L, new EventAttendanceExportRow(
                    "4651050002",
                    "=CMD|' /C calc'!A0",
                    "+K49",
                    "-Lớp thử nghiệm",
                    "@Khoa",
                    "REGISTERED",
                    Instant.parse("2026-12-18T02:31:00Z"),
                    "PENDING",
                    "EVIDENCE",
                    null
            ));
            session.writeRow(3L, new EventAttendanceExportRow(
                    null,
                    "  =1+1",
                    null,
                    null,
                    null,
                    "NO_SHOW",
                    null,
                    "NOT_CHECKED_IN",
                    null,
                    null
            ));
            csvBytes = session.finish();
        }

        assertThat(csvBytes.length).isGreaterThan(3);
        assertThat(csvBytes[0]).isEqualTo((byte) 0xEF);
        assertThat(csvBytes[1]).isEqualTo((byte) 0xBB);
        assertThat(csvBytes[2]).isEqualTo((byte) 0xBF);

        String csvText = new String(csvBytes, 3, csvBytes.length - 3, StandardCharsets.UTF_8);
        try (CSVParser parser = CSVFormat.RFC4180.parse(new StringReader(csvText))) {
            List<CSVRecord> records = parser.getRecords();
            assertThat(records).hasSize(4);

            CSVRecord header = records.get(0);
            for (int col = 0; col < EventAttendanceExportWriter.HEADERS.size(); col++) {
                assertThat(header.get(col)).isEqualTo(EventAttendanceExportWriter.HEADERS.get(col));
            }

            CSVRecord row1 = records.get(1);
            assertThat(row1.get(0)).isEqualTo("1");
            assertThat(row1.get(1)).isEqualTo("11111111-1111-1111-1111-111111111111");
            assertThat(row1.get(2)).isEqualTo("'=Hội thảo Khoa học - ĐH Quy Nhơn");
            assertThat(row1.get(3)).isEqualTo("Hội thảo khoa học");
            assertThat(row1.get(4)).isEqualTo("0046510501");
            assertThat(row1.get(5)).isEqualTo("Nguyễn Thị Minh Ánh");
            assertThat(row1.get(6)).isEqualTo("K49_CNTT1");
            assertThat(row1.get(7)).isEqualTo("Công nghệ thông tin 49A");
            assertThat(row1.get(8)).isEqualTo("Khoa Công nghệ thông tin");
            assertThat(row1.get(9)).isEqualTo("REGISTERED");
            assertThat(row1.get(10)).isEqualTo("2026-12-18 09:30:45");
            assertThat(row1.get(11)).isEqualTo("ACCEPTED");
            assertThat(row1.get(12)).isEqualTo("DYNAMIC_QR");
            assertThat(row1.get(13)).isEqualTo("2026-12-18 10:05:10");
            assertThat(row1.get(14)).isEqualTo("5");

            CSVRecord row2 = records.get(2);
            assertThat(row2.get(5)).isEqualTo("'=CMD|' /C calc'!A0");
            assertThat(row2.get(6)).isEqualTo("'+K49");
            assertThat(row2.get(7)).isEqualTo("'-Lớp thử nghiệm");
            assertThat(row2.get(8)).isEqualTo("'@Khoa");
            assertThat(row2.get(13)).isEmpty();
            assertThat(row2.get(14)).isEqualTo("0");

            CSVRecord row3 = records.get(3);
            assertThat(row3.get(4)).isEmpty();
            assertThat(row3.get(5)).isEqualTo("'  =1+1");
            assertThat(row3.get(6)).isEmpty();
            assertThat(row3.get(7)).isEmpty();
            assertThat(row3.get(8)).isEmpty();
            assertThat(row3.get(10)).isEmpty();
            assertThat(row3.get(12)).isEmpty();
            assertThat(row3.get(14)).isEqualTo("0");
        }
    }

    @Test
    void writesXlsxWithTextCellsZeroFormulaCellsAndZeroPointsForCancelledEvents() throws Exception {
        EventExportHeader cancelledEvent = sampleEvent("Sự kiện đã hủy", "CANCELLED", 5);
        byte[] xlsxBytes;
        try (ExportSession session = writer.openSession(ExportFormat.XLSX, cancelledEvent)) {
            session.writeRow(1L, new EventAttendanceExportRow(
                    "0046510501",
                    "Trần Quốc Tuấn",
                    "K49_CNTT2",
                    "CNTT 49B",
                    "Khoa CNTT",
                    "REGISTERED",
                    Instant.parse("2026-12-18T01:00:00Z"),
                    "ACCEPTED",
                    "GPS",
                    Instant.parse("2026-12-18T02:00:00Z")
            ));
            session.writeRow(2L, new EventAttendanceExportRow(
                    "\t=1+1",
                    "@SUM(1,2)",
                    "+C1",
                    "-D1",
                    "=2*3",
                    "REGISTERED",
                    null,
                    "REJECTED",
                    "EVIDENCE",
                    null
            ));
            xlsxBytes = session.finish();
        }

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(1);
            Sheet sheet = workbook.getSheet("Attendance");
            assertThat(sheet).isNotNull();
            assertThat(sheet.getLastRowNum()).isEqualTo(2);

            Row header = sheet.getRow(0);
            for (int col = 0; col < EventAttendanceExportWriter.HEADERS.size(); col++) {
                assertThat(header.getCell(col).getStringCellValue())
                        .isEqualTo(EventAttendanceExportWriter.HEADERS.get(col));
            }

            for (Row row : sheet) {
                for (Cell cell : row) {
                    assertThat(cell.getCellType()).isNotEqualTo(CellType.FORMULA);
                }
            }

            Row row1 = sheet.getRow(1);
            assertThat(row1.getCell(0).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(row1.getCell(0).getNumericCellValue()).isEqualTo(1.0);
            assertThat(row1.getCell(4).getCellType()).isEqualTo(CellType.STRING);
            assertThat(row1.getCell(4).getStringCellValue()).isEqualTo("0046510501");
            assertThat(row1.getCell(4).getCellStyle().getDataFormatString()).isEqualTo("@");
            assertThat(row1.getCell(5).getStringCellValue()).isEqualTo("Trần Quốc Tuấn");
            assertThat(row1.getCell(10).getStringCellValue()).isEqualTo("2026-12-18 08:00:00");
            assertThat(row1.getCell(14).getNumericCellValue()).isEqualTo(0.0);

            Row row2 = sheet.getRow(2);
            assertThat(row2.getCell(4).getStringCellValue()).isEqualTo("'\t=1+1");
            assertThat(row2.getCell(5).getStringCellValue()).isEqualTo("'@SUM(1,2)");
            assertThat(row2.getCell(6).getStringCellValue()).isEqualTo("'+C1");
            assertThat(row2.getCell(7).getStringCellValue()).isEqualTo("'-D1");
            assertThat(row2.getCell(8).getStringCellValue()).isEqualTo("'=2*3");
        }
    }

    @Test
    void writesHeaderOnlyWhenDatasetIsEmpty() throws Exception {
        EventExportHeader event = sampleEvent("Sự kiện rỗng", "DRAFT", 5);
        byte[] csvBytes;
        byte[] xlsxBytes;
        try (ExportSession csvSession = writer.openSession(ExportFormat.CSV, event)) {
            csvBytes = csvSession.finish();
        }
        try (ExportSession xlsxSession = writer.openSession(ExportFormat.XLSX, event)) {
            xlsxBytes = xlsxSession.finish();
        }

        String csvText = new String(csvBytes, 3, csvBytes.length - 3, StandardCharsets.UTF_8);
        try (CSVParser parser = CSVFormat.RFC4180.parse(new StringReader(csvText))) {
            List<CSVRecord> records = parser.getRecords();
            assertThat(records).hasSize(1);
            assertThat(records.get(0).toList()).containsExactlyElementsOf(EventAttendanceExportWriter.HEADERS);
        }

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            Sheet sheet = workbook.getSheet("Attendance");
            assertThat(sheet.getLastRowNum()).isZero();
            assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(1);
        }
    }

    @Test
    void streamsThreeThousandRowsInCsvAndXlsxWithinPerformanceBudget() throws Exception {
        EventExportHeader event = sampleEvent("Sự kiện quy mô lớn 3.000 sinh viên", "PUBLISHED", 5);
        Instant base = Instant.parse("2026-12-18T02:00:00Z");

        long csvStart = System.nanoTime();
        byte[] csvBytes;
        try (ExportSession csvSession = writer.openSession(ExportFormat.CSV, event)) {
            for (int i = 1; i <= 3000; i++) {
                csvSession.writeRow(i, new EventAttendanceExportRow(
                        String.format("004651%04d", i),
                        "Nguyễn Văn Học Viên " + i,
                        "K49_CNTT",
                        "Công nghệ thông tin",
                        "Khoa Công nghệ thông tin",
                        "REGISTERED",
                        base,
                        "ACCEPTED",
                        "DYNAMIC_QR",
                        base
                ));
            }
            csvBytes = csvSession.finish();
        }
        long csvElapsedMs = (System.nanoTime() - csvStart) / 1_000_000L;

        long xlsxStart = System.nanoTime();
        byte[] xlsxBytes;
        try (ExportSession xlsxSession = writer.openSession(ExportFormat.XLSX, event)) {
            for (int i = 1; i <= 3000; i++) {
                xlsxSession.writeRow(i, new EventAttendanceExportRow(
                        String.format("004651%04d", i),
                        "Nguyễn Văn Học Viên " + i,
                        "K49_CNTT",
                        "Công nghệ thông tin",
                        "Khoa Công nghệ thông tin",
                        "REGISTERED",
                        base,
                        "ACCEPTED",
                        "DYNAMIC_QR",
                        base
                ));
            }
            xlsxBytes = xlsxSession.finish();
        }
        long xlsxElapsedMs = (System.nanoTime() - xlsxStart) / 1_000_000L;

        assertThat(csvElapsedMs).isLessThan(30_000L);
        assertThat(xlsxElapsedMs).isLessThan(30_000L);

        String csvText = new String(csvBytes, 3, csvBytes.length - 3, StandardCharsets.UTF_8);
        try (CSVParser parser = CSVFormat.RFC4180.parse(new StringReader(csvText))) {
            List<CSVRecord> records = parser.getRecords();
            assertThat(records).hasSize(3001);
            assertThat(records.get(1).get(4)).isEqualTo("0046510001");
            assertThat(records.get(3000).get(4)).isEqualTo("0046513000");
        }

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            Sheet sheet = workbook.getSheet("Attendance");
            assertThat(sheet.getLastRowNum()).isEqualTo(3000);
            assertThat(sheet.getRow(1).getCell(4).getStringCellValue()).isEqualTo("0046510001");
            assertThat(sheet.getRow(3000).getCell(4).getStringCellValue()).isEqualTo("0046513000");
        }
    }
}
