package vn.edu.qnu.events.importer.export;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.importer.export.EventAttendanceExportStore.EventExportHeader;
import vn.edu.qnu.events.importer.export.EventAttendanceExportWriter.ExportSession;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Orchestrates scoped, filtered CSV/XLSX attendance exports and post-transaction audit logging (UC027 / QE-63).
 */
@Service
public class EventAttendanceExportService {

    public static final int DEFAULT_MAX_ROWS = 50_000;
    public static final String AUDIT_ACTION_EXPORT = "EVENT_EXPORT";
    public static final String AUDIT_ACTION_EXPORT_DENIED = "EVENT_EXPORT_DENIED";
    public static final String AUDIT_TARGET_TYPE_EVENT = "EVENT";

    private static final Logger log = LoggerFactory.getLogger(EventAttendanceExportService.class);

    public record ExportResult(
            byte[] content,
            String filename,
            MediaType mediaType,
            long rowCount
    ) {
    }

    private record StreamOutcome(
            boolean notFound,
            boolean denied,
            ExportSession session,
            EventAttendanceExportFilter filter,
            long rowCount
    ) {
        static StreamOutcome notFoundOutcome() {
            return new StreamOutcome(true, false, null, null, 0L);
        }

        static StreamOutcome deniedOutcome() {
            return new StreamOutcome(false, true, null, null, 0L);
        }

        static StreamOutcome ready(ExportSession session, EventAttendanceExportFilter filter, long rowCount) {
            return new StreamOutcome(false, false, session, filter, rowCount);
        }
    }

    private final EventAttendanceExportStore store;
    private final EventAttendanceExportWriter writer;
    private final AuditService auditService;
    private final TransactionTemplate readOnlyTx;
    private final int maxRows;

    public EventAttendanceExportService(
            EventAttendanceExportStore store,
            EventAttendanceExportWriter writer,
            AuditService auditService,
            PlatformTransactionManager transactionManager
    ) {
        this(store, writer, auditService, transactionManager, DEFAULT_MAX_ROWS);
    }

    @Autowired
    public EventAttendanceExportService(
            EventAttendanceExportStore store,
            EventAttendanceExportWriter writer,
            AuditService auditService,
            PlatformTransactionManager transactionManager,
            @Value("${app.export.max-rows:50000}") int maxRows
    ) {
        this.store = store;
        this.writer = writer;
        this.auditService = auditService;
        this.readOnlyTx = new TransactionTemplate(transactionManager);
        this.readOnlyTx.setReadOnly(true);
        this.maxRows = maxRows > 0 ? maxRows : DEFAULT_MAX_ROWS;
    }

    public ExportResult exportEventAttendance(
            UUID eventId,
            String formatRaw,
            String statusRaw,
            String attendanceRaw,
            String methodRaw,
            String classIdRaw,
            String departmentIdRaw,
            String qRaw,
            String requestId
    ) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.isSystemAdmin() && !currentUser.isEventOwner()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        StreamOutcome outcome = readOnlyTx.execute(txStatus -> {
            Optional<EventExportHeader> headerOpt = store.findEventHeader(eventId);
            if (headerOpt.isEmpty()) {
                return StreamOutcome.notFoundOutcome();
            }
            EventExportHeader header = headerOpt.get();
            // Scope check runs before filter validation so cross-owner callers cannot probe filters.
            if (!currentUser.isSystemAdmin() && !header.ownerId().equals(currentUser.userId())) {
                return StreamOutcome.deniedOutcome();
            }

            EventAttendanceExportFilter filter = EventAttendanceExportFilter.parseAndValidate(
                    formatRaw, statusRaw, attendanceRaw, methodRaw, classIdRaw, departmentIdRaw, qRaw
            );

            ExportSession session = writer.openSession(filter.format(), header);
            try {
                long[] rowNumber = {0L};
                long rowCount = store.streamRows(
                        eventId,
                        filter,
                        maxRows,
                        row -> session.writeRow(++rowNumber[0], row)
                );
                return StreamOutcome.ready(session, filter, rowCount);
            } catch (RuntimeException ex) {
                closeQuietly(session);
                throw ex;
            }
        });

        if (outcome == null || outcome.notFound()) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        if (outcome.denied()) {
            recordDeniedAuditSafely(currentUser.userId(), eventId, requestId);
            throw new ApiException(ErrorCode.NOT_FOUND);
        }

        byte[] content;
        try (ExportSession session = outcome.session()) {
            content = session.finish();
        }

        recordSuccessAuditSafely(currentUser, eventId, outcome.filter(), outcome.rowCount(), requestId);

        String filename = "event-" + eventId + "-attendance." + outcome.filter().format().extension();
        return new ExportResult(content, filename, outcome.filter().format().mediaType(), outcome.rowCount());
    }

    public Page<ExportableEventItem> listExportableEventsForAdmin(String qRaw, String statusRaw, Pageable pageable) {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.isSystemAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        Map<String, String> fieldErrors = new LinkedHashMap<>();
        String keyword = null;
        if (qRaw != null) {
            String trimmed = qRaw.trim();
            if (!trimmed.isEmpty()) {
                if (trimmed.length() > EventAttendanceExportFilter.MAX_KEYWORD_LENGTH) {
                    fieldErrors.put("q", "Từ khóa tìm kiếm tối đa 200 ký tự.");
                } else {
                    keyword = trimmed;
                }
            }
        }

        EventStatus status = null;
        if (statusRaw != null && !statusRaw.isBlank()) {
            try {
                status = EventStatus.valueOf(statusRaw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                fieldErrors.put("status", "Trạng thái sự kiện phải là DRAFT, PUBLISHED hoặc CANCELLED.");
            }
        }

        if (!fieldErrors.isEmpty()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Tham số lọc sự kiện xuất báo cáo không hợp lệ.",
                    Map.of("fields", Map.copyOf(fieldErrors))
            );
        }

        String finalKeyword = keyword;
        EventStatus finalStatus = status;
        return readOnlyTx.execute(txStatus -> store.findExportableEvents(finalKeyword, finalStatus, pageable));
    }

    public List<ExportDepartmentOption> listDepartmentsForExport() {
        CurrentUser currentUser = CurrentUserProvider.require();
        if (!currentUser.isSystemAdmin() && !currentUser.isEventOwner()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return readOnlyTx.execute(txStatus -> store.listDepartments());
    }

    private void recordDeniedAuditSafely(UUID actorId, UUID eventId, String requestId) {
        try {
            auditService.record(
                    actorId,
                    "EVENT_OWNER",
                    AUDIT_ACTION_EXPORT_DENIED,
                    AUDIT_TARGET_TYPE_EVENT,
                    eventId.toString(),
                    "DENIED",
                    "OUT_OF_SCOPE",
                    Map.of("reason", "NOT_EVENT_OWNER"),
                    requestId
            );
        } catch (RuntimeException ex) {
            log.error("Không thể ghi audit {} [actorId={}, eventId={}, requestId={}]: {}",
                    AUDIT_ACTION_EXPORT_DENIED, actorId, eventId, requestId, ex.getClass().getSimpleName());
        }
    }

    private void recordSuccessAuditSafely(
            CurrentUser currentUser,
            UUID eventId,
            EventAttendanceExportFilter filter,
            long rowCount,
            String requestId
    ) {
        String actorRole = currentUser.isSystemAdmin() ? "SYSTEM_ADMIN" : "EVENT_OWNER";
        try {
            auditService.record(
                    currentUser.userId(),
                    actorRole,
                    AUDIT_ACTION_EXPORT,
                    AUDIT_TARGET_TYPE_EVENT,
                    eventId.toString(),
                    "SUCCESS",
                    null,
                    Map.of(
                            "format", filter.format().name(),
                            "rowCount", rowCount,
                            "filters", filter.toAuditFilterMap()
                    ),
                    requestId
            );
        } catch (RuntimeException ex) {
            log.error("Không thể ghi audit {} [actorId={}, eventId={}, requestId={}]: {}",
                    AUDIT_ACTION_EXPORT, currentUser.userId(), eventId, requestId, ex.getClass().getSimpleName());
        }
    }

    private static void closeQuietly(ExportSession session) {
        if (session == null) {
            return;
        }
        try {
            session.close();
        } catch (RuntimeException ex) {
            log.warn("Không thể đóng ExportSession sau lỗi: {}", ex.getClass().getSimpleName());
        }
    }
}
