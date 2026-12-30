package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities = "inventory.read")
class SavedViewIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA = "views_test_" + UUID.randomUUID().toString().replace("-", "");
    @Autowired JdbcTemplate jdbc;
    @Autowired SavedViewService service;
    @Autowired WebApplicationContext context;
    UUID owner;
    UUID other;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @BeforeEach
    void users() {
        owner = UUID.randomUUID(); other = UUID.randomUUID();
        for (var id : List.of(owner, other)) jdbc.update("""
                INSERT INTO app_user(id, username, display_name, password_hash, force_password_change, password_changed_at, created_at, updated_at)
                VALUES (?, ?, 'Test', 'unusable-test-hash', false, now(), now(), now())
                """, id, id.toString());
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }
    SavedViewService.Request request(String name, Integer version) {
        return new SavedViewService.Request(name, "DEVICES", Map.of("q", "  СПТ  ", "attached", false), version);
    }

    @Test
    void persistsLayoutsAndRejectsIdentityHidingWithoutChangingSavedView() {
        var configuration = Map.<String, Object>of("density", "COMFORTABLE", "hiddenColumns", java.util.List.of("serial", "address"), "columnOrder", java.util.List.of("attachmentCount", "serial", "type", "address", "verification"), "columnWidths", Map.of("serial", 231));
        var view = service.save(owner, null, new SavedViewService.Request("Layout", "DEVICES", configuration, null));
        assertThat(service.list(owner, "DEVICES").getFirst().configuration()).containsExactlyInAnyOrderEntriesOf(configuration);
        assertThatThrownBy(() -> service.save(owner, view.id(), new SavedViewService.Request("Layout", "DEVICES", Map.of("hiddenColumns", java.util.List.of("identity")), view.version())))
                .isInstanceOf(ApiException.class);
        var unchanged = service.list(owner, "DEVICES").getFirst();
        assertThat(unchanged.version()).isEqualTo(view.version());
        assertThat(unchanged.configuration()).containsExactlyInAnyOrderEntriesOf(configuration);
    }

    @Test
    void persistsPrivateVersionedViewsAndAtomicHistory() {
        var view = service.save(owner, null, request(" Личные приборы ", null));
        assertThat(view.configuration()).containsEntry("q", "СПТ").containsEntry("attached", false);
        assertThat(view.name()).isEqualTo("Личные приборы");
        assertThat(service.list(other, "DEVICES")).isEmpty();
        assertThat(service.list(owner, "UUTES")).isEmpty();
        assertThatThrownBy(() -> service.save(other, view.id(), request("hijack", 0)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("SAVED_VIEW_NOT_FOUND"));
        assertThatThrownBy(() -> service.delete(other, view.id(), 0)).isInstanceOf(ApiException.class);
        var updated = service.save(owner, view.id(), request("Переименовано", 0));
        assertThat(updated.version()).isEqualTo(1);
        assertThatThrownBy(() -> service.save(owner, view.id(), request("lost update", 0)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("SAVED_VIEW_VERSION_CONFLICT"));
        assertThatThrownBy(() -> service.delete(owner, view.id(), 0)).isInstanceOf(ApiException.class);
        service.delete(owner, view.id(), 1);
        assertThat(service.list(owner, "DEVICES")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_id = ?", Long.class, view.id())).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ?", Long.class, view.id())).isEqualTo(3);
    }

    @Test
    void concurrentNamesAreSerializedCaseInsensitively() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        var futures = List.of("Duplicate", "duplicate").stream().map(name -> CompletableFuture.supplyAsync(() -> {
            var security = SecurityContextHolder.createEmptyContext(); security.setAuthentication(auth); SecurityContextHolder.setContext(security);
            try { service.save(owner, null, request(name, null)); return "CREATED"; }
            catch (ApiException ex) { return ex.code(); }
            finally { SecurityContextHolder.clearContext(); }
        })).toList();
        assertThat(futures.stream().map(CompletableFuture::join).toList()).containsExactlyInAnyOrder("CREATED", "SAVED_VIEW_NAME_EXISTS");
        assertThat(service.list(owner, "DEVICES")).hasSize(1);
    }

    @Test
    void replacingDefaultVersionsAndAuditsBothViewsWithinOnlyItsOwnerAndRegistry() {
        var first = service.save(owner, null, new SavedViewService.Request("First", "DEVICES", Map.of(), null, true));
        var foreign = service.save(other, null, new SavedViewService.Request("Other owner", "DEVICES", Map.of(), null, true));
        var uute = service.save(owner, null, new SavedViewService.Request("Other registry", "UUTES", Map.of(), null, true));
        var second = service.save(owner, null, new SavedViewService.Request("Second", "DEVICES", Map.of("attached", false), null, true));
        var demoted = service.list(owner, "DEVICES").stream().filter(view -> view.id().equals(first.id())).findFirst().orElseThrow();
        assertThat(demoted.isDefault()).isFalse();
        assertThat(demoted.version()).isEqualTo(1);
        assertThat(second.isDefault()).isTrue();
        assertThat(service.list(other, "DEVICES").getFirst()).isEqualTo(foreign);
        assertThat(service.list(owner, "UUTES").getFirst()).isEqualTo(uute);
        assertThatThrownBy(() -> service.save(owner, first.id(), request("Stale", 0)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("SAVED_VIEW_VERSION_CONFLICT"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_id = ? AND event_type = 'SAVED_VIEW_DEFAULT_CLEARED'", Long.class, first.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? AND event_type = 'SAVED_VIEW_DEFAULT_CLEARED'", Long.class, first.id())).isEqualTo(1);
    }

    @Test
    void omittedFlagPreservesDefaultAndExplicitFalseOrDeletionLeavesNoReplacement() {
        var first = service.save(owner, null, request("Non-default", null));
        assertThat(first.isDefault()).isFalse();
        var enabled = service.save(owner, first.id(), new SavedViewService.Request(first.name(), "DEVICES", Map.of(), 0, true));
        var preserved = service.save(owner, first.id(), request(first.name(), enabled.version()));
        assertThat(preserved.isDefault()).isTrue();
        var disabled = service.save(owner, first.id(), new SavedViewService.Request(first.name(), "DEVICES", Map.of(), preserved.version(), false));
        assertThat(disabled.isDefault()).isFalse();
        var another = service.save(owner, null, new SavedViewService.Request("Default", "DEVICES", Map.of(), null, true));
        service.delete(owner, another.id(), another.version());
        assertThat(service.list(owner, "DEVICES")).allMatch(view -> !view.isDefault());
    }

    @Test
    void concurrentDefaultRequestsLeaveExactlyOneDefault() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        var futures = List.of("Default A", "Default B").stream().map(name -> CompletableFuture.supplyAsync(() -> {
            var security = SecurityContextHolder.createEmptyContext(); security.setAuthentication(auth); SecurityContextHolder.setContext(security);
            try { return service.save(owner, null, new SavedViewService.Request(name, "DEVICES", Map.of(), null, true)); }
            finally { SecurityContextHolder.clearContext(); }
        })).toList();
        futures.forEach(CompletableFuture::join);
        var views = service.list(owner, "DEVICES");
        assertThat(views).hasSize(2);
        assertThat(views.stream().filter(SavedViewService.View::isDefault).count()).isEqualTo(1);
        assertThat(views.stream().filter(view -> !view.isDefault()).findFirst().orElseThrow().version()).isEqualTo(1);
    }

    @Test
    void failedReplacementRestoresOldDefaultVersionAndEvents() {
        var first = service.save(owner, null, new SavedViewService.Request("Original", "DEVICES", Map.of(), null, true));
        jdbc.execute("ALTER TABLE outbox_event ADD CONSTRAINT test_reject_default CHECK (event_type <> 'SAVED_VIEW_CREATED') NOT VALID");
        try {
            assertThatThrownBy(() -> service.save(owner, null, new SavedViewService.Request("Replacement", "DEVICES", Map.of(), null, true)))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(service.list(owner, "DEVICES")).containsExactly(first);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE actor_user_id = ?", Long.class, owner)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ?", Long.class, first.id())).isEqualTo(1);
        } finally { jdbc.execute("ALTER TABLE outbox_event DROP CONSTRAINT test_reject_default"); }
    }

    @Test
    void enforcesQuotaWithoutPreventingUpdatesOrOtherResources() {
        for (int i = 0; i < 50; i++) jdbc.update("""
                INSERT INTO saved_view(id, user_id, resource_type, name, configuration, created_at, updated_at)
                VALUES (?, ?, 'DEVICES', ?, '{}'::jsonb, now(), now())
                """, UUID.randomUUID(), owner, "View " + i);
        assertThatThrownBy(() -> service.save(owner, null, request("One more", null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("SAVED_VIEW_LIMIT"));
        var first = service.list(owner, "DEVICES").getFirst();
        assertThat(service.save(owner, first.id(), request("Renamed", 0)).version()).isEqualTo(1);
        assertThat(service.save(owner, null, new SavedViewService.Request("UUTE", "UUTES", Map.of(), null))).isNotNull();
    }

    @Test
    void rollsBackViewAndAuditWhenOutboxFails() {
        jdbc.execute("ALTER TABLE outbox_event ADD CONSTRAINT test_reject_saved_view CHECK (event_type <> 'SAVED_VIEW_CREATED') NOT VALID");
        try {
            assertThatThrownBy(() -> service.save(owner, null, request("Rollback", null))).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(service.list(owner, "DEVICES")).isEmpty();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE actor_user_id = ?", Long.class, owner)).isZero();
        } finally { jdbc.execute("ALTER TABLE outbox_event DROP CONSTRAINT test_reject_saved_view"); }
    }

    @Test
    @org.springframework.security.test.context.support.WithAnonymousUser
    void httpRequiresAuthenticationPermissionAndCsrf() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        SecurityContextHolder.clearContext();
        mvc.perform(get("/api/v1/saved-views?resourceType=DEVICES")).andExpect(status().isUnauthorized());
        var actor = new AuthenticatedUser(owner, UUID.randomUUID(), "viewer", "Viewer", Set.of(RoleCode.VIEWER), Set.of("inventory.read"), false);
        var auth = UsernamePasswordAuthenticationToken.authenticated(actor, null, List.of(new SimpleGrantedAuthority("inventory.read")));
        var denied = UsernamePasswordAuthenticationToken.authenticated(actor, null, List.of());
        mvc.perform(get("/api/v1/saved-views?resourceType=DEVICES").with(authentication(denied))).andExpect(status().isForbidden());
        String body = "{\"name\":\"HTTP view\",\"resourceType\":\"DEVICES\",\"configuration\":{\"attached\":false,\"columnWidths\":{\"serial\":231}}}";
        mvc.perform(post("/api/v1/saved-views").with(authentication(auth)).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/saved-views").with(authentication(auth)).with(csrf()).contentType("application/json").content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.version").value(0)).andExpect(jsonPath("$.configuration.attached").value(false)).andExpect(jsonPath("$.configuration.columnWidths.serial").value(231))
                .andExpect(jsonPath("$.isDefault").value(false));
        mvc.perform(get("/api/v1/saved-views?resourceType=DEVICES").with(authentication(auth)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].name").value("HTTP view"));
        mvc.perform(post("/api/v1/saved-views").with(authentication(auth)).with(csrf()).contentType("application/json")
                .content("{\"name\":\"Bad\",\"resourceType\":\"DEVICES\",\"configuration\":{\"permissions\":[]}}"))
                .andExpect(status().isUnprocessableEntity());
    }
}
