package vn.edu.qnu.events.importer;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springdoc.core.service.OperationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import vn.edu.qnu.events.common.ApiError;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.common.GlobalExceptionHandler;
import vn.edu.qnu.events.config.ClockConfiguration;
import vn.edu.qnu.events.config.SecurityConfiguration;
import vn.edu.qnu.events.importer.ImportReport.ImportRowError;
import vn.edu.qnu.events.importer.ImportReport.ImportRowWarning;
import vn.edu.qnu.events.importer.ImportReport.ImportSummary;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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

@WebMvcTest(controllers = StudentImportController.class, properties = {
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
class StudentImportControllerTest {

    private static final String IMPORT_URL = "/api/v1/admin/imports/students";
    private static final String TEMPLATE_URL = "/api/v1/admin/imports/students/template";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private StudentImportService studentImportService;

    @Test
    @DisplayName("Anonymous callers receive 401 UNAUTHENTICATED on import and template endpoints")
    void anonymousCallersRejectedWith401() throws Exception {
        MockMultipartFile file = sampleCsvFile();
        mockMvc.perform(multipart(IMPORT_URL).file(file))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        mockMvc.perform(post(IMPORT_URL).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        mockMvc.perform(get(TEMPLATE_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @WithMockUser(roles = {"STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "EVENT_OWNER"})
    @DisplayName("Non-admin roles receive 403 FORBIDDEN on import and template endpoints")
    void nonAdminRolesRejectedWith403() throws Exception {
        MockMultipartFile file = sampleCsvFile();
        mockMvc.perform(multipart(IMPORT_URL).file(file))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(post(IMPORT_URL).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get(TEMPLATE_URL))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("POST import forwards parameters and returns full ImportReport JSON structure")
    void importStudentsReturnsOkWithReportShape() throws Exception {
        ImportReport report = new ImportReport(
                "STUDENT",
                "students.csv",
                true,
                ImportMode.CREATE_ONLY,
                Instant.parse("2026-12-06T04:30:00Z"),
                145L,
                new ImportSummary(3, 2, 2, 0, 0, 1, 1),
                List.of(new ImportRowError(
                        3,
                        "465105009A",
                        "StudentID",
                        ImportErrorCode.ROW_INVALID_STUDENT_ID_FORMAT,
                        "465105009A",
                        "Mã sinh viên phải gồm đúng 10 chữ số."
                )),
                List.of(new ImportRowWarning(
                        4,
                        "4951010001",
                        "IntakeProgramId",
                        ImportErrorCode.WARN_MISSING_INTAKE_PROGRAM,
                        "",
                        "Chưa có chương trình đào tạo theo ngành/khóa tương ứng."
                ))
        );
        when(studentImportService.importStudents(any(), eq("CREATE_ONLY"), eq(true), eq(true), eq("trace-123")))
                .thenReturn(report);

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(sampleCsvFile())
                        .param("importMode", "CREATE_ONLY")
                        .param("dryRun", "true")
                        .param("allowClassTransfer", "true")
                        .header("X-Request-Id", "trace-123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value("STUDENT"))
                .andExpect(jsonPath("$.fileName").value("students.csv"))
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.importMode").value("CREATE_ONLY"))
                .andExpect(jsonPath("$.processedAt").value("2026-12-06T04:30:00Z"))
                .andExpect(jsonPath("$.durationMs").value(145))
                .andExpect(jsonPath("$.summary.totalRows").value(3))
                .andExpect(jsonPath("$.summary.validRows").value(2))
                .andExpect(jsonPath("$.summary.createdCount").value(2))
                .andExpect(jsonPath("$.summary.updatedCount").value(0))
                .andExpect(jsonPath("$.summary.unchangedCount").value(0))
                .andExpect(jsonPath("$.summary.errorCount").value(1))
                .andExpect(jsonPath("$.summary.warningCount").value(1))
                .andExpect(jsonPath("$.errors[0].rowNumber").value(3))
                .andExpect(jsonPath("$.errors[0].identifier").value("465105009A"))
                .andExpect(jsonPath("$.errors[0].field").value("StudentID"))
                .andExpect(jsonPath("$.errors[0].errorCode").value("ROW_INVALID_STUDENT_ID_FORMAT"))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value("465105009A"))
                .andExpect(jsonPath("$.warnings[0].rowNumber").value(4))
                .andExpect(jsonPath("$.warnings[0].warningCode").value("WARN_MISSING_INTAKE_PROGRAM"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("POST import defaults importMode=UPSERT, dryRun=false, allowClassTransfer=false")
    void importStudentsUsesDefaultParams() throws Exception {
        ImportReport emptyReport = new ImportReport(
                "STUDENT",
                "students.csv",
                false,
                ImportMode.UPSERT,
                Instant.parse("2026-12-06T04:30:00Z"),
                10L,
                new ImportSummary(1, 1, 1, 0, 0, 0, 0),
                List.of(),
                List.of()
        );
        when(studentImportService.importStudents(any(), eq("UPSERT"), eq(false), eq(false), any()))
                .thenReturn(emptyReport);

        mockMvc.perform(multipart(IMPORT_URL).file(sampleCsvFile()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importMode").value("UPSERT"))
                .andExpect(jsonPath("$.dryRun").value(false));

        verify(studentImportService).importStudents(any(), eq("UPSERT"), eq(false), eq(false), any());
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("Missing file part maps via FILE_EMPTY to 400 ApiError")
    void missingFileReturns400FileEmpty() throws Exception {
        when(studentImportService.importStudents(isNull(), eq("UPSERT"), eq(false), eq(false), any()))
                .thenThrow(new ImportFileException(ImportErrorCode.FILE_EMPTY));

        mockMvc.perform(multipart(IMPORT_URL).header("X-Request-Id", "missing-file-trace"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_EMPTY"))
                .andExpect(jsonPath("$.traceId").value("missing-file-trace"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @ParameterizedTest
    @EnumSource(ImportErrorCode.class)
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("All ImportFileException error codes map to their exact HTTP status and ApiError code")
    void importFileExceptionMapsToExpectedHttpStatus(ImportErrorCode errorCode) throws Exception {
        Map<String, Object> details = errorCode == ImportErrorCode.FILE_MISSING_REQUIRED_COLUMNS
                ? Map.of("missingColumns", List.of("StudentID", "ClassId/ClassStudentName"))
                : Map.of();

        when(studentImportService.importStudents(any(), any(), eq(false), eq(false), any()))
                .thenThrow(new ImportFileException(errorCode, errorCode.getDefaultMessage(), details));

        var result = mockMvc.perform(multipart(IMPORT_URL).file(sampleCsvFile()))
                .andExpect(status().is(errorCode.getHttpStatus().value()))
                .andExpect(jsonPath("$.code").value(errorCode.name()))
                .andExpect(jsonPath("$.message").value(errorCode.getDefaultMessage()))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty());

        if (errorCode == ImportErrorCode.FILE_MISSING_REQUIRED_COLUMNS) {
            result.andExpect(jsonPath("$.details.missingColumns[0]").value("StudentID"))
                    .andExpect(jsonPath("$.details.missingColumns[1]").value("ClassId/ClassStudentName"));
        }
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("MaxUploadSizeExceededException maps to 413 FILE_TOO_LARGE")
    void maxUploadSizeExceededMapsTo413FileTooLarge() throws Exception {
        when(studentImportService.importStudents(any(), any(), eq(false), eq(false), any()))
                .thenThrow(new MaxUploadSizeExceededException(10_485_760L));

        mockMvc.perform(multipart(IMPORT_URL).file(sampleCsvFile()))
                .andExpect(status().is(413))
                .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("Generic MultipartException maps to 400 VALIDATION_FAILED")
    void multipartExceptionMapsTo400ValidationFailed() throws Exception {
        when(studentImportService.importStudents(any(), any(), eq(false), eq(false), any()))
                .thenThrow(new MultipartException("Malformed multipart boundary"));

        mockMvc.perform(multipart(IMPORT_URL).file(sampleCsvFile()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("ApiException VALIDATION_FAILED (e.g. invalid importMode) falls through to GlobalExceptionHandler")
    void invalidImportModeMapsTo400ValidationFailed() throws Exception {
        when(studentImportService.importStudents(any(), eq("INVALID"), eq(false), eq(false), any()))
                .thenThrow(new ApiException(ErrorCode.VALIDATION_FAILED, "Giá trị importMode không hợp lệ: INVALID"));

        mockMvc.perform(multipart(IMPORT_URL)
                        .file(sampleCsvFile())
                        .param("importMode", "INVALID"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("MissingServletRequestPartException handler maps directly to 400 FILE_EMPTY")
    void missingServletRequestPartHandlerReturns400FileEmpty() {
        ImportExceptionHandler handler = new ImportExceptionHandler();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "part-missing-trace");

        ResponseEntity<ApiError> response = handler.handleMissingServletRequestPart(
                new MissingServletRequestPartException("file"),
                request
        );

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("FILE_EMPTY");
        assertThat(response.getBody().traceId()).isEqualTo("part-missing-trace");
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("GET /template defaults to CSV with UTF-8 content type and attachment header")
    void downloadCsvTemplateReturnsCsvHeadersAndBytes() throws Exception {
        byte[] csvBytes = "\uFEFFStudentID,StudentName\n".getBytes(StandardCharsets.UTF_8);
        when(studentImportService.generateTemplate("csv")).thenReturn(csvBytes);

        mockMvc.perform(get(TEMPLATE_URL))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"qnu-students-template.csv\""))
                .andExpect(content().contentType("text/csv;charset=UTF-8"))
                .andExpect(content().bytes(csvBytes));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("GET /template?format=XLSX returns XLSX media type and attachment header")
    void downloadXlsxTemplateReturnsXlsxHeadersAndBytes() throws Exception {
        byte[] xlsxBytes = new byte[]{0x50, 0x4B, 0x03, 0x04, 1, 2, 3};
        when(studentImportService.generateTemplate("XLSX")).thenReturn(xlsxBytes);

        mockMvc.perform(get(TEMPLATE_URL).param("format", "XLSX"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"qnu-students-template.xlsx\""))
                .andExpect(content().contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                )))
                .andExpect(content().bytes(xlsxBytes));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("GET /template with invalid format returns 400 VALIDATION_FAILED")
    void downloadTemplateInvalidFormatReturns400() throws Exception {
        when(studentImportService.generateTemplate("pdf"))
                .thenThrow(new ApiException(ErrorCode.VALIDATION_FAILED, "Định dạng mẫu không hợp lệ."));

        mockMvc.perform(get(TEMPLATE_URL).param("format", "pdf"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("POST import with application/json returns 415 FILE_UNSUPPORTED_MEDIA_TYPE")
    void nonMultipartJsonRequestReturns415() throws Exception {
        assertUnsupportedMediaTypeResponse(
                post(IMPORT_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .header("X-Request-Id", "json-415-trace"),
                "json-415-trace"
        );
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("POST import with text/plain returns 415 FILE_UNSUPPORTED_MEDIA_TYPE")
    void nonMultipartTextPlainRequestReturns415() throws Exception {
        assertUnsupportedMediaTypeResponse(
                post(IMPORT_URL)
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("StudentID,StudentName\n4651050001,Võ Hoài An\n")
                        .header("X-Request-Id", "text-415-trace"),
                "text-415-trace"
        );
    }

    @Test
    @WithMockUser(roles = "SYSTEM_ADMIN")
    @DisplayName("POST import without Content-Type header returns 415 FILE_UNSUPPORTED_MEDIA_TYPE")
    void missingContentTypeHeaderReturns415() throws Exception {
        assertUnsupportedMediaTypeResponse(
                post(IMPORT_URL).header("X-Request-Id", "missing-ct-415-trace"),
                "missing-ct-415-trace"
        );
    }

    @Test
    @DisplayName("Fallback non-multipart handler safely handles malformed, null, and valid Content-Type values")
    void rejectUnsupportedMediaTypeHandlesAllContentTypes() {
        StudentImportController controller = new StudentImportController(studentImportService);

        MockHttpServletRequest jsonRequest = new MockHttpServletRequest();
        jsonRequest.setContentType(MediaType.APPLICATION_JSON_VALUE);
        assertThatThrownBy(() -> controller.rejectUnsupportedMediaType(jsonRequest))
                .isInstanceOf(HttpMediaTypeNotSupportedException.class)
                .satisfies(ex -> {
                    HttpMediaTypeNotSupportedException mediaEx = (HttpMediaTypeNotSupportedException) ex;
                    assertThat(mediaEx.getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
                    assertThat(mediaEx.getSupportedMediaTypes()).containsExactly(MediaType.MULTIPART_FORM_DATA);
                });

        MockHttpServletRequest missingContentTypeRequest = new MockHttpServletRequest();
        assertThatThrownBy(() -> controller.rejectUnsupportedMediaType(missingContentTypeRequest))
                .isInstanceOf(HttpMediaTypeNotSupportedException.class)
                .hasMessage("Yêu cầu phải sử dụng định dạng multipart/form-data.")
                .satisfies(ex -> assertThat(((HttpMediaTypeNotSupportedException) ex).getContentType()).isNull());

        MockHttpServletRequest malformedContentTypeRequest = new MockHttpServletRequest();
        malformedContentTypeRequest.setContentType("not-a-valid-media-type");
        assertThatThrownBy(() -> controller.rejectUnsupportedMediaType(malformedContentTypeRequest))
                .isInstanceOf(HttpMediaTypeNotSupportedException.class)
                .hasMessage("Yêu cầu phải sử dụng định dạng multipart/form-data.")
                .satisfies(ex -> assertThat(((HttpMediaTypeNotSupportedException) ex).getContentType()).isNull());

        verifyNoInteractions(studentImportService);
    }

    @Test
    @DisplayName("Fallback POST mapping is @Hidden from OpenAPI while multipart import endpoint remains exposed")
    void fallbackMappingHiddenFromOpenApi() throws NoSuchMethodException {
        Method importMethod = StudentImportController.class.getDeclaredMethod(
                "importStudents",
                MultipartFile.class,
                String.class,
                boolean.class,
                boolean.class,
                HttpServletRequest.class
        );
        Method fallbackMethod = StudentImportController.class.getDeclaredMethod(
                "rejectUnsupportedMediaType",
                HttpServletRequest.class
        );

        OperationService operationService = new OperationService(null, null, null, null);
        assertThat(AnnotationUtils.findAnnotation(importMethod, Hidden.class)).isNull();
        assertThat(operationService.isHidden(importMethod)).isFalse();
        assertThat(AnnotationUtils.findAnnotation(fallbackMethod, Hidden.class)).isNotNull();
        assertThat(operationService.isHidden(fallbackMethod)).isTrue();

        PostMapping importMapping = AnnotationUtils.findAnnotation(importMethod, PostMapping.class);
        PostMapping fallbackMapping = AnnotationUtils.findAnnotation(fallbackMethod, PostMapping.class);
        assertThat(importMapping).isNotNull();
        assertThat(importMapping.consumes()).containsExactly(MediaType.MULTIPART_FORM_DATA_VALUE);
        assertThat(fallbackMapping).isNotNull();
        assertThat(fallbackMapping.consumes()).containsExactly("!" + MediaType.MULTIPART_FORM_DATA_VALUE);
    }

    private void assertUnsupportedMediaTypeResponse(
            MockHttpServletRequestBuilder requestBuilder,
            String expectedTraceId
    ) throws Exception {
        mockMvc.perform(requestBuilder)
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("FILE_UNSUPPORTED_MEDIA_TYPE"))
                .andExpect(jsonPath("$.message").value("Yêu cầu phải sử dụng định dạng multipart/form-data."))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());

        verifyNoInteractions(studentImportService);
    }

    private static MockMultipartFile sampleCsvFile() {
        return new MockMultipartFile(
                "file",
                "students.csv",
                "text/csv",
                "StudentID,StudentName,ClassStudentName\n4651050001,Võ Hoài An,K46CNTT\n".getBytes(StandardCharsets.UTF_8)
        );
    }
}
