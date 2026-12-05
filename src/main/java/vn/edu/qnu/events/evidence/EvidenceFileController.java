package vn.edu.qnu.events.evidence;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.evidence.EvidenceFileService.EvidenceFile;

import java.util.UUID;

/**
 * {@code GET /api/v1/review/evidences/{id}/file} (sprint2-contract §5, QE-161): stream ảnh gốc qua BE,
 * luôn {@code Cache-Control: private, no-store}, không lộ đường dẫn lưu trữ.
 */
@RestController
public class EvidenceFileController {

    private final EvidenceFileService evidenceFileService;

    public EvidenceFileController(EvidenceFileService evidenceFileService) {
        this.evidenceFileService = evidenceFileService;
    }

    @GetMapping("/api/v1/review/evidences/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable("id") UUID evidenceId) {
        EvidenceFile file = evidenceFileService.load(evidenceId);
        String extension = EvidenceFileValidator.MIME_PNG.equals(file.mimeType()) ? ".png" : ".jpg";
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename("evidence-" + file.evidenceId() + extension).build().toString())
                .contentType(MediaType.parseMediaType(file.mimeType()))
                .contentLength(file.content().length)
                .body(file.content());
    }
}
