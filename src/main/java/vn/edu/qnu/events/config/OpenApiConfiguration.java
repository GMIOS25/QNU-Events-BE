package vn.edu.qnu.events.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.ExternalDocumentation;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

    public static final String BEARER_AUTH = "bearerAuth";
    public static final String REFRESH_COOKIE_AUTH = "refreshCookieAuth";

    @Bean
    OpenAPI qnuEventsOpenApi(@Value("${app.openapi.server-url:}") String serverUrl) {
        SecurityScheme bearerScheme = new SecurityScheme()
                .type(SecurityScheme.Type.HTTP)
                .scheme("bearer")
                .bearerFormat("JWT")
                .description("Access Token JWT HS256 nhận được từ POST /api/v1/auth/login, /auth/google hoặc /auth/refresh.");

        SecurityScheme refreshCookieScheme = new SecurityScheme()
                .type(SecurityScheme.Type.APIKEY)
                .in(SecurityScheme.In.COOKIE)
                .name("qnu_refresh")
                .description("HttpOnly Refresh Token cookie (SameSite=Lax, path=/api/v1/auth) khi bật rememberMe=true; bắt buộc kèm header X-XSRF-TOKEN.");

        List<Server> servers = new ArrayList<>();
        if (serverUrl != null && !serverUrl.isBlank()) {
            servers.add(new Server().url(serverUrl.trim()).description("Configured environment server"));
        }
        servers.add(new Server().url("/").description("Current origin"));

        List<Tag> tags = List.of(
                new Tag().name("auth-controller").description("Xác thực mật khẩu, Google OAuth2/OIDC, refresh cookie & vòng đời phiên"),
                new Tag().name("event-controller").description("Quản lý vòng đời sự kiện, xem trước, công bố, đóng/mở cổng & mã QR động"),
                new Tag().name("activity-category-controller").description("Danh mục loại hoạt động & điểm rèn luyện mặc định"),
                new Tag().name("registration-controller").description("Giữ suất theo pool, hàng chờ FIFO & hủy đăng ký trước mốc 12 giờ"),
                new Tag().name("attendance-controller").description("Điểm danh QR động, GPS, tải minh chứng & nộp hộ"),
                new Tag().name("evidence-review-controller").description("Ban cán sự lớp duyệt hoặc từ chối minh chứng điểm danh"),
                new Tag().name("evidence-file-controller").description("Truy xuất tệp minh chứng riêng tư qua BE proxy theo phạm vi lớp/đơn"),
                new Tag().name("appeal-controller").description("Sinh viên nộp đơn khiếu nại Vòng 1 và phúc khảo Vòng 2"),
                new Tag().name("appeal-review-controller").description("CVHT xử lý Vòng 1 và Event Owner xử lý phúc khảo Vòng 2 / miễn No-show"),
                new Tag().name("history-controller").description("Lịch sử tham gia hoạt động & tích lũy điểm rèn luyện của sinh viên"),
                new Tag().name("notification-controller").description("Thông báo trong ứng dụng phát từ Transactional Outbox"),
                new Tag().name("class-controller").description("Danh sách lớp hành chính"),
                new Tag().name("class-assignment-controller").description("SYSTEM_ADMIN phân công và thu hồi lớp phụ trách cho BCS / CVHT"),
                new Tag().name("student-import-controller").description("SYSTEM_ADMIN nhập danh sách sinh viên CSV/XLSX & tải file mẫu"),
                new Tag().name("academic-catalog-import-controller").description("SYSTEM_ADMIN nhập danh mục Khoa, Ngành, CTĐT & Lớp"),
                new Tag().name("audit-log-controller").description("SYSTEM_ADMIN tra cứu nhật ký kiểm toán bất biến (chỉ đọc)")
        );

        return new OpenAPI()
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH, bearerScheme)
                        .addSecuritySchemes(REFRESH_COOKIE_AUTH, refreshCookieScheme))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH))
                .servers(servers)
                .tags(tags)
                .externalDocs(new ExternalDocumentation()
                        .description("QNU Events API Contract & Future Integration Guide (QE-84 / QE-52)")
                        .url("https://github.com/GMIOS25/QNU-Events-BE/blob/develop/docs/api/openapi-integration-guide.md"))
                .info(new Info()
                        .title("QNU Events API")
                        .version("v1")
                        .contact(new Contact().name("QNU Events Engineering Team"))
                        .description("""
                                REST API hệ thống Quản lý Sự kiện & Xác thực Tham gia Hoạt động (Trường Đại học Quy Nhơn).

                                - **Phân quyền RBAC 5 vai trò:** `STUDENT`, `CLASS_REPRESENTATIVE`, `CVHT`, `EVENT_OWNER`, `SYSTEM_ADMIN`.
                                - **Xác thực:** HS256 Access JWT (`Authorization: Bearer <token>`) + Google OIDC (`POST /api/v1/auth/google`) + Refresh Cookie `HttpOnly; SameSite=Lax` với Double-Submit CSRF (`X-XSRF-TOKEN`).
                                - **Idempotency & Concurrency:** Các endpoint giữ suất/hủy/điểm danh hỗ trợ `Idempotency-Key` kèm kiểm tra `payload_hash` SHA-256.
                                - **Thời gian:** Lưu trữ và trao đổi ISO-8601 UTC (`Z`); quy tắc ngày nghiệp vụ tính theo `Asia/Ho_Chi_Minh` (GMT+7).
                                - **Lỗi chuẩn hóa:** Envelope `ApiError { code, message, details, traceId, timestamp }` xem `docs/api/error-codes.md`.
                                """));
    }
}
