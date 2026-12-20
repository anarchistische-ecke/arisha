package ru.vzljot.platform.pilot;

import org.springframework.stereotype.Service;
import ru.vzljot.platform.common.ApiException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.Semaphore;

@Service
public class PilotService {
    private final PilotProperties properties;
    private final PilotGateway gateway;
    private final PilotCaptureExecutor capture;
    private final PilotSnapshotStore store;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final MeterRegistry metrics;
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private final AtomicReference<Instant> lastSuccess = new AtomicReference<>();
    private final Semaphore admission = new Semaphore(1);
    public PilotService(PilotProperties properties, PilotGateway gateway, PilotSnapshotStore store, org.springframework.jdbc.core.JdbcTemplate jdbc, MeterRegistry metrics, Clock clock, PilotCaptureExecutor capture) {
        this.properties=properties; this.gateway=gateway; this.store=store; this.jdbc=jdbc;this.capture=capture;
        this.metrics=metrics;
        metrics.gauge("vzljot.pilot.refresh.consecutive.failures", consecutiveFailures);
        metrics.gauge("vzljot.pilot.refresh.snapshot.age", lastSuccess, success -> {
            var observed = success.get();
            return observed == null ? Double.NaN : Math.max(0, Duration.between(observed, clock.instant()).toMillis() / 1000.0);
        });
    }
    public PilotSnapshotStore.Result refresh() {
        return refresh(false);
    }
    PilotSnapshotStore.Result refreshScheduled() {
        return refresh(true);
    }
    private PilotSnapshotStore.Result refresh(boolean scheduled) {
        if (!properties.enabled()) throw PilotGateway.invalid("PILOT_DISABLED", "Пилот отключён.");
        if (Thread.currentThread().isInterrupted()) throw PilotGateway.invalid("PILOT_REFRESH_INTERRUPTED", "Обновление пилота прервано.");
        if (!admission.tryAcquire()) throw PilotGateway.invalid("PILOT_REFRESH_BUSY", "Обновление пилота уже выполняется. Предыдущие данные доступны.");
        try { return refreshAdmitted(scheduled); }
        finally { admission.release(); }
    }

    // FULL inventory and pilot capture share a single local SQL slot. Only a refusal
    // before connection acquisition is safe to retry, within the original capture deadline.
    private PilotSnapshot captureSnapshot(boolean scheduled) {
        for (int retries = 0; ; retries++) {
            if (Thread.currentThread().isInterrupted()) throw interruptedCapture();
            try {
                return gateway.capture(properties);
            } catch (ApiException failure) {
                if (!scheduled || !"VZLJOT_READ_BUSY".equals(failure.code()) || retries >= 20) throw failure;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interruptedCapture();
            }
        }
    }

    private static ApiException interruptedCapture() {
        return PilotGateway.invalid("PILOT_CAPTURE_INTERRUPTED", "Обновление пилота прервано.");
    }

    private PilotSnapshotStore.Result refreshAdmitted(boolean scheduled) {
        var timing = Timer.start(metrics);
        String outcome = "failure";
        try {
            jdbc.update("INSERT INTO pilot_refresh_status(id,last_attempt_at) VALUES(1,now()) ON CONFLICT(id) DO UPDATE SET last_attempt_at=excluded.last_attempt_at");
            // No PostgreSQL transaction is held open while querying Windows SQL Server.
            var snapshot = capture.capture(() -> captureSnapshot(scheduled));
            var result=store.save(snapshot,properties);
            lastSuccess.set(result.observedAt());
            consecutiveFailures.set(0);
            outcome = "success";
            return result;
        } catch (RuntimeException failure) {
            consecutiveFailures.incrementAndGet();
            try {
                jdbc.update("UPDATE pilot_refresh_status SET last_error='PILOT_REFRESH_FAILED' WHERE id=1");
            } catch (RuntimeException statusFailure) {
                failure.addSuppressed(statusFailure);
            }
            throw failure;
        } finally {
            metrics.counter("vzljot.pilot.refresh", "outcome", outcome).increment();
            timing.stop(metrics.timer("vzljot.pilot.refresh.duration", "outcome", outcome));
        }
    }
}
