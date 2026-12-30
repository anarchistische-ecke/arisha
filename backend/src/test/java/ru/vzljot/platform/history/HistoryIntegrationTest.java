package ru.vzljot.platform.history;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;

@SpringBootTest(properties={"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL", matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Transactional
@WithMockUser(authorities="inventory.read")
class HistoryIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="history_test_"+UUID.randomUUID().toString().replace("-", "");
    static final Instant AT=Instant.parse("2026-09-30T12:00:00Z");
    static final HistoryService.Filter ALL=new HistoryService.Filter(null,null,null,null,null,null,null,null,null);
    @Autowired JdbcTemplate jdbc;
    @Autowired HistoryService service;
    @Autowired HistoryWriter writer;
    @Autowired WebApplicationContext context;
    UUID owner, other, device;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));
        r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA); r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @BeforeEach void seed() {
        owner=UUID.randomUUID(); other=UUID.randomUUID(); device=UUID.randomUUID();
        for (var id:List.of(owner,other)) jdbc.update("""
            INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at)
            VALUES (?,?,'History reader','unusable',false,now(),now(),now())
            """,id,id.toString());
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE"); }
    UUID event(String entity, UUID id, String action, String source, UUID actor, Instant at, Object before, Object after, Object details) {
        return writer.record(new HistoryWriter.Change(entity,id,action,source,actor,at,
                source.equals("VZLJOT_EXTERNAL")?"OBSERVATION_ONLY":"EXACT",
                source.equals("VZLJOT_EXTERNAL")?at.minusSeconds(120):null,at,before,after,details,Map.of()));
    }
    UUID view(UUID actor, String name) {
        return event("SAVED_VIEW",UUID.randomUUID(),"SAVED_VIEW_CREATED","APPLICATION",actor,AT,null,Map.of("name",name),null);
    }
    HistoryService.Page list(HistoryService.Filter filter) { return service.list(owner,filter,null,50); }
    HistoryService.Filter field(String field) { return new HistoryService.Filter(null,null,null,null,null,null,null,null,field); }

    @Test void reviewedBusinessImportsAreSharedWithoutExposingPrivateCellsOrExternalReviewer() throws Exception {
        var node=UUID.randomUUID();var receipt=UUID.randomUUID();
        var imported=event("UUTE",UUID.randomUUID(),"UUTE_BASELINE_IMPORTED","APPLICATION",other,AT,null,
            Map.of("nodeId",node,"sourceRow",42,"reviewState","REVIEWED","cells","PRIVATE_SOURCE_CELLS"),
            Map.of("importId",receipt,"originalReviewer","PRIVATE_EXTERNAL_REVIEWER","workbookSha256","PRIVATE_HASH"));
        event("UUTE",UUID.randomUUID(),"UNSUPPORTED_BUSINESS_EVENT","APPLICATION",other,AT,null,null,null);
        view(other,"PRIVATE_OTHER_VIEW");
        var filter=new HistoryService.Filter("UUTE",null,null,"UUTE_BASELINE_IMPORTED",null,null,null,null,"reviewState");
        var page=list(filter);
        assertThat(page.items()).extracting(HistoryService.Event::id).containsExactly(imported);
        assertThat(page.items().getFirst().changedFields()).containsExactly("nodeId","sourceRow","reviewState");
        assertThat(page.items().getFirst().afterValues().properties()).hasSize(3);
        assertThat(page.items().getFirst().details().properties()).hasSize(1);
        assertThat(page.items().getFirst().details().path("importId").asText()).isEqualTo(receipt.toString());
        assertThat(list(new HistoryService.Filter("UUTE",null,null,null,"ME",null,null,null,null)).items()).isEmpty();
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/history").with(authentication(auth(false,false))).param("entityType","UUTE").param("eventType","UUTE_BASELINE_IMPORTED"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].eventType").value("UUTE_BASELINE_IMPORTED"))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("PRIVATE_"))));
    }

    @Test void personalOperationsStayOwnerOnlyAndUnknownAggregatesNeverAppear() throws Exception {
        var mine=view(owner,"My view"); view(other,"PRIVATE OTHER VIEW");
        var deleted=event("SAVED_VIEW",UUID.randomUUID(),"SAVED_VIEW_DELETED","APPLICATION",owner,AT,Map.of("name","Deleted"),null,null);
        var export=event("READING_EXPORT",UUID.randomUUID(),"READING_EXPORT_SUCCEEDED","APPLICATION",owner,AT,null,null,Map.of("rows",168));
        event("READING_EXPORT",UUID.randomUUID(),"READING_EXPORT_REQUESTED","APPLICATION",other,AT,null,null,Map.of("format","CSV"));
        event("DEVICE_LIST_EXPORT",null,"DEVICE_LIST_EXPORT_DOWNLOADED","APPLICATION",other,AT,null,null,Map.of("rows",99));
        var publicEvent=event("DEVICE",device,"SOURCE_CHANGED","VZLJOT_EXTERNAL",null,AT,Map.of("serial","OLD"),Map.of("serial","NEW"),null);
        event("ACCOUNT",owner,"PASSWORD_CHANGED","APPLICATION",owner,AT,null,Map.of("password","SECRET"),null);
        event("DEVICE",device,"UNSUPPORTED_EVENT","VZLJOT_EXTERNAL",null,AT,null,null,null);
        assertThat(list(ALL).items()).extracting(HistoryService.Event::id).containsExactlyInAnyOrder(mine,deleted,export,publicEvent);
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/history").with(authentication(auth(true,false))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("PRIVATE OTHER VIEW"))));
    }

    @Test void payloadProjectionDropsSecretsReadingQueriesAndUnknownNestedAttachmentFields() {
        event("DEVICE",device,"SOURCE_CHANGED","VZLJOT_EXTERNAL",null,AT,Map.of("serial","OLD"),
                Map.of("serial","NEW","password","SECRET","attachments",List.of(Map.of("externalNodeId",11,"nodeName","Node","credential","SECRET"))),
                Map.of("password","SECRET","query",Map.of("readings","SECRET")));
        event("READING_EXPORT",UUID.randomUUID(),"READING_EXPORT_REQUESTED","APPLICATION",owner,AT,
                Map.of("password","SECRET"),Map.of("readings","SECRET"),Map.of("format","XLSX","query",Map.of("readings","SECRET")));
        event("SAVED_VIEW",UUID.randomUUID(),"SAVED_VIEW_UPDATED","APPLICATION",owner,AT,null,
                Map.of("name","Safe","configuration",Map.of("q","СПТ","password","SECRET","columnWidths",Map.of("serial",180,"password","SECRET"))),null);
        for(var entry:list(ALL).items()) {
            assertThat(String.valueOf(entry.beforeValues())+entry.afterValues()+entry.details()).doesNotContain("SECRET","password","readings","credential");
        }
        var external=list(ALL).items().stream().filter(e->e.entityType().equals("DEVICE")).findFirst().orElseThrow();
        assertThat(external.occurredAt()).isNull();
        assertThat(external.observedAfter()).isEqualTo(AT.minusSeconds(120));
        assertThat(external.actorName()).isNull();
        assertThat(external.changedFields()).contains("serial");
    }

    @Test void filtersUseExclusiveObservationEndAndActualChangedFields() {
        event("DEVICE",device,"SOURCE_CHANGED","VZLJOT_EXTERNAL",null,AT,Map.of("serial","OLD","name","Same"),Map.of("serial","NEW","name","Same"),null);
        event("DEVICE",device,"SOURCE_CHANGED","VZLJOT_EXTERNAL",null,AT.plusSeconds(60),Map.of("name","Same"),Map.of("name","New"),null);
        view(owner,"View");
        assertThat(list(field("serial")).items()).hasSize(1);
        var filter=new HistoryService.Filter("DEVICE",device,"VZLJOT_EXTERNAL","SOURCE_CHANGED","UNKNOWN","OBSERVATION_ONLY",AT,AT.plusSeconds(60),"serial");
        assertThat(list(filter).items()).hasSize(1);
        assertThat(list(new HistoryService.Filter(null,null,null,null,"ME",null,null,null,null)).items()).hasSize(1);
        assertThat(list(new HistoryService.Filter(null,null,null,null,null,null,AT.minusSeconds(60),AT,null)).items()).isEmpty();
    }

    @Test void keysetPagesHandleTimestampTiesAndNewerAppendsWithoutRepeatingOrLosingEvents() {
        var expected=new HashSet<UUID>();
        for(int i=0;i<7;i++) expected.add(view(owner,"View "+i));
        var first=service.list(owner,ALL,null,2);
        var collected=new ArrayList<>(first.items().stream().map(HistoryService.Event::id).toList());
        var newer=event("SAVED_VIEW",UUID.randomUUID(),"SAVED_VIEW_CREATED","APPLICATION",owner,AT.plusSeconds(60),null,Map.of("name","New"),null);
        var cursor=first.nextCursor();
        while(cursor!=null) {
            var next=service.list(owner,ALL,cursor,2);
            collected.addAll(next.items().stream().map(HistoryService.Event::id).toList()); cursor=next.nextCursor();
        }
        assertThat(collected).hasSize(7).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(expected);
        assertThat(service.list(owner,ALL,null,2).items().getFirst().id()).isEqualTo(newer);
    }

    @Test void rejectsBadFiltersAndForeignOrChangedFilterCursors() {
        view(owner,"One"); view(owner,"Two");
        var cursor=service.list(owner,ALL,null,1).nextCursor();
        assertThatThrownBy(()->service.list(other,ALL,cursor,1)).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->service.list(owner,field("name"),cursor,1)).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->service.list(owner,ALL,"invalid",1)).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->service.list(owner,ALL,"x".repeat(1000),1)).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->service.list(owner,ALL,null,101)).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->list(field("password"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->list(new HistoryService.Filter(null,null,null,null,null,null,AT,AT,null))).isInstanceOf(ApiException.class);
    }

    @Test void endpointRequiresAuthenticationPermissionAndCompletedPasswordChange() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/history").with(anonymous())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/history").with(user("no-permissions"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/history").with(authentication(auth(false,true))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
        mvc.perform(get("/api/v1/history").with(authentication(auth(false,false))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nextCursor").isEmpty());
        mvc.perform(get("/api/v1/history").param("from","invalid").with(authentication(auth(false,false))))
                .andExpect(status().isUnprocessableEntity());
    }

    UsernamePasswordAuthenticationToken auth(boolean admin, boolean rotate) {
        var roles=Set.of(admin?RoleCode.ADMINISTRATOR:RoleCode.VIEWER);
        var principal=new AuthenticatedUser(owner,UUID.randomUUID(),"reader","History reader",roles,Set.of("inventory.read"),rotate);
        return UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of(new SimpleGrantedAuthority("inventory.read")));
    }
}
