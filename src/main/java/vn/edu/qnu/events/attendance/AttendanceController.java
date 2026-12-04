package vn.edu.qnu.events.attendance;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

import static vn.edu.qnu.events.common.GlobalExceptionHandler.resolveTraceId;

@RestController
@RequestMapping("/api/v1/events/{id}")
public class AttendanceController {

    private final AttendanceService attendanceService;

    public AttendanceController(AttendanceService attendanceService) {
        this.attendanceService = attendanceService;
    }

    @GetMapping("/qr")
    public ResponseEntity<EventQrResponse> getQrToken(@PathVariable("id") UUID id) {
        EventQrResponse response = attendanceService.getQrToken(id);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/attendance/me")
    public ResponseEntity<MyAttendanceResponse> getMyAttendance(@PathVariable("id") UUID id) {
        return ResponseEntity.ok(attendanceService.getMyAttendance(id));
    }

    @PostMapping("/attendance/qr")
    public ResponseEntity<String> checkInWithQr(
            @PathVariable("id") UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody CheckInRequest request,
            HttpServletRequest httpRequest
    ) {
        CheckInResult result = attendanceService.checkInWithQr(
                id, idempotencyKey, request, resolveTraceId(httpRequest)
        );
        return ResponseEntity.status(result.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(result.responseBody());
    }

    @PostMapping("/attendance/gps")
    public ResponseEntity<String> checkInWithGps(
            @PathVariable("id") UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) GpsCheckInRequest request,
            HttpServletRequest httpRequest
    ) {
        CheckInResult result = attendanceService.checkInWithGps(
                id, idempotencyKey, request, resolveTraceId(httpRequest)
        );
        return ResponseEntity.status(result.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(result.responseBody());
    }

    @PostMapping(value = "/attendance/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<String> checkInWithEvidence(
            @PathVariable("id") UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestPart(value = "file", required = false) MultipartFile file,
            HttpServletRequest httpRequest
    ) {
        byte[] fileBytes = null;
        if (file != null) {
            try {
                fileBytes = file.getBytes();
            } catch (IOException ex) {
                fileBytes = new byte[0];
            }
        }
        CheckInResult result = attendanceService.checkInWithEvidence(
                id, idempotencyKey, fileBytes, resolveTraceId(httpRequest)
        );
        return ResponseEntity.status(result.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(result.responseBody());
    }

    @PostMapping(value = "/attendance/proxy", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<String> checkInWithProxyEvidence(
            @PathVariable("id") UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestParam(value = "targetStudentId", required = false) String targetStudentId,
            @RequestParam(value = "studentCode", required = false) String studentCode,
            @RequestParam(value = "reason", required = false) String reason,
            @RequestPart(value = "file", required = false) MultipartFile file,
            HttpServletRequest httpRequest
    ) {
        byte[] fileBytes = null;
        if (file != null) {
            try {
                fileBytes = file.getBytes();
            } catch (IOException ex) {
                fileBytes = new byte[0];
            }
        }
        CheckInResult result = attendanceService.checkInWithProxyEvidence(
                id, idempotencyKey, targetStudentId, studentCode, reason, fileBytes, resolveTraceId(httpRequest)
        );
        return ResponseEntity.status(result.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(result.responseBody());
    }
}
