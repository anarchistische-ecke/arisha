package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ru.vzljot.platform.ControlledClockSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.*;
import ru.vzljot.platform.integration.*;
import ru.vzljot.platform.pilot.*;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Real production registration/authorization and transactions, isolated source + PostgreSQL only. */
// This disposable schema uses the normal migrations; deployed production migrates separately.
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"spring.flyway.enabled=true","app.inventory.production.enabled=true","app.inventory.production.schedule-enabled=false",
    "app.vzljot-sql.enabled=true","app.vzljot-sql.host=fixture.host","app.vzljot-sql.port=1433",
    "app.vzljot-sql.database=fixture_database","app.vzljot-sql.username=fixture_reader","app.vzljot-sql.password=fixture-password",
    "app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false","app.security.secure-cookie=false","app.pilot.enabled=true","app.pilot.device-ids=9401",
    "app.pilot.start=2026-09-20T00:00:00Z","app.pilot.end=2026-09-20T03:00:00Z"})
@ActiveProfiles("production")
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities="integrations.manage")
class InventoryProductionIntegrationTest extends ControlledClockSchemaTest {
    static final UUID INSTALLATION=PilotSnapshotStore.INSTALLATION;
    static final String SCHEMA="native_inventory_test_"+UUID.randomUUID().toString().replace("-","");
    static final String PASSWORD="Native-fixture-password-2026";
    static final Instant START=Instant.parse("2026-09-20T00:00:00Z");
    static Path folder,permitPath,trustPath;static String permitHash;
    static {
        try {
            folder=Files.createTempDirectory("native-inventory-permit-test-").toRealPath();permitPath=folder.resolve("permit.json");trustPath=folder.resolve("trust.p12");
            Files.writeString(trustPath,"synthetic trust anchor; not a production certificate");
            var source=new VzljotSqlProperties(true,"fixture.host",1433,"fixture_database","fixture_reader","fixture-password",trustPath.toString(),"unused");
            var value=InventoryProductionPermitTest.values(INSTALLATION,InventoryProductionPermit.sourceIdentity(source));
            String text=JsonMapper.builder().build().writeValueAsString(value);Files.writeString(permitPath,text);
            Files.setPosixFilePermissions(permitPath,PosixFilePermissions.fromString("r--r--r--"));permitHash=Sha256.hex(text);
        } catch(Exception failure) {throw new ExceptionInInitializerError(failure);}
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
        r.add("app.inventory.production.permit-file",()->permitPath.toString());r.add("app.inventory.production.permit-sha256",()->permitHash);
        r.add("app.inventory.production.running-image-sha256",()->"b".repeat(64));r.add("app.vzljot-sql.trust-store",()->trustPath.toString());
    }
    @Autowired org.springframework.core.env.Environment environment;
    @Autowired JdbcTemplate jdbc;@Autowired InventoryProductionOwnership ownership;@Autowired InventoryProductionRefresh refresh;
    @Autowired InventoryProductionPermit permit;@Autowired InventoryRefreshState state;@Autowired InventoryRefreshService engine;
    @Autowired InventorySnapshotPublisher publisher;@Autowired InventoryDiagnosticsRepository diagnostics;
    @Autowired IdentityService identity;@Autowired PasswordEncoder encoder;@Autowired PilotSnapshotStore pilot;
    @Autowired PilotProperties pilotProperties;@Autowired ObjectMapper json;
    @Autowired IntegrationStatusService integrationHealth;
    @MockitoBean Clock clock;@MockitoBean VzljotSqlConnection sql;
    @MockitoBean(name="inventoryProductionSource") InventorySourceGateway source;
    Instant now;AuthenticatedUser actor;
    @BeforeEach void setup() {
        jdbc.execute("TRUNCATE outbox_event,change_event,vzljot_installation,app_user CASCADE");
        now=InventorySnapshotTest.NOW;when(clock.instant()).thenAnswer(i->now);
        pilot.save(new PilotSnapshot(List.of(new PilotSnapshot.Device(9401,"Narrow pilot","PILOT-SERIAL",1,"СПТ940")),
            List.of(),List.of(),List.of(),List.of(new PilotSnapshot.Reading(9401,1,START,new BigDecimal("12"),null)),"f".repeat(64)),pilotProperties);
        jdbc.update("UPDATE vzljot_installation SET database_product='Microsoft SQL Server',read_enabled=true,write_enabled=false WHERE id=?",INSTALLATION);
        var id=UUID.randomUUID();String username="native_admin_"+id;
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES (?,?,'Native fixture actor',?,false,?,?,?)",id,username,encoder.encode(PASSWORD),java.sql.Timestamp.from(now),java.sql.Timestamp.from(now),java.sql.Timestamp.from(now));
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'ADMINISTRATOR',?)",id,java.sql.Timestamp.from(now));
        actor=identity.login(username,PASSWORD,"127.0.0.1","native fixture").user();
        when(source.capture(anyString())).thenAnswer(i->snapshot("SERIAL"));
    }
    @AfterAll void cleanup() throws Exception { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");Files.delete(permitPath);Files.delete(trustPath);Files.delete(folder);}
    InventorySnapshot snapshot(String serial) {
        return new InventorySnapshot(now,now,InventorySnapshotTest.FINGERPRINT,List.of(new InventorySnapshot.Address(20,"Native fixture address",null)),
            List.of(new InventorySnapshot.Node(11,"Hidden native fixture node",20,true),new InventorySnapshot.Node(12,"Second node",null,false)),
            List.of(new InventorySnapshot.Device(9401,"Full fixture name",serial,1,"СПТ940",null,null,LocalDateTime.parse("2026-09-01T12:34:56"),null),InventorySnapshotTest.device(9402)),
            List.of(new InventorySnapshot.Attachment(31,11,9401),new InventorySnapshot.Attachment(32,12,9401)),
            List.of(new InventorySnapshot.Scheme(41,"Excluded scheme",11,1,31,null,null,true)));
    }
    String proof(String action) {return identity.reauthenticate(actor,PASSWORD,action).proof();}
    long handoff() {return ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),proof("inventory.handoff"),"Native fixture handoff");}
    void publish(long epoch) {now=now.plusSeconds(10);refresh.refresh(actor,INSTALLATION,epoch,proof("inventory.refresh"),"Native fixture refresh");}
    void fails(String code,Runnable action) {assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo(code));}
    long audits() {return jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_type='INVENTORY_OWNERSHIP'",Long.class);}
    String topology() {
        return jdbc.queryForObject("SELECT coalesce(jsonb_agg(to_jsonb(d) ORDER BY d.id),'[]'::jsonb)::text FROM vz_device_ref d",String.class);
    }
    @Test void nativeHandoffLinksRealActorPolicyAuditOutboxAndRequiresFirstPublication() {
        assertThat(refresh.status(INSTALLATION).status().state()).isEqualTo("OWNERSHIP_PENDING");verifyNoInteractions(source,sql);
        assertThat(handoff()).isEqualTo(1);assertThat(refresh.status(INSTALLATION).status().state()).isEqualTo("NEVER_PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_activation_control c JOIN change_event e ON e.id=c.last_event_id JOIN outbox_event o ON o.payload->>'changeEventId'=e.id::text WHERE e.actor_user_id=? AND e.metadata->>'fixtureOnly'='false' AND c.review->>'version'=?",Long.class,actor.userId(),InventoryProductionReview.VERSION)).isEqualTo(1);
        publish(1);assertThat(refresh.status(INSTALLATION).status().state()).isEqualTo("FRESH");
        assertThat(diagnostics.collect(now)).containsEntry("fresh",1.0).containsEntry("activation_conflict",0.0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vz_node_equip_ref WHERE active",Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT next_verification_date IS NULL AND last_verification_date='2026-09-01' FROM vz_device_ref WHERE external_device_id=9401",Boolean.class)).isTrue();
    }
    @Test void scheduledRefreshRetriesOnlyBusyAdmissionWithinOneAttempt() {
        handoff();
        when(source.capture(anyString()))
            .thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "VZLJOT_READ_BUSY", "busy"))
            .thenReturn(snapshot("SERIAL"));
        try(var timer=new TimerFixture(refresh)) {
            timer.tick();
            verify(source,times(2)).capture(permit.review().projectionFingerprint());
            timer.tick();
            verify(source,times(2)).capture(anyString());
        }
        assertThat(jdbc.queryForObject("SELECT success_count FROM inventory_refresh_runtime",Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT failure_count FROM inventory_refresh_runtime",Long.class)).isEqualTo(0);
    }
    @Test void scheduledRefreshFailsImmediatelyOnNonBusyAdmissionError() {
        handoff();
        when(source.capture(anyString()))
            .thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "INVENTORY_SCHEMA_CHANGED", "schema changed"));
        fails("INVENTORY_SCHEMA_CHANGED",refresh::tick);
        verify(source,times(1)).capture(anyString());
        assertThat(jdbc.queryForObject("SELECT failure_count FROM inventory_refresh_runtime",Long.class)).isEqualTo(1);
    }
    @Test void manualRefreshDoesNotRetryBusyAdmission() {
        handoff();
        when(source.capture(anyString()))
            .thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "VZLJOT_READ_BUSY", "busy"))
            .thenReturn(snapshot("SERIAL"));
        fails("VZLJOT_READ_BUSY",()->refresh.refresh(actor,INSTALLATION,1,proof("inventory.refresh"),"Manual refresh"));
        verify(source,times(1)).capture(anyString());
        assertThat(jdbc.queryForObject("SELECT failure_count FROM inventory_refresh_runtime",Long.class)).isEqualTo(1);
    }
    @Test void timerDoesNotCaptureBeforeHandoffOrDuringPauseAndUsesDurableCadenceAfterResume() {
        try(var timer=new TimerFixture(refresh)) {
            timer.tick();verifyNoInteractions(source);
            handoff();timer.tick();verify(source,times(1)).capture(permit.review().projectionFingerprint());
            timer.tick();verify(source,times(1)).capture(anyString());
            ownership.pause(actor,INSTALLATION,1,permit.review().policyHash(),proof("inventory.pause"),"Pause fixture");
            timer.tick();verify(source,times(1)).capture(anyString());
            ownership.resume(actor,INSTALLATION,2,permit.review().policyHash(),proof("inventory.resume"),"Resume fixture");
            now=now.plusSeconds(10);timer.tick();verify(source,times(2)).capture(anyString());
            assertThat(jdbc.queryForObject("SELECT success_count FROM inventory_refresh_runtime",Long.class)).isEqualTo(2);
        }
    }
    static class TimerFixture implements AutoCloseable {final InventoryProductionScheduler timer;TimerFixture(InventoryProductionRefresh r){timer=new InventoryProductionScheduler(r);}void tick(){timer.tick();}public void close(){timer.close();}}
    @Test void pausedEpochFencesLatePublicationAndRetainsTopologyCountersAndPilotReadingPointer() {
        handoff();publish(1);String before=topology();String pointer=jdbc.queryForObject("SELECT current_snapshot_version FROM pilot_refresh_status",String.class);
        var late=state.begin(INSTALLATION);var capture=snapshot("LATE");
        ownership.pause(actor,INSTALLATION,1,permit.review().policyHash(),proof("inventory.pause"),"Pause active capture");
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->publisher.publish(late,capture));
        fails("INVENTORY_REFRESH_PAUSED",()->refresh.refresh(actor,INSTALLATION,2,proof("inventory.refresh"),"Refused paused capture"));
        assertThat(topology()).isEqualTo(before);assertThat(jdbc.queryForObject("SELECT current_snapshot_version FROM pilot_refresh_status",String.class)).isEqualTo(pointer);
        assertThat(diagnostics.collect(now)).containsEntry("paused",1.0).containsEntry("fresh",0.0);
        ownership.resume(actor,INSTALLATION,2,permit.review().policyHash(),proof("inventory.resume"),"Resume after late capture");publish(3);
        assertThat(jdbc.queryForObject("SELECT superseded_count FROM inventory_refresh_runtime",Long.class)).isEqualTo(1);
        assertThat(audits()).isEqualTo(3);
    }
    @Test void wrongActionExpiredConsumedAndSessionBoundProofsCannotChangeOwnership() {
        var wrong=proof("users.manage");fails("REAUTHENTICATION_REQUIRED",()->ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),wrong,"Wrong action"));
        var otherSession=identity.login(actor.username(),PASSWORD,"127.0.0.2","other native fixture session").user();
        var foreignProof=identity.reauthenticate(otherSession,PASSWORD,"inventory.handoff").proof();
        fails("REAUTHENTICATION_REQUIRED",()->ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),foreignProof,"Other session"));
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NULL FROM reauthentication_proof WHERE proof_hash=?",Boolean.class,Sha256.hex(foreignProof))).isTrue();
        var expired=proof("inventory.handoff");now=now.plusSeconds(301);
        fails("REAUTHENTICATION_REQUIRED",()->ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),expired,"Expired action"));
        var valid=proof("inventory.handoff");ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),valid,"Valid action");
        fails("REAUTHENTICATION_REQUIRED",()->ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),valid,"Repeated action"));
        assertThat(audits()).isEqualTo(1);
    }
    @Test void currentRoleRevocationAndPasswordRotationOverrideAnExistingProofAndCachedActor() {
        String proof=proof("inventory.handoff");jdbc.update("DELETE FROM user_role WHERE user_id=?",actor.userId());
        fails("ACCESS_DENIED",()->ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),proof,"Revoked role"));
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'ADMINISTRATOR',now())",actor.userId());
        jdbc.update("UPDATE app_user SET force_password_change=true WHERE id=?",actor.userId());
        fails("ACCESS_DENIED",()->ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),proof,"Required rotation"));
        assertThat(audits()).isZero();assertThat(jdbc.queryForObject("SELECT consumed_at IS NULL FROM reauthentication_proof WHERE proof_hash=?",Boolean.class,Sha256.hex(proof))).isTrue();
    }
    @Test void outboxFailureRollsBackOwnershipAuditControlAndProofConsumption() {
        String proof=proof("inventory.handoff");
        jdbc.execute("CREATE FUNCTION reject_native_outbox() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic outbox failure'; END $$");
        jdbc.execute("CREATE TRIGGER reject_native_outbox BEFORE INSERT ON outbox_event FOR EACH ROW EXECUTE FUNCTION reject_native_outbox()");
        try {assertThatThrownBy(()->ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),proof,"Rollback fixture")).isInstanceOf(RuntimeException.class);}
        finally {jdbc.execute("DROP TRIGGER reject_native_outbox ON outbox_event");jdbc.execute("DROP FUNCTION reject_native_outbox()");}
        assertThat(audits()).isZero();assertThat(jdbc.queryForObject("SELECT owner FROM inventory_publication_owner",String.class)).isEqualTo("PILOT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_activation_control",Long.class)).isZero();
        assertThat(ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),proof,"Retry after rollback")).isEqualTo(1);
    }
    @Test void tamperedOrMissingNativeControlRefusesCaptureAndCannotAppearFresh() {
        handoff();publish(1);reset(source);
        jdbc.update("UPDATE inventory_activation_control SET policy_hash=?", "0".repeat(64));
        fails("INVENTORY_ACTIVATION_CONFLICT",()->refresh.refresh(actor,INSTALLATION,1,proof("inventory.refresh"),"Refuse tampered control"));
        assertThat(diagnostics.collect(now)).containsEntry("activation_conflict",1.0).containsEntry("fresh",0.0);
        jdbc.update("DELETE FROM inventory_activation_control");
        fails("INVENTORY_ACTIVATION_CONFLICT",()->refresh.refresh(actor,INSTALLATION,1,proof("inventory.refresh"),"Refuse deleted control"));verifyNoInteractions(source);
    }
    @Test void capturedFingerprintFailureIsDurableRetainsGoodTopologyAndRetriesAfterBackoff() {
        handoff();publish(1);String before=topology();now=now.plusSeconds(10);
        when(source.capture(anyString())).thenThrow(InventorySnapshot.failure("INVENTORY_SCHEMA_CHANGED"));
        fails("INVENTORY_SCHEMA_CHANGED",()->refresh.refresh(actor,INSTALLATION,1,proof("inventory.refresh"),"Schema drift"));
        assertThat(topology()).isEqualTo(before);assertThat(jdbc.queryForObject("SELECT failure_count FROM inventory_refresh_runtime",Long.class)).isEqualTo(1);
        doAnswer(i->snapshot("RECOVERED")).when(source).capture(anyString());now=now.plusSeconds(16);publish(1);
        assertThat(refresh.status(INSTALLATION).status().state()).isEqualTo("FRESH");assertThat(jdbc.queryForObject("SELECT consecutive_failures FROM inventory_refresh_runtime",Long.class)).isZero();
    }
    @Test void fixtureApisCannotBeUsedToSupplyAnUnregisteredNativeSource() {
        handoff();var invoked=new AtomicBoolean();
        fails("INVENTORY_LIVE_ACTIVATION_PENDING",()->engine.refreshFixture(INSTALLATION,()->{invoked.set(true);return snapshot("BAD");}));
        assertThat(invoked).isFalse();verifyNoInteractions(source);
    }
    @Test void nativeSourceBindingCannotBeReassignedByUuidOrSourceWriteFlag() {
        String proof=proof("inventory.handoff");
        fails("INVENTORY_SOURCE_BINDING_CONFLICT",()->ownership.handoff(actor,UUID.randomUUID(),0,permit.review().policyHash(),proof,"Wrong installation"));
        jdbc.update("UPDATE vzljot_installation SET write_enabled=true WHERE id=?",INSTALLATION);
        fails("INVENTORY_SOURCE_BINDING_CONFLICT",()->ownership.handoff(actor,INSTALLATION,0,permit.review().policyHash(),proof,"Writes remain forbidden"));
        assertThat(audits()).isZero();verifyNoInteractions(source,sql);
    }
    class Browser implements AutoCloseable {
        final java.net.CookieManager cookies=new java.net.CookieManager(null,java.net.CookiePolicy.ACCEPT_ALL);
        final java.net.http.HttpClient client=java.net.http.HttpClient.newBuilder().cookieHandler(cookies).build();
        Browser() throws Exception { request("GET","/api/v1/session",null,true); }
        java.net.http.HttpResponse<String> request(String method,String path,Object body,boolean csrf) throws Exception {
            var request=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+environment.getProperty("local.server.port")+path));
            if(csrf) cookies.getCookieStore().getCookies().stream().filter(c->c.getName().equals("XSRF-TOKEN")).findFirst()
                .ifPresent(c->request.header("X-XSRF-TOKEN",c.getValue()));
            request.method(method,body==null?java.net.http.HttpRequest.BodyPublishers.noBody():java.net.http.HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            if(body!=null) request.header("Content-Type","application/json");return client.send(request.build(),java.net.http.HttpResponse.BodyHandlers.ofString());
        }
        void login() throws Exception {assertThat(request("POST","/api/v1/session/login",Map.of("username",actor.username(),"password",PASSWORD),true).statusCode()).isEqualTo(200);}
        String proof(String action) throws Exception {
            var response=request("POST","/api/v1/session/reauthenticate",Map.of("password",PASSWORD,"action",action),true);
            assertThat(response.statusCode()).isEqualTo(200);return json.readTree(response.body()).path("proof").asString();
        }
        public void close(){client.close();}
    }
    String route(String action) {return "/api/v1/administration/inventory/"+INSTALLATION+(action.isEmpty()?"":"/"+action);}
    Map<String,Object> control(String proof,long epoch) {return Map.of("expectedEpoch",epoch,"expectedPolicyHash",permit.review().policyHash(),"reauthenticationProof",proof,"reason","Native HTTP fixture");}
    @Test void nativeHttpControlsRequireSessionPermissionCsrfAndAnExplicitEpoch() throws Exception {
        try(var browser=new Browser()) {
            assertThat(browser.request("GET",route(""),null,true).statusCode()).isEqualTo(401);browser.login();
            assertThat(browser.request("GET",route(""),null,true).statusCode()).isEqualTo(200);
            String proof=browser.proof("inventory.handoff");
            assertThat(browser.request("POST",route("handoff"),control(proof,0),false).statusCode()).isEqualTo(403);
            var missing=new LinkedHashMap<>(control(proof,0));missing.remove("expectedEpoch");
            assertThat(browser.request("POST",route("handoff"),missing,true).statusCode()).isEqualTo(422);
            jdbc.update("DELETE FROM user_role WHERE user_id=?",actor.userId());
            assertThat(browser.request("POST",route("handoff"),control(proof,0),true).statusCode()).isEqualTo(403);
            assertThat(audits()).isZero();verifyNoInteractions(source);
        }
    }
    @Test void nativeHttpHandoffRefreshPauseResumePreservesProofPrivacyAndOwnerEpoch() throws Exception {
        try(var browser=new Browser()) {
            browser.login();String proof=browser.proof("inventory.handoff");
            var response=browser.request("POST",route("handoff"),control(proof,0),true);
            assertThat(response.statusCode()).isEqualTo(200);assertThat(json.readTree(response.body()).path("ownerEpoch").asLong()).isEqualTo(1);
            assertThat(response.body()).doesNotContain(proof,"permit.json","fixture-password");now=now.plusSeconds(10);
            response=browser.request("POST",route("refresh"),Map.of("expectedEpoch",1,"reauthenticationProof",browser.proof("inventory.refresh"),"reason","HTTP publication"),true);
            assertThat(response.statusCode()).isEqualTo(200);assertThat(json.readTree(response.body()).path("generation").asLong()).isEqualTo(1);
            assertThat(browser.request("POST",route("pause"),control(browser.proof("inventory.pause"),1),true).statusCode()).isEqualTo(200);
            assertThat(browser.request("POST",route("resume"),control(browser.proof("inventory.resume"),2),true).statusCode()).isEqualTo(200);
            assertThat(audits()).isEqualTo(3);assertThat(jdbc.queryForObject("SELECT epoch FROM inventory_publication_owner",Long.class)).isEqualTo(3);
        }
    }

    @Test void sharedHealthUsesRealFullAuthorityAndSeparateReadingsWithoutVendorCallsOrWrites() throws Exception {
        publish(handoff());
        var current=integrationHealth.status();
        assertThat(current.refreshes()).extracting(IntegrationRefreshHealth.Refresh::code).containsExactly("FULL_INVENTORY","PILOT_READINGS");
        assertThat(current.refreshes().getFirst().mode()).isEqualTo("MANUAL");
        assertThat(current.refreshes().getFirst().reasonCode()).isEqualTo("FULL_AUTOMATIC_DISABLED");
        assertThat(current.refreshes().getFirst().monitoredInstallations()).isEqualTo(1);
        jdbc.update("UPDATE inventory_snapshot_state SET last_error='private-full-source-detail' WHERE installation_id=?",INSTALLATION);
        clearInvocations(source,sql);
        long events=jdbc.queryForObject("SELECT count(*) FROM change_event",Long.class);
        try(var browser=new Browser()) {
            assertThat(browser.request("GET","/api/v1/integration-health",null,true).statusCode()).isEqualTo(401);
            browser.login();
            var response=browser.request("GET","/api/v1/integration-health",null,true);
            assertThat(response.statusCode()).isEqualTo(200);
            var value=json.readTree(response.body());
            assertThat(value.path("state").asString()).isEqualTo("UNAVAILABLE");
            assertThat(value.path("refreshes").get(0).path("reasonCode").asString()).isEqualTo("FULL_REFRESH_FAILED");
            assertThat(value.path("refreshes").get(1).path("state").asString()).isEqualTo("PILOT");
            assertThat(response.body()).doesNotContain("private-full-source-detail","fixture.host","fixture_reader",INSTALLATION.toString(),permitHash);
            jdbc.update("UPDATE inventory_snapshot_state SET last_error=NULL WHERE installation_id=?",INSTALLATION);
            jdbc.update("UPDATE pilot_refresh_status SET last_error='private-reading-source-detail' WHERE id=1");
            response=browser.request("GET","/api/v1/integration-health",null,true);
            assertThat(json.readTree(response.body()).path("connectors").get(0).path("reasonCode").asString()).isEqualTo("PILOT_REFRESH_FAILED");
            assertThat(response.body()).doesNotContain("private-reading-source-detail");
            jdbc.update("UPDATE user_role SET role_code='VIEWER' WHERE user_id=?",actor.userId());
            response=browser.request("GET","/api/v1/integration-health",null,true);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).doesNotContain("private-reading-source-detail","private-full-source-detail",INSTALLATION.toString(),permitHash);
            assertThat(browser.request("GET","/api/v1/administration/integration-health",null,true).statusCode()).isEqualTo(403);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event",Long.class)).isEqualTo(events);
            verifyNoInteractions(source,sql);
        }
    }

}
