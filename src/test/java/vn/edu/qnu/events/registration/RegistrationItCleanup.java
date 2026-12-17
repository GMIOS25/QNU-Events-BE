package vn.edu.qnu.events.registration;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

final class RegistrationItCleanup {

    private RegistrationItCleanup() {
    }

    static void isolatePreExistingEvents(NamedParameterJdbcTemplate jdbcTemplate) {
        // Cô lập No-show IT dùng chung DB Failsafe khỏi sự kiện quá hạn sót lại của các lớp IT chạy trước.
        jdbcTemplate.getJdbcOperations().update(
                "UPDATE events SET noshow_processed = TRUE WHERE noshow_processed = FALSE"
        );
    }

    static void cleanup(
            NamedParameterJdbcTemplate jdbcTemplate,
            Collection<UUID> eventIds,
            Collection<UUID> userIds
    ) {
        cleanup(jdbcTemplate, eventIds, userIds, List.of());
    }

    static void cleanup(
            NamedParameterJdbcTemplate jdbcTemplate,
            Collection<UUID> eventIds,
            Collection<UUID> userIds,
            Collection<UUID> classIds
    ) {
        List<UUID> distinctEventIds = eventIds == null ? List.of() : List.copyOf(new LinkedHashSet<>(eventIds));
        List<UUID> distinctUserIds = userIds == null ? List.of() : List.copyOf(new LinkedHashSet<>(userIds));
        List<UUID> distinctClassIds = classIds == null ? List.of() : List.copyOf(new LinkedHashSet<>(classIds));

        if (!distinctUserIds.isEmpty()) {
            MapSqlParameterSource userParams = new MapSqlParameterSource("userIds", distinctUserIds);
            jdbcTemplate.update(
                    "DELETE FROM student_restrictions WHERE student_id IN (:userIds)",
                    userParams
            );
        }

        // runOnce() quét toàn bộ sự kiện quá hạn trong DB dùng chung của Failsafe nên có thể gắn phạt tạm lên tài khoản
        // demo (sv001...) từ sự kiện sót của lớp IT chạy trước; dọn sạch bảng giống AppealIT/AppealReviewIT để tránh
        // lỗi 403 STUDENT_PENALIZED phụ thuộc thứ tự chạy IT.
        jdbcTemplate.getJdbcOperations().update("DELETE FROM student_restrictions");

        if (!distinctEventIds.isEmpty()) {
            MapSqlParameterSource eventParams = new MapSqlParameterSource("eventIds", distinctEventIds);
            List<String> eventIdStrings = distinctEventIds.stream().map(UUID::toString).toList();
            MapSqlParameterSource eventStringParams = new MapSqlParameterSource("eventIdStrings", eventIdStrings);

            jdbcTemplate.update(
                    "DELETE FROM student_restrictions WHERE source_event_id IN (:eventIds)",
                    eventParams
            );
            jdbcTemplate.update(
                    "DELETE FROM appeals WHERE event_id IN (:eventIds) AND parent_appeal_id IS NOT NULL",
                    eventParams
            );
            jdbcTemplate.update(
                    "DELETE FROM appeals WHERE event_id IN (:eventIds)",
                    eventParams
            );
            jdbcTemplate.update(
                    "DELETE FROM attendance_evidences WHERE event_id IN (:eventIds)",
                    eventParams
            );
            jdbcTemplate.update(
                    "DELETE FROM attendance_attempts WHERE event_id IN (:eventIds)",
                    eventParams
            );
            jdbcTemplate.update(
                    "DELETE FROM attendances WHERE event_id IN (:eventIds)",
                    eventParams
            );
            jdbcTemplate.update(
                    "DELETE FROM registrations WHERE event_id IN (:eventIds)",
                    eventParams
            );
            jdbcTemplate.update(
                    "DELETE FROM event_pools WHERE event_id IN (:eventIds)",
                    eventParams
            );
            jdbcTemplate.update(
                    "DELETE FROM event_audience WHERE event_id IN (:eventIds)",
                    eventParams
            );
            jdbcTemplate.update(
                    "DELETE FROM events WHERE id IN (:eventIds)",
                    eventParams
            );
            jdbcTemplate.update(
                    "DELETE FROM outbox_events WHERE payload->>'eventId' IN (:eventIdStrings)",
                    eventStringParams
            );
            jdbcTemplate.update(
                    "DELETE FROM notifications WHERE payload->>'eventId' IN (:eventIdStrings)",
                    eventStringParams
            );
        }

        if (!distinctUserIds.isEmpty()) {
            MapSqlParameterSource userParams = new MapSqlParameterSource("userIds", distinctUserIds);
            jdbcTemplate.update(
                    "DELETE FROM notifications WHERE user_id IN (:userIds)",
                    userParams
            );
            jdbcTemplate.update(
                    "DELETE FROM auth_session WHERE user_id IN (:userIds)",
                    userParams
            );
            jdbcTemplate.update(
                    "UPDATE app_user SET class_id = NULL WHERE id IN (:userIds)",
                    userParams
            );
            jdbcTemplate.update("""
                    DELETE FROM app_user
                    WHERE id IN (:userIds)
                      AND id NOT IN (SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL)
                    """,
                    userParams
            );
        }

        if (!distinctClassIds.isEmpty()) {
            MapSqlParameterSource classParams = new MapSqlParameterSource("classIds", distinctClassIds);
            jdbcTemplate.update("""
                    DELETE FROM org_class
                    WHERE id IN (:classIds)
                      AND id NOT IN (SELECT class_id FROM app_user WHERE class_id IS NOT NULL)
                      AND id NOT IN (SELECT class_id FROM event_audience)
                      AND id NOT IN (SELECT class_id FROM bcs_class_assignment)
                      AND id NOT IN (SELECT class_id FROM advisor_class_assignment)
                    """,
                    classParams
            );
        }
    }
}
