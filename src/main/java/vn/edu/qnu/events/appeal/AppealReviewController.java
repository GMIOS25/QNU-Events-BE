package vn.edu.qnu.events.appeal;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.appeal.AppealRequests.DecideAppealRequest;

import java.util.UUID;

/** Endpoint xử lý khiếu nại của CVHT và EVENT_OWNER (sprint2-contract §6, QE-158). */
@RestController
public class AppealReviewController {

    private final AppealReviewService appealReviewService;

    public AppealReviewController(AppealReviewService appealReviewService) {
        this.appealReviewService = appealReviewService;
    }

    @GetMapping("/api/v1/advisor/appeals")
    public Page<AppealDto> listForAdvisor(@RequestParam(required = false) String status,
                                          @RequestParam(required = false) UUID eventId,
                                          @PageableDefault(size = 20) Pageable pageable) {
        return appealReviewService.listForAdvisor(status, eventId, pageable);
    }

    @PostMapping("/api/v1/advisor/appeals/{id}/decide")
    public AppealDto decideAsAdvisor(@PathVariable("id") UUID appealId,
                                     @RequestBody DecideAppealRequest request) {
        return appealReviewService.decideAsAdvisor(appealId, request);
    }

    @GetMapping("/api/v1/owner/appeals")
    public Page<AppealDto> listForOwner(@RequestParam(required = false) String status,
                                        @RequestParam(required = false) UUID eventId,
                                        @PageableDefault(size = 20) Pageable pageable) {
        return appealReviewService.listForOwner(status, eventId, pageable);
    }

    @PostMapping("/api/v1/owner/appeals/{id}/decide")
    public AppealDto decideAsOwner(@PathVariable("id") UUID appealId,
                                   @RequestBody DecideAppealRequest request) {
        return appealReviewService.decideAsOwner(appealId, request);
    }
}
