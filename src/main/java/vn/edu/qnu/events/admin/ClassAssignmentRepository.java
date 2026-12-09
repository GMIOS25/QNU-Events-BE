package vn.edu.qnu.events.admin;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.NoRepositoryBean;

import java.util.Optional;
import java.util.UUID;

@NoRepositoryBean
public interface ClassAssignmentRepository<T extends ClassAssignment> extends JpaRepository<T, UUID> {

    Optional<T> findByIdAndRevokedAtIsNull(UUID id);

    boolean existsByUserIdAndClassIdAndRevokedAtIsNull(UUID userId, UUID classId);

    Page<T> findByRevokedAtIsNullOrderByAssignedAtDesc(Pageable pageable);

    Page<T> findByRevokedAtIsNullAndUserIdOrderByAssignedAtDesc(UUID userId, Pageable pageable);

    Page<T> findByRevokedAtIsNullAndClassIdOrderByAssignedAtDesc(UUID classId, Pageable pageable);

    Page<T> findByRevokedAtIsNullAndUserIdAndClassIdOrderByAssignedAtDesc(UUID userId, UUID classId,
                                                                         Pageable pageable);
}
