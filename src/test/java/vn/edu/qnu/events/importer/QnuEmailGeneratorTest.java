package vn.edu.qnu.events.importer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.text.Normalizer;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QnuEmailGeneratorTest {

    private final QnuEmailGenerator generator = new QnuEmailGenerator();

    @Test
    @DisplayName("Sinh email chuẩn QNU từ tên tiếng Việt có dấu và giữ nguyên số 0 đầu MSSV")
    void generateStandardAndLeadingZeroEmails() {
        assertThat(generator.generate("Trần Thanh Cường", "4651050034"))
                .isEqualTo("cuong4651050034@st.qnu.edu.vn");
        assertThat(generator.generate("Võ Hoài An", "4651050001"))
                .isEqualTo("an4651050001@st.qnu.edu.vn");
        assertThat(generator.generate("Nguyễn Đắc Độ", "0151050001"))
                .isEqualTo("do0151050001@st.qnu.edu.vn");
        assertThat(generator.generate("Đặng Minh Đức", "4851050099"))
                .isEqualTo("duc4851050099@st.qnu.edu.vn");
    }

    @Test
    @DisplayName("Chuẩn hóa NFD sang NFC, gộp khoảng trắng và hỗ trợ tên có dấu nháy đơn")
    void generateHandlesNfdWhitespaceAndPunctuatedLastToken() {
        String nfdName = Normalizer.normalize("Trần Thanh Cường", Normalizer.Form.NFD);
        assertThat(generator.generate("   " + nfdName + "   ", "4651050034"))
                .isEqualTo("cuong4651050034@st.qnu.edu.vn");
        assertThat(generator.generate("  H'Hen   Niê  ", "4651050012"))
                .isEqualTo("nie4651050012@st.qnu.edu.vn");
        assertThat(generator.generate("Trần Thị K'Sor", "4651050013"))
                .isEqualTo("ksor4651050013@st.qnu.edu.vn");
    }

    @Test
    @DisplayName("Fallback sang toàn bộ họ tên hoặc 'sv' khi từ cuối không có chữ cái ASCII")
    void generateFallsBackWhenLastTokenHasNoLetters() {
        assertThat(generator.generate("Nguyễn Văn .", "4651050020"))
                .isEqualTo("nguyenvan4651050020@st.qnu.edu.vn");
        assertThat(generator.generate("---", "4651050021"))
                .isEqualTo("sv4651050021@st.qnu.edu.vn");
        assertThat(generator.generate("", "4651050022"))
                .isEqualTo("sv4651050022@st.qnu.edu.vn");
    }

    @Test
    @DisplayName("Từ chối studentCode rỗng khi sinh email")
    void generateRejectsBlankStudentCode() {
        assertThatThrownBy(() -> generator.generate("Võ Hoài An", "   "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Kiểm tra QnuEmail theo allowlist domain chính xác (chống bypass endsWith)")
    void validateAllowedQnuDomainsStrictly() {
        assertThat(generator.isValidAllowedQnuEmail("cuong4651050034@st.qnu.edu.vn")).isTrue();
        assertThat(generator.isValidAllowedQnuEmail("CUONG4651050034@ST.QNU.EDU.VN")).isTrue();
        assertThat(generator.isValidAllowedQnuEmail("admin@qnu.edu.vn")).isTrue();

        assertThat(generator.isValidAllowedQnuEmail("attacker@evil-st.qnu.edu.vn")).isFalse();
        assertThat(generator.isValidAllowedQnuEmail("attacker@sub.st.qnu.edu.vn")).isFalse();
        assertThat(generator.isValidAllowedQnuEmail("student@gmail.com")).isFalse();
        assertThat(generator.isValidAllowedQnuEmail("invalid-email")).isFalse();
        assertThat(generator.isValidAllowedQnuEmail(null)).isFalse();

        QnuEmailGenerator studentOnly = new QnuEmailGenerator(List.of("st.qnu.edu.vn"));
        assertThat(studentOnly.isValidAllowedQnuEmail("sv@st.qnu.edu.vn")).isTrue();
        assertThat(studentOnly.isValidAllowedQnuEmail("staff@qnu.edu.vn")).isFalse();
    }

    @Test
    @DisplayName("Kiểm tra định dạng email cá nhân và giới hạn 150 ký tự")
    void validatePersonalEmailSyntaxAndLength() {
        assertThat(generator.isValidPersonalEmail("anhoaivo101@gmail.com")).isTrue();
        assertThat(generator.isValidPersonalEmail("hoai.an+qnu@sub.domain.edu.vn")).isTrue();

        assertThat(generator.isValidPersonalEmail("0")).isFalse();
        assertThat(generator.isValidPersonalEmail("N/A")).isFalse();
        assertThat(generator.isValidPersonalEmail("-")).isFalse();
        assertThat(generator.isValidPersonalEmail("khongco")).isFalse();
        assertThat(generator.isValidPersonalEmail("a@b")).isFalse();
        assertThat(generator.isValidPersonalEmail("a..b@gmail.com")).isFalse();
        assertThat(generator.isValidPersonalEmail(".a@gmail.com")).isFalse();
        assertThat(generator.isValidPersonalEmail("a@-gmail.com")).isFalse();
        assertThat(generator.isValidPersonalEmail("a b@gmail.com")).isFalse();

        String over150 = "a".repeat(141) + "@gmail.com";
        assertThat(over150).hasSize(151);
        assertThat(generator.isValidPersonalEmail(over150)).isFalse();
    }
}
