package vn.edu.qnu.events.importer.export;

import org.junit.jupiter.api.Test;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.importer.export.EventAttendanceExportFilter.AttendanceMethodFilter;
import vn.edu.qnu.events.importer.export.EventAttendanceExportFilter.AttendanceStatusFilter;
import vn.edu.qnu.events.registration.RegistrationStatus;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventAttendanceExportFilterTest {

    @Test
    void defaultsToCsvWhenAllParamsOmitted() {
        EventAttendanceExportFilter filter = EventAttendanceExportFilter.parseAndValidate(
                null, null, null, null, null, null, null
        );

        assertThat(filter.format()).isEqualTo(ExportFormat.CSV);
        assertThat(filter.status()).isNull();
        assertThat(filter.attendance()).isNull();
        assertThat(filter.method()).isNull();
        assertThat(filter.classId()).isNull();
        assertThat(filter.departmentId()).isNull();
        assertThat(filter.keyword()).isNull();
        assertThat(filter.toAuditFilterMap()).isEmpty();
    }

    @Test
    void parsesValidFiltersCaseInsensitivelyAndNormalizesBlanks() {
        UUID classId = UUID.randomUUID();
        UUID departmentId = UUID.randomUUID();

        EventAttendanceExportFilter full = EventAttendanceExportFilter.parseAndValidate(
                " xlsx ",
                "registered",
                "accepted",
                "dynamic_qr",
                " " + classId + " ",
                departmentId.toString(),
                "  Nguyễn Văn Ánh  "
        );

        assertThat(full.format()).isEqualTo(ExportFormat.XLSX);
        assertThat(full.status()).isEqualTo(RegistrationStatus.REGISTERED);
        assertThat(full.attendance()).isEqualTo(AttendanceStatusFilter.ACCEPTED);
        assertThat(full.method()).isEqualTo(AttendanceMethodFilter.DYNAMIC_QR);
        assertThat(full.classId()).isEqualTo(classId);
        assertThat(full.departmentId()).isEqualTo(departmentId);
        assertThat(full.keyword()).isEqualTo("Nguyễn Văn Ánh");

        Map<String, Object> auditMap = full.toAuditFilterMap();
        assertThat(auditMap)
                .containsEntry("status", "REGISTERED")
                .containsEntry("attendance", "ACCEPTED")
                .containsEntry("method", "DYNAMIC_QR")
                .containsEntry("classId", classId.toString())
                .containsEntry("departmentId", departmentId.toString())
                .containsEntry("hasKeyword", true)
                .doesNotContainValue("Nguyễn Văn Ánh");

        EventAttendanceExportFilter blankOptional = EventAttendanceExportFilter.parseAndValidate(
                "csv", "   ", "", " ", "", "  ", "   "
        );
        assertThat(blankOptional.format()).isEqualTo(ExportFormat.CSV);
        assertThat(blankOptional.status()).isNull();
        assertThat(blankOptional.attendance()).isNull();
        assertThat(blankOptional.method()).isNull();
        assertThat(blankOptional.classId()).isNull();
        assertThat(blankOptional.departmentId()).isNull();
        assertThat(blankOptional.keyword()).isNull();
    }

    @Test
    void aggregatesAllInvalidFieldsIntoValidationFailedDetails() {
        String tooLongKeyword = "a".repeat(EventAttendanceExportFilter.MAX_KEYWORD_LENGTH + 1);

        assertThatThrownBy(() -> EventAttendanceExportFilter.parseAndValidate(
                "pdf",
                "UNKNOWN_STATUS",
                "UNKNOWN_ATTENDANCE",
                "UNKNOWN_METHOD",
                "not-a-uuid",
                "also-not-uuid",
                tooLongKeyword
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    @SuppressWarnings("unchecked")
                    Map<String, String> fields = (Map<String, String>) apiEx.getDetails().get("fields");
                    assertThat(fields).containsKeys(
                            "format", "status", "attendance", "method", "classId", "departmentId", "q"
                    );
                });
    }

    @Test
    void rejectsBlankFormatAndAcceptsMaxLengthKeyword() {
        String exact200 = "b".repeat(EventAttendanceExportFilter.MAX_KEYWORD_LENGTH);
        EventAttendanceExportFilter ok = EventAttendanceExportFilter.parseAndValidate(
                "CSV", null, null, null, null, null, exact200
        );
        assertThat(ok.keyword()).hasSize(200);

        assertThatThrownBy(() -> EventAttendanceExportFilter.parseAndValidate(
                "   ", null, null, null, null, null, null
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    @SuppressWarnings("unchecked")
                    Map<String, String> fields = (Map<String, String>) apiEx.getDetails().get("fields");
                    assertThat(fields).containsOnlyKeys("format");
                });
    }
}
