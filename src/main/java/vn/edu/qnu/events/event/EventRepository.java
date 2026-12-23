package vn.edu.qnu.events.event;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EventRepository extends JpaRepository<Event, UUID> {

    // Cùng khóa với đường dẫn đăng ký (events FOR UPDATE) để sửa/xóa không ghi đè registered_count của giao dịch khác.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM Event e WHERE e.id = :id")
    Optional<Event> findByIdForUpdate(@Param("id") UUID id);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE Event e SET e.previewedVersion = e.version WHERE e.id = :id")
    int updatePreviewedVersion(@Param("id") UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Event e SET e.version = e.version + 1 WHERE e.id = :id")
    int forceIncrementVersion(@Param("id") UUID id);

    @Query("""
        SELECT e FROM Event e
        WHERE e.ownerId = :ownerId
        AND (:q IS NULL OR LOWER(e.title) LIKE LOWER(CONCAT('%', CAST(:q AS string), '%')) ESCAPE '!')
        AND (:activityType IS NULL OR e.activityType = :activityType)
    """)
    Page<Event> findByOwnerId(
            @Param("ownerId") UUID ownerId,
            @Param("q") String q,
            @Param("activityType") String activityType,
            Pageable pageable
    );

    default Page<Event> findByOwnerId(UUID ownerId, String q, Pageable pageable) {
        return findByOwnerId(ownerId, q, null, pageable);
    }

    @Query("""
        SELECT DISTINCT e FROM Event e
        JOIN e.audienceClassIds c
        WHERE e.status = 'PUBLISHED'
        AND c = :classId
        AND (:q IS NULL OR LOWER(e.title) LIKE LOWER(CONCAT('%', CAST(:q AS string), '%')) ESCAPE '!')
        AND (:activityType IS NULL OR e.activityType = :activityType)
    """)
    Page<Event> findPublishedForClass(
            @Param("classId") UUID classId,
            @Param("q") String q,
            @Param("activityType") String activityType,
            Pageable pageable
    );

    default Page<Event> findPublishedForClass(UUID classId, String q, Pageable pageable) {
        return findPublishedForClass(classId, q, null, pageable);
    }

    @Query("""
        SELECT e FROM Event e
        JOIN e.audienceClassIds c
        WHERE e.id = :id
        AND e.status = 'PUBLISHED'
        AND c = :classId
    """)
    Optional<Event> findPublishedByIdAndClass(@Param("id") UUID id, @Param("classId") UUID classId);

    // Không nạp entity: kiểm tra quyền chỉ cần hai khoá, không cần các cột TEXT của sự kiện.
    boolean existsByIdAndOwnerId(UUID id, UUID ownerId);

    // Lịch sự kiện (QE-105): lấy đúng các cột của CalendarEventItem bằng constructor projection, không nạp entity
    // Event để không phát thêm truy vấn event_audience cho từng sự kiện và không đọc cột TEXT (A-QE105-04).
    String CALENDAR_ROW = "new vn.edu.qnu.events.event.CalendarEventRow("
            + "e.id, e.title, e.location, e.startAt, e.endAt, e.status, e.activityType, e.activityPoints, e.cancelReason)";

    // Sự kiện giao với nửa khoảng [from, to), sắp theo giờ bắt đầu.
    @Query("SELECT " + CALENDAR_ROW + " FROM Event e"
            + " WHERE e.ownerId = :ownerId AND e.startAt < :to AND e.endAt > :from"
            + " ORDER BY e.startAt ASC, e.title ASC, e.id ASC")
    List<CalendarEventRow> findOwnedInWindow(
            @Param("ownerId") UUID ownerId,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    @Query("SELECT DISTINCT " + CALENDAR_ROW + " FROM Event e JOIN e.audienceClassIds c"
            + " WHERE e.status IN ('PUBLISHED', 'CANCELLED') AND c IN :classIds"
            + " AND e.startAt < :to AND e.endAt > :from"
            + " ORDER BY e.startAt ASC, e.title ASC, e.id ASC")
    List<CalendarEventRow> findVisibleForClassesInWindow(
            @Param("classIds") Collection<UUID> classIds,
            @Param("from") Instant from,
            @Param("to") Instant to
    );
}

