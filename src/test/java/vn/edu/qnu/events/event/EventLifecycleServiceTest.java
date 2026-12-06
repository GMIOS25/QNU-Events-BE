package vn.edu.qnu.events.event;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.outbox.OutboxPublisher;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EventLifecycleServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");
    private static final UUID OWNER_ID = UUID.randomUUID();
    private static final String REASON = "Trời mưa lớn, sự kiện được dời sang tuần sau.";

    private EventRepository eventRepository;
    private EventService eventService;
    private OutboxPublisher outboxPublisher;
    private AuditService auditService;
    private final List<String> txEvents = new ArrayList<>();
    private EventLifecycleService service;

    @BeforeEach
    void setUp() {
        eventRepository = mock(EventRepository.class);
        eventService = mock(EventService.class);
        outboxPublisher = mock(OutboxPublisher.class);
        auditService = mock(AuditService.class);
        JdbcClient jdbcClient = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
        when(jdbcClient.sql(anyString()).param(anyString(), any()).query(UUID.class).list()).thenReturn(List.of());

        PlatformTransactionManager recordingTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                txEvents.add("TX_BEGIN");
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
                txEvents.add(status.isRollbackOnly() ? "TX_ROLLBACK" : "TX_COMMIT");
            }

            @Override
            public void rollback(TransactionStatus status) {
                txEvents.add("TX_ROLLBACK");
            }
        };

        service = new EventLifecycleService(eventRepository, eventService, outboxPublisher, auditService,
                jdbcClient, recordingTxManager, Clock.fixed(NOW, ZoneOffset.UTC));
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(invocation -> invocation.getArgument(0));
        authenticate(OWNER_ID);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Lỗi ghi audit sau khi giao dịch đổi trạng thái đã commit không làm request trả 500")
    void stateChangeSurvivesAuditFailureAfterCommit() {
        Event event = publishedEvent();
        when(eventRepository.findById(event.getId())).thenReturn(Optional.of(event));
        EventDetail detail = mock(EventDetail.class);
        when(eventService.toDetail(any(Event.class), isNull(), any())).thenReturn(detail);
        auditServiceFails();

        EventDetail returned = service.updateState(event.getId(), EventStateAction.CLOSE_REG);

        assertThat(returned).isSameAs(detail);
        assertThat(event.isRegistrationClosedEarly()).isTrue();
        assertThat(txEvents).containsExactly("TX_BEGIN", "TX_COMMIT");
    }

    @Test
    @DisplayName("Lỗi ghi audit sau khi giao dịch hủy đã commit không làm request trả 500")
    void cancelSurvivesAuditFailureAfterCommit() {
        Event event = publishedEvent();
        when(eventRepository.findById(event.getId())).thenReturn(Optional.of(event));
        EventDetail detail = mock(EventDetail.class);
        when(eventService.toDetail(any(Event.class), isNull(), any())).thenReturn(detail);
        auditServiceFails();

        EventDetail returned = service.cancel(event.getId(), REASON);

        assertThat(returned).isSameAs(detail);
        assertThat(event.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(event.getCancelReason()).isEqualTo(REASON);
        assertThat(txEvents).containsExactly("TX_BEGIN", "TX_COMMIT");
    }

    @Test
    @DisplayName("Người không phải chủ sự kiện nhận 403 trước khi lý do hủy được kiểm tra")
    void nonOwnerIsRejectedBeforeTheReasonIsValidated() {
        Event event = publishedEvent();
        event.setOwnerId(UUID.randomUUID());
        when(eventRepository.findById(event.getId())).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> service.cancel(event.getId(), "ngắn"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(txEvents).isEmpty();
        verifyNoInteractions(auditService, outboxPublisher);
    }

    @Test
    @DisplayName("Hủy sự kiện không tồn tại nhận 404 trước khi lý do hủy được kiểm tra")
    void missingEventIsRejectedBeforeTheReasonIsValidated() {
        UUID unknownEventId = UUID.randomUUID();
        when(eventRepository.findById(unknownEventId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel(unknownEventId, "ngắn"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(txEvents).isEmpty();
    }

    private void auditServiceFails() {
        doThrow(new IllegalStateException("audit unavailable"))
                .when(auditService).record(any(), any(), any(), any(), any(), any(), any(), any());
    }

    private static void authenticate(UUID userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userId.toString(), "n/a", List.of()));
    }

    private static Event publishedEvent() {
        return EventLifecycleTestSupport.newEvent(OWNER_ID, "Hội thảo QE-32", EventStatus.PUBLISHED,
                NOW.plus(1, ChronoUnit.DAYS), NOW.minus(10, ChronoUnit.MINUTES), NOW.plus(1, ChronoUnit.HOURS),
                Set.of(UUID.randomUUID()));
    }
}
