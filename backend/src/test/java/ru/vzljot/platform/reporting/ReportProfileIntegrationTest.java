package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReportProfileIntegrationTest extends IsolatedSchemaTest {
    private static final String SCHEMA = "report_profile_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PATH = "/api/v1/report-profiles";

    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }

    @Test
    void preservesHistoricalVersionsAndRestrictsCatalogAccess() throws Exception {
        var initial = jdbc.queryForObject("SELECT id FROM report_profile WHERE code='TGK01'", UUID.class);
        var next = UUID.randomUUID();
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var reportManager = user("profiles").authorities(new SimpleGrantedAuthority("reports.run"));

        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).with(user("viewer").authorities(new SimpleGrantedAuthority("reports.download"))))
            .andExpect(status().isForbidden());
        mvc.perform(get(PATH).with(reportManager)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$[0].id").value(initial.toString()))
            .andExpect(jsonPath("$[0].definition.compatibility").value("SOURCE_REFERENCE"))
            .andExpect(jsonPath("$[0].definition.configurationKeys[19]").value("scheme.SI-1.header"))
            .andExpect(jsonPath("$[0].definition.combinations.length()").value(18));

        String append = """
            INSERT INTO report_profile (id, code, display_name, version, supersedes_id, reference_commit, definition)
            SELECT ?, ?, display_name, ?, id, reference_commit, definition FROM report_profile WHERE id=?
            """;
        assertThatThrownBy(() -> jdbc.update(append, next, "UNRELATED", 2, initial))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(append, next, "TGK01", 3, initial))
            .isInstanceOf(DataAccessException.class);
        jdbc.update(append, next, "TGK01", 2, initial);
        assertThatThrownBy(() -> jdbc.update("UPDATE report_profile SET display_name='Changed' WHERE id=?", initial))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM report_profile WHERE id=?", next))
            .isInstanceOf(DataAccessException.class);

        mvc.perform(get(PATH).with(reportManager)).andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].version").value(2)).andExpect(jsonPath("$[0].current").value(true));
        mvc.perform(get(PATH + "/" + initial).with(reportManager)).andExpect(status().isOk())
            .andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.current").value(false));
        mvc.perform(get(PATH + "/" + next).with(reportManager)).andExpect(status().isOk())
            .andExpect(jsonPath("$.supersedesId").value(initial.toString()));
        mvc.perform(get(PATH + "/" + UUID.randomUUID()).with(reportManager)).andExpect(status().isNotFound());
    }
}
