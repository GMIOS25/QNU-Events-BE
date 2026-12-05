package vn.edu.qnu.events.admin;

import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.common.CurrentUserProvider;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/class-assignments")
public class ClassAssignmentController {

    private static final int MAX_PAGE_SIZE = 100;

    private final ClassAssignmentService classAssignmentService;

    public ClassAssignmentController(ClassAssignmentService classAssignmentService) {
        this.classAssignmentService = classAssignmentService;
    }

    @PostMapping("/bcs")
    public ResponseEntity<ClassAssignmentResponse> assignBcs(@Valid @RequestBody ClassAssignmentRequest request) {
        return created(ClassAssignmentType.BCS, request);
    }

    @PostMapping("/advisor")
    public ResponseEntity<ClassAssignmentResponse> assignAdvisor(@Valid @RequestBody ClassAssignmentRequest request) {
        return created(ClassAssignmentType.ADVISOR, request);
    }

    @GetMapping
    public ClassAssignmentPageResponse list(
            @RequestParam ClassAssignmentType type,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) UUID classId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(MAX_PAGE_SIZE, Math.max(1, size));
        return classAssignmentService.list(type, userId, classId, PageRequest.of(safePage, safeSize));
    }

    @DeleteMapping("/bcs/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeBcs(@PathVariable UUID id) {
        revoke(ClassAssignmentType.BCS, id);
    }

    @DeleteMapping("/advisor/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeAdvisor(@PathVariable UUID id) {
        revoke(ClassAssignmentType.ADVISOR, id);
    }

    private ResponseEntity<ClassAssignmentResponse> created(ClassAssignmentType type,
                                                            ClassAssignmentRequest request) {
        UUID actorId = CurrentUserProvider.require().userId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(classAssignmentService.assign(type, request.userId(), request.classId(), actorId));
    }

    private void revoke(ClassAssignmentType type, UUID id) {
        classAssignmentService.revoke(type, id, CurrentUserProvider.require().userId());
    }
}
