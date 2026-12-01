package ru.vzljot.platform.reporting;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.ActionReauthenticationProofs;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.operations.OperationalActorGuard;

@Service
@PreAuthorize("hasAuthority('integrations.manage')")
class VerificationCommandReviews {
    private static final String PROOF_ACTION = "verification.bulk.review:";
    private final JdbcTemplate jdbc;
    private final VerificationCommands commands;
    private final ActionReauthenticationProofs proofs;
    private final OperationalActorGuard actors;
    private final ObjectProvider<VerificationWriteGateway> gateways;
    private final TransactionTemplate tx;
    private final Clock clock;

    VerificationCommandReviews(JdbcTemplate jdbc, VerificationCommands commands, ActionReauthenticationProofs proofs,
            OperationalActorGuard actors, ObjectProvider<VerificationWriteGateway> gateways,
            TransactionTemplate tx, Clock clock) {
        this.jdbc = jdbc;
        this.commands = commands;
        this.proofs = proofs;
        this.actors = actors;
        this.gateways = gateways;
        this.tx = tx;
        this.clock = clock;
    }

    public List<Pending> pending(UUID afterId) {
        return jdbc.query("""
            SELECT id,confirmation_id,row_number,device_id,outcome,finished_at FROM bulk_verification_command
            WHERE state='NEEDS_REVIEW' AND reviewed_at IS NULL
            AND (?::uuid IS NULL OR (finished_at,id) >
                (SELECT finished_at,id FROM bulk_verification_command WHERE id=? AND state='NEEDS_REVIEW'))
            ORDER BY finished_at,id LIMIT 100
            """, (rs, row) -> new Pending(rs.getObject("id", UUID.class), rs.getObject("confirmation_id", UUID.class),
                rs.getInt("row_number"), rs.getObject("device_id", UUID.class), rs.getString("outcome"),
                VerificationCommands.instant(rs, "finished_at")), afterId, afterId);
    }

    public Receipt resolve(AuthenticatedUser actor, UUID id, Request input) {
        if (input == null || input.disposition() == null || input.reason() == null || input.reason().isBlank()
                || input.reason().length() > 500 || input.reason().chars().anyMatch(Character::isISOControl)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VERIFICATION_REVIEW_INPUT_INVALID",
                "Укажите результат проверки и обоснование.");
        }
        String reason = input.reason().strip();
        var existing = receipt(id);
        if (existing != null) return replay(actor, input, reason, existing);

        var claim = jdbc.query("""
            SELECT c.*,r.owner_id,r.reason,r.write_contract_sha256 FROM bulk_verification_command c
            JOIN bulk_verification_confirmation r ON r.id=c.confirmation_id
            WHERE c.id=? AND c.state='NEEDS_REVIEW'
            """, VerificationCommands::mapClaim, id).stream().findFirst().orElseThrow(VerificationCommandReviews::notFound);
        var gateway = gateways.getIfUnique();
        if (gateway == null) throw unavailable();
        var installations = commands.installations(claim.confirmation());
        var deadline = clock.instant().plusSeconds(10);
        VerificationWriteGateway.ReviewEvidence evidence;
        try {
            if (gateway.approvedContract(installations).filter(claim.contractSha256()::equals).isEmpty()) throw unavailable();
            evidence = gateway.inspect(new VerificationWriteGateway.Attempt(id, claim.attempt(), claim.contractSha256(),
                deadline, claim.step())).orElse(null);
        } catch (RuntimeException error) {
            throw unavailable();
        }
        if (!clock.instant().isBefore(deadline) || evidence == null || evidence.disposition() != input.disposition()
                || evidence.evidenceSha256() == null || !evidence.evidenceSha256().matches("[0-9a-f]{64}")) {
            throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_REVIEW_EVIDENCE_INCONCLUSIVE",
                "Данные Взлёт не подтверждают выбранный результат.");
        }
        return tx.execute(status -> close(actor, claim, input, reason, evidence.evidenceSha256()));
    }

    private Receipt close(AuthenticatedUser actor, VerificationCommands.Claim claim, Request input, String reason,
            String evidence) {
        actors.lock(actor, "integrations.manage");
        var id = claim.id();
        if (jdbc.query("""
            SELECT id FROM bulk_verification_command WHERE id=? AND attempt_id=? AND state='NEEDS_REVIEW' FOR UPDATE
            """, (rs, row) -> rs.getObject(1, UUID.class), id, claim.attempt()).isEmpty()) throw notFound();
        var existing = receipt(id);
        if (existing != null) return replay(actor, input, reason, existing);

        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        proofs.consume(actor, PROOF_ACTION + id, input.reauthenticationProof(), now);
        var event = input.disposition() == VerificationWriteGateway.Disposition.APPLIED
            ? commands.audit(claim, now, evidence, actor.userId()) : null;
        var time = Timestamp.from(now);
        jdbc.update("""
            INSERT INTO bulk_verification_command_review
                (command_id,reviewer_id,reason,disposition,evidence_sha256,reviewed_at,change_event_id)
            VALUES (?,?,?,?,?,?,?)
            """, id, actor.userId(), reason, input.disposition().name(), evidence, time, event);
        jdbc.update("UPDATE bulk_verification_command SET reviewed_at=? WHERE id=?", time, id);
        return new Receipt(id, actor.userId(), reason, input.disposition(), evidence, now, event);
    }

    private Receipt receipt(UUID id) {
        return jdbc.query("""
            SELECT * FROM bulk_verification_command_review WHERE command_id=?
            """, (rs, row) -> new Receipt(rs.getObject("command_id", UUID.class), rs.getObject("reviewer_id", UUID.class),
                rs.getString("reason"), VerificationWriteGateway.Disposition.valueOf(rs.getString("disposition")),
                rs.getString("evidence_sha256"), VerificationCommands.instant(rs, "reviewed_at"),
                rs.getObject("change_event_id", UUID.class)), id).stream().findFirst().orElse(null);
    }

    private static Receipt replay(AuthenticatedUser actor, Request input, String reason, Receipt existing) {
        if (!existing.reviewerId().equals(actor.userId()) || existing.disposition() != input.disposition()
                || !existing.reason().equals(reason)) {
            throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_COMMAND_ALREADY_REVIEWED",
                "Результат проверки уже зафиксирован.");
        }
        return existing;
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "VERIFICATION_REVIEW_UNAVAILABLE",
            "Проверка подтверждающих данных Взлёт недоступна.");
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "VERIFICATION_COMMAND_REVIEW_NOT_FOUND", "Команда для проверки не найдена.");
    }

    record Request(VerificationWriteGateway.Disposition disposition, String reason, String reauthenticationProof) {}
    record Pending(UUID id, UUID confirmationId, int row, UUID deviceId, String outcome, Instant reviewRequiredAt) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Receipt(UUID commandId, UUID reviewerId, String reason, VerificationWriteGateway.Disposition disposition,
                   String evidenceSha256, Instant reviewedAt, UUID changeEventId) {}
}
