package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ru.vzljot.platform.IsolatedSchemaTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ArtifactReadinessIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA = "storage_health_" + UUID.randomUUID().toString().replace("-", "");
    static final Path DIRECTORY = Path.of("target", SCHEMA).toAbsolutePath();
    @Autowired Environment environment;
    @Autowired JdbcTemplate jdbc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv("TEST_POSTGRES_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("TEST_POSTGRES_PASSWORD"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("app.exports.directory", DIRECTORY::toString);
    }

    @Test void publicReadinessFailsForStorageOutageAndRecoversWithoutAffectingLiveness() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var base = "http://127.0.0.1:" + environment.getProperty("local.server.port") + "/actuator/health/";
            assertThat(get(client, base + "readiness").statusCode()).isEqualTo(200);
            assertThat(get(client, base + "storage").body()).isEqualTo("{\"status\":\"UP\"}");
            var publications = DIRECTORY.resolve("readings");
            var held = DIRECTORY.resolve("readings-held");
            Files.move(publications, held);
            try {
                Files.writeString(publications, "simulated storage failure");
                var failed = get(client, base + "readiness");
                assertThat(failed.statusCode()).isEqualTo(503);
                assertThat(failed.body()).contains("DOWN").doesNotContain(DIRECTORY.toString(), "exception", "details");
                assertThat(get(client, base + "liveness").statusCode()).isEqualTo(200);
                var storage = get(client, base + "storage");
                assertThat(storage.statusCode()).isEqualTo(503);
                assertThat(storage.body()).isEqualTo("{\"status\":\"DOWN\"}");
            } finally {
                Files.deleteIfExists(publications);
                Files.move(held, publications);
            }
            assertThat(get(client, base + "readiness").statusCode()).isEqualTo(200);
            var root = base.substring(0, base.indexOf("/actuator"));
            assertThat(get(client, root + "/status/").statusCode()).isEqualTo(302);
            assertThat(get(client, root + "/api/v1/devices").statusCode()).isEqualTo(401);
        }
    }

    private HttpResponse<String> get(HttpClient client, String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    @AfterAll void cleanup() throws Exception {
        stopSchedulers();
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        if (Files.exists(DIRECTORY)) try (var paths = Files.walk(DIRECTORY)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
}
