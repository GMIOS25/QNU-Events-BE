package vn.edu.qnu.events.importer.export;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Read-only lookup endpoints supporting event attendance export filters and SYSTEM_ADMIN
 * event selection without modifying {@code EventService} role boundaries (UC027 / QE-63).
 */
@RestController
public class AdminAttendanceExportController {

    private final EventAttendanceExportService exportService;

    public AdminAttendanceExportController(EventAttendanceExportService exportService) {
        this.exportService = exportService;
    }

    @GetMapping("/api/v1/admin/exports/events")
    public Page<ExportableEventItem> listEvents(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @PageableDefault(size = EventAttendanceExportStore.DEFAULT_ADMIN_EVENTS_PAGE_SIZE) Pageable pageable
    ) {
        return exportService.listExportableEventsForAdmin(q, status, pageable);
    }

    @GetMapping("/api/v1/exports/departments")
    public List<ExportDepartmentOption> listDepartments() {
        return exportService.listDepartmentsForExport();
    }
}
