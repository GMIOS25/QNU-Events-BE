package vn.edu.qnu.events.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiConfigurationTest {

    private final OpenApiConfiguration configuration = new OpenApiConfiguration();

    @Test
    @DisplayName("QE-169: OpenAPI bean khai báo đủ v1 info, security schemes (Bearer JWT + Cookie Refresh) và 16 tags")
    void buildsCompleteOpenApiMetadata() {
        OpenAPI api = configuration.qnuEventsOpenApi("https://staging.events.qnu.edu.vn");

        assertThat(api.getInfo().getTitle()).isEqualTo("QNU Events API");
        assertThat(api.getInfo().getVersion()).isEqualTo("v1");
        assertThat(api.getExternalDocs()).isNotNull();
        assertThat(api.getExternalDocs().getUrl()).contains("openapi-integration-guide.md");

        assertThat(api.getServers()).hasSize(2);
        assertThat(api.getServers().getFirst().getUrl()).isEqualTo("https://staging.events.qnu.edu.vn");

        SecurityScheme bearer = api.getComponents().getSecuritySchemes().get(OpenApiConfiguration.BEARER_AUTH);
        SecurityScheme cookie = api.getComponents().getSecuritySchemes().get(OpenApiConfiguration.REFRESH_COOKIE_AUTH);
        assertThat(bearer).isNotNull();
        assertThat(bearer.getType()).isEqualTo(SecurityScheme.Type.HTTP);
        assertThat(cookie).isNotNull();
        assertThat(cookie.getType()).isEqualTo(SecurityScheme.Type.APIKEY);
        assertThat(cookie.getIn()).isEqualTo(SecurityScheme.In.COOKIE);

        assertThat(api.getTags()).hasSize(16);
    }
}
