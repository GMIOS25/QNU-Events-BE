package vn.edu.qnu.events.event;

/** Bộ đếm của cả sự kiện, không phụ thuộc bộ lọc của danh sách người tham gia. */
public record ParticipantCounters(
        long registered,
        long waitingList,
        long checkedIn,
        long pendingEvidence
) {}
