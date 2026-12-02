package ru.vzljot.platform.inventory;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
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
@PreAuthorize("hasAuthority('device.reassign')")
class ReassignmentCommands {
    private static final String RECEIPTS = """
        SELECT c.id,c.device_id,c.request_sha256,c.plan_sha256,c.reauthenticated_at,c.confirmed_at,c.finished_at,
            c.reviewed_at,COALESCE(r.change_event_id,c.change_event_id) AS change_event_id,
            CASE r.disposition WHEN 'APPLIED' THEN 'SUCCEEDED' WHEN 'NOT_APPLIED' THEN 'FAILED' ELSE c.state END AS state,
            CASE r.disposition WHEN 'APPLIED' THEN 'APPLIED' WHEN 'NOT_APPLIED' THEN 'REVIEWED_NOT_APPLIED'
                ELSE c.outcome END AS outcome,
            p.state AS publication_state,p.snapshot_generation,p.observed_at AS publication_observed_at
        FROM device_reassignment_command c
        LEFT JOIN device_reassignment_command_review r ON r.command_id=c.id AND r.reviewed_at=c.reviewed_at
        LEFT JOIN device_reassignment_publication p ON p.command_id=c.id
            AND p.change_event_id=COALESCE(r.change_event_id,c.change_event_id)
        """;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ReassignmentPreviewService previews;
    private final ReassignmentWritePolicy writes;
    private final OperationalActorGuard actors;
    private final ActionReauthenticationProofs proofs;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final TransactionTemplate snapshots;

    ReassignmentCommands(JdbcTemplate jdbc, ObjectMapper json, ReassignmentPreviewService previews,
            ReassignmentWritePolicy writes, OperationalActorGuard actors, ActionReauthenticationProofs proofs,
            Clock clock, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.json = json;
        this.previews = previews;
        this.writes = writes;
        this.actors = actors;
        this.proofs = proofs;
        this.clock = clock;
        transactions = new TransactionTemplate(manager);
        snapshots = new TransactionTemplate(manager);
        snapshots.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshots.setTimeout(20);
    }

    public Receipt confirm(AuthenticatedUser actor, UUID deviceId, String key, Request input) {
        if (input == null || input.previewSha256() == null || !input.previewSha256().matches("[0-9a-f]{64}")
                || key == null || !key.matches("[A-Za-z0-9._:-]{1,120}")) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REASSIGNMENT_CONFIRMATION_INPUT_INVALID",
                "Укажите контрольную сумму предпросмотра и ключ запроса.");
        }
        var request = new ReassignmentPreviewService.Request(input.destinationId(), input.effectiveAt(), input.reason());
        ReassignmentPreviewService.validate(request);
        var requestHash = Sha256.hex(json.writeValueAsString(List.of(1, deviceId, input.destinationId(),
            input.effectiveAt(), input.reason().strip(), input.previewSha256())));
        var prior = transactions.execute(status -> {
            actors.lock(actor, "device.reassign");
            return replay(actor, key, requestHash);
        });
        if (prior != null) return prior;
        if (!writes.configured()) throw disabled();

        var prepared = previews.prepare(deviceId, request);
        if (!prepared.preview().confirmationAvailable()) {
            if (prepared.preview().state() == ReassignmentPreviewRules.State.SOURCE_DEPENDENCIES_CHECKED) throw disabled();
            if (prepared.preview().state() == ReassignmentPreviewRules.State.SOURCE_REVIEW_REQUIRED) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REASSIGNMENT_SOURCE_EVIDENCE_UNAVAILABLE",
                    "Проверка зависимостей во Взлёт недоступна.");
            }
            throw changed();
        }
        if (!input.previewSha256().equals(prepared.preview().previewSha256())) throw changed();
        try {
            return snapshots.execute(status -> accept(actor, deviceId, key, input, request, requestHash, prepared));
        } catch (DuplicateKeyException | CannotSerializeTransactionException concurrent) {
            return snapshots.execute(status -> accept(actor, deviceId, key, input, request, requestHash, prepared));
        }
    }

    private Receipt accept(AuthenticatedUser actor, UUID deviceId, String key, Request input,
            ReassignmentPreviewService.Request request, String requestHash, ReassignmentPreviewService.Prepared prepared) {
        actors.lock(actor, "device.reassign");
        var prior = replay(actor, key, requestHash);
        if (prior != null) return prior;

        var local = previews.local(deviceId, request);
        if (!local.planSha256().equals(input.previewSha256())
                || local.preview().state() != ReassignmentPreviewRules.State.SOURCE_REVIEW_REQUIRED) throw changed();
        if (writes.contract(local.plan().installationId()).filter(prepared.contractSha256()::equals).isEmpty()) throw disabled();

        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var approved = proofs.consume(actor, "device.reassign:" + input.previewSha256(), input.reauthenticationProof(), now);
        var receipt = new Receipt(UUID.randomUUID(), deviceId, input.previewSha256(), approved, now, "PENDING", null, null, null, null, null);
        int inserted = jdbc.update("""
            INSERT INTO device_reassignment_command
                (id,owner_id,device_id,request_key,request_sha256,plan_sha256,contract_sha256,plan_json,
                 reauthenticated_at,confirmed_at)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT (device_id) WHERE state IN ('PENDING','EXECUTING','NEEDS_REVIEW') AND reviewed_at IS NULL DO NOTHING
            """, receipt.id(), actor.userId(), deviceId, key, requestHash, input.previewSha256(),
            prepared.contractSha256(), json.writeValueAsString(prepared.plan()), Timestamp.from(approved), Timestamp.from(now));
        if (inserted == 0) throw new ApiException(HttpStatus.CONFLICT, "REASSIGNMENT_DEVICE_HAS_ACTIVE_COMMAND",
            "Для прибора уже существует команда переназначения.");
        return receipt;
    }

    private Receipt replay(AuthenticatedUser actor, String key, String expectedHash) {
        var saved = jdbc.query(RECEIPTS + "WHERE c.owner_id=? AND c.request_key=?",
            ReassignmentCommands::stored, actor.userId(), key).stream().findFirst().orElse(null);
        if (saved == null) return null;
        if (!saved.requestHash().equals(expectedHash)) {
            throw new ApiException(HttpStatus.CONFLICT, "REASSIGNMENT_CONFIRMATION_KEY_REUSED",
                "Этот ключ уже использован для другого переназначения.");
        }
        return saved.receipt();
    }

    public Recent recent(AuthenticatedUser actor, UUID deviceId) {
        if (actor == null) throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Требуется вход в систему.");
        var receipts = jdbc.query(RECEIPTS + """
            WHERE c.owner_id=? AND c.device_id=?
            ORDER BY c.confirmed_at DESC,c.id DESC LIMIT 20
            """, ReassignmentCommands::stored, actor.userId(), deviceId);
        return new Recent(receipts.stream().map(Stored::receipt).toList());
    }

    public Receipt get(AuthenticatedUser actor, UUID deviceId, UUID receiptId) {
        if (actor == null) throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Требуется вход в систему.");
        return jdbc.query(RECEIPTS + "WHERE c.id=? AND c.device_id=? AND c.owner_id=?",
            ReassignmentCommands::stored, receiptId, deviceId, actor.userId()).stream().findFirst().map(Stored::receipt)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "REASSIGNMENT_COMMAND_NOT_FOUND", "Команда не найдена."));
    }

    private static Stored stored(ResultSet rs, int row) throws SQLException {
        var finished = rs.getTimestamp("finished_at");
        var reviewed = rs.getTimestamp("reviewed_at");
        var publicationState = rs.getString("publication_state");
        var publicationTime = rs.getTimestamp("publication_observed_at");
        var publication = publicationState == null ? null : new Publication(publicationState,
            rs.getObject("snapshot_generation", Long.class), publicationTime == null ? null : publicationTime.toInstant());
        return new Stored(rs.getString("request_sha256"), new Receipt(rs.getObject("id", UUID.class),
            rs.getObject("device_id", UUID.class), rs.getString("plan_sha256"), rs.getTimestamp("reauthenticated_at").toInstant(),
            rs.getTimestamp("confirmed_at").toInstant(), rs.getString("state"), rs.getString("outcome"),
            finished == null ? null : finished.toInstant(), reviewed == null ? null : reviewed.toInstant(),
            rs.getObject("change_event_id", UUID.class), publication));
    }

    private static ApiException disabled() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REASSIGNMENT_WRITE_DISABLED",
            "Применение переназначения отключено.");
    }

    private static ApiException changed() {
        return new ApiException(HttpStatus.CONFLICT, "REASSIGNMENT_PREVIEW_CHANGED",
            "Проверьте текущие данные и сформируйте новый предварительный просмотр.");
    }

    record Request(UUID destinationId, Instant effectiveAt, String reason, String previewSha256, String reauthenticationProof) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Receipt(UUID id, UUID deviceId, String previewSha256, Instant reauthenticatedAt, Instant confirmedAt,
                   String state, String outcome, Instant finishedAt, Instant reviewedAt, UUID changeEventId,
                   Publication publication) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Publication(String state, Long generation, Instant observedAt) {}
    record Recent(List<Receipt> items) {}
    private record Stored(String requestHash, Receipt receipt) {}
}
