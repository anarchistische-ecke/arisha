package ru.vzljot.platform.issues;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static ru.vzljot.platform.issues.IssueModels.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.*;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.ControlledClockSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.*;
import tools.jackson.databind.*;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false","app.operations.sampling-enabled=false",
    "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Transactional
@WithMockUser(authorities={"inventory.read","issues.edit","issues.assign"})
class IssueRollupIntegrationTest extends ControlledClockSchemaTest {
    static final String SCHEMA="issue_rollups_"+UUID.randomUUID().toString().replace("-","");
    static final Instant NOW=Instant.parse("2026-11-04T16:00:00Z");
    @Autowired JdbcTemplate jdbc;
    @Autowired IssueService issues;
    @Autowired IssueRollupService rollups;
    @Autowired ObjectMapper json;
    @Autowired WebApplicationContext context;
    @MockitoBean Clock clock;
    UUID uute,device;
    AuthenticatedUser actor;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}
    @BeforeEach void setup() {
        when(clock.instant()).thenReturn(NOW);var user=UUID.randomUUID();var session=UUID.randomUUID();var stamp=Timestamp.from(NOW);
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES (?,?,?,'not-a-login-password',false,?,?,?)",
            user,"rollup-fixture-"+user,"Synthetic rollup operator",stamp,stamp,stamp);
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'ADMINISTRATOR',?)",user,stamp);
        jdbc.update("INSERT INTO application_session(id,token_hash,user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at) VALUES (?,?,?,?,?,?,?)",
            session,UUID.randomUUID().toString().replace("-","").repeat(2),user,stamp,stamp,Timestamp.from(NOW.plusSeconds(3600)),Timestamp.from(NOW.plusSeconds(7200)));
        actor=new AuthenticatedUser(user,session,"fixture","Synthetic rollup operator",Set.of(RoleCode.ADMINISTRATOR),RoleCode.ADMINISTRATOR.permissions(),false);
        uute=jdbc.queryForObject("SELECT id FROM uute_binding WHERE active AND review_state='REVIEWED' ORDER BY id LIMIT 1",UUID.class);
        device=jdbc.queryForObject("SELECT a.device_id FROM uute_binding b JOIN vz_node_equip_ref a ON a.node_id=b.node_id WHERE b.id=? AND a.active ORDER BY a.id LIMIT 1",UUID.class,uute);
    }
    String key() {return "rollup-fixture-"+UUID.randomUUID();}
    Issue create(UUID device,String description,Map<String,Object> extra) {
        var values=new HashMap<String,JsonNode>();values.put("description",json.valueToTree(description));extra.forEach((k,v)->values.put(k,json.valueToTree(v)));
        return issues.create(actor,key(),new Create(uute,device,null,null,values,"Synthetic rollup work"));
    }
    Issue transition(Issue issue,String state) {return issues.transition(actor,issue.id(),key(),new Transition(issue.version(),state,"Synthetic rollup transition",
        state.equals("RESOLVED")?"Synthetic repair result":null,state.equals("RESOLVED")?"Synthetic verified reading":null));}
    @Test void aggregatesExactCountsBoundedActivePreviewsAndLatestResolutionWithoutInferringState() {
        jdbc.update("INSERT INTO operational_dictionary(dictionary_key,entry_code,label,normalized_label,active,updated_by,updated_at) VALUES ('issueProcurement','ROLLUP_ORDERED','Заказано','заказано',true,?,?)",actor.userId(),Timestamp.from(NOW));
        var high=create(device,"High "+"x".repeat(400),Map.of("priority","HIGH","dueDate","2026-11-04","requiredAction","Replace synthetic seal","workResult","Synthetic active inspection","materialRequirement","Synthetic material","equipmentName","Seal","equipmentQuantity",2.5,"procurementCode","ROLLUP_ORDERED","plannedWorkDate","2026-11-06","actualWorkDate","2026-11-04"));
        var critical=create(device,"Critical synthetic fault",Map.of("priority","CRITICAL","dueDate","2026-11-03"));
        create(null,"General UUTE fault",Map.of());
        var cancelled=transition(create(device,"Cancelled synthetic fault",Map.of()),"CANCELLED");
        var closed=transition(transition(create(device,"Resolved synthetic fault",Map.of("priority","CRITICAL")),"IN_PROGRESS"),"RESOLVED");
        for(int n=0;n<3;n++)create(device,"Extra synthetic fault "+n,Map.of());
        jdbc.update("UPDATE operational_dictionary SET active=false WHERE dictionary_key='issueProcurement' AND entry_code='ROLLUP_ORDERED'");
        var history=jdbc.queryForObject("SELECT count(*) FROM change_event",Long.class);
        var batch=rollups.get("UUTE",List.of(uute));var item=batch.items().getFirst();
        assertThat(batch.previewLimit()).isEqualTo(5);assertThat(batch.computedAt()).isEqualTo(NOW);
        assertThat(item.totalCount()).isEqualTo(8);assertThat(item.openCount()).isEqualTo(6);assertThat(item.resolvedCount()).isEqualTo(1);assertThat(item.cancelledCount()).isEqualTo(1);
        assertThat(item.overdueCount()).isEqualTo(1);assertThat(item.highestOpenPriority()).isEqualTo("CRITICAL");assertThat(item.earliestDueDate()).isEqualTo("2026-11-03");
        assertThat(item.previewedActiveCount()).isEqualTo(5);assertThat(item.activeHasMore()).isTrue();
        assertThat(item.faultSummary()).startsWith("INC-"+critical.number()).contains("INC-"+high.number(),"…").doesNotContain("Resolved synthetic fault","Cancelled synthetic fault");
        assertThat(item.requiredAction()).contains("Replace synthetic seal");assertThat(item.materialNeed()).contains("Synthetic material");
        assertThat(item.requiredEquipment()).contains("Seal × 2.5");assertThat(item.procurementStatus()).contains("Заказано").doesNotContain("ROLLUP_ORDERED");
        assertThat(item.workDateSummary()).contains("план: 2026-11-06; факт: 2026-11-04");
        assertThat(item.verificationResult()).contains("Synthetic active inspection","Synthetic verified reading","устранена 2026-11-04");
        assertThat(item.lastResolved().id()).isEqualTo(closed.id());assertThat(item.lastResolved().resolvedAt()).isEqualTo(NOW);
        assertThat(rollups.get("DEVICE",List.of(device)).items().getFirst().totalCount()).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uute_operational_profile",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event",Long.class)).isEqualTo(history);
        var reopened=transition(closed,"IN_PROGRESS");
        var refreshed=rollups.get("UUTE",List.of(uute)).items().getFirst();
        assertThat(refreshed.openCount()).isEqualTo(7);assertThat(refreshed.resolvedCount()).isZero();assertThat(refreshed.lastResolved()).isNull();
        assertThat(refreshed.verificationResult()).doesNotContain("Synthetic verified reading");
    }
    @Test void countsMoscowCalendarOverdueAndKeepsDeviceAndUuteScopesDistinct() {
        var general=create(null,"Synthetic general scope",Map.of("dueDate","2026-11-04"));
        var direct=create(device,"Synthetic device scope",Map.of("priority","HIGH"));
        assertThat(rollups.get("DEVICE",List.of(device)).items().getFirst().openCount()).isEqualTo(1);
        assertThat(rollups.get("UUTE",List.of(uute)).items().getFirst().overdueCount()).isZero();
        when(clock.instant()).thenReturn(Instant.parse("2026-11-04T21:30:00Z"));
        assertThat(rollups.get("UUTE",List.of(uute)).items().getFirst().overdueCount()).isEqualTo(1);
        jdbc.update("UPDATE vz_node_equip_ref SET active=false WHERE device_id=?",device);
        assertThat(rollups.get("DEVICE",List.of(device)).items().getFirst().openCount()).isEqualTo(1);
    }
    @Test void validatesTheWholeBatchAndReturnsHonestZeroesForKnownEmptyTargets() {
        var targets=new ArrayList<>(jdbc.queryForList("SELECT id FROM uute_binding ORDER BY id LIMIT 2",UUID.class));Collections.reverse(targets);
        assertThat(rollups.get("UUTE",targets).items()).extracting(IssueRollupService.Rollup::entityId).containsExactlyElementsOf(targets);
        var item=rollups.get("UUTE",List.of(uute)).items().getFirst();assertThat(item.totalCount()).isZero();
        assertThat(item.faultSummary()).isNull();assertThat(item.highestOpenPriority()).isNull();assertThat(item.lastUpdatedAt()).isNull();
        for(var ids:List.of(List.<UUID>of(),List.of(uute,uute),Collections.nCopies(101,uute)))
            assertThatThrownBy(()->rollups.get("UUTE",ids)).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("ISSUE_ROLLUP_SCOPE_INVALID"));
        assertThatThrownBy(()->rollups.get("NODE",List.of(uute))).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->rollups.get("UUTE",List.of(uute,UUID.randomUUID()))).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("ISSUE_ROLLUP_TARGET_NOT_FOUND"));
    }
    @Test @WithMockUser(authorities="inventory.read") void readersCanFetchBoundedRollupsWithoutWritePermissions() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/issues/rollups").param("entityType","UUTE").param("ids",uute.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].openCount").value(0));
    }
    @Test @WithAnonymousUser void anonymousRollupAccessIsDenied() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/issues/rollups").param("entityType","UUTE").param("ids",uute.toString())).andExpect(status().isUnauthorized());
    }
    @Test @WithMockUser(authorities="readings.read") void theServiceAndHttpBothRequireInventoryRead() throws Exception {
        assertThatThrownBy(()->rollups.get("UUTE",List.of(uute))).isInstanceOf(AccessDeniedException.class);
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/issues/rollups").param("entityType","UUTE").param("ids",uute.toString())).andExpect(status().isForbidden());
    }
}
