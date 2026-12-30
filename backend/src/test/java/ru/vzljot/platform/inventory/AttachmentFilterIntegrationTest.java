package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.ApiException;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false",
        "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities = "inventory.read")
@Transactional
class AttachmentFilterIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA = "attachments_test_" + UUID.randomUUID().toString().replace("-", "");
    @Autowired InventoryService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @MockitoBean ReassignmentDependencySource dependencySource;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }

    @Test void partitionsCurrentAttachmentsAndPreservesLegacyFilters() {
        var none = service.devices(null, null, null, "UNATTACHED", null, 50, null, null);
        var single = service.devices(null, null, null, "SINGLE", null, 50, null, null);
        var multiple = service.devices(null, null, null, "MULTIPLE", null, 50, null, null);
        assertThat(none.totalEstimate()).isEqualTo(1);
        assertThat(single.totalEstimate()).isEqualTo(2);
        assertThat(multiple.totalEstimate()).isEqualTo(1);
        assertThat(multiple.items()).allSatisfy(d -> assertThat(d.attachmentCount()).isGreaterThan(1));
        assertThat(service.devices(null, null, true, null, null, 50, null, null).totalEstimate()).isEqualTo(3);
        assertThat(service.devices(null, null, false, null, null, 50, null, null).items()).isEqualTo(none.items());
    }

    @Test void paginationAndSearchUseSamePredicateAsCount() {
        var first = service.devices(null, null, null, "SINGLE", null, 1, null, null);
        var second = service.devices(null, null, null, "SINGLE", first.nextCursor(), 1, null, null);
        assertThat(first.totalEstimate()).isEqualTo(2);
        assertThat(second.totalEstimate()).isEqualTo(2);
        assertThat(first.items()).hasSize(1);
        assertThat(second.items()).hasSize(1);
        assertThat(second.items().getFirst().id()).isNotEqualTo(first.items().getFirst().id());
        assertThat(second.nextCursor()).isNull();
        var conflict = service.devices(null, null, null, "MULTIPLE", null, 50, null, null).items().getFirst();
        assertThat(service.devices(conflict.serial(), conflict.type(), null, "MULTIPLE", null, 50, null, null).items()).containsExactly(conflict);
        assertThat(service.devices(conflict.serial(), conflict.type(), null, "SINGLE", null, 50, null, null).totalEstimate()).isZero();
    }

    @Test void exhaustedFilteredPageKeepsTotalInBothDirections() {
        for (String direction : List.of("asc", "desc")) {
            var matches = service.devices(null, null, null, "SINGLE", null, 50, null, direction);
            assertThat(matches.items()).hasSize(2);
            var last = matches.items().getLast();
            var cursor = PageCursor.encode(last.name().toLowerCase(Locale.ROOT), last.id(),
                    RegistryOrder.from(direction).scope("devices"));
            var page = service.devices(null, null, null, "SINGLE", cursor, 50, null, direction);
            assertThat(page.items()).isEmpty();
            assertThat(page.nextCursor()).isNull();
            assertThat(page.totalEstimate()).isEqualTo(2);

            var multi = service.devices(null, null, null, "MULTIPLE", null, 50, null, direction)
                    .items().getFirst();
            var singleMatchCursor = PageCursor.encode(multi.name().toLowerCase(Locale.ROOT), multi.id(),
                    RegistryOrder.from(direction).scope("devices"));
            var afterMatch = service.devices(multi.serial(), multi.type(), null, "MULTIPLE",
                    singleMatchCursor, 50, null, direction);
            assertThat(afterMatch.items()).isEmpty();
            assertThat(afterMatch.nextCursor()).isNull();
            assertThat(afterMatch.totalEstimate()).isEqualTo(1);
        }
    }

    @Test void noMatchingRowsReturnsZeroTotalAndNoItems() {
        var page = service.devices("no-such-device-query-xyz", null, null, "SINGLE", null, 50, null, "asc");
        assertThat(page.items()).isEmpty();
        assertThat(page.nextCursor()).isNull();
        assertThat(page.totalEstimate()).isZero();
    }

    @Test void uuteWithoutActiveDevicesRetainsDetailAndReturnsAnEmptyDevicePage() {
        var id = jdbc.queryForObject("""
                SELECT ub.id FROM uute_binding ub
                JOIN vz_node_equip_ref ne ON ne.node_id = ub.node_id AND ne.active
                JOIN vz_device_ref d ON d.id = ne.device_id AND d.active
                ORDER BY ub.id LIMIT 1
                """, UUID.class);
        var before = service.uute(id);
        assertThat(before.devices()).isNotEmpty();
        assertThat(service.devicesForUute(id).items()).isEqualTo(before.devices());
        jdbc.update("UPDATE vz_node_equip_ref SET active=false WHERE node_id=?", before.node().id());
        var after = service.uute(id);
        assertThat(after.devices()).isEmpty();
        assertThat(after.id()).isEqualTo(before.id());
        assertThat(after.node()).isEqualTo(before.node());
        assertThat(after.meteringScheme()).isEqualTo(before.meteringScheme());
        assertThat(after.reference()).isEqualTo(before.reference());
        assertThat(service.devicesForUute(id).items()).isEmpty();
    }

    @Test void inactiveLinksDoNotCreateConflicts() {
        var conflict = service.devices(null, null, null, "MULTIPLE", null, 50, null, null).items().getFirst();
        jdbc.update("UPDATE vz_node_equip_ref SET active=false WHERE id=(SELECT id FROM vz_node_equip_ref WHERE device_id=? AND active LIMIT 1)", conflict.id());
        assertThat(service.devices(null, null, null, "MULTIPLE", null, 50, null, null).items()).isEmpty();
        assertThat(service.devices(null, null, null, "SINGLE", null, 50, null, null).items()).extracting(InventoryModels.DeviceSummary::id).contains(conflict.id());
    }

    @Test void httpValidatesAmbiguousOrUnknownFilters() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/devices").param("attachmentState", "MULTIPLE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalEstimate").value(1)).andExpect(jsonPath("$.items[0].attachmentCount").value(2));
        mvc.perform(get("/api/v1/devices").param("attachmentState", "OTHER")).andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/v1/devices").param("attachmentState", "MULTIPLE").param("attached", "true"))
                .andExpect(status().isUnprocessableEntity());
    }
    @Test void reassignmentPreviewKeepsKnownDependenciesAndRequiresSourceEvidence() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String device = "50000000-0000-0000-0000-000000000002";
        String route = "/api/v1/devices/" + device + "/reassignment-preview";
        String body = """
            {"destinationId":"70000000-0000-0000-0000-000000000001",
              "effectiveAt":"2026-12-01T12:00:00Z","reason":"Reviewed destination"}
            """;
        when(dependencySource.inspect(UUID.fromString("10000000-0000-0000-0000-000000000001"), 1102, 501))
            .thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "FIXTURE_OFFLINE", "Offline fixture"));
        when(dependencySource.inspect(UUID.fromString("10000000-0000-0000-0000-000000000001"), 1104, 501))
            .thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "FIXTURE_OFFLINE", "Offline fixture"));
        var manager = user("manager").authorities(new SimpleGrantedAuthority("device.reassign"));
        mvc.perform(post(route).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isForbidden());
        mvc.perform(post(route).with(manager).contentType("application/json").content(body))
            .andExpect(status().isForbidden());
        mvc.perform(post(route).with(manager).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.state").value("SOURCE_REVIEW_REQUIRED"))
            .andExpect(jsonPath("$.currentAttachments.length()").value(2))
            .andExpect(jsonPath("$.retainedAttachment.externalLinkId").value(902))
            .andExpect(jsonPath("$.removedAttachments[0].externalLinkId").value(904))
            .andExpect(jsonPath("$.addsDestination").value(false))
            .andExpect(jsonPath("$.parameterEvidence").value("SOURCE_UNAVAILABLE"))
            .andExpect(jsonPath("$.confirmationAvailable").value(false));

        jdbc.update("UPDATE vz_measure_scheme_ref SET external_node_equip_id=904 WHERE external_measure_scheme_id=802");
        mvc.perform(post(route).with(manager).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("BLOCKED_BY_SCHEME"))
            .andExpect(jsonPath("$.blockingSchemes[0].externalSchemeId").value(802));
        jdbc.update("UPDATE vz_measure_scheme_ref SET external_node_equip_id=902 WHERE external_measure_scheme_id=802");
        mvc.perform(post(route).with(manager).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("SNAPSHOT_INCONSISTENT"))
            .andExpect(jsonPath("$.blockingSchemes[0].externalSchemeId").value(802));

        mvc.perform(post(route).with(manager).with(csrf()).contentType("application/json")
                .content(body.replace("000000000001", "000000000003")))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REASSIGNMENT_DESTINATION_UNAVAILABLE"));
        mvc.perform(post("/api/v1/devices/50000000-0000-0000-0000-000000000001/reassignment-preview")
                .with(manager).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("NO_CHANGE"));
        mvc.perform(post("/api/v1/devices/50000000-0000-0000-0000-000000000004/reassignment-preview")
                .with(manager).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.addsDestination").value(true))
            .andExpect(jsonPath("$.removedAttachments.length()").value(0));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vz_node_equip_ref WHERE device_id=? AND active",
            Integer.class, UUID.fromString(device))).isEqualTo(2);
    }

    @Test void reassignmentSourceReviewFindsParametersAndRefusesChangedAttachments() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var installation = UUID.fromString("10000000-0000-0000-0000-000000000001");
        var checked = Instant.parse("2026-12-01T12:00:00Z");
        var retained = new ReassignmentDependencySource.Link(902, 501, false, false, false);
        var parameter = new ReassignmentDependencySource.Link(904, 502, false, true, false);
        var clear = new ReassignmentDependencySource.Link(904, 502, false, false, false);
        when(dependencySource.inspect(installation, 1102, 501)).thenReturn(
            new ReassignmentDependencySource.Evidence(true, List.of(retained, parameter), checked),
            new ReassignmentDependencySource.Evidence(true, List.of(retained), checked),
            new ReassignmentDependencySource.Evidence(true, List.of(retained, clear), checked),
            new ReassignmentDependencySource.Evidence(true,
                List.of(retained, new ReassignmentDependencySource.Link(904, 502, true, false, true)), checked),
            new ReassignmentDependencySource.Evidence(true,
                List.of(retained, new ReassignmentDependencySource.Link(904, 502, true, false, false)), checked));
        String route = "/api/v1/devices/50000000-0000-0000-0000-000000000002/reassignment-preview";
        String body = """
            {"destinationId":"70000000-0000-0000-0000-000000000001",
              "effectiveAt":"2026-12-01T12:00:00Z","reason":"Reviewed destination"}
            """;
        var manager = user("manager").authorities(new SimpleGrantedAuthority("device.reassign"));
        Supplier<MockHttpServletRequestBuilder> request = () ->
            post(route).with(manager).with(csrf()).contentType("application/json").content(body);
        mvc.perform(request.get()).andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("BLOCKED_BY_PARAMETER"))
            .andExpect(jsonPath("$.sourceCheckedAt").value(checked.toString()))
            .andExpect(jsonPath("$.blockingParameterLinks[0].externalLinkId").value(904))
            .andExpect(jsonPath("$.confirmationAvailable").value(false));
        mvc.perform(request.get()).andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("SOURCE_CHANGED"))
            .andExpect(jsonPath("$.parameterEvidence").value("SOURCE_MISMATCH"));
        mvc.perform(request.get()).andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("SOURCE_DEPENDENCIES_CHECKED"))
            .andExpect(jsonPath("$.parameterEvidence").value("SOURCE_VERIFIED"))
            .andExpect(jsonPath("$.confirmationAvailable").value(false));
        mvc.perform(request.get()).andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("SOURCE_INCONSISTENT"));
        mvc.perform(request.get()).andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("BLOCKED_BY_SCHEME"))
            .andExpect(jsonPath("$.blockingSourceSchemeLinks[0].externalLinkId").value(904));
    }

    private java.util.List<UUID> collectDeviceIds(String direction) {
        var ids = new java.util.ArrayList<UUID>();
        String cursor = null;
        do {
            var page = service.devices(null, null, null, null, cursor, 1, "name", direction);
            ids.addAll(page.items().stream().map(InventoryModels.DeviceSummary::id).toList());
            cursor = page.nextCursor();
            assertThat(ids.size()).isLessThanOrEqualTo(4);
            assertThat(page.totalEstimate()).isEqualTo(4);
        } while (cursor != null);
        return ids;
    }
    private java.util.List<UUID> collectUuteIds(String direction) {
        var ids = new java.util.ArrayList<UUID>();
        String cursor = null;
        do {
            var page = service.uutes(null, null, null, null, cursor, 1, "address", direction);
            ids.addAll(page.items().stream().map(InventoryModels.UuteSummary::id).toList());
            cursor = page.nextCursor();
            assertThat(ids.size()).isLessThanOrEqualTo(3);
            assertThat(page.totalEstimate()).isEqualTo(3);
        } while (cursor != null);
        return ids;
    }
    @Test void reverseRegistryPaginationVisitsEachRowExactlyOnce() {
        assertThat(collectDeviceIds("desc")).containsExactlyElementsOf(collectDeviceIds("asc").reversed());
        assertThat(collectUuteIds("desc")).containsExactlyElementsOf(collectUuteIds("asc").reversed());
    }
    @Test void equalNamesAndAddressesUseStableIdTiebreakersInBothDirections() {
        jdbc.update("UPDATE vz_device_ref SET name='Equal'");
        jdbc.update("UPDATE vz_address_ref SET canonical_full_path='Equal'");
        var devices = collectDeviceIds("asc");
        var uutes = collectUuteIds("asc");
        assertThat(devices).hasSize(4).doesNotHaveDuplicates();
        assertThat(uutes).hasSize(3).doesNotHaveDuplicates();
        assertThat(collectDeviceIds("desc")).containsExactlyElementsOf(devices.reversed());
        assertThat(collectUuteIds("desc")).containsExactlyElementsOf(uutes.reversed());
    }
    @Test void httpRejectsCursorFromOtherSortDirectionOrRegistry() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var cursor = service.devices(null, null, null, null, null, 1, "name", "desc").nextCursor();
        mvc.perform(get("/api/v1/devices").param("cursor", cursor).param("direction", "asc"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/v1/uutes").param("cursor", cursor).param("direction", "desc"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/v1/devices").param("direction", "random"))
                .andExpect(status().isUnprocessableEntity());
    }
}
