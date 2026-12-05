package vn.edu.qnu.events.evidence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.CurrentUser;
import vn.edu.qnu.events.common.CurrentUserProvider;
import vn.edu.qnu.events.common.ErrorCode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Phục vụ tệp ảnh minh chứng qua BE với kiểm tra quyền mỗi lần truy xuất (QE-24 / QE-161, UC029, NFR-SEC-007).
 *
 * <p>Người được xem ({@code decisions.md} A-EVD-01..04):
 * <ul>
 *   <li>{@code STUDENT}: chỉ minh chứng của chính mình ({@code student_id}); người nộp hộ không được xem.</li>
 *   <li>{@code CLASS_REPRESENTATIVE}: SV thuộc lớp đang được phân công ({@code bcs_class_assignment}).</li>
 *   <li>{@code CVHT}: SV thuộc lớp đang phụ trách và có đơn khiếu nại gán CVHT cho sự kiện đó.</li>
 *   <li>{@code EVENT_OWNER}: sự kiện do mình sở hữu.</li>
 * </ul>
 * Ngoài phạm vi, không tồn tại hoặc đã xóa bản online đều trả {@code 404} như nhau để không dò được id.
 */
@Service
public class EvidenceFileService {

    private static final Logger log = LoggerFactory.getLogger(EvidenceFileService.class);
    static final String OCTET_STREAM = "application/octet-stream";
    /** Cùng {@code targetType} với audit duyệt minh chứng (QE-43) để QE-23 lọc theo một giá trị. */
    static final String AUDIT_TARGET_TYPE = "ATTENDANCE_EVIDENCE";

    private final JdbcTemplate jdbcTemplate;
    private final EvidenceStoragePort evidenceStoragePort;
    private final AuditService auditService;

    public EvidenceFileService(JdbcTemplate jdbcTemplate, EvidenceStoragePort evidenceStoragePort,
                               AuditService auditService) {
        this.jdbcTemplate = jdbcTemplate;
        this.evidenceStoragePort = evidenceStoragePort;
        this.auditService = auditService;
    }

    public EvidenceFile load(UUID evidenceId) {
        CurrentUser user = CurrentUserProvider.require();

        EvidenceRow evidence = jdbcTemplate.query("""
                        SELECT ev.id, ev.event_id, ev.student_id, ev.storage_key, ev.mime_type,
                               e.owner_id, su.class_id
                        FROM attendance_evidences ev
                        JOIN events e ON e.id = ev.event_id
                        JOIN app_user su ON su.id = ev.student_id
                        WHERE ev.id = ? AND ev.deleted_at IS NULL
                        """,
                (rs, n) -> new EvidenceRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("student_id", UUID.class),
                        rs.getString("storage_key"),
                        rs.getString("mime_type"),
                        rs.getObject("owner_id", UUID.class),
                        rs.getObject("class_id", UUID.class)),
                evidenceId).stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        String viewerRole = resolveViewerRole(user, evidence);
        if (viewerRole == null) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }

        byte[] content = evidenceStoragePort.get(evidence.storageKey()).orElseThrow(() -> {
            log.warn("Evidence file missing in storage: evidenceId={}", evidence.id());
            return new ApiException(ErrorCode.NOT_FOUND);
        });

        if (!"STUDENT".equals(viewerRole)) {
            // A-EVD-04: chỉ audit khi người xử lý xem ảnh của sinh viên khác.
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("eventId", evidence.eventId().toString());
            details.put("studentId", evidence.studentId().toString());
            auditService.record(user.userId(), viewerRole, "EVIDENCE_FILE_VIEWED", AUDIT_TARGET_TYPE,
                    evidence.id().toString(), "SUCCESS", null, details);
        }

        return new EvidenceFile(evidence.id(), safeMimeType(evidence.mimeType()), content);
    }

    /** Trả vai trò cho phép xem (dùng cho audit) hoặc {@code null} nếu ngoài phạm vi. */
    private String resolveViewerRole(CurrentUser user, EvidenceRow evidence) {
        UUID userId = user.userId();
        if (user.isStudent() && userId.equals(evidence.studentId())) {
            return "STUDENT";
        }
        if (user.isEventOwner() && userId.equals(evidence.eventOwnerId())) {
            return "EVENT_OWNER";
        }
        if (evidence.studentClassId() == null) {
            return null;
        }
        if (user.isClassRepresentative() && exists("""
                SELECT EXISTS (SELECT 1 FROM bcs_class_assignment
                               WHERE user_id = ? AND class_id = ? AND revoked_at IS NULL)
                """, userId, evidence.studentClassId())) {
            return "CLASS_REPRESENTATIVE";
        }
        if (user.isCvht() && exists("""
                SELECT EXISTS (SELECT 1 FROM advisor_class_assignment
                               WHERE user_id = ? AND class_id = ? AND revoked_at IS NULL)
                   AND EXISTS (SELECT 1 FROM appeals
                               WHERE event_id = ? AND student_id = ? AND assigned_role = 'CVHT')
                """, userId, evidence.studentClassId(), evidence.eventId(), evidence.studentId())) {
            return "CVHT";
        }
        return null;
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(sql, Boolean.class, args));
    }

    private static String safeMimeType(String mimeType) {
        return EvidenceFileValidator.MIME_JPEG.equals(mimeType) || EvidenceFileValidator.MIME_PNG.equals(mimeType)
                ? mimeType : OCTET_STREAM;
    }

    public record EvidenceFile(UUID evidenceId, String mimeType, byte[] content) {
    }

    private record EvidenceRow(UUID id, UUID eventId, UUID studentId, String storageKey, String mimeType,
                               UUID eventOwnerId, UUID studentClassId) {
    }
}
