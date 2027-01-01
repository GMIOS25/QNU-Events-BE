package vn.edu.qnu.events.evidence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * REST endpoints for Ban cán sự lớp ({@code CLASS_REPRESENTATIVE}) evidence review queue
 * and approve/reject decisions ({@code QE-43} / {@code UC020}).
 *
 * <p>Note: {@code GET /api/v1/review/evidences/{id}/file} is owned by {@code QE-24} ({@code UC029}).
 */
@RestController
@RequestMapping("/api/v1/review/evidences")
public class EvidenceReviewController {

    private final EvidenceReviewService evidenceReviewService;

    public EvidenceReviewController(EvidenceReviewService evidenceReviewService) {
        this.evidenceReviewService = evidenceReviewService;
    }

    @GetMapping
    public Page<EvidenceReviewItem> listReviewEvidences(
            @RequestParam(required = false) UUID eventId,
            @RequestParam(required = false) String status,
            @PageableDefault(size = EvidenceReviewService.DEFAULT_PAGE_SIZE) Pageable pageable
    ) {
        return evidenceReviewService.listForCurrentBcs(eventId, status, pageable);
    }

    @GetMapping("/events")
    public List<ReviewEventOption> listReviewEvidenceEvents() {
        return evidenceReviewService.listEventOptionsForCurrentBcs();
    }

    @PostMapping("/{id}/approve")
    public EvidenceReviewItem approveEvidence(
            @PathVariable UUID id,
            @RequestBody(required = false) ApproveEvidenceRequest request
    ) {
        return evidenceReviewService.approve(id, request);
    }

    @PostMapping("/{id}/reject")
    public EvidenceReviewItem rejectEvidence(
            @PathVariable UUID id,
            @RequestBody(required = false) RejectEvidenceRequest request
    ) {
        return evidenceReviewService.reject(id, request);
    }
}
