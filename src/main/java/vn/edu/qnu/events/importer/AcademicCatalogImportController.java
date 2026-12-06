package vn.edu.qnu.events.importer;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import vn.edu.qnu.events.common.GlobalExceptionHandler;

import java.util.List;
import java.util.Locale;

/**
 * SYSTEM_ADMIN REST endpoints for importing QNU academic catalogs (UC026 / QE-104:
 * Departments, Specializations, IntakePrograms, Classes) and downloading CSV/XLSX templates.
 */
@RestController
@RequestMapping("/api/v1/admin/imports")
public class AcademicCatalogImportController {

    private static final MediaType CSV_MEDIA_TYPE = MediaType.parseMediaType("text/csv;charset=UTF-8");
    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    );

    private final AcademicCatalogImportService catalogImportService;

    public AcademicCatalogImportController(AcademicCatalogImportService catalogImportService) {
        this.catalogImportService = catalogImportService;
    }

    @PostMapping(path = "/departments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImportReport> importDepartments(
            @RequestPart(value = "file", required = false) MultipartFile file,
            @RequestParam(defaultValue = "UPSERT") String importMode,
            @RequestParam(defaultValue = "false") boolean dryRun,
            HttpServletRequest request
    ) {
        String requestId = GlobalExceptionHandler.resolveTraceId(request);
        return ResponseEntity.ok(catalogImportService.importDepartments(file, importMode, dryRun, requestId));
    }

    @Hidden
    @PostMapping(path = "/departments", consumes = "!" + MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> rejectUnsupportedDepartmentMediaType(HttpServletRequest request)
            throws HttpMediaTypeNotSupportedException {
        throw unsupportedMediaTypeException(request);
    }

    @GetMapping("/departments/template")
    public ResponseEntity<byte[]> downloadDepartmentTemplate(@RequestParam(defaultValue = "csv") String format) {
        return buildTemplateResponse(CatalogEntityType.DEPARTMENT, format);
    }

    @PostMapping(path = "/specializations", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImportReport> importSpecializations(
            @RequestPart(value = "file", required = false) MultipartFile file,
            @RequestParam(defaultValue = "UPSERT") String importMode,
            @RequestParam(defaultValue = "false") boolean dryRun,
            @RequestParam(defaultValue = "false") boolean allowHierarchyChange,
            HttpServletRequest request
    ) {
        String requestId = GlobalExceptionHandler.resolveTraceId(request);
        return ResponseEntity.ok(
                catalogImportService.importSpecializations(file, importMode, dryRun, allowHierarchyChange, requestId)
        );
    }

    @Hidden
    @PostMapping(path = "/specializations", consumes = "!" + MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> rejectUnsupportedSpecializationMediaType(HttpServletRequest request)
            throws HttpMediaTypeNotSupportedException {
        throw unsupportedMediaTypeException(request);
    }

    @GetMapping("/specializations/template")
    public ResponseEntity<byte[]> downloadSpecializationTemplate(@RequestParam(defaultValue = "csv") String format) {
        return buildTemplateResponse(CatalogEntityType.SPECIALIZATION, format);
    }

    @PostMapping(path = "/intake-programs", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImportReport> importIntakePrograms(
            @RequestPart(value = "file", required = false) MultipartFile file,
            @RequestParam(defaultValue = "UPSERT") String importMode,
            @RequestParam(defaultValue = "false") boolean dryRun,
            HttpServletRequest request
    ) {
        String requestId = GlobalExceptionHandler.resolveTraceId(request);
        return ResponseEntity.ok(catalogImportService.importIntakePrograms(file, importMode, dryRun, requestId));
    }

    @Hidden
    @PostMapping(path = "/intake-programs", consumes = "!" + MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> rejectUnsupportedIntakeProgramMediaType(HttpServletRequest request)
            throws HttpMediaTypeNotSupportedException {
        throw unsupportedMediaTypeException(request);
    }

    @GetMapping("/intake-programs/template")
    public ResponseEntity<byte[]> downloadIntakeProgramTemplate(@RequestParam(defaultValue = "csv") String format) {
        return buildTemplateResponse(CatalogEntityType.INTAKE_PROGRAM, format);
    }

    @PostMapping(path = "/classes", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImportReport> importClasses(
            @RequestPart(value = "file", required = false) MultipartFile file,
            @RequestParam(defaultValue = "UPSERT") String importMode,
            @RequestParam(defaultValue = "false") boolean dryRun,
            @RequestParam(defaultValue = "false") boolean allowHierarchyChange,
            HttpServletRequest request
    ) {
        String requestId = GlobalExceptionHandler.resolveTraceId(request);
        return ResponseEntity.ok(
                catalogImportService.importClasses(file, importMode, dryRun, allowHierarchyChange, requestId)
        );
    }

    @Hidden
    @PostMapping(path = "/classes", consumes = "!" + MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> rejectUnsupportedClassMediaType(HttpServletRequest request)
            throws HttpMediaTypeNotSupportedException {
        throw unsupportedMediaTypeException(request);
    }

    @GetMapping("/classes/template")
    public ResponseEntity<byte[]> downloadClassTemplate(@RequestParam(defaultValue = "csv") String format) {
        return buildTemplateResponse(CatalogEntityType.CLASS, format);
    }

    private ResponseEntity<byte[]> buildTemplateResponse(CatalogEntityType entityType, String format) {
        byte[] content = catalogImportService.generateTemplate(entityType, format);
        String normalized = format == null ? "csv" : format.trim().toLowerCase(Locale.ROOT);
        boolean isXlsx = "xlsx".equals(normalized);
        String ext = isXlsx ? "xlsx" : "csv";
        MediaType mediaType = isXlsx ? XLSX_MEDIA_TYPE : CSV_MEDIA_TYPE;

        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + entityType.getTemplateFilePrefix() + "." + ext + "\""
                )
                .contentType(mediaType)
                .contentLength(content.length)
                .body(content);
    }

    private static HttpMediaTypeNotSupportedException unsupportedMediaTypeException(HttpServletRequest request) {
        MediaType parsedContentType = parseContentType(request != null ? request.getContentType() : null);
        if (parsedContentType == null) {
            return new HttpMediaTypeNotSupportedException("Yêu cầu phải sử dụng định dạng multipart/form-data.");
        }
        return new HttpMediaTypeNotSupportedException(parsedContentType, List.of(MediaType.MULTIPART_FORM_DATA));
    }

    private static MediaType parseContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return null;
        }
        try {
            return MediaType.parseMediaType(contentType);
        } catch (InvalidMediaTypeException ignored) {
            return null;
        }
    }
}
