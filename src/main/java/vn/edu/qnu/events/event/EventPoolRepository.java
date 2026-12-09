package vn.edu.qnu.events.event;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface EventPoolRepository extends JpaRepository<EventPool, UUID> {

    List<EventPool> findByEventIdOrderByPriorityAscIdAsc(UUID eventId);

    // Xoá bằng SQL chạy ngay để INSERT pool mới cùng scope không vi phạm UNIQUE (event_id, scope_type, scope_ref).
    @Modifying(flushAutomatically = true)
    @Query("delete from EventPool p where p.eventId = :eventId")
    void deleteByEventId(@Param("eventId") UUID eventId);

    // Sự kiện đã có đăng ký chỉ đổi được capacity của pool sẵn có (QE-102); EventPool không có setter.
    @Modifying(flushAutomatically = true)
    @Query("UPDATE EventPool p SET p.capacity = :capacity WHERE p.id = :id")
    int updateCapacity(@Param("id") UUID id, @Param("capacity") int capacity);
}
