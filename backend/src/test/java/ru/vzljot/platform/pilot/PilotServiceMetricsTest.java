package ru.vzljot.platform.pilot;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.*;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.vzljot.platform.common.ApiException;

class PilotServiceMetricsTest {
    private static final Instant NOW = Instant.parse("2026-09-30T12:00:00Z");
    private final PilotProperties properties = new PilotProperties(true, List.of(413), NOW.minusSeconds(3600), NOW);
    private final PilotGateway gateway = mock(PilotGateway.class);
    private final PilotSnapshotStore store = mock(PilotSnapshotStore.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final PilotCaptureExecutor capture = new PilotCaptureExecutor();
    @org.junit.jupiter.api.AfterEach void cleanup() { capture.close(); }
    private final PilotService service = new PilotService(properties, gateway, store, jdbc, metrics, Clock.fixed(NOW, ZoneOffset.UTC), capture);

    @Test void scheduledRefreshRetriesOneBusyThenPublishesWithoutFailureMetrics() {
        var snapshot = mock(PilotSnapshot.class);
        when(gateway.capture(properties))
                .thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "VZLJOT_READ_BUSY", "busy"))
                .thenReturn(snapshot);
        when(store.save(snapshot, properties)).thenReturn(new PilotSnapshotStore.Result("new", 1, 1, NOW));
        new PilotRefreshScheduler(service).refresh();
        verify(gateway, times(2)).capture(properties);
        verify(store, times(1)).save(snapshot, properties);
        verify(jdbc, times(1)).update(startsWith("INSERT INTO pilot_refresh_status"));
        assertEquals(1.0, metrics.get("vzljot.pilot.refresh").tag("outcome", "success").counter().count());
        assertNull(metrics.find("vzljot.pilot.refresh").tag("outcome", "failure").counter());
    }

    @Test void manualRefreshFailsImmediatelyOnBusyWithoutRetry() {
        when(gateway.capture(properties))
                .thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "VZLJOT_READ_BUSY", "busy"));
        var ex = assertThrows(ApiException.class, () -> service.refresh());
        assertEquals("VZLJOT_READ_BUSY", ex.code());
        verify(gateway, times(1)).capture(properties);
        verify(store, never()).save(any(), any());
        verify(jdbc).update(startsWith("INSERT INTO pilot_refresh_status"));
    }

    @Test void scheduledRefreshExhaustsRetriesThenRecordsSingleFailure() {
        when(gateway.capture(properties))
                .thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "VZLJOT_READ_BUSY", "busy"));
        assertEquals("VZLJOT_READ_BUSY", assertThrows(ApiException.class, service::refreshScheduled).code());
        verify(gateway, times(21)).capture(properties);
        verify(store, never()).save(any(), any());
        verify(jdbc, times(1)).update(startsWith("UPDATE pilot_refresh_status"));
        assertEquals(1.0, metrics.get("vzljot.pilot.refresh").tag("outcome", "failure").counter().count());
        assertNull(metrics.find("vzljot.pilot.refresh").tag("outcome", "success").counter());
    }

    @Test void scheduledRefreshDoesNotRetryOtherSqlErrors() {
        when(gateway.capture(properties))
                .thenThrow(new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "VZLJOT_READ_FAILED", "failed"));
        assertEquals("VZLJOT_READ_FAILED", assertThrows(ApiException.class, service::refreshScheduled).code());
        verify(gateway, times(1)).capture(properties);
        verify(store, never()).save(any(), any());
        verify(jdbc).update(startsWith("INSERT INTO pilot_refresh_status"));
    }

    @Test void scheduledRefreshInterruptedDuringDelayStopsAfterFirstBusy() {
        when(gateway.capture(properties)).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "VZLJOT_READ_BUSY", "busy");
        });
        var ex = assertThrows(ApiException.class, () -> service.refreshScheduled());
        assertEquals("PILOT_CAPTURE_INTERRUPTED", ex.code());
        verify(gateway, times(1)).capture(properties);
        verify(store, never()).save(any(), any());
        verify(jdbc).update(startsWith("INSERT INTO pilot_refresh_status"));
    }

    @Test void failuresRetainSnapshotAgeAndSuccessfulPublicationResetsFailureStreak() {
        assertTrue(Double.isNaN(age()));
        var snapshot = mock(PilotSnapshot.class);
        when(gateway.capture(properties)).thenReturn(snapshot);
        when(store.save(snapshot, properties)).thenReturn(new PilotSnapshotStore.Result("old", 1, 1, NOW.minusSeconds(240)));
        service.refresh();
        var failure = new IllegalStateException("private source detail");
        when(gateway.capture(properties)).thenThrow(failure);
        assertEquals("PILOT_CAPTURE_FAILED",assertThrows(ApiException.class, service::refresh).code());
        assertEquals("PILOT_CAPTURE_FAILED",assertThrows(ApiException.class, service::refresh).code());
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

    @Test void busyDuringCaptureDoesNotChangeAttemptStatusOrMetrics() throws Exception {
        assertBusyWhileBlocked(false);
    }

    @Test void busyDuringPublicationDoesNotChangeAttemptStatusOrMetrics() throws Exception {
        assertBusyWhileBlocked(true);
    }

    private void assertBusyWhileBlocked(boolean publication) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var snapshot = mock(PilotSnapshot.class);
        var result = new PilotSnapshotStore.Result("new", 1, 1, NOW);
        when(gateway.capture(properties)).thenAnswer(call -> {
            if (!publication) { entered.countDown(); assertTrue(release.await(10, TimeUnit.SECONDS)); }
            return snapshot;
        });
        when(store.save(snapshot, properties)).thenAnswer(call -> {
            if (publication) { entered.countDown(); assertTrue(release.await(10, TimeUnit.SECONDS)); }
            return result;
        });
        var task = new FutureTask<>(service::refresh);
        var worker = new Thread(task);
        worker.setDaemon(true);
        worker.start();
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertEquals("PILOT_REFRESH_BUSY", assertThrows(ApiException.class, service::refresh).code());
            verify(jdbc, times(1)).update(startsWith("INSERT INTO pilot_refresh_status"));
            verify(jdbc, never()).update(startsWith("UPDATE pilot_refresh_status"));
            verify(gateway, times(1)).capture(properties);
            assertEquals(0, metrics.get("vzljot.pilot.refresh.consecutive.failures").gauge().value());
            assertNull(metrics.find("vzljot.pilot.refresh").tag("outcome", "failure").counter());
            assertNull(metrics.find("vzljot.pilot.refresh").tag("outcome", "success").counter());
        } finally { release.countDown(); }
        assertEquals(result, task.get(5, TimeUnit.SECONDS));
        assertEquals(result, service.refresh());
        assertEquals(2, metrics.get("vzljot.pilot.refresh").tag("outcome", "success").counter().count());
    }

    @Test void interruptionRejectsBeforeAttemptWriteAndPreservesFlag() {
        Thread.currentThread().interrupt();
        try {
            assertEquals("PILOT_REFRESH_INTERRUPTED", assertThrows(ApiException.class, service::refresh).code());
            assertTrue(Thread.currentThread().isInterrupted());
            verifyNoInteractions(jdbc, gateway, store);
            assertEquals(0, metrics.get("vzljot.pilot.refresh.consecutive.failures").gauge().value());
        } finally { Thread.interrupted(); }
    }

    private double age() { return metrics.get("vzljot.pilot.refresh.snapshot.age").gauge().value(); }
}
