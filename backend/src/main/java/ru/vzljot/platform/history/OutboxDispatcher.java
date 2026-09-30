package ru.vzljot.platform.history;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Claims one message at a time and commits local consumer effects with publication. */
@Service
public class OutboxDispatcher {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final List<OutboxConsumer> consumers;
    private final TransactionTemplate transactions;
    private final MeterRegistry metrics;
    private final boolean enabled;

    public OutboxDispatcher(JdbcTemplate jdbc, ObjectMapper json, List<OutboxConsumer> consumers,
                            PlatformTransactionManager manager, MeterRegistry metrics,
                            @Value("${app.outbox.enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.json = json;
        this.consumers = List.copyOf(consumers);
        this.transactions = new TransactionTemplate(manager);
        this.metrics = metrics;
        this.enabled = enabled;
        if (enabled && consumers.isEmpty())
            throw new IllegalStateException("Outbox dispatch requires a registered consumer");
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-delay-ms:5000}")
    public void poll() {
        if (!enabled) return;
        for (int processed = 0; processed < 100 && runOnce(); processed++) {
            // A bounded batch drains a burst without monopolizing the scheduler.
        }
    }

    /** Returns false when no supported, ready message exists. */
    public boolean runOnce() {
        var types = consumers.stream().flatMap(c -> c.eventTypes().stream()).distinct().sorted().toList();
        if (types.isEmpty()) return false;
        var claim = transactions.execute(status -> claim(types));
        if (claim == null) return false;
        try {
            transactions.executeWithoutResult(status -> publish(claim));
            metrics.counter("vzljot.outbox.delivery", "outcome", "published").increment();
        } catch (Exception failure) {
            // A failed local consumer transaction rolls back its effects. External consumers
            // must use the event UUID as an idempotency key if a retry follows an uncertain result.
            fail(claim);
            metrics.counter("vzljot.outbox.delivery", "outcome", "retry").increment();
        }
        return true;
    }

    private Claim claim(List<String> types) {
        var placeholders = String.join(",", java.util.Collections.nCopies(types.size(), "?"));
        var values = new ArrayList<Object>(types);
        var token = UUID.randomUUID();
        values.add(token);
        var rows = jdbc.query("""
                WITH candidate AS (
                    SELECT id FROM outbox_event
                    WHERE published_at IS NULL AND next_attempt_at <= now()
                      AND (claimed_until IS NULL OR claimed_until <= now())
                      AND event_type IN (%s)
                    ORDER BY next_attempt_at, created_at, id
                    FOR UPDATE SKIP LOCKED LIMIT 1
                )
                UPDATE outbox_event o
                   SET claim_token=?, claimed_until=now()+interval '2 minutes',
                       attempt_count=o.attempt_count+1
                  FROM candidate c WHERE o.id=c.id
                RETURNING o.id,o.claim_token,o.event_type,o.aggregate_type,o.aggregate_id,o.payload,o.attempt_count
                """.formatted(placeholders), this::mapClaim, values.toArray());
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private Claim mapClaim(ResultSet rs, int row) throws SQLException {
        var payload = json.readTree(rs.getString("payload"));
        var eventIdNode = payload.get("changeEventId");
        var outboxId = rs.getObject("id", UUID.class);
        UUID eventId = outboxId;
        if (eventIdNode != null) {
            try { eventId = UUID.fromString(eventIdNode.asText()); }
            catch (IllegalArgumentException ignored) { /* Legacy payloads use the outbox ID. */ }
        }
        return new Claim(outboxId, rs.getObject("claim_token", UUID.class),
                new OutboxConsumer.Message(outboxId, eventId, rs.getString("event_type"),
                        rs.getString("aggregate_type"), rs.getObject("aggregate_id", UUID.class),
                        payload, rs.getInt("attempt_count")));
    }

    private void publish(Claim claim) {
        var locked = jdbc.query("""
                SELECT id FROM outbox_event WHERE id=? AND claim_token=?
                    AND published_at IS NULL AND claimed_until>now() FOR UPDATE
                """, (rs, row) -> rs.getObject("id", UUID.class), claim.id(), claim.token());
        if (locked.isEmpty()) throw new IllegalStateException("Outbox claim was reclaimed");
        for (var consumer : consumers) {
            if (consumer.eventTypes().contains(claim.message().eventType())) consumer.accept(claim.message());
        }
        jdbc.update("""
                UPDATE outbox_event SET published_at=now(), claim_token=null, claimed_until=null, last_error=null
                WHERE id=? AND claim_token=? AND published_at IS NULL
                """, claim.id(), claim.token());
    }

    private void fail(Claim claim) {
        var seconds = Math.min(3600, 1L << Math.min(12, claim.message().attemptCount()));
        jdbc.update("""
                UPDATE outbox_event SET claim_token=null, claimed_until=null,
                    next_attempt_at=now()+(? * interval '1 second'), last_error='CONSUMER_FAILED'
                WHERE id=? AND claim_token=? AND published_at IS NULL
                """, seconds, claim.id(), claim.token());
    }

    private record Claim(UUID id, UUID token, OutboxConsumer.Message message) {}
}
