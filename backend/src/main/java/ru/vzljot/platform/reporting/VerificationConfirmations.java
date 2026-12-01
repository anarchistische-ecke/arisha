package ru.vzljot.platform.reporting;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.ActionReauthenticationProofs;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.operations.OperationalActorGuard;
import tools.jackson.databind.ObjectMapper;

@Service
@PreAuthorize("hasAuthority('verification.bulk')")
class VerificationConfirmations {
    private static final String FIELDS = "id, preview_id, plan_id, request_sha256, reauthenticated_at, confirmed_at";
    private static final String PROOF_ACTION = "verification.bulk.confirm:";

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final OperationalActorGuard actors;
    private final VerificationExecutionPlans plans;
    private final ObjectProvider<VerificationWriteGateway> gateways;
    private final VerificationCommands commands;
    private final ActionReauthenticationProofs proofs;
    private final boolean enabled;
    private final Clock clock;
    private final TransactionTemplate snapshots;

    VerificationConfirmations(JdbcTemplate jdbc, ObjectMapper json, OperationalActorGuard actors,
            VerificationExecutionPlans plans, ObjectProvider<VerificationWriteGateway> gateways, VerificationCommands commands, ActionReauthenticationProofs proofs,
            @Value("${app.verification.confirmation-enabled:false}") boolean enabled, Clock clock,
            PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.json = json;
        this.actors = actors;
        this.plans = plans;
        this.gateways = gateways;
        this.commands = commands;
        this.proofs = proofs;
        this.enabled = enabled;
        this.clock = clock;
        snapshots = new TransactionTemplate(manager);
        snapshots.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshots.setTimeout(20);
    }

    public Receipt confirm(AuthenticatedUser actor, UUID previewId, String key, Request input) {
        if (input == null || input.planId() == null || input.planSha256() == null
                || !input.planSha256().matches("[0-9a-f]{64}") || key == null || !key.matches("[A-Za-z0-9._:-]{1,120}")
                || input.reason() == null || input.reason().isBlank() || input.reason().length() > 500
                || input.reason().chars().anyMatch(Character::isISOControl)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VERIFICATION_CONFIRMATION_INPUT_INVALID",
                "Укажите план, его контрольную сумму, ключ запроса и причину подтверждения.");
        }
        String reason = input.reason().strip();
        String hash = Sha256.hex(json.writeValueAsString(List.of(1, previewId, input.planId(), input.planSha256(), reason)));
        try {
            return snapshots.execute(status -> accept(actor, previewId, key, input, reason, hash));
        } catch (DuplicateKeyException | CannotSerializeTransactionException concurrent) {
            return snapshots.execute(status -> accept(actor, previewId, key, input, reason, hash));
        }
    }

    private Receipt accept(AuthenticatedUser actor, UUID previewId, String key, Request input, String reason, String hash) {
        actors.lock(actor, "verification.bulk");
        var prior = jdbc.query("SELECT " + FIELDS +
            " FROM bulk_verification_confirmation WHERE owner_id=? AND request_key=?",
            VerificationConfirmations::stored, actor.userId(), key).stream().findFirst().orElse(null);
        if (prior != null) {
            if (!prior.requestHash().equals(hash)) {
                throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_CONFIRMATION_KEY_REUSED",
                    "Этот ключ уже использован для другого подтверждения.");
            }
            return prior.receipt();
        }
        var gateway = enabled ? gateways.getIfUnique() : null;
        if (gateway == null) throw disabled();
        if (alreadyConfirmed(actor, previewId, input.planId())) {
            throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_PLAN_ALREADY_CONFIRMED", "Этот план уже подтверждён.");
        }

        var plan = plans.get(actor, previewId, input.planId());
        if (!plan.planSha256().equals(input.planSha256())) {
            throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_PLAN_HASH_CHANGED",
                "Контрольная сумма плана изменилась. Откройте план заново.");
        }
        String contract = approvedContract(gateway, plan).orElseThrow(VerificationConfirmations::disabled);
        plans.requireCurrent(actor, plan);

        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!now.isBefore(plan.expiresAt())) {
            throw new ApiException(HttpStatus.GONE, "VERIFICATION_PLAN_EXPIRED", "Срок действия плана истёк.");
        }
        var approvedAt = proofs.consume(actor, PROOF_ACTION + plan.id(), input.reauthenticationProof(), now);
        var receipt = new Receipt(UUID.randomUUID(), previewId, input.planId(), approvedAt, now);
        jdbc.update("""
            INSERT INTO bulk_verification_confirmation
                (id,plan_id,preview_id,owner_id,request_key,request_sha256,write_contract_sha256,reason,reauthenticated_at,confirmed_at)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """, receipt.id(), receipt.planId(), previewId, actor.userId(), key, hash, contract, reason,
            Timestamp.from(approvedAt), Timestamp.from(now));
        commands.enqueue(receipt.id(), now, plan.steps());
        return receipt;
    }

    public Availability availability(AuthenticatedUser actor, UUID previewId, UUID planId) {
        var plan = plans.get(actor, previewId, planId);
        var gateway = enabled ? gateways.getIfUnique() : null;
        return new Availability(gateway != null && !alreadyConfirmed(actor, previewId, planId)
            && approvedContract(gateway, plan).isPresent());
    }

    private boolean alreadyConfirmed(AuthenticatedUser actor, UUID previewId, UUID planId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM bulk_verification_confirmation WHERE plan_id=? AND preview_id=? AND owner_id=?)
            """, Boolean.class, planId, previewId, actor.userId()));
    }

    private static Optional<String> approvedContract(VerificationWriteGateway gateway, VerificationExecutionPlans.Plan plan) {
        var installations = plan.steps().stream().map(VerificationExecutionPlans.Step::installationId)
            .collect(Collectors.toUnmodifiableSet());
        try {
            return gateway.approvedContract(installations).filter(value -> value.matches("[0-9a-f]{64}"));
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    public List<Receipt> recent(AuthenticatedUser actor, UUID previewId) {
        if (actor == null) throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Требуется вход в систему.");
        return jdbc.query("SELECT " + FIELDS + " FROM bulk_verification_confirmation WHERE preview_id=? AND owner_id=?"
            + " ORDER BY confirmed_at DESC,id DESC LIMIT 25", VerificationConfirmations::stored, previewId, actor.userId())
            .stream().map(Stored::receipt).toList();
    }

    public Receipt get(AuthenticatedUser actor, UUID previewId, UUID id) {
        if (actor == null) throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Требуется вход в систему.");
        return jdbc.query("SELECT " + FIELDS +
            " FROM bulk_verification_confirmation WHERE id=? AND preview_id=? AND owner_id=?",
            VerificationConfirmations::stored, id, previewId, actor.userId()).stream().findFirst().map(Stored::receipt)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "VERIFICATION_CONFIRMATION_NOT_FOUND",
                "Подтверждение не найдено."));
    }

    public List<VerificationCommands.Status> listCommands(AuthenticatedUser actor, UUID previewId, UUID id) {
        return commands.list(get(actor, previewId, id).id());
    }

    private static Stored stored(ResultSet rs, int row) throws SQLException {
        return new Stored(new Receipt(rs.getObject("id", UUID.class), rs.getObject("preview_id", UUID.class),
            rs.getObject("plan_id", UUID.class), rs.getTimestamp("reauthenticated_at").toInstant(),
            rs.getTimestamp("confirmed_at").toInstant()), rs.getString("request_sha256"));
    }

    private static ApiException disabled() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "VERIFICATION_WRITE_DISABLED",
            "Применение дат поверки в Взлёт отключено.");
    }

    record Availability(boolean available) {}
    record Request(UUID planId, String planSha256, String reason, String reauthenticationProof) {}
    record Receipt(UUID id, UUID previewId, UUID planId, Instant reauthenticatedAt, Instant confirmedAt) {}
    private record Stored(Receipt receipt, String requestHash) {}
}
