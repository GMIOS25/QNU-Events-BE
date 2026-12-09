package vn.edu.qnu.events.importer;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springdoc.core.service.OperationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.common.GlobalExceptionHandler;
import vn.edu.qnu.events.config.ClockConfiguration;
import vn.edu.qnu.events.config.SecurityConfiguration;
import vn.edu.qnu.events.importer.ImportReport.ImportSummary;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AcademicCatalogImportController.class, properties = {
        "app.cors.allowed-origins=http://localhost:5173",
        "app.security.jwt-secret=test-jwt-secret-key-must-be-at-least-32-bytes-long!",
        "springdoc.api-docs.enabled=false"
})
@Import({
        SecurityConfiguration.class,
        ClockConfiguration.class,
        GlobalExceptionHandler.class,
        ImportExceptionHandler.class
})
class AcademicCatalogImportControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AcademicCatalogImportService catalogImportService;

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/admin/imports/departments",
            "/api/v1/admin/imports/specializations",
            "/api/v1/admin/imports/intake-programs",
            "/api/v1/admin/imports/classes"
    })
    @DisplayName("Anonymous callers receive 401 UNAUTHENTICATED on all 8 catalog import & template routes")
    void anonymousRejectedWith401(String basePath) throws Exception {
        mockMvc.perform(multipart(basePath).file(sampleCsvFile()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(get(basePath + "/template"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/admin/imports/departments",
            "/api/v1/admin/imports/specializations",
            "/api/v1/admin/imports/intake-programs",
            "/api/v1/admin/imports/classes"
    })
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "EVENT_OWNER"})
    @DisplayName("Non-admin roles receive 403 FORBIDDEN on all 8 catalog import & template routes")
    void nonAdminRejectedWith403(String basePath) throws Exception {
        mockMvc.perform(multipart(basePath).file(sampleCsvFile()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get(basePath + "/template"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("All 4 catalog POST endpoints forward query params and return ImportReport JSON")
    void postEndpointsForwardParamsAndReturnReport() throws Exception {
        when(catalogImportService.importDepartments(any(), eq("CREATE_ONLY"), eq(true), eq("t-dept")))
                .thenReturn(sampleReport("DEPARTMENT", ImportMode.CREATE_ONLY, true));
        mockMvc.perform(multipart("/api/v1/admin/imports/departments")
                        .file(sampleCsvFile())
                        .param("importMode", "CREATE_ONLY")
                        .param("dryRun", "true")
                        .header("X-Request-Id", "t-dept"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("DEPARTMENT"))
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.importMode").value("CREATE_ONLY"));

        when(catalogImportService.importSpecializations(any(), eq("UPSERT"), eq(false), eq(true), eq("t-spec")))
                .thenReturn(sampleReport("SPECIALIZATION", ImportMode.UPSERT, false));
        mockMvc.perform(multipart("/api/v1/admin/imports/specializations")
                        .file(sampleCsvFile())
                        .param("allowHierarchyChange", "true")
                        .header("X-Request-Id", "t-spec"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("SPECIALIZATION"));

        when(catalogImportService.importIntakePrograms(any(), eq("SKIP_EXISTING"), eq(false), eq("t-intake")))
                .thenReturn(sampleReport("INTAKE_PROGRAM", ImportMode.SKIP_EXISTING, false));
        mockMvc.perform(multipart("/api/v1/admin/imports/intake-programs")
                        .file(sampleCsvFile())
                        .param("importMode", "SKIP_EXISTING")
                        .header("X-Request-Id", "t-intake"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("INTAKE_PROGRAM"));

        when(catalogImportService.importClasses(any(), eq("UPSERT"), eq(true), eq(true), eq("t-class")))
                .thenReturn(sampleReport("CLASS", ImportMode.UPSERT, true));
        mockMvc.perform(multipart("/api/v1/admin/imports/classes")
                        .file(sampleCsvFile())
                        .param("dryRun", "true")
                        .param("allowHierarchyChange", "true")
                        .header("X-Request-Id", "t-class"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("CLASS"));

        verify(catalogImportService).importDepartments(any(), eq("CREATE_ONLY"), eq(true), eq("t-dept"));
        verify(catalogImportService).importSpecializations(any(), eq("UPSERT"), eq(false), eq(true), eq("t-spec"));
        verify(catalogImportService).importIntakePrograms(any(), eq("SKIP_EXISTING"), eq(false), eq("t-intake"));
        verify(catalogImportService).importClasses(any(), eq("UPSERT"), eq(true), eq(true), eq("t-class"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/admin/imports/departments",
            "/api/v1/admin/imports/specializations",
            "/api/v1/admin/imports/intake-programs",
            "/api/v1/admin/imports/classes"
    })
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("Non-multipart POST requests return 415 FILE_UNSUPPORTED_MEDIA_TYPE")
    void nonMultipartReturns415(String basePath) throws Exception {
        mockMvc.perform(post(basePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .header("X-Request-Id", "trace-415"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("FILE_UNSUPPORTED_MEDIA_TYPE"))
                .andExpect(jsonPath("$.traceId").value("trace-415"));

        verifyNoInteractions(catalogImportService);
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("ImportFileException FILE_MISSING_REQUIRED_COLUMNS maps to 400 ApiError via ImportExceptionHandler")
    void importFileExceptionMapsViaAdvice() throws Exception {
        when(catalogImportService.importDepartments(any(), any(), eq(false), any()))
                .thenThrow(new ImportFileException(
                        ImportErrorCode.FILE_MISSING_REQUIRED_COLUMNS,
                        "Tệp thiếu cột bắt buộc: DepartmentName.",
                        Map.of("missingColumns", List.of("DepartmentName"))
                ));

        mockMvc.perform(multipart("/api/v1/admin/imports/departments").file(sampleCsvFile()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_MISSING_REQUIRED_COLUMNS"))
                .andExpect(jsonPath("$.details.missingColumns[0]").value("DepartmentName"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("Template endpoints return CSV/XLSX attachment responses and 400 VALIDATION_FAILED on bad format")
    void templateDownloadsAndInvalidFormat() throws Exception {
        byte[] csv = "\uFEFFDepartmentCode,DepartmentName\n".getBytes(StandardCharsets.UTF_8);
        when(catalogImportService.generateTemplate(CatalogEntityType.DEPARTMENT, "csv")).thenReturn(csv);
        mockMvc.perform(get("/api/v1/admin/imports/departments/template"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"qnu-departments-template.csv\""))
                .andExpect(content().contentType("text/csv;charset=UTF-8"))
                .andExpect(content().bytes(csv));

        byte[] xlsx = new byte[]{0x50, 0x4B, 0x03, 0x04};
        when(catalogImportService.generateTemplate(CatalogEntityType.CLASS, "xlsx")).thenReturn(xlsx);
        mockMvc.perform(get("/api/v1/admin/imports/classes/template").param("format", "xlsx"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"qnu-classes-template.xlsx\""))
                .andExpect(content().contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")))
                .andExpect(content().bytes(xlsx));

        when(catalogImportService.generateTemplate(CatalogEntityType.SPECIALIZATION, "pdf"))
                .thenThrow(new ApiException(ErrorCode.VALIDATION_FAILED, "Định dạng mẫu không hợp lệ."));
        mockMvc.perform(get("/api/v1/admin/imports/specializations/template").param("format", "pdf"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("All 4 non-multipart fallback handlers are @Hidden from OpenAPI")
    void fallbackHandlersAreHiddenFromOpenApi() throws NoSuchMethodException {
        OperationService operationService = new OperationService(null, null, null, null);
        for (String methodName : List.of(
                "rejectUnsupportedDepartmentMediaType",
                "rejectUnsupportedSpecializationMediaType",
                "rejectUnsupportedIntakeProgramMediaType",
                "rejectUnsupportedClassMediaType"
        )) {
            Method method = AcademicCatalogImportController.class.getDeclaredMethod(methodName, HttpServletRequest.class);
            assertThat(AnnotationUtils.findAnnotation(method, Hidden.class)).isNotNull();
            assertThat(operationService.isHidden(method)).isTrue();
            PostMapping mapping = AnnotationUtils.findAnnotation(method, PostMapping.class);
            assertThat(mapping).isNotNull();
            assertThat(mapping.consumes()).containsExactly("!" + MediaType.MULTIPART_FORM_DATA_VALUE);
        }
    }

    private static ImportReport sampleReport(String entityType, ImportMode mode, boolean dryRun) {
        return new ImportReport(
                entityType,
                "catalog.csv",
                dryRun,
                mode,
                Instant.parse("2026-12-06T08:00:00Z"),
                12L,
                new ImportSummary(1, 1, 1, 0, 0, 0, 0),
                List.of(),
                List.of()
        );
    }

    private static MockMultipartFile sampleCsvFile() {
        return new MockMultipartFile(
                "file",
                "catalog.csv",
                "text/csv",
                "DepartmentCode,DepartmentName\n105,Khoa CNTT\n".getBytes(StandardCharsets.UTF_8)
        );
    }
}
