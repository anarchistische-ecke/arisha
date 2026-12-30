package ru.vzljot.platform.history;

import static org.junit.jupiter.api.Assertions.*;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import ru.vzljot.platform.IsolatedSchemaTest;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OutboxDispatcherIntegrationTest extends IsolatedSchemaTest {
    private static final String SCHEMA = "outbox_test_" + UUID.randomUUID().toString().replace("-", "");
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PlatformTransactionManager manager;
    @Autowired MeterRegistry metrics;
    @Autowired HistoryWriter writer;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv("TEST_POSTGRES_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("TEST_POSTGRES_PASSWORD"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }

    private UUID append(String type) {
        return writer.record(new HistoryWriter.Change("TEST_ENTITY", UUID.randomUUID(), type,
                "APPLICATION", null, Instant.now(), "EXACT", null, Instant.now(), null, null,
                Map.of(), Map.of()));
    }

    private OutboxDispatcher dispatcher(String type, AtomicBoolean failOnce) {
        var consumer = new OutboxConsumer() {
            public Set<String> eventTypes() { return Set.of(type); }
            public void accept(Message message) {
                jdbc.update("INSERT INTO outbox_test_effect(event_id) VALUES (?) ON CONFLICT DO NOTHING", message.eventId());
                if (failOnce.getAndSet(false)) throw new IllegalStateException("Test consumer failure");
            }
        };
        return new OutboxDispatcher(jdbc, json, List.of(consumer), manager, metrics, false);
    }

    @Test void retriesFailedConsumerAndPublishesOnlyCommittedEffect() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS outbox_test_effect(event_id uuid PRIMARY KEY)");
        var type = "TEST_RETRY";
        var eventId = append(type);
        var dispatcher = dispatcher(type, new AtomicBoolean(true));
        assertTrue(dispatcher.runOnce());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM outbox_test_effect WHERE event_id=?", Integer.class, eventId));
        assertEquals("CONSUMER_FAILED", jdbc.queryForObject("SELECT last_error FROM outbox_event WHERE payload->>'changeEventId'=?",
                String.class, eventId.toString()));
        assertEquals(1, jdbc.queryForObject("SELECT attempt_count FROM outbox_event WHERE payload->>'changeEventId'=?",
                Integer.class, eventId.toString()));
        assertFalse(dispatcher.runOnce()); // Retry backoff prevents a hot loop.
        jdbc.update("UPDATE outbox_event SET next_attempt_at=now() WHERE payload->>'changeEventId'=?", eventId.toString());
        assertTrue(dispatcher.runOnce());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM outbox_test_effect WHERE event_id=?", Integer.class, eventId));
        assertEquals(2, jdbc.queryForObject("SELECT attempt_count FROM outbox_event WHERE payload->>'changeEventId'=?",
                Integer.class, eventId.toString()));
        assertNotNull(jdbc.queryForObject("SELECT published_at FROM outbox_event WHERE payload->>'changeEventId'=?",
                java.sql.Timestamp.class, eventId.toString()));
    }

    @Test void staleClaimIsRecoveredAndRedeliveryIsIdempotent() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS outbox_test_effect(event_id uuid PRIMARY KEY)");
        var type = "TEST_RECOVERY";
        var eventId = append(type);
        jdbc.update("""
                UPDATE outbox_event SET claim_token=?, claimed_until=now()-interval '1 second'
                WHERE payload->>'changeEventId'=?
                """, UUID.randomUUID(), eventId.toString());
        var dispatcher = dispatcher(type, new AtomicBoolean(false));
        assertTrue(dispatcher.runOnce());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM outbox_test_effect WHERE event_id=?", Integer.class, eventId));
        jdbc.update("""
                UPDATE outbox_event SET published_at=null, next_attempt_at=now(), claim_token=null, claimed_until=null
                WHERE payload->>'changeEventId'=?
                """, eventId.toString());
        assertTrue(dispatcher.runOnce());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM outbox_test_effect WHERE event_id=?", Integer.class, eventId));
        assertEquals(2, jdbc.queryForObject("SELECT attempt_count FROM outbox_event WHERE payload->>'changeEventId'=?",
                Integer.class, eventId.toString()));
    }
}
