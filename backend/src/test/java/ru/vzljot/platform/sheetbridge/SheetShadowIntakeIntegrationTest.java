package ru.vzljot.platform.sheetbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.pilot.PilotProperties;
import ru.vzljot.platform.pilot.PilotSnapshotStore;
import ru.vzljot.platform.identity.RoleCode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

@SpringBootTest(properties = {
    "app.sheet-shadow.enabled=true", "app.sheet-shadow.workbook-id=synthetic-stage-workbook",
    "app.sheet-shadow.event-tab-id=123", "app.sheet-shadow.uute-tab-id=0", "app.sheet-shadow.issue-tab-id=5",
    "app.sheet-shadow.resolution-enabled=true",
    "app.operations.sampling-enabled=false", "app.bootstrap-admin.enabled=false",
    "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"
})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SheetShadowIntakeIntegrationTest extends IsolatedSchemaTest {
    private static final String SCHEMA = "sheet_shadow_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PATH = "/api/v1/administration/sheets/shadow";
    private static final UUID USER = UUID.randomUUID();
    private static final UUID SESSION = UUID.randomUUID();
    private static final String RUNNER_TOKEN = "a".repeat(43);
    private static final String INTAKE_TOKEN = "b".repeat(43);
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired WebApplicationContext context;
    private UUID binding;
    private MockMvc mvc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("app.sheet-shadow.reconciliation-token-sha256", () -> Sha256.hex(RUNNER_TOKEN));
        registry.add("app.sheet-shadow.intake-token-sha256", () -> Sha256.hex(INTAKE_TOKEN));
    }

    @BeforeAll
    void seed() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        jdbc.update("""
            INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at)
            VALUES (?,'sheet-staging-admin','Staging admin','unused',false,now(),now(),now())
            """, USER);
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'ADMINISTRATOR',now())", USER);
        jdbc.update("""
            INSERT INTO application_session(id,token_hash,user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at)
            VALUES (?,?,?,now(),now(),now()+interval '1 hour',now()+interval '2 hours')
            """, SESSION, Sha256.hex(SESSION.toString()), USER);
        binding = jdbc.queryForObject("SELECT id FROM uute_binding WHERE active AND review_state='REVIEWED' ORDER BY id LIMIT 1", UUID.class);
    }

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE sheet_shadow_detected_resolution,sheet_shadow_resolution,sheet_shadow_observation,sheet_shadow_checkpoint");
    }

    @AfterAll
    void clean() {
        stopSchedulers();
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    private UsernamePasswordAuthenticationToken actor(RoleCode role) {
        return UsernamePasswordAuthenticationToken.authenticated(
            new AuthenticatedUser(USER, SESSION, "sheet-staging-admin", "Staging admin",
                Set.of(role), role.permissions(), false),
            null, role.permissions().stream().map(SimpleGrantedAuthority::new).toList());
    }

    @Test
    void classifiesVersionsAndUnsafeObservationsWithoutEditingBusinessState() throws Exception {
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding);
        assertThat(version).isGreaterThanOrEqualTo(0);
        var matching = event(binding, version, " 007 ");
        var ahead = event(binding, version + 1, "future");
        var missing = event(UUID.randomUUID(), 0, "no binding");
        var formula = event(binding, version, "=1+1");
        formula.set(15, json.valueToTree("CELL_FORMULA"));
        var unbound = event(binding, version, "");
        unbound.set(5, json.valueToTree(""));
        unbound.set(7, json.valueToTree(""));
        unbound.set(16, json.valueToTree("UNBOUND"));

        var outcomes = send(2, matching, ahead, missing, formula, unbound);
        outcomes.andExpect(status().isOk()).andExpect(jsonPath("$.lastLogRow").value(6))
            .andExpect(jsonPath("$.states.VERSION_MATCH").value(1))
            .andExpect(jsonPath("$.states.BASE_AHEAD").value(1))
            .andExpect(jsonPath("$.states.TARGET_MISSING").value(1))
            .andExpect(jsonPath("$.states.FORMULA").value(1))
            .andExpect(jsonPath("$.states.UNBOUND").value(1));
        String raw = jdbc.queryForObject(
            "SELECT payload->>'newRawValue' FROM sheet_shadow_observation WHERE log_row=2", String.class);
        assertThat(raw).isEqualTo(" 007 ");
        assertThat(jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding)).isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uute_operational_profile WHERE uute_binding_id=?", Long.class, binding)).isZero();
    }

    @Test
    void acceptsExactReplayAndDuplicateEventWhileRefusingChangedOrMissingLogRows() throws Exception {
        var first = event(binding, 0, "original");
        send(2, first).andExpect(status().isOk()).andExpect(jsonPath("$.ingestedRows").value(1));
        send(2, first, first).andExpect(status().isOk()).andExpect(jsonPath("$.replayedRows").value(1))
            .andExpect(jsonPath("$.states.DUPLICATE_EVENT").value(1));
        send(5, event(binding, 0, "gap")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SHEET_SHADOW_LOG_GAP"));
        var changed = first.deepCopy();
        changed.set(14, json.valueToTree("edited append-only event"));
        send(2, changed).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SHEET_SHADOW_LOG_CHANGED"));
        send(4, event(binding, 0, "rollback this insert"), changed).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SHEET_SHADOW_EVENT_CHANGED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_observation", Long.class)).isEqualTo(2);
        mvc.perform(get(PATH).with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.lastLogRow").value(3));
    }

    @Test
    void requiresCsrfActiveAdministratorAndConfiguredWorkbookScope() throws Exception {
        var event = event(binding, 0, "staging");
        var body = json.createArrayNode().add(event).toString();
        mvc.perform(post(PATH).param("firstLogRow", "2").contentType(MediaType.APPLICATION_JSON).content(body)
                .with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isForbidden());
        mvc.perform(post(PATH).param("firstLogRow", "2").contentType(MediaType.APPLICATION_JSON).content(body)
                .with(authentication(actor(RoleCode.VIEWER))).with(csrf()))
            .andExpect(status().isForbidden());
        event.set(3, json.valueToTree("unconfigured-workbook"));
        send(2, event).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("SHEET_SHADOW_INVALID"));
        event.set(3, json.valueToTree("synthetic-stage-workbook"));
        event.set(9, json.valueToTree("not-authorized@example.test"));
        send(2, event).andExpect(status().isUnprocessableContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_observation", Long.class)).isZero();
    }

    @Test
    void classifiesStaleAndTerminalIssueEditsWithoutChangingTheIssue() throws Exception {
        var issue = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO issue(id,uute_binding_id,state,field_values,detected_at,origin,version,created_at,updated_at)
            VALUES (?,?,'OPEN','{"description":"seed issue","priority":"NORMAL"}',now(),'IMPORT',3,now(),now())
            """, issue, binding);
        var stale = event(issue, 2, "stale edit");
        stale.set(4, json.valueToTree(5));
        stale.set(6, json.valueToTree("description"));
        send(2, stale).andExpect(status().isOk()).andExpect(jsonPath("$.states.STALE_BASE").value(1));
        jdbc.update("""
            UPDATE issue SET state='CANCELLED',version=4,updated_by=?,
                field_values='{"description":"updated in app","priority":"NORMAL"}' WHERE id=?
            """, USER, issue);
        var terminal = event(issue, 4, "terminal edit");
        terminal.set(4, json.valueToTree(5));
        terminal.set(6, json.valueToTree("description"));
        send(3, terminal).andExpect(status().isOk()).andExpect(jsonPath("$.states.TARGET_NOT_EDITABLE").value(1));
        mvc.perform(get(PATH + "/conflicts").with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].stateAtIntake").value("STALE_BASE"))
            .andExpect(jsonPath("$.items[0].baseVersion").value(2))
            .andExpect(jsonPath("$.items[0].versionAtIntake").value(3))
            .andExpect(jsonPath("$.items[0].currentApplication.version").value(4))
            .andExpect(jsonPath("$.items[0].currentApplication.value").value("updated in app"))
            .andExpect(jsonPath("$.items[0].currentApplication.updatedBy").value(USER.toString()))
            .andExpect(jsonPath("$.items[0].currentApplication.editable").value(false))
            .andExpect(jsonPath("$.items[1].stateAtIntake").value("TARGET_NOT_EDITABLE"));
        assertThat(jdbc.queryForObject("SELECT field_values->>'description' FROM issue WHERE id=?", String.class, issue))
            .isEqualTo("updated in app");
    }

    @Test
    void pagesConflictsWithExactValuesOnlyWithinTheConfiguredWorkbookAndEventTab() throws Exception {
        mvc.perform(get("/api/v1/administration/integration-health").with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.sheetShadowEnabled").value(true));
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding);
        var ahead = event(binding, version + 1, " 007 ");
        ahead.set(13, json.valueToTree(true));
        var missing = event(UUID.randomUUID(), 0, "missing");
        send(2, event(binding, version, "matching"), ahead, ahead, missing).andExpect(status().isOk());
        jdbc.update("""
            INSERT INTO sheet_shadow_checkpoint(workbook_id,event_tab_id)
            VALUES ('other-workbook',123),('synthetic-stage-workbook',999)
            """);
        jdbc.update("""
            INSERT INTO sheet_shadow_observation
            SELECT checkpoint.workbook_id, checkpoint.event_tab_id, 2, observation.event_id,
                observation.payload_sha256, observation.payload, observation.target_kind, observation.state,
                observation.current_version, observation.ingested_at, observation.ingested_by
            FROM sheet_shadow_checkpoint checkpoint CROSS JOIN sheet_shadow_observation observation
            WHERE (checkpoint.event_tab_id=999 OR checkpoint.workbook_id='other-workbook')
                AND observation.log_row=3
            """);

        mvc.perform(get(PATH + "/conflicts").param("limit", "1").with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].logRow").value(3))
            .andExpect(jsonPath("$.items[0].recordId").value(binding.toString()))
            .andExpect(jsonPath("$.items[0].stateAtIntake").value("BASE_AHEAD"))
            .andExpect(jsonPath("$.items[0].oldValueKnown").value(true))
            .andExpect(jsonPath("$.items[0].oldRawValue").value(""))
            .andExpect(jsonPath("$.items[0].incomingRawValue").value(" 007 "))
            .andExpect(jsonPath("$.items[0].availableChoices").value(org.hamcrest.Matchers.contains("KEEP_APPLICATION","USE_CORRECTED")))
            .andExpect(jsonPath("$.items[0].currentApplication.version").value(version))
            .andExpect(jsonPath("$.nextAfterLogRow").value(3));
        mvc.perform(get(PATH + "/conflicts").param("afterLogRow", "3")
                .with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].logRow").value(5))
            .andExpect(jsonPath("$.items[0].stateAtIntake").value("TARGET_MISSING"))
            .andExpect(jsonPath("$.items[0].versionAtIntake").value(nullValue()))
            .andExpect(jsonPath("$.items[0].oldRawValue").value(nullValue()))
            .andExpect(jsonPath("$.items[0].currentApplication").value(nullValue()))
            .andExpect(jsonPath("$.nextAfterLogRow").value(nullValue()));
        mvc.perform(get(PATH + "/conflicts").param("limit", "26").with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isUnprocessableContent());
        mvc.perform(get(PATH + "/conflicts").with(authentication(actor(RoleCode.VIEWER))))
            .andExpect(status().isForbidden());
    }

    @Test
    void appliesExactSheetTextOnceWithExpectedVersionAndAuditedReceipt() throws Exception {
        var target = jdbc.queryForObject("""
            SELECT id FROM uute_binding WHERE active AND review_state='REVIEWED' ORDER BY id OFFSET 1 LIMIT 1
            """, UUID.class);
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, target);
        var incoming = event(target, version + 1, " 007 ");
        incoming.set(15, json.valueToTree("EDIT_EVENT"));
        send(2, incoming, event(target, version, "matching")).andExpect(status().isOk());
        mvc.perform(get(PATH + "/conflicts").with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].availableChoices")
                .value(org.hamcrest.Matchers.contains("KEEP_APPLICATION", "USE_SHEET", "USE_CORRECTED")));
        var decision = decision("USE_SHEET", version);
        mvc.perform(post(PATH + "/conflicts/2/resolution").contentType(MediaType.APPLICATION_JSON)
                .content(decision.toString()).with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isForbidden());
        mvc.perform(post(PATH + "/conflicts/2/resolution").contentType(MediaType.APPLICATION_JSON)
                .content(decision.toString()).with(authentication(actor(RoleCode.VIEWER))).with(csrf()))
            .andExpect(status().isForbidden());
        resolve(2, decision("USE_SHEET", version + 1)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SHEET_SHADOW_VERSION_CONFLICT"));
        resolve(3, decision).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_resolution", Long.class)).isZero();

        var receipt = resolve(2, decision).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.versionBefore").value(version))
            .andExpect(jsonPath("$.versionAfter").value(version + 1))
            .andExpect(jsonPath("$.resolvedBy").value(USER.toString()))
            .andReturn().getResponse().getContentAsString();
        assertThat(resolve(2, decision).andExpect(status().isOk()).andReturn()
            .getResponse().getContentAsString()).isEqualTo(receipt);
        resolve(2, decision("KEEP_APPLICATION", version + 1)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SHEET_SHADOW_ALREADY_RESOLVED"));
        var auditId = UUID.fromString(json.readTree(receipt).path("historyEventId").asText());
        projectionDecision(auditId.toString(), RoleCode.ADMINISTRATOR).andExpect(status().isOk())
            .andExpect(jsonPath("$.observedRaw").value(" 007 "))
            .andExpect(jsonPath("$.lastLogRow").value(3))
            .andExpect(jsonPath("$.superseded").value(true));
        assertThat(jdbc.queryForObject("""
            SELECT after_values->>'accessNotes' FROM change_event
            WHERE id=? AND actor_user_id=? AND event_type='SHEET_SHADOW_CONFLICT_RESOLVED'
                AND metadata->>'sheetEventId'=?
            """, String.class, auditId, USER, incoming.path(1).asText())).isEqualTo(" 007 ");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE payload->>'changeEventId'=?",
            Long.class, auditId.toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, target))
            .isEqualTo(version + 1);
        mvc.perform(get(PATH + "/conflicts").with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].resolution.historyEventId").value(auditId.toString()))
            .andExpect(jsonPath("$.items[0].availableChoices").isEmpty());
        mvc.perform(get("/api/v1/history").param("eventType", "SHEET_SHADOW_CONFLICT_RESOLVED")
                .param("entityId", target.toString()).with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(auditId.toString()))
            .andExpect(jsonPath("$.items[0].afterValues.accessNotes").value(" 007 "))
            .andExpect(jsonPath("$.items[0].details.reason").value("Reviewed against staging evidence"))
            .andExpect(jsonPath("$.items[0].details.sheetEventId").doesNotExist());
    }

    @Test
    void validatesTypedCorrectionAndKeepsApplicationWithoutASecondIssueEdit() throws Exception {
        var issue = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO issue(id,uute_binding_id,state,field_values,detected_at,origin,version,created_at,updated_at)
            VALUES (?,?,'OPEN','{"description":"existing issue","priority":"NORMAL"}',now(),'IMPORT',3,now(),now())
            """, issue, binding);
        var formula = event(issue, 2, "=1+1");
        formula.set(4, json.valueToTree(5));
        formula.set(6, json.valueToTree("description"));
        formula.set(15, json.valueToTree("CELL_FORMULA"));
        var second = formula.deepCopy();
        second.set(1, json.valueToTree(UUID.randomUUID()));
        send(2, formula, second).andExpect(status().isOk());
        resolve(2, decision("USE_SHEET", 3)).andExpect(status().isUnprocessableContent())
            .andExpect(jsonPath("$.code").value("SHEET_SHADOW_CORRECTION_REQUIRED"));
        resolve(2, decision("USE_CORRECTED", 3).put("correctedValue", 17))
            .andExpect(status().isUnprocessableContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_resolution", Long.class)).isZero();
        resolve(2, decision("USE_CORRECTED", 3).put("correctedValue", "reviewed issue description"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.versionAfter").value(4));
        resolve(3, decision("KEEP_APPLICATION", 4)).andExpect(status().isOk())
            .andExpect(jsonPath("$.versionBefore").value(4)).andExpect(jsonPath("$.versionAfter").value(4));
        assertThat(jdbc.queryForObject("SELECT field_values->>'description' FROM issue WHERE id=?", String.class, issue))
            .isEqualTo("reviewed issue description");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_command WHERE issue_id=?", Long.class, issue))
            .isEqualTo(1);
    }

    @Test
    void comparesAStagingSampleWithoutApplyingDriftOrAcceptingWrongScope() throws Exception {
        var issue = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO issue(id,uute_binding_id,state,field_values,detected_at,origin,version,created_at,updated_at)
            VALUES (?,?,'CANCELLED','{"description":"=literal","priority":"NORMAL","equipmentName":"Pump","equipmentQuantity":2.50}',
                now(),'IMPORT',3,now(),now())
            """, issue, binding);
        String request = """
            {"workbookId":"synthetic-stage-workbook","tabId":5,
             "fieldCodes":["description","priority","equipmentQuantity"],"rows":[
              {"row":2,"recordId":"%s","version":2,"cells":{
                "description":{"stringValue":"=literal"},"priority":{"formulaValue":"=1+1"},"equipmentQuantity":{"numberValue":2.5}}},
              {"row":3,"recordId":null,"version":null,"cells":{"description":null,"priority":null,"equipmentQuantity":null}},
              {"row":4,"recordId":"%s","version":0,"cells":{"description":null,"priority":null,"equipmentQuantity":null}},
              {"row":5,"recordId":"%s","version":0,"cells":{"description":null,"priority":null,"equipmentQuantity":null}}
             ]}
            """.formatted(issue, binding, binding);
        var compare = PATH + "/projection/compare";
        mvc.perform(post(compare).contentType(MediaType.APPLICATION_JSON).content(request).with(csrf())
                .with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.targetKind").value("ISSUE"))
            .andExpect(jsonPath("$.rows[0].state").value("VERSION_BEHIND"))
            .andExpect(jsonPath("$.rows[0].cells.description.state").value("MATCH"))
            .andExpect(jsonPath("$.rows[0].cells.priority.state").value("FORMULA"))
            .andExpect(jsonPath("$.rows[0].cells.priority.expected").value("NORMAL"))
            .andExpect(jsonPath("$.rows[0].cells.equipmentQuantity.state").value("MATCH"))
            .andExpect(jsonPath("$.rows[1].state").value("UNBOUND"))
            .andExpect(jsonPath("$.rows[2].state").value("DUPLICATE_BINDING"))
            .andExpect(jsonPath("$.rows[3].state").value("DUPLICATE_BINDING"));
        for (String bad : java.util.List.of(request.replace("synthetic-stage-workbook", "wrong-workbook"),
                request.replace("\"tabId\":5", "\"tabId\":123"), request.replace("priority", "assigneeId"))) {
            mvc.perform(post(compare).contentType(MediaType.APPLICATION_JSON).content(bad).with(csrf())
                    .with(authentication(actor(RoleCode.ADMINISTRATOR))))
                .andExpect(status().isUnprocessableContent());
        }
        mvc.perform(post(compare).contentType(MediaType.APPLICATION_JSON).content(request)
                .with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isForbidden());
        mvc.perform(post(compare).contentType(MediaType.APPLICATION_JSON).content(request).with(csrf())
                .with(authentication(actor(RoleCode.VIEWER))))
            .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT version FROM issue WHERE id=?", Integer.class, issue)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_observation", Long.class)).isZero();
    }

    @Test
    void identifiesUnexplainedEditableDriftWithoutAttributingProtectedOrStaleCells() throws Exception {
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding);
        var exact = event(binding, version, " 007 ");
        var older = event(binding, version, "synthetic sanitary change");
        older.set(6, json.valueToTree("sanitaryNotes"));
        var latest = event(binding, version, "newer retained observation");
        latest.set(6, json.valueToTree("sanitaryNotes"));
        send(2, exact, older, latest, older).andExpect(status().isOk());
        String sample = """
            {"workbookId":"synthetic-stage-workbook","tabId":0,
             "fieldCodes":["accessNotes","sanitaryNotes","referenceCanonicalAddress"],"rows":[
              {"row":2,"recordId":"%s","version":%d,"cells":{
                "accessNotes":{"stringValue":" 007 "},
                "sanitaryNotes":{"stringValue":"synthetic sanitary change"},
                "referenceCanonicalAddress":{"stringValue":"protected drift"}}}
             ]}
            """.formatted(binding, version);
        String route = SheetProjectionController.MACHINE_PATH;
        String auth = "Bearer " + RUNNER_TOKEN;
        mvc.perform(post(route).contentType(MediaType.APPLICATION_JSON).content(sample).header("Authorization", auth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.rows[0].cells.accessNotes.editEvidence").value("RECORDED_EVENT"))
            .andExpect(jsonPath("$.rows[0].cells.accessNotes.resolutionChoices").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.rows[0].cells.sanitaryNotes.editEvidence").value("UNEXPLAINED_EDIT"))
            .andExpect(jsonPath("$.rows[0].cells.sanitaryNotes.resolutionChoices[1]").value("USE_SHEET"))
            .andExpect(jsonPath("$.rows[0].cells.referenceCanonicalAddress.state").value("DIFFERENT"))
            .andExpect(jsonPath("$.rows[0].cells.referenceCanonicalAddress.editEvidence").doesNotHaveJsonPath());
        mvc.perform(post(route).contentType(MediaType.APPLICATION_JSON)
                .content(sample.replace("\"version\":" + version, "\"version\":" + (version + 1)))
                .header("Authorization", auth))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].state").value("VERSION_AHEAD"))
            .andExpect(jsonPath("$.rows[0].cells.accessNotes.editEvidence").doesNotHaveJsonPath());
        mvc.perform(post(route).contentType(MediaType.APPLICATION_JSON)
                .content(sample.replace("\"stringValue\":\" 007 \"", "\"formulaValue\":\"=1+1\""))
                .header("Authorization", auth))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].cells.accessNotes.state").value("FORMULA"))
            .andExpect(jsonPath("$.rows[0].cells.accessNotes.editEvidence").doesNotHaveJsonPath());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_observation", Long.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding)).isEqualTo(version);
    }

    @Test
    void comparesProtectedUuteReferencesWithoutMakingThemEditable() throws Exception {
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding);
        var request = """
            {"workbookId":"synthetic-stage-workbook","tabId":0,
             "fieldCodes":["referenceLegacyOrdinal","referenceCanonicalAddress","referenceCalculatorNumber",
                "referenceTwoKAddress","accessNotes"],"rows":[
              {"row":2,"recordId":"%s","version":%d,"cells":{
                "referenceLegacyOrdinal":{"stringValue":"17"},
                "referenceCanonicalAddress":{"stringValue":"Маршала Казакова д. 18"},
                "referenceCalculatorNumber":{"stringValue":"941 00A123"},
                "referenceTwoKAddress":null,"accessNotes":null}}
             ]}
            """.formatted(binding, version);
        String path = PATH + "/projection/compare";
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request).with(csrf())
                .with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].state").value("VERSION_MATCH"))
            .andExpect(jsonPath("$.rows[0].cells.referenceLegacyOrdinal.state").value("MATCH"))
            .andExpect(jsonPath("$.rows[0].cells.referenceCanonicalAddress.state").value("DIFFERENT"))
            .andExpect(jsonPath("$.rows[0].cells.referenceCanonicalAddress.expected")
                .value("Санкт-Петербург / ул. Маршала Казакова, 18"))
            .andExpect(jsonPath("$.rows[0].cells.referenceCalculatorNumber.state").value("MATCH"))
            .andExpect(jsonPath("$.rows[0].cells.referenceTwoKAddress.state").value("MATCH"));
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .content(request.replace("\"tabId\":0", "\"tabId\":5")).with(csrf())
                .with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isUnprocessableContent());
        var forbidden = event(binding, version, "changed address");
        forbidden.set(6, json.valueToTree("referenceCanonicalAddress"));
        send(2, forbidden).andExpect(status().isUnprocessableContent());
        assertThat(jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding))
            .isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_observation", Long.class)).isZero();
    }

    @Test
    void comparesProtectedRollupsFromStructuredIssuesByReviewedBinding() throws Exception {
        var issue = UUID.randomUUID();
        long number = jdbc.queryForObject("""
            INSERT INTO issue(id,uute_binding_id,state,field_values,detected_at,origin,version,created_at,updated_at)
            VALUES (?,?,'OPEN','{"description":"No pressure","requiredAction":"Inspect pump","priority":"HIGH",
                "equipmentName":"Pump","equipmentQuantity":2,"plannedWorkDate":"2026-12-01"}',
                now(),'IMPORT',0,now(),now()) RETURNING sequence_number
            """, Long.class, issue, binding);
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding);
        var request = """
            {"workbookId":"synthetic-stage-workbook","tabId":0,
             "fieldCodes":["rollupFaultSummary","rollupRequiredAction","rollupRequiredEquipment",
                "rollupWorkDateSummary","rollupMaterialNeed"],"rows":[
              {"row":2,"recordId":"%s","version":%d,"cells":{
                "rollupFaultSummary":{"stringValue":"INC-%d: No pressure"},
                "rollupRequiredAction":{"formulaValue":"=B2"},"rollupRequiredEquipment":null,
                "rollupWorkDateSummary":null,"rollupMaterialNeed":null}},
              {"row":3,"recordId":"%s","version":0,"cells":{"rollupFaultSummary":null,
                "rollupRequiredAction":null,"rollupRequiredEquipment":null,"rollupWorkDateSummary":null,
                "rollupMaterialNeed":null}}
             ]}
            """.formatted(binding, version, number, UUID.randomUUID());
        var compare = PATH + "/projection/compare";
        mvc.perform(post(compare).contentType(MediaType.APPLICATION_JSON).content(request).with(csrf())
                .with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].state").value("VERSION_MATCH"))
            .andExpect(jsonPath("$.rows[0].cells.rollupFaultSummary.state").value("MATCH"))
            .andExpect(jsonPath("$.rows[0].cells.rollupRequiredAction.state").value("FORMULA"))
            .andExpect(jsonPath("$.rows[0].cells.rollupRequiredAction.expected").value("INC-" + number + ": Inspect pump"))
            .andExpect(jsonPath("$.rows[0].cells.rollupRequiredEquipment.expected").value("INC-" + number + ": Pump × 2"))
            .andExpect(jsonPath("$.rows[0].cells.rollupWorkDateSummary.expected").value("INC-" + number + ": план: 2026-12-01"))
            .andExpect(jsonPath("$.rows[0].cells.rollupMaterialNeed.expected").value(nullValue()))
            .andExpect(jsonPath("$.rows[0].cells.rollupMaterialNeed.state").value("MATCH"))
            .andExpect(jsonPath("$.rows[1].state").value("TARGET_MISSING"));
        mvc.perform(post(compare).contentType(MediaType.APPLICATION_JSON)
                .content(request.replace("\"tabId\":0", "\"tabId\":5")).with(csrf())
                .with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isUnprocessableContent());
        var forbidden = event(binding, version, "cannot become an issue");
        forbidden.set(6, json.valueToTree("rollupFaultSummary"));
        send(2, forbidden).andExpect(status().isUnprocessableContent());
        assertThat(jdbc.queryForObject("SELECT version FROM issue WHERE id=?", Integer.class, issue)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_observation", Long.class)).isZero();
    }

    @Test
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    void comparesCurrentAttachedDevicesAndDerivedDateComparisonByStableBinding() throws Exception {
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding);
        jdbc.update("""
            INSERT INTO uute_operational_profile(uute_binding_id,field_values,updated_by,created_at,updated_at)
            VALUES (?,'{"rsoInputApplicationDate":"2026-11-27","rsoOutputApplicationDate":"2026-11-26"}',?,now(),now())
            ON CONFLICT(uute_binding_id) DO UPDATE SET field_values=excluded.field_values
            """, binding, USER);
        var request = """
            {"workbookId":"synthetic-stage-workbook","tabId":0,
             "fieldCodes":["inventoryDevices","calcApplicationDateComparison","calcReadingFreshness"],"rows":[
              {"row":2,"recordId":"%s","version":%d,"cells":{
                "inventoryDevices":null,"calcApplicationDateComparison":{"formulaValue":"=AO2>AM2"},
                "calcReadingFreshness":{"stringValue":"PILOT_DISABLED"}}}
             ]}
            """.formatted(binding, version);
        var compare = PATH + "/projection/compare";
        var comparison = mvc.perform(post(compare).contentType(MediaType.APPLICATION_JSON)
                .content(request).with(csrf()).with(authentication(actor(RoleCode.ADMINISTRATOR))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].state").value("VERSION_MATCH"))
            .andExpect(jsonPath("$.rows[0].cells.inventoryDevices.state").value("DIFFERENT"))
            .andExpect(jsonPath("$.rows[0].cells.calcApplicationDateComparison.state").value("FORMULA"))
            .andExpect(jsonPath("$.rows[0].cells.calcApplicationDateComparison.expected").value("INPUT_AFTER_OUTPUT"))
            .andExpect(jsonPath("$.rows[0].cells.calcReadingFreshness.state").value("MATCH"))
            .andReturn().getResponse().getContentAsString();
        var encoded = json.readTree(comparison).at("/rows/0/cells/inventoryDevices/expected");
        assertThat(encoded.isString()).isTrue();
        var attached = json.readTree(encoded.asText());
        assertThat(attached.size()).isEqualTo(2);
        assertThat(attached.get(0).path("id").asText()).isEqualTo("50000000-0000-0000-0000-000000000001");
        assertThat(attached.get(0).path("vzljotDeviceId").intValue()).isEqualTo(1101);
        assertThat(attached.get(0).path("type").asText()).isEqualTo("Тепловычислитель");
        assertThat(attached.get(0).path("serial").asText()).isEqualTo("941 00A123");
        assertThat(attached.get(1).path("vzljotDeviceId").intValue()).isEqualTo(1102);
        for (var code : List.of("inventoryDevices", "calcApplicationDateComparison", "calcReadingFreshness")) {
            var forbidden = event(binding, version, "untrusted protected value");
            forbidden.set(6, json.valueToTree(code));
            send(2, forbidden).andExpect(status().isUnprocessableContent());
        }
        assertThat(jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding))
            .isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_observation", Long.class)).isZero();
    }

    @Test
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    void readsOnlyCurrentPublicationAndUsesNumericSourceTimestampsForFreshness() {
        var installation = PilotSnapshotStore.INSTALLATION;
        var node = PilotSnapshotStore.id("node", 7701);
        var device = PilotSnapshotStore.id("device", 7702);
        var reviewed = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO vzljot_installation(id,installation_code,created_at,updated_at)
            VALUES (?,'SHEET-FRESHNESS-TEST',now(),now())
            """, installation);
        jdbc.update("""
            INSERT INTO vz_node_ref(id,installation_id,external_node_id,name,source_hash,observed_at,last_seen_at)
            VALUES (?,?,7701,'Fixture node',repeat('1',64),now(),now())
            """, node, installation);
        jdbc.update("""
            INSERT INTO vz_device_ref(id,installation_id,external_device_id,name,normalized_name,source_hash,
                observed_at,last_seen_at)
            VALUES (?,?,7702,'Fixture device','FIXTURE DEVICE',repeat('2',64),now(),now())
            """, device, installation);
        jdbc.update("""
            INSERT INTO vz_node_equip_ref(id,installation_id,external_node_equip_id,node_id,device_id,source_hash,
                observed_at,last_seen_at)
            VALUES (?,?,7703,?,?,repeat('3',64),now(),now())
            """, UUID.randomUUID(), installation, node, device);
        jdbc.update("""
            INSERT INTO uute_binding(id,node_id,review_state,mapping_source,created_at,updated_at)
            VALUES (?,?,'REVIEWED','GENERATED_FIXTURE',now(),now())
            """, reviewed, node);
        jdbc.update("""
            INSERT INTO pilot_snapshot(version,installation_id,schema_fingerprint,period_start,period_end,captured_at)
            VALUES ('published',?,repeat('4',64),'2026-11-30T08:00:00Z','2026-11-30T11:00:00Z','2026-11-30T09:30:00Z'),
                   ('unpublished',?,repeat('4',64),'2026-11-30T08:00:00Z','2026-11-30T11:00:00Z','2026-11-30T09:45:00Z')
            """, installation, installation);
        jdbc.update("""
            INSERT INTO pilot_refresh_status(id,last_attempt_at,last_success_at,current_snapshot_version)
            VALUES (1,now(),now(),'published')
            ON CONFLICT(id) DO UPDATE SET current_snapshot_version=excluded.current_snapshot_version
            """);
        jdbc.update("""
            INSERT INTO pilot_reading(snapshot_version,device_id,source_key,source_time,t1,t2)
            VALUES ('published',?,1,'2026-11-30T09:00:00Z',0,NULL),
                   ('unpublished',?,2,'2026-11-30T09:00:00Z',0,0)
            """, device, device);
        var pilot = new PilotProperties(true, List.of(7702), Instant.parse("2026-11-30T08:00:00Z"),
            Instant.parse("2026-11-30T11:00:00Z"));
        var clock = Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneOffset.UTC);
        var status = new SheetUuteReadingStatus(new NamedParameterJdbcTemplate(jdbc), json, pilot, clock);
        assertThat(status.snapshot(Set.of(reviewed)).get(reviewed).asText()).isEqualTo("NO_NUMERIC_PILOT_READINGS");
        jdbc.update("UPDATE pilot_reading SET t2=0 WHERE snapshot_version='published' AND device_id=?", device);
        assertThat(status.snapshot(Set.of(reviewed)).get(reviewed).asText()).isEqualTo("RECENT_PILOT_TIMESTAMPS");
        jdbc.update("UPDATE pilot_refresh_status SET current_snapshot_version=NULL,last_success_at=? WHERE id=1",
            Timestamp.from(clock.instant()));
        assertThat(status.snapshot(Set.of(reviewed)).get(reviewed).asText()).isEqualTo("NO_PUBLISHED_PILOT");
    }

    @Test
    void reconciliationCredentialIsReadOnlyAndBoundToItsMethodAndWorkbook() throws Exception {
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding);
        String sample = """
            {"workbookId":"synthetic-stage-workbook","tabId":0,"fieldCodes":["accessNotes"],"rows":[
                {"row":2,"recordId":"%s","version":%d,"cells":{"accessNotes":null}}
            ]}
            """.formatted(binding, version);
        var runner = SheetProjectionController.MACHINE_PATH;
        String auth = "Bearer " + RUNNER_TOKEN;
        mvc.perform(post(runner).contentType(MediaType.APPLICATION_JSON).content(sample).header("Authorization", auth))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.rows[0].state").value("VERSION_MATCH"));
        mvc.perform(post(runner).contentType(MediaType.APPLICATION_JSON)
                .content(sample.replace("synthetic-stage-workbook", "other-workbook")).header("Authorization", auth))
            .andExpect(status().isUnprocessableContent());
        for (var bad : List.of("Bearer " + "x".repeat(43), auth + "=", "Bearer  " + RUNNER_TOKEN)) {
            mvc.perform(post(runner).contentType(MediaType.APPLICATION_JSON).content(sample).header("Authorization", bad))
                .andExpect(status().isUnauthorized()).andExpect(header().string("WWW-Authenticate", "Bearer"));
        }
        mvc.perform(post(runner).contentType(MediaType.APPLICATION_JSON).content(sample).header("Authorization", auth, auth))
            .andExpect(status().isUnauthorized());
        mvc.perform(post(runner).contentType(MediaType.APPLICATION_JSON).content(sample))
            .andExpect(status().isUnauthorized());
        mvc.perform(get(runner).header("Authorization", auth)).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH + "/projection/compare").contentType(MediaType.APPLICATION_JSON).content(sample)
                .header("Authorization", auth).with(csrf()))
            .andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).param("firstLogRow", "2").contentType(MediaType.APPLICATION_JSON)
                .content("[]").header("Authorization", auth).with(csrf()))
            .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding))
            .isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_observation", Long.class)).isZero();
    }

    @Test
    void resolvesAnUnexplainedLiteralThroughTheDomainAndKeepsAnIndependentReceipt() throws Exception {
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding);
        var finding = detectedFinding(version, "  Recovered staging text  ", "USE_SHEET");
        var result = resolveDetected(finding, RoleCode.ADMINISTRATOR).andExpect(status().isOk())
            .andExpect(jsonPath("$.versionBefore").value(version))
            .andExpect(jsonPath("$.versionAfter").value(version + 1)).andReturn().getResponse().getContentAsString();
        assertThat(resolveDetected(finding, RoleCode.ADMINISTRATOR).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString()).isEqualTo(result);
        finding.put("row", 14);
        resolveDetected(finding, RoleCode.ADMINISTRATOR)
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SHEET_SHADOW_ALREADY_RESOLVED"));
        assertThat(jdbc.queryForObject("SELECT observed_raw FROM sheet_shadow_detected_resolution", String.class))
            .isEqualTo("  Recovered staging text  ");
        assertThat(jdbc.queryForObject("SELECT last_log_row FROM sheet_shadow_checkpoint", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_observation", Long.class)).isZero();
        assertThat(jdbc.queryForObject("""
            SELECT metadata->>'evidenceSource' FROM change_event
            WHERE id=(SELECT history_event_id FROM sheet_shadow_detected_resolution)
            """, String.class)).isEqualTo("RECONCILIATION_REVIEW");
        String id = json.readTree(result).path("historyEventId").asText();
        projectionDecision(id, RoleCode.ADMINISTRATOR).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.recordId").value(binding.toString()))
            .andExpect(jsonPath("$.sheetVersion").value(version))
            .andExpect(jsonPath("$.applicationVersion").value(version + 1))
            .andExpect(jsonPath("$.lastLogRow").value(1))
            .andExpect(jsonPath("$.lastEventId").value(nullValue()))
            .andExpect(jsonPath("$.superseded").value(false));
        projectionDecision(id, RoleCode.VIEWER).andExpect(status().isForbidden());
        var later = event(binding, version + 1, "Newer staging edit");
        send(2, later).andExpect(status().isOk());
        projectionDecision(id, RoleCode.ADMINISTRATOR).andExpect(status().isOk())
            .andExpect(jsonPath("$.lastEventId").value(later.path(1).asText()))
            .andExpect(jsonPath("$.superseded").value(true));
    }

    @Test
    void refusesRecordedStaleProtectedOrUnauthorizedDetectedDecisions() throws Exception {
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding);
        var finding = detectedFinding(version, "fresh retained staging text", "KEEP_APPLICATION");
        var endpoint = PATH + "/detected-resolution";
        mvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON).content(finding.toString())
                .with(authentication(actor(RoleCode.ADMINISTRATOR)))).andExpect(status().isForbidden());
        resolveDetected(finding, RoleCode.VIEWER).andExpect(status().isForbidden());
        mvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON).content(finding.toString()).with(csrf())
                .header("Authorization", "Bearer " + RUNNER_TOKEN)).andExpect(status().isUnauthorized());
        resolveDetected(detectedFinding(version + 1, "stale correction", "USE_SHEET"), RoleCode.ADMINISTRATOR)
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SHEET_SHADOW_VERSION_CONFLICT"));
        resolveDetected(finding.deepCopy().put("fieldCode", "referenceCanonicalAddress"), RoleCode.ADMINISTRATOR)
            .andExpect(status().isUnprocessableContent());
        send(2, event(binding, version, "fresh retained staging text")).andExpect(status().isOk());
        resolveDetected(finding, RoleCode.ADMINISTRATOR)
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SHEET_SHADOW_FINDING_CHANGED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sheet_shadow_detected_resolution", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding)).isEqualTo(version);
    }

    private tools.jackson.databind.node.ObjectNode detectedFinding(int version, String raw, String choice) {
        var found = json.createObjectNode().put("workbookId", "synthetic-stage-workbook").put("tabId", 0)
            .put("row", 2).put("recordId", binding.toString()).put("fieldCode", "accessNotes");
        found.putObject("observed").put("stringValue", raw);
        found.set("decision", decision(choice, version));
        return found;
    }

    private org.springframework.test.web.servlet.ResultActions resolveDetected(
            tools.jackson.databind.JsonNode finding, RoleCode role) throws Exception {
        return mvc.perform(post(PATH + "/detected-resolution").contentType(MediaType.APPLICATION_JSON)
            .content(finding.toString()).with(authentication(actor(role))).with(csrf()));
    }

    private org.springframework.test.web.servlet.ResultActions projectionDecision(String id, RoleCode role)
            throws Exception {
        return mvc.perform(get(PATH + "/projection/decisions/{id}", id)
            .param("workbookId", "synthetic-stage-workbook").param("tabId", "0").with(authentication(actor(role))));
    }

    private tools.jackson.databind.node.ObjectNode decision(String choice, int version) {
        return json.createObjectNode().put("choice", choice).put("expectedVersion", version)
            .put("reason", "Reviewed against staging evidence");
    }

    @Test
    void intakeRunnerAppendsObservationsWithItsOwnIdentityAndCheckpoint() throws Exception {
        String path = SheetIntakeRunnerController.PATH;
        String auth = "Bearer " + INTAKE_TOKEN;
        String workbook = "synthetic-stage-workbook";
        mvc.perform(get(path).param("workbookId", workbook).param("eventTabId", "123")
                .header("Authorization", auth))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.lastLogRow").value(1)).andExpect(jsonPath("$.workbookId").value(workbook))
            .andExpect(jsonPath("$.eventTabId").value(123));
        int version = jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding);
        var first = event(binding, version, "Synthetic first change");
        send(2, first).andExpect(status().isOk());
        var next = event(binding, version, "Synthetic next change");
        var rows = json.createArrayNode().add(first).add(next);
        for (var bad : List.of("Bearer " + RUNNER_TOKEN, "Bearer " + "c".repeat(43))) {
            mvc.perform(post(path).param("workbookId", workbook).param("eventTabId", "123")
                    .param("firstLogRow", "2").contentType(MediaType.APPLICATION_JSON).content(rows.toString())
                    .header("Authorization", bad))
                .andExpect(status().isUnauthorized());
        }
        mvc.perform(get(path).param("workbookId", workbook).param("eventTabId", "123")
                .cookie(new jakarta.servlet.http.Cookie("VZLJOT_SESSION", SESSION.toString())))
            .andExpect(status().isUnauthorized());
        mvc.perform(get(path).param("workbookId", workbook).param("eventTabId", "123")
                .header("Authorization", auth, auth)).andExpect(status().isUnauthorized());
        mvc.perform(post(path).param("workbookId", workbook).param("eventTabId", "888")
                .param("firstLogRow", "2").contentType(MediaType.APPLICATION_JSON).content(rows.toString())
                .header("Authorization", auth)).andExpect(status().isUnprocessableContent());
        mvc.perform(get(path).param("workbookId", "other-workbook").param("eventTabId", "123")
                .header("Authorization", auth)).andExpect(status().isUnprocessableContent());
        mvc.perform(post(path).param("workbookId", workbook).param("eventTabId", "123")
                .param("firstLogRow", "2").contentType(MediaType.APPLICATION_JSON).content(rows.toString())
                .header("Authorization", auth))
            .andExpect(status().isOk()).andExpect(jsonPath("$.lastLogRow").value(3))
            .andExpect(jsonPath("$.ingestedRows").value(1)).andExpect(jsonPath("$.replayedRows").value(1));
        next.set(14, json.valueToTree("Altered"));
        mvc.perform(post(path).param("workbookId", workbook).param("eventTabId", "123")
                .param("firstLogRow", "3").contentType(MediaType.APPLICATION_JSON)
                .content(json.createArrayNode().add(next).toString()).header("Authorization", auth))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SHEET_SHADOW_LOG_CHANGED"));
        mvc.perform(post(SheetProjectionController.MACHINE_PATH).contentType(MediaType.APPLICATION_JSON)
                .content("{}").header("Authorization", auth)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "/conflicts").header("Authorization", auth)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/inventory/devices").header("Authorization", auth)).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT ingested_by FROM sheet_shadow_observation WHERE log_row=2", UUID.class))
            .isEqualTo(USER);
        assertThat(jdbc.queryForList("SELECT ingest_source FROM sheet_shadow_observation ORDER BY log_row", String.class))
            .containsExactly("ADMINISTRATOR", "STAGING_RUNNER");
        assertThat(jdbc.queryForObject("SELECT ingested_by FROM sheet_shadow_observation WHERE log_row=3", UUID.class))
            .isNull();
        assertThat(jdbc.queryForObject("SELECT version FROM uute_binding WHERE id=?", Integer.class, binding))
            .isEqualTo(version);
    }

    private org.springframework.test.web.servlet.ResultActions resolve(int logRow, tools.jackson.databind.JsonNode decision)
            throws Exception {
        return mvc.perform(post(PATH + "/conflicts/{row}/resolution", logRow).contentType(MediaType.APPLICATION_JSON)
            .content(decision.toString()).with(authentication(actor(RoleCode.ADMINISTRATOR))).with(csrf()));
    }

    private ArrayNode event(UUID id, int version, String value) {
        return json.createArrayNode()
            .add(1).add(UUID.randomUUID().toString()).add(UUID.randomUUID().toString())
            .add("synthetic-stage-workbook").add(0).add(id.toString()).add("accessNotes")
            .add(version).add(Instant.now().toString()).add("").add(2).add(20)
            .add("").add(false).add(value).add("CELL_DISPLAY").add("BOUND");
    }

    private org.springframework.test.web.servlet.ResultActions send(int firstRow, ArrayNode... events) throws Exception {
        var rows = json.createArrayNode();
        for (var event : events) rows.add(event);
        return mvc.perform(post(PATH).param("firstLogRow", Integer.toString(firstRow))
            .contentType(MediaType.APPLICATION_JSON).content(rows.toString())
            .with(authentication(actor(RoleCode.ADMINISTRATOR))).with(csrf()));
    }
}
