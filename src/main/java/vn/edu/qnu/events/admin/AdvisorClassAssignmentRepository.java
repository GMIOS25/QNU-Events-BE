package vn.edu.qnu.events.admin;

import java.util.List;
import java.util.UUID;

public interface AdvisorClassAssignmentRepository extends ClassAssignmentRepository<AdvisorClassAssignment> {

    List<AdvisorClassAssignment> findByUserIdAndRevokedAtIsNull(UUID userId);
}
