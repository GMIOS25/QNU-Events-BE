package vn.edu.qnu.events.importer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.text.Normalizer;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeterministicUuidV5Test {

    @Test
    @DisplayName("RFC 4122 §4.3: matches standard DNS test vector and emits version 5 + variant 2")
    void matchesRfc4122VectorAndMetadata() {
        UUID uuid = DeterministicUuidV5.generate(DeterministicUuidV5.DNS_NAMESPACE, "www.example.org");
        assertThat(uuid).isEqualTo(UUID.fromString("74738ff5-5367-5958-9aee-98fffdcd1876"));
        assertThat(uuid.version()).isEqualTo(5);
        assertThat(uuid.variant()).isEqualTo(2);
    }

    @Test
    @DisplayName("fromName is deterministic across calls and isolates entity namespaces and leading zeros")
    void fromNameDeterministicAndLeadingZeroSafe() {
        UUID dept000 = DeterministicUuidV5.fromName("qnu:department:000");
        UUID dept000Repeat = DeterministicUuidV5.fromName("qnu:department:000");
        UUID dept0 = DeterministicUuidV5.fromName("qnu:department:0");
        UUID dept105 = DeterministicUuidV5.fromName("qnu:department:105");
        UUID spec105 = DeterministicUuidV5.fromName("qnu:specialization:105");
        UUID intake = DeterministicUuidV5.fromName("qnu:intake-program:105DHCQK48");
        UUID orgClass = DeterministicUuidV5.fromName("qnu:class:K46_105_E");

        assertThat(dept000).isEqualTo(dept000Repeat);
        assertThat(dept000.version()).isEqualTo(5);
        assertThat(dept000.variant()).isEqualTo(2);
        assertThat(dept000).isNotEqualTo(dept0);
        assertThat(dept105).isNotEqualTo(spec105);
        assertThat(intake).isNotEqualTo(orgClass);
    }

    @Test
    @DisplayName("fromName and generate reject null or blank inputs")
    void rejectsInvalidArguments() {
        assertThatThrownBy(() -> DeterministicUuidV5.fromName(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DeterministicUuidV5.fromName("   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DeterministicUuidV5.generate(null, "qnu:department:105"))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("CatalogImportSupport normalizes NFC, strips [code] prefix, detects 6 formula triggers pre-trim, and strips Vietnamese accents")
    void catalogImportSupportHelpers() {
        String nfdDept = Normalizer.normalize("[105] Khoa Công nghệ thông tin", Normalizer.Form.NFD);
        String strippedDept = CatalogImportSupport.stripDepartmentPrefix(nfdDept);
        assertThat(strippedDept).isEqualTo("Khoa Công nghệ thông tin");
        assertThat(Normalizer.isNormalized(strippedDept, Normalizer.Form.NFC)).isTrue();
        assertThat(CatalogImportSupport.stripDepartmentPrefix("[999]   "))
                .isEmpty();

        assertThat(CatalogImportSupport.stripAccentsLower("Kỹ thuật cơ khí động lực"))
                .isEqualTo("ky thuat co khi dong luc");
        assertThat(CatalogImportSupport.stripAccentsLower("Kỹ thuật cơ khi động lực"))
                .isEqualTo("ky thuat co khi dong luc");

        List<String> headers = List.of("DepartmentCode", "DepartmentName", "Notes");
        assertThat(CatalogImportSupport.checkFormulaInjection(
                new ParsedRow(2, List.of("105", "Khoa CNTT", "\t=1+1")), headers, "105"))
                .extracting(ImportReport.ImportRowError::errorCode, ImportReport.ImportRowError::field)
                .containsExactly(ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED, "Notes");

        assertThat(CatalogImportSupport.checkFormulaInjection(
                new ParsedRow(3, List.of("105", "Khoa CNTT", "\rCMD")), headers, "105"))
                .extracting(ImportReport.ImportRowError::errorCode, ImportReport.ImportRowError::field)
                .containsExactly(ImportErrorCode.ROW_FORMULA_INJECTION_DETECTED, "Notes");

        assertThat(CatalogImportSupport.checkFormulaInjection(
                new ParsedRow(4, List.of("105", "Khoa Tài chính - Ngân hàng", "ok")), headers, "105"))
                .isNull();

        assertThat(CatalogImportSupport.parseBooleanStrict("TRUE")).isTrue();
        assertThat(CatalogImportSupport.parseBooleanStrict("false")).isFalse();
        assertThat(CatalogImportSupport.parseBooleanStrict("yes")).isNull();
        assertThat(CatalogImportSupport.parseIntakeNo("46")).isEqualTo((short) 46);
        assertThat(CatalogImportSupport.parseIntakeNo("39")).isNull();
        assertThat(CatalogImportSupport.parseStartYear("2025")).isEqualTo((short) 2025);
        assertThat(CatalogImportSupport.parseStartYear("2016")).isNull();
    }
}
