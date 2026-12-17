package vn.edu.qnu.events.attendance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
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
import org.springframework.web.multipart.MultipartHttpServletRequest;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static vn.edu.qnu.events.common.GlobalExceptionHandler.resolveTraceId;

@RestController
@RequestMapping("/api/v1/events/{id}")
public class AttendanceController {

    private final AttendanceService attendanceService;
    private final OfflineSyncService offlineSyncService;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public AttendanceController(AttendanceService attendanceService) {
        this(attendanceService, null);
    }

    @Autowired
    public AttendanceController(AttendanceService attendanceService, OfflineSyncService offlineSyncService) {
        this.attendanceService = attendanceService;
        this.offlineSyncService = offlineSyncService;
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
    ) throws IOException {
        byte[] fileBytes = file != null ? file.getBytes() : null;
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
    ) throws IOException {
        byte[] fileBytes = file != null ? file.getBytes() : null;
        CheckInResult result = attendanceService.checkInWithProxyEvidence(
                id, idempotencyKey, targetStudentId, studentCode, reason, fileBytes, resolveTraceId(httpRequest)
        );
        return ResponseEntity.status(result.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(result.responseBody());
    }

    @PostMapping(value = "/attendance/offline-sync", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<OfflineSyncBatchResponse> syncOfflineAttendanceJson(
            @PathVariable("id") UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) OfflineSyncBatchRequest request,
            HttpServletRequest httpRequest
    ) {
        if (offlineSyncService == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Dịch vụ đồng bộ ngoại tuyến chưa sẵn sàng.");
        }
        OfflineSyncBatchResponse response = offlineSyncService.syncBatch(
                id, idempotencyKey, request, Map.of(), resolveTraceId(httpRequest)
        );
        return ResponseEntity.ok(response);
    }

    @PostMapping(value = "/attendance/offline-sync", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<OfflineSyncBatchResponse> syncOfflineAttendanceMultipart(
            @PathVariable("id") UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            MultipartHttpServletRequest multipartRequest
    ) throws IOException {
        if (offlineSyncService == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Dịch vụ đồng bộ ngoại tuyến chưa sẵn sàng.");
        }

        String payloadJson = null;
        MultipartFile payloadPart = multipartRequest.getFile("payload");
        if (payloadPart != null) {
            payloadJson = new String(payloadPart.getBytes(), StandardCharsets.UTF_8);
        } else {
            payloadJson = multipartRequest.getParameter("payload");
        }

        if (payloadJson == null || payloadJson.isBlank()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Thiếu phần payload JSON trong yêu cầu đồng bộ ngoại tuyến.",
                    Map.of("fields", Map.of("payload", "Phần payload JSON là bắt buộc."))
            );
        }

        OfflineSyncBatchRequest batchRequest;
        try {
            batchRequest = objectMapper.readValue(payloadJson, OfflineSyncBatchRequest.class);
        } catch (JsonProcessingException ex) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED,
                    "Payload JSON đồng bộ ngoại tuyến không đúng định dạng."
            );
        }

        // Đọc toàn bộ tệp ảnh trước khi gọi service để IOException không làm hỏng Idempotency-Key
        Map<String, byte[]> filesByPartName = new HashMap<>();
        for (Map.Entry<String, MultipartFile> entry : multipartRequest.getFileMap().entrySet()) {
            if ("payload".equals(entry.getKey())) {
                continue;
            }
            MultipartFile file = entry.getValue();
            if (file != null) {
                filesByPartName.put(entry.getKey(), file.getBytes());
            }
        }

        OfflineSyncBatchResponse response = offlineSyncService.syncBatch(
                id, idempotencyKey, batchRequest, filesByPartName, resolveTraceId(multipartRequest)
        );
        return ResponseEntity.ok(response);
    }
}
