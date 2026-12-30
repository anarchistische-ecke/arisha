package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static ru.vzljot.platform.inventory.InventoryExportModels.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import ru.vzljot.platform.reporting.ArtifactStorage;
import tools.jackson.databind.ObjectMapper;

/** Synthetic fixtures in a disposable PostgreSQL schema; no real source access. */
@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false",
    "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities={"inventory.read","reports.download"})
class InventoryExportIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="inventory_export_test_"+UUID.randomUUID().toString().replace("-","");
    static final Path DIRECTORY=Path.of("target",SCHEMA).toAbsolutePath();
    static final UUID USER=UUID.randomUUID(),OTHER=UUID.randomUUID(),ADMIN=UUID.randomUUID();
    static final UUID DEVICE=UUID.fromString("50000000-0000-0000-0000-000000000001"),MULTIPLE=UUID.fromString("50000000-0000-0000-0000-000000000002");
    @Autowired JdbcTemplate jdbc; @Autowired InventoryExportService service; @Autowired InventoryExportRepository jobs;
    @Autowired ArtifactStorage storage; @Autowired TransactionTemplate transactions; @Autowired ObjectMapper json;
    @Autowired Clock clock; @Autowired WebApplicationContext context;
    InventoryExportWorker worker;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry){
        registry.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        registry.add("spring.datasource.username",()->System.getenv().getOrDefault("TEST_POSTGRES_USER","vzljot_app"));
        registry.add("spring.datasource.password",()->System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD","vzljot_dev_only"));
        registry.add("spring.flyway.schemas",()->SCHEMA);registry.add("spring.flyway.default-schema",()->SCHEMA);
        registry.add("app.exports.directory",()->DIRECTORY.toString());
    }
    @BeforeAll void seed(){
        for(var id:List.of(USER,OTHER,ADMIN)){
            jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES (?,?,?,'unusable',false,now(),now(),now())",id,"export-"+id,"Synthetic");
            jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,?,now())",id,id.equals(ADMIN)?"ADMINISTRATOR":"VIEWER");
        }
        worker=new InventoryExportWorker(jobs,storage,transactions,json,new SimpleMeterRegistry(),clock);
    }
    @BeforeEach void reset(){
        jdbc.execute("TRUNCATE inventory_export_artifact,inventory_export_job");
        jdbc.update("UPDATE app_user SET enabled=true,force_password_change=false WHERE id IN (?,?,?)",USER,OTHER,ADMIN);
        jdbc.update("UPDATE vz_device_ref SET active=true,name='Тепловычислитель СПТ943',normalized_name='ТЕПЛОВЫЧИСЛИТЕЛЬ СПТ943' WHERE id=?",DEVICE);
    }
    @AfterAll void cleanup()throws Exception{
        stopSchedulers();
        jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");
        if(Files.exists(DIRECTORY))try(var paths=Files.walk(DIRECTORY)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
    }
    AuthenticatedUser actor(){return actor(USER);}
    AuthenticatedUser actor(UUID id){var role=id.equals(ADMIN)?RoleCode.ADMINISTRATOR:RoleCode.VIEWER;
        return new AuthenticatedUser(id,UUID.randomUUID(),"export-"+id,"Synthetic",Set.of(role),role.permissions(),false);}
    Request selected(UUID...ids){return new Request("SELECTED",List.of(ids),null,null,null,null,null,null,null,null,null);}
    Request filtered(String attachment,String from,String to){return new Request("FILTERED",null,null,null,null,attachment,"name","asc",from,to,null);}
    Job create(){return service.create(selected(DEVICE),UUID.randomUUID().toString(),actor());}
    void code(Runnable operation,String expected){assertThatThrownBy(operation::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo(expected));}
    long events(UUID id,String event){return jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_id=? AND event_type=?",Long.class,id,event);}

    @Test void workerUsesFrozenRowsAndTextCellsAfterLiveDeviceChanges()throws Exception{
        jdbc.update("UPDATE vz_device_ref SET name='=1+1',normalized_name='=1+1' WHERE id=?",DEVICE);
        var queued=create();assertThat(jobs.snapshot(queued.id(),false).sources()).hasSize(1);
        assertThat(json.writeValueAsString(queued)).doesNotContain("=1+1","deviceIds","\"devices\"",DEVICE.toString());
        jdbc.update("UPDATE vz_device_ref SET name='Changed after request',active=false WHERE id=?",DEVICE);
        worker.runOnce();var done=service.get(queued.id(),actor());assertThat(done.state()).isEqualTo("SUCCEEDED");
        try(var stream=service.download(done.artifact().id(),actor()).input();var book=new XSSFWorkbook(stream)){
            var sheet=book.getSheet("Приборы");assertThat(sheet.getLastRowNum()).isEqualTo(5);
            assertThat(sheet.getRow(5).getCell(0).getStringCellValue()).isEqualTo(DEVICE.toString());
            assertThat(sheet.getRow(5).getCell(2).getCellType()).isEqualTo(CellType.STRING);
            assertThat(sheet.getRow(5).getCell(2).getStringCellValue()).isEqualTo("=1+1");
            var values=new HashMap<String,String>();for(var row:book.getSheet("Снимок"))values.put(row.getCell(0).getStringCellValue(),row.getCell(1).getStringCellValue());
            assertThat(values.get("snapshot_sha256")).isEqualTo(queued.snapshotSha256());
            assertThat(values.get("captured_at_utc")).isEqualTo(queued.source().capturedAt().toString());
        }
        assertThat(events(queued.id(),"INVENTORY_EXPORT_SUCCEEDED")).isEqualTo(1);
        assertThat(events(queued.id(),"INVENTORY_EXPORT_DOWNLOAD_REQUESTED")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id=?",Long.class,queued.id())).isEqualTo(3);
    }
    @Test void filtersPreserveMultipleAttachmentsInclusiveDatesAndEmptyWorkbooks()throws Exception{
        var multiple=service.create(filtered("MULTIPLE",null,null),"multiple",actor());
        var rows=jobs.snapshot(multiple.id(),false).devices();assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().id()).isEqualTo(MULTIPLE);assertThat(rows.getFirst().attachmentCount()).isEqualTo(2);assertThat(rows.getFirst().primaryAddress()).isEqualTo("Санкт-Петербург / пр. Ветеранов, 122");
        var bounded=service.create(filtered(null,"2028-10-14","2028-10-14"),"bounded",actor());
        assertThat(bounded.progressTotal()).isEqualTo(1);assertThat(jobs.snapshot(bounded.id(),false).devices().getFirst().id()).isEqualTo(DEVICE);
        var empty=service.create(filtered(null,"2040-01-01","2040-01-01"),"empty",actor());
        worker.runOnce();worker.runOnce();worker.runOnce();var done=service.get(empty.id(),actor());assertThat(done.state()).isEqualTo("SUCCEEDED");
        try(var stream=service.download(done.artifact().id(),actor()).input();var book=new XSSFWorkbook(stream)){assertThat(book.getSheet("Приборы").getLastRowNum()).isEqualTo(4);}
    }
    @Test void replayUsesCanonicalSelectionAndNeverRecapturesExistingRequest(){
        var first=service.create(selected(DEVICE,MULTIPLE),"replay",actor());jdbc.update("UPDATE vz_device_ref SET active=false WHERE id=?",DEVICE);
        var replay=service.create(selected(MULTIPLE,DEVICE),"replay",actor());assertThat(replay.id()).isEqualTo(first.id());assertThat(replay.snapshotSha256()).isEqualTo(first.snapshotSha256());
        code(()->service.create(selected(MULTIPLE),"replay",actor()),"IDEMPOTENCY_KEY_REUSED");assertThat(events(first.id(),"INVENTORY_EXPORT_REQUESTED")).isEqualTo(1);
        code(()->service.create(selected(DEVICE),"stale",actor()),"DEVICE_SELECTION_STALE");
    }
    @Test void ownerAndFreshPermissionsProtectActionsAndWorker(){
        var job=create();code(()->service.get(job.id(),actor(OTHER)),"ACCESS_DENIED");code(()->service.cancel(job.id(),actor(OTHER)),"ACCESS_DENIED");
        code(()->service.retry(job.id(),"foreign",actor(OTHER)),"ACCESS_DENIED");code(()->service.list(actor(OTHER),"all",null,null,25),"ACCESS_DENIED");
        assertThat(service.list(actor(OTHER),"mine",null,null,25).items()).isEmpty();assertThat(service.list(actor(ADMIN),"all",null,null,25).items()).hasSize(1);
        jdbc.update("UPDATE app_user SET force_password_change=true WHERE id=?",USER);code(()->service.cancel(job.id(),actor()),"ACCESS_DENIED");
        worker.runOnce();assertThat(jobs.find(job.id()).orElseThrow().job().errorCode()).isEqualTo("EXPORT_PERMISSION_REVOKED");
        jdbc.update("UPDATE app_user SET force_password_change=false WHERE id=?",USER);var next=create();worker.runOnce();var done=service.get(next.id(),actor());
        code(()->service.download(done.artifact().id(),actor(OTHER)),"ACCESS_DENIED");jdbc.update("UPDATE app_user SET enabled=false WHERE id=?",USER);code(()->service.download(done.artifact().id(),actor()),"ACCESS_DENIED");
    }
    @Test void cancellationFencesClaimAndRetryPreservesSnapshotAndOriginalExpiry()throws Exception{
        var job=create();var claimed=transactions.execute(status->jobs.claim().orElseThrow());
        assertThat(service.cancel(job.id(),actor()).state()).isEqualTo("CANCELLED");service.cancel(job.id(),actor());assertThat(jobs.heartbeat(claimed,1)).isFalse();
        var temp=storage.temporary(job.id(),claimed.runToken());Files.writeString(temp,"synthetic partial file");var artifact=storage.publishInventory(job.id(),temp);
        assertThatThrownBy(()->transactions.executeWithoutResult(status->jobs.succeed(claimed,artifact))).isInstanceOf(IllegalStateException.class);
        assertThat(jobs.artifact(artifact.id())).isEmpty();assertThat(events(job.id(),"INVENTORY_EXPORT_CANCELLED")).isEqualTo(1);
        jdbc.update("UPDATE vz_device_ref SET name='Later',active=false WHERE id=?",DEVICE);var retry=service.retry(job.id(),"retry",actor());
        assertThat(retry.snapshotSha256()).isEqualTo(job.snapshotSha256());assertThat(retry.source().capturedAt()).isEqualTo(job.source().capturedAt());assertThat(retry.inputRetainUntil()).isEqualTo(job.inputRetainUntil());
        assertThat(service.retry(job.id(),"retry",actor()).id()).isEqualTo(retry.id());worker.runOnce();assertThat(service.get(retry.id(),actor()).state()).isEqualTo("SUCCEEDED");
    }
    @Test void staleClaimRecoversOnceAndOldWorkerCannotReviveIt(){
        var job=create();var claimed=transactions.execute(status->jobs.claim().orElseThrow());jdbc.update("UPDATE inventory_export_job SET heartbeat_at=now()-interval '6 minutes' WHERE id=?",job.id());
        assertThat(jobs.heartbeat(claimed,1)).isFalse();transactions.executeWithoutResult(status->jobs.recoverInterrupted());transactions.executeWithoutResult(status->jobs.recoverInterrupted());
        assertThat(service.get(job.id(),actor()).errorCode()).isEqualTo("EXPORT_INTERRUPTED");assertThat(events(job.id(),"INVENTORY_EXPORT_FAILED")).isEqualTo(1);
        jobs.fail(claimed,"LATE_FAILURE");assertThat(service.get(job.id(),actor()).errorCode()).isEqualTo("EXPORT_INTERRUPTED");
        var retry=service.retry(job.id(),"recovered",actor());worker.runOnce();assertThat(service.get(retry.id(),actor()).state()).isEqualTo("SUCCEEDED");
    }
    @Test void inputsAreImmutableAndExpiryErasesRowsButRetainsMetadata(){
        var job=create();for(String change:List.of("source_snapshot='{}'::jsonb","snapshot_sha256=repeat('0',64)","parameters='{}'::jsonb","source_metadata='{}'::jsonb","input_retain_until=input_retain_until+interval '1 day'"))
            assertThatThrownBy(()->jdbc.update("UPDATE inventory_export_job SET "+change+" WHERE id=?",job.id())).isInstanceOf(DataAccessException.class);
        var frozen=jobs.snapshot(job.id(),false);var request=jobs.find(job.id()).orElseThrow().request();service.cancel(job.id(),actor());
        var expired=transactions.execute(status->jobs.insert(USER,"expired","c".repeat(64),request,frozen,job.snapshotSha256(),Instant.now().minusSeconds(7200),Instant.now().minusSeconds(3600)));
        worker.maintain();var gone=service.get(expired,actor());assertThat(gone.inputsExpired()).isTrue();assertThat(gone.errorCode()).isEqualTo("EXPORT_INPUTS_EXPIRED");assertThat(gone.source().capturedAt()).isEqualTo(job.source().capturedAt());
        assertThat(jdbc.queryForObject("SELECT source_snapshot IS NULL FROM inventory_export_job WHERE id=?",Boolean.class,expired)).isTrue();code(()->service.retry(expired,"expired-retry",actor()),"EXPORT_INPUTS_EXPIRED");
    }
    @Test void outboxFailureRollsBackAdmissionAndAuditAndAllowsSameKeyRetry(){
        long count=jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_type='INVENTORY_EXPORT'",Long.class);
        jdbc.execute("CREATE FUNCTION export_test_reject() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.aggregate_type='INVENTORY_EXPORT' THEN RAISE EXCEPTION 'synthetic outbox failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER export_test_reject BEFORE INSERT ON outbox_event FOR EACH ROW EXECUTE FUNCTION export_test_reject()");
        try{assertThatThrownBy(()->service.create(selected(DEVICE),"atomic",actor())).isInstanceOf(DataAccessException.class);assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_export_job",Long.class)).isZero();assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_type='INVENTORY_EXPORT'",Long.class)).isEqualTo(count);}
        finally{jdbc.execute("DROP TRIGGER export_test_reject ON outbox_event");jdbc.execute("DROP FUNCTION export_test_reject()");}
        assertThat(service.create(selected(DEVICE),"atomic",actor()).state()).isEqualTo("QUEUED");
    }
    @Test void downloadRejectsTamperingAndExpiryAndRetentionLeavesReadingFilesAlone()throws Exception{
        var job=create();worker.runOnce();var done=service.get(job.id(),actor());var artifact=jobs.artifact(done.artifact().id()).orElseThrow();
        Files.writeString(DIRECTORY.resolve(artifact.relativePath()),"tampered");code(()->service.download(artifact.id(),actor()),"ARTIFACT_UNAVAILABLE");assertThat(events(job.id(),"INVENTORY_EXPORT_DOWNLOAD_REQUESTED")).isZero();
        Files.createDirectories(DIRECTORY.resolve("readings"));var reading=DIRECTORY.resolve("readings/"+UUID.randomUUID()+".xlsx");Files.writeString(reading,"separate reading artifact");
        jdbc.update("UPDATE inventory_export_artifact SET retain_until=now()-interval '1 day' WHERE id=?",artifact.id());code(()->service.download(artifact.id(),actor()),"ARTIFACT_EXPIRED");
        worker.maintain();assertThat(DIRECTORY.resolve(artifact.relativePath())).doesNotExist();assertThat(reading).exists();assertThat(service.get(job.id(),actor()).artifact().expired()).isTrue();
    }
    @Test void httpRequiresAuthenticationCsrfAndDownloadPermissionAndHidesRawInputs()throws Exception{
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var token=UsernamePasswordAuthenticationToken.authenticated(actor(),null,List.of(new SimpleGrantedAuthority("inventory.read")));var body=json.writeValueAsString(selected(DEVICE));
        mvc.perform(get("/api/v1/inventory-export-jobs").with(anonymous())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/inventory-export-jobs").with(authentication(token)).header("Idempotency-Key","http").contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/inventory-export-jobs").with(authentication(token)).with(csrf()).contentType("application/json").content(body)).andExpect(status().isUnprocessableEntity());
        var response=mvc.perform(post("/api/v1/inventory-export-jobs").with(authentication(token)).with(csrf()).header("Idempotency-Key","http").contentType("application/json").content(body)).andExpect(status().isAccepted()).andExpect(jsonPath("$.inputs.selectedCount").value(1)).andExpect(jsonPath("$.inputs.deviceIds").doesNotExist()).andExpect(jsonPath("$.source.devices").doesNotExist()).andReturn();
        var id=UUID.fromString(json.readTree(response.getResponse().getContentAsString()).get("id").asText());worker.runOnce();var artifact=jobs.find(id).orElseThrow().job().artifact();
        mvc.perform(get("/api/v1/inventory-export-artifacts/"+artifact.id()+"/download").with(authentication(token))).andExpect(status().isForbidden());
        var downloadToken=UsernamePasswordAuthenticationToken.authenticated(actor(),null,List.of(new SimpleGrantedAuthority("inventory.read"),new SimpleGrantedAuthority("reports.download")));
        mvc.perform(get("/api/v1/inventory-export-artifacts/"+artifact.id()+"/download").with(authentication(downloadToken))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(header().string("X-Artifact-SHA256",artifact.sha256()));
    }
    <T> List<T> simultaneous(List<UUID> actors,java.util.function.Function<UUID,T> operation)throws Exception{
        var pool=Executors.newFixedThreadPool(actors.size());var start=new CountDownLatch(1);var futures=new ArrayList<Future<T>>();
        try{for(var id:actors)futures.add(pool.submit(()->{SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor(id),null,List.of(new SimpleGrantedAuthority("inventory.read"))));try{start.await();return operation.apply(id);}finally{SecurityContextHolder.clearContext();}}));
            start.countDown();var results=new ArrayList<T>();for(var future:futures)results.add(future.get(30,TimeUnit.SECONDS));return results;
        }finally{pool.shutdownNow();}
    }
    @Test void twentyFiveConcurrentRequestsEnforcePerUserBoundWithoutPoolDeadlock()throws Exception{
        var outcomes=simultaneous(Collections.nCopies(25,USER),id->{try{create();return "QUEUED";}catch(ApiException denied){return denied.code();}});
        assertThat(outcomes).filteredOn("QUEUED"::equals).hasSize(10);assertThat(outcomes).filteredOn("INVENTORY_EXPORT_QUEUE_FULL"::equals).hasSize(15);assertThat(service.list(actor(),"mine",null,null,25).activeCount()).isEqualTo(10);
    }
    @Test void concurrentReplayCommitsOneFrozenSnapshotAndOneAuditEvent()throws Exception{
        var results=simultaneous(Collections.nCopies(10,USER),id->service.create(selected(DEVICE),"concurrent-key",actor()));
        assertThat(results.stream().map(Job::id).distinct()).hasSize(1);assertThat(results.stream().map(Job::snapshotSha256).distinct()).hasSize(1);assertThat(events(results.getFirst().id(),"INVENTORY_EXPORT_REQUESTED")).isEqualTo(1);
    }
    @Test void globalBoundIsSerializedAcrossDifferentRequesters()throws Exception{
        var job=create();var stored=jobs.find(job.id()).orElseThrow();var snapshot=jobs.snapshot(job.id(),false);
        transactions.executeWithoutResult(status->{for(int i=0;i<98;i++)jobs.insert(OTHER,"global-seed-"+i,stored.requestHash(),stored.request(),snapshot,job.snapshotSha256(),Instant.now(),job.inputRetainUntil());});
        var outcomes=simultaneous(List.of(USER,ADMIN),id->{try{service.create(selected(DEVICE),"global-race",actor(id));return "QUEUED";}catch(ApiException denied){return denied.code();}});
        assertThat(outcomes).containsExactlyInAnyOrder("QUEUED","INVENTORY_EXPORT_QUEUE_FULL");assertThat(service.list(actor(ADMIN),"all",null,null,25).activeCount()).isEqualTo(100);
    }
    @Test void keysetPagingBindsUserScopeAndStateAndExcludesLaterInsertions(){
        var original=create();var stored=jobs.find(original.id()).orElseThrow();var snapshot=jobs.snapshot(original.id(),false);service.cancel(original.id(),actor());
        var ids=new HashSet<UUID>();var queued=Instant.now().minusSeconds(3600);
        transactions.executeWithoutResult(status->{for(int i=0;i<7;i++)ids.add(jobs.insert(USER,"page-"+i,stored.requestHash(),stored.request(),snapshot,original.snapshotSha256(),queued,original.inputRetainUntil()));});
        var page=service.list(actor(),"mine","ACTIVE",null,2);var cursor=page.nextCursor();assertThat(cursor).isNotNull();
        code(()->service.list(actor(OTHER),"mine","ACTIVE",page.nextCursor(),2),"INVALID_CURSOR");
        code(()->service.list(actor(ADMIN),"all","ACTIVE",page.nextCursor(),2),"INVALID_CURSOR");
        code(()->service.list(actor(),"mine","QUEUED",page.nextCursor(),2),"INVALID_CURSOR");
        var newest=create();var seen=new ArrayList<UUID>();page.items().forEach(item->seen.add(item.job().id()));
        while(cursor!=null){var next=service.list(actor(),"mine","ACTIVE",cursor,2);next.items().forEach(item->seen.add(item.job().id()));cursor=next.nextCursor();}
        assertThat(seen).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(ids).doesNotContain(newest.id());
    }
    @Test void concurrentWorkersClaimAtMostTwoSlotsAndNeverTheSameJob()throws Exception{
        for(int i=0;i<5;i++)create();
        var results=simultaneous(Collections.nCopies(5,USER),id->transactions.execute(status->jobs.claim()));
        var claimed=results.stream().flatMap(Optional::stream).toList();
        assertThat(claimed).hasSizeBetween(1,2);assertThat(claimed.stream().map(row->row.job().id())).doesNotHaveDuplicates();
        while(claimed.size()<2){var extra=transactions.execute(status->jobs.claim());assertThat(extra).isPresent();claimed=new ArrayList<>(claimed);claimed.add(extra.orElseThrow());}
        var unavailable=transactions.execute(status->jobs.claim());assertThat(unavailable).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_export_job WHERE state='RUNNING'",Long.class)).isEqualTo(2);
    }

}
