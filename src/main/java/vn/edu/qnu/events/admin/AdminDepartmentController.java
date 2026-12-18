package vn.edu.qnu.events.admin;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/departments")
public class AdminDepartmentController {

    private final AdminDepartmentQueryService adminDepartmentQueryService;

    public AdminDepartmentController(AdminDepartmentQueryService adminDepartmentQueryService) {
        this.adminDepartmentQueryService = adminDepartmentQueryService;
    }

    @GetMapping
    public List<AdminDepartmentDto> list() {
        return adminDepartmentQueryService.list();
    }
}
