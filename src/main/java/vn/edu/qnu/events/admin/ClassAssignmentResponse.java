package vn.edu.qnu.events.admin;

import java.time.Instant;
import java.util.UUID;

public record ClassAssignmentResponse(
        UUID id,
        UUID userId,
        UUID classId,
        Instant assignedAt
) {

    static ClassAssignmentResponse from(ClassAssignment assignment) {
        return new ClassAssignmentResponse(
                assignment.getId(),
                assignment.getUserId(),
                assignment.getClassId(),
                assignment.getAssignedAt()
        );
    }
}
