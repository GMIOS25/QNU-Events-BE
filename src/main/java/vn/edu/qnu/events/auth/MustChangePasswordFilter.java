package vn.edu.qnu.events.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.edu.qnu.events.common.ApiError;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.common.GlobalExceptionHandler;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Blocks authenticated users whose {@code must_change_password} flag is {@code true} from calling
 * business endpoints until they change their password ({@code BUG-BE-02} / {@code R9}).
 *
 * <p>Intentionally NOT annotated with {@code @Component} so Spring Boot does not auto-register it
 * outside the Spring Security filter chain; it is explicitly registered after
 * {@code BearerTokenAuthenticationFilter} in {@code SecurityConfiguration}.
 */
public class MustChangePasswordFilter extends OncePerRequestFilter {

    private static final Set<String> ALLOWED_POST_PATHS = Set.of(
            "/api/v1/auth/change-password",
            "/api/v1/auth/logout",
            "/api/v1/auth/logout-all",
            "/api/v1/auth/login",
            "/api/v1/auth/google",
            "/api/v1/auth/refresh",
            "/api/v1/auth/forgot-password",
            "/api/v1/auth/reset-password",
            "/api/v1/auth/activate"
    );

    private final AppUserRepository appUserRepository;
    private final ObjectMapper objectMapper;

    public MustChangePasswordFilter(AppUserRepository appUserRepository, ObjectMapper objectMapper) {
        this.appUserRepository = appUserRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof Jwt jwt)) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = normalizePath(request);
        if (isAllowlisted(request.getMethod(), path)) {
            filterChain.doFilter(request, response);
            return;
        }

        UUID userId;
        try {
            userId = UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException ex) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean mustChange = appUserRepository.findById(userId)
                .map(AppUser::isMustChangePassword)
                .orElse(false);

        if (mustChange) {
            ApiError error = new ApiError(
                    ErrorCode.PASSWORD_CHANGE_REQUIRED.name(),
                    ErrorCode.PASSWORD_CHANGE_REQUIRED.getDefaultMessage(),
                    Map.of(),
                    GlobalExceptionHandler.resolveTraceId(request),
                    Instant.now()
            );
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType("application/json;charset=UTF-8");
            objectMapper.writeValue(response.getOutputStream(), error);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static String normalizePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null || uri.isEmpty()) {
            return "/";
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        if (uri.length() > 1 && uri.endsWith("/")) {
            uri = uri.substring(0, uri.length() - 1);
        }
        return uri;
    }

    private static boolean isAllowlisted(String method, String path) {
        if (HttpMethod.GET.matches(method)) {
            return "/api/v1/auth/me".equals(path)
                    || "/actuator/health".equals(path)
                    || path.startsWith("/actuator/health/");
        }
        if (HttpMethod.POST.matches(method)) {
            return ALLOWED_POST_PATHS.contains(path);
        }
        return false;
    }
}
