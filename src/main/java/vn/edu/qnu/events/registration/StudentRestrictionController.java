package vn.edu.qnu.events.registration;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.common.GlobalExceptionHandler;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/restrictions")
public class StudentRestrictionController {

    private final StudentRestrictionService studentRestrictionService;

    public StudentRestrictionController(StudentRestrictionService studentRestrictionService) {
        this.studentRestrictionService = studentRestrictionService;
    }

    @PostMapping("/{id}/lift")
    public ResponseEntity<StudentRestrictionDto> liftRestriction(
            @PathVariable("id") UUID id,
            @RequestBody(required = false) LiftRestrictionRequest request,
            HttpServletRequest httpRequest
    ) {
        String traceId = GlobalExceptionHandler.resolveTraceId(httpRequest);
        StudentRestrictionDto response = studentRestrictionService.lift(id, request, traceId);
        return ResponseEntity.ok(response);
    }
}
