package vn.edu.qnu.events.attendance;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AttendanceControllerTest {

    @Test
    @DisplayName("IOException khi đọc multipart stream không bị nuốt thành byte[0] và không làm hỏng Idempotency-Key")
    void checkInWithEvidencePropagatesIoExceptionWithoutCallingService() throws Exception {
        AttendanceService attendanceService = mock(AttendanceService.class);
        AttendanceController controller = new AttendanceController(attendanceService);

        MultipartFile brokenFile = mock(MultipartFile.class);
        when(brokenFile.getBytes()).thenThrow(new IOException("Client disconnected mid-upload"));

        UUID eventId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest();

        assertThatThrownBy(() -> controller.checkInWithEvidence(eventId, "ev-io-err-key", brokenFile, request))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Client disconnected mid-upload");

        verify(attendanceService, never()).checkInWithEvidence(any(), any(), any(), any());
    }

    @Test
    @DisplayName("IOException trên /attendance/proxy không bị nuốt thành byte[0] và không làm hỏng Idempotency-Key")
    void checkInWithProxyEvidencePropagatesIoExceptionWithoutCallingService() throws Exception {
        AttendanceService attendanceService = mock(AttendanceService.class);
        AttendanceController controller = new AttendanceController(attendanceService);

        MultipartFile brokenFile = mock(MultipartFile.class);
        when(brokenFile.getBytes()).thenThrow(new IOException("Broken multipart stream"));

        UUID eventId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest();

        assertThatThrownBy(() -> controller.checkInWithProxyEvidence(
                eventId, "proxy-io-err-key", null, "4901040002", null, brokenFile, request))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Broken multipart stream");

        verify(attendanceService, never()).checkInWithProxyEvidence(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("IOException trên /attendance/offline-sync multipart không bị nuốt và không gọi OfflineSyncService (QE-33)")
    void syncOfflineAttendanceMultipartPropagatesIoExceptionBeforeCallingService() throws Exception {
        AttendanceService attendanceService = mock(AttendanceService.class);
        OfflineSyncService offlineSyncService = mock(OfflineSyncService.class);
        AttendanceController controller = new AttendanceController(attendanceService, offlineSyncService);

        MultipartHttpServletRequest multipartRequest = mock(MultipartHttpServletRequest.class);
        MultipartFile payloadPart = mock(MultipartFile.class);
        MultipartFile brokenEvidence = mock(MultipartFile.class);
        when(payloadPart.getBytes()).thenReturn("{\"items\":[]}".getBytes(StandardCharsets.UTF_8));
        when(brokenEvidence.getBytes()).thenThrow(new IOException("Broken offline evidence stream"));
        when(multipartRequest.getFile("payload")).thenReturn(payloadPart);
        when(multipartRequest.getFileMap()).thenReturn(Map.of(
                "payload", payloadPart,
                "file_item-1", brokenEvidence
        ));

        UUID eventId = UUID.randomUUID();
        assertThatThrownBy(() -> controller.syncOfflineAttendanceMultipart(eventId, "batch-io-key", multipartRequest))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Broken offline evidence stream");

        verify(offlineSyncService, never()).syncBatch(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Thiếu payload JSON trong /attendance/offline-sync multipart trả 400 VALIDATION_FAILED (QE-33)")
    void syncOfflineAttendanceMultipartRejectsMissingPayload() {
        AttendanceService attendanceService = mock(AttendanceService.class);
        OfflineSyncService offlineSyncService = mock(OfflineSyncService.class);
        AttendanceController controller = new AttendanceController(attendanceService, offlineSyncService);

        MultipartHttpServletRequest multipartRequest = mock(MultipartHttpServletRequest.class);
        when(multipartRequest.getFile("payload")).thenReturn(null);
        when(multipartRequest.getParameter("payload")).thenReturn(null);

        assertThatThrownBy(() -> controller.syncOfflineAttendanceMultipart(UUID.randomUUID(), "batch-key", multipartRequest))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        verify(offlineSyncService, never()).syncBatch(any(), any(), any(), any(), any());
    }
}
