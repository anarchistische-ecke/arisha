package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false",
        "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities = "inventory.read")
@Transactional
class InventorySearchIntegrationTest {
    static final String SCHEMA = "search_test_" + UUID.randomUUID().toString().replace("-", "");
    @Autowired InventorySearchService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }
    @AfterAll void cleanup() { jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }
    private InventorySearchService.Group group(String q, String kind, int limit) {
        return service.search(q, limit).groups().stream().filter(g -> g.kind().equals(kind)).findFirst().orElseThrow();
    }
    @Test void groupsReviewedBindingsAndUsesStoredIdsAndProvenance() {
        var results = service.search("  КАЗАКОВА  ", 5);
        assertThat(results.query()).isEqualTo("КАЗАКОВА");
        assertThat(results.groups()).extracting(InventorySearchService.Group::kind).containsExactly("ADDRESS", "UUTE", "DEVICE");
        var address = group("казакова", "ADDRESS", 5).items().getFirst();
        assertThat(address.id()).isEqualTo(UUID.fromString("20000000-0000-0000-0000-000000000002"));
        assertThat(address.synthetic()).isTrue(); assertThat(address.observedAt()).isNotNull();
        assertThat(group("казакова", "UUTE", 5).items()).hasSize(1);
        assertThat(group("Ленинский", "UUTE", 5).items()).isEmpty(); // ambiguous fixture binding
        assertThat(group("MD-77201", "DEVICE", 5).items().getFirst().subtitle()).contains("Equip 1102");
        assertThat(group("1102", "DEVICE", 5).items()).extracting(InventorySearchService.Match::id)
                .containsExactly(UUID.fromString("50000000-0000-0000-0000-000000000002"));
        assertThat(group(address.id().toString(), "ADDRESS", 5).items()).containsExactly(address);
    }
    @Test void excludesInactiveRecordsAndTheirReviewedBindings() {
        jdbc.update("UPDATE vz_address_ref SET active=false WHERE external_address_id=101");
        jdbc.update("UPDATE vz_device_ref SET active=false WHERE external_device_id=1102");
        assertThat(group("казакова", "ADDRESS", 5).items()).isEmpty();
        assertThat(group("казакова", "UUTE", 5).items()).isEmpty();
        assertThat(group("1102", "DEVICE", 5).items()).isEmpty();
        jdbc.update("UPDATE vz_measure_scheme_ref SET active=false WHERE external_measure_scheme_id=802");
        assertThat(group("Ветеранов", "UUTE", 5).items()).isEmpty();
    }
    @Test void treatsWildcardsQuotesAndEscapeCharactersAsLiteralText() {
        assertThat(group("%", "DEVICE", 5).items()).isEmpty();
        assertThat(group("_", "ADDRESS", 5).items()).isEmpty();
        assertThat(group("' OR 1=1 --", "DEVICE", 5).items()).isEmpty();
        jdbc.update("UPDATE vz_device_ref SET name='Percent %_! device' WHERE external_device_id=1101");
        assertThat(group("%_!", "DEVICE", 5).items()).hasSize(1);
    }
    @Test void stableTiebreakersAndPerGroupBoundsDoNotDuplicateAttachments() {
        jdbc.update("UPDATE vz_device_ref SET name='Same'");
        var first = group("Same", "DEVICE", 1);
        assertThat(first.items()).hasSize(1); assertThat(first.hasMore()).isTrue();
        var all = group("Same", "DEVICE", 10);
        assertThat(all.items()).hasSize(4); assertThat(all.hasMore()).isFalse();
        assertThat(all.items()).extracting(InventorySearchService.Match::id).doesNotHaveDuplicates().isSorted();
        assertThat(first.items()).containsExactly(all.items().getFirst());
    }
    @Test void httpValidatesQueryAndBounds() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (var q : new String[]{"", "   ", "a".repeat(121), "x\ny"})
            mvc.perform(get("/api/v1/search").param("q", q)).andExpect(status().isUnprocessableEntity());
        for (var limit : new String[]{"0", "11"})
            mvc.perform(get("/api/v1/search").param("q", "a").param("limit", limit)).andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/v1/search").param("q", "1102")).andExpect(status().isOk())
                .andExpect(jsonPath("$.groups[2].items[0].subtitle").value("Equip 1102 · MD-77201"));
    }
    @Test @org.springframework.security.test.context.support.WithAnonymousUser
    void anonymousSearchIsDenied() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/search").param("q", "1102")).andExpect(status().isUnauthorized());
    }
    @Test @WithMockUser(authorities="readings.read") void protectsControllerAndService() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        assertThatThrownBy(() -> service.search("1102", 5)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        mvc.perform(get("/api/v1/search").param("q", "1102")).andExpect(status().isForbidden());
    }
}
