package vn.edu.qnu.events.importer.export;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.event.EventStatus;
import vn.edu.qnu.events.importer.export.EventAttendanceExportService.ExportResult;
import vn.edu.qnu.events.importer.export.EventAttendanceExportStore.EventExportHeader;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EventAttendanceExportServiceTest {

    private final EventAttendanceExportStore store = mock(EventAttendanceExportStore.class);
    private final EventAttendanceExportWriter writer = new EventAttendanceExportWriter();
    private final AuditService auditService = mock(AuditService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private EventAttendanceExportService service(int maxRows) {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new EventAttendanceExportService(store, writer, auditService, transactionManager, maxRows);
    }

    private static void authenticate(UUID userId, String... roles) {
        List<String> roleList = List.of(roles);
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "HS256")
                .subject(userId.toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("roles", roleList)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        List<SimpleGrantedAuthority> authorities = roleList.stream()
                .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, authorities));
    }

    @Test
    void rejectsNonOwnerAndNonAdminRolesWith403BeforeTouchingStore() {
        UUID userId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        EventAttendanceExportService exportService = service(50_000);

        for (String role : List.of("STUDENT", "CLASS_REPRESENTATIVE", "CVHT")) {
            authenticate(userId, role);
            assertThatThrownBy(() -> exportService.exportEventAttendance(
                    eventId, "csv", null, null, null, null, null, null, "req-1"))
                    .isInstanceOf(ApiException.class)
                    .extracting(ex -> ((ApiException) ex).getErrorCode())
                    .isEqualTo(ErrorCode.FORBIDDEN);
        }

        verifyNoInteractions(store, auditService);
    }

    @Test
    void returnsNotFoundWhenEventDoesNotExist() {
        UUID ownerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        authenticate(ownerId, "EVENT_OWNER");
        when(store.findEventHeader(eventId)).thenReturn(Optional.empty());

        EventAttendanceExportService exportService = service(50_000);

        assertThatThrownBy(() -> exportService.exportEventAttendance(
                eventId, "csv", null, null, null, null, null, null, "req-missing"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);

        verifyNoInteractions(auditService);
    }

    @Test
    void foreignOwnerReceives404AndRecordsDeniedAuditEvenWhenFiltersAreInvalid() {
        UUID callerOwnerId = UUID.randomUUID();
        UUID realOwnerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        authenticate(callerOwnerId, "EVENT_OWNER");
        when(store.findEventHeader(eventId)).thenReturn(Optional.of(
                new EventExportHeader(eventId, realOwnerId, "Sự kiện mật", "PUBLISHED", "WORKSHOP", 5)
        ));

        EventAttendanceExportService exportService = service(50_000);

        assertThatThrownBy(() -> exportService.exportEventAttendance(
                eventId, "invalid-format", "BAD", null, null, null, null, null, "req-denied"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);

        verify(store, never()).streamRows(any(), any(), anyInt(), any());
        verify(auditService).record(
                eq(callerOwnerId),
                eq("EVENT_OWNER"),
                eq(EventAttendanceExportService.AUDIT_ACTION_EXPORT_DENIED),
                eq(EventAttendanceExportService.AUDIT_TARGET_TYPE_EVENT),
                eq(eventId.toString()),
                eq("DENIED"),
                eq("OUT_OF_SCOPE"),
                eq(Map.of("reason", "NOT_EVENT_OWNER")),
                eq("req-denied")
        );
    }

    @Test
    void systemAdminCanExportAnyEventAndRecordsAdminAudit() {
        UUID adminId = UUID.randomUUID();
        UUID otherOwnerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        authenticate(adminId, "SYSTEM_ADMIN");

        when(store.findEventHeader(eventId)).thenReturn(Optional.of(
                new EventExportHeader(eventId, otherOwnerId, "Hội thảo QNU", "PUBLISHED", "SCIENCE_SEMINAR", 5)
        ));
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            var consumer = (java.util.function.Consumer<EventAttendanceExportRow>) inv.getArgument(3);
            consumer.accept(new EventAttendanceExportRow(
                    "0046510501", "Nguyễn Văn An", "K46_CNTT", "CNTT 46", "Khoa CNTT",
                    "REGISTERED", Instant.parse("2026-12-10T01:00:00Z"),
                    "ACCEPTED", "DYNAMIC_QR", Instant.parse("2026-12-18T02:00:00Z")
            ));
            return 1L;
        }).when(store).streamRows(eq(eventId), any(), eq(50_000), any());

        EventAttendanceExportService exportService = service(50_000);
        ExportResult result = exportService.exportEventAttendance(
                eventId, "xlsx", "REGISTERED", "ACCEPTED", null, null, null, "An", "req-admin");

        assertThat(result.filename()).isEqualTo("event-" + eventId + "-attendance.xlsx");
        assertThat(result.mediaType()).isEqualTo(ExportFormat.XLSX.mediaType());
        assertThat(result.rowCount()).isEqualTo(1L);
        assertThat(result.content()).isNotEmpty();

        verify(auditService).record(
                eq(adminId),
                eq("SYSTEM_ADMIN"),
                eq(EventAttendanceExportService.AUDIT_ACTION_EXPORT),
                eq(EventAttendanceExportService.AUDIT_TARGET_TYPE_EVENT),
                eq(eventId.toString()),
                eq("SUCCESS"),
                isNull(),
                eq(Map.of(
                        "format", "XLSX",
                        "rowCount", 1L,
                        "filters", Map.of(
                                "status", "REGISTERED",
                                "attendance", "ACCEPTED",
                                "hasKeyword", true
                        )
                )),
                eq("req-admin")
        );
    }

    @Test
    void auditFailureDoesNotBreakSuccessfulOrDeniedResponse() {
        UUID ownerId = UUID.randomUUID();
        UUID otherOwnerId = UUID.randomUUID();
        UUID ownEventId = UUID.randomUUID();
        UUID foreignEventId = UUID.randomUUID();
        authenticate(ownerId, "EVENT_OWNER");

        when(store.findEventHeader(ownEventId)).thenReturn(Optional.of(
                new EventExportHeader(ownEventId, ownerId, "Sự kiện của tôi", "PUBLISHED", "WORKSHOP", 5)
        ));
        when(store.streamRows(eq(ownEventId), any(), eq(50_000), any())).thenReturn(0L);
        when(store.findEventHeader(foreignEventId)).thenReturn(Optional.of(
                new EventExportHeader(foreignEventId, otherOwnerId, "Sự kiện khác", "PUBLISHED", "WORKSHOP", 5)
        ));

        doThrow(new RuntimeException("audit down")).when(auditService)
                .record(any(), any(), any(), any(), any(), any(), any(), any(), any());

        EventAttendanceExportService exportService = service(50_000);

        ExportResult result = exportService.exportEventAttendance(
                ownEventId, "csv", null, null, null, null, null, null, "req-ok");
        assertThat(result.rowCount()).isZero();
        assertThat(result.content()).isNotEmpty();

        assertThatThrownBy(() -> exportService.exportEventAttendance(
                foreignEventId, "csv", null, null, null, null, null, null, "req-deny"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    void closesExportSessionAndSkipsSuccessAuditWhenStreamExceedsMaxRows() {
        UUID ownerId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        ownerId.toString(),
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_EVENT_OWNER"))
                )
        );
        when(store.findEventHeader(eventId)).thenReturn(Optional.of(
                new EventExportHeader(eventId, ownerId, "Sự kiện lớn", "PUBLISHED", "WORKSHOP", 5)
        ));

        EventAttendanceExportWriter mockWriter = mock(EventAttendanceExportWriter.class);
        EventAttendanceExportWriter.ExportSession mockSession = mock(EventAttendanceExportWriter.ExportSession.class);
        when(mockWriter.openSession(eq(ExportFormat.XLSX), any())).thenReturn(mockSession);
        when(store.streamRows(eq(eventId), any(), eq(10), any()))
                .thenThrow(new ApiException(ErrorCode.VALIDATION_FAILED, "Vượt giới hạn"));
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        EventAttendanceExportService exportService =
                new EventAttendanceExportService(store, mockWriter, auditService, transactionManager, 10);

        assertThatThrownBy(() -> exportService.exportEventAttendance(
                eventId, "xlsx", null, null, null, null, null, null, "req-max"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        verify(mockSession).close();
        verifyNoInteractions(auditService);
    }

    @Test
    void listExportableEventsForAdminEnforcesSystemAdminRoleAndValidatesFilters() {
        UUID userId = UUID.randomUUID();
        EventAttendanceExportService exportService = service(50_000);

        for (String role : List.of("STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "EVENT_OWNER")) {
            authenticate(userId, role);
            assertThatThrownBy(() -> exportService.listExportableEventsForAdmin(null, null, PageRequest.of(0, 20)))
                    .isInstanceOf(ApiException.class)
                    .extracting(ex -> ((ApiException) ex).getErrorCode())
                    .isEqualTo(ErrorCode.FORBIDDEN);
        }
        verifyNoInteractions(store);

        authenticate(userId, "SYSTEM_ADMIN");
        String overlong = "a".repeat(EventAttendanceExportFilter.MAX_KEYWORD_LENGTH + 1);
        assertThatThrownBy(() -> exportService.listExportableEventsForAdmin(overlong, "INVALID", PageRequest.of(0, 20)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    @SuppressWarnings("unchecked")
                    Map<String, String> fields = (Map<String, String>) apiEx.getDetails().get("fields");
                    assertThat(fields).containsOnlyKeys("q", "status");
                });
        verifyNoInteractions(store);

        PageRequest pageable = PageRequest.of(1, 10);
        ExportableEventItem sample = new ExportableEventItem(
                UUID.randomUUID(), "Hội thảo QNU", "PUBLISHED",
                Instant.parse("2026-12-20T02:00:00Z"), Instant.parse("2026-12-20T04:00:00Z"),
                "Hội trường A", "Hội thảo khoa học", 5, 100, 42
        );
        when(store.findExportableEvents("QNU", EventStatus.PUBLISHED, pageable))
                .thenReturn(new PageImpl<>(List.of(sample), pageable, 11));

        Page<ExportableEventItem> result = exportService.listExportableEventsForAdmin("  QNU  ", "published", pageable);
        assertThat(result.getContent()).containsExactly(sample);
        assertThat(result.getTotalElements()).isEqualTo(11L);
        verify(store).findExportableEvents("QNU", EventStatus.PUBLISHED, pageable);
    }

    @Test
    void listDepartmentsForExportAllowsOwnerAndAdminAndRejectsOtherRoles() {
        UUID userId = UUID.randomUUID();
        EventAttendanceExportService exportService = service(50_000);

        for (String role : List.of("STUDENT", "CLASS_REPRESENTATIVE", "CVHT")) {
            authenticate(userId, role);
            assertThatThrownBy(exportService::listDepartmentsForExport)
                    .isInstanceOf(ApiException.class)
                    .extracting(ex -> ((ApiException) ex).getErrorCode())
                    .isEqualTo(ErrorCode.FORBIDDEN);
        }
        verifyNoInteractions(store);

        List<ExportDepartmentOption> departments = List.of(
                new ExportDepartmentOption(UUID.randomUUID(), "CNTT", "Khoa Công nghệ thông tin")
        );
        when(store.listDepartments()).thenReturn(departments);

        authenticate(userId, "EVENT_OWNER");
        assertThat(exportService.listDepartmentsForExport()).isEqualTo(departments);

        authenticate(userId, "SYSTEM_ADMIN");
        assertThat(exportService.listDepartmentsForExport()).isEqualTo(departments);
    }
}
