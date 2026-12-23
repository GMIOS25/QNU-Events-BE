package vn.edu.qnu.events.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MustChangePasswordFilterTest {

    @Mock
    private AppUserRepository appUserRepository;

    @Mock
    private FilterChain filterChain;

    private final ObjectMapper objectMapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private MustChangePasswordFilter filter;
    private UUID userId;

    @BeforeEach
    void setUp() {
        filter = new MustChangePasswordFilter(appUserRepository, objectMapper);
        userId = UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(UUID id) {
        Jwt jwt = Jwt.withTokenValue("fake-token")
                .header("alg", "HS256")
                .subject(id.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_STUDENT")))
        );
    }

    private AppUser userWithMustChange(boolean mustChange) {
        AppUser user = new AppUser(userId, "sv_test", "$2a$12$hash", "SV Test", null, null, Set.of("STUDENT"));
        user.setMustChangePassword(mustChange);
        return user;
    }

    @Test
    void passesThroughUnauthenticatedRequestsWithoutQueryingRepository() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/events");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        verifyNoInteractions(appUserRepository);
    }

    @Test
    void passesThroughBusinessRequestWhenMustChangePasswordIsFalse() throws Exception {
        authenticateAs(userId);
        when(appUserRepository.findById(userId)).thenReturn(Optional.of(userWithMustChange(false)));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/events");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /api/v1/events",
            "POST, /api/v1/events/11111111-1111-1111-1111-111111111111/registrations",
            "GET, /api/v1/admin/users"
    })
    void blocksBusinessEndpointsWith403WhenMustChangePasswordIsTrue(String method, String path) throws Exception {
        authenticateAs(userId);
        when(appUserRepository.findById(userId)).thenReturn(Optional.of(userWithMustChange(true)));

        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(403);
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.get("code").asText()).isEqualTo("PASSWORD_CHANGE_REQUIRED");
        assertThat(body.get("traceId").asText()).isNotBlank();
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /api/v1/auth/me",
            "GET, /api/v1/auth/me/",
            "POST, /api/v1/auth/change-password",
            "POST, /api/v1/auth/logout",
            "POST, /api/v1/auth/logout-all",
            "OPTIONS, /api/v1/events"
    })
    void allowsWhitelistedAuthAndPreflightRequestsWithoutBlocking(String method, String path) throws Exception {
        authenticateAs(userId);

        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        verifyNoInteractions(appUserRepository);
    }
}
