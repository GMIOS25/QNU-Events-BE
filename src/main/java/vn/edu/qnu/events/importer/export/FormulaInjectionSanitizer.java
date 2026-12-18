package vn.edu.qnu.events.importer.export;

/**
 * Neutralizes spreadsheet formula injection triggers in exported text cells
 * by prepending a single quote ({@code '}) when a cell value begins with
 * {@code =}, {@code +}, {@code -}, {@code @}, {@code \t}, {@code \r}, or {@code \n},
 * including after leading whitespace, non-breaking spaces, ISO control characters,
 * or Unicode format/zero-width characters.
 */
public final class FormulaInjectionSanitizer {

    private FormulaInjectionSanitizer() {
    }

    public static boolean isFormulaTrigger(char c) {
        return c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r' || c == '\n';
    }

    public static boolean needsSanitization(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        if (isFormulaTrigger(value.charAt(0))) {
            return true;
        }
        int length = value.length();
        int i = 0;
        while (i < length) {
            int codePoint = value.codePointAt(i);
            if (codePoint <= 0xFF && isFormulaTrigger((char) codePoint)) {
                return true;
            }
            if (Character.isWhitespace(codePoint)
                    || Character.isSpaceChar(codePoint)
                    || Character.isISOControl(codePoint)
                    || Character.getType(codePoint) == Character.FORMAT) {
                i += Character.charCount(codePoint);
                continue;
            }
            return false;
        }
        return false;
    }

    public static String sanitize(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (needsSanitization(value)) {
            return "'" + value;
        }
        return value;
    }
}
