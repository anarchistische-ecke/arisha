package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Disposition;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.ReviewEvidence;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false",
    "app.reassignment.confirmation-enabled=true", "app.reassignment.command-poll-ms=3600000",
    "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReassignmentCommandIntegrationTest extends IsolatedSchemaTest {
    private static final String SCHEMA = "reassign_command_" + UUID.randomUUID().toString().replace("-", "");
    private static final UUID INSTALLATION = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID DEVICE = UUID.fromString("50000000-0000-0000-0000-000000000002");
    private static final UUID DESTINATION = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final String DEVICE_PATH = "/api/v1/devices/" + DEVICE;
    private static final String REVIEW_PATH = "/api/v1/administration/reassignment-command-reviews";
    private static final String PASSWORD = "reassignment test fixture password";

    @Autowired JdbcTemplate jdbc;
    @Autowired ReassignmentAttemptJournal journal;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired WebApplicationContext context;
    @MockitoBean ReassignmentDependencySource source;
    @Autowired ReassignmentCommandWorker worker;
    @MockitoBean ReassignmentWriteGateway authority;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }

    @Test void journalsExactLinkAndRejectsInvalidAppends() {
        var attempt = journalCommand("journal-live", UUID.fromString("50000000-0000-0000-0000-000000000003"));
        var link = new ReassignmentPreviewService.ExpectedLink(9001, 501);
        assertThatThrownBy(() -> journal.bound(attempt, 42, 5)).isInstanceOf(DataAccessException.class);
        claimJournalCommand(attempt, 0, 120);

        var wrongAttempt = new ReassignmentWriteGateway.Attempt(attempt.commandId(), UUID.randomUUID(),
            attempt.contractSha256(), attempt.deadline(), null);
        var wrongContract = new ReassignmentWriteGateway.Attempt(attempt.commandId(), attempt.attemptId(),
            "e".repeat(64), attempt.deadline(), null);
        assertThatThrownBy(() -> journal.bound(wrongAttempt, 42, 5)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> journal.bound(wrongContract, 42, 5)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> journal.precommit(attempt, 42, link, 5)).isInstanceOf(DataAccessException.class);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            journal.bound(attempt, 42, 5);
            status.setRollbackOnly();
        });
        assertThat(journal.read(attempt, 5)).contains(new ReassignmentAttemptJournal.Binding(42, null));
        assertThat(journal.read(wrongAttempt, 5)).isEmpty();
        assertThat(journal.read(wrongContract, 5)).isEmpty();
        assertThatThrownBy(() -> journal.bound(attempt, 42, 5)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> journal.precommit(attempt, 43, link, 5)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> journal.precommit(attempt, 42, new ReassignmentPreviewService.ExpectedLink(9001, 502), 5))
            .isInstanceOf(DataAccessException.class);
        journal.precommit(attempt, 42, link, 5);
        assertThat(journal.read(attempt, 5)).contains(new ReassignmentAttemptJournal.Binding(42, link));
        assertThatThrownBy(() -> journal.precommit(attempt, 42, link, 5)).isInstanceOf(DataAccessException.class);

        var records = jdbc.queryForList("""
            SELECT j.command_id, j.attempt_id, j.phase, j.contract_sha256, j.source_transaction_id, j.source_link_id,
                j.source_node_id, j.recorded_at >= c.started_at AND j.recorded_at < c.lease_until AS within_lease
            FROM device_reassignment_attempt_journal j
            JOIN device_reassignment_command c ON c.id=j.command_id
            WHERE j.command_id=? ORDER BY j.phase
            """, attempt.commandId());
        assertThat(records).hasSize(2).allSatisfy(row -> {
            assertThat(row).containsEntry("command_id", attempt.commandId())
                .containsEntry("attempt_id", attempt.attemptId()).containsEntry("contract_sha256", attempt.contractSha256())
                .containsEntry("source_transaction_id", 42L).containsEntry("within_lease", true);
        });
        assertThat(records.getFirst()).containsEntry("phase", "BOUND")
            .containsEntry("source_link_id", null).containsEntry("source_node_id", null);
        assertThat(records.getLast()).containsEntry("phase", "PRECOMMIT")
            .containsEntry("source_link_id", 9001).containsEntry("source_node_id", 501);
        assertThatThrownBy(() -> jdbc.update(
            "UPDATE device_reassignment_attempt_journal SET source_node_id=1 WHERE command_id=?", attempt.commandId()))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
            "DELETE FROM device_reassignment_attempt_journal WHERE command_id=?", attempt.commandId()))
            .isInstanceOf(DataAccessException.class);
        finishJournalCommand(attempt);
    }

    @Test void refusesExpiredAndSettledJournalAppends() {
        var attempt = journalCommand("journal-expired", UUID.fromString("50000000-0000-0000-0000-000000000004"));
        claimJournalCommand(attempt, -30, -10);
        assertThatThrownBy(() -> journal.bound(attempt, 42, 5)).isInstanceOf(DataAccessException.class);
        finishJournalCommand(attempt);
        assertThatThrownBy(() -> journal.bound(attempt, 42, 5)).isInstanceOf(DataAccessException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM device_reassignment_attempt_journal WHERE command_id=?",
            Integer.class, attempt.commandId())).isZero();
    }

    private ReassignmentWriteGateway.Attempt journalCommand(String name, UUID device) {
        actor(name);
        var owner = jdbc.queryForObject("SELECT id FROM app_user WHERE username=?", UUID.class, name);
        var id = UUID.randomUUID();
        String contract = "a".repeat(64);
        String plan = "{\"sourceDestinationNodeId\":501}";
        jdbc.update("""
            INSERT INTO device_reassignment_command
                (id, owner_id, device_id, request_key, request_sha256, plan_sha256, contract_sha256, plan_json,
                 reauthenticated_at, confirmed_at)
            VALUES (?,?,?,?,?,?,?,?,now()-interval '60 seconds',now()-interval '60 seconds')
            """, id, owner, device, name, Sha256.hex(name), Sha256.hex(plan), contract, plan);
        return new ReassignmentWriteGateway.Attempt(id, UUID.randomUUID(), contract, Instant.now().plusSeconds(120), null);
    }

    private void claimJournalCommand(ReassignmentWriteGateway.Attempt attempt, int startSeconds, int leaseSeconds) {
        assertThat(jdbc.update("""
            UPDATE device_reassignment_command SET state='EXECUTING', attempt_id=?,
                started_at=now()+make_interval(secs=>?), lease_until=now()+make_interval(secs=>?)
            WHERE id=?
            """, attempt.attemptId(), startSeconds, leaseSeconds, attempt.commandId())).isEqualTo(1);
    }

    private void finishJournalCommand(ReassignmentWriteGateway.Attempt attempt) {
        assertThat(jdbc.update("""
            UPDATE device_reassignment_command SET state='FAILED', outcome='SOURCE_STALE',
                finished_at=least(now(),lease_until-interval '1 second') WHERE id=?
            """, attempt.commandId())).isEqualTo(1);
    }

    @Test void bindsConfirmationToFreshPreviewAndCommitsProofWithItsOnlyReceipt() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var owner = actor("reassignment-owner");
        var other = actor("other-reassignment-owner");
        var effective = Instant.parse("2026-12-01T12:30:00Z");
        var timestamp = Instant.parse("2026-12-01T12:00:00Z");
        String reason = "Reviewed destination";
        var retained = new ReassignmentDependencySource.Link(902, 501, false, false, false);
        var removed = new ReassignmentDependencySource.Link(904, 502, false, false, false);
        var clear = new ReassignmentDependencySource.Evidence(true, List.of(retained, removed), timestamp);
        when(source.inspect(INSTALLATION, 1102, 501)).thenReturn(clear);
        when(authority.approvedContract(INSTALLATION)).thenReturn(Optional.empty());
        String previewRequest = json.writeValueAsString(new ReassignmentPreviewService.Request(DESTINATION, effective, reason));
        var disabled = new ReassignmentCommands.Request(DESTINATION, effective, reason, "0".repeat(64), null);
        mvc.perform(confirm(owner, "disabled", disabled)).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("REASSIGNMENT_WRITE_DISABLED"));

        when(authority.approvedContract(INSTALLATION)).thenReturn(Optional.of("a".repeat(64)));
        var preview = mvc.perform(post(DEVICE_PATH + "/reassignment-preview").with(owner).with(csrf())
                .contentType("application/json").content(previewRequest))
            .andExpect(status().isOk()).andExpect(jsonPath("$.confirmationAvailable").value(true))
            .andReturn().getResponse();
        String hash = json.readTree(preview.getContentAsByteArray()).path("previewSha256").asText();
        assertThat(hash).matches("[0-9a-f]{64}");
        String proof = proof(mvc, owner, hash);
        var input = new ReassignmentCommands.Request(DESTINATION, effective, reason, hash, proof);
        String wrongProof = proof(mvc, owner, "0".repeat(64));
        mvc.perform(confirm(owner, "wrong-proof",
                new ReassignmentCommands.Request(DESTINATION, effective, reason, hash, wrongProof)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTICATION_REQUIRED"));
        assertThat(consumed(wrongProof)).isFalse();

        when(source.inspect(INSTALLATION, 1102, 501)).thenReturn(
            new ReassignmentDependencySource.Evidence(true, List.of(retained), timestamp));
        mvc.perform(confirm(owner, "one", input)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("REASSIGNMENT_PREVIEW_CHANGED"));
        assertThat(consumed(proof)).isFalse();
        when(source.inspect(INSTALLATION, 1102, 501)).thenReturn(clear);

        var result = mvc.perform(confirm(owner, "one", input)).andExpect(status().isCreated())
            .andExpect(jsonPath("$.state").value("PENDING")).andExpect(jsonPath("$.previewSha256").value(hash))
            .andReturn().getResponse();
        assertThat(consumed(proof)).isTrue();
        String location = result.getHeader("Location");
        mvc.perform(get(location).with(owner)).andExpect(status().isOk()).andExpect(content().bytes(result.getContentAsByteArray()));
        mvc.perform(get(location).with(other)).andExpect(status().isNotFound());
        String recent = DEVICE_PATH + "/reassignment-commands";
        mvc.perform(get(recent)).andExpect(status().isUnauthorized());
        mvc.perform(get(recent).with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].state").value("PENDING"));
        mvc.perform(get(recent).with(other)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isEmpty());
        when(authority.approvedContract(INSTALLATION)).thenReturn(Optional.empty());
        mvc.perform(confirm(owner, "one", new ReassignmentCommands.Request(DESTINATION, effective, reason, hash, null)))
            .andExpect(status().isCreated()).andExpect(content().bytes(result.getContentAsByteArray()));
        mvc.perform(confirm(owner, "one", new ReassignmentCommands.Request(DESTINATION, effective, "Changed intent", hash, null)))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REASSIGNMENT_CONFIRMATION_KEY_REUSED"));

        when(authority.approvedContract(INSTALLATION)).thenReturn(Optional.of("a".repeat(64)));
        String secondProof = proof(mvc, other, hash);
        mvc.perform(confirm(other, "other", new ReassignmentCommands.Request(DESTINATION, effective, reason, hash, secondProof)))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REASSIGNMENT_DEVICE_HAS_ACTIVE_COMMAND"));
        assertThat(consumed(secondProof)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM device_reassignment_command WHERE device_id=?", Integer.class, DEVICE)).isEqualTo(1);
        String payload = jdbc.queryForObject("SELECT plan_json FROM device_reassignment_command WHERE device_id=?", String.class, DEVICE);
        assertThat(Sha256.hex(payload)).isEqualTo(hash);
        assertThat(payload).doesNotContain(proof);
        assertThatThrownBy(() -> jdbc.update("UPDATE device_reassignment_command SET plan_json='{}'"))
            .isInstanceOf(DataAccessException.class);
        assertThat(jdbc.queryForList("""
            SELECT external_node_equip_id FROM vz_node_equip_ref WHERE device_id=? AND active ORDER BY external_node_equip_id
            """, Integer.class, DEVICE)).containsExactly(902, 904);

        var storedLink = new ReassignmentPreviewService.ExpectedLink(902, 501);
        when(authority.applyAndVerify(any())).thenAnswer(invocation -> {
            ReassignmentWriteGateway.Attempt attempt = invocation.getArgument(0);
            assertThat(attempt.contractSha256()).isEqualTo("a".repeat(64));
            assertThat(attempt.plan().currentLinks()).containsExactly(storedLink,
                new ReassignmentPreviewService.ExpectedLink(904, 502));
            return new ReassignmentWriteGateway.Result(ReassignmentWriteGateway.Outcome.APPLIED,
                List.of(storedLink), "b".repeat(64));
        });
        worker.runOnce();
        var completed = mvc.perform(get(location).with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.publication.state").value("PENDING"))
            .andExpect(jsonPath("$.publication.generation").doesNotExist())
            .andExpect(jsonPath("$.state").value("SUCCEEDED")).andExpect(jsonPath("$.outcome").value("APPLIED"))
            .andExpect(jsonPath("$.finishedAt").isString()).andExpect(jsonPath("$.changeEventId").isString())
            .andReturn().getResponse();
        var event = UUID.fromString(json.readTree(completed.getContentAsByteArray()).path("changeEventId").asText());
        mvc.perform(get(recent).with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].changeEventId").value(event.toString()))
            .andExpect(jsonPath("$.items[0].state").value("SUCCEEDED"));
        assertThat(jdbc.queryForObject("""
            SELECT jsonb_array_length(after_values->'attachments') FROM change_event
            WHERE id=? AND event_type='DEVICE_REASSIGNED' AND entity_id=?
              AND metadata->>'sourceEvidenceSha256'=?
            """, Integer.class, event, DEVICE, "b".repeat(64))).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM outbox_event WHERE event_type='DEVICE_REASSIGNED' AND payload->>'changeEventId'=?
            """, Integer.class, event.toString())).isEqualTo(1);
        mvc.perform(confirm(owner, "one", new ReassignmentCommands.Request(DESTINATION, effective, reason, hash, null)))
            .andExpect(status().isCreated()).andExpect(content().bytes(completed.getContentAsByteArray()));

        var next = mvc.perform(confirm(other, "other",
                new ReassignmentCommands.Request(DESTINATION, effective, reason, hash, secondProof)))
            .andExpect(status().isCreated()).andReturn().getResponse();
        var expiredCommand = UUID.fromString(json.readTree(next.getContentAsByteArray()).path("id").asText());
        assertThat(jdbc.update("""
            UPDATE device_reassignment_command
            SET state='EXECUTING',attempt_id=?,started_at=confirmed_at,lease_until=confirmed_at + interval '1 microsecond'
            WHERE state='PENDING' AND id=?
            """, UUID.randomUUID(), expiredCommand)).isEqualTo(1);
        for (int check = 0; check < 200; check++) {
            if (leaseExpired(expiredCommand)) break;
            Thread.sleep(25);
        }
        assertThat(leaseExpired(expiredCommand)).as("PostgreSQL command lease expired").isTrue();
        worker.runOnce();
        worker.runOnce();
        verify(authority, times(1)).applyAndVerify(any());
        mvc.perform(get(next.getHeader("Location")).with(other)).andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("NEEDS_REVIEW")).andExpect(jsonPath("$.outcome").value("LEASE_EXPIRED"))
            .andExpect(jsonPath("$.changeEventId").doesNotExist());
        var blockedProof = proof(mvc, owner, hash);
        mvc.perform(confirm(owner, "blocked", new ReassignmentCommands.Request(DESTINATION, effective, reason, hash, blockedProof)))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REASSIGNMENT_DEVICE_HAS_ACTIVE_COMMAND"));
        assertThat(consumed(blockedProof)).isFalse();
        var admin = actor("reassignment-reviewer", RoleCode.ADMINISTRATOR);
        var commandId = json.readTree(next.getContentAsByteArray()).path("id").asText();
        mvc.perform(get(REVIEW_PATH).with(owner)).andExpect(status().isForbidden());
        mvc.perform(get(REVIEW_PATH).with(admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.commandId=='" + commandId + "' && @.outcome=='LEASE_EXPIRED')]").isNotEmpty());
        String reviewProof = actionProof(mvc, admin, "device.reassign.review:" + commandId);
        var review = new ReassignmentCommandReviews.Request(Disposition.NOT_APPLIED, "Source attempt rolled back", reviewProof);
        when(authority.approvedContract(INSTALLATION)).thenReturn(Optional.of("d".repeat(64)));
        mvc.perform(review(admin, commandId, review)).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("REASSIGNMENT_REVIEW_UNAVAILABLE"));
        assertThat(consumed(reviewProof)).isFalse();
        when(authority.approvedContract(INSTALLATION)).thenReturn(Optional.of("a".repeat(64)));
        when(authority.inspect(any())).thenAnswer(invocation -> {
            ReassignmentWriteGateway.Attempt attempt = invocation.getArgument(0);
            assertThat(attempt.commandId().toString()).isEqualTo(commandId);
            assertThat(attempt.attemptId()).isEqualTo(jdbc.queryForObject("""
                SELECT attempt_id FROM device_reassignment_command WHERE id=?::uuid
                """, UUID.class, commandId));
            return Optional.of(new ReviewEvidence(Disposition.NOT_APPLIED, null, "c".repeat(64)));
        });
        var reviewReceipt = mvc.perform(review(admin, commandId, review)).andExpect(status().isOk())
            .andExpect(jsonPath("$.disposition").value("NOT_APPLIED")).andExpect(jsonPath("$.changeEventId").doesNotExist())
            .andReturn().getResponse();
        assertThat(consumed(reviewProof)).isTrue();
        mvc.perform(review(admin, commandId, new ReassignmentCommandReviews.Request(
                Disposition.NOT_APPLIED, "Source attempt rolled back", null)))
            .andExpect(status().isOk()).andExpect(content().bytes(reviewReceipt.getContentAsByteArray()));
        mvc.perform(review(admin, commandId, new ReassignmentCommandReviews.Request(Disposition.APPLIED, review.reason(), null)))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REASSIGNMENT_COMMAND_ALREADY_REVIEWED"));
        verify(authority, times(1)).inspect(any());
        verify(authority, times(1)).applyAndVerify(any());
        mvc.perform(get(next.getHeader("Location")).with(other)).andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("FAILED")).andExpect(jsonPath("$.outcome").value("REVIEWED_NOT_APPLIED"))
            .andExpect(jsonPath("$.publication").doesNotExist())
            .andExpect(jsonPath("$.reviewedAt").isString()).andExpect(jsonPath("$.changeEventId").doesNotExist());
        mvc.perform(get(REVIEW_PATH).with(admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.commandId=='" + commandId + "')]").isEmpty());
        var released = mvc.perform(confirm(owner, "blocked", new ReassignmentCommands.Request(DESTINATION, effective, reason, hash, blockedProof)))
            .andExpect(status().isCreated()).andReturn().getResponse();
        doReturn(new ReassignmentWriteGateway.Result(ReassignmentWriteGateway.Outcome.STALE, null, null))
            .when(authority).applyAndVerify(any());
        worker.runOnce();
        mvc.perform(get(released.getHeader("Location")).with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.outcome").value("SOURCE_STALE"));
    }

    @Test void rejectsAnAppliedResultWithoutTheApprovedDestination() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var owner = actor("reassignment-invalid-readback");
        var device = UUID.fromString("50000000-0000-0000-0000-000000000004");
        var path = "/api/v1/devices/" + device;
        var effective = Instant.parse("2026-12-01T12:30:00Z");
        var reason = "Reviewed first destination";
        when(authority.approvedContract(INSTALLATION)).thenReturn(Optional.of("a".repeat(64)));
        when(source.inspect(INSTALLATION, 1104, 501)).thenReturn(
            new ReassignmentDependencySource.Evidence(true, List.of(), Instant.parse("2026-12-01T12:00:00Z")));
        var preview = mvc.perform(post(path + "/reassignment-preview").with(owner).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(
                    new ReassignmentPreviewService.Request(DESTINATION, effective, reason))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.confirmationAvailable").value(true))
            .andReturn().getResponse();
        var hash = json.readTree(preview.getContentAsByteArray()).path("previewSha256").asText();
        var request = new ReassignmentCommands.Request(DESTINATION, effective, reason, hash, proof(mvc, owner, hash));
        var confirmed = mvc.perform(post(path + "/reassignment-confirm").with(owner).with(csrf())
                .header("Idempotency-Key", "wrong-readback").contentType("application/json")
                .content(json.writeValueAsString(request)))
            .andExpect(status().isCreated()).andReturn().getResponse();
        when(authority.applyAndVerify(any())).thenReturn(
            new ReassignmentWriteGateway.Result(ReassignmentWriteGateway.Outcome.APPLIED,
                List.of(new ReassignmentPreviewService.ExpectedLink(990, 502)), "b".repeat(64)));

        worker.runOnce();
        worker.runOnce();
        verify(authority, times(1)).applyAndVerify(any());
        mvc.perform(get(confirmed.getHeader("Location")).with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("NEEDS_REVIEW")).andExpect(jsonPath("$.outcome").value("SOURCE_UNCERTAIN"))
            .andExpect(jsonPath("$.changeEventId").doesNotExist());
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM change_event WHERE event_type='DEVICE_REASSIGNED' AND entity_id=?
            """, Integer.class, device)).isZero();
        String commandId = json.readTree(confirmed.getContentAsByteArray()).path("id").asText();
        var admin = actor("reassignment-applied-reviewer", RoleCode.ADMINISTRATOR);
        String reviewProof = actionProof(mvc, admin, "device.reassign.review:" + commandId);
        var review = new ReassignmentCommandReviews.Request(Disposition.APPLIED, "Source evidence matches", reviewProof);
        when(authority.inspect(any())).thenReturn(Optional.of(new ReviewEvidence(Disposition.APPLIED,
            List.of(new ReassignmentPreviewService.ExpectedLink(990, 502)), "c".repeat(64))));
        mvc.perform(review(admin, commandId, review)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("REASSIGNMENT_REVIEW_EVIDENCE_INCONCLUSIVE"));
        assertThat(consumed(reviewProof)).isFalse();
        when(authority.inspect(any())).thenReturn(Optional.of(new ReviewEvidence(Disposition.APPLIED,
            List.of(new ReassignmentPreviewService.ExpectedLink(991, 501)), "c".repeat(64))));
        var resolved = mvc.perform(review(admin, commandId, review)).andExpect(status().isOk())
            .andExpect(jsonPath("$.changeEventId").isString()).andReturn().getResponse();
        assertThat(consumed(reviewProof)).isTrue();
        String event = json.readTree(resolved.getContentAsByteArray()).path("changeEventId").asText();
        mvc.perform(get(confirmed.getHeader("Location")).with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("SUCCEEDED")).andExpect(jsonPath("$.reviewedAt").isString())
            .andExpect(jsonPath("$.changeEventId").value(event))
            .andExpect(jsonPath("$.publication.state").value("PENDING"));
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM change_event WHERE id=?::uuid AND event_type='DEVICE_REASSIGNED'
              AND entity_id=? AND precision='OBSERVATION_ONLY' AND observed_after IS NOT NULL
              AND metadata->>'sourceEvidenceSha256'=? AND metadata->>'reviewerId' IS NOT NULL
            """, Integer.class, event, device, "c".repeat(64))).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM outbox_event WHERE event_type='DEVICE_REASSIGNED' AND payload->>'changeEventId'=?
            """, Integer.class, event)).isEqualTo(1);
        var history = "/api/v1/history?eventType=DEVICE_REASSIGNED&changedField=attachments&entityId=" + device;
        mvc.perform(get(history).with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(event))
            .andExpect(jsonPath("$.items[0].occurredAt").doesNotExist())
            .andExpect(jsonPath("$.items[0].afterValues.attachments[0].externalAttachmentId").value(991));
        mvc.perform(get(history).with(admin)).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        verify(authority, times(1)).applyAndVerify(any());
    }

    private MockHttpServletRequestBuilder confirm(RequestPostProcessor actor,
            String key, ReassignmentCommands.Request request) {
        return post(DEVICE_PATH + "/reassignment-confirm").with(actor).with(csrf()).header("Idempotency-Key", key)
            .contentType("application/json").content(json.writeValueAsString(request));
    }

    private MockHttpServletRequestBuilder review(RequestPostProcessor actor, String commandId,
            ReassignmentCommandReviews.Request request) {
        return post(REVIEW_PATH + "/" + commandId).with(actor).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(request));
    }

    private String proof(MockMvc mvc, RequestPostProcessor actor, String hash) throws Exception {
        return actionProof(mvc, actor, "device.reassign:" + hash);
    }

    private String actionProof(MockMvc mvc, RequestPostProcessor actor, String action) throws Exception {
        var response = mvc.perform(post("/api/v1/session/reauthenticate").with(actor).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(Map.of("password", PASSWORD, "action", action))))
            .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).path("proof").asText();
    }

    private boolean consumed(String proof) {
        return jdbc.queryForObject("SELECT consumed_at IS NOT NULL FROM reauthentication_proof WHERE proof_hash=?",
            Boolean.class, Sha256.hex(proof));
    }

    private boolean leaseExpired(UUID command) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT lease_until <= statement_timestamp() FROM device_reassignment_command WHERE id=?
            """, Boolean.class, command));
    }

    private RequestPostProcessor actor(String username) {
        return actor(username, RoleCode.DEVICE_MANAGER);
    }

    private RequestPostProcessor actor(String username, RoleCode role) {
        var user = UUID.randomUUID();
        var session = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at)
            VALUES (?,?,?,?,false,now(),now(),now())
            """, user, username, username, passwords.encode(PASSWORD));
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,?,now())", user, role.name());
        jdbc.update("""
            INSERT INTO application_session(id,token_hash,user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at)
            VALUES (?,?,?,now(),now(),now()+interval '1 hour',now()+interval '2 hours')
            """, session, Sha256.hex(session.toString()), user);
        var principal = new AuthenticatedUser(user, session, username, username, Set.of(role), role.permissions(), false);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
            role.permissions().stream().map(SimpleGrantedAuthority::new).toList()));
    }
}
