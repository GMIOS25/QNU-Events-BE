package vn.edu.qnu.events.admin;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Danh mục khoa/đơn vị để chọn phạm vi khi cấp vai trò; đọc bằng một câu SQL và trả về toàn bộ, sắp theo `code`. */
@Service
public class AdminDepartmentQueryService {

    private static final String SQL = """
            SELECT id, code, name, parent_id, is_academic_faculty
              FROM org_department
             ORDER BY code, name
            """;

    private static final RowMapper<AdminDepartmentDto> MAPPER = (rs, rowNum) -> new AdminDepartmentDto(
            rs.getObject("id", UUID.class),
            rs.getString("code"),
            rs.getString("name"),
            rs.getObject("parent_id", UUID.class),
            rs.getBoolean("is_academic_faculty"));

    private final JdbcClient jdbcClient;

    public AdminDepartmentQueryService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Transactional(readOnly = true)
    public List<AdminDepartmentDto> list() {
        return jdbcClient.sql(SQL).query(MAPPER).list();
    }
}
