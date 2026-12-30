package ru.vzljot.platform.reporting;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.*;
import ru.vzljot.platform.identity.*;
import ru.vzljot.platform.pilot.*;
import ru.vzljot.platform.readings.*;
import static ru.vzljot.platform.readings.ReadingModels.*;

/** Synthetic archive data with the actual PostgreSQL, permission, cursor and export paths. */
@SpringBootTest(properties={"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false",
    "app.pilot.enabled=true", "app.pilot.device-ids=9401,9402,9403",
    "app.pilot.start=2026-09-01T00:00:00Z", "app.pilot.end=2026-10-02T00:00:00Z"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities={"readings.read","readings.export","reports.download"})
class ThirtyOneDayReadingsIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="readings31_"+UUID.randomUUID().toString().replace("-", "");
    static final Path DIRECTORY=Path.of("target",SCHEMA).toAbsolutePath();
    static final Instant START=Instant.parse("2026-09-01T00:00:00Z"), END=START.plusSeconds(31*86400);
    @Autowired JdbcTemplate jdbc;
    @Autowired PilotService pilot;
    @Autowired PilotSnapshotStore store;
    @Autowired PilotProperties properties;
    @Autowired ReadingsService readings;
    @Autowired ReadingExportService exports;
    @Autowired ExportRepository repository;
    @Autowired ArtifactStorage storage;
    @Autowired TransactionTemplate transactions;
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @MockitoBean PilotGateway gateway;

    @DynamicPropertySource static void configure(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));
        r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
        r.add("app.exports.directory",()->DIRECTORY.toString());
    }
    @AfterAll void cleanup() throws Exception {
        stopSchedulers();
        jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");
        if(Files.exists(DIRECTORY)) try(var paths=Files.walk(DIRECTORY)) {
            for(var path:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
    static boolean missing(int hour) { return hour%29==3; }
    static BigDecimal number(int hour,String channel) {
        if(missing(hour) || channel.equals("t1") && hour%17==5) return null;
        if(channel.equals("t1") && hour%23==7) return BigDecimal.ZERO;
        return BigDecimal.valueOf(hour%(channel.equals("t1")?40:30))
            .divide(BigDecimal.valueOf(channel.equals("t1")?4:2));
    }
    static Quality quality(int hour,String channel) {
        return missing(hour)?Quality.MISSING_TIMESTAMP:number(hour,channel)==null?Quality.NULL_VALUE:Quality.UNKNOWN;
    }
    static PilotSnapshot snapshot(BigDecimal offset) {
        var devices=new ArrayList<PilotSnapshot.Device>();var rows=new ArrayList<PilotSnapshot.Reading>();
        for(int device=9401;device<=9403;device++) {
            devices.add(new PilotSnapshot.Device(device,"Synthetic 31-day meter "+device,"SYNTHETIC-"+device,1,"СПТ940"));
            for(int hour=0;hour<744;hour++) if(!missing(hour)) {
                var t1=number(hour,"t1");
                rows.add(new PilotSnapshot.Reading(device,hour+1,START.plusSeconds(hour*3600L),
                    t1==null?null:t1.add(offset),number(hour,"t2")));
            }
        }
        return new PilotSnapshot(devices,List.of(),List.of(),List.of(),rows,"f".repeat(64));
    }
    @BeforeEach void seed() {
        jdbc.execute("TRUNCATE reading_export_job CASCADE");
        doReturn(snapshot(BigDecimal.ZERO)).when(gateway).capture(properties);pilot.refresh();
    }
    UUID device(int id) { return PilotSnapshotStore.id("device",id); }
    void assertRow(Row row,int hour) {
        assertEquals(START.plusSeconds(hour*3600L),row.timestamp());
        for(var channel:List.of("t1","t2")) {
            var expected=number(hour,channel);var value=row.values().get(channel);
            assertEquals(quality(hour,channel),value.quality());
            if(expected==null) assertNull(value.value());else assertEquals(0,expected.compareTo(value.value()));
        }
    }
    void allPages(int id,int limit) {
        String cursor=null;int offset=0;var seen=new HashSet<Instant>();
        do {
            var page=readings.read(device(id),START,END,List.of("t1","t2"),"RAW_HOURLY",cursor,limit);
            assertEquals(744,page.totalEstimate());assertEquals("VZLJOT",page.source().kind());
            assertEquals("Europe/Moscow",page.source().timeZone());
            assertFalse(page.items().isEmpty());
            for(var row:page.items()) { assertTrue(seen.add(row.timestamp()));assertRow(row,offset++); }
            cursor=page.nextCursor();
        } while(cursor!=null);
        assertEquals(744,offset);assertTrue(seen.contains(END.minusSeconds(3600)));
    }
    @Test void fullThirtyOneDayPeriodReconcilesEveryHourAndChannelAcrossAllDevicesAndCursors() {
        assertEquals(2154,jdbc.queryForObject("SELECT count(*) FROM pilot_reading WHERE snapshot_version=(SELECT current_snapshot_version FROM pilot_refresh_status)",Integer.class));
        for(int id=9401;id<=9403;id++) {
            var metadata=readings.channels(device(id));assertEquals(START,metadata.availableStart());assertEquals(END,metadata.availableEnd());
            assertTrue(metadata.warnings().stream().anyMatch(w->w.code().equals("QUALITY_NOT_DECODED")));
            allPages(id,37);
        }
    }
    @Test void twentyFiveConcurrentReadersReconcileEntireThirtyOneDayWindows() throws Exception {
        var pool=Executors.newFixedThreadPool(25);var barrier=new CyclicBarrier(25);
        try {
            var tasks=new ArrayList<Future<?>>();
            for(int user=0;user<25;user++) {int id=9401+user%3;tasks.add(pool.submit(()->{
                try {barrier.await(10,TimeUnit.SECONDS);} catch(Exception e) {throw new RuntimeException(e);}
                allPages(id,113);
            }));}
            for(var task:tasks) task.get(30,TimeUnit.SECONDS);
        } finally {pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}
    }
    @Test void actualHttpPermissionsPagingAndRangeRefusalsKeepTheThirtyOneDayBoundary() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var principal=user("synthetic-reader").authorities(new SimpleGrantedAuthority("readings.read"));
        String path="/api/v1/devices/"+device(9401)+"/readings";
        mvc.perform(get(path).param("start",START.toString()).param("end",END.toString()).with(anonymous())).andExpect(status().isUnauthorized());
        mvc.perform(get(path).param("start",START.toString()).param("end",END.toString()).with(user("no-permission"))).andExpect(status().isForbidden());
        var response=mvc.perform(get(path).param("start",START.toString()).param("end",END.toString()).param("channels","t1,t2").param("limit","500").with(principal))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalEstimate").value(744)).andReturn();
        var first=json.readTree(response.getResponse().getContentAsString());assertEquals(500,first.get("items").size());
        var second=mvc.perform(get(path).param("start",START.toString()).param("end",END.toString()).param("channels","t1,t2").param("limit","500")
            .param("cursor",first.get("nextCursor").asString()).with(principal)).andExpect(status().isOk()).andReturn();
        var last=json.readTree(second.getResponse().getContentAsString());assertEquals(244,last.get("items").size());
        assertTrue(last.get("nextCursor").isNull());assertEquals(END.minusSeconds(3600).toString(),last.get("items").get(243).get("timestamp").asString());
        mvc.perform(get(path).param("start",START.toString()).param("end",END.plusSeconds(3600).toString()).with(principal))
            .andExpect(status().isContentTooLarge()).andExpect(jsonPath("$.code").value("READING_RANGE_REQUIRES_EXPORT"));
        mvc.perform(get(path).param("start",START.plusSeconds(3600).toString()).param("end",END.plusSeconds(3600).toString()).with(principal))
            .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("PILOT_PERIOD_OUTSIDE_SNAPSHOT"));
    }
    AuthenticatedUser actor() {
        var id=UUID.randomUUID();var username="synthetic31-"+id;
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES(?,?,'Synthetic','unusable',false,now(),now(),now())",id,username);
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES(?,'DEVICE_MANAGER',now())",id);
        return new AuthenticatedUser(id,UUID.randomUUID(),username,"Synthetic",Set.of(RoleCode.DEVICE_MANAGER),RoleCode.DEVICE_MANAGER.permissions(),false);
    }
    @Test void durableCsvAndXlsxDownloadsReconcileEveryThirtyOneDayCellAndRetainedProvenance() throws Exception {
        var actor=actor();var worker=new ReadingExportWorker(repository,storage,readings,transactions,new SimpleMeterRegistry());
        for(int id=9401;id<=9403;id++) for(var format:List.of("CSV","XLSX")) {
            var job=exports.create(device(id),new ExportModels.Request(START,END,List.of("t1","t2"),"RAW_HOURLY",format),"synthetic31-"+id+format,actor);
            assertEquals(744,job.progressTotal());worker.runOnce();var finished=exports.get(job.id());
            assertEquals("SUCCEEDED",finished.state());assertEquals(744,finished.progressCurrent());
            byte[] bytes;try(var stream=exports.download(finished.artifact().id(),actor).input()) {bytes=stream.readAllBytes();}
            assertEquals(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)),finished.artifact().sha256());
            if(format.equals("CSV")) {
                var lines=new String(bytes,StandardCharsets.UTF_8).lines().toList();assertEquals(745,lines.size());
                for(int hour=0;hour<744;hour++) {
                    var time=START.plusSeconds(hour*3600L);var cells=lines.get(hour+1).split(",",-1);assertEquals(12,cells.length);
                    assertEquals("\""+time+"\"",cells[0]);assertEquals("\""+DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(time.atZone(ZoneId.of("Europe/Moscow")))+"\"",cells[1]);
                    assertEquals("\""+device(id)+"\"",cells[2]);assertEquals(String.valueOf(id),cells[3]);
                    assertEquals("\"VZLJOT\"",cells[4]);assertEquals("\""+PilotGateway.TABLE+"\"",cells[5]);
                    assertEquals("\""+job.sourceSnapshot().source().mappingVersion()+"\"",cells[6]);
                    assertEquals("\""+job.sourceSnapshot().source().sourceUpdatedAt()+"\"",cells[7]);
                    for(int channel=0;channel<2;channel++) {var code=channel==0?"t1":"t2";var expected=number(hour,code);
                        if(expected==null) assertEquals("",cells[8+channel*2]);else assertEquals(0,expected.compareTo(new BigDecimal(cells[8+channel*2])));
                        assertEquals("\""+quality(hour,code)+"\"",cells[9+channel*2]);}
                }
            } else try(var book=WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                var sheet=book.getSheet("Показания");assertEquals(744,sheet.getLastRowNum());
                for(int hour=0;hour<744;hour++) {var row=sheet.getRow(hour+1);var time=START.plusSeconds(hour*3600L);
                    assertEquals(time.toString(),row.getCell(0).getStringCellValue());
                    assertEquals(DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(time.atZone(ZoneId.of("Europe/Moscow"))),row.getCell(1).getStringCellValue());
                    assertEquals(device(id).toString(),row.getCell(2).getStringCellValue());assertEquals(id,row.getCell(3).getNumericCellValue());
                    assertEquals("VZLJOT",row.getCell(4).getStringCellValue());assertEquals(PilotGateway.TABLE,row.getCell(5).getStringCellValue());
                    assertEquals(job.sourceSnapshot().source().mappingVersion(),row.getCell(6).getStringCellValue());
                    assertEquals(job.sourceSnapshot().source().sourceUpdatedAt().toString(),row.getCell(7).getStringCellValue());
                    for(int channel=0;channel<2;channel++) {var code=channel==0?"t1":"t2";var expected=number(hour,code);var cell=row.getCell(8+channel*2);
                        if(expected==null) assertEquals(CellType.BLANK,cell.getCellType());else {assertEquals(CellType.NUMERIC,cell.getCellType());assertEquals(expected.doubleValue(),cell.getNumericCellValue());}
                        assertEquals(quality(hour,code).name(),row.getCell(9+channel*2).getStringCellValue());}
                }
            }
        }
    }
    @Test void failedOrChangedCapturePreservesOldRowsAndFencesThirtyOneDayCursors() {
        var page=readings.read(device(9401),START,END,List.of("t1","t2"),"RAW_HOURLY",null,37);
        var version=page.source().mappingVersion();
        when(gateway.capture(properties)).thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"VZLJOT_READ_FAILED","Synthetic failure"));
        assertThrows(ApiException.class,pilot::refresh);allPages(9401,37);
        doReturn(snapshot(BigDecimal.ONE)).when(gateway).capture(properties);pilot.refresh();
        assertNotEquals(version,readings.channels(device(9401)).source().mappingVersion());
        assertThrows(ApiException.class,()->readings.read(device(9401),START,END,List.of("t1","t2"),"RAW_HOURLY",page.nextCursor(),37));
        assertEquals(2154,jdbc.queryForObject("SELECT count(*) FROM pilot_reading WHERE snapshot_version=?",Integer.class,version));
    }
    @Test void databaseAndConfiguredScopeDoNotSilentlyExpandWhenCapacityIncreases() {
        String version=readings.channels(device(9401)).source().mappingVersion();
        assertThrows(DataAccessException.class,()->jdbc.update("UPDATE pilot_snapshot SET period_end=period_start+interval '31 days 1 hour' WHERE version=?",version));
        assertThrows(DataAccessException.class,()->jdbc.update("UPDATE pilot_snapshot SET period_end=period_start WHERE version=?",version));
        assertEquals(END,jdbc.queryForObject("SELECT period_end FROM pilot_snapshot WHERE version=?",java.sql.Timestamp.class,version).toInstant());
        var narrow=new PilotReadingsProvider(jdbc,new PilotProperties(true,List.of(9401),START,START.plusSeconds(7*86400)),Clock.systemUTC());
        assertThrows(ApiException.class,()->narrow.channels(new DeviceSource(device(9401),PilotSnapshotStore.INSTALLATION,9401,"f".repeat(64),version)));
        var broken=snapshot(BigDecimal.ZERO);var rows=new ArrayList<>(broken.readings());
        rows.add(new PilotSnapshot.Reading(9401,99999,START.plusSeconds(1),BigDecimal.ONE,BigDecimal.ONE));
        assertThrows(ApiException.class,()->store.save(new PilotSnapshot(broken.devices(),broken.nodes(),broken.addresses(),broken.attachments(),rows,broken.schemaFingerprint()),properties));
        assertEquals(version,readings.channels(device(9401)).source().mappingVersion());
    }
}
