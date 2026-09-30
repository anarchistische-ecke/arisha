package ru.vzljot.platform.reporting;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import ru.vzljot.platform.history.HistoryWriter;
import ru.vzljot.platform.readings.ReadingModels.Channels;
import ru.vzljot.platform.readings.ReadingModels.Query;
import ru.vzljot.platform.reporting.ExportModels.*;
import tools.jackson.databind.ObjectMapper;

@Repository
class ExportRepository {
    private static final String SELECT = """
            SELECT j.*, d.name AS device_name, a.id AS artifact_id, a.filename, a.size_bytes, a.sha256, a.retain_until,
                   (a.expired_at IS NOT NULL OR a.retain_until <= now()) AS expired
            FROM reading_export_job j LEFT JOIN artifact a ON a.job_id = j.id
            LEFT JOIN vz_device_ref d ON d.id = j.device_id
            """;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final HistoryWriter history;

    ExportRepository(JdbcTemplate jdbc, ObjectMapper json, HistoryWriter history) {
        this.jdbc = jdbc; this.json = json; this.history = history;
    }

    void lockRequest(UUID user, String key) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, user + ":reading-export:" + key);
    }

    Optional<StoredJob> findReplay(UUID user, String key) {
        return jdbc.query(SELECT + " WHERE j.requested_by = ? AND j.idempotency_key = ?", this::job, user, key).stream().findFirst();
    }

    Optional<StoredJob> find(UUID id) {
        return jdbc.query(SELECT + " WHERE j.id = ?", this::job, id).stream().findFirst();
    }

    List<Job> recent(UUID deviceId) {
        return jdbc.query(SELECT + " WHERE j.device_id = ? ORDER BY j.queued_at DESC, j.id DESC LIMIT 25", this::job, deviceId)
                .stream().map(StoredJob::job).toList();
    }

    JobPage list(UUID owner, String scope, String state, Instant before, UUID beforeId, int limit,
                 java.util.function.Function<Job, String> cursor) {
        var where = new StringBuilder(" WHERE true");
        var args = new java.util.ArrayList<Object>();
        if ("mine".equals(scope)) { where.append(" AND j.requested_by=?"); args.add(owner); }
        if ("ACTIVE".equals(state)) where.append(" AND j.state IN ('QUEUED','RUNNING')");
        else if (state != null) { where.append(" AND j.state=?"); args.add(state); }
        if (before != null) {
            where.append(" AND (j.queued_at,j.id)<(?,?)");
            args.add(java.sql.Timestamp.from(before)); args.add(beforeId);
        }
        args.add(limit + 1);
        var rows = jdbc.query(SELECT + where + " ORDER BY j.queued_at DESC,j.id DESC LIMIT ?",
                (rs, row) -> new JobListItem(job(rs, row).job(), rs.getString("device_name")), args.toArray());
        // Current device reference labels accompany the immutable job inputs/provenance.
        var items = rows.stream().limit(limit).toList();
        long active = "mine".equals(scope)
                ? jdbc.queryForObject("SELECT count(*) FROM reading_export_job WHERE requested_by=? AND state IN ('QUEUED','RUNNING')", Long.class, owner)
                : jdbc.queryForObject("SELECT count(*) FROM reading_export_job WHERE state IN ('QUEUED','RUNNING')", Long.class);
        return new JobPage(items, rows.size()>limit ? cursor.apply(items.getLast().job()) : null, active);
    }

    UUID insert(UUID user, String key, String hash, Query query, Channels metadata, long total, String format) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO reading_export_job(id, device_id, requested_by, idempotency_key, request_hash,
                    parameters, source_snapshot, state, progress_total, queued_at, format)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, 'QUEUED', ?, now(), ?)
                """, id, query.deviceId(), user, key, hash, json.writeValueAsString(query), json.writeValueAsString(metadata), total, format);
        audit(id, user, "READING_EXPORT_REQUESTED", java.util.Map.of("query", query, "format", format));
        return id;
    }

    boolean requesterCanExport(UUID user) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM app_user u JOIN user_role r ON r.user_id = u.id
                    WHERE u.id = ? AND u.enabled AND NOT u.force_password_change
                    AND r.role_code IN ('DEVICE_MANAGER', 'REPORT_MANAGER', 'ADMINISTRATOR'))
                """, Boolean.class, user));
    }

    /** Called in a short transaction. Row locks plus a claim token fence concurrent workers. */
    Optional<StoredJob> claim() {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(7246031101)", Boolean.class))) return Optional.empty();
        var ids = jdbc.query("""
                SELECT id FROM reading_export_job WHERE state = 'QUEUED'
                ORDER BY queued_at, id FOR UPDATE SKIP LOCKED LIMIT 1
                """, (rs, row) -> rs.getObject("id", UUID.class));
        if (ids.isEmpty()) return Optional.empty();
        var id = ids.getFirst();
        jdbc.update("""
                UPDATE reading_export_job SET state = 'RUNNING', started_at = now(), heartbeat_at = now(), run_token = ?
                WHERE id = ? AND state = 'QUEUED'
                """, UUID.randomUUID(), id);
        return find(id);
    }

    boolean heartbeat(UUID id, UUID token, long progress) {
        return jdbc.update("""
                UPDATE reading_export_job SET progress_current = ?, heartbeat_at = now()
                WHERE id = ? AND run_token = ? AND state = 'RUNNING'
                """, progress, id, token) == 1;
    }

    void succeed(StoredJob stored, Artifact artifact, long rows) {
        var updated = jdbc.update("""
                UPDATE reading_export_job SET state = 'SUCCEEDED', progress_current = ?,
                    finished_at = now(), heartbeat_at = now(), result_summary = ?
                WHERE id = ? AND run_token = ? AND state = 'RUNNING'
                """, rows, stored.job().format() + " готов. Часовых отметок: " + rows + ".", stored.job().id(), stored.runToken());
        if (updated != 1) throw new IllegalStateException("Export claim lost");
        jdbc.update("""
                INSERT INTO artifact(id, job_id, artifact_type, relative_path, filename, size_bytes,
                    sha256, media_type, created_at, retain_until)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, artifact.id(), artifact.jobId(), "READING_" + stored.job().format(), artifact.relativePath(), artifact.filename(), artifact.sizeBytes(),
                artifact.sha256(), artifact.mediaType(), java.sql.Timestamp.from(artifact.createdAt()), java.sql.Timestamp.from(artifact.retainUntil()));
        audit(stored.job().id(), stored.job().requestedBy(), "READING_EXPORT_SUCCEEDED",
                java.util.Map.of("artifactId", artifact.id(), "sha256", artifact.sha256(), "rows", rows, "format", stored.job().format()));
    }

    void fail(StoredJob stored, String code, String message) {
        if (jdbc.update("""
                UPDATE reading_export_job SET state = 'FAILED', error_code = ?, result_summary = ?,
                    finished_at = now(), heartbeat_at = now()
                WHERE id = ? AND run_token = ? AND state = 'RUNNING'
                """, code, message, stored.job().id(), stored.runToken()) == 1) {
            audit(stored.job().id(), stored.job().requestedBy(), "READING_EXPORT_FAILED", java.util.Map.of("code", code));
        }
    }

    void recoverInterrupted() {
        var ids = jdbc.query("""
                UPDATE reading_export_job SET state = 'FAILED', error_code = 'EXPORT_INTERRUPTED',
                    result_summary = 'Экспорт прерван. Создайте новое задание.', finished_at = now()
                WHERE state = 'RUNNING' AND heartbeat_at < now() - interval '5 minutes'
                RETURNING id, requested_by
                """, (rs, row) -> new UUID[] { rs.getObject("id", UUID.class), rs.getObject("requested_by", UUID.class) });
        ids.forEach(idsAndUser -> audit(idsAndUser[0], idsAndUser[1], "READING_EXPORT_FAILED", java.util.Map.of("code", "EXPORT_INTERRUPTED")));
    }

    boolean cancel(UUID id, UUID actor) {
        if (jdbc.update("""
                UPDATE reading_export_job SET state = 'CANCELLED', finished_at = now(), result_summary = 'Задание отменено.'
                WHERE id = ? AND state = 'QUEUED'
                """, id) != 1) return false;
        audit(id, actor, "READING_EXPORT_CANCELLED", java.util.Map.of("state", "CANCELLED"));
        return true;
    }

    Optional<Artifact> artifact(UUID id) {
        return jdbc.query("SELECT * FROM artifact WHERE id = ?", this::mapArtifact, id).stream().findFirst();
    }

    List<Artifact> expiredArtifacts() {
        return jdbc.query("SELECT * FROM artifact WHERE expired_at IS NULL AND retain_until <= now() LIMIT 100", this::mapArtifact);
    }

    boolean fileReferenced(String relativePath) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM artifact WHERE relative_path = ?)", Boolean.class, relativePath));
    }

    void markExpired(UUID id) { jdbc.update("UPDATE artifact SET expired_at = now() WHERE id = ? AND expired_at IS NULL", id); }

    void audit(UUID job, UUID actor, String event, Object details) {
        var now = Instant.now();
        history.record(new HistoryWriter.Change("READING_EXPORT", job, event, "APPLICATION", actor,
                now, "EXACT", null, now, null, null, details, java.util.Map.of("jobId", job)));
    }

    private StoredJob job(ResultSet rs, int row) throws SQLException {
        var artifactId = rs.getObject("artifact_id", UUID.class);
        var artifact = artifactId == null ? null : new ArtifactSummary(artifactId, rs.getString("filename"),
                rs.getLong("size_bytes"), rs.getString("sha256"), instant(rs, "retain_until"), rs.getBoolean("expired"));
        return new StoredJob(new Job(rs.getObject("id", UUID.class), "READING_EXPORT", rs.getString("format"), rs.getObject("device_id", UUID.class),
                rs.getString("state"), rs.getLong("progress_current"), rs.getLong("progress_total"), instant(rs, "queued_at"),
                instant(rs, "started_at"), instant(rs, "finished_at"), instant(rs, "heartbeat_at"), rs.getObject("requested_by", UUID.class),
                json.readValue(rs.getString("parameters"), Query.class), json.readValue(rs.getString("source_snapshot"), Channels.class),
                rs.getString("result_summary"), rs.getString("error_code"), artifact), rs.getString("request_hash"), rs.getObject("run_token", UUID.class));
    }

    private Artifact mapArtifact(ResultSet rs, int row) throws SQLException {
        return new Artifact(rs.getObject("id", UUID.class), rs.getObject("job_id", UUID.class), rs.getString("relative_path"),
                rs.getString("filename"), rs.getLong("size_bytes"), rs.getString("sha256"), rs.getString("media_type"),
                instant(rs, "created_at"), instant(rs, "retain_until"), instant(rs, "expired_at"));
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        var timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
