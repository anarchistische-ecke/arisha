package ru.vzljot.platform.history;

import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Consumers must deduplicate durable effects by message ID; delivery can repeat. */
public interface OutboxConsumer {
    Set<String> eventTypes();
    void accept(Message message);

    record Message(UUID outboxId, UUID eventId, String eventType, String aggregateType,
                   UUID aggregateId, JsonNode payload, int attemptCount) {}
}
