package vn.edu.qnu.events.event;

import java.util.List;

public record EventParticipantsPage(
        List<EventParticipantItem> content,
        long totalElements,
        int totalPages,
        int size,
        int number,
        ParticipantCounters counters
) {}
