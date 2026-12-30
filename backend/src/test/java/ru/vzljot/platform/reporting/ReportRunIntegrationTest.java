package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import ru.vzljot.platform.integration.VzljotSqlConnection;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false",
    "app.tgk01.comparison-enabled=true", "app.tgk01.poll-delay-ms=3600000", "app.tgk01.dispatch-delay-ms=3600000"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReportRunIntegrationTest extends IsolatedSchemaTest {
    private static final String SCHEMA = "report_run_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PATH = "/api/v1/report-runs";
    private static final Path DIRECTORY = Path.of("target", SCHEMA).toAbsolutePath();
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired WebApplicationContext context;
    @Autowired ReportRunWorker worker;
    @Autowired ReportScheduleDispatcher dispatcher;
    @Autowired Clock clock;
    @Autowired ArtifactStorage storage;
    @Autowired ReportRunRepository repository;
    @MockitoBean VzljotSqlConnection source;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv("TEST_POSTGRES_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("TEST_POSTGRES_PASSWORD"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("app.exports.directory", DIRECTORY::toString);
    }

    @AfterAll void cleanup() throws Exception {
        stopSchedulers();
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        if (Files.exists(DIRECTORY)) try (var paths = Files.walk(DIRECTORY)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }

    @Test
    void queuesFrozenInputsAndPublishesOwnerScopedPartialReportWithManifest() throws Exception {
        var reads = fixture();
        var owner = authentication(actor("report-run-owner"));
        var other = authentication(actor("report-run-other"));
        var profile = jdbc.queryForObject("SELECT id FROM report_profile WHERE code='TGK01'", UUID.class);
        var input = Map.of("profileId", profile, "start", "2026-10-01", "endInclusive", "2026-10-31",
            "settings", Map.of("report.contract", "FIXTURE"));
        var payload = json.writeValueAsString(input);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get(PATH + "/availability").with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.comparisonEnabled").value(true));
        var result = mvc.perform(post(PATH).with(owner).with(csrf()).header("Idempotency-Key", "same-input")
                .contentType("application/json").content(payload))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.state").value("QUEUED"))
            .andExpect(jsonPath("$.totalItems").value(3)).andReturn().getResponse();
        var run = json.readTree(result.getContentAsString());
        var id = UUID.fromString(run.path("id").asText());
        var link = PATH + "/" + id;
        assertThat(result.getHeader("Location")).isEqualTo(link);
        mvc.perform(post(PATH).with(owner).with(csrf()).header("Idempotency-Key", "same-input")
                .contentType("application/json").content(payload))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.id").value(id.toString()));
        mvc.perform(post(PATH).with(owner).with(csrf()).header("Idempotency-Key", "same-input")
                .contentType("application/json").content(payload.replace("FIXTURE", "DIFFERENT")))
            .andExpect(status().isConflict());
        assertThat(reads.get()).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE report_run SET inputs_json='{}' WHERE id=?", id))
            .isInstanceOf(DataAccessException.class);
        mvc.perform(get(link).with(other)).andExpect(status().isNotFound());
        mvc.perform(get(link + "/download").with(other)).andExpect(status().isNotFound());
        mvc.perform(get(PATH).with(other)).andExpect(jsonPath("$.length()").value(0));

        worker.runOnce();
        mvc.perform(get(link).with(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("PARTIAL"));
        var archive = mvc.perform(get(link + "/download").with(owner)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(archive.getHeader("X-Artifact-SHA256")).isEqualTo(Sha256.hex(archive.getContentAsByteArray()));
        var files = new HashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive.getContentAsByteArray()))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                files.put(entry.getName(), zip.readAllBytes());
            }
        }
        assertThat(files).containsOnlyKeys("items/11.txt", "items/12.txt", "manifest.json");
        var manifest = json.readTree(files.get("manifest.json"));
        assertThat(manifest.path("inputsSha256").asText()).isEqualTo(run.path("inputsSha256").asText());
        assertThat(manifest.path("items").get(0).path("sha256").asText()).isEqualTo(Sha256.hex(files.get("items/11.txt")));
        assertThat(manifest.path("items").get(0).path("referenceFilename"))
            .isEqualTo(manifest.path("items").get(1).path("referenceFilename"));
        assertThat(manifest.path("items").get(2).path("errorCode").asText()).isEqualTo("REPORT_ITEM_UNSUPPORTED_OR_INVALID");
        assertThat(reads.get()).isEqualTo(1);

        var manifestResponse = mvc.perform(get(link + "/manifest").with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.profileId").value(profile.toString())).andReturn().getResponse();
        assertThat(manifestResponse.getContentAsByteArray()).isEqualTo(files.get("manifest.json"));
        assertThat(manifestResponse.getHeader("X-Artifact-SHA256")).isEqualTo(Sha256.hex(files.get("manifest.json")));
        var item = mvc.perform(get(link + "/items/11/download").with(owner)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(item.getContentAsByteArray()).isEqualTo(files.get("items/11.txt"));
        assertThat(item.getHeader("X-Artifact-SHA256")).isEqualTo(Sha256.hex(files.get("items/11.txt")));
        mvc.perform(get(link + "/items/13/download").with(owner)).andExpect(status().isNotFound());
        mvc.perform(get(link + "/items/11/download").with(other)).andExpect(status().isNotFound());
        mvc.perform(get(link + "/manifest").with(other)).andExpect(status().isNotFound());
        assertThatThrownBy(() -> jdbc.update("UPDATE report_run_manifest SET content=content WHERE run_id=?", id))
            .isInstanceOf(DataAccessException.class);
    }

    @Test
    void readsManifestFromLegacyArchiveWithoutAManifestRow() throws Exception {
        var identity = actor("report-run-legacy");
        var owner = ((AuthenticatedUser) identity.getPrincipal()).userId();
        var profile = jdbc.queryForObject("SELECT id FROM report_profile WHERE code='TGK01'", UUID.class);
        var run = repository.create(owner, profile, "legacy", "a".repeat(64), "{}", Sha256.hex("{}"), 1);
        var claim = repository.claim().orElseThrow();
        byte[] original = json.writeValueAsBytes(Map.of("runId", run.id(), "items", java.util.List.of()));
        var temporary = storage.temporary(run.id(), claim.token());
        try (var zip = new ZipOutputStream(Files.newOutputStream(temporary))) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(original);
            zip.closeEntry();
        }
        var artifact = storage.publishTgk01(run.id(), temporary);
        assertThat(repository.complete(claim, "SUCCEEDED", null, null)).isTrue();
        jdbc.update("""
            INSERT INTO report_run_artifact(id,run_id,relative_path,filename,size_bytes,sha256,created_at,retain_until)
            VALUES (?,?,?,?,?,?,?,?)
            """, artifact.id(), run.id(), artifact.relativePath(), artifact.filename(), artifact.sizeBytes(), artifact.sha256(),
            java.sql.Timestamp.from(artifact.createdAt()), java.sql.Timestamp.from(artifact.retainUntil()));
        assertThat(repository.manifest(run.id())).isEmpty();
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var response = mvc.perform(get(PATH + "/" + run.id() + "/manifest").with(authentication(identity)))
            .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentAsByteArray()).isEqualTo(original);
        assertThat(response.getHeader("X-Artifact-SHA256")).isEqualTo(Sha256.hex(original));
    }

    @Test
    void invalidatesInterruptedAndCancelledClaims() {
        var owner = ((AuthenticatedUser) actor("report-run-recovery").getPrincipal()).userId();
        var profile = jdbc.queryForObject("SELECT id FROM report_profile WHERE code='TGK01'", UUID.class);
        var interrupted = repository.create(owner, profile, "interrupted", "a".repeat(64), "{}", Sha256.hex("{}"), 1);
        var lost = repository.claim().orElseThrow();
        jdbc.update("UPDATE report_run SET lease_until=now()-interval '1 second' WHERE id=?", interrupted.id());
        repository.recover();
        assertThat(repository.find(interrupted.id(), owner).orElseThrow().errorCode()).isEqualTo("REPORT_INTERRUPTED");
        assertThat(repository.complete(lost, "SUCCEEDED", null, null)).isFalse();

        var cancelled = repository.create(owner, profile, "cancelled", "b".repeat(64), "{}", Sha256.hex("{}"), 1);
        var cancelledClaim = repository.claim().orElseThrow();
        assertThat(repository.cancel(cancelled.id(), owner)).isTrue();
        assertThat(repository.heartbeat(cancelledClaim)).isFalse();
        assertThat(repository.find(cancelled.id(), owner).orElseThrow().state()).isEqualTo("CANCELLED");
    }

    @Test
    void savesDispatchedSchedulesOnceAndPinsTheOccurrenceAndPeriod() throws Exception {
        fixture();
        var owner = authentication(actor("schedule-owner"));
        var other = authentication(actor("schedule-other"));
        var profile = jdbc.queryForObject("SELECT id FROM report_profile WHERE code='TGK01'", UUID.class);
        var rule = Map.of("timeZone", "Europe/Moscow", "runTime", "09:00", "dayOfMonth", 1);
        var input = Map.of("profileId", profile, "name", "Monthly comparison", "rule", rule,
            "settings", Map.of("report.contract", "ORIGINAL"));
        String base = "/api/v1/report-schedules";
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var created = mvc.perform(post(base).with(owner).with(csrf()).contentType("application/json")
                .content(json.writeValueAsBytes(input)))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.enabled").value(false))
            .andExpect(jsonPath("$.version").value(1)).andReturn().getResponse();
        var id = UUID.fromString(json.readTree(created.getContentAsByteArray()).path("id").asText());
        String path = base + "/" + id;
        mvc.perform(get(base).with(other)).andExpect(jsonPath("$.schedules.length()").value(0));
        mvc.perform(post(path + "/enable").with(other).with(csrf()).contentType("application/json").content("{\"version\":1}"))
            .andExpect(status().isNotFound());
        mvc.perform(post(path + "/enable").with(owner).with(csrf()).contentType("application/json").content("{\"version\":1}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.next.runAt").exists());
        mvc.perform(put(path).with(owner).with(csrf()).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("version", 1, "schedule", input))))
            .andExpect(status().isConflict());
        var changed = new HashMap<>(input);
        changed.put("settings", Map.of("report.contract", "REVISED"));
        mvc.perform(put(path).with(owner).with(csrf()).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("version", 2, "schedule", changed))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3));

        var zone = ZoneId.of("Europe/Moscow");
        var forthcoming = Tgk01MonthlySchedule.preview(clock.instant(), 1, LocalTime.of(9, 0), zone).getFirst();
        var nominal = forthcoming.periodEndExclusive().minusMonths(1);
        var occurrence = nominal.atTime(9, 0).atZone(zone).toInstant();
        jdbc.update("UPDATE report_schedule SET next_run_at=?,next_period_start=?,next_period_end_exclusive=? WHERE id=?",
            Timestamp.from(occurrence), nominal.minusMonths(1), nominal, id);
        try (var executors = Executors.newFixedThreadPool(2)) {
            var first = executors.submit(dispatcher::dispatch);
            var second = executors.submit(dispatcher::dispatch);
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        dispatcher.dispatch();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM report_run WHERE schedule_id=?", Long.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT next_run_at FROM report_schedule WHERE id=?", Timestamp.class, id).toInstant())
            .isEqualTo(forthcoming.runAt());
        assertThat(jdbc.queryForObject("SELECT scheduled_for FROM report_run WHERE schedule_id=?", Timestamp.class, id).toInstant())
            .isEqualTo(occurrence);
        var frozen = json.readTree(jdbc.queryForObject("SELECT inputs_json FROM report_run WHERE schedule_id=?", String.class, id));
        assertThat(frozen.path("settings").path("report.contract").asText()).isEqualTo("REVISED");
        assertThat(frozen.path("start").asText()).isEqualTo(nominal.minusMonths(1).toString());
        assertThat(frozen.path("endInclusive").asText()).isEqualTo(nominal.minusDays(1).toString());

        worker.runOnce();
        var runId = jdbc.queryForObject("SELECT id FROM report_run WHERE schedule_id=?", UUID.class, id);
        mvc.perform(get(PATH + "/" + runId + "/manifest").with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.scheduleId").value(id.toString()));
        mvc.perform(post(path + "/disable").with(owner).with(csrf()).contentType("application/json").content("{\"version\":3}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.next").doesNotExist());
    }

    @Test
    void retainsDueOccurrenceAcrossSourceRetryAndDisablesAfterRoleRevocation() {
        var actor = (AuthenticatedUser) actor("schedule-revocation").getPrincipal();
        var profile = jdbc.queryForObject("SELECT id FROM report_profile WHERE code='TGK01'", UUID.class);
        var id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO report_schedule(id,owner_id,profile_id,name,day_of_month,run_time,time_zone,selection_json,settings_json,
                enabled,version,next_run_at,next_period_start,next_period_end_exclusive,created_at,updated_at)
            VALUES (?,?,?,'Retry fixture',1,time '09:00','Europe/Moscow','[]','{}',
                true,1,now()-interval '1 day',date '2026-10-01',date '2026-11-01',now(),now())
            """, id, actor.userId(), profile);
        when(source.read(any())).thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
            "VZLJOT_READ_BUSY", "Fixture"));
        dispatcher.dispatch();
        assertThat(jdbc.queryForObject("SELECT error_code FROM report_schedule WHERE id=?", String.class, id))
            .isEqualTo("VZLJOT_READ_BUSY");
        assertThat(jdbc.queryForObject("SELECT retry_at IS NOT NULL FROM report_schedule WHERE id=?", Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM report_run WHERE schedule_id=?", Long.class, id)).isZero();
        jdbc.update("DELETE FROM user_role WHERE user_id=?", actor.userId());
        jdbc.update("UPDATE report_schedule SET retry_at=now()-interval '1 second' WHERE id=?", id);
        dispatcher.dispatch();
        assertThat(jdbc.queryForObject("SELECT enabled FROM report_schedule WHERE id=?", Boolean.class, id)).isFalse();
        assertThat(jdbc.queryForObject("SELECT error_code FROM report_schedule WHERE id=?", String.class, id))
            .isEqualTo("REPORT_PERMISSION_REVOKED");
    }

    private AtomicInteger fixture() throws Exception {
        var captures = new AtomicInteger();
        var connection = mock(Connection.class);
        when(source.read(any())).thenAnswer(call -> call.<VzljotSqlConnection.ReadOperation<?>>getArgument(0).run(connection));
        when(connection.prepareStatement(anyString())).thenAnswer(call -> {
            String sql = call.getArgument(0);
            var statement = mock(PreparedStatement.class);
            var rows = mock(ResultSet.class);
            when(statement.executeQuery()).thenReturn(rows);
            if (sql.contains("dbo.EquipTGK01")) {
                captures.incrementAndGet();
                var cursor = new AtomicInteger();
                when(rows.next()).thenAnswer(ignored -> cursor.incrementAndGet() <= 3);
                when(rows.getInt(1)).thenAnswer(ignored -> cursor.get() + 10);
                when(rows.getInt(2)).thenAnswer(ignored -> cursor.get() + 100);
                when(rows.getString(3)).thenReturn("Same name");
                when(rows.getString(4)).thenAnswer(ignored -> cursor.get() < 3 ? "ТВ7" : "Unknown");
                when(rows.getString(5)).thenReturn("СИ-1");
            } else {
                var metadata = mock(ResultSetMetaData.class);
                when(metadata.getColumnCount()).thenReturn(20);
                when(rows.getMetaData()).thenReturn(metadata);
                when(rows.next()).thenReturn(true, false);
                when(rows.getString(1)).thenReturn("01.10.2026");
                when(rows.getString(2)).thenReturn("1");
            }
            return statement;
        });
        return captures;
    }

    @Test
    void listsOwnerJobsWithDefaultScopeStateFilterLimitAndKeysetCursor() throws Exception {
        var ownerToken = actor("report-jobs-owner");
        var otherToken = actor("report-jobs-other");
        var owner = authentication(ownerToken);
        var other = authentication(otherToken);
        var ownerId = ((AuthenticatedUser) ownerToken.getPrincipal()).userId();
        var otherId = ((AuthenticatedUser) otherToken.getPrincipal()).userId();
        var profile = jdbc.queryForObject("SELECT id FROM report_profile WHERE code='TGK01'", UUID.class);
        var hash = "a".repeat(64);
        UUID queued = UUID.randomUUID(), running = UUID.randomUUID(), done = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO report_run(id,profile_id,requested_by,request_key,request_sha256,inputs_json,inputs_sha256,total_items,state,queued_at)
            SELECT id, ?, ?, id::text, ?, '{}', ?, 1, 'QUEUED', now()
              FROM (VALUES (?::uuid), (?::uuid), (?::uuid)) AS fixtures(id)
            """, profile, ownerId, hash, hash, queued, running, done);
        var foreign = repository.create(otherId, profile, "foreign", hash, "{}", hash, 1);
        try {
            jdbc.update("UPDATE report_run SET state='PARTIAL', finished_at=now() WHERE id=?", done);
            jdbc.update("UPDATE report_run SET state='RUNNING',claim_token=?,started_at=now(),lease_until=now()+interval '1 hour' WHERE id=?",
                UUID.randomUUID(), running);
            var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            var first = mvc.perform(get(PATH + "/jobs").with(owner).param("limit", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.activeCount").value(2))
                .andExpect(jsonPath("$.items.length()").value(2)).andReturn().getResponse();
            var page1 = json.readTree(first.getContentAsString());
            var cursor = page1.path("nextCursor").asText();
            assertThat(cursor).isNotBlank();
            var second = mvc.perform(get(PATH + "/jobs").with(owner).param("limit", "2").param("cursor", cursor))
                .andExpect(status().isOk()).andExpect(jsonPath("$.activeCount").value(2))
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andReturn().getResponse();
            var page2 = json.readTree(second.getContentAsString());
            var seen = new java.util.ArrayList<String>();
            page1.path("items").forEach(i -> seen.add(i.path("id").asText()));
            page2.path("items").forEach(i -> seen.add(i.path("id").asText()));
            assertThat(seen).containsExactlyInAnyOrder(queued.toString(), running.toString(), done.toString())
                .isSortedAccordingTo(Comparator.reverseOrder());
            mvc.perform(get(PATH + "/jobs").with(owner).param("state", "ACTIVE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2));
            mvc.perform(get(PATH + "/jobs").with(owner).param("state", "PARTIAL"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.activeCount").value(2))
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].id").value(done.toString()));
            mvc.perform(get(PATH + "/jobs").with(other).param("cursor", cursor)).andExpect(status().isUnprocessableEntity());
            mvc.perform(get(PATH + "/jobs").with(owner).param("state", "ACTIVE").param("cursor", cursor))
                .andExpect(status().isUnprocessableEntity());
            mvc.perform(get(PATH + "/jobs").with(owner).param("cursor", "broken"))
                .andExpect(status().isUnprocessableEntity());
            mvc.perform(get(PATH + "/jobs").with(owner).param("state", "BOGUS")).andExpect(status().isUnprocessableEntity());
            mvc.perform(get(PATH + "/jobs").with(owner).param("scope", "all")).andExpect(status().isUnprocessableEntity());
            mvc.perform(get(PATH + "/jobs").with(owner).param("limit", "0")).andExpect(status().isUnprocessableEntity());
            mvc.perform(get(PATH + "/jobs").with(owner).param("limit", "101")).andExpect(status().isUnprocessableEntity());
        } finally {
            repository.cancel(queued, ownerId);
            repository.cancel(running, ownerId);
            repository.cancel(done, ownerId);
            repository.cancel(foreign.id(), otherId);
        }
    }

    private UsernamePasswordAuthenticationToken actor(String username) {
        var userId = UUID.randomUUID();
        var session = UUID.randomUUID();
        var role = RoleCode.REPORT_MANAGER;
        jdbc.update("""
            INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at)
            VALUES (?,?,?,'unused',false,now(),now(),now())
            """, userId, username, username);
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,?,now())", userId, role.name());
        jdbc.update("""
            INSERT INTO application_session(id,token_hash,user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at)
            VALUES (?,?,?,now(),now(),now()+interval '1 hour',now()+interval '2 hours')
            """, session, Sha256.hex(session.toString()), userId);
        return UsernamePasswordAuthenticationToken.authenticated(
            new AuthenticatedUser(userId, session, username, username, Set.of(role), role.permissions(), false),
            null, role.permissions().stream().map(SimpleGrantedAuthority::new).toList());
    }
}
