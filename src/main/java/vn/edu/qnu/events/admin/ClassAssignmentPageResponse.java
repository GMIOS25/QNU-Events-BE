package vn.edu.qnu.events.admin;

import org.springframework.data.domain.Page;

import java.util.List;

public record ClassAssignmentPageResponse(
        List<ClassAssignmentResponse> content,
        long totalElements,
        int totalPages,
        int size,
        int number
) {

    static ClassAssignmentPageResponse from(Page<? extends ClassAssignment> page) {
        return new ClassAssignmentPageResponse(
                page.getContent().stream().map(ClassAssignmentResponse::from).toList(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.getSize(),
                page.getNumber()
        );
    }
}
