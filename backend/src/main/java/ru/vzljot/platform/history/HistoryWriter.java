package ru.vzljot.platform.history;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** The public write boundary for an audit event and its matching outbox message. */
@Service
public class HistoryWriter {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public HistoryWriter(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public record Change(String entityType, UUID entityId, String eventType, String source,
                         UUID actorUserId, Instant occurredAt, String precision,
                         Instant observedAfter, Instant observedAt, Object beforeValues,
                         Object afterValues, Object metadata, Map<String, ?> outboxData) {}

    /** Joins the caller's transaction, so a failed outbox insert also rolls back the domain change. */
    @Transactional
    public UUID record(Change change) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO change_event(id, entity_type, entity_id, event_type, source, actor_user_id,
                    occurred_at, precision, observed_after, observed_at, before_values, after_values, metadata)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb)
                """, id, change.entityType(), change.entityId(), change.eventType(), change.source(),
                change.actorUserId(), Timestamp.from(change.occurredAt()), change.precision(),
                change.observedAfter() == null ? null : Timestamp.from(change.observedAfter()),
                Timestamp.from(change.observedAt()), serialize(change.beforeValues()),
                serialize(change.afterValues()), serialize(change.metadata() == null ? Map.of() : change.metadata()));
        var payload = new LinkedHashMap<String, Object>();
        payload.put("changeEventId", id);
        if (change.outboxData() != null) payload.putAll(change.outboxData());
        jdbc.update("""
                INSERT INTO outbox_event(id, event_type, aggregate_type, aggregate_id, payload, created_at)
                VALUES (?, ?, ?, ?, ?::jsonb, now())
                """, UUID.randomUUID(), change.eventType(), change.entityType(), change.entityId(), serialize(payload));
        return id;
    }

    private String serialize(Object value) { return value == null ? null : json.writeValueAsString(value); }
}
