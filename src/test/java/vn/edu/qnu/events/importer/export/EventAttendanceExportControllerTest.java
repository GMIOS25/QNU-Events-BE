package vn.edu.qnu.events.importer.export;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.common.GlobalExceptionHandler;
import vn.edu.qnu.events.config.ClockConfiguration;
import vn.edu.qnu.events.config.SecurityConfiguration;
import vn.edu.qnu.events.importer.export.EventAttendanceExportService.ExportResult;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = EventAttendanceExportController.class, properties = {
        "app.cors.allowed-origins=http://localhost:5173",
        "app.security.jwt-secret=test-jwt-secret-key-must-be-at-least-32-bytes-long!",
        "springdoc.api-docs.enabled=false"
})
@Import({
        SecurityConfiguration.class,
        ClockConfiguration.class,
        GlobalExceptionHandler.class
})
class EventAttendanceExportControllerTest {

    private static final String URL = "/api/v1/events/{id}/export";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventAttendanceExportService exportService;

    @Test
    void anonymousCallerReceives401() throws Exception {
        mockMvc.perform(get(URL, UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        verifyNoInteractions(exportService);
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT"})
    void nonOwnerNonAdminRolesReceive403() throws Exception {
        mockMvc.perform(get(URL, UUID.randomUUID()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(exportService);
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void invalidPathUuidReturns400ValidationFailed() throws Exception {
        mockMvc.perform(get("/api/v1/events/not-a-uuid/export"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.id").exists());
        verifyNoInteractions(exportService);
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void forwardsFiltersAndReturnsCsvAttachmentWithSecurityHeaders() throws Exception {
        UUID eventId = UUID.randomUUID();
        String classId = UUID.randomUUID().toString();
        String departmentId = UUID.randomUUID().toString();
        byte[] payload = "\uFEFFSTT,MSSV\r\n1,0046510501\r\n".getBytes(StandardCharsets.UTF_8);

        when(exportService.exportEventAttendance(
                eventId, "csv", "REGISTERED", "ACCEPTED", "DYNAMIC_QR", classId, departmentId, "Ánh", "trace-export-1"
        )).thenReturn(new ExportResult(
                payload,
                "event-" + eventId + "-attendance.csv",
                ExportFormat.CSV.mediaType(),
                1L
        ));

        mockMvc.perform(get(URL, eventId)
                        .param("format", "csv")
                        .param("status", "REGISTERED")
                        .param("attendance", "ACCEPTED")
                        .param("method", "DYNAMIC_QR")
                        .param("classId", classId)
                        .param("departmentId", departmentId)
                        .param("q", "Ánh")
                        .header("X-Request-Id", "trace-export-1"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("private")))
                .andExpect(header().string(HttpHeaders.PRAGMA, "no-cache"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"event-" + eventId + "-attendance.csv\""))
                .andExpect(header().string(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT, "1"))
                .andExpect(content().contentType(ExportFormat.CSV.mediaType()))
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, payload.length))
                .andExpect(content().bytes(payload));

        verify(exportService).exportEventAttendance(
                eq(eventId), eq("csv"), eq("REGISTERED"), eq("ACCEPTED"), eq("DYNAMIC_QR"),
                eq(classId), eq(departmentId), eq("Ánh"), eq("trace-export-1")
        );
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void returnsXlsxAttachmentAndPropagatesServiceApiException() throws Exception {
        UUID eventId = UUID.randomUUID();
        byte[] xlsxBytes = new byte[]{0x50, 0x4B, 0x03, 0x04};
        when(exportService.exportEventAttendance(
                eventId, "xlsx", null, null, null, null, null, null, "trace-xlsx"
        )).thenReturn(new ExportResult(
                xlsxBytes,
                "event-" + eventId + "-attendance.xlsx",
                ExportFormat.XLSX.mediaType(),
                0L
        ));

        mockMvc.perform(get(URL, eventId)
                        .param("format", "xlsx")
                        .header("X-Request-Id", "trace-xlsx"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"event-" + eventId + "-attendance.xlsx\""))
                .andExpect(header().string(EventAttendanceExportController.HEADER_EXPORT_ROW_COUNT, "0"))
                .andExpect(content().contentType(ExportFormat.XLSX.mediaType()))
                .andExpect(content().bytes(xlsxBytes));

        UUID missingId = UUID.randomUUID();
        when(exportService.exportEventAttendance(
                missingId, null, null, null, null, null, null, null, "trace-404"
        )).thenThrow(new ApiException(ErrorCode.NOT_FOUND));

        mockMvc.perform(get(URL, missingId).header("X-Request-Id", "trace-404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }
}
