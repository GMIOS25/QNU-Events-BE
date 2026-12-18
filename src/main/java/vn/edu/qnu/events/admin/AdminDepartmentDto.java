package vn.edu.qnu.events.admin;

import java.util.UUID;

public record AdminDepartmentDto(
        UUID id,
        String code,
        String name,
        UUID parentId,
        boolean isAcademicFaculty
) {}
