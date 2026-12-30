package ru.vzljot.platform.administration;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static ru.vzljot.platform.administration.OperationalModels.*;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.ControlledClockSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.operations.sampling-enabled=false",
    "app.operations.alert-destination=DISABLED","app.bootstrap-admin.enabled=false",
    "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities="integrations.manage")
class OperationalMonitoringIntegrationTest extends ControlledClockSchemaTest {
    static final String SCHEMA="operations_test_"+UUID.randomUUID().toString().replace("-","");
    static final UUID USER=UUID.randomUUID();
    @Autowired JdbcTemplate jdbc;@Autowired OperationalTelemetry telemetry;@Autowired OperationalController controller;
    @Autowired OperationalAlertDelivery delivery;@Autowired MeterRegistry metrics;@Autowired ObjectMapper json;
    @Autowired TransactionTemplate transactions;@Autowired WebApplicationContext context;
    @MockitoBean Clock clock;final AtomicReference<Instant> now=new AtomicReference<>();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry){
        registry.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        registry.add("spring.datasource.username",()->System.getenv().getOrDefault("TEST_POSTGRES_USER","vzljot_app"));
        registry.add("spring.datasource.password",()->System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD","vzljot_dev_only"));
        registry.add("spring.flyway.schemas",()->SCHEMA);registry.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @BeforeAll void seed(){
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES (?,'private-operator-login','private actor name','unusable',false,now(),now(),now())",USER);
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'ADMINISTRATOR',now())",USER);
    }
    @BeforeEach void reset(){
        now.set(Instant.now().truncatedTo(ChronoUnit.MICROS));Mockito.when(clock.instant()).thenAnswer(call->now.get());Mockito.when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        jdbc.execute("TRUNCATE operational_alert_simulated_receipt,operational_alert,operational_incident,operational_telemetry,inventory_export_artifact,inventory_export_job");
        jdbc.update("UPDATE app_user SET enabled=true,force_password_change=false WHERE id=?",USER);jdbc.update("UPDATE user_role SET role_code='ADMINISTRATOR' WHERE user_id=?",USER);
        metrics.getMeters().stream().filter(meter->meter.getId().getName().equals("http.server.requests")).toList().forEach(metrics::remove);
    }
    @AfterAll void cleanup(){ stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}
    void advance(long seconds){now.updateAndGet(value->value.plusSeconds(seconds));}
    AuthenticatedUser actor(){return new AuthenticatedUser(USER,UUID.randomUUID(),"private-operator-login","private actor name",Set.of(RoleCode.ADMINISTRATOR),RoleCode.ADMINISTRATOR.permissions(),false);}
    UUID queued(int age){var id=UUID.randomUUID();jdbc.update("""
        INSERT INTO inventory_export_job(id,requested_by,idempotency_key,request_hash,parameters,source_snapshot,source_metadata,snapshot_sha256,state,progress_total,queued_at,input_retain_until)
        VALUES (?,?,?,repeat('a',64),'{"q":"private filter","deviceIds":["private device identity"]}'::jsonb,'{"private":"source payload"}'::jsonb,'{"private":"connection identity"}'::jsonb,repeat('b',64),'QUEUED',1,?,?)
        """,id,USER,id.toString(),Timestamp.from(now.get().minusSeconds(age)),Timestamp.from(now.get().plusSeconds(86400)));return id;}
    void cancel(UUID id){jdbc.update("UPDATE inventory_export_job SET state='CANCELLED',finished_at=? WHERE id=?",Timestamp.from(now.get()),id);}
    void privateCheck(Object value){assertThat(json.writeValueAsString(value)).doesNotContain("private",USER.toString(),"source_snapshot","parameters","deviceIds","username","uri","exception");}
    @Test void currentAndDurableHistoryContainOnlyFixedAggregates(){
        queued(120);Timer.builder("http.server.requests").tags("uri","/private-device-123","status","200","exception","private error").register(metrics).record(25,TimeUnit.MILLISECONDS);
        var sample=telemetry.sample();assertThat(sample.jobs().get("inventory").queued()).isEqualTo(1);assertThat(sample.http().get("requests").value()).isEqualTo(1);assertThat(sample.http().get("meanDurationMs").value()).isEqualTo(25);
        assertThat(sample.jvm().get("heapUsedBytes").available()).isTrue();assertThat(sample.jvm().get("liveThreads").value()).isPositive();privateCheck(sample);
        var history=controller.history(actor(),25,null);assertThat(history.items()).hasSize(1);privateCheck(history);
        assertThat(new OperationalTelemetry(jdbc,metrics,clock,json,transactions,false).collect().jobs().get("inventory").queued()).isEqualTo(1);
    }
    @Test void staleWorkerDetectionAndRecoveryDeduplicateTransitions(){
        var id=queued(360);jdbc.update("UPDATE inventory_export_job SET state='RUNNING',started_at=?,heartbeat_at=?,run_token=? WHERE id=?",Timestamp.from(now.get().minusSeconds(360)),Timestamp.from(now.get().minusSeconds(360)),UUID.randomUUID(),id);
        assertThat(telemetry.sample().reasonCodes()).containsExactly("EXPORT_WORKER_STALE");advance(60);telemetry.sample();assertThat(delivery.status().items()).hasSize(1);
        cancel(id);advance(60);assertThat(telemetry.sample().reasonCodes()).doesNotContain("EXPORT_WORKER_STALE");
        assertThat(delivery.status().items()).extracting(Alert::transition).containsExactlyInAnyOrder("OPENED","RECOVERED");delivery.runOnce();assertThat(delivery.status().pendingCount()).isEqualTo(2);
    }
    @Test void httpErrorsAreDetectedByCounterChangeAndRecoverWithoutNewErrors(){
        telemetry.sample();Timer.builder("http.server.requests").tags("status","503","uri","/private").register(metrics).record(10,TimeUnit.MILLISECONDS);
        advance(60);assertThat(telemetry.sample().reasonCodes()).contains("HTTP_SERVER_ERRORS");advance(60);assertThat(telemetry.sample().reasonCodes()).doesNotContain("HTTP_SERVER_ERRORS");
        assertThat(delivery.status().items()).extracting(Alert::code).containsExactly("HTTP_SERVER_ERRORS","HTTP_SERVER_ERRORS");
    }
    @Test void firstSampleAndProcessRestartStillDetectNewHttpErrors(){
        Timer.builder("http.server.requests").tags("status","503").register(metrics).record(10,TimeUnit.MILLISECONDS);
        assertThat(telemetry.sample().reasonCodes()).contains("HTTP_SERVER_ERRORS");advance(60);assertThat(telemetry.sample().reasonCodes()).doesNotContain("HTTP_SERVER_ERRORS");
        // Earlier process identity differs; a new process may have equal counters or even larger uptime.
        jdbc.update("UPDATE operational_telemetry SET payload=jsonb_set(jsonb_set(payload,'{jvm,startedAtEpochSeconds,value}','0'::jsonb),'{http,serverErrors,value}','1'::jsonb) WHERE sampled_at=?",Timestamp.from(now.get()));
        advance(60);assertThat(telemetry.sample().reasonCodes()).contains("HTTP_SERVER_ERRORS");
    }
    @Test void simulatedRetryAfterReceiptHasOneDestinationEffectAndSanitizedFailure(){
        queued(360);telemetry.sample();var calls=new AtomicInteger();var simulated=new OperationalAlertDelivery(jdbc,clock,transactions,"SIMULATED",(id,code,transition,createdAt)->{
            jdbc.update("INSERT INTO operational_alert_simulated_receipt(alert_id,received_at) VALUES (?,?) ON CONFLICT(alert_id) DO NOTHING",id,Timestamp.from(now.get()));
            if(calls.incrementAndGet()==1)throw new IllegalStateException("private destination credentials");});
        simulated.runOnce();var failed=simulated.status();assertThat(failed.pendingCount()).isEqualTo(1);assertThat(failed.items().getFirst().lastError()).isEqualTo("DELIVERY_FAILED");privateCheck(failed);
        simulated.runOnce();assertThat(calls.get()).isEqualTo(1);advance(3);simulated.runOnce();assertThat(simulated.status().pendingCount()).isZero();assertThat(simulated.status().items().getFirst().attemptCount()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operational_alert_simulated_receipt",Long.class)).isEqualTo(1);
    }
    @Test void expiredDeliveryClaimCannotAcknowledgeItsReplacement(){
        queued(360);telemetry.sample();var simulated=new OperationalAlertDelivery(jdbc,clock,transactions,"SIMULATED");var first=transactions.execute(status->simulated.claim().orElseThrow());advance(301);var next=transactions.execute(status->simulated.claim().orElseThrow());
        assertThat(next.id()).isEqualTo(first.id());assertThat(next.token()).isNotEqualTo(first.token());assertThatThrownBy(()->transactions.executeWithoutResult(status->simulated.acknowledge(first))).isInstanceOf(IllegalStateException.class);
        simulated.receiver.deliver(next.id(),next.code(),next.transition(),next.createdAt());transactions.executeWithoutResult(status->simulated.acknowledge(next));assertThat(simulated.status().pendingCount()).isZero();
    }
    @Test void webhookRetriesTheSameTransitionOutsideTheClaimTransaction(){
        queued(360);
        var sampledAt=telemetry.sample().sampledAt();
        var alert=delivery.status().items().getFirst();
        var attempts=new ArrayList<UUID>();
        var webhook=new OperationalAlertDelivery(jdbc,clock,transactions,"WEBHOOK",(id,code,transition,createdAt)->{
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(code).isEqualTo("EXPORT_QUEUE_STALE");
            assertThat(transition).isEqualTo("OPENED");
            assertThat(createdAt).isEqualTo(sampledAt);
            attempts.add(id);
            if(attempts.size()==1)throw new IllegalStateException("private receiver response");
        });
        webhook.runOnce();
        assertThat(webhook.status().pendingCount()).isEqualTo(1);
        assertThat(webhook.status().items().getFirst().lastError()).isEqualTo("DELIVERY_FAILED");
        privateCheck(webhook.status());
        webhook.runOnce();
        assertThat(attempts).containsExactly(alert.id());
        advance(3);
        webhook.runOnce();
        assertThat(attempts).containsExactly(alert.id(),alert.id());
        assertThat(webhook.status().destination()).isEqualTo("WEBHOOK");
        assertThat(webhook.status().pendingCount()).isZero();
        assertThat(webhook.status().items().getFirst().attemptCount()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operational_alert_simulated_receipt",Long.class)).isZero();
    }
    @Test void unavailableDestinationCoalescesOldEpisodesIntoABoundedPendingQueue(){
        for(int i=0;i<25;i++){var id=queued(360);advance(60);telemetry.sample();cancel(id);advance(60);telemetry.sample();}
        assertThat(delivery.status().pendingCount()).isEqualTo(20);assertThat(jdbc.queryForObject("SELECT count(*) FROM operational_alert WHERE superseded_at IS NOT NULL",Long.class)).isEqualTo(30);
        var simulated=new OperationalAlertDelivery(jdbc,clock,transactions,"SIMULATED");for(int i=0;i<20;i++)simulated.runOnce();assertThat(simulated.status().pendingCount()).isZero();
    }
    @Test void historyKeysetsExcludeLaterSamplesAndRejectInvalidBounds(){
        for(int i=0;i<5;i++){advance(60);telemetry.sample();}var first=controller.history(actor(),2,null);assertThat(first.nextCursor()).isNotNull();advance(60);var latest=telemetry.sample();
        var collected=new ArrayList<Snapshot>(first.items());var cursor=first.nextCursor();while(cursor!=null){var page=controller.history(actor(),2,cursor);collected.addAll(page.items());cursor=page.nextCursor();}
        assertThat(collected).hasSize(5);assertThat(collected.stream().map(Snapshot::sampledAt)).doesNotHaveDuplicates().doesNotContain(latest.sampledAt());
        assertThatThrownBy(()->controller.history(actor(),101,null)).isInstanceOf(ApiException.class);assertThatThrownBy(()->controller.history(actor(),1,"private garbage")).isInstanceOf(ApiException.class);
    }
    @Test void historyRetentionCapsRowsAndAgeAndRejectsUnknownStoredMetricKeys(){
        var sample=telemetry.sample();jdbc.update("INSERT INTO operational_telemetry(sampled_at,payload) SELECT ?::timestamptz-(i*interval '1 second'),?::jsonb FROM generate_series(1,20165) i",Timestamp.from(now.get()),json.writeValueAsString(sample));
        advance(60);telemetry.sample();assertThat(jdbc.queryForObject("SELECT count(*) FROM operational_telemetry",Long.class)).isEqualTo(OperationalTelemetry.MAX_SAMPLES);advance(15*86400L);telemetry.sample();assertThat(jdbc.queryForObject("SELECT count(*) FROM operational_telemetry",Long.class)).isEqualTo(1);
        jdbc.update("UPDATE operational_telemetry SET payload=jsonb_set(payload,'{http,private-name}','{\"available\":true,\"value\":1}'::jsonb)");assertThatThrownBy(()->controller.history(actor(),25,null)).isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo("OPERATIONAL_DATA_UNAVAILABLE"));
    }
    @Test void httpRequiresFreshAdministratorRoleAndAccountState()throws Exception{
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();var token=UsernamePasswordAuthenticationToken.authenticated(actor(),null,List.of(new SimpleGrantedAuthority("integrations.manage")));
        for(var endpoint:List.of("current","history","alerts")){mvc.perform(get("/api/v1/administration/operations/"+endpoint).with(anonymous())).andExpect(status().isUnauthorized());mvc.perform(get("/api/v1/administration/operations/"+endpoint).with(user("viewer").authorities(new SimpleGrantedAuthority("inventory.read")))).andExpect(status().isForbidden());mvc.perform(get("/api/v1/administration/operations/"+endpoint).with(authentication(token))).andExpect(status().isOk());}
        jdbc.update("UPDATE user_role SET role_code='VIEWER' WHERE user_id=?",USER);mvc.perform(get("/api/v1/administration/operations/current").with(authentication(token))).andExpect(status().isForbidden());
        jdbc.update("UPDATE user_role SET role_code='ADMINISTRATOR' WHERE user_id=?",USER);jdbc.update("UPDATE app_user SET force_password_change=true WHERE id=?",USER);mvc.perform(get("/api/v1/administration/operations/current").with(authentication(token))).andExpect(status().isForbidden());
    }
    @Test void historyRefusesStoredTimestampThatWouldCorruptTheNextCursor(){
        telemetry.sample();jdbc.update("UPDATE operational_telemetry SET payload=jsonb_set(payload,'{sampledAt}',to_jsonb(?::text))",now.get().plusSeconds(60).toString());
        assertThatThrownBy(()->controller.history(actor(),1,null)).isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo("OPERATIONAL_DATA_UNAVAILABLE"));
    }
    @Test void historyRefusesNegativeQueueAndOutboxAges(){
        telemetry.sample();jdbc.update("UPDATE operational_telemetry SET payload=jsonb_set(payload,'{jobs,inventory,oldestQueuedAgeSeconds}','-1'::jsonb)");
        assertThatThrownBy(()->controller.history(actor(),25,null)).isInstanceOf(ApiException.class);
        jdbc.update("UPDATE operational_telemetry SET payload=jsonb_set(jsonb_set(payload,'{jobs,inventory,oldestQueuedAgeSeconds}','null'::jsonb),'{outboxOldestAgeSeconds}','-1'::jsonb)");
        assertThatThrownBy(()->controller.history(actor(),25,null)).isInstanceOf(ApiException.class);
    }
    @Test void databaseFailureReturnsUnavailableInsteadOfHealthyZeroCounts()throws Exception{
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var token=UsernamePasswordAuthenticationToken.authenticated(actor(),null,List.of(new SimpleGrantedAuthority("integrations.manage")));
        jdbc.execute("ALTER TABLE inventory_export_job RENAME TO unavailable_inventory_jobs");
        try{mvc.perform(get("/api/v1/administration/operations/current").with(authentication(token))).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("OPERATIONAL_DATA_UNAVAILABLE"));}
        finally{jdbc.execute("ALTER TABLE unavailable_inventory_jobs RENAME TO inventory_export_job");}
        mvc.perform(get("/api/v1/administration/operations/current").with(authentication(token))).andExpect(status().isOk());
    }
    @Test void failedIncidentInsertRollsBackTheWholeObservation(){
        queued(360);jdbc.execute("CREATE FUNCTION reject_operational_alert() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'private simulated failure'; END $$");
        jdbc.execute("CREATE TRIGGER reject_operational_alert BEFORE INSERT ON operational_alert FOR EACH ROW EXECUTE FUNCTION reject_operational_alert()");
        try{assertThatThrownBy(telemetry::sample).isInstanceOf(org.springframework.dao.DataAccessException.class);assertThat(jdbc.queryForObject("SELECT count(*) FROM operational_telemetry",Long.class)).isZero();assertThat(jdbc.queryForObject("SELECT count(*) FROM operational_incident",Long.class)).isZero();}
        finally{jdbc.execute("DROP TRIGGER reject_operational_alert ON operational_alert");jdbc.execute("DROP FUNCTION reject_operational_alert()");}
        advance(60);telemetry.sample();assertThat(delivery.status().pendingCount()).isEqualTo(1);
    }

}
