package ru.vzljot.platform.reporting;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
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
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.operations.OperationalActorGuard;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
@PreAuthorize("hasAuthority('verification.bulk')")
class VerificationExecutionPlans {
    private static final Duration VALIDITY = Duration.ofMinutes(10);
    private static final String FIELDS = """
        id,preview_id,source_sha256,preview_sha256,plan_sha256,payload_sha256,payload_json,created_at,expires_at,total_ready
        """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final VerificationPreviewJobs previews;
    private final OperationalActorGuard actors;
    private final TransactionTemplate snapshots;
    private final Clock clock;

    VerificationExecutionPlans(JdbcTemplate jdbc, ObjectMapper json, VerificationPreviewJobs previews,
            OperationalActorGuard actors, PlatformTransactionManager manager, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.previews = previews;
        this.actors = actors;
        snapshots = new TransactionTemplate(manager);
        snapshots.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshots.setTimeout(20);
        this.clock = clock;
    }

    public Plan create(AuthenticatedUser actor, UUID previewId, String requestKey, String previewHash) {
        if (requestKey == null || !requestKey.matches("[A-Za-z0-9._:-]{1,120}") ||
                previewHash == null || !previewHash.matches("[0-9a-f]{64}")) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VERIFICATION_PLAN_INPUT_INVALID",
                "Укажите корректный ключ запроса и контрольную сумму проверки.");
        }
        try {
            return snapshots.execute(status -> prepare(actor, previewId, requestKey, previewHash));
        } catch (DuplicateKeyException | CannotSerializeTransactionException concurrent) {
            // Take a fresh snapshot if another request inserted the same key or changed the session row.
            return snapshots.execute(status -> prepare(actor, previewId, requestKey, previewHash));
        }
    }

    private Plan prepare(AuthenticatedUser actor, UUID previewId, String requestKey, String previewHash) {
        actors.lock(actor, "verification.bulk");
        var old = findRequest(actor.userId(), requestKey);
        if (old != null) return replay(old, previewId, previewHash);

        var original = previews.result(actor, previewId);
        var job = previews.get(actor, previewId);
        if (!original.previewSha256().equals(previewHash) || !job.previewSha256().equals(previewHash)) throw changed();
        var steps = checkedSteps(actor, previewId, previewHash);
        var created = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var expires = created.plus(VALIDITY);
        if (job.retainUntil().isBefore(expires)) throw new ApiException(HttpStatus.GONE, "VERIFICATION_PREVIEW_EXPIRED",
            "Срок хранения исходной проверки истекает. Загрузите файл заново.");

        var planId = UUID.randomUUID();
        String planHash = hash(planId, previewId, original.sourceSha256(), previewHash, created, expires, steps);
        String serialized = json.writeValueAsString(steps);
        jdbc.update("""
            INSERT INTO bulk_verification_execution_plan (id,preview_id,owner_id,request_key,preview_sha256,source_sha256,
                plan_sha256,payload_sha256,payload_json,created_at,expires_at,total_ready)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
            """, planId, previewId, actor.userId(), requestKey, previewHash, original.sourceSha256(), planHash,
            Sha256.hex(serialized), serialized, Timestamp.from(created), Timestamp.from(expires), steps.size());
        return new Plan(planId, previewId, original.sourceSha256(), previewHash, planHash, created, expires, steps);
    }

    private Stored findRequest(UUID ownerId, String requestKey) {
        return jdbc.query("SELECT " + FIELDS + "FROM bulk_verification_execution_plan WHERE owner_id=? AND request_key=?",
            VerificationExecutionPlans::stored, ownerId, requestKey).stream().findFirst().orElse(null);
    }

    private Plan replay(Stored saved, UUID previewId, String previewHash) {
        if (!saved.previewId().equals(previewId) || !saved.previewHash().equals(previewHash)) {
            throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_PLAN_KEY_REUSED",
                "Этот ключ уже использован для другой проверки.");
        }
        return decode(saved);
    }

    public Plan get(AuthenticatedUser actor, UUID previewId, UUID id) {
        if (actor == null) throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Требуется вход в систему.");
        var saved = jdbc.query("SELECT " + FIELDS + "FROM bulk_verification_execution_plan WHERE id=? AND preview_id=? AND owner_id=?",
            VerificationExecutionPlans::stored, id, previewId, actor.userId()).stream().findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "VERIFICATION_PLAN_NOT_FOUND", "План не найден."));
        return decode(saved);
    }

    void requireCurrent(AuthenticatedUser actor, Plan plan) {
        if (!checkedSteps(actor, plan.previewId(), plan.previewSha256()).equals(plan.steps())) throw changed();
    }

    private List<Step> checkedSteps(AuthenticatedUser actor, UUID previewId, String previewHash) {
        var current = previews.recheck(actor, previewId);
        if (!current.previewSha256().equals(previewHash)) throw changed();

        var ready = current.rows().stream().filter(row -> row.state() == VerificationPreviewService.State.VALID
            && "READY".equals(row.reason())).toList();
        if (ready.isEmpty()) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VERIFICATION_PLAN_EMPTY",
            "В проверке нет строк, готовых к изменению.");
        return steps(ready);
    }

    private List<Step> steps(List<VerificationPreviewService.Finding> ready) {
        var inventory = new HashMap<UUID, DateState>();
        jdbc.query("""
            SELECT id,installation_id,external_device_id,last_verification_date,next_verification_date,source_hash
            FROM vz_device_ref WHERE active AND id IN (
            """ + String.join(",", Collections.nCopies(ready.size(), "?")) + ")",
            (org.springframework.jdbc.core.RowCallbackHandler) rs -> inventory.put(rs.getObject("id", UUID.class),
                new DateState(rs.getObject("installation_id", UUID.class), rs.getInt("external_device_id"),
                    rs.getObject("last_verification_date", LocalDate.class), rs.getObject("next_verification_date", LocalDate.class),
                    rs.getString("source_hash"))), ready.stream().map(row -> row.device().id()).toArray());
        return ready.stream().map(row -> {
            var target = inventory.get(row.device().id());
            if (target == null || !target.sourceHash().equals(row.device().sourceHash())
                || !Objects.equals(target.next(), row.device().currentDate())) throw changed();
            return new Step(row.row(), row.device().id(), target.installation(), target.externalDeviceId(), target.sourceHash(),
                target.last(), target.next(), target.next() == null ? target.last() : target.next(), row.proposedDate());
        }).toList();
    }

    private Plan decode(Stored saved) {
        if (!saved.expiresAt().isAfter(clock.instant())) throw new ApiException(HttpStatus.GONE, "VERIFICATION_PLAN_EXPIRED",
            "Срок действия плана истёк. Подготовьте его заново.");
        if (!Sha256.hex(saved.payload()).equals(saved.payloadHash())) throw unavailable();
        List<Step> steps;
        try {
            steps = json.readValue(saved.payload(), new tools.jackson.core.type.TypeReference<List<Step>>() {});
        } catch (JacksonException invalid) {
            throw unavailable();
        }
        if (steps == null || steps.size() != saved.total() || !hash(saved.id(), saved.previewId(), saved.sourceHash(),
                saved.previewHash(), saved.createdAt(), saved.expiresAt(), steps).equals(saved.planHash())) throw unavailable();
        return new Plan(saved.id(), saved.previewId(), saved.sourceHash(), saved.previewHash(), saved.planHash(),
            saved.createdAt(), saved.expiresAt(), steps);
    }

    private String hash(UUID id, UUID previewId, String source, String preview, Instant created, Instant expires, List<Step> steps) {
        return Sha256.hex(json.writeValueAsString(List.of(1, id, previewId, source, preview, created, expires, steps)));
    }

    private static Stored stored(ResultSet rs, int row) throws SQLException {
        return new Stored(rs.getObject("id", UUID.class), rs.getObject("preview_id", UUID.class),
            rs.getString("source_sha256"), rs.getString("preview_sha256"), rs.getString("plan_sha256"),
            rs.getString("payload_sha256"), rs.getString("payload_json"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("expires_at").toInstant(), rs.getInt("total_ready"));
    }

    private static ApiException changed() {
        return new ApiException(HttpStatus.CONFLICT, "VERIFICATION_PREVIEW_CHANGED",
            "Данные реестра изменились. Загрузите файл и проверьте строки заново.");
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "VERIFICATION_PLAN_UNAVAILABLE",
            "Не удалось подтвердить целостность плана.");
    }

    record Plan(UUID id, UUID previewId, String sourceSha256, String previewSha256, String planSha256,
                Instant createdAt, Instant expiresAt, List<Step> steps) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Step(int row, UUID deviceId, UUID installationId, int externalDeviceId, String sourceSha256,
                LocalDate beforeLast, LocalDate beforeNext, LocalDate afterLast, LocalDate afterNext) {}
    private record DateState(UUID installation, int externalDeviceId, LocalDate last, LocalDate next, String sourceHash) {}
    private record Stored(UUID id, UUID previewId, String sourceHash, String previewHash, String planHash,
                          String payloadHash, String payload, Instant createdAt, Instant expiresAt, int total) {}
}
