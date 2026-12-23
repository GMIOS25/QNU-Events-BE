package vn.edu.qnu.events.admin;

import java.util.List;

public record AdminUserPageResponse(
        List<AdminUserDto> content,
        long totalElements,
        int totalPages,
        int size,
        int number
) {}
