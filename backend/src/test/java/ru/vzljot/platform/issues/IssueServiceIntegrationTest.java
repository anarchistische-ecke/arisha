package ru.vzljot.platform.issues;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static ru.vzljot.platform.issues.IssueModels.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ru.vzljot.platform.ControlledClockSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import ru.vzljot.platform.history.HistoryService;
import ru.vzljot.platform.history.HistoryWriter;
import ru.vzljot.platform.operations.OperationalDictionaryService;
import ru.vzljot.platform.operations.OperationalProfileModels.DictionaryEdit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false","app.operations.sampling-enabled=false",
    "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities={"inventory.read","issues.edit","issues.assign"})
class IssueServiceIntegrationTest extends ControlledClockSchemaTest {
    static final String SCHEMA="issues_service_"+UUID.randomUUID().toString().replace("-","");
    @Autowired JdbcTemplate jdbc;
    @Autowired IssueService issues;
    @Autowired ObjectMapper json;
    @Autowired IssueReadService read;
    @Autowired HistoryService history;
    @Autowired HistoryWriter writer;
    @Autowired OperationalDictionaryService dictionaries;
    @Autowired WebApplicationContext context;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @MockitoBean Clock clock;
    UUID user,session,uute,device;
    AuthenticatedUser actor;
    final Instant now=Instant.parse("2026-11-04T16:00:00.123456Z");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}
    @BeforeEach void setup() {
        when(clock.instant()).thenReturn(now);user=UUID.randomUUID();session=UUID.randomUUID();
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES (?,?,?,'not-a-login-password',false,?,?,?)",
            user,"issue-fixture-"+user,"Synthetic issue author",ts(),ts(),ts());
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'ADMINISTRATOR',?)",user,ts());
        jdbc.update("INSERT INTO application_session(id,token_hash,user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at) VALUES (?,?,?,?,?,?,?)",
            session,UUID.randomUUID().toString().replace("-","").repeat(2),user,ts(),ts(),Timestamp.from(now.plusSeconds(300)),Timestamp.from(now.plusSeconds(3600)));
        actor=new AuthenticatedUser(user,session,"fixture","Synthetic issue author",Set.of(RoleCode.ADMINISTRATOR),RoleCode.ADMINISTRATOR.permissions(),false);
        uute=jdbc.queryForObject("SELECT id FROM uute_binding WHERE active AND review_state='REVIEWED' ORDER BY id LIMIT 1",UUID.class);
        device=jdbc.queryForObject("SELECT a.device_id FROM uute_binding b JOIN vz_node_equip_ref a ON a.node_id=b.node_id WHERE b.id=? AND a.active ORDER BY a.id LIMIT 1",UUID.class,uute);
    }
    Timestamp ts() {return Timestamp.from(now);}
    String key() {return "issue-fixture-"+UUID.randomUUID();}
    Map<String,JsonNode> fields(String description) {return Map.of("description",json.valueToTree(description));}
    Create request(String description) {return new Create(uute,device,null,null,fields(description),"Synthetic creation reason");}
    Issue create() {return issues.create(actor,key(),request("Synthetic fault"));}
    int count(String table,UUID id) {return jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE issue_id=?",Integer.class,id);}
    void code(Runnable work,String expected) {assertThatThrownBy(work::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo(expected));}

    @Test void creationAndReplayAreAtomicWithoutInferringOperationalState() {
        int profiles=jdbc.queryForObject("SELECT count(*) FROM uute_operational_profile",Integer.class);
        var key=key();var request=request("Synthetic fault");var first=issues.create(actor,key,request);
        assertThat(first.state()).isEqualTo("OPEN");assertThat(first.fields()).containsEntry("priority",json.valueToTree("NORMAL"));
        assertThat(first.uuteId()).isEqualTo(uute);assertThat(first.deviceId()).isEqualTo(device);assertThat(first.number()).isPositive();
        assertThat(issues.create(actor,key,request)).isEqualTo(first);assertThat(count("issue_command",first.id())).isEqualTo(1);
        code(()->issues.create(actor,key,request("Different fault")),"ISSUE_KEY_REUSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_id=?",Integer.class,first.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id=?",Integer.class,first.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uute_operational_profile",Integer.class)).isEqualTo(profiles);
    }
    @Test void staleEditReturnsCurrentIssueAndReplayKeepsItsOriginalVersion() {
        var first=create();var key=key();var request=new Edit(first.version(),Map.of("priority",json.valueToTree("HIGH")),false,null,"Synthetic priority change");
        var changed=issues.edit(actor,first.id(),key,request);assertThat(changed.version()).isEqualTo(1);
        assertThatThrownBy(()->issues.edit(actor,first.id(),key(),request)).isInstanceOfSatisfying(ApiException.class,e->{
            assertThat(e.code()).isEqualTo("ISSUE_VERSION_CONFLICT");assertThat(e.currentResource()).isEqualTo(changed);
        });
        issues.comment(actor,first.id(),key(),new CommentRequest(1,"Synthetic later work",true));
        assertThat(issues.edit(actor,first.id(),key,request)).isEqualTo(changed);
        assertThat(issues.get(first.id()).version()).isEqualTo(2);
    }
    @Test void resolutionAndReopeningPreservePriorResolutionInImmutableTransitionHistory() {
        var first=create();
        var running=issues.transition(actor,first.id(),key(),new Transition(0,"IN_PROGRESS","Synthetic start",null,null));
        code(()->issues.transition(actor,first.id(),key(),new Transition(1,"RESOLVED","Synthetic resolution"," ",null)),"ISSUE_RESOLUTION_REQUIRED");
        var resolved=issues.transition(actor,first.id(),key(),new Transition(running.version(),"RESOLVED","Synthetic resolution","Synthetic repaired device","Synthetic verified reading"));
        assertThat(resolved.resolvedAt()).isEqualTo(now);assertThat(resolved.fields()).containsKey("resolutionSummary");
        code(()->issues.edit(actor,first.id(),key(),new Edit(resolved.version(),fields("Bypass terminal state"),false,null,"Synthetic edit")),"ISSUE_TERMINAL");
        var reopened=issues.transition(actor,first.id(),key(),new Transition(resolved.version(),"IN_PROGRESS","Synthetic repeat fault",null,null));
        assertThat(reopened.resolvedAt()).isNull();assertThat(reopened.fields()).doesNotContainKeys("resolutionSummary","verificationResult");
        assertThat(jdbc.queryForObject("SELECT resolution_summary FROM issue_transition WHERE issue_id=? AND to_state='RESOLVED'",String.class,first.id())).isEqualTo("Synthetic repaired device");
        assertThat(count("issue_transition",first.id())).isEqualTo(3);
    }
    @Test void commentsRemainAppendOnlyOnCancelledIssuesAndTheirRetryDoesNotDuplicateWork() {
        var first=create();var cancelled=issues.transition(actor,first.id(),key(),new Transition(0,"CANCELLED","Synthetic duplicate record",null,null));
        var key=key();var request=new CommentRequest(cancelled.version(),"Synthetic cancellation clarification",false);
        var comment=issues.comment(actor,first.id(),key,request);
        assertThat(issues.comment(actor,first.id(),key,request)).isEqualTo(comment);assertThat(count("issue_comment",first.id())).isEqualTo(1);
        assertThat(issues.get(first.id()).state()).isEqualTo("CANCELLED");assertThat(issues.get(first.id()).version()).isEqualTo(2);
        code(()->issues.transition(actor,first.id(),key(),new Transition(2,"OPEN","Attempt to reopen cancellation",null,null)),"ISSUE_TRANSITION_INVALID");
        code(()->issues.comment(actor,first.id(),key(),request),"ISSUE_VERSION_CONFLICT");
    }
    @Test void revokedSessionOrDemotedAccountCannotWriteOrReadAReplayReceipt() {
        var key=key();var request=request("Synthetic fault");issues.create(actor,key,request);
        jdbc.update("UPDATE application_session SET revoked_at=? WHERE id=?",ts(),session);
        code(()->issues.create(actor,key,request),"ACCESS_DENIED");
        jdbc.update("UPDATE application_session SET revoked_at=NULL WHERE id=?",session);
        jdbc.update("UPDATE user_role SET role_code='VIEWER' WHERE user_id=?",user);
        code(()->issues.create(actor,key,request),"ACCESS_DENIED");
    }
    @Test void wrongRelationshipsAndUnsupportedFieldValuesCannotCreateIssues() {
        var ambiguous=jdbc.queryForObject("SELECT id FROM uute_binding WHERE review_state='AMBIGUOUS' LIMIT 1",UUID.class);
        code(()->issues.create(actor,key(),new Create(ambiguous,null,null,null,fields("Synthetic fault"),"Synthetic creation")),"ISSUE_UUTE_REQUIRED");
        code(()->issues.create(actor,key(),new Create(uute,UUID.randomUUID(),null,null,fields("Synthetic fault"),"Synthetic creation")),"ISSUE_DEVICE_MISMATCH");
        code(()->issues.create(actor,key(),new Create(uute,null,UUID.randomUUID(),null,fields("Synthetic fault"),"Synthetic creation")),"ISSUE_ASSIGNEE_UNAVAILABLE");
        code(()->issues.create(actor,key(),new Create(uute,null,null,now.plusSeconds(1),fields("Synthetic fault"),"Synthetic creation")),"ISSUE_DETECTION_INVALID");
        code(()->issues.create(actor,key(),new Create(uute,null,null,null,Map.of("state",json.valueToTree("RESOLVED")),"Synthetic creation")),"ISSUE_FIELDS_INVALID");
    }
    @Test void failedOutboxRollsBackIssueHistoryAndCommandBeforeRetry() {
        var key=key();var request=request("Synthetic rollback fault");
        jdbc.execute("CREATE FUNCTION reject_issue_outbox() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.aggregate_type='ISSUE' THEN RAISE EXCEPTION 'Synthetic outbox failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER reject_issue_outbox BEFORE INSERT ON outbox_event FOR EACH ROW EXECUTE FUNCTION reject_issue_outbox()");
        try {
            assertThatThrownBy(()->issues.create(actor,key,request)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM issue WHERE field_values->>'description'='Synthetic rollback fault'",Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_command WHERE actor_user_id=? AND request_key=?",Integer.class,user,key)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE actor_user_id=?",Integer.class,user)).isZero();
        } finally {jdbc.execute("DROP TRIGGER reject_issue_outbox ON outbox_event");jdbc.execute("DROP FUNCTION reject_issue_outbox()");}
        assertThat(issues.create(actor,key,request).state()).isEqualTo("OPEN");
    }
    @Test void twoConcurrentEditsProduceOneWinnerAndOneCurrentVersionConflict() throws Exception {
        var first=create();var ready=new CountDownLatch(2);var start=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(2)) {
            var futures=new ArrayList<Future<Object>>();
            for(var priority:List.of("HIGH","CRITICAL"))futures.add(executor.submit(()->{
                SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor,null,
                    List.of(new SimpleGrantedAuthority("inventory.read"),new SimpleGrantedAuthority("issues.edit"))));
                ready.countDown();start.await();
                try{return issues.edit(actor,first.id(),key(),new Edit(0,Map.of("priority",json.valueToTree(priority)),false,null,"Synthetic concurrent priority"));}
                catch(ApiException conflict){return conflict.code();}
                finally{SecurityContextHolder.clearContext();}
            }));
            assertThat(ready.await(5,TimeUnit.SECONDS)).isTrue();start.countDown();
            var results=List.of(futures.get(0).get(10,TimeUnit.SECONDS),futures.get(1).get(10,TimeUnit.SECONDS));
            assertThat(results.stream().filter(Issue.class::isInstance).count()).isEqualTo(1);
            assertThat(results).contains("ISSUE_VERSION_CONFLICT");assertThat(issues.get(first.id()).version()).isEqualTo(1);
        }
    }

    @Test void creationWaitsForExclusivePublicationAndRechecksReviewedBinding() throws Exception {
        var installation=jdbc.queryForObject("SELECT n.installation_id FROM uute_binding b JOIN vz_node_ref n ON n.id=b.node_id WHERE b.id=?",UUID.class,uute);
        var locked=new CountDownLatch(1);var release=new CountDownLatch(1);
        var command=request("Synthetic publication race");
        try(var executor=Executors.newFixedThreadPool(2)) {
            var publication=executor.submit(()->new org.springframework.transaction.support.TransactionTemplate(transactions).execute(s->{
                jdbc.queryForObject("SELECT pg_advisory_xact_lock(7400941,?)",Object.class,installation.hashCode());
                jdbc.update("UPDATE uute_binding SET review_state='AMBIGUOUS' WHERE id=?",uute);
                locked.countDown();
                try {if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Synthetic publication timed out");}
                catch(InterruptedException interrupted) {Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}
                return true;
            }));
            try {
                assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
                var creation=executor.submit(()->{
                    SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor,null,
                        List.of(new SimpleGrantedAuthority("issues.edit"))));
                    try {issues.create(actor,key(),command);return "UNEXPECTED_ALLOWED";}
                    catch(ApiException denied) {return denied.code();}
                    finally {SecurityContextHolder.clearContext();}
                });
                var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_locks WHERE locktype='advisory' AND classid=7400941 AND objid=?::bigint AND mode='ShareLock' AND NOT granted)",Boolean.class,Integer.toUnsignedLong(installation.hashCode())))) {
                    if(System.nanoTime()>deadline)throw new IllegalStateException("Issue creation did not wait on publication fence");
                    Thread.sleep(10);
                }
                assertThat(creation.isDone()).isFalse();release.countDown();
                assertThat(creation.get(5,TimeUnit.SECONDS)).isEqualTo("ISSUE_UUTE_REQUIRED");
            } finally {release.countDown();}
            assertThat(publication.get(5,TimeUnit.SECONDS)).isTrue();
        } finally {jdbc.update("UPDATE uute_binding SET review_state='REVIEWED' WHERE id=?",uute);}
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue WHERE field_values->>'description'='Synthetic publication race'",Integer.class)).isZero();
    }
    IssueReadService.Filter filter(String q,String priority,String state,String from,String to,String due) {
        return new IssueReadService.Filter(q,null,null,null,priority,state,null,null,null,from,to,due);
    }
    @Test void paginatedFiltersUseLiteralSearchAndInclusiveLocalDueDatesWithoutCountingClosedWorkAsOverdue() {
        var marker="Synthetic-read-"+UUID.randomUUID();var ids=new HashSet<UUID>();
        for(var priority:List.of("HIGH","CRITICAL","LOW")) {
            var values=new HashMap<>(fields(marker+" "+priority));values.put("priority",json.valueToTree(priority));
            if(!priority.equals("LOW"))values.put("dueDate",json.valueToTree(priority.equals("HIGH")?"2026-11-03":"2026-11-04"));
            ids.add(issues.create(actor,key(),new Create(uute,device,user,null,values,"Synthetic filtered issue")).id());
        }
        var f=filter(marker,null,null,null,null,null);var first=read.list(f,null,1);var second=read.list(f,first.nextCursor(),1);var third=read.list(f,second.nextCursor(),1);
        assertThat(first.totalEstimate()).isEqualTo(3);assertThat(second.totalEstimate()).isEqualTo(3);assertThat(third.nextCursor()).isNull();
        assertThat(Set.of(first.items().getFirst().id(),second.items().getFirst().id(),third.items().getFirst().id())).isEqualTo(ids);
        assertThat(read.list(filter(marker,"HIGH_OR_CRITICAL",null,null,null,null),null,50).totalEstimate()).isEqualTo(2);
        assertThat(read.list(filter(marker,null,null,"2026-11-03","2026-11-04",null),null,50).totalEstimate()).isEqualTo(2);
        assertThat(read.list(filter(marker,null,null,"2026-11-04","2026-11-04",null),null,50).totalEstimate()).isEqualTo(1);
        assertThat(read.list(filter(marker,null,null,null,null,"MISSING"),null,50).totalEstimate()).isEqualTo(1);
        var overdue=read.list(filter(marker,null,null,null,null,"OVERDUE"),null,50);assertThat(overdue.totalEstimate()).isEqualTo(1);assertThat(overdue.items().getFirst().overdue()).isTrue();
        issues.transition(actor,overdue.items().getFirst().id(),key(),new Transition(0,"CANCELLED","Synthetic closed work",null,null));
        assertThat(read.list(filter(marker,null,null,null,null,"OVERDUE"),null,50).totalEstimate()).isZero();
        code(()->read.list(filter(marker,"HIGH",null,null,null,null),first.nextCursor(),1),"INVALID_CURSOR");
        issues.create(actor,key(),request(marker+"%literal"));
        assertThat(read.list(filter(marker+"%",null,null,null,null,null),null,50).totalEstimate()).isEqualTo(1);
        assertThat(issues.get(ids.iterator().next()).assigneeName()).isEqualTo("Synthetic issue author");
        var directory=read.assignees("issue-fixture-"+user);assertThat(directory.items()).hasSize(1);assertThat(directory.items().getFirst().assignable()).isTrue();
        jdbc.update("UPDATE app_user SET enabled=false WHERE id=?",user);
        assertThat(read.assignees("issue-fixture-"+user).items().getFirst().assignable()).isFalse();
    }
    @Test void commentsAndTransitionsHaveSeparateScopedPaginationAndHistoryIsSharedForIssueReaders() {
        var first=create();issues.comment(actor,first.id(),key(),new CommentRequest(0,"Synthetic first work",true));
        issues.comment(actor,first.id(),key(),new CommentRequest(1,"Synthetic second work",false));
        issues.transition(actor,first.id(),key(),new Transition(2,"IN_PROGRESS","Synthetic work started",null,null));
        var comments=read.comments(first.id(),null,1);assertThat(comments.totalEstimate()).isEqualTo(2);assertThat(comments.nextCursor()).isNotNull();
        var more=read.comments(first.id(),comments.nextCursor(),1);assertThat(more.nextCursor()).isNull();
        assertThat(more.items().getFirst().comment().id()).isNotEqualTo(comments.items().getFirst().comment().id());
        assertThat(comments.items().getFirst().comment().issueVersion()).isIn(1,2);
        code(()->read.transitions(first.id(),comments.nextCursor(),1),"INVALID_CURSOR");
        assertThat(read.transitions(first.id(),null,25).items()).singleElement().satisfies(t->{assertThat(t.fromState()).isEqualTo("OPEN");assertThat(t.toState()).isEqualTo("IN_PROGRESS");});
        var events=history.list(UUID.randomUUID(),new HistoryService.Filter("ISSUE",first.id(),null,null,null,null,null,null,null),null,100);
        assertThat(events.items()).hasSize(4);
        assertThat(events.items()).anySatisfy(e->assertThat(e.changedFields()).contains("commentBody"));
    }
    @Test @WithAnonymousUser void httpEnforcesAuthenticationCsrfPermissionsAndReturnsCurrentIssueForConflicts() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var auth=UsernamePasswordAuthenticationToken.authenticated(actor,null,RoleCode.ADMINISTRATOR.permissions().stream().map(SimpleGrantedAuthority::new).toList());
        var viewer=new AuthenticatedUser(user,session,"fixture","Synthetic viewer",Set.of(RoleCode.VIEWER),RoleCode.VIEWER.permissions(),false);
        var readonly=UsernamePasswordAuthenticationToken.authenticated(viewer,null,List.of(new SimpleGrantedAuthority("inventory.read")));
        var payload=json.writeValueAsString(request("Synthetic HTTP fault"));
        mvc.perform(get("/api/v1/issues")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/issues").with(authentication(auth)).header("Idempotency-Key",key()).contentType("application/json").content(payload)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/issues").with(authentication(readonly)).with(csrf()).header("Idempotency-Key",key()).contentType("application/json").content(payload)).andExpect(status().isForbidden());
        var created=mvc.perform(post("/api/v1/issues").with(authentication(auth)).with(csrf()).header("Idempotency-Key",key()).contentType("application/json").content(payload))
            .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("OPEN")).andReturn();
        var id=json.readTree(created.getResponse().getContentAsString()).get("id").asText();var path="/api/v1/issues/"+id;
        mvc.perform(get(path).with(authentication(readonly))).andExpect(status().isOk());
        var edit=json.writeValueAsString(new Edit(0,Map.of("requiredAction",json.valueToTree("Synthetic saved action")),false,null,"Synthetic HTTP edit"));
        mvc.perform(patch(path).with(authentication(auth)).with(csrf()).header("Idempotency-Key",key()).contentType("application/json").content(edit)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        mvc.perform(patch(path).with(authentication(auth)).with(csrf()).header("Idempotency-Key",key()).contentType("application/json").content(edit))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.currentResource.version").value(1)).andExpect(jsonPath("$.currentResource.fields.requiredAction").value("Synthetic saved action"));
        mvc.perform(get(path+"/history").with(authentication(readonly))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2));
        mvc.perform(delete(path).with(authentication(auth)).with(csrf())).andExpect(status().isMethodNotAllowed());
    }
    @Test @WithMockUser(authorities={"inventory.read","issues.edit","issues.assign","dictionaries.manage"})
    void dictionaryRetirementAndRenamingPreserveHistoricalMeaningWithoutAllowingNewSelections() {
        var code="FIXTURE_"+UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT);
        dictionaries.save(actor,"issueCategory",code,new DictionaryEdit(null,"Synthetic original category",true,"Synthetic dictionary creation"));
        var values=new HashMap<>(fields("Synthetic classified issue"));values.put("categoryCode",json.valueToTree(code));
        var first=issues.create(actor,key(),new Create(uute,device,user,null,values,"Synthetic classified creation"));
        dictionaries.save(actor,"issueCategory",code,new DictionaryEdit(0,"Synthetic retired category",false,"Synthetic dictionary retirement"));
        jdbc.update("UPDATE app_user SET display_name='Synthetic renamed user' WHERE id=?",user);
        var events=history.list(user,new HistoryService.Filter("ISSUE",first.id(),null,"ISSUE_CREATED",null,null,null,null,null),null,25);
        assertThat(events.items().getFirst().details().at("/valueLabels/after/categoryCode").asText()).isEqualTo("Synthetic original category");
        assertThat(events.items().getFirst().details().at("/valueLabels/after/assigneeId").asText()).isEqualTo("Synthetic issue author");
        assertThat(issues.edit(actor,first.id(),key(),new Edit(0,Map.of("requiredAction",json.valueToTree("Synthetic work")),false,null,"Synthetic unrelated edit")).fields())
            .containsEntry("categoryCode",json.valueToTree(code));
        code(()->issues.create(actor,key(),new Create(uute,device,null,null,values,"Synthetic retired selection")),"ISSUE_FIELDS_INVALID");
    }
    @Test void issueHistoryDoesNotExposeUnknownOrNestedPrivateMetadata() {
        var first=create();
        writer.record(new HistoryWriter.Change("ISSUE",first.id(),"ISSUE_UPDATED","APPLICATION",user,now,"EXACT",null,now,null,
            Map.of("priority","HIGH","privateSecret","synthetic-private-state"),
            Map.of("issueNumber",Map.of("private","synthetic-private-number"),"uuteId",Map.of("private","synthetic-private-uute"),
                "valueLabels",Map.of("after",Map.of("categoryCode","Synthetic safe category","assigneeId",Map.of("private","synthetic-private-label"),"privateSecret","synthetic-private-key"))),Map.of()));
        var events=history.list(user,new HistoryService.Filter("ISSUE",first.id(),null,"ISSUE_UPDATED",null,null,null,null,null),null,25);
        var output=json.writeValueAsString(events);
        assertThat(output).contains("Synthetic safe category").doesNotContain("synthetic-private-");
    }
}
