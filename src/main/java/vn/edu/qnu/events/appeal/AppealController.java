package vn.edu.qnu.events.appeal;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.appeal.AppealRequests.EscalateAppealRequest;
import vn.edu.qnu.events.appeal.AppealRequests.SubmitAppealRequest;

import java.util.UUID;

/** Endpoint khiếu nại phía sinh viên (sprint2-contract §6, QE-155). */
@RestController
public class AppealController {

    private final AppealService appealService;

    public AppealController(AppealService appealService) {
        this.appealService = appealService;
    }

    @PostMapping("/api/v1/events/{id}/appeals")
    public ResponseEntity<AppealDto> submit(@PathVariable("id") UUID eventId,
                                            @RequestBody SubmitAppealRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(appealService.submit(eventId, request));
    }

    @PostMapping("/api/v1/appeals/{id}/escalate")
    public ResponseEntity<AppealDto> escalate(@PathVariable("id") UUID appealId,
                                              @RequestBody EscalateAppealRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(appealService.escalate(appealId, request));
    }

    @GetMapping("/api/v1/me/appeals")
    public Page<AppealDto> listMine(@RequestParam(required = false) UUID eventId,
                                    @RequestParam(required = false) String status,
                                    @PageableDefault(size = 20) Pageable pageable) {
        return appealService.listMine(eventId, status, pageable);
    }
}
