package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import ru.vzljot.platform.readings.ReadingsService;
import ru.vzljot.platform.reporting.ExportModels.*;

/** Uses a unique disposable schema; never truncates any existing application's tables. */
@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false"})
@ActiveProfiles("dev")
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities = {"readings.read", "readings.export", "reports.download"})
class ReadingExportIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA = "export_test_" + UUID.randomUUID().toString().replace("-", "");
    static final UUID DEVICE = UUID.fromString("50000000-0000-0000-0000-000000000001");
    static final UUID USER = UUID.randomUUID();
    static final Path directory = Path.of("target", SCHEMA).toAbsolutePath();
    @Autowired JdbcTemplate jdbc;
    @Autowired ExportRepository repository;
    @Autowired ReadingExportService service;
    @Autowired ReadingsService readings;
    @Autowired ArtifactStorage storage;
    @Autowired TransactionTemplate transactions;
    @Autowired Clock clock;
    @Autowired org.springframework.web.context.WebApplicationContext context;
    @Autowired tools.jackson.databind.ObjectMapper json;
    ReadingExportWorker worker;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("app.exports.directory", () -> directory.toString());
    }

    @BeforeAll
    void seed() {
        jdbc.update("""
                INSERT INTO app_user(id, username, display_name, password_hash, force_password_change, password_changed_at, created_at, updated_at)
                VALUES (?, 'export-test', 'Test', 'unusable-test-hash', false, now(), now(), now())
                """, USER);
        jdbc.update("INSERT INTO user_role(user_id, role_code, granted_at) VALUES (?, 'DEVICE_MANAGER', now())", USER);
        worker = new ReadingExportWorker(repository, storage, readings, transactions, new SimpleMeterRegistry());
    }

    @BeforeEach
    void resetJobs() { jdbc.execute("TRUNCATE artifact, reading_export_job"); }

    @AfterAll
    void cleanupSchema() throws Exception {
        stopSchedulers();
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        if (Files.exists(directory)) try (var paths = Files.walk(directory)) {
            for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }

    AuthenticatedUser actor() {
        return new AuthenticatedUser(USER, UUID.randomUUID(), "export-test", "Test", Set.of(RoleCode.DEVICE_MANAGER), RoleCode.DEVICE_MANAGER.permissions(), false);
    }

    Request request(int days) { return request(days, "CSV"); }

    Request request(int days, String format) {
        var end = readings.channels(DEVICE).availableEnd();
        return new Request(end.minusSeconds(days * 86400L), end, List.of("T1", "M1"), "RAW_HOURLY", format);
    }

    @Test
    void listsScopesAndStatesWithoutRestrictingSharedOperationalMetadata() {
        var other = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "other", "Other", Set.of(RoleCode.VIEWER), RoleCode.VIEWER.permissions(), false);
        var first = service.create(DEVICE, request(1), "list-first", actor());
        var second = service.create(DEVICE, request(1), "list-second", actor());
        service.cancel(second.id(), actor());
        assertThat(service.list(actor(), "mine", null, null, 25).items()).extracting(item -> item.job().id()).containsExactly(second.id(), first.id());
        var active = service.list(actor(), "mine", "ACTIVE", null, 25);
        assertThat(active.items()).extracting(item -> item.job().id()).containsExactly(first.id());
        assertThat(active.activeCount()).isEqualTo(1);
        assertThat(active.items().getFirst().deviceName()).isNotBlank();
        assertThat(service.list(actor(), "mine", "CANCELLED", null, 25).activeCount()).isEqualTo(1);
        assertThat(service.list(other, "mine", null, null, 25).items()).isEmpty();
        assertThat(service.list(other, "mine", null, null, 25).activeCount()).isZero();
        assertThat(service.list(other, "all", null, null, 25).items()).hasSize(2);
        worker.runOnce();
        assertThat(service.list(actor(), "all", "SUCCEEDED", null, 25).items().getFirst().job().artifact()).isNotNull();
        assertThat(service.list(actor(), "all", null, null, 25).activeCount()).isZero();
    }

    @Test
    void jobKeysetHandlesEqualTimestampsAndNewInsertionsAndBindsFiltersAndUser() {
        var ids = new java.util.HashSet<UUID>();
        for (int i=0; i<7; i++) ids.add(service.create(DEVICE, request(1), "page-"+i, actor()).id());
        jdbc.update("UPDATE reading_export_job SET queued_at='2026-09-01T00:00:00Z'");
        var page = service.list(actor(), "mine", null, null, 2);
        assertThat(page.nextCursor()).isNotNull();
        String cursor = page.nextCursor();
        var seen = new java.util.ArrayList<UUID>();
        page.items().forEach(item -> seen.add(item.job().id()));
        var newest = service.create(DEVICE, request(1), "after-page", actor());
        while (cursor != null) {
            page = service.list(actor(), "mine", null, cursor, 2);
            page.items().forEach(item -> seen.add(item.job().id()));
            cursor = page.nextCursor();
        }
        assertThat(seen).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(ids).doesNotContain(newest.id());
        assertThat(service.list(actor(), "mine", null, null, 2).items().getFirst().job().id()).isEqualTo(newest.id());
        final var token = service.list(actor(), "mine", null, null, 2).nextCursor();
        assertThatThrownBy(() -> service.list(actor(), "all", null, token, 2)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INVALID_CURSOR"));
        assertThatThrownBy(() -> service.list(actor(), "mine", "ACTIVE", token, 2)).isInstanceOf(ApiException.class);
        var other = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "other", "Other", Set.of(RoleCode.VIEWER), RoleCode.VIEWER.permissions(), false);
        assertThatThrownBy(() -> service.list(other, "mine", null, token, 2)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.list(actor(), "mine", null, "invalid", 2)).isInstanceOf(ApiException.class);
    }

    @Test
    void jobsApiRequiresReadPermissionAndValidatesFilters() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var principal = actor();
        var auth = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("readings.read")));
        service.create(DEVICE, request(1), "api-list", actor());
        mvc.perform(get("/api/v1/jobs").with(anonymous())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/jobs").with(user("no-read").authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("reports.download"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/jobs").with(authentication(auth))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].job.requestedBy").value(USER.toString()))
                .andExpect(jsonPath("$.items[0].deviceName").isNotEmpty()).andExpect(jsonPath("$.activeCount").value(1))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
        for (String query : List.of("scope=unknown", "state=unknown", "limit=0", "limit=101", "cursor=garbage"))
            mvc.perform(get("/api/v1/jobs?"+query).with(authentication(auth))).andExpect(status().isUnprocessableEntity());
        var forced = new AuthenticatedUser(USER, UUID.randomUUID(), "export-test", "Test", principal.roles(), principal.permissions(), true);
        var forcedAuth = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(forced, null, auth.getAuthorities());
        mvc.perform(get("/api/v1/jobs").with(authentication(forcedAuth))).andExpect(status().isForbidden());
    }

    @Test
    void signalsOnlyCommittedChangesAndIncludesArtifactRetention() {
        var actor = actor();
        long before = signal("ALL");
        transactions.execute(status -> { status.setRollbackOnly(); service.create(DEVICE, request(1), "rolled-back", actor); return null; });
        assertThat(signal("ALL")).isEqualTo(before);
        var job = service.create(DEVICE, request(1), "signal", actor);
        assertThat(signal("ALL")).isEqualTo(before + 1);
        long own = signal(USER.toString());
        assertThat(signal(UUID.randomUUID().toString())).isZero();
        worker.runOnce();
        assertThat(signal(USER.toString())).isGreaterThan(own);
        long done = signal(USER.toString());
        jdbc.update("UPDATE artifact SET retain_until=now()-interval '1 day' WHERE job_id=?", job.id());
        assertThat(signal(USER.toString())).isEqualTo(done + 1);
        assertThat(jdbc.queryForObject("SELECT job_id FROM reading_export_signal WHERE scope_key=?", UUID.class, USER.toString())).isEqualTo(job.id());
    }

    private long signal(String scope) {
        return jdbc.query("SELECT revision FROM reading_export_signal WHERE scope_key=?", (rs, row) -> rs.getLong(1), scope).stream().findFirst().orElse(0L);
    }

    @Test
    void exportsFortyDaysAndAuditsTheVerifiedDownload() throws Exception {
        var job = service.create(DEVICE, request(40), "long-export", actor());
        assertThat(job.state()).isEqualTo("QUEUED");
        assertThat(job.progressTotal()).isEqualTo(960);
        worker.runOnce();
        var done = service.get(job.id());
        assertThat(done.state()).isEqualTo("SUCCEEDED");
        assertThat(done.progressCurrent()).isEqualTo(960);
        try (var input = service.download(done.artifact().id(), actor()).input()) {
            var csv = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(csv.split("\r\n")).hasSize(961);
            assertThat(csv).contains("SYNTHETIC", "NULL_VALUE", "MISSING_TIMESTAMP", "DEVICE_FLAGGED", ",0.00,\"OK\"");
        }
        assertThat(jdbc.queryForList("SELECT event_type FROM change_event WHERE entity_id = ?", String.class, job.id()))
                .containsExactlyInAnyOrder("READING_EXPORT_REQUESTED", "READING_EXPORT_SUCCEEDED", "READING_EXPORT_DOWNLOAD_REQUESTED");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outbox_event o JOIN change_event e
                    ON (o.payload->>'changeEventId')::uuid=e.id
                WHERE e.entity_id=? AND o.aggregate_type='READING_EXPORT'
                """, Long.class, job.id())).isEqualTo(3);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM change_event WHERE entity_id = ?", job.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test
    void durableXlsxMatchesAllPagesAndRejectsFormatReplayConflicts() throws Exception {
        var csv = request(40);
        var requested = new Request(csv.start(), csv.end(), csv.channels(), csv.resolution(), "XLSX");
        var job = service.create(DEVICE, requested, "xlsx-export", actor());
        assertThat(job.format()).isEqualTo("XLSX");
        assertThat(service.create(DEVICE, requested, "xlsx-export", actor()).id()).isEqualTo(job.id());
        assertThatThrownBy(() -> service.create(DEVICE, csv, "xlsx-export", actor()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("IDEMPOTENCY_KEY_REUSED"));
        worker.runOnce();
        var done = service.get(job.id());
        assertThat(done.state()).isEqualTo("SUCCEEDED");
        assertThat(done.artifact().filename()).endsWith(".xlsx");
        assertThat(done.progressCurrent()).isEqualTo(960);
        try (var input = service.download(done.artifact().id(), actor()).input();
             var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook(input)) {
            var sheet = workbook.getSheet("Показания");
            assertThat(sheet.getLastRowNum()).isEqualTo(960);
            String cursor = null;
            int index = 1;
            do {
                var page = readings.exportPage(done.query(), cursor, done.sourceSnapshot().source().mappingVersion());
                for (var row : page.items()) {
                    var actual = sheet.getRow(index++);
                    assertThat(actual.getCell(0).getStringCellValue()).isEqualTo(row.timestamp().toString());
                    assertThat(actual.getCell(4).getStringCellValue()).isEqualTo("SYNTHETIC");
                    int column = 8;
                    for (var channel : done.query().channels()) {
                        var value = row.values().get(channel);
                        var cell = actual.getCell(column++);
                        if (value.value() == null) assertThat(cell.getCellType()).isEqualTo(org.apache.poi.ss.usermodel.CellType.BLANK);
                        else assertThat(java.math.BigDecimal.valueOf(cell.getNumericCellValue())).isEqualByComparingTo(value.value());
                        assertThat(actual.getCell(column++).getStringCellValue()).isEqualTo(value.quality().name());
                    }
                }
                cursor = page.nextCursor();
            } while (cursor != null);
            assertThat(index).isEqualTo(961);
        }
        var artifact = repository.artifact(done.artifact().id()).orElseThrow();
        assertThat(artifact.mediaType()).isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        assertThat(jdbc.queryForObject("SELECT artifact_type FROM artifact WHERE id=?", String.class, artifact.id())).isEqualTo("READING_XLSX");
        assertThat(service.create(DEVICE, requested, "xlsx-export", actor()).id()).isEqualTo(job.id());
        jdbc.update("UPDATE artifact SET retain_until = now() - interval '1 day' WHERE id=?", artifact.id());
        worker.maintain();
        assertThat(directory.resolve(artifact.relativePath())).doesNotExist();
        assertThat(service.get(job.id()).artifact().expired()).isTrue();
    }

    @Test
    void identicalReplaysReturnOriginalJobAndConflictingKeysAreRejected() {
        var request = request(7);
        var first = service.create(DEVICE, request, "replay", actor());
        var reordered = new Request(request.start(), request.end(), List.of("M1", "T1", "T1"), "RAW_HOURLY", "CSV");
        assertThat(service.create(DEVICE, reordered, "replay", actor()).id()).isEqualTo(first.id());
        assertThatThrownBy(() -> service.create(DEVICE, request(8), "replay", actor()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("IDEMPOTENCY_KEY_REUSED"));
        worker.runOnce();
        assertThat(service.create(DEVICE, request, "replay", actor()).state()).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reading_export_job", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM artifact", Integer.class)).isEqualTo(1);
    }

    @Test
    void concurrentWorkersClaimOneJobOnlyOnce() {
        var job = service.create(DEVICE, request(1), "claim", actor());
        var a = CompletableFuture.supplyAsync(() -> transactions.execute(status -> repository.claim()));
        var b = CompletableFuture.supplyAsync(() -> transactions.execute(status -> repository.claim()));
        var claims = List.of(a.join(), b.join());
        assertThat(claims.stream().filter(java.util.Optional::isPresent).count()).isEqualTo(1);
        assertThat(service.get(job.id()).state()).isEqualTo("RUNNING");
        assertThat(repository.heartbeat(job.id(), UUID.randomUUID(), 1)).isFalse();
    }

    @Test
    void concurrentIdenticalRequestsCreateOneJob() {
        var request = request(1);
        var context = org.springframework.security.core.context.SecurityContextHolder.getContext();
        java.util.function.Supplier<Job> submit = () -> {
            org.springframework.security.core.context.SecurityContextHolder.setContext(context);
            try { return service.create(DEVICE, request, "concurrent-replay", actor()); }
            finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
        };
        var first = CompletableFuture.supplyAsync(submit);
        var second = CompletableFuture.supplyAsync(submit);
        assertThat(first.join().id()).isEqualTo(second.join().id());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reading_export_job", Integer.class)).isEqualTo(1);
    }

    @Test
    void cancelsOnlyQueuedOwnedJobsAndDoesNotGenerateAnArtifact() {
        var queued = service.create(DEVICE, request(1), "cancel", actor());
        var other = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "other", "Other", Set.of(RoleCode.DEVICE_MANAGER), RoleCode.DEVICE_MANAGER.permissions(), false);
        assertThatThrownBy(() -> service.cancel(queued.id(), other)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.status().value()).isEqualTo(403));
        assertThat(service.cancel(queued.id(), actor()).state()).isEqualTo("CANCELLED");
        assertThat(service.cancel(queued.id(), actor()).state()).isEqualTo("CANCELLED");
        worker.runOnce();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM artifact", Integer.class)).isZero();
        var running = service.create(DEVICE, request(1), "running", actor());
        transactions.execute(status -> repository.claim());
        assertThatThrownBy(() -> service.cancel(running.id(), actor())).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo("EXPORT_NOT_CANCELLABLE"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"CSV", "XLSX"})
    void failsChangedSourceAndInterruptedJobsWithoutReplay(String format) {
        var changed = service.create(DEVICE, request(1, format), "changed", actor());
        jdbc.update("UPDATE reading_export_job SET source_snapshot = jsonb_set(source_snapshot, '{source,mappingVersion}', '\"old-mapping\"') WHERE id = ?", changed.id());
        worker.runOnce();
        assertThat(service.get(changed.id()).errorCode()).isEqualTo("READING_SOURCE_CHANGED");
        var interrupted = service.create(DEVICE, request(1, format), "interrupted", actor());
        transactions.execute(status -> repository.claim());
        jdbc.update("UPDATE reading_export_job SET heartbeat_at = now() - interval '6 minutes' WHERE id = ?", interrupted.id());
        worker.runOnce();
        assertThat(service.get(interrupted.id()).errorCode()).isEqualTo("EXPORT_INTERRUPTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM artifact", Integer.class)).isZero();
    }

    @Test
    void rejectsRevokedPermissionsAndOversizedOrUnsupportedExports() {
        assertThatThrownBy(() -> service.create(DEVICE, request(367), "too-large", actor()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("EXPORT_RANGE_TOO_LARGE"));
        var requested = request(1);
        assertThatThrownBy(() -> service.create(DEVICE, new Request(requested.start(), requested.end(), requested.channels(), "RAW_HOURLY", "PDF"), "format", actor()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("EXPORT_FORMAT_UNSUPPORTED"));
        var job = service.create(DEVICE, request(1), "revoked", actor());
        jdbc.update("UPDATE app_user SET enabled = false WHERE id = ?", USER);
        try {
            worker.runOnce();
            assertThat(service.get(job.id()).errorCode()).isEqualTo("EXPORT_PERMISSION_REVOKED");
            assertThatThrownBy(() -> service.create(DEVICE, request(1), "revoked-create", actor())).isInstanceOf(ApiException.class);
        } finally { jdbc.update("UPDATE app_user SET enabled = true WHERE id = ?", USER); }
    }

    @Test
    @WithMockUser(authorities = "readings.read")
    void serviceBoundaryPreventsCreationAndDownloadsWithoutPermissions() {
        assertThatThrownBy(() -> service.create(DEVICE, request(1), "forbidden", actor())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.download(UUID.randomUUID(), actor())).isInstanceOf(AccessDeniedException.class);
        assertThat(service.recent(DEVICE)).isEmpty();
    }

    @Test
    void retentionRemovesExpiredBytesButPreservesHashesAndJobMetadata() {
        var job = service.create(DEVICE, request(1), "retention", actor());
        worker.runOnce();
        var done = service.get(job.id());
        jdbc.update("UPDATE artifact SET retain_until = now() - interval '1 day' WHERE id = ?", done.artifact().id());
        assertThatThrownBy(() -> service.download(done.artifact().id(), actor())).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo("ARTIFACT_EXPIRED"));
        worker.maintain();
        assertThat(service.get(job.id()).artifact().expired()).isTrue();
        assertThat(service.get(job.id()).artifact().sha256()).isEqualTo(done.artifact().sha256());
        assertThat(directory.resolve(repository.artifact(done.artifact().id()).orElseThrow().relativePath())).doesNotExist();
    }

    @Test
    void storageFailureFailsJobWithoutPublishingAnArtifact() throws Exception {
        Files.createDirectories(directory);
        var blocked = Files.writeString(directory.resolve("blocked-volume"), "not a directory");
        var inaccessible = new ArtifactStorage(new ExportProperties(blocked.toString(), 365), clock);
        var failingWorker = new ReadingExportWorker(repository, inaccessible, readings, transactions, new SimpleMeterRegistry());
        var job = service.create(DEVICE, request(1), "storage-failure", actor());
        failingWorker.runOnce();
        assertThat(service.get(job.id()).errorCode()).isEqualTo("EXPORT_GENERATION_FAILED");
        assertThat(service.get(job.id()).resultSummary()).doesNotContain(blocked.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM artifact", Integer.class)).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"CSV", "XLSX"})
    void apiEnforcesCsrfPermissionsValidationAndDownloadHeaders(String format) throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var principal = actor();
        var auth = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal, null,
                principal.permissions().stream().map(org.springframework.security.core.authority.SimpleGrantedAuthority::new).toList());
        var path = "/api/v1/devices/" + DEVICE + "/reading-exports";
        var body = json.writeValueAsString(request(2, format));
        mvc.perform(get(path).with(anonymous())).andExpect(status().isUnauthorized());
        mvc.perform(post(path).with(authentication(auth)).header("Idempotency-Key", "csrf")
                .contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post(path).with(user("viewer").authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("readings.read")))
                .with(csrf()).header("Idempotency-Key", "viewer").contentType("application/json").content(body))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(post(path).with(authentication(auth)).with(csrf()).contentType("application/json").content(body))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"));
        mvc.perform(post(path).with(authentication(auth)).with(csrf()).header("Idempotency-Key", "body")
                .contentType("application/json").content("{\"start\":\"invalid\"}"))
                .andExpect(status().isUnprocessableEntity());
        var response = mvc.perform(post(path).with(authentication(auth)).with(csrf()).header("Idempotency-Key", "api-export")
                .contentType("application/json").content(body)).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.state").value("QUEUED")).andExpect(jsonPath("$.format").value(format)).andReturn();
        var id = UUID.fromString(json.readTree(response.getResponse().getContentAsString()).get("id").asString());
        worker.runOnce();
        var artifact = repository.find(id).orElseThrow().job().artifact();
        mvc.perform(get("/api/v1/artifacts/" + artifact.id() + "/download").with(authentication(auth)))
                .andExpect(status().isOk()).andExpect(header().string("X-Artifact-SHA256", artifact.sha256()))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"" + artifact.filename() + "\""))
                .andExpect(content().contentTypeCompatibleWith(format.equals("CSV") ? "text/csv" : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        mvc.perform(get("/api/v1/artifacts/" + artifact.id() + "/download")
                .with(user("no-download").authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("readings.read"))))
                .andExpect(status().isForbidden());
    }
}
