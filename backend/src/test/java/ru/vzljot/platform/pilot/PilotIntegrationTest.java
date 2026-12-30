package ru.vzljot.platform.pilot;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.integration.IntegrationStatusService;
import ru.vzljot.platform.readings.*;
import static ru.vzljot.platform.readings.ReadingModels.*;
import static ru.vzljot.platform.pilot.PilotSnapshot.*;

@SpringBootTest(properties={"app.vzljot-sql.enabled=true","app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false",
        "app.pilot.enabled=true", "app.pilot.device-ids=9401", "app.pilot.start=2026-09-20T00:00:00Z", "app.pilot.end=2026-09-20T03:00:00Z"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class PilotIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="pilot_test_"+UUID.randomUUID().toString().replace("-", "");
    static final Instant START=Instant.parse("2026-09-20T00:00:00Z");
    @Autowired JdbcTemplate jdbc;
    @Autowired PilotService service;
    @Autowired PilotSnapshotStore store;
    @Autowired PilotProperties properties;
    @Autowired PilotReadingsProvider provider;
    @Autowired ReadingsService readings;
    @Autowired IntegrationStatusService health;
    @Autowired WebApplicationContext context;
    // The enabled source is the local fixture; no external SQL connection may run.
    @MockitoBean ru.vzljot.platform.integration.VzljotSqlConnection sql;
    @MockitoBean PilotGateway gateway;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));
        r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);
        r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE"); }
    static PilotSnapshot snapshot(String value) {
        return new PilotSnapshot(List.of(new Device(9401,"Pilot", "SERIAL", 1,"СПТ940")),
                List.of(new Node(11,"Node A", 21), new Node(12,"Node B",21)),
                List.of(new Address(20,"City",null),new Address(21,"Street",20)),
                List.of(new Attachment(31,11,9401),new Attachment(32,12,9401)),
                List.of(new Reading(9401,1,START,new BigDecimal(value),null),
                        new Reading(9401,3,START.plusSeconds(7200),BigDecimal.ZERO,BigDecimal.TEN)),"f".repeat(64));
    }
    @BeforeEach void reset() { doReturn(snapshot("12.5")).when(gateway).capture(properties); service.refresh(); }
    DeviceSource source(String version) { return new DeviceSource(PilotSnapshotStore.id("device",9401),PilotSnapshotStore.INSTALLATION,9401,"f".repeat(64),version); }
    Query query() { return new Query(PilotSnapshotStore.id("device",9401),START,START.plusSeconds(10800),List.of("t1","t2"),"RAW_HOURLY"); }

    @Test void repeatedRefreshKeepsIdentityAndAllAttachments() {
        int events = jdbc.queryForObject("SELECT count(*) FROM change_event WHERE source='VZLJOT_EXTERNAL' AND entity_id=?", Integer.class, PilotSnapshotStore.id("device",9401));
        var a=service.refresh(); var b=service.refresh();
        assertEquals(a.version(),b.version());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM vz_device_ref WHERE installation_id=?",Integer.class,PilotSnapshotStore.INSTALLATION));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM vz_node_equip_ref WHERE installation_id=? AND active",Integer.class,PilotSnapshotStore.INSTALLATION));
        assertEquals("City / Street",jdbc.queryForObject("SELECT canonical_full_path FROM vz_address_ref WHERE external_address_id=21",String.class));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM uute_binding",Integer.class));
        assertEquals("PILOT",health.status().state());
        assertEquals(events,jdbc.queryForObject("SELECT count(*) FROM change_event WHERE source='VZLJOT_EXTERNAL' AND entity_id=?", Integer.class, PilotSnapshotStore.id("device",9401)));
    }
    @Test void deviceHistoryCapturesSerialAndAttachmentChangesWithUnknownActor() throws Exception {
        var base=snapshot("12.5");
        var changed=new PilotSnapshot(List.of(new Device(9401,"Pilot", "SERIAL-2", 1,"СПТ940")),
                base.nodes(),base.addresses(),List.of(base.attachments().getFirst()),base.readings(),base.schemaFingerprint());
        doReturn(changed).when(gateway).capture(properties);
        int events=jdbc.queryForObject("SELECT count(*) FROM change_event WHERE source='VZLJOT_EXTERNAL' AND entity_id=?",Integer.class,PilotSnapshotStore.id("device",9401));
        service.refresh();
        assertEquals(events+1,jdbc.queryForObject("SELECT count(*) FROM change_event WHERE source='VZLJOT_EXTERNAL' AND entity_id=?",Integer.class,PilotSnapshotStore.id("device",9401)));
        assertEquals(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_id=? AND event_type='SOURCE_CHANGED'",
                Integer.class, PilotSnapshotStore.id("device",9401)), jdbc.queryForObject("""
                SELECT count(*) FROM outbox_event o JOIN change_event e
                    ON (o.payload->>'changeEventId')::uuid=e.id
                WHERE e.entity_id=? AND e.event_type='SOURCE_CHANGED'
                """, Integer.class, PilotSnapshotStore.id("device",9401)));
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String path="/api/v1/devices/"+PilotSnapshotStore.id("device",9401)+"/history";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).with(user("other"))).andExpect(status().isForbidden());
        mvc.perform(get(path).with(user("viewer").authorities(new SimpleGrantedAuthority("inventory.read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].eventType").value("SOURCE_CHANGED"))
                .andExpect(jsonPath("$.items[0].beforeValues.serial").value("SERIAL"))
                .andExpect(jsonPath("$.items[0].afterValues.serial").value("SERIAL-2"))
                .andExpect(jsonPath("$.items[0].beforeValues.attachments.length()").value(2))
                .andExpect(jsonPath("$.items[0].afterValues.attachments.length()").value(1))
                .andExpect(jsonPath("$.items[0].metadata.actorKnown").value(false))
                .andExpect(jsonPath("$.precision").value("OBSERVATION_ONLY"));
        service.refresh();
        assertEquals(events+1,jdbc.queryForObject("SELECT count(*) FROM change_event WHERE source='VZLJOT_EXTERNAL' AND entity_id=?",Integer.class,PilotSnapshotStore.id("device",9401)));
    }
    @Test void rawValuesNullsGapsAndZeroStayDistinctAcrossPages() {
        var metadata=readings.channels(query().deviceId());
        assertEquals("VZLJOT",metadata.source().kind());
        var first=readings.read(query().deviceId(),START,query().end(),query().channels(),"RAW_HOURLY",null,2);
        assertEquals(Quality.UNKNOWN,first.items().getFirst().values().get("t1").quality());
        assertEquals(Quality.NULL_VALUE,first.items().getFirst().values().get("t2").quality());
        assertEquals(Quality.MISSING_TIMESTAMP,first.items().get(1).values().get("t1").quality());
        var second=readings.read(query().deviceId(),START,query().end(),query().channels(),"RAW_HOURLY",first.nextCursor(),2);
        assertEquals(0,BigDecimal.ZERO.compareTo(second.items().getFirst().values().get("t1").value()));
        assertNull(second.nextCursor());
    }
    @Test void failedRefreshPreservesSnapshotAndReportsFailure() {
        var old=service.refresh();
        when(gateway.capture(properties)).thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"VZLJOT_READ_FAILED","Unavailable"));
        assertThrows(ApiException.class,()->service.refresh());
        assertEquals("UNAVAILABLE",health.status().state());
        assertEquals("PILOT_REFRESH_FAILED",health.status().connectors().getFirst().reasonCode());
        assertEquals(3,provider.read(source(old.version()),query(),null,500).size());
        doReturn(snapshot("12.5")).when(gateway).capture(properties); service.refresh();
        assertEquals("PILOT",health.status().state());
    }
    @Test void changedSnapshotInvalidatesCursorButRetainsOldRows() {
        var old=service.refresh();
        var page=readings.read(query().deviceId(),START,query().end(),query().channels(),"RAW_HOURLY",null,1);
        when(gateway.capture(properties)).thenReturn(snapshot("99"));
        var changed=service.refresh(); assertNotEquals(old.version(),changed.version());
        assertThrows(ApiException.class,()->readings.read(query().deviceId(),START,query().end(),query().channels(),"RAW_HOURLY",page.nextCursor(),1));
        assertEquals(new BigDecimal("12.5"),provider.read(source(old.version()),query(),null,1).getFirst().values().get("t1").value());
        assertThrows(ApiException.class,()->readings.exportPage(query(),null,old.version()));
    }
    @Test void publicationFailureRollsBackInventoryAndSnapshotPointer() {
        var previous=service.refresh(); var good=snapshot("12.5");
        int events=jdbc.queryForObject("SELECT count(*) FROM change_event WHERE source='VZLJOT_EXTERNAL' AND entity_id=?",Integer.class,PilotSnapshotStore.id("device",9401));
        int outbox=jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_type='DEVICE' AND aggregate_id=?",Integer.class,PilotSnapshotStore.id("device",9401));
        var broken=new PilotSnapshot(List.of(new Device(9401,"Pilot","ROLLBACK",1,"СПТ940")),good.nodes(),good.addresses(),good.attachments(),
                List.of(good.readings().getFirst(),good.readings().getFirst()),good.schemaFingerprint());
        assertThrows(RuntimeException.class,()->store.save(broken,properties));
        assertEquals(previous.version(),jdbc.queryForObject("SELECT recognized_mapping_version FROM vzljot_installation WHERE id=?",String.class,PilotSnapshotStore.INSTALLATION));
        assertEquals(events,jdbc.queryForObject("SELECT count(*) FROM change_event WHERE source='VZLJOT_EXTERNAL' AND entity_id=?",Integer.class,PilotSnapshotStore.id("device",9401)));
        assertEquals(outbox,jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_type='DEVICE' AND aggregate_id=?",Integer.class,PilotSnapshotStore.id("device",9401)));
    }
    @Test void pilotRangeAndDeviceAllowlistAreEnforced() {
        var saved=service.refresh();
        assertThrows(ApiException.class,()->provider.read(source(saved.version()),new Query(query().deviceId(),START.minusSeconds(3600),query().end(),query().channels(),"RAW_HOURLY"),null,50));
        assertThrows(ApiException.class,()->provider.channels(new DeviceSource(UUID.randomUUID(),PilotSnapshotStore.INSTALLATION,999,"f".repeat(64),saved.version())));
    }
    @Test void refreshRequiresPermissionAndCsrf() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(post("/api/v1/administration/pilot/refresh").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/administration/pilot/refresh").with(csrf()).with(user("viewer"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/administration/pilot/refresh").with(user("admin").authorities(new SimpleGrantedAuthority("integrations.manage")))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/administration/pilot/refresh").with(csrf()).with(user("admin").authorities(new SimpleGrantedAuthority("integrations.manage")))).andExpect(status().isOk()).andExpect(jsonPath("$.devices").value(1));
    }
}
