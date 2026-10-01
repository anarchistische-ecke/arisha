package ru.vzljot.platform.reporting;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.IdentityService;

/** Session-scoped, coalesced invalidations, never a replay log or authoritative job state. */
@Service
public class JobEvents {
    private final JdbcTemplate jdbc;
    private final IdentityService identity;
    private final Clock clock;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4, runnable -> {
        var thread = new Thread(runnable, "job-events"); thread.setDaemon(true); return thread;
    });
    private final Map<UUID, Connection> connections = new ConcurrentHashMap<>();
    private boolean stopping;

    JobEvents(JdbcTemplate jdbc, IdentityService identity, Clock clock) {
        this.jdbc = jdbc; this.identity = identity; this.clock = clock;
    }

    public SseEmitter subscribe(AuthenticatedUser actor, String scope) {
        if (!"mine".equals(scope) && !"all".equals(scope))
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", "Проверьте область заданий.");
        if (actor == null || actor.forcePasswordChange() || !actor.permissions().contains("readings.read"))
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Недостаточно прав для просмотра заданий.");
        var current = identity.currentSession(actor.sessionId());
        if (current.isEmpty() || !current.get().userId().equals(actor.userId()))
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Требуется вход в систему.");
        var connection = new Connection(actor, scope, clock.instant());
        synchronized (connections) {
            if (stopping || connections.size() >= 128 || connections.values().stream()
                    .filter(c -> c.actor.sessionId().equals(actor.sessionId())).count() >= 4)
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "EVENT_CONNECTION_LIMIT", "Слишком много подключений событий. Используйте обновление списка.");
            connections.put(connection.id, connection);
        }
        connection.emitter.onCompletion(() -> release(connection));
        connection.emitter.onError(error -> release(connection));
        connection.emitter.onTimeout(() -> finish(connection));
        poll(connection);
        if (!connection.closed.get()) {
            connection.task = scheduler.scheduleWithFixedDelay(() -> poll(connection), 2, 2, TimeUnit.SECONDS);
            if (connection.closed.get()) connection.task.cancel(false);
        }
        return connection.emitter;
    }

    private void poll(Connection c) {
        if (c.closed.get()) return;
        try {
            var actor = identity.currentSession(c.actor.sessionId());
            String rejection = actor.isEmpty() || !actor.get().userId().equals(c.actor.userId()) ? "AUTHENTICATION_REQUIRED"
                    : actor.get().forcePasswordChange() ? "PASSWORD_CHANGE_REQUIRED"
                    : !actor.get().permissions().contains("readings.read") ? "ACCESS_DENIED" : null;
            if (rejection != null) {
                c.emitter.send(SseEmitter.event().name("access-revoked").data(Map.of("code", rejection)));
                finish(c); return;
            }
            // Short lifetime bounds dormant/slow connections; every reconnect requests resync.
            if (!clock.instant().isBefore(c.created.plusSeconds(60))) { finish(c); return; }
            var signal = jdbc.query("SELECT revision,job_id FROM reading_export_signal WHERE scope_key=?",
                    (rs, row) -> new Signal(rs.getLong(1), rs.getObject(2, UUID.class)),
                    "all".equals(c.scope) ? "ALL" : c.actor.userId().toString()).stream().findFirst().orElse(new Signal(0, null));
            if (c.revision == null || c.revision != signal.revision) {
                boolean resync = c.revision == null;
                c.emitter.send(SseEmitter.event().name("jobs-changed").id(Long.toString(signal.revision)).reconnectTime(2000)
                        .data(new Hint("READING_EXPORT", c.scope, Long.toString(signal.revision), signal.jobId, resync)));
                c.revision = signal.revision; c.lastSent = clock.instant();
            } else if (!clock.instant().isBefore(c.lastSent.plusSeconds(10))) {
                c.emitter.send(SseEmitter.event().comment("heartbeat")); c.lastSent = clock.instant();
            }
        } catch (IOException | IllegalStateException disconnected) {
            // The servlet container completes failed writes; only release our registry/task.
            release(c);
        } catch (RuntimeException unavailable) {
            // Database/authorization failures close rather than publishing cached hints.
            finish(c);
        }
    }

    private void release(Connection c) {
        if (!c.closed.compareAndSet(false, true)) return;
        connections.remove(c.id);
        if (c.task != null) c.task.cancel(false);
    }
    private void finish(Connection c) { release(c); c.emitter.complete(); }
    @PreDestroy void shutdown() {
        synchronized (connections) { stopping = true; }
        connections.values().forEach(this::finish); scheduler.shutdownNow();
    }
    int connectionCount() { return connections.size(); }
    record Signal(long revision, UUID jobId) {}
    public record Hint(String type, String scope, String revision, UUID jobId, boolean resync) {}
    private static class Connection {
        final UUID id = UUID.randomUUID(); final AuthenticatedUser actor; final String scope; final Instant created;
        final SseEmitter emitter = new SseEmitter(75000L); final AtomicBoolean closed = new AtomicBoolean();
        volatile ScheduledFuture<?> task; Long revision; Instant lastSent;
        Connection(AuthenticatedUser actor, String scope, Instant created) { this.actor = actor; this.scope = scope; this.created = created; }
    }
}
