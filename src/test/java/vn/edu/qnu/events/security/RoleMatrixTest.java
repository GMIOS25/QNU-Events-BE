package vn.edu.qnu.events.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.config.ClockConfiguration;
import vn.edu.qnu.events.config.SecurityConfiguration;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QE-165 (QE-49): checklist phủ định 401/403 cho mọi endpoint × khách + 5 vai trò, chạy trên
 * {@link SecurityConfiguration} thật.
 *
 * <p>Controller giả bắt mọi đường dẫn và trả 200, nên kết quả chỉ phản ánh tầng phân quyền theo vai trò:
 * 200 = vai trò được đi qua (kiểm phạm vi dữ liệu 404/403 nằm ở service, xem {@code DataScopeNegativeIT} và bảng
 * §3 trong docs/security/sprint2-role-negative-checklist.md), 401 = chưa đăng nhập, 403 = sai vai trò.
 *
 * <p>{@link #matrixCoversEveryRegisteredEndpoint()} buộc endpoint mới phải có dòng trong {@link #MATRIX}.
 */
@WebMvcTest(controllers = RoleMatrixTest.CatchAllController.class, properties = {
        "app.cors.allowed-origins=http://localhost:5173",
        "app.security.jwt-secret=test-jwt-secret-key-must-be-at-least-32-bytes-long!",
        "springdoc.api-docs.enabled=false"
})
@Import({SecurityConfiguration.class, ClockConfiguration.class, RoleMatrixTest.CatchAllController.class})
class RoleMatrixTest {

    @RestController
    static class CatchAllController {
        @RequestMapping("/api/v1/**")
        public String any() {
            return "ok";
        }
    }

    static final String STUDENT = "STUDENT";
    static final String CLASS_REPRESENTATIVE = "CLASS_REPRESENTATIVE";
    static final String EVENT_OWNER = "EVENT_OWNER";
    static final String CVHT = "CVHT";
    static final String SYSTEM_ADMIN = "SYSTEM_ADMIN";
    static final List<String> ROLES = List.of(STUDENT, CLASS_REPRESENTATIVE, EVENT_OWNER, CVHT, SYSTEM_ADMIN);

    /** {@code PUBLIC}: không cần đăng nhập; {@code AUTHENTICATED}: mọi vai trò; còn lại: đúng các vai trò liệt kê. */
    enum Access { PUBLIC, AUTHENTICATED, ROLES }

    record Endpoint(HttpMethod method, String path, Access access, Set<String> roles) {
        static Endpoint publicEndpoint(HttpMethod method, String path) {
            return new Endpoint(method, path, Access.PUBLIC, Set.of());
        }

        static Endpoint authenticated(HttpMethod method, String path) {
            return new Endpoint(method, path, Access.AUTHENTICATED, Set.of());
        }

        static Endpoint roles(HttpMethod method, String path, String... roles) {
            return new Endpoint(method, path, Access.ROLES, Set.of(roles));
        }

        boolean allows(String role) {
            return access != Access.ROLES || roles.contains(role);
        }

        String key() {
            return method.name() + " " + path;
        }
    }

    private static final HttpMethod GET = HttpMethod.GET;
    private static final HttpMethod POST = HttpMethod.POST;
    private static final HttpMethod PUT = HttpMethod.PUT;
    private static final HttpMethod PATCH = HttpMethod.PATCH;
    private static final HttpMethod DELETE = HttpMethod.DELETE;

    /** Ma trận vai trò; giữ đồng bộ với bảng §2 trong docs/security/sprint2-role-negative-checklist.md. */
    static final List<Endpoint> MATRIX = List.of(
            // auth
            Endpoint.publicEndpoint(POST, "/api/v1/auth/login"),
            Endpoint.publicEndpoint(POST, "/api/v1/auth/google"),
            Endpoint.publicEndpoint(POST, "/api/v1/auth/refresh"),
            Endpoint.authenticated(POST, "/api/v1/auth/logout"),
            Endpoint.authenticated(POST, "/api/v1/auth/logout-all"),
            Endpoint.authenticated(GET, "/api/v1/auth/me"),
            Endpoint.authenticated(POST, "/api/v1/auth/change-password"),
            Endpoint.publicEndpoint(POST, "/api/v1/auth/forgot-password"),
            Endpoint.publicEndpoint(POST, "/api/v1/auth/reset-password"),
            Endpoint.publicEndpoint(POST, "/api/v1/auth/activate"),
            // notification, danh mục
            Endpoint.authenticated(GET, "/api/v1/me/notifications"),
            Endpoint.authenticated(PATCH, "/api/v1/me/notifications/{id}/read"),
            Endpoint.authenticated(PATCH, "/api/v1/me/notifications/read-all"),
            Endpoint.authenticated(GET, "/api/v1/activity-categories"),
            // event
            Endpoint.roles(GET, "/api/v1/events", STUDENT, EVENT_OWNER),
            Endpoint.roles(GET, "/api/v1/events/calendar", STUDENT, CVHT, EVENT_OWNER),
            Endpoint.roles(GET, "/api/v1/events/{id}", STUDENT, EVENT_OWNER),
            Endpoint.roles(POST, "/api/v1/events", EVENT_OWNER),
            Endpoint.roles(PUT, "/api/v1/events/{id}", EVENT_OWNER),
            Endpoint.roles(GET, "/api/v1/events/{id}/preview", EVENT_OWNER),
            Endpoint.roles(POST, "/api/v1/events/{id}/publish", EVENT_OWNER),
            Endpoint.roles(PATCH, "/api/v1/events/{id}/state", EVENT_OWNER),
            Endpoint.roles(POST, "/api/v1/events/{id}/cancel", EVENT_OWNER),
            Endpoint.roles(DELETE, "/api/v1/events/{id}", EVENT_OWNER),
            Endpoint.roles(GET, "/api/v1/events/{id}/qr", EVENT_OWNER),
            Endpoint.roles(GET, "/api/v1/events/{id}/participants", EVENT_OWNER),
            Endpoint.roles(GET, "/api/v1/events/{id}/export", EVENT_OWNER, SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/exports/events", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/exports/departments", EVENT_OWNER, SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/classes", EVENT_OWNER, SYSTEM_ADMIN),
            // admin
            Endpoint.roles(GET, "/api/v1/admin/class-assignments", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/class-assignments/bcs", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/class-assignments/advisor", SYSTEM_ADMIN),
            Endpoint.roles(DELETE, "/api/v1/admin/class-assignments/bcs/{id}", SYSTEM_ADMIN),
            Endpoint.roles(DELETE, "/api/v1/admin/class-assignments/advisor/{id}", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/users", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/users/{id}", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/users/{id}/grant-role", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/users/{id}/revoke-role", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/users/{id}/lock", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/users/{id}/unlock", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/users/{id}/activation-link", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/users/{id}/reset-link", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/departments", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/imports/students", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/imports/students/template", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/imports/departments", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/imports/departments/template", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/imports/specializations", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/imports/specializations/template", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/imports/intake-programs", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/imports/intake-programs/template", SYSTEM_ADMIN),
            Endpoint.roles(POST, "/api/v1/admin/imports/classes", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/imports/classes/template", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/audit-logs", SYSTEM_ADMIN),
            Endpoint.roles(GET, "/api/v1/admin/audit-logs/actions", SYSTEM_ADMIN),
            // registration, attendance, history (sinh viên)
            Endpoint.roles(POST, "/api/v1/events/{id}/registrations", STUDENT),
            Endpoint.roles(GET, "/api/v1/events/{id}/registrations/me", STUDENT),
            Endpoint.roles(DELETE, "/api/v1/events/{id}/registrations/me", STUDENT),
            Endpoint.roles(POST, "/api/v1/events/{id}/attendance/qr", STUDENT),
            Endpoint.roles(POST, "/api/v1/events/{id}/attendance/gps", STUDENT),
            Endpoint.roles(POST, "/api/v1/events/{id}/attendance/evidence", STUDENT),
            Endpoint.roles(POST, "/api/v1/events/{id}/attendance/proxy", STUDENT),
            Endpoint.roles(POST, "/api/v1/events/{id}/attendance/offline-sync", STUDENT),
            Endpoint.roles(GET, "/api/v1/events/{id}/attendance/me", STUDENT),
            Endpoint.roles(GET, "/api/v1/me/history", STUDENT),
            // evidence
            Endpoint.roles(GET, "/api/v1/review/evidences", CLASS_REPRESENTATIVE),
            Endpoint.roles(GET, "/api/v1/review/evidences/events", CLASS_REPRESENTATIVE),
            Endpoint.roles(POST, "/api/v1/review/evidences/{id}/approve", CLASS_REPRESENTATIVE),
            Endpoint.roles(POST, "/api/v1/review/evidences/{id}/reject", CLASS_REPRESENTATIVE),
            Endpoint.roles(GET, "/api/v1/review/evidences/{id}/file", STUDENT, CLASS_REPRESENTATIVE, CVHT, EVENT_OWNER),
            // appeal
            Endpoint.roles(POST, "/api/v1/events/{id}/appeals", STUDENT),
            Endpoint.roles(POST, "/api/v1/appeals/{id}/escalate", STUDENT),
            Endpoint.roles(GET, "/api/v1/me/appeals", STUDENT),
            Endpoint.roles(GET, "/api/v1/advisor/appeals", CVHT),
            Endpoint.roles(POST, "/api/v1/advisor/appeals/{id}/decide", CVHT),
            Endpoint.roles(GET, "/api/v1/owner/appeals", EVENT_OWNER),
            Endpoint.roles(POST, "/api/v1/owner/appeals/{id}/decide", EVENT_OWNER),
            // restriction (QE-14, QE-226)
            Endpoint.roles(GET, "/api/v1/me/restrictions", STUDENT),
            Endpoint.roles(GET, "/api/v1/owner/restrictions", EVENT_OWNER),
            Endpoint.roles(POST, "/api/v1/restrictions/{id}/lift", EVENT_OWNER)
    );

    private static final String SAMPLE_ID = "00000000-0000-0000-0000-0000000000aa";

    @Autowired
    private MockMvc mockMvc;

    private static String concrete(String path) {
        return path.replaceAll("\\{[^}]+}", SAMPLE_ID);
    }

    private MockHttpServletRequestBuilder build(Endpoint endpoint) {
        return request(endpoint.method(), concrete(endpoint.path()));
    }

    static Stream<Arguments> anonymousCases() {
        return MATRIX.stream().map(endpoint -> Arguments.of(endpoint.key(), endpoint));
    }

    static Stream<Arguments> roleCases() {
        return MATRIX.stream().flatMap(endpoint -> ROLES.stream()
                .map(role -> Arguments.of(endpoint.key() + " as " + role, endpoint, role)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("anonymousCases")
    @DisplayName("Khách (không token): endpoint công khai đi qua, còn lại 401")
    void anonymous(String name, Endpoint endpoint) throws Exception {
        int expected = endpoint.access() == Access.PUBLIC ? 200 : 401;
        mockMvc.perform(build(endpoint)).andExpect(status().is(expected));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("roleCases")
    @DisplayName("5 vai trò: đúng vai trò đi qua, sai vai trò 403")
    void role(String name, Endpoint endpoint, String role) throws Exception {
        int expected = endpoint.allows(role) ? 200 : 403;
        mockMvc.perform(build(endpoint).with(user("matrix-" + role).roles(role)))
                .andExpect(status().is(expected));
    }

    @Test
    @DisplayName("Đường dẫn hoặc method không khai báo: khách 401, mọi vai trò 403 (denyAll)")
    void undeclaredRoutesAreDenied() throws Exception {
        List<MockHttpServletRequestBuilder> undeclared = List.of(
                request(GET, "/api/v1/not-declared"),
                request(DELETE, "/api/v1/me/history"),
                request(PUT, "/api/v1/review/evidences/" + SAMPLE_ID + "/file"),
                request(PATCH, "/api/v1/events/" + SAMPLE_ID),
                request(DELETE, "/api/v1/admin/imports/departments/unknown"),
                request(GET, "/api/v1/admin/roles"),
                request(PATCH, "/api/v1/admin/users/" + SAMPLE_ID));
        for (MockHttpServletRequestBuilder builder : undeclared) {
            mockMvc.perform(builder).andExpect(status().isUnauthorized());
        }
        for (String role : ROLES) {
            for (MockHttpServletRequestBuilder builder : undeclared) {
                mockMvc.perform(builder.with(user("matrix-" + role).roles(role))).andExpect(status().isForbidden());
            }
        }
    }

    @Test
    @DisplayName("Ma trận khớp đúng tập endpoint thật đang đăng ký (thiếu dòng hoặc dòng thừa đều fail)")
    void matrixCoversEveryRegisteredEndpoint() throws ClassNotFoundException {
        Set<String> registered = new TreeSet<>();
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        for (BeanDefinition definition : scanner.findCandidateComponents("vn.edu.qnu.events")) {
            Class<?> controller = Class.forName(definition.getBeanClassName());
            if (controller.getName().contains("Test")) {
                continue;
            }
            RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String[] prefixes = classMapping != null && classMapping.path().length > 0
                    ? classMapping.path() : new String[]{""};
            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                String[] paths = mapping.path().length > 0 ? mapping.path() : new String[]{""};
                for (String prefix : prefixes) {
                    for (String path : paths) {
                        for (var verb : mapping.method()) {
                            registered.add(verb.name() + " " + prefix + path);
                        }
                    }
                }
            }
        }
        List<String> matrixKeys = new ArrayList<>(MATRIX.stream().map(Endpoint::key).toList());
        assertThat(matrixKeys).doesNotHaveDuplicates();
        assertThat(new TreeSet<>(matrixKeys)).isEqualTo(registered);
    }
}
