package vn.edu.qnu.events.admin;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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

    private static final int MAX_PAGE_SIZE = 100;
    private static final String ACTION_GRANT = "CLASS_ASSIGNMENT_GRANT";
    private static final String ACTION_REVOKE = "CLASS_ASSIGNMENT_REVOKE";
    private static final String ACTOR_ROLE = "SYSTEM_ADMIN";

    private final BcsClassAssignmentRepository bcsClassAssignmentRepository;
    private final AdvisorClassAssignmentRepository advisorClassAssignmentRepository;
    private final AppUserRepository appUserRepository;
    private final OrgClassRepository orgClassRepository;
    private final AuditService auditService;
    private final Clock clock;

    public ClassAssignmentService(
            BcsClassAssignmentRepository bcsClassAssignmentRepository,
            AdvisorClassAssignmentRepository advisorClassAssignmentRepository,
            AppUserRepository appUserRepository,
            OrgClassRepository orgClassRepository,
            AuditService auditService,
            Clock clock
    ) {
        this.bcsClassAssignmentRepository = bcsClassAssignmentRepository;
        this.advisorClassAssignmentRepository = advisorClassAssignmentRepository;
        this.appUserRepository = appUserRepository;
        this.orgClassRepository = orgClassRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Transactional
    public ClassAssignmentResponse assign(ClassAssignmentType type, UUID userId, UUID classId, UUID actorId) {
        Instant now = Instant.now(clock);
        ClassAssignment assignment = switch (type) {
            case BCS -> assign(bcsClassAssignmentRepository,
                    new BcsClassAssignment(userId, classId, actorId, now));
            case ADVISOR -> assign(advisorClassAssignmentRepository,
                    new AdvisorClassAssignment(userId, classId, actorId, now));
        };
        audit(ACTION_GRANT, type, assignment, actorId);
        return ClassAssignmentResponse.from(assignment);
    }

    @Transactional
    public void revoke(ClassAssignmentType type, UUID assignmentId, UUID actorId) {
        ClassAssignment assignment = switch (type) {
            case BCS -> revoke(bcsClassAssignmentRepository, assignmentId);
            case ADVISOR -> revoke(advisorClassAssignmentRepository, assignmentId);
        };
        audit(ACTION_REVOKE, type, assignment, actorId);
    }

    @Transactional(readOnly = true)
    public ClassAssignmentPageResponse list(ClassAssignmentType type, UUID userId, UUID classId, Pageable pageable) {
        int safePage = Math.max(0, pageable.getPageNumber());
        int safeSize = Math.min(MAX_PAGE_SIZE, Math.max(1, pageable.getPageSize()));
        PageRequest safePageable = PageRequest.of(safePage, safeSize);
        return switch (type) {
            case BCS -> list(bcsClassAssignmentRepository, userId, classId, safePageable);
            case ADVISOR -> list(advisorClassAssignmentRepository, userId, classId, safePageable);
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
