package vn.edu.qnu.events.admin;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "advisor_class_assignment")
public class AdvisorClassAssignment extends ClassAssignment {

    public AdvisorClassAssignment() {
    }

    public AdvisorClassAssignment(UUID userId, UUID classId, UUID assignedBy, Instant assignedAt) {
        super(userId, classId, assignedBy, assignedAt);
    }
}
