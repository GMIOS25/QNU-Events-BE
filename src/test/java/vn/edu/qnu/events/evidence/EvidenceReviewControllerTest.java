package vn.edu.qnu.events.evidence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.common.GlobalExceptionHandler;
import vn.edu.qnu.events.config.ClockConfiguration;
import vn.edu.qnu.events.config.SecurityConfiguration;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = EvidenceReviewController.class, properties = {
        "app.cors.allowed-origins=http://localhost:5173",
        "app.security.jwt-secret=test-jwt-secret-key-must-be-at-least-32-bytes-long!",
        "springdoc.api-docs.enabled=false"
})
@Import({
        SecurityConfiguration.class,
        ClockConfiguration.class,
        GlobalExceptionHandler.class
})
class EvidenceReviewControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EvidenceReviewService evidenceReviewService;

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    @DisplayName("GET /api/v1/review/evidences trả Page<EvidenceReviewItem> không lộ storageKey")
    void listEvidencesReturnsPageDto() throws Exception {
        UUID eventId = UUID.randomUUID();
        EvidenceReviewItem item = sampleItem(UUID.randomUUID(), eventId, "PENDING", null);
        when(evidenceReviewService.listForCurrentBcs(eq(eventId), eq("PENDING"), any()))
                .thenReturn(new PageImpl<>(List.of(item), PageRequest.of(0, 20), 1));

        mockMvc.perform(get("/api/v1/review/evidences")
                        .param("eventId", eventId.toString())
                        .param("status", "PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(item.id().toString()))
                .andExpect(jsonPath("$.content[0].studentCode").value("4901040001"))
                .andExpect(jsonPath("$.content[0].status").value("PENDING"))
                .andExpect(jsonPath("$.content[0].isProxy").value(false))
                .andExpect(jsonPath("$.content[0].storageKey").doesNotExist())
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    @DisplayName("POST /api/v1/review/evidences/{id}/approve hoạt động cả khi không gửi body")
    void approveWithoutBodyReturns200() throws Exception {
        UUID evidenceId = UUID.randomUUID();
        EvidenceReviewItem approved = sampleItem(evidenceId, UUID.randomUUID(), "ACCEPTED", null);
        when(evidenceReviewService.approve(eq(evidenceId), isNull())).thenReturn(approved);

        mockMvc.perform(post("/api/v1/review/evidences/{id}/approve", evidenceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(evidenceId.toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    @DisplayName("POST /api/v1/review/evidences/{id}/reject trả 400 VALIDATION_FAILED khi thiếu reason")
    void rejectWithoutReasonReturns400ValidationFailed() throws Exception {
        UUID evidenceId = UUID.randomUUID();
        when(evidenceReviewService.reject(eq(evidenceId), any()))
                .thenThrow(new ApiException(
                        ErrorCode.VALIDATION_FAILED,
                        "Lý do từ chối minh chứng là bắt buộc.",
                        Map.of("fields", Map.of("reason", "Vui lòng nhập lý do từ chối (1–255 ký tự)."))
                ));

        mockMvc.perform(post("/api/v1/review/evidences/{id}/reject", evidenceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fields.reason").exists());
    }

    @Test
    @WithMockUser(roles = "CLASS_REPRESENTATIVE")
    @DisplayName("POST /api/v1/review/evidences/{id}/reject trả 200 với rejectionReason")
    void rejectWithReasonReturns200() throws Exception {
        UUID evidenceId = UUID.randomUUID();
        EvidenceReviewItem rejected = sampleItem(evidenceId, UUID.randomUUID(), "REJECTED", "Ảnh bị mờ");
        when(evidenceReviewService.reject(eq(evidenceId), eq(new RejectEvidenceRequest("Ảnh bị mờ"))))
                .thenReturn(rejected);

        mockMvc.perform(post("/api/v1/review/evidences/{id}/reject", evidenceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Ảnh bị mờ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("Ảnh bị mờ"));
    }

    private EvidenceReviewItem sampleItem(UUID id, UUID eventId, String status, String rejectionReason) {
        UUID studentId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-05T08:00:00Z");
        return new EvidenceReviewItem(
                id,
                UUID.randomUUID(),
                eventId,
                "Workshop Kỹ năng",
                studentId,
                "4901040001",
                "Trần Sinh Viên 1",
                UUID.randomUUID(),
                "K49CNTT1",
                "K49 Công nghệ thông tin 1",
                studentId,
                "4901040001",
                "Trần Sinh Viên 1",
                false,
                "EVIDENCE",
                status,
                "image/png",
                54321,
                now.minusSeconds(120),
                "PENDING".equals(status) ? null : UUID.randomUUID(),
                "PENDING".equals(status) ? null : "Nguyễn BCS",
                "PENDING".equals(status) ? null : now,
                rejectionReason
        );
    }
}
