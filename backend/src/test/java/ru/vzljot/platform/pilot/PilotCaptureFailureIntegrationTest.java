package ru.vzljot.platform.pilot;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.integration.IntegrationStatusService;
import ru.vzljot.platform.readings.ReadingsService;

/** Actual default deadline, transactions and host-monitor SQL; synthetic source only. */
@SpringBootTest(properties={"app.vzljot-sql.enabled=true","app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false",
    "app.pilot.enabled=true","app.pilot.auto-refresh-enabled=false","app.pilot.device-ids=9401",
    "app.pilot.start=2026-09-20T00:00:00Z","app.pilot.end=2026-09-20T03:00:00Z"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PilotCaptureFailureIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="pilot_failure_"+UUID.randomUUID().toString().replace("-", "");
    static final Instant START=Instant.parse("2026-09-20T00:00:00Z");
    @Autowired JdbcTemplate jdbc;
    @Autowired PilotService pilot;
    @Autowired PilotProperties properties;
    @Autowired ReadingsService readings;
    @Autowired IntegrationStatusService health;
    @Autowired MeterRegistry metrics;
    // The enabled source is the local fixture; no external SQL connection may run.
    @MockitoBean ru.vzljot.platform.integration.VzljotSqlConnection sql;
    @MockitoBean PilotGateway gateway;
    String monitorSql;
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));
        r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @BeforeAll void monitorQuery() throws Exception {
        monitorSql=python("from monitor import SOURCE_HEALTH_SQL; print(SOURCE_HEALTH_SQL)","");
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA IF EXISTS "+SCHEMA+" CASCADE");}
    @BeforeEach void baseline() {
        doReturn(PilotIntegrationTest.snapshot("12.5")).when(gateway).capture(properties);pilot.refresh();clearInvocations(gateway);
    }
    String python(String body,String input) throws Exception {
        var tools=Path.of("tools","operations").toAbsolutePath();
        if(!java.nio.file.Files.isDirectory(tools)) tools=Path.of("..","tools","operations").toAbsolutePath();
        assertTrue(java.nio.file.Files.isRegularFile(tools.resolve("monitor.py")));
        var process=new ProcessBuilder("python3","-c","import sys; sys.path.insert(0,sys.argv[1]); "+body,tools.toString())
            .redirectErrorStream(true).start();
        try {
            try(var stream=process.getOutputStream()) {stream.write(input.getBytes(StandardCharsets.UTF_8));}
            assertTrue(process.waitFor(10,TimeUnit.SECONDS));
            var text=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8).strip();
            assertEquals(0,process.exitValue(),text);return text;
        } finally {if(process.isAlive()) {process.destroyForcibly();assertTrue(process.waitFor(5,TimeUnit.SECONDS));}}
    }
    void monitor(boolean failed) throws Exception {
        var raw=jdbc.queryForObject(monitorSql,String.class);
        var result=python("import json; from datetime import datetime, timezone; from monitor import assess_source_health; "+
            "print(json.dumps(assess_source_health(sys.stdin.read(),datetime.now(timezone.utc),True)))",raw);
        assertEquals(failed?"[\"PILOT_REFRESH_FAILED\"]":"[]",result,raw);
    }
    String version() {return jdbc.queryForObject("SELECT current_snapshot_version FROM pilot_refresh_status WHERE id=1",String.class);}
    Map<String,Object> retained() {
        return jdbc.queryForMap("""
            SELECT current_snapshot_version,last_success_at,
              (SELECT count(*) FROM pilot_snapshot) snapshots,
              (SELECT count(*) FROM pilot_reading) readings,
              (SELECT count(*) FROM change_event) events,
              (SELECT count(*) FROM outbox_event) outbox,
              (SELECT md5(row_to_json(d)::text) FROM vz_device_ref d WHERE external_device_id=9401) device_state
            FROM pilot_refresh_status WHERE id=1
            """);
    }
    void previousDataStillReadable() {
        var page=readings.read(PilotSnapshotStore.id("device",9401),START,START.plusSeconds(10800),List.of("t1","t2"),"RAW_HOURLY",null,500);
        assertEquals(3,page.items().size());assertEquals(0,new java.math.BigDecimal("12.5").compareTo(page.items().getFirst().values().get("t1").value()));
    }
    @Test @Timeout(90) void actualSixtySecondDeadlineRetainsDataRefusesReplacementsAndDiscardsLateCapture() throws Exception {
        var before=retained();monitor(false);
        double failures=metrics.find("vzljot.pilot.refresh").tag("outcome","failure").counter()==null?0:
            metrics.get("vzljot.pilot.refresh").tag("outcome","failure").counter().count();
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var sourceWorker=new AtomicReference<Thread>();
        doAnswer(call->{
            sourceWorker.set(Thread.currentThread());entered.countDown();
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            while(release.getCount()!=0) try {release.await();} catch(InterruptedException ignored) { /* real driver can ignore cancellation */ }
            return PilotIntegrationTest.snapshot("99");
        }).when(gateway).capture(properties);
        var task=new FutureTask<>(pilot::refresh);var caller=Thread.ofPlatform().start(task);long started=System.nanoTime();long timeoutMillis=0;
        try {
            assertTrue(entered.await(5,TimeUnit.SECONDS));previousDataStillReadable();assertEquals(before,retained());
            assertEquals("PILOT_REFRESH_BUSY",assertThrows(ApiException.class,pilot::refresh).code());
            var error=assertThrows(ExecutionException.class,()->task.get(65,TimeUnit.SECONDS));
            assertInstanceOf(ApiException.class,error.getCause());assertEquals("PILOT_CAPTURE_TIMEOUT",((ApiException)error.getCause()).code());
            long elapsed=System.nanoTime()-started;timeoutMillis=TimeUnit.NANOSECONDS.toMillis(elapsed);assertTrue(elapsed>=TimeUnit.SECONDS.toNanos(55));assertTrue(elapsed<TimeUnit.SECONDS.toNanos(65));
            assertEquals(before,retained());assertEquals("UNAVAILABLE",health.status().state());monitor(true);previousDataStillReadable();
            assertEquals(failures+1,metrics.get("vzljot.pilot.refresh").tag("outcome","failure").counter().count());
            for(int attempt=0;attempt<5;attempt++) assertEquals("PILOT_CAPTURE_BUSY",assertThrows(ApiException.class,pilot::refresh).code());
            verify(gateway,times(1)).capture(properties);assertTrue(sourceWorker.get().isAlive());
        } finally {
            release.countDown();caller.join(5000);assertFalse(caller.isAlive());
            if(sourceWorker.get()!=null) {sourceWorker.get().join(5000);assertFalse(sourceWorker.get().isAlive());}
        }
        // Physical return of a late snapshot cannot clear failure status or mutate
        // any source/history/outbox/snapshot state. Only a new good capture can.
        assertEquals(before,retained());monitor(true);previousDataStillReadable();
        doReturn(PilotIntegrationTest.snapshot("14.5")).when(gateway).capture(properties);
        long recovered=System.nanoTime();pilot.refresh();monitor(false);
        long recoveryMillis=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-recovered);assertTrue(recoveryMillis<5000);
        System.out.println("PILOT_CAPTURE_REHEARSAL {\"deadlineMs\":60000,\"timeoutMs\":"+timeoutMillis+",\"recoveryMs\":"+recoveryMillis+"}");
        assertNotEquals(before.get("current_snapshot_version"),version());assertEquals("PILOT",health.status().state());
        assertEquals(0,metrics.get("vzljot.pilot.refresh.consecutive.failures").gauge().value());
        verify(gateway,times(2)).capture(properties);
    }
    @Test void rejectedSourceSchemaUnitsAndConnectionStaySanitizedAndRecoverThroughNewCapture() throws Exception {
        for(var code:List.of("VZLJOT_READ_FAILED","PILOT_SCHEMA_CHANGED","PILOT_UNITS_CHANGED","PILOT_TIMESTAMP_UNSUPPORTED")) {
            doReturn(PilotIntegrationTest.snapshot("12.5")).when(gateway).capture(properties);pilot.refresh();var before=retained();
            when(gateway.capture(properties)).thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,code,"private credential and server"));
            var error=assertThrows(ApiException.class,pilot::refresh);assertEquals(code,error.code());
            assertNull(error.getCause());assertEquals(0,error.getSuppressed().length);assertFalse(error.getMessage().contains("private"));
            assertEquals(before,retained());monitor(true);previousDataStillReadable();
            assertEquals("PILOT_REFRESH_FAILED",jdbc.queryForObject("SELECT last_error FROM pilot_refresh_status WHERE id=1",String.class));
            doReturn(PilotIntegrationTest.snapshot("14.5")).when(gateway).capture(properties);pilot.refresh();monitor(false);
            assertNull(jdbc.queryForObject("SELECT last_error FROM pilot_refresh_status WHERE id=1",String.class));
        }
    }
    @Test void publicationFailureRollsBackAllStateAndDoesNotMasqueradeAsSourceRecovery() throws Exception {
        var before=retained();
        jdbc.execute("""
            CREATE FUNCTION reject_failure_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN RAISE EXCEPTION 'synthetic publication failure'; END $$;
            CREATE TRIGGER reject_failure_fixture BEFORE INSERT ON pilot_reading
              FOR EACH ROW EXECUTE FUNCTION reject_failure_fixture();
            """);
        try {
            var base=PilotIntegrationTest.snapshot("77.5");
            var changed=new PilotSnapshot(List.of(new PilotSnapshot.Device(9401,"Changed synthetic meter","CHANGED-SERIAL",1,"СПТ940")),
                base.nodes(),base.addresses(),base.attachments(),base.readings(),base.schemaFingerprint());
            doReturn(changed).when(gateway).capture(properties);
            assertThrows(DataAccessException.class,pilot::refresh);assertEquals(before,retained());monitor(true);previousDataStillReadable();
        } finally {jdbc.execute("DROP TRIGGER reject_failure_fixture ON pilot_reading; DROP FUNCTION reject_failure_fixture()");}
        pilot.refresh();assertNotEquals(before.get("current_snapshot_version"),version());monitor(false);
        assertEquals("CHANGED-SERIAL",jdbc.queryForObject("SELECT serial FROM vz_device_ref WHERE external_device_id=9401",String.class));
        assertTrue(((Number)retained().get("events")).longValue()>((Number)before.get("events")).longValue());
    }
}
