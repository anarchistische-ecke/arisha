package ru.vzljot.platform.reporting;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.identity.*;
import ru.vzljot.platform.pilot.*;
import ru.vzljot.platform.readings.ReadingsService;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false",
    "app.pilot.enabled=true","app.pilot.device-ids=9401","app.pilot.start=2026-09-20T00:00:00Z","app.pilot.end=2026-09-20T03:00:00Z"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities={"readings.read","readings.export","reports.download"})
class PilotExportIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="pilot_export_"+UUID.randomUUID().toString().replace("-", "");
    static final Path DIRECTORY=Path.of("target",SCHEMA).toAbsolutePath();
    static final Instant START=Instant.parse("2026-09-20T00:00:00Z");
    @Autowired JdbcTemplate jdbc;
    @Autowired PilotService pilot;
    @Autowired PilotProperties properties;
    @Autowired ReadingExportService exports;
    @Autowired ExportRepository repository;
    @Autowired ArtifactStorage storage;
    @Autowired ReadingsService readings;
    @Autowired TransactionTemplate transactions;
    @MockitoBean PilotGateway gateway;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));
        r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA); r.add("spring.flyway.default-schema",()->SCHEMA);
        r.add("app.exports.directory",()->DIRECTORY.toString());
    }
    @AfterAll void cleanup() throws Exception {
        stopSchedulers();
        jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");
        if(Files.exists(DIRECTORY)) try(var paths=Files.walk(DIRECTORY)) {
            for(var path:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
    @Test void pilotSnapshotFlowsThroughDurableJobToVerifiedCsvDownload() throws Exception {
        var actorId=UUID.randomUUID();
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES(?,'pilot-export','Pilot','unusable-test-hash',false,now(),now(),now())",actorId);
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES(?,'DEVICE_MANAGER',now())",actorId);
        var actor=new AuthenticatedUser(actorId,UUID.randomUUID(),"pilot-export","Pilot",Set.of(RoleCode.DEVICE_MANAGER),RoleCode.DEVICE_MANAGER.permissions(),false);
        when(gateway.capture(properties)).thenReturn(new PilotSnapshot(
            List.of(new PilotSnapshot.Device(9401,"Pilot","SERIAL",1,"СПТ940")),List.of(),List.of(),List.of(),
            List.of(new PilotSnapshot.Reading(9401,1,START,new BigDecimal("12.5"),null),
                new PilotSnapshot.Reading(9401,3,START.plusSeconds(7200),BigDecimal.ZERO,BigDecimal.TEN)),"f".repeat(64)));
        pilot.refresh();
        var job=exports.create(PilotSnapshotStore.id("device",9401),
            new ExportModels.Request(START,START.plusSeconds(10800),List.of("t1","t2"),"RAW_HOURLY","CSV"),"pilot-export",actor);
        var worker=new ReadingExportWorker(repository,storage,readings,transactions,new SimpleMeterRegistry());
        worker.runOnce();
        var finished=exports.get(job.id());
        assertEquals("SUCCEEDED",finished.state());
        try(var input=exports.download(finished.artifact().id(),actor).input()) {
            var text=new String(input.readAllBytes(),StandardCharsets.UTF_8);
            assertTrue(text.contains("VZLJOT")); assertTrue(text.contains("12.5,\"UNKNOWN\""));
            assertTrue(text.contains("NULL_VALUE")); assertTrue(text.contains("MISSING_TIMESTAMP"));
            assertTrue(text.contains("2026-09-20T03:00:00+03:00"));
            assertTrue(text.contains(",0,\"UNKNOWN\""));
            assertEquals(4,text.lines().count());
        }
    }
}
