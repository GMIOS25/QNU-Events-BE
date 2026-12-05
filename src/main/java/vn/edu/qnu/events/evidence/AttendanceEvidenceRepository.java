package vn.edu.qnu.events.evidence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttendanceEvidenceRepository extends JpaRepository<AttendanceEvidence, UUID> {

    List<AttendanceEvidence> findByAttendanceIdIn(Collection<UUID> attendanceIds);

    Optional<AttendanceEvidence> findTopByAttendanceIdOrderByCreatedAtDesc(UUID attendanceId);

    Optional<AttendanceEvidence> findTopByEventIdAndStudentIdOrderByCreatedAtDesc(UUID eventId, UUID studentId);

    boolean existsByStorageKey(String storageKey);
}
