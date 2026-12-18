package vn.edu.qnu.events.importer.export;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Component;
import vn.edu.qnu.events.importer.export.EventAttendanceExportStore.EventExportHeader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Streaming CSV (UTF-8 BOM) and XLSX ({@link SXSSFWorkbook}) writer for approved
 * event attendance reconciliation columns (UC027 / QE-63).
 */
@Component
public class EventAttendanceExportWriter {

    public static final List<String> HEADERS = List.of(
            "STT",
            "Mã sự kiện",
            "Tên sự kiện",
            "Loại hoạt động",
            "MSSV",
            "Họ và tên",
            "Mã lớp",
            "Tên lớp",
            "Khoa",
            "Trạng thái đăng ký",
            "Thời gian đăng ký (GMT+7)",
            "Trạng thái điểm danh",
            "Phương thức điểm danh",
            "Thời gian điểm danh (GMT+7)",
            "Điểm hoạt động"
    );

    private static final int[] XLSX_COLUMN_WIDTHS = {
            8,  // STT
            38, // Mã sự kiện
            36, // Tên sự kiện
            24, // Loại hoạt động
            16, // MSSV
            28, // Họ và tên
            18, // Mã lớp
            28, // Tên lớp
            28, // Khoa
            20, // Trạng thái đăng ký
            24, // Thời gian đăng ký (GMT+7)
            22, // Trạng thái điểm danh
            22, // Phương thức điểm danh
            24, // Thời gian điểm danh (GMT+7)
            16  // Điểm hoạt động
    };

    private static final ZoneId EXPORT_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(EXPORT_ZONE);
    private static final int SXSSF_WINDOW_SIZE = 100;

    public interface ExportSession extends AutoCloseable {
        void writeRow(long rowNumber, EventAttendanceExportRow row);

        byte[] finish();

        @Override
        void close();
    }

    public ExportSession openSession(ExportFormat format, EventExportHeader event) {
        String eventIdStr = FormulaInjectionSanitizer.sanitize(event.id().toString());
        String safeTitle = FormulaInjectionSanitizer.sanitize(event.title());
        String safeActivityType = FormulaInjectionSanitizer.sanitize(event.activityType());
        if (format == ExportFormat.XLSX) {
            return new XlsxExportSession(event, eventIdStr, safeTitle, safeActivityType);
        }
        return new CsvExportSession(event, eventIdStr, safeTitle, safeActivityType);
    }

    private static String formatInstant(Instant instant) {
        return instant != null ? DATE_TIME_FORMATTER.format(instant) : "";
    }

    private static int earnedPoints(EventExportHeader event, EventAttendanceExportRow row) {
        if ("ACCEPTED".equals(row.attendanceStatus()) && !"CANCELLED".equalsIgnoreCase(event.status())) {
            return event.activityPoints();
        }
        return 0;
    }

    private static final class CsvExportSession implements ExportSession {

        private final EventExportHeader event;
        private final String eventIdStr;
        private final String safeTitle;
        private final String safeActivityType;
        private final ByteArrayOutputStream out;
        private final OutputStreamWriter writer;
        private final CSVPrinter printer;
        private boolean closed;

        private CsvExportSession(
                EventExportHeader event,
                String eventIdStr,
                String safeTitle,
                String safeActivityType
        ) {
            this.event = event;
            this.eventIdStr = eventIdStr;
            this.safeTitle = safeTitle;
            this.safeActivityType = safeActivityType;
            this.out = new ByteArrayOutputStream(8192);
            this.writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            try {
                this.writer.write('\uFEFF');
                this.printer = new CSVPrinter(this.writer, CSVFormat.RFC4180);
                this.printer.printRecord(HEADERS);
            } catch (IOException ex) {
                close();
                throw new UncheckedIOException("Không thể khởi tạo luồng xuất CSV.", ex);
            }
        }

        @Override
        public void writeRow(long rowNumber, EventAttendanceExportRow row) {
            try {
                printer.printRecord(
                        String.valueOf(rowNumber),
                        eventIdStr,
                        safeTitle,
                        safeActivityType,
                        FormulaInjectionSanitizer.sanitize(row.studentCode()),
                        FormulaInjectionSanitizer.sanitize(row.fullName()),
                        FormulaInjectionSanitizer.sanitize(row.classCode()),
                        FormulaInjectionSanitizer.sanitize(row.className()),
                        FormulaInjectionSanitizer.sanitize(row.departmentName()),
                        FormulaInjectionSanitizer.sanitize(row.registrationStatus()),
                        formatInstant(row.registeredAt()),
                        FormulaInjectionSanitizer.sanitize(row.attendanceStatus()),
                        FormulaInjectionSanitizer.sanitize(row.attendanceMethod()),
                        formatInstant(row.attendanceAt()),
                        String.valueOf(earnedPoints(event, row))
                );
            } catch (IOException ex) {
                throw new UncheckedIOException("Không thể ghi dòng dữ liệu CSV.", ex);
            }
        }

        @Override
        public byte[] finish() {
            try {
                printer.flush();
                writer.flush();
                byte[] bytes = out.toByteArray();
                close();
                return bytes;
            } catch (IOException ex) {
                throw new UncheckedIOException("Không thể hoàn tất tệp CSV.", ex);
            }
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                if (printer != null) {
                    printer.close();
                } else {
                    writer.close();
                }
            } catch (IOException ex) {
                throw new UncheckedIOException("Không thể đóng luồng xuất CSV.", ex);
            }
        }
    }

    private static final class XlsxExportSession implements ExportSession {

        private final EventExportHeader event;
        private final String eventIdStr;
        private final String safeTitle;
        private final String safeActivityType;
        private final SXSSFWorkbook workbook;
        private final Sheet sheet;
        private final CellStyle textStyle;
        private boolean closed;

        private XlsxExportSession(
                EventExportHeader event,
                String eventIdStr,
                String safeTitle,
                String safeActivityType
        ) {
            this.event = event;
            this.eventIdStr = eventIdStr;
            this.safeTitle = safeTitle;
            this.safeActivityType = safeActivityType;
            this.workbook = new SXSSFWorkbook(SXSSF_WINDOW_SIZE);
            try {
                this.sheet = workbook.createSheet("Attendance");
                this.sheet.createFreezePane(0, 1);

                DataFormat dataFormat = workbook.createDataFormat();
                this.textStyle = workbook.createCellStyle();
                this.textStyle.setDataFormat(dataFormat.getFormat("@"));

                Font headerFont = workbook.createFont();
                headerFont.setBold(true);
                CellStyle headerStyle = workbook.createCellStyle();
                headerStyle.setDataFormat(dataFormat.getFormat("@"));
                headerStyle.setFont(headerFont);

                for (int col = 1; col <= 13; col++) {
                    sheet.setDefaultColumnStyle(col, textStyle);
                }
                for (int col = 0; col < HEADERS.size(); col++) {
                    sheet.setColumnWidth(col, XLSX_COLUMN_WIDTHS[col] * 256);
                }

                Row headerRow = sheet.createRow(0);
                for (int col = 0; col < HEADERS.size(); col++) {
                    Cell cell = headerRow.createCell(col);
                    cell.setCellValue(HEADERS.get(col));
                    cell.setCellStyle(headerStyle);
                }
            } catch (RuntimeException ex) {
                close();
                throw ex;
            }
        }

        @Override
        public void writeRow(long rowNumber, EventAttendanceExportRow row) {
            Row excelRow = sheet.createRow((int) rowNumber);
            excelRow.createCell(0).setCellValue((double) rowNumber);

            setTextCell(excelRow, 1, eventIdStr);
            setTextCell(excelRow, 2, safeTitle);
            setTextCell(excelRow, 3, safeActivityType);
            setTextCell(excelRow, 4, FormulaInjectionSanitizer.sanitize(row.studentCode()));
            setTextCell(excelRow, 5, FormulaInjectionSanitizer.sanitize(row.fullName()));
            setTextCell(excelRow, 6, FormulaInjectionSanitizer.sanitize(row.classCode()));
            setTextCell(excelRow, 7, FormulaInjectionSanitizer.sanitize(row.className()));
            setTextCell(excelRow, 8, FormulaInjectionSanitizer.sanitize(row.departmentName()));
            setTextCell(excelRow, 9, FormulaInjectionSanitizer.sanitize(row.registrationStatus()));
            setTextCell(excelRow, 10, formatInstant(row.registeredAt()));
            setTextCell(excelRow, 11, FormulaInjectionSanitizer.sanitize(row.attendanceStatus()));
            setTextCell(excelRow, 12, FormulaInjectionSanitizer.sanitize(row.attendanceMethod()));
            setTextCell(excelRow, 13, formatInstant(row.attendanceAt()));

            excelRow.createCell(14).setCellValue((double) earnedPoints(event, row));
        }

        private void setTextCell(Row row, int columnIndex, String value) {
            Cell cell = row.createCell(columnIndex);
            cell.setCellValue(value);
            cell.setCellStyle(textStyle);
        }

        @Override
        public byte[] finish() {
            try (ByteArrayOutputStream out = new ByteArrayOutputStream(16384)) {
                workbook.write(out);
                byte[] bytes = out.toByteArray();
                close();
                return bytes;
            } catch (IOException ex) {
                throw new UncheckedIOException("Không thể hoàn tất tệp XLSX.", ex);
            }
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                workbook.close();
            } catch (IOException ex) {
                throw new UncheckedIOException("Không thể đóng workbook xuất Excel.", ex);
            } finally {
                workbook.dispose();
            }
        }
    }
}
