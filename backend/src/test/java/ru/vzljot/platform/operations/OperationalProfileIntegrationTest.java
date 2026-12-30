package ru.vzljot.platform.operations;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static ru.vzljot.platform.operations.OperationalProfileModels.*;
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
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.history.HistoryService;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false","app.operations.sampling-enabled=false"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities={"inventory.read","operations.edit","dictionaries.manage"})
class OperationalProfileIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="operations_"+UUID.randomUUID().toString().replace("-","");
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired OperationalProfileService profiles;
    @Autowired OperationalDictionaryService dictionaries;
    @Autowired HistoryService history;
    @Autowired WebApplicationContext context;
    List<Map<String,Object>> seeds;
    UUID uute,node,installation;
    AuthenticatedUser admin;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));
        r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @BeforeAll void keepDictionaries() {seeds=jdbc.queryForList("SELECT dictionary_key,entry_code,label,normalized_label FROM operational_dictionary");}
    @BeforeEach void seed() {
        jdbc.execute("TRUNCATE vzljot_installation,change_event,outbox_event,operational_dictionary CASCADE");
        for(var row:seeds)jdbc.update("INSERT INTO operational_dictionary(dictionary_key,entry_code,label,normalized_label) VALUES (?,?,?,?)",
            row.get("dictionary_key"),row.get("entry_code"),row.get("label"),row.get("normalized_label"));
        admin=actor(RoleCode.ADMINISTRATOR);installation=UUID.randomUUID();node=UUID.randomUUID();uute=UUID.randomUUID();
        jdbc.update("INSERT INTO vzljot_installation(id,installation_code,database_product,created_at,updated_at) VALUES (?,?,'SYNTHETIC_FIXTURE',now(),now())",installation,"OPS-FIXTURE-"+installation);
        jdbc.update("INSERT INTO vz_node_ref(id,installation_id,external_node_id,name,source_hash,observed_at,last_seen_at) VALUES (?,?,1,'Synthetic node',repeat('b',64),now(),now())",node,installation);
        binding(uute);
        jdbc.update("INSERT INTO uute_reference_profile(uute_binding_id,contract_number,raw_import,created_at,updated_at) VALUES (?,'000045','{\"cells\":{\"P\":{\"type\":\"s\",\"raw\":\"исправен\"},\"T\":{\"type\":\"s\",\"raw\":\"Historical access note\"}}}'::jsonb,now(),now())",uute);
    }
    void binding(UUID id) {jdbc.update("INSERT INTO uute_binding(id,node_id,review_state,mapping_source,created_at,updated_at) VALUES (?,?,'REVIEWED','SYNTHETIC_FIXTURE',now(),now())",id,node);}
    AuthenticatedUser actor(RoleCode role) {
        var user=UUID.randomUUID();var session=UUID.randomUUID();
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES (?,?,?,'not-a-login-password',false,now(),now(),now())",user,"ops-"+user,"Synthetic "+role);
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,?,now())",user,role.name());
        jdbc.update("INSERT INTO application_session(id,token_hash,user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at) VALUES (?,?,?,now(),now(),now()+interval '1 hour',now()+interval '2 hours')",session,ru.vzljot.platform.common.Sha256.hex(session.toString()),user);
        return new AuthenticatedUser(user,session,"ops-"+user,"Synthetic "+role,Set.of(role),role.permissions(),false);
    }
    UsernamePasswordAuthenticationToken auth(AuthenticatedUser user) {return UsernamePasswordAuthenticationToken.authenticated(user,null,user.permissions().stream().map(SimpleGrantedAuthority::new).toList());}
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}
    int count(String table) {return jdbc.queryForObject("SELECT count(*) FROM "+table,Integer.class);}
    Edit edit(int version,Map<String,?> values) {var fields=new HashMap<String,JsonNode>();values.forEach((k,v)->fields.put(k,json.valueToTree(v)));return new Edit(version,fields,"Synthetic operational change");}
    Profile save(String key,Edit request) {return profiles.edit(admin,uute,key,request);}
    void code(Runnable work,String code) {assertThatThrownBy(work::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo(code));}
    String rawReference() {return jdbc.queryForObject("SELECT raw_import::text FROM uute_reference_profile WHERE uute_binding_id=?",String.class,uute);}

    @Test void baselineValuesRemainHistoricalUntilAnOperatorEditsTheProfile() {
        var before=profiles.get(uute);var raw=rawReference();
        assertThat(before.initialized()).isFalse();assertThat(before.version()).isZero();assertThat(before.fields()).doesNotContainKey("operationalState");
        assertThat(before.fields().get("portalLoaded").asText()).isEqualTo("UNKNOWN");
        var after=save("operational-historical-01",edit(0,Map.of("accessNotes","Current access note")));
        assertThat(after.version()).isEqualTo(1);assertThat(after.initialized()).isTrue();
        assertThat(after.fields()).doesNotContainKey("operationalState");assertThat(rawReference()).isEqualTo(raw);
        assertThat(jdbc.queryForObject("SELECT contract_number FROM uute_reference_profile WHERE uute_binding_id=?",String.class,uute)).isEqualTo("000045");
    }
    @Test void validatedEditsVersionTheAggregateAndCommitHistoryOutboxAndReceiptTogether() {
        var operator=actor(RoleCode.OPERATOR);var raw=rawReference();
        var values=Map.of("workPrinciple","HEATING","operationalState","FAULTY","portalLoaded","YES","readiness","NOT_READY",
            "readinessReason","Waiting for verified repairs","rsoOutputApplicationNumber","00042","rsoOutputApplicationDate","2026-09-01",
            "rsoInputApplicationDate","2026-09-04","rsoInspectionDates",List.of("2026-09-04","2026-09-01"),"signalValue",-72.5);
        var after=profiles.edit(operator,uute,"operational-atomic-01",edit(0,values));
        assertThat(after.updatedBy()).isEqualTo(operator.userId());assertThat(after.version()).isEqualTo(1);
        assertThat(after.fields().get("rsoOutputApplicationNumber").asText()).isEqualTo("00042");
        assertThat(after.fields().get("rsoInspectionDates").get(0).asText()).isEqualTo("2026-09-01");
        assertThat(after.applicationDateComparison()).isEqualTo("INPUT_AFTER_OUTPUT");
        assertThat(count("uute_operational_command")).isEqualTo(1);assertThat(count("change_event")).isEqualTo(1);assertThat(count("outbox_event")).isEqualTo(1);
        var events=history.list(admin.userId(),new HistoryService.Filter("UUTE",uute,null,"UUTE_OPERATIONAL_PROFILE_CHANGED",null,null,null,null,null),null,50);
        assertThat(events.items()).hasSize(1);assertThat(events.items().getFirst().changedFields()).contains("operationalState","version","rsoOutputApplicationNumber");
        assertThat(events.items().getFirst().details().path("reason").asText()).isEqualTo("Synthetic operational change");
        assertThat(events.items().getFirst().details().path("valueLabels").path("after").path("operationalState").asText()).isEqualTo("Не исправен");
        assertThat(rawReference()).isEqualTo(raw);assertThat(count("vz_node_ref")).isEqualTo(1);
    }
    @Test void staleEditsReturnTheActualProfileWithoutOverwritingTheWinner() {
        var winner=save("operational-winner-01",edit(0,Map.of("operationalState","FAULTY")));
        assertThatThrownBy(()->save("operational-loser-01",edit(0,Map.of("operationalState","OPERATIONAL"))))
            .isInstanceOfSatisfying(ApiException.class,e->{assertThat(e.code()).isEqualTo("OPERATIONAL_VERSION_CONFLICT");assertThat(e.currentResource()).isEqualTo(winner);assertThat(e.suggestedExport()).isNull();});
        assertThat(profiles.get(uute)).isEqualTo(winner);assertThat(count("uute_operational_command")).isEqualTo(1);
    }
    @Test void replayReturnsItsOriginalCommittedSnapshotWithoutDuplicatingChanges() {
        var firstRequest=edit(0,Map.of("operationalState","FAULTY"));var first=save("operational-replay-01",firstRequest);
        save("operational-second-01",edit(1,Map.of("operationalState","OPERATIONAL")));
        assertThat(save("operational-replay-01",firstRequest)).isEqualTo(first);
        code(()->save("operational-replay-01",edit(2,Map.of("accessNotes","Other body"))),"OPERATIONAL_KEY_REUSED");
        assertThat(profiles.get(uute).version()).isEqualTo(2);assertThat(count("change_event")).isEqualTo(2);
    }
    @Test void noOpNumericSpellingsDoNotCreateFalseChangesAndClearsAreExplicit() {
        save("operational-number-01",edit(0,Map.of("signalValue",1.0,"accessNotes","  Exact text  ")));
        code(()->save("operational-number-02",edit(1,Map.of("signalValue",1))),"OPERATIONAL_UNCHANGED");
        var fields=new HashMap<String,JsonNode>();fields.put("accessNotes",null);
        var after=save("operational-clear-01",new Edit(1,fields,"Explicit clear"));
        assertThat(after.fields()).doesNotContainKey("accessNotes");assertThat(after.fields().get("signalValue").asInt()).isEqualTo(1);
        assertThat(count("change_event")).isEqualTo(2);
    }
    @Test void protectedUnknownMalformedAndInactiveDictionaryInputsCannotWrite() {
        for(var values:List.of(Map.of("contractNumber","overwritten"),Map.of("AS","helper"),Map.of("applicationDateComparison","invented"),
            Map.of("primaryAdmissionActDate","2026-02-30"),Map.of("operationalState","исправен"),Map.of("signalValue","bad"),
            Map.of("rsoInspectionDates",List.of("2026-09-01","2026-09-01")))) {
            assertThatThrownBy(()->save("operational-invalid-01",edit(0,values))).isInstanceOf(ApiException.class);
        }
        code(()->save("operational-invalid-01",new Edit(0,Map.of("accessNotes",json.valueToTree("x")),"")),"OPERATIONAL_INVALID");
        assertThat(profiles.get(uute).version()).isZero();assertThat(count("uute_operational_profile")).isZero();assertThat(count("change_event")).isZero();
    }
    @Test void outboxFailureRollsBackTheProfileAggregateHistoryAndReceiptAndRetryWorks() {
        jdbc.execute("CREATE FUNCTION fail_ops_outbox() RETURNS trigger LANGUAGE plpgsql AS $$BEGIN RAISE EXCEPTION 'synthetic outbox failure'; END;$$");
        jdbc.execute("CREATE TRIGGER fail_ops_outbox BEFORE INSERT ON outbox_event FOR EACH ROW EXECUTE FUNCTION fail_ops_outbox()");
        try {assertThatThrownBy(()->save("operational-rollback-01",edit(0,Map.of("accessNotes","not committed")))).isInstanceOf(RuntimeException.class);}
        finally {jdbc.execute("DROP TRIGGER fail_ops_outbox ON outbox_event");jdbc.execute("DROP FUNCTION fail_ops_outbox()");}
        assertThat(profiles.get(uute).version()).isZero();assertThat(count("uute_operational_command")).isZero();assertThat(count("change_event")).isZero();
        assertThat(save("operational-rollback-01",edit(0,Map.of("accessNotes","retry succeeds"))).version()).isEqualTo(1);
    }
    @Test void revokedDemotedAndUnreviewedActorsOrBindingsCannotCommit() {
        jdbc.update("UPDATE application_session SET revoked_at=now() WHERE id=?",admin.sessionId());
        code(()->save("operational-revoked-01",edit(0,Map.of("accessNotes","denied"))),"ACCESS_DENIED");
        admin=actor(RoleCode.VIEWER);
        code(()->save("operational-demoted-01",edit(0,Map.of("accessNotes","denied"))),"ACCESS_DENIED");
        admin=actor(RoleCode.ADMINISTRATOR);jdbc.update("UPDATE uute_binding SET review_state='AMBIGUOUS' WHERE id=?",uute);
        code(()->save("operational-unreviewed-01",edit(0,Map.of("accessNotes","denied"))),"UUTE_MAPPING_REVIEW_REQUIRED");
        assertThat(count("change_event")).isZero();
    }
    @Test void dictionaryChangesAreVersionedAndDisablingDoesNotDestroyExistingValues() {
        var entry=dictionaries.save(admin,"communicationState","CONNECTED",new DictionaryEdit(null,"Связь есть",true,"Approved team dictionary"));
        var before=save("operational-dictionary-01",edit(0,Map.of("communicationState","CONNECTED")));
        var renamed=dictionaries.save(admin,"communicationState","CONNECTED",new DictionaryEdit(entry.version(),"На связи",true,"Rename approved label"));
        var recorded=history.list(admin.userId(),new HistoryService.Filter("UUTE",uute,null,"UUTE_OPERATIONAL_PROFILE_CHANGED",null,null,null,null,null),null,50).items().getFirst();
        assertThat(recorded.details().path("valueLabels").path("after").path("communicationState").asText()).isEqualTo("Связь есть");
        dictionaries.save(admin,"communicationState","CONNECTED",new DictionaryEdit(renamed.version(),"На связи",false,"Retire code for new selection"));
        var after=save("operational-dictionary-02",edit(1,Map.of("accessNotes","Other field remains editable")));
        assertThat(after.fields().get("communicationState")).isEqualTo(before.fields().get("communicationState"));
        var next=UUID.randomUUID();var nextNode=UUID.randomUUID();
        jdbc.update("INSERT INTO vz_node_ref(id,installation_id,external_node_id,name,source_hash,observed_at,last_seen_at) VALUES (?,?,2,'Second synthetic node',repeat('b',64),now(),now())",nextNode,installation);
        jdbc.update("INSERT INTO uute_binding(id,node_id,review_state,mapping_source,created_at,updated_at) VALUES (?,?,'REVIEWED','SYNTHETIC_FIXTURE',now(),now())",next,nextNode);
        code(()->profiles.edit(admin,next,"operational-dictionary-03",edit(0,Map.of("communicationState","CONNECTED"))),"OPERATIONAL_FIELD_INVALID");
        code(()->dictionaries.save(admin,"communicationState","CONNECTED",new DictionaryEdit(0,"Overwrites stale version",true,"stale")),"DICTIONARY_VERSION_CONFLICT");
        code(()->dictionaries.save(admin,"communicationState","DUPLICATE",new DictionaryEdit(null,"  НА СВЯЗИ  ",true,"duplicate")),"DICTIONARY_LABEL_EXISTS");
        code(()->dictionaries.save(admin,"portalLoaded","CUSTOM",new DictionaryEdit(null,"Custom",true,"Not a tri-state")),"DICTIONARY_INVALID");
    }
    @Test void concurrentEditsHaveOneWinnerAndOneConflict() throws Exception {
        var barrier=new CyclicBarrier(2);
        try(var executor=Executors.newFixedThreadPool(2)) {
            var futures=new ArrayList<Future<String>>();
            for(int i=0;i<2;i++) {int number=i;futures.add(executor.submit(()->{
                SecurityContextHolder.getContext().setAuthentication(auth(admin));
                try {barrier.await(10,TimeUnit.SECONDS);save("operational-concurrent-"+number,edit(0,Map.of("accessNotes","writer "+number)));return "COMMITTED";}
                catch(ApiException e) {return e.code();}
                finally {SecurityContextHolder.clearContext();}
            }));}
            assertThat(List.of(futures.get(0).get(20,TimeUnit.SECONDS),futures.get(1).get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder("COMMITTED","OPERATIONAL_VERSION_CONFLICT");
        }
        assertThat(profiles.get(uute).version()).isEqualTo(1);assertThat(count("change_event")).isEqualTo(1);
    }
    @Test @WithAnonymousUser void httpAuthorizationCsrfAndConflictPayloadPreserveDraftRecovery() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();var path="/api/v1/uutes/"+uute+"/operational-profile";
        var viewer=actor(RoleCode.VIEWER);var operator=actor(RoleCode.OPERATOR);var body=json.writeValueAsString(edit(0,Map.of("accessNotes","Saved HTTP value")));
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).with(authentication(auth(viewer)))).andExpect(status().isOk()).andExpect(jsonPath("$.initialized").value(false));
        mvc.perform(patch(path).with(authentication(auth(operator))).header("Idempotency-Key","operational-http-01").contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(patch(path).with(authentication(auth(viewer))).with(csrf()).header("Idempotency-Key","operational-http-01").contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(patch(path).with(authentication(auth(operator))).with(csrf()).header("Idempotency-Key","operational-http-01").contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        mvc.perform(patch(path).with(authentication(auth(operator))).with(csrf()).header("Idempotency-Key","operational-http-02").contentType("application/json").content(body))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.currentResource.fields.accessNotes").value("Saved HTTP value"))
            .andExpect(jsonPath("$.currentResource.version").value(1)).andExpect(jsonPath("$.suggestedExport").doesNotExist());
    }
}
