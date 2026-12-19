package vn.edu.qnu.events.importer.export;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.common.GlobalExceptionHandler;
import vn.edu.qnu.events.importer.export.EventAttendanceExportService.ExportResult;

import java.util.UUID;

/**
 * REST endpoint for exporting filtered event attendance rosters as CSV (UTF-8 BOM) or XLSX (UC027 / QE-63).
 */
@RestController
@RequestMapping("/api/v1/events")
public class EventAttendanceExportController {

    public static final String HEADER_EXPORT_ROW_COUNT = "X-Export-Row-Count";

    private final EventAttendanceExportService exportService;

    public EventAttendanceExportController(EventAttendanceExportService exportService) {
        this.exportService = exportService;
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> exportAttendance(
            @PathVariable UUID id,
            @RequestParam(required = false) String format,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String attendance,
            @RequestParam(required = false) String method,
            @RequestParam(required = false) String classId,
            @RequestParam(required = false) String departmentId,
            @RequestParam(required = false) String q,
            HttpServletRequest request
    ) {
        String requestId = GlobalExceptionHandler.resolveTraceId(request);
        ExportResult result = exportService.exportEventAttendance(
                id,
                format,
                status,
                attendance,
                method,
                classId,
                departmentId,
                q,
                requestId
        );

        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(result.filename())
                .build();

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header(HEADER_EXPORT_ROW_COUNT, String.valueOf(result.rowCount()))
                .contentType(result.mediaType())
                .contentLength(result.content().length)
                .body(result.content());
    }
}
