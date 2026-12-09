package vn.edu.qnu.events.event;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class EventTestRequests {

    static final UUID K49CNTT1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID K49CNTT2 = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private EventTestRequests() {
    }

    static Map<String, Object> validEvent(String title) {
        Instant startAt = Instant.now().plus(1, ChronoUnit.DAYS);
        Instant endAt = startAt.plus(2, ChronoUnit.HOURS);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("description", "Mô tả sự kiện cho test QE-12");
        body.put("location", "Hội trường B - Đại học Quy Nhơn");
        body.put("startAt", startAt.toString());
        body.put("endAt", endAt.toString());
        body.put("registrationDeadline", startAt.minus(2, ChronoUnit.HOURS).toString());
        body.put("attendanceOpenAt", startAt.minus(15, ChronoUnit.MINUTES).toString());
        body.put("attendanceCloseAt", endAt.plus(30, ChronoUnit.MINUTES).toString());
        body.put("attendanceMethod", "DYNAMIC_QR");
        body.put("quotaTotal", 50);
        body.put("audienceClassIds", List.of(K49CNTT1.toString()));
        body.put("activityType", "Hội thảo học thuật");
        body.put("activityPoints", 5);
        return body;
    }

    @SafeVarargs
    static Map<String, Object> eventWithPools(String title, Map<String, Object>... pools) {
        Map<String, Object> body = validEvent(title);
        body.put("pools", List.of(pools));
        return body;
    }

    static Map<String, Object> pool(String scopeType, String scopeRef, int capacity, int priority,
                                    boolean allowOverflow, boolean isMandatory) {
        Map<String, Object> pool = new LinkedHashMap<>();
        pool.put("scopeType", scopeType);
        pool.put("scopeRef", scopeRef);
        pool.put("capacity", capacity);
        pool.put("priority", priority);
        pool.put("allowOverflow", allowOverflow);
        pool.put("isMandatory", isMandatory);
        return pool;
    }
}
