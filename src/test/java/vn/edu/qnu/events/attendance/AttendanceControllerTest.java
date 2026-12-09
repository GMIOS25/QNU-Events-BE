package vn.edu.qnu.events.attendance;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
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
}
