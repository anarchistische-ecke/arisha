package ru.vzljot.platform.administration;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.integration.IntegrationProperties;

@RestController
@RequestMapping("/api/v1/administration/integration-health")
class IntegrationHealthController {
    private final JdbcTemplate jdbc;
    private final IntegrationProperties properties;
    private final boolean sheetShadowEnabled;

    IntegrationHealthController(JdbcTemplate jdbc, IntegrationProperties properties,
            @Value("${app.sheet-shadow.enabled:false}") boolean sheetShadowEnabled) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.sheetShadowEnabled = sheetShadowEnabled;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('integrations.manage')")
    IntegrationHealthResponse health() {
        var capabilities = jdbc.query("""
                SELECT integration, capability_code, state, evidence::text, checked_at
                FROM integration_capability ORDER BY integration, capability_code
                """, (rs, rowNum) -> new Capability(
                rs.getString("integration"), rs.getString("capability_code"), rs.getString("state"),
                rs.getString("evidence"), rs.getTimestamp("checked_at").toInstant()));
        var installations = jdbc.query("""
                SELECT id, installation_code, product_version, schema_fingerprint, recognized_mapping_version,
                       last_capability_discovery_at, last_successful_connection_at,
                       id = '10000000-0000-0000-0000-000000000001' AS synthetic
                FROM vzljot_installation ORDER BY installation_code
                """, (rs, row) -> new Installation(rs.getObject("id", UUID.class), rs.getString("installation_code"),
                rs.getBoolean("synthetic"), rs.getString("product_version"), rs.getString("schema_fingerprint"),
                rs.getString("recognized_mapping_version"),
                rs.getTimestamp("last_capability_discovery_at") == null ? null : rs.getTimestamp("last_capability_discovery_at").toInstant(),
                rs.getBoolean("synthetic") || rs.getTimestamp("last_successful_connection_at") == null
                        ? null : rs.getTimestamp("last_successful_connection_at").toInstant()));
        return new IntegrationHealthResponse(
                properties.vzljotReadEnabled(),
                properties.vzljotWriteEnabled(),
                properties.googleSheetsEnabled(),
                sheetShadowEnabled,
                capabilities, installations);
    }

    record IntegrationHealthResponse(boolean vzljotReadEnabled, boolean vzljotWriteEnabled,
                                     boolean googleSheetsEnabled, boolean sheetShadowEnabled, List<Capability> capabilities,
                                     List<Installation> installations) {}
    record Capability(String integration, String capability, String state, String evidence, Instant checkedAt) {}
    record Installation(UUID id, String code, boolean synthetic, String productVersion, String schemaFingerprint,
                        String mappingVersion, Instant lastDiscoveryAt, Instant lastSuccessfulConnectionAt) {}
}
