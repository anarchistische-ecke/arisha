package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false",
    "app.verification.confirmation-enabled=true", "app.verification.command-poll-delay-ms=3600000",
    "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@Import(VerificationPreviewIntegrationTest.ConfirmationFixture.class)
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VerificationPreviewIntegrationTest extends IsolatedSchemaTest {
    private static final String SCHEMA = "verification_preview_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PATH = "/api/v1/bulk-verification-preview";
    private static final String JOBS = "/api/v1/bulk-verification-jobs";
    @Autowired JdbcTemplate jdbc;
    @Autowired VerificationPreviewJobs jobs;
    @Autowired ObjectMapper json;
    @Autowired WebApplicationContext context;
    @Autowired PasswordEncoder passwords;
    @Autowired ConfirmationFixture fixture;
    @Autowired VerificationCommandWorker worker;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }

    @Test
    void classifiesRowsAndBindsHashesToTheUploadAndObservedInventory() throws Exception {
        jdbc.update("UPDATE vz_device_ref SET name='Pump, A', serial='AB0007', next_verification_date='2027-05-01' WHERE external_device_id=1101");
        jdbc.update("UPDATE vz_device_ref SET name='Pump B', serial='АВ0007' WHERE external_device_id=1102");
        byte[] csv = ("\uFEFFname;serial;date\r\n\"Pump,\r\nA\";А В 0007;1.5.27\r\n"
            + "Unknown;AB0007;02.05.2027\r\nMissing;AB9999;01.05.2027\r\n"
            + "Invalid;AB0007;31.02.2027\r\n").getBytes(StandardCharsets.UTF_8);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        Supplier<MockHttpServletRequestBuilder> upload = () -> post(PATH).param("separator", "semicolon").param("hasHeader", "true")
            .contentType("text/csv").content(csv);
        mvc.perform(upload.get().with(user("viewer")).with(csrf())).andExpect(status().isForbidden());
        var authorized = user("report-fixture").authorities(new SimpleGrantedAuthority("verification.bulk"));
        mvc.perform(upload.get().with(authorized)).andExpect(status().isForbidden());
        var result = mvc.perform(upload.get().with(authorized).with(csrf())).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.sourceSha256").value(Sha256.hex(csv)))
            .andExpect(jsonPath("$.counts.VALID").value(1)).andExpect(jsonPath("$.counts.MISSING").value(1))
            .andExpect(jsonPath("$.counts.AMBIGUOUS").value(1)).andExpect(jsonPath("$.counts.INVALID").value(1))
            .andExpect(jsonPath("$.rows[0].reason").value("UNCHANGED"))
            .andExpect(jsonPath("$.rows[0].device.serial").value("AB0007"))
            .andExpect(jsonPath("$.rows[1].row").value(4)).andReturn().getResponse().getContentAsString();
        var repeated = mvc.perform(upload.get().with(authorized).with(csrf())).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(repeated).path("previewSha256")).isEqualTo(json.readTree(result).path("previewSha256"));
        assertThat(jdbc.queryForObject("SELECT next_verification_date FROM vz_device_ref WHERE external_device_id=1101",
            LocalDate.class)).isEqualTo(LocalDate.of(2027, 5, 1));
        jdbc.update("UPDATE vz_device_ref SET next_verification_date='2027-05-02' WHERE external_device_id=1101");
        var newer = mvc.perform(upload.get().with(authorized).with(csrf())).andExpect(status().isOk())
            .andExpect(jsonPath("$.rows[0].reason").value("READY")).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(newer).path("previewSha256")).isNotEqualTo(json.readTree(result).path("previewSha256"));
        byte[] duplicate = "\"Pump, A\",AB0007,1.5.27\n\"Pump, A\",АВ0007,2.5.27\n".getBytes(StandardCharsets.UTF_8);
        mvc.perform(post(PATH).contentType("text/csv").content(duplicate).with(authorized).with(csrf()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.counts.INVALID").value(2))
            .andExpect(jsonPath("$.rows[0].reason").value("DUPLICATE_DEVICE_IN_UPLOAD"));
    }

    @Test
    void retainsImmutableOwnerScopedPreviewsAndPurgesOnlyExpiredPayloads() throws Exception {
        var owner = authentication(createActor("preview-owner"));
        var other = authentication(createActor("other-preview-owner"));
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        byte[] csv = "Equipment,not-listed,1.5.27\r\nSecond,also-unlisted,2.5.27\r\n"
            .getBytes(StandardCharsets.UTF_8);
        Supplier<MockHttpServletRequestBuilder> upload = () -> post(JOBS).header("Idempotency-Key", "retry-key")
            .contentType("text/csv").content(csv).with(owner).with(csrf());

        var created = mvc.perform(upload.get()).andExpect(status().isCreated())
            .andExpect(jsonPath("$.sourceSha256").value(Sha256.hex(csv)))
            .andExpect(jsonPath("$.totalRows").value(2)).andReturn().getResponse();
        var id = UUID.fromString(json.readTree(created.getContentAsString()).path("id").asText());
        var jobPath = JOBS + "/" + id;
        assertThat(created.getHeader("Location")).isEqualTo(jobPath);
        mvc.perform(upload.get()).andExpect(status().isCreated())
            .andExpect(content().json(created.getContentAsString()));
        mvc.perform(upload.get().param("hasHeader", "true")).andExpect(status().isConflict());
        mvc.perform(get(JOBS).with(owner)).andExpect(jsonPath("$[0].id").value(id.toString()));
        mvc.perform(get(jobPath + "/rows").with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.counts.MISSING").value(2))
            .andExpect(jsonPath("$.previewSha256").value(json.readTree(created.getContentAsString()).path("previewSha256").asText()));
        mvc.perform(get(jobPath + "/source").with(owner)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(header().string("X-Artifact-SHA256", Sha256.hex(csv))).andExpect(content().bytes(csv));
        mvc.perform(get(JOBS).with(other)).andExpect(content().json("[]"));
        for (String suffix : new String[]{"", "/rows", "/source"}) {
            mvc.perform(get(jobPath + suffix).with(other)).andExpect(status().isNotFound());
        }

        assertThatThrownBy(() -> jdbc.update("UPDATE bulk_verification_preview_job SET total_rows=1 WHERE id=?", id))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE bulk_verification_preview_payload SET preview_json='{}' WHERE job_id=?", id))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM bulk_verification_preview_payload WHERE job_id=?", id))
            .isInstanceOf(DataAccessException.class);

        var expired = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO bulk_verification_preview_job (id,owner_id,request_key,request_sha256,source_sha256,
                preview_sha256,payload_sha256,format,has_header,separator,total_rows,created_at,retain_until)
            SELECT ?,owner_id,'expired',request_sha256,source_sha256,preview_sha256,payload_sha256,format,
                has_header,separator,total_rows,now()-interval '2 days',now()-interval '1 day'
            FROM bulk_verification_preview_job WHERE id=?
            """, expired, id);
        jdbc.update("""
            INSERT INTO bulk_verification_preview_payload (job_id,source_bytes,preview_json)
            SELECT ?,source_bytes,preview_json FROM bulk_verification_preview_payload WHERE job_id=?
            """, expired, id);
        var expiredPath = JOBS + "/" + expired;
        mvc.perform(get(expiredPath + "/rows").with(owner)).andExpect(status().isGone());
        mvc.perform(get(expiredPath + "/source").with(owner)).andExpect(status().isGone());
        jobs.purgeExpired();
        assertThat(jdbc.queryForList("""
            SELECT payload.job_id FROM bulk_verification_preview_payload payload
            JOIN bulk_verification_preview_job job ON job.id=payload.job_id
            WHERE job.owner_id=(SELECT owner_id FROM bulk_verification_preview_job WHERE id=?)
            """, UUID.class, id)).containsExactly(id);
        mvc.perform(get(expiredPath).with(owner)).andExpect(status().isOk());
        mvc.perform(get(jobPath + "/source").with(owner)).andExpect(content().bytes(csv));
    }

    @Test
    void preparesAnImmutablePlanAndRejectsAChangedInventoryMatch() throws Exception {
        var owner = authentication(createActor("plan-owner"));
        var other = authentication(createActor("other-plan-owner"));
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        jdbc.update("""
            UPDATE vz_device_ref SET name='Planning fixture A', serial='PLAN-100',
                last_verification_date='2025-01-01',next_verification_date='2026-02-03'
            WHERE external_device_id=1101
            """);
        jdbc.update("""
            UPDATE vz_device_ref SET name='Planning fixture B', serial='PLAN-200',
                last_verification_date='2025-04-02',next_verification_date=NULL
            WHERE external_device_id=1102
            """);
        byte[] csv = ("device;serial;date\r\nPlanning fixture A;PLAN-100;01.05.2027\r\n"
            + "Planning fixture B;PLAN-200;02.05.2027\r\nUnknown;NO-MATCH;01.05.2027\r\n")
            .getBytes(StandardCharsets.UTF_8);
        var upload = mvc.perform(post(JOBS).with(owner).with(csrf()).header("Idempotency-Key", "upload-plan")
                .param("hasHeader", "true").param("separator", "semicolon").contentType("text/csv").content(csv))
            .andExpect(status().isCreated()).andReturn().getResponse();
        var preview = json.readTree(upload.getContentAsByteArray());
        var path = JOBS + "/" + preview.path("id").asText() + "/execution-plans";
        var input = json.writeValueAsString(java.util.Map.of("previewSha256", preview.path("previewSha256").asText()));
        Supplier<MockHttpServletRequestBuilder> prepare = () -> post(path)
            .contentType("application/json").content(input).with(csrf());

        MockHttpServletResponse result;
        try (var pool = Executors.newSingleThreadExecutor()) {
            var concurrent = pool.submit(() -> mvc.perform(prepare.get().with(owner).header("Idempotency-Key", "plan"))
                .andExpect(status().isCreated()).andReturn().getResponse());
            result = mvc.perform(prepare.get().with(owner).header("Idempotency-Key", "plan"))
                .andExpect(status().isCreated()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.sourceSha256").value(Sha256.hex(csv)))
                .andExpect(jsonPath("$.steps.length()").value(2))
                .andExpect(jsonPath("$.steps[0].row").value(2))
                .andExpect(jsonPath("$.steps[0].beforeLast").value("2025-01-01"))
                .andExpect(jsonPath("$.steps[0].afterLast").value("2026-02-03"))
                .andExpect(jsonPath("$.steps[0].afterNext").value("2027-05-01"))
                .andExpect(jsonPath("$.steps[1].afterLast").value("2025-04-02"))
                .andReturn().getResponse();
            assertThat(concurrent.get(20, TimeUnit.SECONDS).getContentAsByteArray())
                .isEqualTo(result.getContentAsByteArray());
        }
        var plan = json.readTree(result.getContentAsByteArray());
        var life = java.time.Duration.between(java.time.Instant.parse(plan.path("createdAt").asText()),
            java.time.Instant.parse(plan.path("expiresAt").asText()));
        assertThat(life).isEqualTo(java.time.Duration.ofMinutes(10));
        String location = result.getHeader("Location");
        mvc.perform(get(location).with(owner)).andExpect(status().isOk()).andExpect(content().bytes(result.getContentAsByteArray()));
        mvc.perform(get(location).with(other)).andExpect(status().isNotFound());

        assertThat(jdbc.queryForObject("SELECT next_verification_date FROM vz_device_ref WHERE external_device_id=1101",
            LocalDate.class)).isEqualTo(LocalDate.of(2026, 2, 3));
        var planId = UUID.fromString(plan.path("id").asText());
        assertThatThrownBy(() -> jdbc.update("UPDATE bulk_verification_execution_plan SET payload_json='{}' WHERE id=?", planId))
            .isInstanceOf(DataAccessException.class);
        jdbc.update("UPDATE vz_device_ref SET next_verification_date='2026-03-03' WHERE external_device_id=1101");
        mvc.perform(prepare.get().with(owner).header("Idempotency-Key", "plan"))
            .andExpect(status().isCreated()).andExpect(content().bytes(result.getContentAsByteArray()));
        mvc.perform(prepare.get().with(owner).header("Idempotency-Key", "new-plan"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERIFICATION_PREVIEW_CHANGED"));

        var expired = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO bulk_verification_execution_plan (id,preview_id,owner_id,request_key,preview_sha256,source_sha256,
                plan_sha256,payload_sha256,payload_json,created_at,expires_at,total_ready)
            SELECT ?,preview_id,owner_id,'expired-plan',preview_sha256,source_sha256,plan_sha256,payload_sha256,payload_json,
                now()-interval '20 minutes',now()-interval '10 minutes',total_ready
            FROM bulk_verification_execution_plan WHERE id=?
            """, expired, planId);
        mvc.perform(get(path + "/" + expired).with(owner)).andExpect(status().isGone());
    }

    @Test
    void acceptsAPlanOnlyWithAnApprovedContractAndOneUseReauthentication() throws Exception {
        var principal = createActor("confirm-owner");
        var owner = authentication(principal);
        var other = authentication(createActor("other-confirm-owner"));
        var actor = (AuthenticatedUser) principal.getPrincipal();
        String password = "confirmation test fixture password";
        jdbc.update("UPDATE app_user SET password_hash=? WHERE id=?", passwords.encode(password), actor.userId());
        jdbc.update("""
            UPDATE vz_device_ref SET name='Confirmation fixture ' || external_device_id,serial='CONFIRM-' || external_device_id,
                last_verification_date='2025-01-01',next_verification_date='2026-02-03'
            WHERE external_device_id BETWEEN 1101 AND 1104
            """);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var upload = mvc.perform(post(JOBS).with(owner).with(csrf()).header("Idempotency-Key", "confirmation-upload")
                .contentType("text/csv").content("""
                    Confirmation fixture 1101,CONFIRM-1101,01.05.2027
                    Confirmation fixture 1102,CONFIRM-1102,01.05.2027
                    Confirmation fixture 1103,CONFIRM-1103,01.05.2027
                    Confirmation fixture 1104,CONFIRM-1104,01.05.2027
                    """))
            .andExpect(status().isCreated()).andReturn().getResponse();
        var preview = json.readTree(upload.getContentAsByteArray());
        var path = JOBS + "/" + preview.path("id").asText();
        var prepared = mvc.perform(post(path + "/execution-plans").with(owner).with(csrf())
                .header("Idempotency-Key", "confirmation-plan").contentType("application/json")
                .content(json.writeValueAsString(Map.of("previewSha256", preview.path("previewSha256").asText()))))
            .andExpect(status().isCreated()).andReturn().getResponse();
        var plan = json.readTree(prepared.getContentAsByteArray());
        var planId = UUID.fromString(plan.path("id").asText());
        var planHash = plan.path("planSha256").asText();
        var reauthenticated = mvc.perform(post("/api/v1/session/reauthenticate").with(owner).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                    "password", password, "action", "verification.bulk.confirm:" + planId))))
            .andExpect(status().isOk()).andReturn().getResponse();
        var proof = json.readTree(reauthenticated.getContentAsByteArray()).path("proof").asText();
        var proofHash = Sha256.hex(proof);
        var reason = "Reviewed device verification record";
        var body = new VerificationConfirmations.Request(planId, planHash, reason, proof);
        var payload = json.writeValueAsString(body);
        Supplier<MockHttpServletRequestBuilder> confirm = () -> post(path + "/confirm").with(owner).with(csrf())
            .contentType("application/json");

        mvc.perform(confirm.get().header("Idempotency-Key", "confirm").content(payload))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("VERIFICATION_WRITE_DISABLED"));
        var availability = prepared.getHeader("Location") + "/confirmation-availability";
        mvc.perform(get(availability).with(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.available").value(false));
        mvc.perform(get(availability).with(other)).andExpect(status().isNotFound());
        mvc.perform(get(path + "/confirmations").with(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(path + "/confirmations").with(other)).andExpect(status().isNotFound());
        fixture.installation.set(jdbc.queryForObject("SELECT installation_id FROM vz_device_ref WHERE external_device_id=1101", UUID.class));
        mvc.perform(get(availability).with(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.available").value(true));
        var wrong = json.writeValueAsString(new VerificationConfirmations.Request(planId, "0".repeat(64), reason, proof));
        mvc.perform(confirm.get().header("Idempotency-Key", "confirm").content(wrong))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERIFICATION_PLAN_HASH_CHANGED"));
        jdbc.update("UPDATE vz_device_ref SET last_verification_date='2025-01-02' WHERE external_device_id=1101");
        mvc.perform(confirm.get().header("Idempotency-Key", "confirm").content(payload))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERIFICATION_PREVIEW_CHANGED"));
        jdbc.update("UPDATE vz_device_ref SET last_verification_date='2025-01-01' WHERE external_device_id=1101");
        var wrongProof = json.writeValueAsString(new VerificationConfirmations.Request(planId, planHash, reason, "invalid"));
        mvc.perform(confirm.get().header("Idempotency-Key", "confirm").content(wrongProof))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTICATION_REQUIRED"));
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NULL FROM reauthentication_proof WHERE proof_hash=?",
            Boolean.class, proofHash)).isTrue();

        var accepted = mvc.perform(confirm.get().header("Idempotency-Key", "confirm").content(payload))
            .andExpect(status().isCreated()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.planId").value(planId.toString())).andReturn().getResponse();
        var location = accepted.getHeader("Location");
        mvc.perform(get(availability).with(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.available").value(false));
        mvc.perform(get(path + "/confirmations").with(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(location.substring(location.lastIndexOf('/') + 1)));
        mvc.perform(get(location).with(owner)).andExpect(status().isOk()).andExpect(content().bytes(accepted.getContentAsByteArray()));
        mvc.perform(get(location).with(other)).andExpect(status().isNotFound());
        mvc.perform(confirm.get().header("Idempotency-Key", "another-key").content(payload))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERIFICATION_PLAN_ALREADY_CONFIRMED"));
        var changed = json.writeValueAsString(new VerificationConfirmations.Request(planId, planHash, "Changed reason", proof));
        mvc.perform(confirm.get().header("Idempotency-Key", "confirm").content(changed))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERIFICATION_CONFIRMATION_KEY_REUSED"));
        var commandsPath = location + "/commands";
        mvc.perform(get(commandsPath).with(other)).andExpect(status().isNotFound());
        mvc.perform(get(commandsPath).with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(4)).andExpect(jsonPath("$[0].state").value("PENDING"));

        var competing = mvc.perform(post(path + "/execution-plans").with(owner).with(csrf())
                .header("Idempotency-Key", "competing-plan").contentType("application/json")
                .content(json.writeValueAsString(Map.of("previewSha256", preview.path("previewSha256").asText()))))
            .andExpect(status().isCreated()).andReturn().getResponse();
        var competingPlan = json.readTree(competing.getContentAsByteArray());
        var competingId = UUID.fromString(competingPlan.path("id").asText());
        var competingReauth = mvc.perform(post("/api/v1/session/reauthenticate").with(owner).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                    "password", password, "action", "verification.bulk.confirm:" + competingId))))
            .andExpect(status().isOk()).andReturn().getResponse();
        var competingProof = json.readTree(competingReauth.getContentAsByteArray()).path("proof").asText();
        var competingPayload = new VerificationConfirmations.Request(competingId, competingPlan.path("planSha256").asText(),
            reason, competingProof);
        mvc.perform(confirm.get().header("Idempotency-Key", "competing-confirm")
                .content(json.writeValueAsString(competingPayload)))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERIFICATION_DEVICE_HAS_ACTIVE_COMMAND"));
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NULL FROM reauthentication_proof WHERE proof_hash=?",
            Boolean.class, Sha256.hex(competingProof))).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bulk_verification_confirmation WHERE plan_id=?",
            Integer.class, competingId)).isZero();

        jdbc.update("""
            UPDATE bulk_verification_command SET state='EXECUTING',attempt_id=?,started_at=queued_at,
                lease_until=queued_at+interval '1 microsecond'
            WHERE external_device_id=1104
            """, UUID.randomUUID());
        for (int tick = 0; tick < 5; tick++) worker.runOnce();
        assertThat(fixture.attempts).containsOnlyKeys(1101, 1102, 1103);
        var attempt = fixture.attempts.get(1101);
        assertThat(attempt.step().beforeNext()).isEqualTo(LocalDate.of(2026, 2, 3));
        assertThat(attempt.step().afterNext()).isEqualTo(LocalDate.of(2027, 5, 1));
        var statuses = mvc.perform(get(commandsPath).with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].state").value("SUCCEEDED"))
            .andExpect(jsonPath("$[1].outcome").value("SOURCE_STALE"))
            .andExpect(jsonPath("$[2].outcome").value("SOURCE_UNCERTAIN"))
            .andExpect(jsonPath("$[3].state").value("NEEDS_REVIEW"))
            .andExpect(jsonPath("$[3].outcome").value("LEASE_EXPIRED"))
            .andReturn().getResponse();
        var eventId = UUID.fromString(json.readTree(statuses.getContentAsByteArray()).get(0).path("changeEventId").asText());
        assertThat(jdbc.queryForList("SELECT id FROM change_event WHERE event_type='DEVICE_VERIFICATION_CHANGED'",
            UUID.class)).containsExactly(eventId);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM outbox_event WHERE event_type='DEVICE_VERIFICATION_CHANGED' AND payload->>'changeEventId'=?
            """, Integer.class, eventId.toString())).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE bulk_verification_command SET state='PENDING' WHERE external_device_id=1104"))
            .isInstanceOf(DataAccessException.class);
        assertCommandReviews(mvc, owner, commandsPath, json.readTree(statuses.getContentAsByteArray()));
        mvc.perform(confirm.get().header("Idempotency-Key", "competing-confirm")
                .content(json.writeValueAsString(competingPayload)))
            .andExpect(status().isCreated());
        fixture.installation.set(null);
        mvc.perform(confirm.get().header("Idempotency-Key", "confirm").content(wrongProof))
            .andExpect(status().isCreated()).andExpect(content().bytes(accepted.getContentAsByteArray()));

        assertThat(jdbc.queryForObject("SELECT consumed_at IS NOT NULL FROM reauthentication_proof WHERE proof_hash=?",
            Boolean.class, proofHash)).isTrue();
        assertThat(jdbc.queryForList("SELECT write_contract_sha256 FROM bulk_verification_confirmation WHERE plan_id=?",
            String.class, planId)).containsExactly("a".repeat(64));
        assertThatThrownBy(() -> jdbc.update("UPDATE bulk_verification_confirmation SET reason='rewritten' WHERE plan_id=?", planId))
            .isInstanceOf(DataAccessException.class);
        assertThat(jdbc.queryForObject("SELECT next_verification_date FROM vz_device_ref WHERE external_device_id=1101",
            LocalDate.class)).isEqualTo(LocalDate.of(2026, 2, 3));
    }

    private void assertCommandReviews(MockMvc mvc,
            RequestPostProcessor owner,
            String commandsPath, JsonNode statuses) throws Exception {
        var principal = createActor("verification-review-admin", RoleCode.ADMINISTRATOR);
        var administrator = authentication(principal);
        var actor = (AuthenticatedUser) principal.getPrincipal();
        String password = "review test fixture password";
        jdbc.update("UPDATE app_user SET password_hash=? WHERE id=?", passwords.encode(password), actor.userId());

        var root = "/api/v1/administration/verification-command-reviews";
        var applied = statuses.get(2).path("id").asText();
        var notApplied = statuses.get(3).path("id").asText();
        mvc.perform(get(root).with(owner)).andExpect(status().isForbidden());
        mvc.perform(get(root).with(administrator)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        var reauth = mvc.perform(post("/api/v1/session/reauthenticate").with(administrator).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                    "password", password, "action", "verification.bulk.review:" + applied))))
            .andExpect(status().isOk()).andReturn().getResponse();
        var proof = json.readTree(reauth.getContentAsByteArray()).path("proof").asText();
        var reason = "Compared retained Vzljot evidence";
        BiFunction<String, String, MockHttpServletRequestBuilder> request = (id, body) ->
            post(root + "/" + id).with(administrator).with(csrf()).contentType("application/json").content(body);
        String wrong = json.writeValueAsString(Map.of("disposition", "NOT_APPLIED", "reason", reason, "reauthenticationProof", proof));
        mvc.perform(request.apply(applied, wrong)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("VERIFICATION_REVIEW_EVIDENCE_INCONCLUSIVE"));
        mvc.perform(request.apply(notApplied, wrong)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("REAUTHENTICATION_REQUIRED"));
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NULL FROM reauthentication_proof WHERE proof_hash=?",
            Boolean.class, Sha256.hex(proof))).isTrue();

        String accepted = json.writeValueAsString(Map.of("disposition", "APPLIED", "reason", reason, "reauthenticationProof", proof));
        var receipt = mvc.perform(request.apply(applied, accepted)).andExpect(status().isOk())
            .andExpect(jsonPath("$.changeEventId").isString()).andReturn().getResponse();
        var eventId = UUID.fromString(json.readTree(receipt.getContentAsByteArray()).path("changeEventId").asText());
        String replay = json.writeValueAsString(Map.of("disposition", "APPLIED", "reason", reason));
        mvc.perform(request.apply(applied, replay)).andExpect(status().isOk()).andExpect(content().bytes(receipt.getContentAsByteArray()));
        mvc.perform(request.apply(applied, wrong)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("VERIFICATION_COMMAND_ALREADY_REVIEWED"));
        var secondReauth = mvc.perform(post("/api/v1/session/reauthenticate").with(administrator).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                    "password", password, "action", "verification.bulk.review:" + notApplied))))
            .andExpect(status().isOk()).andReturn().getResponse();
        var secondProof = json.readTree(secondReauth.getContentAsByteArray()).path("proof").asText();
        mvc.perform(request.apply(notApplied, json.writeValueAsString(Map.of(
                "disposition", "NOT_APPLIED", "reason", reason, "reauthenticationProof", secondProof))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.changeEventId").isEmpty());

        mvc.perform(get(root).with(administrator)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(commandsPath).with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$[2].state").value("SUCCEEDED")).andExpect(jsonPath("$[2].outcome").value("REVIEW_APPLIED"))
            .andExpect(jsonPath("$[3].state").value("FAILED")).andExpect(jsonPath("$[3].outcome").value("REVIEW_NOT_APPLIED"));
        assertThat(jdbc.queryForObject("SELECT metadata->>'reviewerId' FROM change_event WHERE id=?",
            String.class, eventId)).isEqualTo(actor.userId().toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE event_type='DEVICE_VERIFICATION_CHANGED'",
            Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM bulk_verification_command
            WHERE state='NEEDS_REVIEW' AND reviewed_at IS NOT NULL
            """, Integer.class)).isEqualTo(2);
        assertThat(fixture.attempts).containsOnlyKeys(1101, 1102, 1103);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ConfirmationFixture {
        final AtomicReference<UUID> installation = new AtomicReference<>();
        final Map<Integer, VerificationWriteGateway.Attempt> attempts = new ConcurrentHashMap<>();

        @Bean
        VerificationWriteGateway testGateway() {
            return new VerificationWriteGateway() {
                @Override
                public Optional<String> approvedContract(Set<UUID> requested) {
                    return Optional.ofNullable(installation.get())
                        .filter(approved -> requested.equals(Set.of(approved))).map(approved -> "a".repeat(64));
                }

                @Override
                public Optional<ReviewEvidence> inspect(Attempt attempt) {
                    return switch (attempt.step().externalDeviceId()) {
                        case 1103 -> Optional.of(new ReviewEvidence(Disposition.APPLIED, "c".repeat(64)));
                        case 1104 -> Optional.of(new ReviewEvidence(Disposition.NOT_APPLIED, "d".repeat(64)));
                        default -> Optional.empty();
                    };
                }

                @Override
                public Result applyAndVerify(Attempt attempt) {
                    int id = attempt.step().externalDeviceId();
                    if (attempts.putIfAbsent(id, attempt) != null) throw new AssertionError("Source attempt repeated");
                    return switch (id) {
                        case 1101 -> new Result(Outcome.APPLIED, "b".repeat(64));
                        case 1102 -> new Result(Outcome.STALE, null);
                        case 1103 -> throw new IllegalStateException("Simulated connection loss after request");
                        default -> throw new AssertionError("Unexpected source attempt");
                    };
                }
            };
        }
    }

    private UsernamePasswordAuthenticationToken createActor(String username) {
        return createActor(username, RoleCode.REPORT_MANAGER);
    }

    private UsernamePasswordAuthenticationToken createActor(String username, RoleCode role) {
        var userId = UUID.randomUUID();
        var session = UUID.randomUUID();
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
