package ru.vzljot.platform.inventory;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.ActionReauthenticationProofs;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.inventory.ReassignmentCommandEvidence.Claim;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.CommandPlan;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Disposition;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.ReviewEvidence;
import ru.vzljot.platform.operations.OperationalActorGuard;

@Service
@PreAuthorize("hasAuthority('integrations.manage')")
class ReassignmentCommandReviews {
    private static final String PROOF_ACTION = "device.reassign.review:";
    private final JdbcTemplate jdbc;
    private final ReassignmentWritePolicy writes;
    private final ReassignmentCommandEvidence evidence;
    private final OperationalActorGuard actors;
    private final ActionReauthenticationProofs proofs;
    private final TransactionTemplate tx;
    private final Clock clock;

    ReassignmentCommandReviews(JdbcTemplate jdbc, ReassignmentWritePolicy writes, ReassignmentCommandEvidence evidence,
            OperationalActorGuard actors, ActionReauthenticationProofs proofs, TransactionTemplate tx, Clock clock) {
        this.jdbc = jdbc;
        this.writes = writes;
        this.evidence = evidence;
        this.actors = actors;
        this.proofs = proofs;
        this.tx = tx;
        this.clock = clock;
    }

    public List<Pending> pending(UUID afterId) {
        return jdbc.query("""
            SELECT id,device_id,outcome,finished_at FROM device_reassignment_command
            WHERE state='NEEDS_REVIEW' AND reviewed_at IS NULL
              AND (?::uuid IS NULL OR (finished_at,id) > (SELECT finished_at,id
                FROM device_reassignment_command WHERE id=? AND state='NEEDS_REVIEW'))
            ORDER BY finished_at,id LIMIT 100
            """, (rs, row) -> new Pending(rs.getObject("id", UUID.class), rs.getObject("device_id", UUID.class),
                rs.getString("outcome"), rs.getTimestamp("finished_at").toInstant()), afterId, afterId);
    }

    public Receipt resolve(AuthenticatedUser actor, UUID id, Request input) {
        if (input == null || input.disposition() == null || input.reason() == null || input.reason().isBlank()
                || input.reason().length() > 500 || input.reason().chars().anyMatch(Character::isISOControl)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REASSIGNMENT_REVIEW_INPUT_INVALID",
                "Укажите результат проверки и обоснование.");
        }
        var reason = input.reason().strip();
        var saved = tx.execute(status -> {
            actors.lock(actor, "integrations.manage");
            return prior(id);
        });
        if (saved != null) return replay(actor, input.disposition(), reason, saved);

        var claim = jdbc.query("""
            SELECT id,owner_id,device_id,attempt_id,plan_json,plan_sha256,contract_sha256,started_at,lease_until
            FROM device_reassignment_command WHERE id=? AND state='NEEDS_REVIEW'
            """, ReassignmentCommandEvidence::mapClaim, id).stream().findFirst()
            .orElseThrow(ReassignmentCommandReviews::notFound);
        var plan = evidence.plan(claim);
        var gateway = writes.reviewGateway();
        if (plan == null || gateway == null || !evidence.matchesContract(gateway, plan, claim)) throw unavailable();

        var deadline = clock.instant().plusSeconds(10);
        ReviewEvidence result;
        try {
            result = gateway.inspect(new ReassignmentWriteGateway.Attempt(id, claim.attempt(), claim.contractHash(),
                deadline, plan)).orElse(null);
        } catch (RuntimeException inaccessible) {
            throw unavailable();
        }
        var disposition = input.disposition();
        if (!clock.instant().isBefore(deadline) || result == null || result.disposition() != disposition
                || !ReassignmentCommandEvidence.digestValid(result.evidenceSha256())
                || (disposition == Disposition.APPLIED && !ReassignmentCommandEvidence.readbackMatches(plan, result.readback()))) {
            throw new ApiException(HttpStatus.CONFLICT, "REASSIGNMENT_REVIEW_EVIDENCE_INCONCLUSIVE",
                "Данные Взлёт не подтверждают выбранный результат для этой попытки.");
        }

        return tx.execute(status -> close(actor, claim, plan, input, reason, result));
    }

    private Receipt close(AuthenticatedUser actor, Claim claim, CommandPlan plan, Request input, String reason,
            ReviewEvidence result) {
        actors.lock(actor, "integrations.manage");
        var id = claim.id();
        var locked = jdbc.query("""
            SELECT finished_at FROM device_reassignment_command
            WHERE id=? AND attempt_id=? AND state='NEEDS_REVIEW' FOR UPDATE
            """, (rs, row) -> rs.getTimestamp(1).toInstant(), id, claim.attempt());
        if (locked.isEmpty()) throw notFound();
        var saved = prior(id);
        if (saved != null) return replay(actor, input.disposition(), reason, saved);

        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var reviewedAt = now.isBefore(locked.getFirst()) ? locked.getFirst() : now;
        proofs.consume(actor, PROOF_ACTION + id, input.reauthenticationProof(), now);
        var event = result.disposition() == Disposition.APPLIED
            ? evidence.audit(claim, plan, result.readback(), reviewedAt, result.evidenceSha256(), actor.userId()) : null;
        jdbc.update("""
            INSERT INTO device_reassignment_command_review
                (command_id,reviewer_id,reason,disposition,evidence_sha256,reviewed_at,change_event_id)
            VALUES (?,?,?,?,?,?,?)
            """, id, actor.userId(), reason, result.disposition().name(), result.evidenceSha256(), Timestamp.from(reviewedAt), event);
        jdbc.update("UPDATE device_reassignment_command SET reviewed_at=? WHERE id=?", Timestamp.from(reviewedAt), id);
        return new Receipt(id, actor.userId(), reason, result.disposition(), result.evidenceSha256(), reviewedAt, event);
    }

    private Receipt prior(UUID id) {
        return jdbc.query("""
            SELECT command_id,reviewer_id,reason,disposition,evidence_sha256,reviewed_at,change_event_id
            FROM device_reassignment_command_review WHERE command_id=?
            """, (rs, row) -> new Receipt(rs.getObject("command_id", UUID.class), rs.getObject("reviewer_id", UUID.class),
                rs.getString("reason"), Disposition.valueOf(rs.getString("disposition")), rs.getString("evidence_sha256"),
                rs.getTimestamp("reviewed_at").toInstant(), rs.getObject("change_event_id", UUID.class)), id)
            .stream().findFirst().orElse(null);
    }

    private static Receipt replay(AuthenticatedUser actor, Disposition disposition, String reason, Receipt saved) {
        if (!saved.reviewerId().equals(actor.userId()) || saved.disposition() != disposition || !saved.reason().equals(reason)) {
            throw new ApiException(HttpStatus.CONFLICT, "REASSIGNMENT_COMMAND_ALREADY_REVIEWED",
                "Результат проверки уже зафиксирован.");
        }
        return saved;
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "REASSIGNMENT_COMMAND_REVIEW_NOT_FOUND", "Команда для проверки не найдена.");
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REASSIGNMENT_REVIEW_UNAVAILABLE",
            "Данные для проверки переназначения во Взлёт недоступны.");
    }

    record Request(Disposition disposition, String reason, String reauthenticationProof) {}
    record Pending(UUID commandId, UUID deviceId, String outcome, Instant reviewRequiredAt) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Receipt(UUID commandId, UUID reviewerId, String reason, Disposition disposition, String evidenceSha256,
                   Instant reviewedAt, UUID changeEventId) {}
}
