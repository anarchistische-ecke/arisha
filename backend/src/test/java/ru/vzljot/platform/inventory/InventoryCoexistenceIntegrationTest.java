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
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.pilot.*;
import ru.vzljot.platform.readings.ReadingsService;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false",
    "app.pilot.enabled=true","app.pilot.device-ids=9401","app.pilot.start=2026-09-20T00:00:00Z","app.pilot.end=2026-09-20T03:00:00Z"})
@ActiveProfiles("verification")
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities={"integrations.manage","readings.read"})
class InventoryCoexistenceIntegrationTest {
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
    @AfterAll void cleanup() { jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE"); }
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
    void activate() { assertThat(handoff.handoffFixture(INSTALLATION,0)).isEqualTo(1);publish("SERIAL"); }
    void publish(String serial) { now=now.plusSeconds(10);service.refreshFixture(INSTALLATION,()->fullSource(serial)); }
    String pointer() { return jdbc.queryForObject("SELECT current_snapshot_version FROM pilot_refresh_status WHERE id=1",String.class); }
    void fails(String code,Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo(code));
    }
    // Compare every stored field, including payload, timestamps and history, before/after reading publication.
    Map<String,String> topology() {
        var result=new TreeMap<String,String>();
        for(var table:List.of("vzljot_installation","inventory_publication_owner","inventory_snapshot_state","vz_address_ref","vz_node_ref","vz_device_ref","vz_node_equip_ref","vz_measure_scheme_ref","change_event","outbox_event","device_attachment_interval"))
            result.put(table,jdbc.queryForObject("SELECT coalesce(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text),'[]'::jsonb)::text FROM "+table+" t",String.class));
        return result;
    }
    @Test void handoffIsExplicitAndReadingRefreshWaitsForFirstFullPublication() {
        var invoked=new AtomicBoolean();
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("OWNERSHIP_PENDING");
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->service.refreshFixture(INSTALLATION,()->{invoked.set(true);return fullSource("SERIAL");}));
        assertThat(invoked).isFalse();
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->handoff.handoffFixture(INSTALLATION,9));
        assertThat(handoff.handoffFixture(INSTALLATION,0)).isEqualTo(1);
        assertThat(service.statusFixture(INSTALLATION).state()).isEqualTo("NEVER_PUBLISHED");
        var before=topology();
        fails("PILOT_INVENTORY_NOT_READY",()->pilot.save(pilotSource("99"),properties));
        assertThat(pointer()).isEqualTo(initialVersion);assertThat(topology()).isEqualTo(before);
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->handoff.handoffFixture(INSTALLATION,1));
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
        jdbc.update("UPDATE inventory_publication_owner SET epoch=epoch+1 WHERE installation_id=?",INSTALLATION);
        fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->publisher.publish(old,fullSource("SERIAL")));
        var current=state.begin(INSTALLATION);state.failed(current,"INVENTORY_REFRESH_FAILED");state.failed(old,"INVENTORY_SNAPSHOT_INVALID");
        assertThat(service.statusFixture(INSTALLATION).reasonCode()).isEqualTo("INVENTORY_REFRESH_FAILED");
        fails("PILOT_INVENTORY_NOT_READY",()->pilot.save(pilotSource("99"),properties));
        now=now.plusSeconds(5); // publish advances another ten seconds to the retry boundary.
        publish("SERIAL");pilot.save(pilotSource("99"),properties);
        assertThat(service.statusFixture(INSTALLATION).ownerEpoch()).isEqualTo(2);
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
        fails("INVENTORY_LIVE_ACTIVATION_PENDING",()->handoff.handoffFixture(INSTALLATION,0));
        fails("INVENTORY_LIVE_ACTIVATION_PENDING",()->handoff.handoffFixture(UUID.randomUUID(),0));
        assertThat(jdbc.queryForObject("SELECT owner FROM inventory_publication_owner WHERE installation_id=?",String.class,INSTALLATION)).isEqualTo("PILOT");
    }
    @Test @WithMockUser(authorities="inventory.read") void handoffAndStatusRequireIntegrationPermission() {
        assertThatThrownBy(()->handoff.handoffFixture(INSTALLATION,0)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->service.statusFixture(INSTALLATION)).isInstanceOf(AccessDeniedException.class);
    }
}
