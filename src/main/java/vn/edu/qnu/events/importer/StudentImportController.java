package vn.edu.qnu.events.importer;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import vn.edu.qnu.events.common.GlobalExceptionHandler;

import java.util.Locale;

/**
 * SYSTEM_ADMIN REST endpoints for importing QNU student CSV/XLSX files (UC025 / QE-62 / QE-26)
 * and downloading import templates.
 */
@RestController
@RequestMapping("/api/v1/admin/imports/students")
public class StudentImportController {

    private static final MediaType CSV_MEDIA_TYPE = MediaType.parseMediaType("text/csv;charset=UTF-8");
    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    );

    private final StudentImportService studentImportService;

    public StudentImportController(StudentImportService studentImportService) {
        this.studentImportService = studentImportService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImportReport> importStudents(
            @RequestPart(value = "file", required = false) MultipartFile file,
            @RequestParam(defaultValue = "UPSERT") String importMode,
            @RequestParam(defaultValue = "false") boolean dryRun,
            @RequestParam(defaultValue = "false") boolean allowClassTransfer,
            HttpServletRequest request
    ) {
        String requestId = GlobalExceptionHandler.resolveTraceId(request);
        ImportReport report = studentImportService.importStudents(
                file,
                importMode,
                dryRun,
                allowClassTransfer,
                requestId
        );
        return ResponseEntity.ok(report);
    }

    @GetMapping("/template")
    public ResponseEntity<byte[]> downloadTemplate(@RequestParam(defaultValue = "csv") String format) {
        byte[] content = studentImportService.generateTemplate(format);
        String normalized = format == null ? "csv" : format.trim().toLowerCase(Locale.ROOT);
        boolean isXlsx = "xlsx".equals(normalized);
        String ext = isXlsx ? "xlsx" : "csv";
        MediaType mediaType = isXlsx ? XLSX_MEDIA_TYPE : CSV_MEDIA_TYPE;

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"qnu-students-template." + ext + "\"")
                .contentType(mediaType)
                .contentLength(content.length)
                .body(content);
    }
}
