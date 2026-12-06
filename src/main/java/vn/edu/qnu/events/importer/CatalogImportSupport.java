package vn.edu.qnu.events.importer;

import vn.edu.qnu.events.importer.ImportReport.ImportRowError;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Shared normalization, validation, and formula-injection helpers used across all UC026 academic
 * catalog validators and repositories.
 */
public final class CatalogImportSupport {

    public static final short COHORT_BASE_YEAR = 1977;
    public static final short MIN_INTAKE_NO = 40;
    public static final short MAX_INTAKE_NO = 60;
    public static final short MIN_START_YEAR = 2017;
    public static final short MAX_START_YEAR = 2037;

    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");
    private static final Pattern COMBINING_MARKS_PATTERN = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern DEPT_PREFIX_PATTERN = Pattern.compile("^\\[[^\\]]+\\]\\s*");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );
    private static final Pattern INTAKE_DIGITS_PATTERN = Pattern.compile("^[0-9]{1,3}$");
    private static final Pattern YEAR_DIGITS_PATTERN = Pattern.compile("^[0-9]{4}$");

    private CatalogImportSupport() {
    }

    public static String normalizeHeader(String rawHeader) {
        if (rawHeader == null) {
            return "";
        }
        return rawHeader.replace("\uFEFF", "").trim().toLowerCase(Locale.ROOT);
    }

    public static <F extends Enum<F>> java.util.Map<F, Integer> resolveHeaderIndices(
            List<String> rawHeaders,
            Class<F> fieldClass,
            java.util.Map<String, F> headerAliases
    ) {
        java.util.Map<F, Integer> indices = new java.util.EnumMap<>(fieldClass);
        if (rawHeaders != null) {
            for (int i = 0; i < rawHeaders.size(); i++) {
                String normalized = normalizeHeader(rawHeaders.get(i));
                if (normalized.isEmpty()) {
                    continue;
                }
                F mapped = headerAliases.get(normalized);
                if (mapped != null) {
                    indices.putIfAbsent(mapped, i);
                }
            }
        }
        return indices;
    }

    public static <F extends Enum<F>> String rawValue(
            ParsedRow row,
            java.util.Map<F, Integer> fieldIndices,
            F field
    ) {
        if (row == null || field == null || fieldIndices == null) {
            return "";
        }
        Integer idx = fieldIndices.get(field);
        if (idx == null) {
            return "";
        }
        List<String> values = row.rawValues();
        if (idx < 0 || idx >= values.size()) {
            return "";
        }
        String value = values.get(idx);
        return value != null ? value : "";
    }

    public static ImportFileException missingRequiredColumnsException(List<String> missingColumns) {
        return new ImportFileException(
                ImportErrorCode.FILE_MISSING_REQUIRED_COLUMNS,
                "Tệp thiếu cột bắt buộc: " + String.join(", ", missingColumns) + ".",
                java.util.Map.of("missingColumns", List.copyOf(missingColumns))
        );
    }

    public static String normalizeNfcTrim(String value) {
        if (value == null) {
            return "";
        }
        return Normalizer.normalize(value, Normalizer.Form.NFC).trim();
    }

    public static String normalizeWhitespaceNfc(String value) {
        String nfc = normalizeNfcTrim(value);
        return nfc.isEmpty() ? "" : WHITESPACE_PATTERN.matcher(nfc).replaceAll(" ");
    }

    public static String normalizeLookupKey(String value) {
        return ImportReferenceData.normalizeLookupKey(value);
    }

    /**
     * Strips a leading {@code [code]} prefix (e.g. {@code "[105] Khoa Công nghệ thông tin"}) after
     * Unicode NFC normalization and trimming, collapsing internal whitespace.
     */
    public static String stripDepartmentPrefix(String value) {
        String nfc = normalizeNfcTrim(value);
        if (nfc.isEmpty()) {
            return "";
        }
        String stripped = DEPT_PREFIX_PATTERN.matcher(nfc).replaceFirst("").trim();
        return stripped.isEmpty() ? "" : WHITESPACE_PATTERN.matcher(stripped).replaceAll(" ");
    }

    /**
     * Strips Vietnamese accents (including {@code đ}/{@code Đ}), normalizes whitespace, and lowercases
     * for loose spelling comparisons.
     */
    public static String stripAccentsLower(String value) {
        String collapsed = normalizeWhitespaceNfc(value);
        if (collapsed.isEmpty()) {
            return "";
        }
        String replacedD = collapsed.replace('đ', 'd').replace('Đ', 'D');
        String nfd = Normalizer.normalize(replacedD, Normalizer.Form.NFD);
        String stripped = COMBINING_MARKS_PATTERN.matcher(nfd).replaceAll("");
        return WHITESPACE_PATTERN.matcher(stripped).replaceAll(" ").trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Scans ALL raw cell values on a row PRIOR to trimming for spreadsheet Formula Injection triggers
     * ({@code =}, {@code +}, {@code -}, {@code @}, {@code \t}, {@code \r}).
     */
    public static ImportRowError checkFormulaInjection(ParsedRow row, List<String> headers, String identifier) {
        if (row == null) {
            return null;
        }
        List<String> rawValues = row.rawValues();
        for (int i = 0; i < rawValues.size(); i++) {
            String raw = rawValues.get(i);
            if (raw != null && !raw.isEmpty() && isFormulaTrigger(raw.charAt(0))) {
                String fieldName = resolveHeaderName(headers, i);
                return new ImportRowError(
                        row.rowNumber(),
                        identifier != null ? identifier : "",
                        fieldName,
                        ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED,
                        raw,
                        "Giá trị trường '" + fieldName + "' chứa ký tự công thức bảng tính không an toàn."
                );
            }
        }
        return null;
    }

    public static boolean isFormulaTrigger(char c) {
        return c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r';
    }

    public static String resolveHeaderName(List<String> headers, int index) {
        if (headers != null && index >= 0 && index < headers.size()) {
            String rawHeader = headers.get(index);
            if (rawHeader != null) {
                String cleaned = rawHeader.replace("\uFEFF", "").trim();
                if (!cleaned.isEmpty()) {
                    return cleaned;
                }
            }
        }
        return "Column" + (index + 1);
    }

    public static boolean isValidUuid(String value) {
        return value != null && UUID_PATTERN.matcher(value).matches();
    }

    public static UUID parseUuidOrNull(String value) {
        if (!isValidUuid(value)) {
            return null;
        }
        return UUID.fromString(value);
    }

    /**
     * Parses strict {@code "true"} or {@code "false"} (case-insensitive), returning {@code null} for
     * any other non-blank value.
     */
    public static Boolean parseBooleanStrict(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if ("true".equalsIgnoreCase(trimmed)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(trimmed)) {
            return Boolean.FALSE;
        }
        return null;
    }

    public static Short parseIntakeNo(String value) {
        if (value == null || !INTAKE_DIGITS_PATTERN.matcher(value).matches()) {
            return null;
        }
        short parsed = Short.parseShort(value);
        return (parsed >= MIN_INTAKE_NO && parsed <= MAX_INTAKE_NO) ? parsed : null;
    }

    public static Short parseStartYear(String value) {
        if (value == null || !YEAR_DIGITS_PATTERN.matcher(value).matches()) {
            return null;
        }
        short parsed = Short.parseShort(value);
        return (parsed >= MIN_START_YEAR && parsed <= MAX_START_YEAR) ? parsed : null;
    }

    public static boolean containsControlCharacters(String value) {
        if (value == null) {
            return false;
        }
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            if (Character.isISOControl(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    public static String emptyToNull(String value) {
        return (value == null || value.isEmpty()) ? null : value;
    }

    public static ImportRowError rowError(
            int rowNumber,
            String identifier,
            String field,
            String errorCode,
            String rejectedValue,
            String message
    ) {
        return new ImportRowError(
                rowNumber,
                identifier != null ? identifier : "",
                field,
                errorCode,
                rejectedValue != null ? rejectedValue : "",
                message
        );
    }
}
