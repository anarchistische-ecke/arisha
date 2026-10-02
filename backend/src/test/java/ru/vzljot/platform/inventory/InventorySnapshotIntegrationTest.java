package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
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
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.pilot.PilotSnapshotStore;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false"})
@ActiveProfiles("verification")
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities="integrations.manage")
class InventorySnapshotIntegrationTest {
    static final String SCHEMA="snapshot_test_"+UUID.randomUUID().toString().replace("-","");
    @Autowired JdbcTemplate jdbc;
    @Autowired InventoryRefreshService service;
    @Autowired InventoryRefreshState state;
    @Autowired InventorySnapshotPublisher publisher;
    @MockitoBean Clock clock;
    UUID installation;
    Instant now;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv().getOrDefault("TEST_POSTGRES_USER","vzljot_app"));
        r.add("spring.datasource.password",()->System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD","vzljot_dev_only"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @AfterAll void cleanup() { jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE"); }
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
    @Test void sourceFailureRetainsLastGoodSnapshotAndRecoversWithoutDuplicateEvents() {
        var first=refresh(1,"Original");int events=count("change_event");
        assertThatThrownBy(()->service.refreshFixture(installation,()->{throw new IllegalStateException("private source value");}))
                .isInstanceOf(ApiException.class).hasMessageNotContaining("private");
        assertThat(generation()).isEqualTo(1);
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
}
