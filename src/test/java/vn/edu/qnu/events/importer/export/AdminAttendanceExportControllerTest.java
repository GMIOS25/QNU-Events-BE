package vn.edu.qnu.events.importer.export;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.common.GlobalExceptionHandler;
import vn.edu.qnu.events.config.ClockConfiguration;
import vn.edu.qnu.events.config.SecurityConfiguration;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminAttendanceExportController.class, properties = {
        "app.cors.allowed-origins=http://localhost:5173",
        "app.security.jwt-secret=test-jwt-secret-key-must-be-at-least-32-bytes-long!",
        "springdoc.api-docs.enabled=false"
})
@Import({
        SecurityConfiguration.class,
        ClockConfiguration.class,
        GlobalExceptionHandler.class
})
class AdminAttendanceExportControllerTest {

    private static final String ADMIN_EVENTS_URL = "/api/v1/admin/exports/events";
    private static final String DEPARTMENTS_URL = "/api/v1/exports/departments";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventAttendanceExportService exportService;

    @Test
    void anonymousCallerReceives401OnBothEndpoints() throws Exception {
        mockMvc.perform(get(ADMIN_EVENTS_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(get(DEPARTMENTS_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        verifyNoInteractions(exportService);
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "EVENT_OWNER"})
    void nonAdminRolesReceive403OnAdminEventsLookup() throws Exception {
        mockMvc.perform(get(ADMIN_EVENTS_URL))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(exportService);
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT"})
    void nonOwnerNonAdminRolesReceive403OnDepartmentsLookup() throws Exception {
        mockMvc.perform(get(DEPARTMENTS_URL))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(exportService);
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void systemAdminForwardsFiltersToAdminEventsLookupAndPropagatesValidationError() throws Exception {
        UUID eventId = UUID.randomUUID();
        PageRequest expectedPage = PageRequest.of(1, 12);
        ExportableEventItem item = new ExportableEventItem(
                eventId,
                "Hội thảo QNU 2026",
                "PUBLISHED",
                Instant.parse("2026-12-20T02:00:00Z"),
                Instant.parse("2026-12-20T04:00:00Z"),
                "Hội trường A",
                "Hội thảo khoa học",
                5,
                120,
                45
        );
        when(exportService.listExportableEventsForAdmin("QNU", "PUBLISHED", expectedPage))
                .thenReturn(new PageImpl<>(List.of(item), expectedPage, 13));

        mockMvc.perform(get(ADMIN_EVENTS_URL)
                        .param("q", "QNU")
                        .param("status", "PUBLISHED")
                        .param("page", "1")
                        .param("size", "12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(13))
                .andExpect(jsonPath("$.content[0].id").value(eventId.toString()))
                .andExpect(jsonPath("$.content[0].title").value("Hội thảo QNU 2026"))
                .andExpect(jsonPath("$.content[0].status").value("PUBLISHED"));

        verify(exportService).listExportableEventsForAdmin("QNU", "PUBLISHED", expectedPage);

        when(exportService.listExportableEventsForAdmin(null, "BAD", PageRequest.of(0, 20)))
                .thenThrow(new ApiException(
                        ErrorCode.VALIDATION_FAILED,
                        "Tham số lọc sự kiện xuất báo cáo không hợp lệ.",
                        Map.of("fields", Map.of("status", "Trạng thái sự kiện phải là DRAFT, PUBLISHED hoặc CANCELLED."))
                ));

        mockMvc.perform(get(ADMIN_EVENTS_URL).param("status", "BAD"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.status").exists());
    }

    @Test
    @WithMockUser(roles = "EVENT_OWNER")
    void eventOwnerCanFetchExportDepartments() throws Exception {
        UUID deptId = UUID.randomUUID();
        when(exportService.listDepartmentsForExport()).thenReturn(List.of(
                new ExportDepartmentOption(deptId, "CNTT", "Khoa Công nghệ thông tin")
        ));

        mockMvc.perform(get(DEPARTMENTS_URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(deptId.toString()))
                .andExpect(jsonPath("$[0].code").value("CNTT"))
                .andExpect(jsonPath("$[0].name").value("Khoa Công nghệ thông tin"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    void systemAdminCanFetchExportDepartments() throws Exception {
        UUID deptId = UUID.randomUUID();
        when(exportService.listDepartmentsForExport()).thenReturn(List.of(
                new ExportDepartmentOption(deptId, "TOAN", "Khoa Toán - Thống kê")
        ));

        mockMvc.perform(get(DEPARTMENTS_URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("TOAN"));
    }
}
