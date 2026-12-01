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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.history.HistoryWriter;
import ru.vzljot.platform.identity.RoleCode;

@Repository
class VerificationCommands {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private final JdbcTemplate jdbc;
    private final HistoryWriter history;
    private final Clock clock;

    VerificationCommands(JdbcTemplate jdbc, HistoryWriter history, Clock clock) {
        this.jdbc = jdbc;
        this.history = history;
        this.clock = clock;
    }

    void enqueue(UUID confirmation, Instant now, List<VerificationExecutionPlans.Step> steps) {
        // Competing batches acquire overlapping device slots in the same order.
        var values = steps.stream().sorted(Comparator.comparing(VerificationExecutionPlans.Step::deviceId))
            .map(step -> new Object[]{UUID.randomUUID(), confirmation, step.row(), step.deviceId(), step.installationId(),
                step.externalDeviceId(), step.sourceSha256(), step.beforeLast(), step.beforeNext(), step.afterLast(),
                step.afterNext(), Timestamp.from(now)}).toList();
        for (int inserted : jdbc.batchUpdate("""
            INSERT INTO bulk_verification_command (id,confirmation_id,row_number,device_id,installation_id,
                external_device_id,source_sha256,before_last,before_next,after_last,after_next,queued_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT (device_id) WHERE state IN ('PENDING','EXECUTING','NEEDS_REVIEW') AND reviewed_at IS NULL DO NOTHING
            """, values)) {
            if (inserted == 0) throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_DEVICE_HAS_ACTIVE_COMMAND",
                "Для одного из приборов уже выполняется изменение или требуется ручная проверка.");
        }
    }

    List<Status> list(UUID confirmation) {
        return jdbc.query("""
            SELECT c.id,c.row_number,c.device_id,
                CASE r.disposition WHEN 'APPLIED' THEN 'SUCCEEDED' WHEN 'NOT_APPLIED' THEN 'FAILED' ELSE c.state END state,
                CASE r.disposition WHEN 'APPLIED' THEN 'REVIEW_APPLIED'
                    WHEN 'NOT_APPLIED' THEN 'REVIEW_NOT_APPLIED' ELSE c.outcome END outcome,
                c.queued_at,c.started_at,coalesce(r.reviewed_at,c.finished_at) finished_at,
                coalesce(r.change_event_id,c.change_event_id) change_event_id
            FROM bulk_verification_command c LEFT JOIN bulk_verification_command_review r ON r.command_id=c.id
            WHERE c.confirmation_id=? ORDER BY c.row_number
            """, (rs, row) -> new Status(rs.getObject("id", UUID.class), rs.getInt("row_number"),
                rs.getObject("device_id", UUID.class), rs.getString("state"), rs.getString("outcome"),
                instant(rs, "queued_at"), instant(rs, "started_at"), instant(rs, "finished_at"),
                rs.getObject("change_event_id", UUID.class)), confirmation);
    }

    Optional<Claim> claim() {
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return jdbc.query("""
            WITH candidate AS (
                SELECT id FROM bulk_verification_command WHERE state='PENDING' AND queued_at<=?
                ORDER BY queued_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
            )
            UPDATE bulk_verification_command c SET state='EXECUTING',attempt_id=?,started_at=?,lease_until=?
            FROM candidate,bulk_verification_confirmation r
            WHERE c.id=candidate.id AND r.id=c.confirmation_id
            RETURNING c.*,r.owner_id,r.reason,r.write_contract_sha256
            """, VerificationCommands::mapClaim, Timestamp.from(now), UUID.randomUUID(), Timestamp.from(now),
            Timestamp.from(now.plus(LEASE))).stream().findFirst();
    }

    Set<UUID> installations(UUID confirmation) {
        return Set.copyOf(jdbc.queryForList("""
            SELECT DISTINCT installation_id FROM bulk_verification_command WHERE confirmation_id=?
            """, UUID.class, confirmation));
    }

    boolean requesterCanExecute(UUID owner) {
        return jdbc.queryForList("""
            SELECT r.role_code FROM user_role r JOIN app_user u ON u.id=r.user_id
            WHERE u.id=? AND u.enabled AND NOT u.force_password_change
            """, String.class, owner).stream().map(RoleCode::valueOf)
            .anyMatch(role -> role.permissions().contains("verification.bulk"));
    }

    void recoverExpired() {
        var now = Timestamp.from(clock.instant());
        jdbc.update("""
            WITH expired AS (
                SELECT id FROM bulk_verification_command WHERE state='EXECUTING' AND lease_until<=?
                ORDER BY lease_until,id LIMIT 500 FOR UPDATE SKIP LOCKED
            )
            UPDATE bulk_verification_command c SET state='NEEDS_REVIEW',outcome='LEASE_EXPIRED',finished_at=?
            FROM expired WHERE c.id=expired.id
            """, now, now);
    }

    @Transactional
    public void finish(Claim claim, Outcome outcome, String evidence) {
        var lease = jdbc.query("""
            SELECT lease_until FROM bulk_verification_command WHERE id=? AND attempt_id=? AND state='EXECUTING' FOR UPDATE
            """, (rs, row) -> instant(rs, "lease_until"), claim.id(), claim.attempt()).stream().findFirst();
        if (lease.isEmpty()) return;
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!now.isBefore(lease.get())) outcome = Outcome.LEASE_EXPIRED;
        var event = outcome == Outcome.APPLIED ? audit(claim, now, evidence, null) : null;
        jdbc.update("""
            UPDATE bulk_verification_command SET state=?,outcome=?,finished_at=?,evidence_sha256=?,change_event_id=? WHERE id=?
            """, outcome.state, outcome.name(), Timestamp.from(now), event == null ? null : evidence, event, claim.id());
    }

    UUID audit(Claim claim, Instant now, String evidence, UUID reviewer) {
        var step = claim.step();
        var metadata = new java.util.LinkedHashMap<String, Object>();
        metadata.put("commandId", claim.id());
        metadata.put("confirmationId", claim.confirmation());
        metadata.put("sourceEvidenceSha256", evidence);
        metadata.put("reason", claim.reason());
        if (reviewer != null) metadata.put("reviewerId", reviewer);

        return history.record(new HistoryWriter.Change("DEVICE", step.deviceId(), "DEVICE_VERIFICATION_CHANGED",
            "APPLICATION", claim.owner(), now, "EXACT", null, now, new Dates(step.beforeLast(), step.beforeNext()),
            new Dates(step.afterLast(), step.afterNext()),
            metadata, Map.of("commandId", claim.id())));
    }

    static Claim mapClaim(ResultSet rs, int row) throws SQLException {
        var step = new VerificationExecutionPlans.Step(rs.getInt("row_number"), rs.getObject("device_id", UUID.class),
            rs.getObject("installation_id", UUID.class), rs.getInt("external_device_id"), rs.getString("source_sha256"),
            rs.getObject("before_last", LocalDate.class), rs.getObject("before_next", LocalDate.class),
            rs.getObject("after_last", LocalDate.class), rs.getObject("after_next", LocalDate.class));
        return new Claim(rs.getObject("id", UUID.class), rs.getObject("confirmation_id", UUID.class),
            rs.getObject("owner_id", UUID.class), rs.getObject("attempt_id", UUID.class), rs.getString("reason"),
            rs.getString("write_contract_sha256"), instant(rs, "lease_until"), step);
    }

    static Instant instant(ResultSet rs, String name) throws SQLException {
        var timestamp = rs.getTimestamp(name);
        return timestamp == null ? null : timestamp.toInstant();
    }

    enum Outcome {
        APPLIED("SUCCEEDED"), SOURCE_STALE("FAILED"), WRITE_CONTRACT_CHANGED("FAILED"), AUTHORIZATION_REVOKED("FAILED"),
        SOURCE_UNCERTAIN("NEEDS_REVIEW"), LEASE_EXPIRED("NEEDS_REVIEW");

        final String state;
        Outcome(String state) { this.state = state; }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Status(UUID id, int row, UUID deviceId, String state, String outcome, Instant queuedAt,
                  Instant startedAt, Instant finishedAt, UUID changeEventId) {}
    record Claim(UUID id, UUID confirmation, UUID owner, UUID attempt, String reason,
                 String contractSha256, Instant deadline, VerificationExecutionPlans.Step step) {}
    private record Dates(LocalDate lastVerificationDate, LocalDate nextVerificationDate) {}
}
