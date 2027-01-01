package vn.edu.qnu.events.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.auth.AppUserRepository;
import vn.edu.qnu.events.auth.MustChangePasswordFilter;
import vn.edu.qnu.events.auth.SessionJwtValidator;
import vn.edu.qnu.events.common.ApiError;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.common.GlobalExceptionHandler;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
public class SecurityConfiguration {

    private static final Pattern PUBLISH_PATTERN = Pattern.compile("^/api/v1/events/([^/]+)/publish/?$");

    @Bean
    @Order(2)
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            @Value("${springdoc.api-docs.enabled:false}") boolean docsEnabled,
            AuthenticationEntryPoint authenticationEntryPoint,
            AccessDeniedHandler accessDeniedHandler,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            ObjectProvider<AppUserRepository> appUserRepositoryProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider
    ) throws Exception {
        http.cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .addHeaderWriter(new StaticHeadersWriter(
                                "Permissions-Policy", "camera=(), microphone=(), geolocation=()"))
                        .addHeaderWriter((request, response) -> {
                            String uri = request.getRequestURI();
                            if (uri != null && (uri.startsWith("/api/") || uri.startsWith("/actuator/"))) {
                                response.setHeader("Content-Security-Policy",
                                        "default-src 'none'; frame-ancestors 'none'");
                            }
                        })
                )
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                )
                .authorizeHttpRequests(requests -> {
                    // Public endpoints
                    requests.requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll();
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/google", "/api/v1/auth/refresh",
                            "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password", "/api/v1/auth/activate").permitAll();

                    if (docsEnabled) {
                        requests.requestMatchers(
                                "/v3/api-docs", "/v3/api-docs/**",
                                "/swagger-ui.html", "/swagger-ui/**"
                        ).permitAll();
                    }

                    // Authenticated general endpoints
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/auth/logout", "/api/v1/auth/logout-all").authenticated();
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/auth/me").authenticated();
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/auth/change-password").authenticated();
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/me/notifications").authenticated();
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/activity-categories").authenticated();
                    requests.requestMatchers(HttpMethod.PATCH, "/api/v1/me/notifications/{id}/read", "/api/v1/me/notifications/read-all")
                            .authenticated();

                    // Event calendar by role scope: STUDENT, CVHT or EVENT_OWNER; must precede the {id} rule (UC007 / QE-105; R8: review by @GMIOS25)
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/events/calendar")
                            .hasAnyRole("STUDENT", "CVHT", "EVENT_OWNER");

                    // Event participants roster for the event owner (UC008/UC021 / QE-75; R8: review by @GMIOS25)
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/events/{id}/participants")
                            .hasRole("EVENT_OWNER");

                    // Event attendance CSV/XLSX export: EVENT_OWNER (own events) or SYSTEM_ADMIN (UC027 / QE-63; R8: review by @GMIOS25)
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/events/{id}/export")
                            .hasAnyRole("EVENT_OWNER", "SYSTEM_ADMIN");
                    // Read-only export lookups: admin event picker (SYSTEM_ADMIN) & department dropdown (EVENT_OWNER/SYSTEM_ADMIN) (UC027 / QE-63; R8: review by @GMIOS25)
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/admin/exports/events")
                            .hasRole("SYSTEM_ADMIN");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/exports/departments")
                            .hasAnyRole("EVENT_OWNER", "SYSTEM_ADMIN");

                    // Event listing & viewing: STUDENT or EVENT_OWNER only. CVHT reads assigned-class events through
                    // the calendar; EventService has no data scope for CVHT or CLASS_REPRESENTATIVE.
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/events", "/api/v1/events/{id}")
                            .hasAnyRole("STUDENT", "EVENT_OWNER");

                    // Event management: EVENT_OWNER
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/events").hasRole("EVENT_OWNER");
                    requests.requestMatchers(HttpMethod.PUT, "/api/v1/events/{id}").hasRole("EVENT_OWNER");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/events/{id}/preview").hasRole("EVENT_OWNER");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/events/{id}/publish").hasRole("EVENT_OWNER");
                    requests.requestMatchers(HttpMethod.PATCH, "/api/v1/events/{id}/state").hasRole("EVENT_OWNER");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/events/{id}/cancel").hasRole("EVENT_OWNER");
                    requests.requestMatchers(HttpMethod.DELETE, "/api/v1/events/{id}").hasRole("EVENT_OWNER");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/events/{id}/qr").hasRole("EVENT_OWNER");
                    // SYSTEM_ADMIN cũng cần danh sách lớp cho màn phân công BCS/CVHT
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/classes").hasAnyRole("EVENT_OWNER", "SYSTEM_ADMIN");

                    // Class assignments for BCS / CVHT: SYSTEM_ADMIN
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/admin/class-assignments").hasRole("SYSTEM_ADMIN");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/admin/class-assignments/bcs", "/api/v1/admin/class-assignments/advisor")
                            .hasRole("SYSTEM_ADMIN");
                    requests.requestMatchers(HttpMethod.DELETE, "/api/v1/admin/class-assignments/bcs/{id}", "/api/v1/admin/class-assignments/advisor/{id}")
                            .hasRole("SYSTEM_ADMIN");

                    // Account management (roles, lock): SYSTEM_ADMIN (UC002 / QE-35; R8: review by @GMIOS25)
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/admin/users", "/api/v1/admin/users/{id}")
                            .hasRole("SYSTEM_ADMIN");
                    requests.requestMatchers(HttpMethod.POST,
                            "/api/v1/admin/users/{id}/grant-role",
                            "/api/v1/admin/users/{id}/revoke-role",
                            "/api/v1/admin/users/{id}/lock",
                            "/api/v1/admin/users/{id}/unlock"
                    ).hasRole("SYSTEM_ADMIN");

                    // Activation / reset links and the department list for account management (UC002 / QE-73; R8: review by @GMIOS25)
                    requests.requestMatchers(HttpMethod.POST,
                            "/api/v1/admin/users/{id}/activation-link",
                            "/api/v1/admin/users/{id}/reset-link"
                    ).hasRole("SYSTEM_ADMIN");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/admin/departments").hasRole("SYSTEM_ADMIN");

                    // Student CSV/XLSX import & template download: SYSTEM_ADMIN (UC025 / QE-62)
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/admin/imports/students").hasRole("SYSTEM_ADMIN");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/admin/imports/students/template").hasRole("SYSTEM_ADMIN");

                    // Academic catalog CSV/XLSX import & template download: SYSTEM_ADMIN (UC026 / QE-104; R8: review by @GMIOS25)
                    requests.requestMatchers(HttpMethod.POST,
                            "/api/v1/admin/imports/departments",
                            "/api/v1/admin/imports/specializations",
                            "/api/v1/admin/imports/intake-programs",
                            "/api/v1/admin/imports/classes"
                    ).hasRole("SYSTEM_ADMIN");
                    requests.requestMatchers(HttpMethod.GET,
                            "/api/v1/admin/imports/departments/template",
                            "/api/v1/admin/imports/specializations/template",
                            "/api/v1/admin/imports/intake-programs/template",
                            "/api/v1/admin/imports/classes/template"
                    ).hasRole("SYSTEM_ADMIN");

                    // Audit log search: SYSTEM_ADMIN, read-only (UC028 / QE-23, QE-207; R8: review by @GMIOS25)
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/admin/audit-logs", "/api/v1/admin/audit-logs/actions")
                            .hasRole("SYSTEM_ADMIN");

                    // Student registration & attendance: STUDENT
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/events/{id}/registrations").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/events/{id}/registrations/me").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.DELETE, "/api/v1/events/{id}/registrations/me").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/events/{id}/attendance/qr").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/events/{id}/attendance/gps").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/events/{id}/attendance/evidence").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/events/{id}/attendance/proxy").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/events/{id}/attendance/offline-sync").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/events/{id}/attendance/me").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/me/history").hasRole("STUDENT");

                    // Evidence review: CLASS_REPRESENTATIVE (QE-43 / UC020)
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/review/evidences").hasRole("CLASS_REPRESENTATIVE");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/review/evidences/events").hasRole("CLASS_REPRESENTATIVE");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/review/evidences/{id}/approve").hasRole("CLASS_REPRESENTATIVE");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/review/evidences/{id}/reject").hasRole("CLASS_REPRESENTATIVE");
                    // Evidence file proxy: per-request scope check in EvidenceFileService (QE-24 / QE-161)
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/review/evidences/{id}/file")
                            .hasAnyRole("STUDENT", "CLASS_REPRESENTATIVE", "CVHT", "EVENT_OWNER");

                    // Student appeals: round 1, round 2 escalation & own list (QE-59 / QE-155)
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/events/{id}/appeals").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/appeals/{id}/escalate").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/me/appeals").hasRole("STUDENT");

                    // Appeal review queues & decisions: CVHT round 1, EVENT_OWNER round 2 / NO_SHOW_WAIVER (QE-60 / QE-158)
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/advisor/appeals").hasRole("CVHT");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/advisor/appeals/{id}/decide").hasRole("CVHT");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/owner/appeals").hasRole("EVENT_OWNER");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/owner/appeals/{id}/decide").hasRole("EVENT_OWNER");

                    // No-show restriction student lookup, owner queue & manual lift (QE-14 / UC014, QE-226; R8: review by @GMIOS25)
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/me/restrictions").hasRole("STUDENT");
                    requests.requestMatchers(HttpMethod.GET, "/api/v1/owner/restrictions").hasRole("EVENT_OWNER");
                    requests.requestMatchers(HttpMethod.POST, "/api/v1/restrictions/{id}/lift").hasRole("EVENT_OWNER");

                    // Deny all other requests
                    requests.anyRequest().denyAll();
                });

        AppUserRepository appUserRepository = appUserRepositoryProvider.getIfAvailable();
        if (appUserRepository != null) {
            ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(SecurityConfiguration::createFallbackObjectMapper);
            http.addFilterAfter(
                    new MustChangePasswordFilter(appUserRepository, objectMapper),
                    BearerTokenAuthenticationFilter.class
            );
        }

        return http.build();
    }

    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            List<String> roles = jwt.getClaimAsStringList("roles");
            if (roles == null) {
                return Collections.emptyList();
            }
            return roles.stream()
                    .map(r -> r.startsWith("ROLE_") ? r : "ROLE_" + r)
                    .map(SimpleGrantedAuthority::new)
                    .collect(Collectors.toList());
        });
        return converter;
    }

    public static final String DEV_FALLBACK_JWT_SECRET =
            "qnu-events-dev-secret-key-must-be-at-least-256-bits-long-for-hmac-sha256!";
    private static final int MIN_JWT_SECRET_BYTES = 32;
    private static final List<String> PLACEHOLDER_SECRET_MARKERS = List.of(
            "REPLACE_WITH",
            "CHANGE_ME",
            "CHANGEME",
            "PLACEHOLDER",
            "YOUR_SECRET",
            "EXAMPLE_SECRET"
    );

    @Bean
    JwtDecoder jwtDecoder(
            @Value("${app.security.jwt-secret:}") String jwtSecret,
            Environment environment,
            ObjectProvider<SessionJwtValidator> sessionJwtValidatorProvider
    ) {
        String secret = resolveJwtSecret(jwtSecret, environment);
        SecretKey key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).build();
        sessionJwtValidatorProvider.ifAvailable(validator -> {
            OAuth2TokenValidator<Jwt> withSession = new DelegatingOAuth2TokenValidator<>(
                    new JwtTimestampValidator(),
                    validator
            );
            decoder.setJwtValidator(withSession);
        });
        return decoder;
    }

    public static boolean isPlaceholderSecret(String secret) {
        if (secret == null || secret.isBlank()) {
            return false;
        }
        String upper = secret.toUpperCase(Locale.ROOT);
        for (String marker : PLACEHOLDER_SECRET_MARKERS) {
            if (upper.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    public static String resolveJwtSecret(String jwtSecret, Environment environment) {
        String trimmed = jwtSecret != null ? jwtSecret.trim() : "";
        if (isPlaceholderSecret(trimmed)) {
            throw new IllegalStateException(
                    "JWT_SECRET không được sử dụng giá trị giữ chỗ (placeholder). Hãy đặt khóa ngẫu nhiên >= 32 byte."
            );
        }
        if (!trimmed.isEmpty() && trimmed.getBytes(StandardCharsets.UTF_8).length >= MIN_JWT_SECRET_BYTES) {
            return trimmed;
        }
        if (environment != null && environment.acceptsProfiles(Profiles.of("dev", "demo", "test"))) {
            return DEV_FALLBACK_JWT_SECRET;
        }
        throw new IllegalStateException("JWT_SECRET phải có ít nhất 32 byte khi chạy ngoài profile dev/demo/test.");
    }

    private static ObjectMapper createFallbackObjectMapper() {
        return new ObjectMapper()
                .findAndRegisterModules()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @Bean
    AuthenticationEntryPoint authenticationEntryPoint(ObjectProvider<ObjectMapper> objectMapperProvider) {
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(SecurityConfiguration::createFallbackObjectMapper);
        return (request, response, authException) -> {
            String traceId = GlobalExceptionHandler.resolveTraceId(request);
            ErrorCode errorCode = resolveAuthenticationErrorCode(authException);
            ApiError error = new ApiError(
                    errorCode.name(),
                    errorCode.getDefaultMessage(),
                    Map.of(),
                    traceId,
                    Instant.now()
            );
            writeJsonError(response, HttpStatus.UNAUTHORIZED, error, objectMapper);
        };
    }

    private static ErrorCode resolveAuthenticationErrorCode(AuthenticationException authException) {
        if (authException == null) {
            return ErrorCode.UNAUTHENTICATED;
        }
        if (authException.getCause() instanceof JwtValidationException jwtValidationException) {
            for (OAuth2Error oauthError : jwtValidationException.getErrors()) {
                String code = oauthError.getErrorCode();
                String desc = oauthError.getDescription();
                if ("session_revoked".equalsIgnoreCase(code)
                        || "user_locked".equalsIgnoreCase(code)
                        || containsIgnoreCase(desc, "SESSION_REVOKED")) {
                    return ErrorCode.SESSION_REVOKED;
                }
                if ("session_expired".equalsIgnoreCase(code)
                        || containsIgnoreCase(desc, "SESSION_EXPIRED")
                        || containsIgnoreCase(desc, "Jwt expired")) {
                    return ErrorCode.SESSION_EXPIRED;
                }
            }
        }
        String message = authException.getMessage();
        if (containsIgnoreCase(message, "SESSION_REVOKED") || containsIgnoreCase(message, "session_revoked")) {
            return ErrorCode.SESSION_REVOKED;
        }
        if (containsIgnoreCase(message, "SESSION_EXPIRED")
                || containsIgnoreCase(message, "session_expired")
                || containsIgnoreCase(message, "Jwt expired")) {
            return ErrorCode.SESSION_EXPIRED;
        }
        return ErrorCode.UNAUTHENTICATED;
    }

    private static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase().contains(needle.toLowerCase());
    }

    @Bean
    AccessDeniedHandler accessDeniedHandler(ObjectProvider<ObjectMapper> objectMapperProvider, ObjectProvider<AuditService> auditServiceProvider) {
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(SecurityConfiguration::createFallbackObjectMapper);
        return (request, response, accessDeniedException) -> {
            String traceId = GlobalExceptionHandler.resolveTraceId(request);
            String path = request.getRequestURI();

            Matcher matcher = PUBLISH_PATTERN.matcher(path);
            if (matcher.matches()) {
                String eventId = matcher.group(1);
                auditServiceProvider.ifAvailable(auditService -> {
                    try {
                        UUID actorId = null;
                        String actorRole = "ANONYMOUS";
                        Authentication auth = (Authentication) request.getUserPrincipal();
                        if (auth != null) {
                            if (auth.getPrincipal() instanceof Jwt jwt) {
                                actorId = UUID.fromString(jwt.getSubject());
                            }
                            actorRole = auth.getAuthorities().stream()
                                    .map(a -> a.getAuthority().replace("ROLE_", ""))
                                    .findFirst()
                                    .orElse("AUTHENTICATED");
                        }
                        auditService.record(
                                actorId,
                                actorRole,
                                "EVENT_PUBLISH_DENIED",
                                "EVENT",
                                eventId,
                                "DENIED",
                                "FORBIDDEN",
                                Map.of("path", path),
                                traceId
                        );
                    } catch (Exception ignored) {
                    }
                });
            }

            ApiError error = new ApiError(
                    ErrorCode.FORBIDDEN.name(),
                    ErrorCode.FORBIDDEN.getDefaultMessage(),
                    Map.of(),
                    traceId,
                    Instant.now()
            );
            writeJsonError(response, HttpStatus.FORBIDDEN, error, objectMapper);
        };
    }

    private static void writeJsonError(
            HttpServletResponse response,
            HttpStatus status,
            ApiError error,
            ObjectMapper objectMapper
    ) throws IOException {
        response.setStatus(status.value());
        response.setContentType("application/json;charset=UTF-8");
        objectMapper.writeValue(response.getOutputStream(), error);
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins:}") List<String> allowedOrigins) {
        if (allowedOrigins != null && allowedOrigins.stream().anyMatch(origin -> "*".equals(origin.trim()))) {
            throw new IllegalStateException("CORS allowed-origins không được phép chứa '*' khi bật allowCredentials.");
        }
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(allowedOrigins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of(
                "Authorization", "Content-Type", "Idempotency-Key",
                "X-Request-Id", "X-Trace-Id", "X-XSRF-TOKEN"
        ));
        configuration.setExposedHeaders(List.of("X-Request-Id", "X-Trace-Id", "Content-Disposition", "X-Export-Row-Count"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }
}
