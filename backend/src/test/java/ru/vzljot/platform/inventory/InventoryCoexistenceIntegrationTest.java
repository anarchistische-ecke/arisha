package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.ControlledClockSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.pilot.*;
import ru.vzljot.platform.readings.ReadingsService;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false",
    "app.pilot.enabled=true","app.pilot.device-ids=9401","app.pilot.start=2026-09-20T00:00:00Z","app.pilot.end=2026-09-20T03:00:00Z"})
@ActiveProfiles("verification")
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities={"integrations.manage","readings.read"})
class InventoryCoexistenceIntegrationTest extends ControlledClockSchemaTest {
    static final UUID INSTALLATION=PilotSnapshotStore.INSTALLATION;
    static final String SCHEMA="coexistence_test_"+UUID.randomUUID().toString().replace("-","");
    static final Instant START=Instant.parse("2026-09-20T00:00:00Z");
    @Autowired JdbcTemplate jdbc;
    @Autowired PilotSnapshotStore pilot;
    @Autowired PilotProperties properties;
    @Autowired ReadingsService readings;
    @Autowired InventoryRefreshService service;
    @Autowired InventoryRefreshState state;
    @Autowired InventorySnapshotPublisher publisher;
    @Autowired InventoryFixtureOwnership handoff;
    @Autowired InventoryPublicationOwnership ownership;
    @Autowired InventoryDiagnosticsRepository diagnostics;
    @Autowired ru.vzljot.platform.history.HistoryWriter history;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean Clock clock;
    Instant now;
    String initialVersion;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));
        r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE"); }
    @BeforeEach void setup() {
        jdbc.execute("TRUNCATE outbox_event,change_event,vzljot_installation CASCADE");
        now=InventorySnapshotTest.NOW;when(clock.instant()).thenAnswer(i->now);
        initialVersion=pilot.save(pilotSource("12"),properties).version();
        // Only this disposable schema is labelled for fixture activation.
        jdbc.update("UPDATE vzljot_installation SET database_product='SYNTHETIC_FIXTURE' WHERE id=?",INSTALLATION);
    }
    PilotSnapshot pilotSource(String value) {
        return new PilotSnapshot(List.of(new PilotSnapshot.Device(9401,"Narrow pilot name","SERIAL",1,"СПТ940")),
            List.of(),List.of(),List.of(),List.of(new PilotSnapshot.Reading(9401,1,START,new BigDecimal(value),null)),"f".repeat(64));
    }
    InventorySnapshot fullSource(String serial) {
        return new InventorySnapshot(now,now,InventorySnapshotTest.FINGERPRINT,
            List.of(new InventorySnapshot.Address(20,"Full city",null),new InventorySnapshot.Address(21,"Full street",20)),
            List.of(new InventorySnapshot.Node(11,"Full node",21,true)),
            List.of(new InventorySnapshot.Device(9401,"Full inventory name",serial,1,"СПТ940",2,"Full modification",LocalDateTime.parse("2026-09-01T12:34:56"),null),InventorySnapshotTest.device(9402)),
            List.of(new InventorySnapshot.Attachment(31,11,9401)),
            List.of(new InventorySnapshot.Scheme(41,"Full scheme",11,1,31,null,null,false)));
    }
    InventoryHandoffReview review() { return new InventoryHandoffReview(INSTALLATION,InventorySnapshotTest.FINGERPRINT,"a".repeat(64),"b".repeat(64),"c".repeat(64),"d".repeat(64)); }
    void activate() { assertThat(handoff.handoffFixture(INSTALLATION,0,review())).isEqualTo(1);publish("SERIAL"); }
    void publish(String serial) { now=now.plusSeconds(10);service.refreshFixture(INSTALLATION,()->fullSource(serial)); }
    String pointer() { return jdbc.queryForObject("SELECT current_snapshot_version FROM pilot_refresh_status WHERE id=1",String.class); }
    void fails(String code,Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo(code));
    }
    // Compare every stored field, including payload, timestamps and history, before/after reading publication.
    Map<String,String> topology() {
        var result=new TreeMap<String,String>();
        for(var table:List.of("vzljot_installation","inventory_publication_owner","inventory_activation_control","inventory_snapshot_state","vz_address_ref","vz_node_ref","vz_device_ref","vz_node_equip_ref","vz_measure_scheme_ref","change_event","outbox_event","device_attachment_interval"))
            result.put(table,jdbc.queryForObject("SELECT coalesce(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text),'[]'::jsonb)::text FROM "+table+" t",String.class));
        return result;
    }
    @Test void handoffIsExplicitAndReadingRefreshWaitsForFirstFullPublication() {
        var invoked=new AtomicBoolean();
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("OWNERSHIP_PENDING");
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->service.refreshFixture(INSTALLATION,()->{invoked.set(true);return fullSource("SERIAL");}));
        assertThat(invoked).isFalse();
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->handoff.handoffFixture(INSTALLATION,9,review()));
        assertThat(handoff.handoffFixture(INSTALLATION,0,review())).isEqualTo(1);
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("NEVER_PUBLISHED");
        var before=topology();
        fails("PILOT_INVENTORY_NOT_READY",()->pilot.save(pilotSource("99"),properties));
        assertThat(pointer()).isEqualTo(initialVersion);assertThat(topology()).isEqualTo(before);
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->handoff.handoffFixture(INSTALLATION,1,review()));
    }
    @Test void readingPublicationPreservesAllFullTopologyAndReadsItsIndependentVersion() {
        activate();var before=topology();now=now.plusSeconds(10);
        var changed=pilot.save(pilotSource("99"),properties);
        assertThat(changed.version()).isNotEqualTo(initialVersion);assertThat(pointer()).isEqualTo(changed.version());
        assertThat(topology()).isEqualTo(before);
        var page=readings.read(PilotSnapshotStore.id("device",9401),START,START.plusSeconds(10800),List.of("t1"),"RAW_HOURLY",null,10);
        assertThat(page.items().getFirst().values().get("t1").value()).isEqualByComparingTo("99");
        assertThat(jdbc.queryForObject("SELECT recognized_mapping_version FROM vzljot_installation WHERE id=?",String.class,INSTALLATION)).doesNotStartWith("pilot-");
    }
    @Test void identityMismatchRetirementAndBadReadingScopePreserveLastGoodPointer() {
        activate();publish("REPLACED");var before=topology();
        fails("PILOT_INVENTORY_NOT_READY",()->pilot.save(pilotSource("99"),properties));
        assertThat(topology()).isEqualTo(before);assertThat(pointer()).isEqualTo(initialVersion);
        publish("SERIAL");
        jdbc.update("UPDATE vz_device_ref SET active=false WHERE id=?",PilotSnapshotStore.id("device",9401));
        fails("PILOT_INVENTORY_NOT_READY",()->pilot.save(pilotSource("99"),properties));
        jdbc.update("UPDATE vz_device_ref SET active=true,external_type_id=2 WHERE id=?",PilotSnapshotStore.id("device",9401));
        fails("PILOT_INVENTORY_NOT_READY",()->pilot.save(pilotSource("99"),properties));
        var good=pilotSource("99");
        var bad=new PilotSnapshot(good.devices(),good.nodes(),good.addresses(),good.attachments(),
            List.of(new PilotSnapshot.Reading(9402,1,START,BigDecimal.ONE,null)),good.schemaFingerprint());
        fails("PILOT_SCOPE_INVALID",()->pilot.save(bad,properties));assertThat(pointer()).isEqualTo(initialVersion);
    }
    @Test void readingInsertFailureRollsBackIndependentPointerWithoutTouchingFullInventory() {
        activate();var before=topology();var good=pilotSource("99");
        var bad=new PilotSnapshot(good.devices(),good.nodes(),good.addresses(),good.attachments(),
            List.of(good.readings().getFirst(),good.readings().getFirst()),good.schemaFingerprint());
        assertThatThrownBy(()->pilot.save(bad,properties)).isInstanceOf(RuntimeException.class);
        assertThat(pointer()).isEqualTo(initialVersion);assertThat(topology()).isEqualTo(before);
    }
    @Test void inventoryHealthIsIndependentFromPilotFreshnessAndRecoversFromFailure() {
        activate();assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("FRESH");
        now=now.plusSeconds(299);assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("FRESH");
        now=now.plusSeconds(1);pilot.save(pilotSource("99"),properties);
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("STALE");
        fails("INVENTORY_REFRESH_FAILED",()->service.refreshFixture(INSTALLATION,()->{throw new IllegalStateException("private source");}));
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("FAILED");
        assertThat(service.statusFixture(INSTALLATION).reasonCode()).isEqualTo("INVENTORY_REFRESH_FAILED");
        now=now.plusSeconds(5); // publish advances another ten seconds to the retry boundary.
        publish("SERIAL");assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("FRESH");
        now=now.minusSeconds(1);assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("UNKNOWN");
    }
    @Test void newOwnershipEpochFencesCapturedAttemptsAndRequiresNewSuccess() {
        activate();var old=state.begin(INSTALLATION);
        assertThat(handoff.pauseFixture(INSTALLATION,1,review().policyHash())).isEqualTo(2);
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->publisher.publish(old,fullSource("SERIAL")));
        fails("INVENTORY_REFRESH_PAUSED",()->state.begin(INSTALLATION));
        assertThat(handoff.resumeFixture(INSTALLATION,2,review())).isEqualTo(3);
        var current=state.begin(INSTALLATION);state.failed(current,"INVENTORY_REFRESH_FAILED");state.failed(old,"INVENTORY_SNAPSHOT_INVALID");
        assertThat(service.statusFixture(INSTALLATION).reasonCode()).isEqualTo("INVENTORY_REFRESH_FAILED");
        fails("PILOT_INVENTORY_NOT_READY",()->pilot.save(pilotSource("99"),properties));
        now=now.plusSeconds(5); // publish advances another ten seconds to the retry boundary.
        publish("SERIAL");pilot.save(pilotSource("99"),properties);
        assertThat(service.statusFixture(INSTALLATION).ownerEpoch()).isEqualTo(3);
    }
    @Test void bothWritersWaitForTheSameInstallationTransactionLock() throws Exception {
        activate();var held=new CountDownLatch(1);var release=new CountDownLatch(1);var started=new CountDownLatch(2);
        var attempt=state.begin(INSTALLATION);var full=fullSource("SERIAL");
        try(var pool=Executors.newFixedThreadPool(3)) {
            var holder=pool.submit(()->new TransactionTemplate(transactions).executeWithoutResult(tx->{
                ownership.lock(INSTALLATION,InventoryPublicationOwnership.Owner.FULL);held.countDown();
                try { if(!release.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("Lock fixture timed out"); }
                catch(InterruptedException e) { Thread.currentThread().interrupt();throw new IllegalStateException(e); }
            }));
            assertThat(held.await(5,TimeUnit.SECONDS)).isTrue();
            var reader=pool.submit(()->{started.countDown();return pilot.save(pilotSource("99"),properties);});
            var writer=pool.submit(()->{started.countDown();return publisher.publish(attempt,full);});
            try {
                assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(()->reader.get(100,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                assertThatThrownBy(()->writer.get(100,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally { release.countDown(); }
            holder.get(5,TimeUnit.SECONDS);reader.get(5,TimeUnit.SECONDS);writer.get(5,TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vz_device_ref WHERE active",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vz_measure_scheme_ref WHERE active",Integer.class)).isEqualTo(1);
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("FRESH");
    }
    @Test void handoffRejectsRealSourceAndUnknownInstallation() {
        jdbc.update("UPDATE vzljot_installation SET database_product='Microsoft SQL Server' WHERE id=?",INSTALLATION);
        fails("INVENTORY_LIVE_ACTIVATION_PENDING",()->handoff.handoffFixture(INSTALLATION,0,review()));
        fails("INVENTORY_LIVE_ACTIVATION_PENDING",()->handoff.handoffFixture(UUID.randomUUID(),0,review()));
        assertThat(jdbc.queryForObject("SELECT owner FROM inventory_publication_owner WHERE installation_id=?",String.class,INSTALLATION)).isEqualTo("PILOT");
    }
    @Test @WithMockUser(authorities="inventory.read") void handoffAndStatusRequireIntegrationPermission() {
        assertThatThrownBy(()->handoff.handoffFixture(INSTALLATION,0,review())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->handoff.pauseFixture(INSTALLATION,0,review().policyHash())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->handoff.resumeFixture(INSTALLATION,0,review())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->service.statusFixture(INSTALLATION)).isInstanceOf(AccessDeniedException.class);
    }
    long auditCount() { return jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_type='INVENTORY_OWNERSHIP'",Long.class); }
    @Test void diagnosticJitSettingIsLocalAndDoesNotLeakToTheNextTransaction() {
        var initial=jdbc.queryForObject("SHOW jit",String.class);
        new TransactionTemplate(transactions).executeWithoutResult(status->{
            jdbc.execute("SET LOCAL jit=on");
            diagnostics.collect(now);
            assertThat(jdbc.queryForObject("SHOW jit",String.class)).isEqualTo("off");
        });
        assertThat(jdbc.queryForObject("SHOW jit",String.class)).isEqualTo(initial);
    }
    @Test void diagnosticsReportPauseBeforeObsoleteSnapshotAndRequireNewPublicationAfterResume() {
        activate();
        assertThat(diagnostics.collect(now)).containsEntry("fresh",1.0).containsEntry("paused",0.0);
        handoff.pauseFixture(INSTALLATION,1,review().policyHash());
        var retained=topology();
        assertThat(diagnostics.collect(now)).containsEntry("paused",1.0).containsEntry("fresh",0.0).containsEntry("epoch_mismatch",0.0);
        assertThat(topology()).isEqualTo(retained);
        handoff.resumeFixture(INSTALLATION,2,review());
        assertThat(diagnostics.collect(now)).containsEntry("epoch_mismatch",1.0).containsEntry("paused",0.0).containsEntry("fresh",0.0);
        publish("SERIAL");
        assertThat(diagnostics.collect(now)).containsEntry("fresh",1.0).containsEntry("activation_conflict",0.0);
    }
    @Test void diagnosticsRejectDriftAndDeletedControlDespiteRecentSuccessfulPublication() {
        activate();
        jdbc.update("UPDATE inventory_activation_control SET reviewed_fingerprint=? WHERE installation_id=?","e".repeat(64),INSTALLATION);
        assertThat(diagnostics.collect(now)).containsEntry("activation_conflict",1.0).containsEntry("fresh",0.0);
        jdbc.update("UPDATE inventory_activation_control SET reviewed_fingerprint=?,owner_epoch=9 WHERE installation_id=?",review().projectionFingerprint(),INSTALLATION);
        assertThat(diagnostics.collect(now)).containsEntry("activation_conflict",1.0);
        jdbc.update("DELETE FROM inventory_activation_control WHERE installation_id=?",INSTALLATION);
        assertThat(diagnostics.collect(now)).containsEntry("activation_conflict",1.0).containsEntry("fresh",0.0);
    }
    @Test void diagnosticsCannotAcceptFixtureReviewAsNativeSourceApprovalOrUnreviewedFingerprint() {
        activate();
        jdbc.update("UPDATE inventory_snapshot_state SET schema_fingerprint=? WHERE installation_id=?","e".repeat(64),INSTALLATION);
        assertThat(diagnostics.collect(now)).containsEntry("activation_conflict",1.0).containsEntry("fresh",0.0);
        jdbc.update("UPDATE inventory_snapshot_state SET schema_fingerprint=? WHERE installation_id=?",review().projectionFingerprint(),INSTALLATION);
        jdbc.update("UPDATE vzljot_installation SET database_product='Microsoft SQL Server' WHERE id=?",INSTALLATION);
        assertThat(diagnostics.collect(now)).containsEntry("activation_conflict",1.0).containsEntry("fresh",0.0);
    }
    @Test void matchingForgedAuditAndControlCannotBypassCanonicalPolicyHash() {
        activate();
        var metadata=new LinkedHashMap<String,Object>(review().metadata());
        metadata.put("fixtureOnly",true);metadata.put("actorKind","FIXTURE_PRINCIPAL");metadata.put("projectionFingerprint",review().projectionFingerprint());
        String forged="f".repeat(64);
        var event=history.record(new ru.vzljot.platform.history.HistoryWriter.Change("INVENTORY_OWNERSHIP",INSTALLATION,
            "INVENTORY_OWNERSHIP_HANDED_OFF","APPLICATION",null,now,"EXACT",null,now,null,
            Map.of("owner","FULL","epoch",1,"state","ACTIVE","policyHash",forged),metadata,Map.of()));
        jdbc.update("UPDATE inventory_activation_control SET policy_hash=?,last_event_id=? WHERE installation_id=?",forged,event,INSTALLATION);
        assertThat(diagnostics.collect(now)).containsEntry("activation_conflict",1.0).containsEntry("fresh",0.0);
        fails("INVENTORY_ACTIVATION_CONFLICT",()->service.refreshFixture(INSTALLATION,()->{throw new AssertionError("Forged policy");}));
    }
    @Test void auditedScopeRemainsMonitoredAfterPublicationAndControlDisappear() {
        activate();
        jdbc.update("DELETE FROM inventory_activation_control WHERE installation_id=?",INSTALLATION);
        jdbc.update("DELETE FROM inventory_snapshot_state WHERE installation_id=?",INSTALLATION);
        jdbc.update("DELETE FROM inventory_refresh_runtime WHERE installation_id=?",INSTALLATION);
        jdbc.update("DELETE FROM inventory_publication_owner WHERE installation_id=?",INSTALLATION);
        assertThat(diagnostics.collect(now)).containsEntry("monitored",1.0).containsEntry("owner_conflict",1.0).containsEntry("fresh",0.0);
    }
    Map<String,String> publishedData() {
        var result=topology();result.keySet().removeAll(Set.of("inventory_publication_owner","inventory_activation_control","change_event","outbox_event"));return result;
    }
    @Test void handoffRequiresBoundReviewAndAtomicallyLinksAuditControlAndOutbox() {
        var before=topology();
        fails("INVENTORY_HANDOFF_REVIEW_REQUIRED",()->handoff.handoffFixture(INSTALLATION,0,null));
        var other=new InventoryHandoffReview(UUID.randomUUID(),review().projectionFingerprint(),review().evidenceSha256(),review().applicationImageSha256(),review().compatibleRollbackImageSha256(),review().compatibilityEvidenceSha256());
        fails("INVENTORY_HANDOFF_REVIEW_REQUIRED",()->handoff.handoffFixture(INSTALLATION,0,other));
        assertThat(topology()).isEqualTo(before);
        handoff.handoffFixture(INSTALLATION,0,review());
        assertThat(auditCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM inventory_activation_control c JOIN change_event e ON e.id=c.last_event_id
            JOIN outbox_event o ON o.payload->>'changeEventId'=e.id::text
            WHERE c.installation_id=? AND c.state='ACTIVE' AND c.owner_epoch=1
                AND e.after_values->>'policyHash'=c.policy_hash AND e.actor_user_id IS NULL
                AND e.metadata->>'fixtureOnly'='true' AND e.metadata->>'projectionFingerprint'=c.reviewed_fingerprint
            """,Integer.class,INSTALLATION)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT policy_hash FROM inventory_activation_control WHERE installation_id=?",String.class,INSTALLATION)).isEqualTo(review().policyHash());
        assertThat(pointer()).isEqualTo(initialVersion);
    }
    @Test void pauseRetainsPublicationAndStopsManualScheduledAndLateAttemptsUntilReviewedResume() {
        activate();var old=state.begin(INSTALLATION);var before=publishedData();var previousPointer=pointer();
        assertThat(handoff.pauseFixture(INSTALLATION,1,review().policyHash())).isEqualTo(2);
        assertThat(publishedData()).isEqualTo(before);assertThat(pointer()).isEqualTo(previousPointer);
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("PAUSED");
        var runtime=service.runtimeFixture(INSTALLATION);var invoked=new AtomicBoolean();
        fails("INVENTORY_REFRESH_PAUSED",()->service.refreshFixture(INSTALLATION,()->{invoked.set(true);return fullSource("SERIAL");}));
        fails("INVENTORY_REFRESH_PAUSED",()->service.refreshDueFixture(INSTALLATION,()->{invoked.set(true);return fullSource("SERIAL");}));
        fails("INVENTORY_REFRESH_PAUSED",()->state.begin(INSTALLATION));
        fails("INVENTORY_REFRESH_PAUSED",()->new InventoryFixtureScheduler(service,state,()->List.of(new InventoryFixtureScheduler.Target(INSTALLATION,2,()->fullSource("SERIAL")))));
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->publisher.publish(old,fullSource("SERIAL")));
        state.failed(old,"INVENTORY_REFRESH_FAILED");
        assertThat(invoked).isFalse();assertThat(service.runtimeFixture(INSTALLATION)).isEqualTo(runtime);
        var changed=new InventoryHandoffReview(INSTALLATION,review().projectionFingerprint(),"e".repeat(64),review().applicationImageSha256(),review().compatibleRollbackImageSha256(),review().compatibilityEvidenceSha256());
        fails("INVENTORY_ACTIVATION_CONFLICT",()->handoff.resumeFixture(INSTALLATION,2,changed));
        assertThat(handoff.resumeFixture(INSTALLATION,2,review())).isEqualTo(3);
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("NEVER_PUBLISHED");
        fails("PILOT_INVENTORY_NOT_READY",()->pilot.save(pilotSource("99"),properties));
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->service.refreshScheduledFixture(INSTALLATION,1,()->{invoked.set(true);return fullSource("SERIAL");}));
        assertThat(invoked).isFalse();publish("SERIAL");pilot.save(pilotSource("99"),properties);
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("FRESH");
        assertThat(auditCount()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT owner FROM inventory_publication_owner WHERE installation_id=?",String.class,INSTALLATION)).isEqualTo("FULL");
    }
    @Test void governanceRejectsMissingOrTamperedControlInsteadOfFallingBackToUnreviewedFixtures() {
        activate();var before=service.runtimeFixture(INSTALLATION);
        jdbc.update("UPDATE inventory_activation_control SET reviewed_fingerprint=? WHERE installation_id=?","e".repeat(64),INSTALLATION);
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("ACTIVATION_CONFLICT");
        fails("INVENTORY_ACTIVATION_CONFLICT",()->service.refreshFixture(INSTALLATION,()->{throw new AssertionError("Unreviewed capture");}));
        fails("INVENTORY_ACTIVATION_CONFLICT",()->handoff.pauseFixture(INSTALLATION,1,review().policyHash()));
        assertThat(service.runtimeFixture(INSTALLATION)).isEqualTo(before);
        jdbc.update("UPDATE inventory_activation_control SET reviewed_fingerprint=? WHERE installation_id=?",review().projectionFingerprint(),INSTALLATION);
        handoff.pauseFixture(INSTALLATION,1,review().policyHash());
        jdbc.update("UPDATE inventory_activation_control SET state='ACTIVE' WHERE installation_id=?",INSTALLATION);
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("ACTIVATION_CONFLICT");
        fails("INVENTORY_ACTIVATION_CONFLICT",()->service.refreshDueFixture(INSTALLATION,()->{throw new AssertionError("Forged resume");}));
        jdbc.update("DELETE FROM inventory_activation_control WHERE installation_id=?",INSTALLATION);
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("ACTIVATION_CONFLICT");
        fails("INVENTORY_ACTIVATION_CONFLICT",()->service.refreshDueFixture(INSTALLATION,()->{throw new AssertionError("Missing review");}));
        assertThat(service.runtimeFixture(INSTALLATION)).isEqualTo(before);
    }
    @Test void unexpectedCapturedProjectionCannotPublishBeyondTheReviewedFingerprint() {
        activate();var before=publishedData();long events=jdbc.queryForObject("SELECT count(*) FROM change_event",Long.class);
        var s=fullSource("SERIAL");now=now.plusSeconds(10);
        fails("INVENTORY_SCHEMA_CHANGED",()->service.refreshFixture(INSTALLATION,()->new InventorySnapshot(now,now,"e".repeat(64),s.addresses(),s.nodes(),s.devices(),s.attachments(),s.schemes())));
        var after=publishedData();before.remove("inventory_snapshot_state");after.remove("inventory_snapshot_state");
        assertThat(after).isEqualTo(before);assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event",Long.class)).isEqualTo(events);
        assertThat(service.statusFixture(INSTALLATION).reasonCode()).isEqualTo("INVENTORY_SCHEMA_CHANGED");
        assertThat(pointer()).isEqualTo(initialVersion);
    }
    void rejectOutbox(Runnable operation) {
        var before=topology();
        jdbc.execute("CREATE FUNCTION reject_governance_outbox() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture failure'; END $$");
        jdbc.execute("CREATE TRIGGER reject_governance_outbox BEFORE INSERT ON outbox_event FOR EACH ROW EXECUTE FUNCTION reject_governance_outbox()");
        try { assertThatThrownBy(operation::run).isInstanceOf(RuntimeException.class).hasStackTraceContaining("fixture failure"); }
        finally {jdbc.execute("DROP TRIGGER reject_governance_outbox ON outbox_event");jdbc.execute("DROP FUNCTION reject_governance_outbox()");}
        assertThat(topology()).isEqualTo(before);
    }
    @Test void outboxFailureRollsBackHandoffPauseAndResumeWithTheirAuditRows() {
        rejectOutbox(()->handoff.handoffFixture(INSTALLATION,0,review()));
        activate();rejectOutbox(()->handoff.pauseFixture(INSTALLATION,1,review().policyHash()));
        handoff.pauseFixture(INSTALLATION,1,review().policyHash());rejectOutbox(()->handoff.resumeFixture(INSTALLATION,2,review()));
        assertThat(auditCount()).isEqualTo(2);
    }
    @Test void concurrentPauseUsesExpectedEpochAndCreatesOneTransition() throws Exception {
        activate();var authentication=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        var ready=new CountDownLatch(2);var release=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<String> pause=()->{
                var context=org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();context.setAuthentication(authentication);
                org.springframework.security.core.context.SecurityContextHolder.setContext(context);
                try {
                    ready.countDown();assertThat(release.await(5,TimeUnit.SECONDS)).isTrue();
                    try {return Long.toString(handoff.pauseFixture(INSTALLATION,1,review().policyHash()));}
                    catch(ApiException failure) {return failure.code();}
                } finally {org.springframework.security.core.context.SecurityContextHolder.clearContext();}
            };
            var first=pool.submit(pause);var second=pool.submit(pause);
            try {assertThat(ready.await(5,TimeUnit.SECONDS)).isTrue();} finally {release.countDown();}
            assertThat(List.of(first.get(5,TimeUnit.SECONDS),second.get(5,TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder("2","INVENTORY_PUBLICATION_OWNER_CONFLICT");
        }
        assertThat(auditCount()).isEqualTo(2);assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("PAUSED");
    }
    @Test void auditUsesApplicationActorAndRejectsRequiredPasswordRotation() {
        var id=UUID.randomUUID();
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,password_changed_at,created_at,updated_at) VALUES (?,?,'Fixture actor','unused-fixture-hash',now(),now(),now())",id,"fixture-"+id);
        var previous=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        try {
            var authorities=List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("integrations.manage"));
            for(boolean rotation:new boolean[]{true,false}) {
                var user=new ru.vzljot.platform.identity.AuthenticatedUser(id,UUID.randomUUID(),"fixture-"+id,"Fixture actor",Set.of(),Set.of("integrations.manage"),rotation);
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(user,null,authorities));
                if(rotation) {var before=topology();assertThatThrownBy(()->handoff.handoffFixture(INSTALLATION,0,review())).isInstanceOf(AccessDeniedException.class);assertThat(topology()).isEqualTo(before);}
                else handoff.handoffFixture(INSTALLATION,0,review());
            }
        } finally {org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(previous);}
        assertThat(jdbc.queryForObject("SELECT actor_user_id FROM change_event WHERE entity_type='INVENTORY_OWNERSHIP'",UUID.class)).isEqualTo(id);
        assertThat(jdbc.queryForObject("SELECT metadata::text FROM change_event WHERE entity_type='INVENTORY_OWNERSHIP'",String.class)).doesNotContain("unused-fixture-hash","Fixture actor","fixture-"+id);
    }
}
