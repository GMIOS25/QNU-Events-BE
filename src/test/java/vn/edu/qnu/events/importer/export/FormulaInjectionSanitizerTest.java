package vn.edu.qnu.events.importer.export;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class FormulaInjectionSanitizerTest {

    @ParameterizedTest
    @ValueSource(chars = {'=', '+', '-', '@', '\t', '\r', '\n'})
    void detectsAllFormulaTriggerCharacters(char trigger) {
        assertThat(FormulaInjectionSanitizer.isFormulaTrigger(trigger)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(chars = {'a', 'Z', '0', '_', '\'', ' ', 'Đ'})
    void doesNotFlagSafeLeadingCharacters(char safe) {
        assertThat(FormulaInjectionSanitizer.isFormulaTrigger(safe)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "=CMD|' /C calc'!A0",
            "+2+3",
            "-2+3",
            "@SUM(1+1)",
            "\t=1+1",
            "\r=1+1",
            "\n=1+1",
            "  =1+1",
            "   +HYPERLINK(\"http://evil\",\"click\")",
            "\u00A0=1+1",
            "\u00A0\t-1+2",
            "  \t123",
            "\u200B=cmd|' /C calc'!A0",
            "\u200C+1+1",
            "\u200D-2+3",
            "\u2060@SUM(1,2)",
            "\uFEFF=cmd|' /C calc'!A0",
            "\u0000=cmd|' /C calc'!A0",
            "\u0001=1+1",
            "\u0008+1",
            "\u000B=1+1",
            "\f=1+1",
            " \u200B\u00A0=cmd|' /C calc'!A0"
    })
    void neutralizesDirectAndWhitespacePrefixedFormulas(String dangerous) {
        assertThat(FormulaInjectionSanitizer.needsSanitization(dangerous)).isTrue();
        assertThat(FormulaInjectionSanitizer.sanitize(dangerous)).isEqualTo("'" + dangerous);
    }

    @Test
    void preservesSafeVietnameseTextLeadingZerosAndAlreadyQuotedStrings() {
        assertThat(FormulaInjectionSanitizer.sanitize(null)).isEmpty();
        assertThat(FormulaInjectionSanitizer.sanitize("")).isEmpty();
        assertThat(FormulaInjectionSanitizer.sanitize("   ")).isEqualTo("   ");
        assertThat(FormulaInjectionSanitizer.needsSanitization("\u200B\u0001")).isFalse();
        assertThat(FormulaInjectionSanitizer.sanitize("\u200B\u0001")).isEqualTo("\u200B\u0001");
        assertThat(FormulaInjectionSanitizer.needsSanitization("\u200BNguyễn Văn A")).isFalse();
        assertThat(FormulaInjectionSanitizer.sanitize("\u200BNguyễn Văn A")).isEqualTo("\u200BNguyễn Văn A");
        assertThat(FormulaInjectionSanitizer.sanitize("0046510501")).isEqualTo("0046510501");
        assertThat(FormulaInjectionSanitizer.sanitize("Nguyễn Thị Minh Ánh")).isEqualTo("Nguyễn Thị Minh Ánh");
        assertThat(FormulaInjectionSanitizer.sanitize("Hội thảo - Khoa CNTT")).isEqualTo("Hội thảo - Khoa CNTT");
        assertThat(FormulaInjectionSanitizer.sanitize("sv001@st.qnu.edu.vn")).isEqualTo("sv001@st.qnu.edu.vn");
        assertThat(FormulaInjectionSanitizer.sanitize("'=1+1")).isEqualTo("'=1+1");
    }
}
