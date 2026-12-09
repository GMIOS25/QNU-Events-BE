package vn.edu.qnu.events.admin;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.student.OrgClassRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class ClassAssignmentService {

    private static final String ACTION_GRANT = "CLASS_ASSIGNMENT_GRANT";
    private static final String ACTION_REVOKE = "CLASS_ASSIGNMENT_REVOKE";
    private static final String ACTOR_ROLE = "SYSTEM_ADMIN";

    private final BcsClassAssignmentRepository bcsClassAssignmentRepository;
    private final AdvisorClassAssignmentRepository advisorClassAssignmentRepository;
    private final AppUserRepository appUserRepository;
    private final OrgClassRepository orgClassRepository;
    private final AuditService auditService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public ClassAssignmentService(
            BcsClassAssignmentRepository bcsClassAssignmentRepository,
            AdvisorClassAssignmentRepository advisorClassAssignmentRepository,
            AppUserRepository appUserRepository,
            OrgClassRepository orgClassRepository,
            AuditService auditService,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.bcsClassAssignmentRepository = bcsClassAssignmentRepository;
        this.advisorClassAssignmentRepository = advisorClassAssignmentRepository;
        this.appUserRepository = appUserRepository;
        this.orgClassRepository = orgClassRepository;
        this.auditService = auditService;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // DB chạy trong TransactionTemplate để giải phóng kết nối trước khi auditService.record (REQUIRES_NEW)
    // mở giao dịch riêng; audit chỉ ghi sau khi giao dịch phân công đã commit.
    public ClassAssignmentResponse assign(ClassAssignmentType type, UUID userId, UUID classId, UUID actorId) {
        ClassAssignment assignment = transactionTemplate.execute(status -> assignWithinTransaction(type, userId, classId, actorId));
        audit(ACTION_GRANT, type, assignment, actorId);
        return ClassAssignmentResponse.from(assignment);
    }

    public void revoke(ClassAssignmentType type, UUID assignmentId, UUID actorId) {
        ClassAssignment assignment = transactionTemplate.execute(status -> revokeWithinTransaction(type, assignmentId));
        audit(ACTION_REVOKE, type, assignment, actorId);
    }

    @Transactional(readOnly = true)
    public ClassAssignmentPageResponse list(ClassAssignmentType type, UUID userId, UUID classId, Pageable pageable) {
        return switch (type) {
            case BCS -> list(bcsClassAssignmentRepository, userId, classId, pageable);
            case ADVISOR -> list(advisorClassAssignmentRepository, userId, classId, pageable);
        };
    }

    private ClassAssignment assignWithinTransaction(ClassAssignmentType type, UUID userId, UUID classId, UUID actorId) {
        Instant now = Instant.now(clock);
        return switch (type) {
            case BCS -> assign(bcsClassAssignmentRepository,
                    new BcsClassAssignment(userId, classId, actorId, now));
            case ADVISOR -> assign(advisorClassAssignmentRepository,
                    new AdvisorClassAssignment(userId, classId, actorId, now));
        };
    }

    private ClassAssignment revokeWithinTransaction(ClassAssignmentType type, UUID assignmentId) {
        return switch (type) {
            case BCS -> revoke(bcsClassAssignmentRepository, assignmentId);
            case ADVISOR -> revoke(advisorClassAssignmentRepository, assignmentId);
        };
    }

    private <T extends ClassAssignment> T assign(ClassAssignmentRepository<T> repository, T assignment) {
        if (!appUserRepository.existsById(assignment.getUserId())) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng.");
        }
        if (!orgClassRepository.existsById(assignment.getClassId())) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy lớp.");
        }
        return repository.saveAndFlush(assignment);
    }

    private <T extends ClassAssignment> T revoke(ClassAssignmentRepository<T> repository, UUID assignmentId) {
        T assignment = repository.findByIdAndRevokedAtIsNull(assignmentId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        assignment.revoke(Instant.now(clock));
        return repository.saveAndFlush(assignment);
    }

    private <T extends ClassAssignment> ClassAssignmentPageResponse list(ClassAssignmentRepository<T> repository,
                                                                        UUID userId, UUID classId,
                                                                        Pageable pageable) {
        Page<T> page;
        if (userId != null && classId != null) {
            page = repository.findByRevokedAtIsNullAndUserIdAndClassIdOrderByAssignedAtDesc(userId, classId, pageable);
        } else if (userId != null) {
            page = repository.findByRevokedAtIsNullAndUserIdOrderByAssignedAtDesc(userId, pageable);
        } else if (classId != null) {
            page = repository.findByRevokedAtIsNullAndClassIdOrderByAssignedAtDesc(classId, pageable);
        } else {
            page = repository.findByRevokedAtIsNullOrderByAssignedAtDesc(pageable);
        }
        return ClassAssignmentPageResponse.from(page);
    }

    private void audit(String action, ClassAssignmentType type, ClassAssignment assignment, UUID actorId) {
        auditService.record(
                actorId,
                ACTOR_ROLE,
                action,
                type.auditTargetType(),
                assignment.getId().toString(),
                "SUCCESS",
                null,
                Map.of(
                        "userId", assignment.getUserId().toString(),
                        "classId", assignment.getClassId().toString()
                )
        );
    }
}
