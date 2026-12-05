package vn.edu.qnu.events.admin;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "bcs_class_assignment")
public class BcsClassAssignment extends ClassAssignment {

    public BcsClassAssignment() {
    }

    public BcsClassAssignment(UUID userId, UUID classId, UUID assignedBy, Instant assignedAt) {
        super(userId, classId, assignedBy, assignedAt);
    }
}
