package ru.vzljot.platform.reporting;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.RoleCode;
import ru.vzljot.platform.reporting.ExportModels.Artifact;

@Repository
class ReportRunRepository {
    private static final String VIEW = """
        r.id, r.profile_id, r.state, r.inputs_sha256, r.total_items, r.error_code, r.queued_at, r.started_at, r.finished_at, r.schedule_id, r.scheduled_for,
        a.id AS artifact_id, a.size_bytes, a.sha256, a.retain_until, a.expired_at
        """;
    private final JdbcTemplate jdbc;

    ReportRunRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Stored> replay(UUID owner, String key) {
        return jdbc.query("SELECT " + VIEW + ", r.request_sha256 FROM report_run r LEFT JOIN report_run_artifact a ON a.run_id=r.id"
                + " WHERE r.requested_by=? AND r.request_key=?",
            (rs, row) -> new Stored(view(rs, row), rs.getString("request_sha256")), owner, key).stream().findFirst();
    }

    View create(UUID owner, UUID profile, String key, String requestHash, String inputs, String inputsHash, int count) {
        return insert(owner, profile, key, requestHash, inputs, inputsHash, count, null, null);
    }

    void createScheduled(UUID owner, UUID profile, UUID schedule, Instant occurrence, String requestHash,
            ReportRunInputs.Prepared inputs) {
        String key = "@schedule:" + schedule + ":" + occurrence.getEpochSecond();
        insert(owner, profile, key, requestHash, inputs.content(), inputs.sha256(), inputs.count(), schedule, occurrence);
    }

    private View insert(UUID owner, UUID profile, String key, String requestHash, String inputs, String inputsHash, int count,
                        UUID schedule, Instant occurrence) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO report_run(id,profile_id,requested_by,request_key,request_sha256,inputs_json,inputs_sha256,total_items,
                state,queued_at,schedule_id,scheduled_for)
            VALUES(?,?,?,?,?,?,?,?,'QUEUED',clock_timestamp(),?,?)
            """, id, profile, owner, key, requestHash, inputs, inputsHash, count, schedule,
            occurrence == null ? null : java.sql.Timestamp.from(occurrence));
        return find(id, owner).orElseThrow();
    }

    long activeCount(UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM report_run WHERE requested_by=? AND state IN ('QUEUED','RUNNING')",
            Long.class, owner);
    }

    List<View> recent(UUID owner) {
        return list(owner, null, null, 25);
    }

    List<View> list(UUID owner, String state, View before, int limit) {
        String sql = "SELECT " + VIEW + """
            FROM report_run r LEFT JOIN report_run_artifact a ON a.run_id=r.id
            WHERE r.requested_by=?
            """;
        var parameters = new ArrayList<Object>();
        parameters.add(owner);
        if ("ACTIVE".equals(state)) {
            sql += " AND r.state IN ('QUEUED','RUNNING')";
        } else if (state != null) {
            sql += " AND r.state=?";
            parameters.add(state);
        }
        if (before != null) {
            sql += " AND (r.queued_at, r.id) < (?, ?)";
            parameters.add(java.sql.Timestamp.from(before.queuedAt()));
            parameters.add(before.id());
        }
        parameters.add(limit);
        return jdbc.query(sql + " ORDER BY r.queued_at DESC, r.id DESC LIMIT ?", ReportRunRepository::view, parameters.toArray());
    }

    Optional<View> find(UUID id, UUID owner) {
        return jdbc.query("SELECT " + VIEW + """
            FROM report_run r LEFT JOIN report_run_artifact a ON a.run_id=r.id WHERE r.id=? AND r.requested_by=?
            """, ReportRunRepository::view, id, owner).stream().findFirst();
    }

    boolean cancel(UUID id, UUID owner) {
        return jdbc.update("""
            UPDATE report_run SET state='CANCELLED',finished_at=clock_timestamp(),claim_token=NULL,lease_until=NULL
            WHERE id=? AND requested_by=? AND state IN ('QUEUED','RUNNING')
            """, id, owner) == 1;
    }

    Optional<Claim> claim() {
        return jdbc.query("""
            WITH next AS (
                SELECT id FROM report_run WHERE state='QUEUED' ORDER BY queued_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
            )
            UPDATE report_run r SET state='RUNNING',started_at=clock_timestamp(),
                claim_token=?,lease_until=clock_timestamp()+interval '2 minutes'
            FROM next WHERE r.id=next.id
            RETURNING r.id,r.requested_by,r.profile_id,r.claim_token,r.inputs_json,r.inputs_sha256,r.total_items,r.schedule_id,r.scheduled_for
            """, (rs, row) -> new Claim(rs.getObject("id", UUID.class), rs.getObject("requested_by", UUID.class),
                rs.getObject("profile_id", UUID.class), rs.getObject("claim_token", UUID.class), rs.getString("inputs_json"), rs.getString("inputs_sha256"),
                rs.getInt("total_items"), rs.getObject("schedule_id", UUID.class), time(rs, "scheduled_for")), UUID.randomUUID()).stream().findFirst();
    }

    void recover() {
        jdbc.update("""
            UPDATE report_run SET state='FAILED',error_code='REPORT_INTERRUPTED',finished_at=clock_timestamp(),
                claim_token=NULL,lease_until=NULL WHERE state='RUNNING' AND lease_until<=clock_timestamp()
            """);
    }

    boolean heartbeat(Claim claim) {
        return jdbc.update("""
            UPDATE report_run SET lease_until=clock_timestamp()+interval '2 minutes'
            WHERE id=? AND claim_token=? AND state='RUNNING' AND lease_until>clock_timestamp()
            """, claim.id(), claim.token()) == 1;
    }

    boolean requesterCanRun(UUID owner) {
        return hasPermissions(owner, "reports.run");
    }

    boolean hasPermissions(UUID owner, String... permissions) {
        var allowed = jdbc.queryForList("""
            SELECT role_code FROM user_role r JOIN app_user u ON u.id=r.user_id
            WHERE u.id=? AND u.enabled AND NOT u.force_password_change
            """, String.class, owner).stream().map(RoleCode::valueOf).flatMap(role -> role.permissions().stream())
            .collect(java.util.stream.Collectors.toSet());
        return allowed.containsAll(List.of(permissions));
    }

    void lockOwner(UUID owner) {
        lockAccounts();
        jdbc.queryForList("SELECT id FROM app_user WHERE id=? FOR UPDATE", UUID.class, owner);
    }

    void lockAccounts() {
        jdbc.queryForObject("SELECT pg_advisory_xact_lock_shared(761330182)", Object.class);
    }

    boolean complete(Claim claim, String state, String error, Publication publication) {
        if (jdbc.update("""
            UPDATE report_run SET state=?,error_code=?,finished_at=clock_timestamp(),claim_token=NULL,lease_until=NULL
            WHERE id=? AND claim_token=? AND state='RUNNING' AND lease_until>clock_timestamp()
            """, state, error, claim.id(), claim.token()) != 1) return false;
        if (publication != null) {
            var artifact = publication.artifact();
            jdbc.update("""
                INSERT INTO report_run_artifact(id,run_id,relative_path,filename,size_bytes,sha256,created_at,retain_until)
                VALUES(?,?,?,?,?,?,?,?)
                """, artifact.id(), claim.id(), artifact.relativePath(), artifact.filename(), artifact.sizeBytes(), artifact.sha256(),
                java.sql.Timestamp.from(artifact.createdAt()), java.sql.Timestamp.from(artifact.retainUntil()));
            jdbc.update("INSERT INTO report_run_manifest(run_id,content,sha256) VALUES(?,?,?)",
                claim.id(), publication.manifest(), Sha256.hex(publication.manifest()));
        }
        return true;
    }

    Optional<Artifact> artifact(UUID id, UUID owner) {
        return jdbc.query("""
            SELECT a.* FROM report_run_artifact a JOIN report_run r ON r.id=a.run_id WHERE r.id=? AND r.requested_by=?
            """, ReportRunRepository::artifact, id, owner).stream().findFirst();
    }

    Optional<ManifestBytes> manifest(UUID id) {
        return jdbc.query("SELECT content,sha256 FROM report_run_manifest WHERE run_id=?",
            (rs, row) -> new ManifestBytes(rs.getBytes("content"), rs.getString("sha256")), id).stream().findFirst();
    }

    List<Artifact> expired() {
        return jdbc.query("""
            SELECT * FROM report_run_artifact WHERE expired_at IS NULL AND retain_until<=clock_timestamp()
            ORDER BY retain_until,id LIMIT 100
            """, ReportRunRepository::artifact);
    }

    void expire(UUID id) {
        jdbc.update("""
            UPDATE report_run_artifact SET expired_at=clock_timestamp() WHERE id=? AND expired_at IS NULL
            """, id);
    }

    boolean referenced(String path) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM report_run_artifact WHERE relative_path=?)", Boolean.class, path));
    }

    private static View view(ResultSet rs, int row) throws SQLException {
        UUID artifactId = rs.getObject("artifact_id", UUID.class);
        var bundle = artifactId == null ? null : new Bundle(artifactId, rs.getLong("size_bytes"), rs.getString("sha256"),
            time(rs, "retain_until"), time(rs, "expired_at"));
        return new View(rs.getObject("id", UUID.class), rs.getObject("profile_id", UUID.class), rs.getString("state"),
            rs.getString("inputs_sha256"), rs.getInt("total_items"), rs.getString("error_code"),
            time(rs, "queued_at"), time(rs, "started_at"), time(rs, "finished_at"),
            rs.getObject("schedule_id", UUID.class), time(rs, "scheduled_for"), bundle);
    }

    private static Artifact artifact(ResultSet rs, int row) throws SQLException {
        return new Artifact(rs.getObject("id", UUID.class), rs.getObject("run_id", UUID.class),
            rs.getString("relative_path"), rs.getString("filename"), rs.getLong("size_bytes"), rs.getString("sha256"),
            "application/zip", time(rs, "created_at"), time(rs, "retain_until"), time(rs, "expired_at"));
    }

    private static Instant time(ResultSet rs, String column) throws SQLException {
        var time = rs.getTimestamp(column);
        return time == null ? null : time.toInstant();
    }

    record Bundle(UUID id, long sizeBytes, String sha256, Instant retainUntil, Instant expiredAt) {}
    record View(UUID id, UUID profileId, String state, String inputsSha256, int totalItems, String errorCode,
                Instant queuedAt, Instant startedAt, Instant finishedAt, UUID scheduleId, Instant scheduledFor, Bundle artifact) {}
    record Stored(View view, String requestSha256) {}
    record Claim(UUID id, UUID owner, UUID profileId, UUID token, String inputs, String inputsHash, int count,
                 UUID scheduleId, Instant scheduledFor) {}
    record Publication(Artifact artifact, byte[] manifest) {}
    record ManifestBytes(byte[] content, String sha256) {}
}
