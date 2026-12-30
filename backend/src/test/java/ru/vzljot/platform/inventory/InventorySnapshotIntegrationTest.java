package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.vzljot.platform.ControlledClockSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.pilot.PilotSnapshotStore;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false"})
@ActiveProfiles("verification")
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities="integrations.manage")
class InventorySnapshotIntegrationTest extends ControlledClockSchemaTest {
    static final String SCHEMA="snapshot_test_"+UUID.randomUUID().toString().replace("-","");
    @Autowired JdbcTemplate jdbc;
    @Autowired InventoryRefreshService service;
    @Autowired InventoryRefreshState state;
    @Autowired InventorySnapshotPublisher publisher;
    @Autowired InventoryCaptureExecutor captures;
    @Autowired InventoryDiagnosticsRepository diagnostics;
    @Autowired InventoryRepository repository;
    @Autowired InventorySearchService search;
    @MockitoBean Clock clock;
    UUID installation;
    Instant now;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv().getOrDefault("TEST_POSTGRES_USER","vzljot_app"));
        r.add("spring.datasource.password",()->System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD","vzljot_dev_only"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE"); }
    @BeforeEach void setup() {
        jdbc.execute("TRUNCATE outbox_event,change_event,vzljot_installation CASCADE");
        createInstallation();
    }
    void createInstallation() {
        installation=UUID.randomUUID(); now=InventorySnapshotTest.NOW; when(clock.instant()).thenAnswer(i->now);
        jdbc.update("INSERT INTO vzljot_installation(id,installation_code,database_product,created_at,updated_at) VALUES (?,?,'SYNTHETIC_FIXTURE',now(),now())",installation,"FIXTURE-"+installation);
    }
    InventorySnapshot source(int attachment,String name) {
        return new InventorySnapshot(now,now,InventorySnapshotTest.FINGERPRINT,
            List.of(new InventorySnapshot.Address(2,"Building",1),new InventorySnapshot.Address(1,"City",null)),
            List.of(new InventorySnapshot.Node(1,"Node",2,false),new InventorySnapshot.Node(2,"Other node",2,true)),
            List.of(new InventorySnapshot.Device(1,name," Serial 1 ",1,"Fixture type",2,"Modification",LocalDateTime.parse("2026-09-01T12:34:56"),null),InventorySnapshotTest.device(2)),
            attachment==0?List.of():List.of(new InventorySnapshot.Attachment(attachment,1,1)),
            List.of(new InventorySnapshot.Scheme(1,"Scheme",1,1,attachment==0?null:attachment,null,null,false)));
    }
    InventorySnapshotPublisher.Result refresh(int attachment,String name) {
        now=now.plusSeconds(10);
        return service.refreshFixture(installation,()->{
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return source(attachment,name);
        });
    }
    int count(String table) { return jdbc.queryForObject("SELECT count(*) FROM "+table,Integer.class); }
    long generation() { return jdbc.queryForObject("SELECT generation FROM inventory_snapshot_state WHERE installation_id=?",Long.class,installation); }
    @Test void registeredTimerHonorsDurableRetryRecoveryAndFencesChangedOwnershipEpoch() {
        // Initialize FULL fixture ownership before registration without source capture.
        state.beginDueAtEpoch(installation,true,null).ifPresent(a->state.failed(a,"INVENTORY_REFRESH_FAILED"));
        now=now.plusSeconds(15);
        var broken=new AtomicBoolean();
        var target=new InventoryFixtureScheduler.Target(installation,0,()->{
            if(broken.get()) throw new IllegalStateException("private source detail");
            return source(1,"Timer device");
        });
        var timer=new InventoryFixtureScheduler(service,state,()->List.of(target));
        try {
            timer.tickFixture(0);assertThat(generation()).isEqualTo(1);
            int events=count("change_event");
            timer.tickFixture(0);assertThat(generation()).isEqualTo(1);
            now=now.plusSeconds(60);broken.set(true);timer.tickFixture(0);
            assertThat(generation()).isEqualTo(1);assertThat(count("change_event")).isEqualTo(events);
            assertThat(service.runtimeFixture(installation).failed()).isEqualTo(2);
            broken.set(false);timer.tickFixture(0);assertThat(generation()).isEqualTo(1);
            now=now.plusSeconds(15);timer.tickFixture(0);assertThat(generation()).isEqualTo(2);
            var runtime=service.runtimeFixture(installation);
            jdbc.update("UPDATE inventory_publication_owner SET epoch=epoch+1 WHERE installation_id=?",installation);
            now=now.plusSeconds(60);timer.tickFixture(0);
            assertThat(service.runtimeFixture(installation)).isEqualTo(runtime);
            assertThat(generation()).isEqualTo(2);assertThat(count("change_event")).isEqualTo(events);
        } finally {timer.close();}
    }
    @Test void publishesCompleteSnapshotWithStableIdsCanonicalHashesAndNoUnchangedHistory() {
        var first=refresh(1,"Device"); int events=count("change_event");
        assertThat(first.generation()).isEqualTo(1);assertThat(events).isEqualTo(8);assertThat(count("outbox_event")).isEqualTo(events);
        assertThat(jdbc.queryForObject("SELECT canonical_full_path FROM vz_address_ref WHERE id=?",String.class,InventorySnapshotPublisher.id(installation,"address",2))).isEqualTo("City / Building");
        assertThat(jdbc.queryForObject("SELECT normalized_serial FROM vz_device_ref WHERE id=?",String.class,InventorySnapshotPublisher.id(installation,"device",1))).isEqualTo("SERIAL1");
        assertThat(jdbc.queryForObject("SELECT source_payload->>'lastVerification' FROM vz_device_ref WHERE id=?",String.class,InventorySnapshotPublisher.id(installation,"device",1))).contains("12:34:56");
        var second=refresh(1,"Device");
        assertThat(second.contentHash()).isEqualTo(first.contentHash());assertThat(generation()).isEqualTo(2);
        assertThat(count("change_event")).isEqualTo(events);assertThat(count("device_attachment_interval")).isEqualTo(1);
        assertThat(count("uute_binding")).isZero();
    }
    private List<Map<String,Object>> revisionSnapshot() {
        List<Map<String,Object>> rows=new ArrayList<>();
        for (String table : List.of("vz_address_ref","vz_node_ref","vz_device_ref","vz_node_equip_ref","vz_measure_scheme_ref")) {
            rows.addAll(jdbc.queryForList("SELECT '" + table + "' AS tbl,id::text,xmin::text AS x FROM " + table + " WHERE installation_id=? ORDER BY id",installation));
        }
        return rows;
    }
    @Test void identicalFullSnapshotPerformsNoRowWritesAndAdvancesGenerationAndEvidence() {
        refresh(1,"Device");
        var command=verifiedReassignment(1);
        var before=revisionSnapshot();
        assertThat(before).hasSize(8);
        int history=count("change_event");
        int outbox=count("outbox_event");
        int intervals=count("device_attachment_interval");
        var second=refresh(1,"Device");
        assertThat(revisionSnapshot()).isEqualTo(before);
        assertThat(generation()).isEqualTo(2);
        assertThat(service.runtimeFixture(installation).succeeded()).isEqualTo(2);
        assertThat(count("change_event")).isEqualTo(history);
        assertThat(count("outbox_event")).isEqualTo(outbox);
        assertThat(count("device_attachment_interval")).isEqualTo(intervals);
        assertThat(jdbc.queryForObject("SELECT last_success_at FROM inventory_snapshot_state WHERE installation_id=?",Timestamp.class,installation))
            .isEqualTo(Timestamp.from(second.observedAt()));
        var pub=publication(command);
        assertThat(pub.get("state")).isEqualTo("PUBLISHED");
        assertThat(((Number)pub.get("snapshot_generation")).longValue()).isEqualTo(2);
    }
    @Test void replacementAttachmentKeepsOriginalRetiredWithCorrectObservationTimes() {
        refresh(1,"Device");
        var unchanged=refresh(1,"Device");
        jdbc.update("UPDATE inventory_publication_owner SET epoch=epoch+1 WHERE installation_id=?",installation);
        var replacement=refresh(2,"Device");
        var original=InventorySnapshotPublisher.id(installation,"attachment",1);
        assertThat(jdbc.queryForObject("SELECT active FROM vz_node_equip_ref WHERE id=?",Boolean.class,original)).isFalse();
        Timestamp lastSeen=jdbc.queryForObject("SELECT last_seen_at FROM vz_node_equip_ref WHERE id=?",Timestamp.class,original);
        assertThat(lastSeen).isEqualTo(Timestamp.from(unchanged.observedAt()));
        Timestamp observed=jdbc.queryForObject("SELECT observed_at FROM vz_node_equip_ref WHERE id=?",Timestamp.class,original);
        assertThat(observed).isEqualTo(Timestamp.from(replacement.observedAt()));
        Timestamp observedAfter=jdbc.queryForObject("""
            SELECT observed_after FROM change_event WHERE entity_id=? AND event_type='SOURCE_NO_LONGER_OBSERVED'
            """,Timestamp.class,original);
        assertThat(observedAfter).isEqualTo(Timestamp.from(unchanged.observedAt()));
    }
    @Test
    @WithMockUser(authorities={"integrations.manage","inventory.read"})
    void identicalRefreshAdvancesPublicObservationTimesForActiveEntries() {
        var first=refresh(1,"Device");
        var node=InventorySnapshotPublisher.id(installation,"node",1);
        var binding=UUID.randomUUID();
        jdbc.update("""
            INSERT INTO uute_binding(id,node_id,review_state,mapping_source,created_at,updated_at)
            VALUES (?,?,'REVIEWED','TEST',?,?)
            """,binding,node,Timestamp.from(first.observedAt()),Timestamp.from(first.observedAt()));
        var second=refresh(1,"Device");
        var expected=second.observedAt();
        assertThat(repository.address(InventorySnapshotPublisher.id(installation,"address",1)).orElseThrow().observedAt()).isEqualTo(expected);
        assertThat(repository.node(node).orElseThrow().observedAt()).isEqualTo(expected);
        assertThat(repository.device(InventorySnapshotPublisher.id(installation,"device",1)).orElseThrow().observedAt()).isEqualTo(expected);
        assertThat(repository.locationsForDevice(InventorySnapshotPublisher.id(installation,"device",1)))
            .singleElement().satisfies(location->assertThat(location.observedAt()).isEqualTo(expected));
        var expectedMatches=Map.of("ADDRESS",InventorySnapshotPublisher.id(installation,"address",1),
                "UUTE",binding,"DEVICE",InventorySnapshotPublisher.id(installation,"device",1));
        for(var group:search.search("1",10).groups()) {
            if(expectedMatches.containsKey(group.kind()))
                assertThat(group.items()).filteredOn(match->match.id().equals(expectedMatches.get(group.kind())))
                    .singleElement().satisfies(match->assertThat(match.observedAt()).isEqualTo(expected));
        }
    }
    @Test void preservesDisappearedAndReobservedEntitiesAndRetiredAttachmentIds() {
        refresh(1,"Device"); var replacement=refresh(2,"Device");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vz_node_equip_ref WHERE installation_id=?",Integer.class,installation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT active FROM vz_node_equip_ref WHERE id=?",Boolean.class,InventorySnapshotPublisher.id(installation,"attachment",1))).isFalse();
        assertThat(count("device_attachment_interval")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM device_attachment_interval WHERE valid_to IS NOT NULL AND closing_event_id IS NOT NULL AND valid_from IS NULL AND precision='POLLING_DETECTED'",Integer.class)).isEqualTo(1);
        refresh(0,"Device"); refresh(2,"Device");
        assertThat(count("device_attachment_interval")).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_type='NODE_EQUIP' AND event_type='SOURCE_REOBSERVED' AND actor_user_id IS NULL AND precision='OBSERVATION_ONLY'",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT content_hash FROM inventory_snapshot_state WHERE installation_id=?",String.class,installation)).isEqualTo(replacement.contentHash());
        now=now.plusSeconds(10);
        service.refreshFixture(installation,()->new InventorySnapshot(now,now,InventorySnapshotTest.FINGERPRINT,List.of(),List.of(),List.of(),List.of(),List.of()));
        assertThat(jdbc.queryForObject("SELECT active FROM vz_device_ref WHERE id=?",Boolean.class,InventorySnapshotPublisher.id(installation,"device",1))).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM device_attachment_interval WHERE valid_to IS NULL AND device_id=?",Integer.class,InventorySnapshotPublisher.id(installation,"device",1))).isZero();
        assertThat(count("uute_binding")).isZero();
    }
    @Test void failedOutboxRollsBackReferencesHistoryIntervalsAndPointerButKeepsFailureStatus() {
        refresh(1,"Original"); int events=count("change_event"),intervals=count("device_attachment_interval");
        jdbc.execute("CREATE FUNCTION reject_snapshot_outbox() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture failure'; END $$");
        jdbc.execute("CREATE TRIGGER reject_snapshot_outbox BEFORE INSERT ON outbox_event FOR EACH ROW EXECUTE FUNCTION reject_snapshot_outbox()");
        try { assertThatThrownBy(()->refresh(2,"Changed")).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_REFRESH_FAILED")); }
        finally { jdbc.execute("DROP TRIGGER reject_snapshot_outbox ON outbox_event");jdbc.execute("DROP FUNCTION reject_snapshot_outbox()"); }
        assertThat(generation()).isEqualTo(1);assertThat(count("change_event")).isEqualTo(events);assertThat(count("device_attachment_interval")).isEqualTo(intervals);
        assertThat(jdbc.queryForObject("SELECT name FROM vz_device_ref WHERE id=?",String.class,InventorySnapshotPublisher.id(installation,"device",1))).isEqualTo("Original");
        assertThat(jdbc.queryForObject("SELECT last_error FROM inventory_snapshot_state WHERE installation_id=?",String.class,installation)).isEqualTo("INVENTORY_REFRESH_FAILED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vz_node_equip_ref WHERE installation_id=?",Integer.class,installation)).isEqualTo(1);
    }
    @Test void reassignmentPublicationRequiresAFreshExactCaptureAndRollsBackWithTheSnapshot() {
        refresh(1,"Device");
        now=now.plusSeconds(1);
        var olderCapture=state.begin(installation);
        var captureStartedAt=now;
        now=now.plusSeconds(1);
        var command=verifiedReassignment(2);
        now=now.plusSeconds(1);
        var matching=source(2,"Device");
        publisher.publish(olderCapture,new InventorySnapshot(captureStartedAt,now,matching.schemaFingerprint(),
            matching.addresses(),matching.nodes(),matching.devices(),matching.attachments(),matching.schemes()));
        assertThat(publication(command).get("state")).isEqualTo("PENDING");

        now=now.plusSeconds(10);
        var disagreement=service.refreshFixture(installation,()->{
            var snapshot=source(2,"Device");
            return new InventorySnapshot(now,now,snapshot.schemaFingerprint(),snapshot.addresses(),snapshot.nodes(),
                snapshot.devices(),List.of(new InventorySnapshot.Attachment(2,1,1),
                    new InventorySnapshot.Attachment(3,2,1)),snapshot.schemes());
        });
        var mismatch=publication(command);
        assertThat(mismatch.get("state")).isEqualTo("DIFFERENT");
        assertThat(mismatch.get("snapshot_generation")).isEqualTo(disagreement.generation());

        jdbc.execute("CREATE FUNCTION reject_reassignment_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture failure'; END $$");
        jdbc.execute("CREATE TRIGGER reject_reassignment_snapshot BEFORE UPDATE OF generation ON inventory_snapshot_state "
            + "FOR EACH ROW EXECUTE FUNCTION reject_reassignment_snapshot()");
        try {
            assertThatThrownBy(()->refresh(2,"Device")).isInstanceOfSatisfying(ApiException.class,
                error->assertThat(error.code()).isEqualTo("INVENTORY_REFRESH_FAILED"));
        } finally {
            jdbc.execute("DROP TRIGGER reject_reassignment_snapshot ON inventory_snapshot_state");
            jdbc.execute("DROP FUNCTION reject_reassignment_snapshot()");
        }
        assertThat(generation()).isEqualTo(disagreement.generation());
        assertThat(publication(command)).isEqualTo(mismatch);
        assertThat(jdbc.queryForList("""
            SELECT source_node_equip_id FROM device_attachment_interval WHERE valid_to IS NULL ORDER BY source_node_equip_id
            """,Integer.class)).containsExactly(2,3);

        now=now.plusSeconds(15);
        var published=refresh(2,"Device");
        var evidence=publication(command);
        assertThat(evidence.get("state")).isEqualTo("PUBLISHED");
        assertThat(evidence.get("snapshot_generation")).isEqualTo(published.generation());
        assertThat(evidence.get("observed_at")).isEqualTo(Timestamp.from(published.observedAt()));
        assertThat(jdbc.queryForList("SELECT source_node_equip_id FROM device_attachment_interval WHERE valid_to IS NULL",Integer.class))
            .containsExactly(2);
        refresh(4,"Device");
        assertThat(publication(command)).isEqualTo(evidence);
    }

    private UUID verifiedReassignment(int link) {
        var command=UUID.randomUUID();
        var owner=UUID.randomUUID();
        var event=UUID.randomUUID();
        var device=InventorySnapshotPublisher.id(installation,"device",1);
        var verified=Timestamp.from(now);
        var confirmed=Timestamp.from(now.minusSeconds(3));
        jdbc.update("""
            INSERT INTO app_user(id,username,display_name,password_hash,password_changed_at,created_at,updated_at)
            VALUES (?,?,?,?,?,?,?)
            """,owner,owner.toString(),"Publication fixture","unused test hash",confirmed,confirmed,confirmed);
        jdbc.update("""
            INSERT INTO device_reassignment_command
                (id,owner_id,device_id,request_key,request_sha256,plan_sha256,contract_sha256,plan_json,reauthenticated_at,confirmed_at)
            VALUES (?,?,?,'publication-fixture',repeat('a',64),repeat('b',64),repeat('c',64),'{"version":1}',?,?)
            """,command,owner,device,confirmed,confirmed);
        jdbc.update("""
            UPDATE device_reassignment_command SET state='EXECUTING',attempt_id=?,started_at=?,lease_until=? WHERE id=?
            """,UUID.randomUUID(),confirmed,Timestamp.from(now.plusSeconds(30)),command);
        jdbc.update("""
            INSERT INTO change_event(id,entity_type,entity_id,event_type,source,actor_user_id,occurred_at,precision,observed_at)
            VALUES (?,'DEVICE',?,'DEVICE_REASSIGNED','APPLICATION',?,?,'EXACT',?)
            """,event,device,owner,verified,verified);
        jdbc.update("""
            UPDATE device_reassignment_command SET state='SUCCEEDED',outcome='APPLIED',finished_at=?,
                evidence_sha256=repeat('d',64),change_event_id=? WHERE id=?
            """,verified,event,command);
        jdbc.update("""
            INSERT INTO device_reassignment_publication
                (command_id,change_event_id,installation_id,source_device_id,source_node_id,source_link_id,verified_at)
            VALUES (?,?,?,1,1,?,?)
            """,command,event,installation,link,verified);
        return command;
    }

    private Map<String,Object> publication(UUID command) {
        return jdbc.queryForMap("""
            SELECT state,snapshot_generation,observed_at FROM device_reassignment_publication WHERE command_id=?
            """,command);
    }

    @Test void sourceFailureRetainsLastGoodSnapshotAndRecoversWithoutDuplicateEvents() {
        var first=refresh(1,"Original");int events=count("change_event");
        assertThatThrownBy(()->service.refreshFixture(installation,()->{throw new IllegalStateException("private source value");}))
                .isInstanceOf(ApiException.class).hasMessageNotContaining("private");
        assertThat(generation()).isEqualTo(1);
        now=now.plusSeconds(5); // The recovery refresh advances ten more seconds to the durable retry boundary.
        assertThat(refresh(1,"Original").contentHash()).isEqualTo(first.contentHash());
        assertThat(count("change_event")).isEqualTo(events);
        assertThat(jdbc.queryForObject("SELECT last_error FROM inventory_snapshot_state WHERE installation_id=?",String.class,installation)).isNull();
    }
    @Test void staleAttemptCannotOverwriteNewerPublicationOrFailure() {
        var old=state.begin(installation);var current=state.begin(installation);
        publisher.publish(current,source(1,"Current"));int events=count("change_event");
        assertThatThrownBy(()->publisher.publish(old,source(2,"Stale"))).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_REFRESH_SUPERSEDED"));
        state.failed(old,"INVENTORY_REFRESH_FAILED");
        assertThat(generation()).isEqualTo(1);assertThat(count("change_event")).isEqualTo(events);
        assertThat(jdbc.queryForObject("SELECT last_error FROM inventory_snapshot_state WHERE installation_id=?",String.class,installation)).isNull();
    }
    @Test void installationGuardRejectsPilotRealAndUnknownSourcesBeforeCapture() {
        var invoked=new AtomicBoolean(false);
        for(var id:List.of(PilotSnapshotStore.INSTALLATION,UUID.randomUUID()))
            assertThatThrownBy(()->service.refreshFixture(id,()->{invoked.set(true);return source(1,"Blocked");})).isInstanceOf(ApiException.class);
        jdbc.update("UPDATE vzljot_installation SET database_product='Microsoft SQL Server' WHERE id=?",installation);
        assertThatThrownBy(()->service.refreshFixture(installation,()->{invoked.set(true);return source(1,"Blocked");})).isInstanceOf(ApiException.class);
        assertThat(invoked).isFalse();assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_snapshot_state WHERE installation_id=?",Integer.class,installation)).isZero();
    }
    @Test @WithMockUser(authorities="inventory.read") void unauthorizedCallerCannotStartCapture() {
        var invoked=new AtomicBoolean(false);
        assertThatThrownBy(()->service.refreshFixture(installation,()->{invoked.set(true);return source(1,"Blocked");})).isInstanceOf(AccessDeniedException.class);
        assertThat(invoked).isFalse();
    }
    @Test void multipleAttachmentsArePreservedAndAnotherInstallationIsUntouched() {
        var other=installation;refresh(1,"Other installation");
        createInstallation();now=now.plusSeconds(10);
        service.refreshFixture(installation,()->{
            var s=source(1,"Multiple");
            return new InventorySnapshot(now,now,s.schemaFingerprint(),s.addresses(),s.nodes(),s.devices(),
                List.of(new InventorySnapshot.Attachment(1,1,1),new InventorySnapshot.Attachment(2,2,1)),s.schemes());
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vz_node_equip_ref WHERE installation_id=? AND active",Integer.class,installation)).isEqualTo(2);
        refresh(0,"No attachments");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vz_node_equip_ref WHERE installation_id=? AND active",Integer.class,other)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM device_attachment_interval i JOIN vz_device_ref d ON d.id=i.device_id WHERE d.installation_id=? AND i.valid_to IS NULL",Integer.class,other)).isEqualTo(1);
    }
    @Test void preservesRawLocalTimeChangesWithoutInventingUtcOrSourceActor() {
        var first=refresh(1,"Device");now=now.plusSeconds(10);
        var second=service.refreshFixture(installation,()->{
            var s=source(1,"Device");var d=s.devices().getFirst();
            var changed=new InventorySnapshot.Device(d.id(),d.name(),d.serial(),d.typeId(),d.typeName(),d.modificationId(),
                    d.modificationName(),d.lastVerification().plusHours(1),d.nextVerification());
            return new InventorySnapshot(now,now,s.schemaFingerprint(),s.addresses(),s.nodes(),List.of(changed,s.devices().get(1)),s.attachments(),s.schemes());
        });
        assertThat(second.contentHash()).isNotEqualTo(first.contentHash());
        var event=jdbc.queryForMap("SELECT actor_user_id,precision,observed_after,after_values->'values'->>'lastVerification' raw_time FROM change_event WHERE entity_type='DEVICE' AND event_type='SOURCE_CHANGED'");
        assertThat(event.get("actor_user_id")).isNull();assertThat(event.get("precision")).isEqualTo("OBSERVATION_ONLY");
        assertThat(event.get("raw_time")).asString().contains("13:34:56");
        assertThat(((java.sql.Timestamp)event.get("observed_after")).toInstant()).isEqualTo(first.observedAt());
    }
    @Test void captureOutsideAttemptWindowCannotReplaceLastGoodSnapshot() {
        refresh(1,"Original");
        assertThatThrownBy(()->service.refreshFixture(installation,()->{
            var s=source(2,"Changed");return new InventorySnapshot(now.minusSeconds(1),now,s.schemaFingerprint(),s.addresses(),s.nodes(),s.devices(),s.attachments(),s.schemes());
        })).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_CAPTURE_TIME_INVALID"));
        assertThat(generation()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vz_node_equip_ref WHERE installation_id=?",Integer.class,installation)).isEqualTo(1);
    }
    @Test void automaticSchedulersStopBeforeManualTicks(
            @Autowired List<org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler> schedulers) {
        assertThat(schedulers).isNotEmpty().allSatisfy(scheduler ->
            assertThat(scheduler.getScheduledThreadPoolExecutor().isTerminated()).isTrue());
    }

    @Test void scheduledTicksRespectDurableCadenceAndRestartKeepsCountersAndDuration() {
        assertThat(service.runtimeFixture(installation)).isNull();
        assertThat(service.refreshDueFixture(installation,()->{now=now.plusSeconds(3);return source(1,"Original");})).isPresent();
        var first=service.runtimeFixture(installation);
        assertThat(first.started()).isEqualTo(1);assertThat(first.succeeded()).isEqualTo(1);
        assertThat(first.lastDurationMs()).isEqualTo(3000);assertThat(first.leaseUntil()).isNull();
        now=now.plusSeconds(59);
        var restarted=new InventoryRefreshService(state,publisher,captures);
        assertThat(restarted.runtimeFixture(installation)).isEqualTo(first);
        assertThat(restarted.refreshDueFixture(installation,()->{throw new AssertionError("Not due");})).isEmpty();
        now=now.plusSeconds(1);
        assertThat(restarted.refreshDueFixture(installation,()->source(1,"Original"))).isPresent();
        assertThat(service.runtimeFixture(installation).succeeded()).isEqualTo(2);
        assertThat(count("inventory_refresh_runtime")).isEqualTo(1);
    }
    @Test void failuresBackOffAtFifteenThirtyAndSixtySecondsAndManualRefreshCannotBypassRetry() {
        var initial=refresh(1,"Original");var success=service.statusFixture(installation).lastSuccessAt();
        now=now.plusSeconds(60);
        for(int n=1;n<=4;n++) {
            assertThatThrownBy(()->service.refreshDueFixture(installation,()->{throw new IllegalStateException("private password and device");}))
                .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_REFRESH_FAILED"));
            var runtime=service.runtimeFixture(installation);
            long delay=n==1?15:n==2?30:60;
            assertThat(runtime.consecutiveFailures()).isEqualTo(n);assertThat(runtime.failed()).isEqualTo(n);
            assertThat(runtime.nextAttemptAt()).isEqualTo(now.plusSeconds(delay));
            assertThat(service.statusFixture(installation).lastSuccessAt()).isEqualTo(success);
            assertThatThrownBy(()->service.refreshFixture(installation,()->{throw new AssertionError("Retry not due");}))
                .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_REFRESH_DEFERRED"));
            now=now.plusSeconds(delay-1);
            assertThat(service.refreshDueFixture(installation,()->{throw new AssertionError("Retry not due");})).isEmpty();
            now=now.plusSeconds(1);
        }
        var result=service.refreshDueFixture(installation,()->source(1,"Original")).orElseThrow();
        assertThat(result.contentHash()).isEqualTo(initial.contentHash());
        var runtime=service.runtimeFixture(installation);
        assertThat(runtime.consecutiveFailures()).isZero();assertThat(runtime.failed()).isEqualTo(4);
        assertThat(runtime.succeeded()).isEqualTo(2);assertThat(runtime.started()).isEqualTo(6);
    }
    @Test void concurrentWorkersClaimOnlyOneLeaseAndDoNotHoldCaptureTransaction() throws Exception {
        var start=new java.util.concurrent.CountDownLatch(1);
        try(var workers=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var a=workers.submit(()->{start.await();return state.beginDue(installation,true);});
            var b=workers.submit(()->{start.await();return state.beginDue(installation,true);});
            start.countDown();
            var results=List.of(a.get(10,java.util.concurrent.TimeUnit.SECONDS),b.get(10,java.util.concurrent.TimeUnit.SECONDS));
            assertThat(results.stream().filter(Optional::isPresent).count()).isEqualTo(1);
            var attempt=results.stream().flatMap(Optional::stream).findFirst().orElseThrow();
            assertThatThrownBy(()->service.refreshFixture(installation,()->{throw new AssertionError("Already leased");}))
                .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_REFRESH_DEFERRED"));
            publisher.publish(attempt,source(1,"Original"));
            assertThat(service.runtimeFixture(installation).started()).isEqualTo(1);
        }
    }
    @Test void crashedWorkerExpiresOnceKeepsLastSuccessAndRetriesOnALaterTick() {
        var original=refresh(1,"Original");var success=service.statusFixture(installation).lastSuccessAt();
        now=now.plusSeconds(60);var abandoned=state.beginDue(installation,true).orElseThrow();
        now=now.plusSeconds(119);
        assertThat(service.refreshDueFixture(installation,()->{throw new AssertionError("Still leased");})).isEmpty();
        now=now.plusSeconds(1);
        assertThat(service.refreshDueFixture(installation,()->{throw new AssertionError("Recovery records failure first");})).isEmpty();
        var runtime=service.runtimeFixture(installation);
        assertThat(runtime.expired()).isEqualTo(1);assertThat(runtime.failed()).isEqualTo(1);
        assertThat(runtime.consecutiveFailures()).isEqualTo(1);assertThat(runtime.lastDurationMs()).isEqualTo(120000);
        assertThat(service.statusFixture(installation).reasonCode()).isEqualTo("INVENTORY_REFRESH_LEASE_EXPIRED");
        assertThat(service.statusFixture(installation).lastSuccessAt()).isEqualTo(success);
        state.failed(abandoned,"INVENTORY_REFRESH_FAILED");
        assertThat(service.runtimeFixture(installation)).isEqualTo(runtime);
        assertThatThrownBy(()->publisher.publish(abandoned,source(2,"Too late"))).isInstanceOf(ApiException.class);
        now=now.plusSeconds(15);
        assertThat(service.refreshDueFixture(installation,()->source(1,"Original")).orElseThrow().contentHash()).isEqualTo(original.contentHash());
        assertThat(service.runtimeFixture(installation).expired()).isEqualTo(1);
    }
    @Test void expiredCaptureCannotPublishEvenBeforeRecoveryTick() {
        refresh(1,"Original");var attempt=state.begin(installation);now=now.plusSeconds(120);
        assertThatThrownBy(()->publisher.publish(attempt,source(2,"Too late")))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_REFRESH_LEASE_EXPIRED"));
        assertThat(generation()).isEqualTo(1);assertThat(service.runtimeFixture(installation).succeeded()).isEqualTo(1);
    }
    @Test void publicationThatRunsPastLeaseRollsBackDomainAndSuccessAccountingTogether() {
        refresh(1,"Original");int events=count("change_event");
        assertThatThrownBy(()->service.refreshFixture(installation,()->{
            var snapshot=source(2,"Changed");
            // Initial lease check and capture-time check pass; final publication check expires.
            when(clock.instant()).thenReturn(now,now,now.plusSeconds(120));
            return snapshot;
        })).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_REFRESH_LEASE_EXPIRED"));
        now=now.plusSeconds(120);when(clock.instant()).thenAnswer(i->now);
        assertThat(generation()).isEqualTo(1);assertThat(count("change_event")).isEqualTo(events);
        assertThat(count("device_attachment_interval")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT name FROM vz_device_ref WHERE id=?",String.class,InventorySnapshotPublisher.id(installation,"device",1))).isEqualTo("Original");
        var runtime=service.runtimeFixture(installation);
        assertThat(runtime.succeeded()).isEqualTo(1);assertThat(runtime.failed()).isEqualTo(1);assertThat(runtime.expired()).isEqualTo(1);
    }
    @Test void supersededAndObsoleteEpochFailuresCannotAlterNewRuntimeOrPublication() {
        var old=state.begin(installation);var current=state.begin(installation);
        assertThat(service.runtimeFixture(installation).superseded()).isEqualTo(1);
        state.failed(old,"INVENTORY_REFRESH_FAILED");
        assertThat(service.runtimeFixture(installation).failed()).isZero();
        jdbc.update("UPDATE inventory_publication_owner SET epoch=epoch+1 WHERE installation_id=?",installation);
        var replacement=state.beginDue(installation,true).orElseThrow();
        state.failed(current,"INVENTORY_REFRESH_FAILED");
        publisher.publish(replacement,source(1,"Current"));
        var runtime=service.runtimeFixture(installation);
        assertThat(runtime.ownerEpoch()).isEqualTo(1);assertThat(runtime.superseded()).isEqualTo(2);
        assertThat(runtime.failed()).isZero();assertThat(runtime.succeeded()).isEqualTo(1);
    }
    @Test void backwardClockCannotRenewALeaseOrChangeDurableCounters() {
        refresh(1,"Original");var before=service.runtimeFixture(installation);now=now.minusSeconds(1);
        assertThatThrownBy(()->service.refreshDueFixture(installation,()->{throw new AssertionError("Invalid clock");}))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_CAPTURE_TIME_INVALID"));
        assertThat(service.runtimeFixture(installation)).isEqualTo(before);
    }
    @Test @WithMockUser(authorities="inventory.read") void runtimeAndScheduledCoordinatorRequireIntegrationPermission() {
        assertThatThrownBy(()->service.runtimeFixture(installation)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->service.refreshDueFixture(installation,()->{throw new AssertionError("Not authorized");})).isInstanceOf(AccessDeniedException.class);
        assertThat(count("inventory_refresh_runtime")).isZero();
    }
    @Test void runtimeAndScheduledCoordinatorRefuseRealSourcesWithoutAttemptMutation() {
        jdbc.update("UPDATE vzljot_installation SET database_product='Microsoft SQL Server' WHERE id=?",installation);
        assertThatThrownBy(()->service.runtimeFixture(installation)).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->service.refreshDueFixture(installation,()->{throw new AssertionError("Not reviewed");})).isInstanceOf(ApiException.class);
        assertThat(count("inventory_refresh_runtime")).isZero();assertThat(count("inventory_snapshot_state")).isZero();
    }
    @Test void productionDiagnosticsReadDurableCountersAndCannotTreatNewAttemptsAsFreshPublication() {
        refresh(1,"Original");
        assertThat(diagnostics.collect(now)).containsEntry("fresh",1.0).containsEntry("attempts_succeeded",1.0).containsEntry("snapshot_age",0.0);
        now=now.plusSeconds(180);state.begin(installation);
        assertThat(diagnostics.collect(now)).containsEntry("stale",1.0).containsEntry("fresh",0.0)
            .containsEntry("leased",1.0).containsEntry("attempts_started",2.0).containsEntry("snapshot_age",180.0);
        now=now.plusSeconds(120);
        assertThat(diagnostics.collect(now)).containsEntry("lease_expired",1.0).containsEntry("leased",0.0).containsEntry("snapshot_age",300.0);
        assertThat(service.refreshDueFixture(installation,()->{throw new AssertionError("Recover abandoned lease first");})).isEmpty();
        assertThat(diagnostics.collect(now)).containsEntry("failed",1.0).containsEntry("attempts_failed",1.0)
            .containsEntry("attempts_expired",1.0).containsEntry("consecutive_failures",1.0).containsEntry("snapshot_age",300.0);
        var restarted=new InventoryDiagnosticsRepository(jdbc);
        assertThat(restarted.collect(now)).isEqualTo(diagnostics.collect(now));
    }
    @Test void productionDiagnosticsDistinguishNoScopeMissingPublicationWrongOwnershipAndEpoch() {
        var empty=diagnostics.collect(now);
        assertThat(empty).containsEntry("monitored",0.0).containsEntry("full_owners",0.0);
        assertThat(empty.get("snapshot_age")).isNaN();
        jdbc.update("INSERT INTO inventory_publication_owner(installation_id,owner,updated_at) VALUES (?,'FULL',now())",installation);
        assertThat(diagnostics.collect(now)).containsEntry("monitored",1.0).containsEntry("never_refreshed",1.0).containsEntry("runtime_missing",1.0);
        refresh(1,"Original");
        jdbc.update("UPDATE inventory_publication_owner SET epoch=epoch+1 WHERE installation_id=?",installation);
        var mismatch=diagnostics.collect(now);
        assertThat(mismatch).containsEntry("epoch_mismatch",1.0).containsEntry("runtime_epoch_mismatch",1.0).containsEntry("leased",0.0);
        assertThat(mismatch.get("snapshot_age")).isNaN();
        jdbc.update("UPDATE inventory_publication_owner SET owner='PILOT' WHERE installation_id=?",installation);
        assertThat(diagnostics.collect(now)).containsEntry("owner_conflict",1.0).containsEntry("full_owners",0.0);
        assertThat(count("inventory_refresh_runtime")).isEqualTo(1); // Diagnostics never repairs or mutates state.
    }
    @Test void productionDiagnosticsRejectInvalidSnapshotAndClockEvidenceWithoutSelectingSourceValues() {
        refresh(1,"private device name");
        jdbc.update("UPDATE inventory_snapshot_state SET content_hash='invalid' WHERE installation_id=?",installation);
        assertThat(diagnostics.collect(now)).containsEntry("snapshot_invalid",1.0).containsEntry("fresh",0.0);
        jdbc.update("UPDATE inventory_snapshot_state SET last_success_at=? WHERE installation_id=?",java.sql.Timestamp.from(now.plusSeconds(31)),installation);
        jdbc.update("UPDATE inventory_refresh_runtime SET started_at=?,completed_at=? WHERE installation_id=?",java.sql.Timestamp.from(now.plusSeconds(31)),java.sql.Timestamp.from(now.plusSeconds(31)),installation);
        var invalid=diagnostics.collect(now);
        assertThat(invalid).containsEntry("clock_invalid",1.0).containsEntry("runtime_clock_invalid",1.0);
        assertThat(invalid.get("snapshot_age")).isNaN();
        assertThat(invalid.toString()).doesNotContain("private device name",installation.toString());
    }
    @Test void timedOutCaptureCannotPublishLaterOrOverlapRetryAndCountersRecover() throws Exception {
        refresh(1,"Original");long originalGeneration=generation();int events=count("change_event");
        var executor=new InventoryCaptureExecutor(Duration.ofMillis(100),1);
        var bounded=new InventoryRefreshService(state,publisher,executor);
        try(var blocked=new InventoryCaptureExecutorTest.StubbornSource(()->
                new InventorySnapshot(now,now,InventorySnapshotTest.FINGERPRINT,List.of(),List.of(),List.of(),List.of(),List.of()))) {
            now=now.plusSeconds(1);
            InventoryCaptureExecutorTest.fails("INVENTORY_CAPTURE_TIMEOUT",()->bounded.refreshFixture(installation,blocked));
            assertThat(generation()).isEqualTo(originalGeneration);assertThat(count("change_event")).isEqualTo(events);
            var failed=service.runtimeFixture(installation);
            assertThat(failed.started()).isEqualTo(2);assertThat(failed.succeeded()).isEqualTo(1);
            assertThat(failed.failed()).isEqualTo(1);assertThat(failed.leaseUntil()).isNull();
            assertThat(service.statusFixture(installation).reasonCode()).isEqualTo("INVENTORY_CAPTURE_TIMEOUT");
            now=now.plusSeconds(15);
            var called=new AtomicBoolean();
            InventoryCaptureExecutorTest.fails("INVENTORY_CAPTURE_BUSY",()->bounded.refreshDueFixture(installation,()->{
                called.set(true);return source(1,"Must not overlap");
            }));
            assertThat(called).isFalse();assertThat(service.runtimeFixture(installation).failed()).isEqualTo(2);
            blocked.close(); // A late empty snapshot must never retire the original topology.
            assertThat(generation()).isEqualTo(originalGeneration);assertThat(count("change_event")).isEqualTo(events);
            assertThat(jdbc.queryForObject("SELECT name FROM vz_device_ref WHERE id=?",String.class,
                InventorySnapshotPublisher.id(installation,"device",1))).isEqualTo("Original");
            now=now.plusSeconds(30);
            assertThat(bounded.refreshDueFixture(installation,()->source(1,"Recovered"))).isPresent();
            var recovered=service.runtimeFixture(installation);
            assertThat(recovered.started()).isEqualTo(4);assertThat(recovered.succeeded()).isEqualTo(2);
            assertThat(recovered.failed()).isEqualTo(2);assertThat(recovered.consecutiveFailures()).isZero();
            assertThat(generation()).isEqualTo(originalGeneration+1);
            assertThat(count("outbox_event")).isEqualTo(count("change_event"));
        } finally { executor.close(); }
    }

}
