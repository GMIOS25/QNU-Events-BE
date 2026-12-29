package vn.edu.qnu.events.config;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StagingDeploymentConfigTest {

    private static final Path APPLICATION_YML = Path.of("src/main/resources/application.yml");
    private static final Path STAGING_COMPOSE_YML = Path.of("deploy/staging/compose.staging.yaml");
    private static final Path STAGING_ENV_EXAMPLE = Path.of("deploy/staging/.env.staging.example");

    @Test
    void readinessHealthGroupIncludesReadinessStateAndDatabase() throws IOException {
        Map<String, Object> root = loadYaml(APPLICATION_YML);
        Map<String, Object> health = nestedMap(root, "management", "endpoint", "health");

        Map<String, Object> probes = childMap(health, "probes");
        assertThat(probes.get("enabled")).isEqualTo(true);

        Map<String, Object> readiness = nestedMap(health, "group", "readiness");
        String includeRaw = String.valueOf(readiness.get("include"));
        List<String> members = Arrays.stream(includeRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        assertThat(members).contains("readinessState", "db");
    }

    @Test
    void stagingComposeRequiresAuthClientBaseUrlAndChecksReadinessEndpoint() throws IOException {
        Map<String, Object> root = loadYaml(STAGING_COMPOSE_YML);
        Map<String, Object> backend = nestedMap(root, "services", "backend");

        Map<String, Object> environment = childMap(backend, "environment");
        Object baseUrlExpr = environment.get("APP_AUTH_CLIENT_BASE_URL");
        assertThat(baseUrlExpr)
                .isInstanceOf(String.class)
                .isEqualTo("${APP_AUTH_CLIENT_BASE_URL:?APP_AUTH_CLIENT_BASE_URL is required}");
        assertThat(String.valueOf(baseUrlExpr)).doesNotContain("localhost");

        Map<String, Object> healthcheck = childMap(backend, "healthcheck");
        assertThat(String.valueOf(healthcheck.get("test"))).contains("/actuator/health/readiness");
    }

    @Test
    void stagingEnvExampleDefinesHttpsAuthClientBaseUrl() throws IOException {
        List<String> lines = Files.readAllLines(STAGING_ENV_EXAMPLE, StandardCharsets.UTF_8);
        assertThat(lines).contains("APP_AUTH_CLIENT_BASE_URL=https://staging-events.example.edu.vn");
    }

    private static Map<String, Object> loadYaml(Path path) throws IOException {
        Yaml yaml = new Yaml();
        try (InputStream in = Files.newInputStream(path)) {
            return yaml.load(in);
        }
    }

    private static Map<String, Object> nestedMap(Map<String, Object> root, String... keys) {
        Map<String, Object> current = root;
        for (String key : keys) {
            current = childMap(current, key);
        }
        return current;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> childMap(Map<String, Object> parent, String key) {
        Object value = parent.get(key);
        assertThat(value).as("YAML key '%s' should be a map", key).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }
}
