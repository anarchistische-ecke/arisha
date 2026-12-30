package ru.vzljot.platform.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false"})
@ActiveProfiles("dev")
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Transactional
class IntegrationHealthIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA = "health_test_" + UUID.randomUUID().toString().replace("-", "");
    @Autowired JdbcTemplate jdbc;
    @Autowired IntegrationStatusService service;
    @Autowired WebApplicationContext context;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll
    void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }

    @Test
    void viewerGetsSanitizedSnapshotButCannotReadDiagnosticEvidence() throws Exception {
        jdbc.update("UPDATE integration_capability SET evidence = '{\"endpoint\":\"sensitive-internal-host\"}'::jsonb");
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/integration-health")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/integration-health").with(user("no-permission"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/integration-health").with(user("viewer").authorities(new SimpleGrantedAuthority("inventory.read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.snapshot.recordCount").value(18))
                .andExpect(jsonPath("$.snapshot.syntheticRecordCount").value(18))
                .andExpect(jsonPath("$.snapshot.origin").value("SYNTHETIC"))
                .andExpect(jsonPath("$.state").value("DISABLED"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("sensitive-internal-host"))))
                .andExpect(jsonPath("$.capabilities").doesNotExist()).andExpect(jsonPath("$.installations").doesNotExist());
        mvc.perform(get("/api/v1/administration/integration-health").with(user("viewer").authorities(new SimpleGrantedAuthority("inventory.read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/administration/integration-health").with(user("admin").authorities(new SimpleGrantedAuthority("integrations.manage"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.installations[0].synthetic").value(true))
                .andExpect(jsonPath("$.sheetShadowEnabled").value(false))
                .andExpect(jsonPath("$.installations[0].schemaFingerprint").value("1".repeat(64)))
                .andExpect(jsonPath("$.installations[0].lastSuccessfulConnectionAt").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("sensitive-internal-host")));
    }

    @Test
    void connectionProbeIsRestrictedToIntegrationAdministrators() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var path = "/api/v1/administration/vzljot-connection";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).with(user("viewer").authorities(new SimpleGrantedAuthority("inventory.read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(path).with(user("admin").authorities(new SimpleGrantedAuthority("integrations.manage"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("DISABLED"));
    }

    @Test
    void oldRowCannotBeHiddenByNewerRowsAndInactiveRowsAreExcluded() {
        jdbc.update("UPDATE vz_device_ref SET observed_at = now() - interval '11 minutes' WHERE external_device_id = 1101");
        assertThat(service.status().state()).isEqualTo("STALE");
        jdbc.update("UPDATE vz_device_ref SET active = false WHERE external_device_id = 1101");
        var fresh = service.status();
        assertThat(fresh.snapshot().freshness()).isEqualTo("FRESH");
        assertThat(fresh.snapshot().recordCount()).isEqualTo(17);
    }

    @Test
    void emptyDatabaseReturnsEmptySnapshotWithExplicitNullDates() throws Exception {
        for (var table : java.util.List.of("vz_address_ref", "vz_node_ref", "vz_measure_scheme_ref", "vz_device_ref", "vz_node_equip_ref"))
            jdbc.update("UPDATE " + table + " SET active = false");
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/integration-health").with(user("viewer").authorities(new SimpleGrantedAuthority("inventory.read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.snapshot.origin").value("EMPTY"))
                .andExpect(jsonPath("$.snapshot.freshness").value("EMPTY"))
                .andExpect(jsonPath("$.snapshot.recordCount").value(0))
                .andExpect(jsonPath("$.snapshot.oldestObservedAt").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void mixedInstallationsCannotLoseSyntheticLabel() {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO vzljot_installation(id, installation_code, created_at, updated_at)
                VALUES (?, 'real-snapshot-test', now(), now())
                """, id);
        jdbc.update("UPDATE vz_device_ref SET installation_id = ? WHERE external_device_id = 1104", id);
        var snapshot = service.status().snapshot();
        assertThat(snapshot.origin()).isEqualTo("MIXED");
        assertThat(snapshot.recordCount()).isEqualTo(18);
        assertThat(snapshot.syntheticRecordCount()).isEqualTo(17);
    }
}
