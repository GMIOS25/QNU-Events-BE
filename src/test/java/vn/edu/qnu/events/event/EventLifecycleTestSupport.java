package vn.edu.qnu.events.event;

import org.springframework.jdbc.core.simple.JdbcClient;
import vn.edu.qnu.events.evidence.EvidenceStoragePort;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class EventLifecycleTestSupport {

    private EventLifecycleTestSupport() {
    }

    static Event newEvent(
            UUID ownerId,
            String title,
            EventStatus status,
            Instant registrationDeadline,
            Instant attendanceOpenAt,
            Instant attendanceCloseAt,
            Set<UUID> audienceClassIds
    ) {
        Instant startAt = attendanceCloseAt;
        Event event = new Event(
                UUID.randomUUID(),
                ownerId,
                title,
                "Mô tả cho test QE-32",
                "Hội trường B",
                startAt,
                startAt.plusSeconds(2 * 3600),
                registrationDeadline,
                attendanceOpenAt,
                attendanceCloseAt,
                AttendanceMethod.DYNAMIC_QR,
                10,
                3,
                50,
                "Workshop",
                5,
                audienceClassIds
        );
        event.setStatus(status);
        if (status == EventStatus.PUBLISHED) {
            event.setPublishedAt(Instant.now());
        }
        return event;
    }

    static void deleteEventRows(JdbcClient jdbcClient, EvidenceStoragePort evidenceStorage, UUID eventId) {
        String id = eventId.toString();
        for (String storageKey : jdbcClient.sql("SELECT storage_key FROM attendance_evidences WHERE event_id = :id")
                .param("id", eventId).query(String.class).list()) {
            evidenceStorage.delete(storageKey);
        }
        jdbcClient.sql("DELETE FROM notifications WHERE payload->>'eventId' = :id").param("id", id).update();
        jdbcClient.sql("DELETE FROM outbox_events WHERE payload->>'eventId' = :id").param("id", id).update();
        for (String table : List.of("attendance_evidences", "attendance_attempts", "attendances", "registrations",
                "event_pools")) {
            jdbcClient.sql("DELETE FROM " + table + " WHERE event_id = :id").param("id", eventId).update();
        }
        jdbcClient.sql("DELETE FROM events WHERE id = :id").param("id", eventId).update();
    }
}
