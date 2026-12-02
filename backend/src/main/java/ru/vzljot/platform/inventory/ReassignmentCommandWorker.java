package ru.vzljot.platform.inventory;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.RoleCode;
import ru.vzljot.platform.inventory.ReassignmentCommandEvidence.Claim;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.CommandPlan;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Result;

@Component
class ReassignmentCommandWorker {
    private final JdbcTemplate jdbc;
    private final ReassignmentPreviewService previews;
    private final ReassignmentWritePolicy writes;
    private final ReassignmentCommandEvidence evidence;
    private final TransactionTemplate transactions;

    ReassignmentCommandWorker(JdbcTemplate jdbc, ReassignmentPreviewService previews,
            ReassignmentWritePolicy writes, ReassignmentCommandEvidence evidence, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.previews = previews;
        this.writes = writes;
        this.evidence = evidence;
        transactions = new TransactionTemplate(manager);
    }

    @Scheduled(scheduler = "reassignmentCommandScheduler",
        initialDelayString = "${app.reassignment.command-poll-ms:5000}",
        fixedDelayString = "${app.reassignment.command-poll-ms:5000}")
    void runOnce() {
        recoverExpired();
        var gateway = writes.gateway();
        if (gateway == null) return;
        var claim = claim();
        if (claim != null) execute(claim, gateway);
    }

    private void recoverExpired() {
        jdbc.update("""
            WITH expired AS (
                SELECT id FROM device_reassignment_command
                WHERE state='EXECUTING' AND lease_until <= statement_timestamp()
                ORDER BY lease_until LIMIT 50 FOR UPDATE SKIP LOCKED
            )
            UPDATE device_reassignment_command c
            SET state='NEEDS_REVIEW',outcome='LEASE_EXPIRED',finished_at=statement_timestamp()
            FROM expired WHERE c.id=expired.id
            """);
    }

    private Claim claim() {
        return jdbc.query("""
            WITH pending AS (
                SELECT id FROM device_reassignment_command WHERE state='PENDING'
                ORDER BY confirmed_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
            )
            UPDATE device_reassignment_command c
            SET state='EXECUTING',attempt_id=?,started_at=greatest(confirmed_at,statement_timestamp()),
                lease_until=greatest(confirmed_at,statement_timestamp()) + interval '2 minutes'
            FROM pending WHERE c.id=pending.id
            RETURNING c.id,owner_id,device_id,attempt_id,plan_json,plan_sha256,contract_sha256,started_at,lease_until
            """, ReassignmentCommandEvidence::mapClaim,
            UUID.randomUUID()).stream().findFirst().orElse(null);
    }

    private void execute(Claim claim, ReassignmentWriteGateway gateway) {
        var plan = evidence.plan(claim);
        if (plan == null) {
            finish(claim, "FAILED", "PLAN_INVALID", null, null);
            return;
        }
        if (!evidence.matchesContract(gateway, plan, claim)) {
            finish(claim, "FAILED", "WRITE_CONTRACT_CHANGED", null, null);
            return;
        }
        if (!matchesCurrentPlan(claim, plan)) {
            finish(claim, "FAILED", "LOCAL_STALE", null, null);
            return;
        }
        if (!authorized(claim.owner())) {
            finish(claim, "FAILED", "AUTHORIZATION_REVOKED", null, null);
            return;
        }
        if (!databaseNow().isBefore(claim.deadline())) {
            finish(claim, "NEEDS_REVIEW", "LEASE_EXPIRED", null, null);
            return;
        }

        Result result;
        try {
            result = gateway.applyAndVerify(new ReassignmentWriteGateway.Attempt(
                claim.id(), claim.attempt(), claim.contractHash(), claim.deadline(), plan));
        } catch (RuntimeException uncertain) {
            finish(claim, "NEEDS_REVIEW", "SOURCE_UNCERTAIN", null, null);
            return;
        }
        if (result != null && result.outcome() == ReassignmentWriteGateway.Outcome.STALE) {
            finish(claim, "FAILED", "SOURCE_STALE", null, null);
        } else if (result != null && result.outcome() == ReassignmentWriteGateway.Outcome.APPLIED
                && ReassignmentCommandEvidence.digestValid(result.evidenceSha256())
                && ReassignmentCommandEvidence.readbackMatches(plan, result.readback())) {
            finish(claim, "SUCCEEDED", "APPLIED", plan, result);
        } else {
            finish(claim, "NEEDS_REVIEW", "SOURCE_UNCERTAIN", null, null);
        }
    }

    private boolean matchesCurrentPlan(Claim claim, CommandPlan plan) {
        var request = new ReassignmentPreviewService.Request(plan.destinationId(), plan.effectiveAt(), plan.reason());
        try {
            ReassignmentPreviewService.validate(request);
            var current = previews.local(claim.device(), request);
            return current.preview().state() == ReassignmentPreviewRules.State.SOURCE_REVIEW_REQUIRED
                && claim.planHash().equals(current.planSha256());
        } catch (ApiException stale) {
            return false;
        }
    }

    private boolean authorized(UUID owner) {
        return jdbc.queryForList("""
            SELECT r.role_code FROM user_role r JOIN app_user u ON u.id=r.user_id
            WHERE u.id=? AND u.enabled AND NOT u.force_password_change
            """, String.class, owner).stream().map(RoleCode::valueOf)
            .anyMatch(role -> role.permissions().contains("device.reassign"));
    }

    private void finish(Claim claim, String state, String outcome, CommandPlan plan, Result result) {
        transactions.executeWithoutResult(status -> {
            var locked = jdbc.queryForList("""
                SELECT id FROM device_reassignment_command WHERE id=? AND attempt_id=? AND state='EXECUTING' FOR UPDATE
                """, UUID.class, claim.id(), claim.attempt());
            if (locked.isEmpty()) return;
            var now = databaseNow();
            if (!now.isBefore(claim.deadline())) {
                save(claim, "NEEDS_REVIEW", "LEASE_EXPIRED", now, null, null);
                return;
            }
            String hash = result == null ? null : result.evidenceSha256();
            UUID event = result == null ? null : evidence.audit(claim, plan, result.readback(), now, hash, null);
            save(claim, state, outcome, now, hash, event);
        });
    }

    private void save(Claim claim, String state, String outcome, Instant now, String evidence, UUID event) {
        jdbc.update("""
            UPDATE device_reassignment_command SET state=?,outcome=?,finished_at=?,evidence_sha256=?,change_event_id=?
            WHERE id=?
            """, state, outcome, Timestamp.from(now), evidence, event, claim.id());
    }

    private Instant databaseNow() {
        return jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
    }
}
