package vn.edu.qnu.events.importer;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.openxml4j.exceptions.OLE2NotOfficeXmlFileException;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parses uploaded student import files ({@code .csv} and {@code .xlsx}) safely without evaluating Excel formulas.
 */
@Component
public class StudentFileParser {

    public static final long MAX_FILE_SIZE_BYTES = 10L * 1024 * 1024;
    public static final int MAX_DATA_ROWS = 10_000;
    public static final long MAX_XLSX_UNCOMPRESSED_ENTRY_SIZE_BYTES = 64L * 1024 * 1024;

    static {
        ZipSecureFile.setMaxEntrySize(MAX_XLSX_UNCOMPRESSED_ENTRY_SIZE_BYTES);
    }

    private static final byte[] ZIP_MAGIC = {0x50, 0x4B, 0x03, 0x04};
    private static final byte[] OLE2_MAGIC = {
            (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
    };
    private static final byte[] PDF_MAGIC = {'%', 'P', 'D', 'F', '-'};
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT);
    private static final double MAX_PLAIN_INTEGER_DOUBLE = 999_999_999_999.0;

    private static final List<String> DEFAULT_STUDENT_SHEET_NAMES = List.of("Students", "SinhVien");

    public ParsedTable parse(MultipartFile file) {
        return parse(file, DEFAULT_STUDENT_SHEET_NAMES);
    }

    /**
     * Parses an uploaded {@code .csv} or {@code .xlsx} file, selecting the first matching sheet from
     * {@code preferredSheetNames} (case-insensitive) when reading {@code .xlsx} workbooks, or falling
     * back to sheet index {@code 0}.
     */
    public ParsedTable parse(MultipartFile file, List<String> preferredSheetNames) {
        if (file == null) {
            throw new ImportFileException(ImportErrorCode.FILE_EMPTY);
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new ImportFileException(ImportErrorCode.FILE_TOO_LARGE);
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ImportFileException(ImportErrorCode.FILE_CORRUPTED, "Không thể đọc nội dung tệp tải lên.");
        }

        if (bytes.length == 0) {
            throw new ImportFileException(ImportErrorCode.FILE_EMPTY);
        }
        if (bytes.length > MAX_FILE_SIZE_BYTES) {
            throw new ImportFileException(ImportErrorCode.FILE_TOO_LARGE);
        }

        String fileName = extractSafeFileName(file.getOriginalFilename());
        String lowerExt = extractExtension(fileName);

        return switch (lowerExt) {
            case ".csv" -> parseCsv(fileName, bytes);
            case ".xlsx" -> parseXlsx(fileName, bytes, preferredSheetNames);
            default -> throw new ImportFileException(ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE);
        };
    }

    private ParsedTable parseCsv(String fileName, byte[] bytes) {
        if (startsWith(bytes, ZIP_MAGIC) || startsWith(bytes, OLE2_MAGIC) || startsWith(bytes, PDF_MAGIC)) {
            throw new ImportFileException(ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE);
        }
        if (containsNulByte(bytes)) {
            throw new ImportFileException(ImportErrorCode.FILE_INVALID_ENCODING);
        }

        String content = decodeStrictUtf8(bytes);
        if (content.indexOf('\uFFFD') >= 0) {
            throw new ImportFileException(ImportErrorCode.FILE_INVALID_ENCODING);
        }
        if (!content.isEmpty() && content.charAt(0) == '\uFEFF') {
            content = content.substring(1);
        }

        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setTrim(false)
                .setIgnoreEmptyLines(false)
                .setIgnoreSurroundingSpaces(false)
                .get();

        List<String> headers = null;
        List<ParsedRow> rows = new ArrayList<>();

        try (CSVParser parser = format.parse(new StringReader(content))) {
            for (CSVRecord record : parser) {
                List<String> values = extractRecordValues(record);
                if (isBlankRow(values)) {
                    continue;
                }
                if (headers == null) {
                    headers = stripBomFromFirstHeader(values);
                    continue;
                }
                if (values.size() != headers.size()) {
                    throw new ImportFileException(
                            ImportErrorCode.FILE_MALFORMED_CSV,
                            "Cấu trúc tệp CSV không hợp lệ: dòng " + record.getRecordNumber()
                                    + " có " + values.size() + " cột, khác với " + headers.size() + " cột tiêu đề."
                    );
                }
                if (rows.size() >= MAX_DATA_ROWS) {
                    throw new ImportFileException(ImportErrorCode.FILE_ROW_LIMIT_EXCEEDED);
                }
                rows.add(new ParsedRow((int) record.getRecordNumber(), values));
            }
        } catch (ImportFileException ex) {
            throw ex;
        } catch (IOException | UncheckedIOException | IllegalStateException | IllegalArgumentException ex) {
            throw new ImportFileException(ImportErrorCode.FILE_MALFORMED_CSV);
        }

        if (headers == null || headers.isEmpty() || rows.isEmpty()) {
            throw new ImportFileException(ImportErrorCode.FILE_EMPTY);
        }

        return new ParsedTable(fileName, headers, rows);
    }

    private ParsedTable parseXlsx(String fileName, byte[] bytes, List<String> preferredSheetNames) {
        if (startsWith(bytes, OLE2_MAGIC)) {
            throw new ImportFileException(ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE);
        }
        if (!startsWith(bytes, ZIP_MAGIC)) {
            throw new ImportFileException(ImportErrorCode.FILE_CORRUPTED);
        }

        ZipSecureFile.setMaxEntrySize(MAX_XLSX_UNCOMPRESSED_ENTRY_SIZE_BYTES);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = selectSheet(workbook, preferredSheetNames);
            if (sheet == null || sheet.getPhysicalNumberOfRows() == 0) {
                throw new ImportFileException(ImportErrorCode.FILE_EMPTY);
            }

            DataFormatter dataFormatter = new DataFormatter(Locale.ROOT);
            List<String> headers = null;
            List<ParsedRow> rows = new ArrayList<>();

            int firstRow = sheet.getFirstRowNum();
            int lastRow = sheet.getLastRowNum();
            for (int rowIndex = firstRow; rowIndex <= lastRow; rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null) {
                    continue;
                }

                if (headers == null) {
                    headers = readXlsxHeaderRow(row, dataFormatter);
                    continue;
                }

                List<String> values = readXlsxDataRow(row, headers.size(), dataFormatter);
                if (isBlankRow(values)) {
                    continue;
                }
                if (rows.size() >= MAX_DATA_ROWS) {
                    throw new ImportFileException(ImportErrorCode.FILE_ROW_LIMIT_EXCEEDED);
                }
                rows.add(new ParsedRow(row.getRowNum() + 1, values));
            }

            if (headers == null || headers.isEmpty() || rows.isEmpty()) {
                throw new ImportFileException(ImportErrorCode.FILE_EMPTY);
            }

            return new ParsedTable(fileName, headers, rows);
        } catch (ImportFileException ex) {
            throw ex;
        } catch (OLE2NotOfficeXmlFileException ex) {
            throw new ImportFileException(ImportErrorCode.FILE_UNSUPPORTED_MEDIA_TYPE);
        } catch (IOException | RuntimeException ex) {
            throw new ImportFileException(ImportErrorCode.FILE_CORRUPTED);
        }
    }

    private static Sheet selectSheet(XSSFWorkbook workbook, List<String> preferredSheetNames) {
        if (preferredSheetNames != null) {
            for (String preferred : preferredSheetNames) {
                if (preferred == null || preferred.isBlank()) {
                    continue;
                }
                Sheet match = findSheetIgnoreCase(workbook, preferred.trim());
                if (match != null) {
                    return match;
                }
            }
        }
        return workbook.getNumberOfSheets() > 0 ? workbook.getSheetAt(0) : null;
    }

    private static Sheet findSheetIgnoreCase(XSSFWorkbook workbook, String targetName) {
        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            String sheetName = workbook.getSheetName(i);
            if (sheetName != null && sheetName.equalsIgnoreCase(targetName)) {
                return workbook.getSheetAt(i);
            }
        }
        return null;
    }

    private static List<String> readXlsxHeaderRow(Row row, DataFormatter dataFormatter) {
        short lastCellNum = row.getLastCellNum();
        if (lastCellNum <= 0) {
            return null;
        }
        List<String> candidateHeaders = new ArrayList<>(lastCellNum);
        int lastNonBlankIndex = -1;
        for (int col = 0; col < lastCellNum; col++) {
            String cellValue = readCellRaw(row.getCell(col), dataFormatter);
            if (col == 0 && !cellValue.isEmpty() && cellValue.charAt(0) == '\uFEFF') {
                cellValue = cellValue.substring(1);
            }
            candidateHeaders.add(cellValue);
            if (!cellValue.isBlank()) {
                lastNonBlankIndex = col;
            }
        }
        if (lastNonBlankIndex < 0) {
            return null;
        }
        return List.copyOf(candidateHeaders.subList(0, lastNonBlankIndex + 1));
    }

    private static List<String> readXlsxDataRow(Row row, int headerCount, DataFormatter dataFormatter) {
        List<String> values = new ArrayList<>(headerCount);
        for (int col = 0; col < headerCount; col++) {
            values.add(readCellRaw(row.getCell(col), dataFormatter));
        }
        return values;
    }

    /**
     * Reads cell content strictly WITHOUT instantiating or invoking any FormulaEvaluator.
     */
    private static String readCellRaw(Cell cell, DataFormatter dataFormatter) {
        if (cell == null) {
            return "";
        }
        return switch (cell.getCellType()) {
            case BLANK, _NONE -> "";
            case STRING -> {
                String val = cell.getStringCellValue();
                yield val != null ? val : "";
            }
            case FORMULA -> {
                String formula = cell.getCellFormula();
                if (formula == null) {
                    yield "=";
                }
                yield formula.startsWith("=") ? formula : "=" + formula;
            }
            case BOOLEAN -> cell.getBooleanCellValue() ? "true" : "false";
            case NUMERIC -> readNumericCell(cell, dataFormatter);
            case ERROR -> {
                try {
                    yield FormulaError.forInt(cell.getErrorCellValue()).getString();
                } catch (IllegalArgumentException ex) {
                    yield "#ERROR!";
                }
            }
        };
    }

    private static String readNumericCell(Cell cell, DataFormatter dataFormatter) {
        if (DateUtil.isCellDateFormatted(cell)) {
            LocalDateTime ldt = cell.getLocalDateTimeCellValue();
            if (ldt != null) {
                return ldt.toLocalDate().format(DATE_FORMATTER);
            }
        }
        if (isGeneralFormat(cell)) {
            double numeric = cell.getNumericCellValue();
            if (Double.isFinite(numeric)
                    && numeric >= 0.0
                    && numeric <= MAX_PLAIN_INTEGER_DOUBLE
                    && Math.rint(numeric) == numeric) {
                return Long.toString((long) numeric);
            }
        }
        String formatted = dataFormatter.formatCellValue(cell);
        return formatted != null ? formatted : "";
    }

    private static boolean isGeneralFormat(Cell cell) {
        CellStyle style = cell.getCellStyle();
        if (style == null) {
            return true;
        }
        short dataFormat = style.getDataFormat();
        String formatString = style.getDataFormatString();
        return dataFormat == 0
                || formatString == null
                || formatString.isBlank()
                || "General".equalsIgnoreCase(formatString);
    }

    private static String decodeStrictUtf8(byte[] bytes) {
        try {
            CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return decoder.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException ex) {
            throw new ImportFileException(ImportErrorCode.FILE_INVALID_ENCODING);
        }
    }

    private static List<String> extractRecordValues(CSVRecord record) {
        List<String> values = new ArrayList<>(record.size());
        for (int i = 0; i < record.size(); i++) {
            String v = record.get(i);
            values.add(v != null ? v : "");
        }
        return values;
    }

    private static List<String> stripBomFromFirstHeader(List<String> headerValues) {
        if (headerValues.isEmpty()) {
            return headerValues;
        }
        String first = headerValues.get(0);
        if (first != null && !first.isEmpty() && first.charAt(0) == '\uFEFF') {
            List<String> copy = new ArrayList<>(headerValues);
            copy.set(0, first.substring(1));
            return copy;
        }
        return headerValues;
    }

    private static boolean isBlankRow(List<String> values) {
        for (String val : values) {
            if (!isSpaceOnlyOrEmpty(val)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Treats empty strings and space-only cells as blank, while preserving leading tabs or carriage returns
     * so formula injection checks can still inspect them.
     */
    private static boolean isSpaceOnlyOrEmpty(String value) {
        if (value == null || value.isEmpty()) {
            return true;
        }
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) != ' ') {
                return false;
            }
        }
        return true;
    }

    private static boolean containsNulByte(byte[] bytes) {
        for (byte b : bytes) {
            if (b == 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static String extractSafeFileName(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return "upload";
        }
        int lastSlash = Math.max(originalFilename.lastIndexOf('/'), originalFilename.lastIndexOf('\\'));
        String baseName = lastSlash >= 0 ? originalFilename.substring(lastSlash + 1) : originalFilename;
        return baseName.isBlank() ? "upload" : baseName;
    }

    private static String extractExtension(String fileName) {
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot < 0 || lastDot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(lastDot).toLowerCase(Locale.ROOT);
    }
}
