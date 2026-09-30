package ru.vzljot.platform.pilot;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class PilotServiceMetricsTest {
    private static final Instant NOW = Instant.parse("2026-09-30T12:00:00Z");
    private final PilotProperties properties = new PilotProperties(true, List.of(413), NOW.minusSeconds(3600), NOW);
    private final PilotGateway gateway = mock(PilotGateway.class);
    private final PilotSnapshotStore store = mock(PilotSnapshotStore.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final PilotService service = new PilotService(properties, gateway, store, jdbc, metrics, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test void failuresRetainSnapshotAgeAndSuccessfulPublicationResetsFailureStreak() {
        assertTrue(Double.isNaN(age()));
        var snapshot = mock(PilotSnapshot.class);
        when(gateway.capture(properties)).thenReturn(snapshot);
        when(store.save(snapshot, properties)).thenReturn(new PilotSnapshotStore.Result("old", 1, 1, NOW.minusSeconds(240)));
        service.refresh();
        var failure = new IllegalStateException("private source detail");
        when(gateway.capture(properties)).thenThrow(failure);
        assertSame(failure, assertThrows(IllegalStateException.class, service::refresh));
        assertThrows(IllegalStateException.class, service::refresh);
        assertEquals(240, age());
        assertEquals(2, metrics.get("vzljot.pilot.refresh.consecutive.failures").gauge().value());
        doReturn(snapshot).when(gateway).capture(properties);
        when(store.save(snapshot, properties)).thenReturn(new PilotSnapshotStore.Result("new", 1, 1, NOW));
        service.refresh();
        assertEquals(0, age());
        assertEquals(0, metrics.get("vzljot.pilot.refresh.consecutive.failures").gauge().value());
        assertEquals(2, metrics.get("vzljot.pilot.refresh").tag("outcome", "success").counter().count());
        assertEquals(2, metrics.get("vzljot.pilot.refresh.duration").tag("outcome", "failure").timer().count());
        assertEquals(2, metrics.get("vzljot.pilot.refresh.duration").tag("outcome", "success").timer().count());
        assertTrue(metrics.getMeters().stream().allMatch(m -> m.getId().getTags().stream()
                .allMatch(t -> t.getKey().equals("outcome") && List.of("success", "failure").contains(t.getValue()))));
    }

    @Test void publicationFailureIsNeverCountedAsSuccess() {
        var snapshot = mock(PilotSnapshot.class);
        when(gateway.capture(properties)).thenReturn(snapshot);
        when(store.save(snapshot, properties)).thenThrow(new IllegalStateException("publication failed"));
        assertThrows(IllegalStateException.class, service::refresh);
        assertTrue(Double.isNaN(age()));
        assertEquals(1, metrics.get("vzljot.pilot.refresh").tag("outcome", "failure").counter().count());
        assertNull(metrics.find("vzljot.pilot.refresh").tag("outcome", "success").counter());
    }

    @Test void databaseOutageCountsFailureAndPreservesOriginalException() {
        var failure = new IllegalStateException("attempt write failed");
        var statusFailure = new IllegalStateException("status write failed");
        when(jdbc.update(startsWith("INSERT INTO pilot_refresh_status"))).thenThrow(failure);
        when(jdbc.update(startsWith("UPDATE pilot_refresh_status"))).thenThrow(statusFailure);
        assertSame(failure, assertThrows(IllegalStateException.class, service::refresh));
        assertArrayEquals(new Throwable[]{statusFailure}, failure.getSuppressed());
        verifyNoInteractions(gateway, store);
        assertEquals(1, metrics.get("vzljot.pilot.refresh").tag("outcome", "failure").counter().count());
    }

    private double age() { return metrics.get("vzljot.pilot.refresh.snapshot.age").gauge().value(); }
}
