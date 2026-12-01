package ru.vzljot.platform.reporting;

import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.operations.OperationalActorGuard;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
class VerificationPreviewJobs {
    private static final String JOB_COLUMNS = """
        id, owner_id, request_sha256, source_sha256, preview_sha256, payload_sha256, format, has_header, separator, total_rows,
        created_at, retain_until
        """;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final VerificationPreviewService previews;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final ExportProperties exports;
    private final OperationalActorGuard actors;

    VerificationPreviewJobs(JdbcTemplate jdbc, ObjectMapper json, VerificationPreviewService previews,
            PlatformTransactionManager manager, Clock clock, ExportProperties exports, OperationalActorGuard actors) {
        this.jdbc = jdbc;
        this.json = json;
        this.previews = previews;
        this.transactions = new TransactionTemplate(manager);
        this.clock = clock;
        this.exports = exports;
        this.actors = actors;
    }

    @PreAuthorize("hasAuthority('verification.bulk')")
    public Job create(AuthenticatedUser actor, String key, byte[] bytes, String format, boolean header,
            String separator, List<VerificationUpload.InputRow> rows) {
        UUID owner = owner(actor);
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,120}")) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_IDEMPOTENCY_KEY",
                "Укажите корректный ключ повторного запроса.");
        }
        String sourceHash = Sha256.hex(bytes);
        String requestHash = Sha256.hex(json.writeValueAsString(List.of(1, sourceHash, format, header, separator)));
        var previous = findRequest(owner, key);
        if (previous != null) return replay(previous, requestHash);

        var result = previews.preview(sourceHash, format, header, separator, rows);
        String serialized = json.writeValueAsString(result);
        var id = UUID.randomUUID();
        var created = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var retainUntil = created.plus(Duration.ofDays(exports.retentionDays()));
        return transactions.execute(status -> {
            actors.lock(actor, "verification.bulk");
            int inserted = jdbc.update("""
                INSERT INTO bulk_verification_preview_job (id,owner_id,request_key,request_sha256,source_sha256,
                    preview_sha256,payload_sha256,format,has_header,separator,total_rows,created_at,retain_until)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT (owner_id,request_key) DO NOTHING
                """, id, owner, key, requestHash, sourceHash, result.previewSha256(), Sha256.hex(serialized), format,
                header, separator, result.totalRows(), Timestamp.from(created), Timestamp.from(retainUntil));
            if (inserted == 0) return replay(findRequest(owner, key), requestHash);
            jdbc.update("""
                INSERT INTO bulk_verification_preview_payload (job_id,source_bytes,preview_json) VALUES (?,?,?)
                """, id, bytes, serialized);
            return new Job(id, sourceHash, result.previewSha256(), format, result.totalRows(), created, retainUntil);
        });
    }

    @PreAuthorize("hasAuthority('verification.bulk')")
    public List<Job> recent(AuthenticatedUser actor) {
        return jdbc.query("SELECT " + JOB_COLUMNS + """
            FROM bulk_verification_preview_job WHERE owner_id=? ORDER BY created_at DESC,id DESC LIMIT 25
            """, VerificationPreviewJobs::record, owner(actor)).stream().map(Stored::job).toList();
    }

    @PreAuthorize("hasAuthority('verification.bulk')")
    public Job get(AuthenticatedUser actor, UUID id) {
        return owned(actor, id).job();
    }

    @PreAuthorize("hasAuthority('verification.bulk')")
    public VerificationPreviewService.Preview result(AuthenticatedUser actor, UUID id) {
        var stored = owned(actor, id);
        var job = stored.job();
        requireAvailable(job);
        var payload = jdbc.queryForList("""
            SELECT preview_json FROM bulk_verification_preview_payload WHERE job_id=?
            """, String.class, id).stream().findFirst().orElse(null);
        if (payload == null) {
            requireAvailable(job);
            throw invalidPayload();
        }
        if (!Sha256.hex(payload).equals(stored.payloadHash())) throw invalidPayload();
        try {
            return json.readValue(payload, VerificationPreviewService.Preview.class);
        } catch (JacksonException invalid) {
            throw invalidPayload();
        }
    }

    @PreAuthorize("hasAuthority('verification.bulk')")
    public UploadedSource source(AuthenticatedUser actor, UUID id) {
        var job = owned(actor, id).job();
        return new UploadedSource(job, sourceBytes(job));
    }

    @PreAuthorize("hasAuthority('verification.bulk')")
    public VerificationPreviewService.Preview recheck(AuthenticatedUser actor, UUID id) {
        var stored = owned(actor, id);
        var job = stored.job();
        var bytes = sourceBytes(job);
        List<VerificationUpload.InputRow> rows;
        try {
            rows = job.format().equals("CSV")
                ? VerificationUpload.csv(bytes, stored.separator().equals("semicolon") ? ';' : ',', stored.hasHeader())
                : VerificationUpload.xlsx(bytes, stored.hasHeader());
        } catch (IOException | IllegalArgumentException invalid) {
            throw invalidPayload();
        }
        return previews.preview(job.sourceSha256(), job.format(), stored.hasHeader(), stored.separator(), rows);
    }

    private byte[] sourceBytes(Job job) {
        requireAvailable(job);
        var bytes = jdbc.query("SELECT source_bytes FROM bulk_verification_preview_payload WHERE job_id=?",
            (rs, row) -> rs.getBytes(1), job.id()).stream().findFirst().orElse(null);
        if (bytes == null) requireAvailable(job);
        if (bytes == null || !Sha256.hex(bytes).equals(job.sourceSha256())) throw invalidPayload();
        return bytes;
    }

    @Scheduled(initialDelayString = "PT1H", fixedDelayString = "PT1H")
    public void purgeExpired() {
        jdbc.execute("SELECT purge_expired_bulk_verification_previews()");
    }

    private Stored findRequest(UUID owner, String key) {
        return jdbc.query("SELECT " + JOB_COLUMNS + "FROM bulk_verification_preview_job WHERE owner_id=? AND request_key=?",
            VerificationPreviewJobs::record, owner, key).stream().findFirst().orElse(null);
    }

    private Stored owned(AuthenticatedUser actor, UUID id) {
        UUID owner = owner(actor);
        var stored = jdbc.query("SELECT " + JOB_COLUMNS + "FROM bulk_verification_preview_job WHERE id=? AND owner_id=?",
            VerificationPreviewJobs::record, id, owner).stream().findFirst().orElse(null);
        if (stored == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "VERIFICATION_PREVIEW_NOT_FOUND", "Проверка не найдена.");
        }
        return stored;
    }

    private static Stored record(ResultSet rs, int row) throws SQLException {
        return new Stored(rs.getString("request_sha256"), rs.getString("payload_sha256"),
            rs.getBoolean("has_header"), rs.getString("separator"),
            new Job(rs.getObject("id", UUID.class), rs.getString("source_sha256"), rs.getString("preview_sha256"),
                rs.getString("format"), rs.getInt("total_rows"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("retain_until").toInstant()));
    }

    private static Job replay(Stored stored, String requestHash) {
        if (!stored.requestHash().equals(requestHash)) {
            throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_PREVIEW_REPLAY_MISMATCH",
                "Этот ключ уже использован для другого файла или параметров.");
        }
        return stored.job();
    }

    private void requireAvailable(Job job) {
        if (!job.retainUntil().isAfter(clock.instant())) {
            throw new ApiException(HttpStatus.GONE, "VERIFICATION_PREVIEW_EXPIRED", "Срок хранения проверки истёк.");
        }
    }

    private static UUID owner(AuthenticatedUser actor) {
        if (actor == null) throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Требуется вход в систему.");
        return actor.userId();
    }

    private static ApiException invalidPayload() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "VERIFICATION_PREVIEW_UNAVAILABLE",
            "Не удалось подтвердить сохранённые данные проверки.");
    }

    record Job(UUID id, String sourceSha256, String previewSha256, String format, int totalRows,
        Instant createdAt, Instant retainUntil) {}
    record UploadedSource(Job job, byte[] bytes) {}
    private record Stored(String requestHash, String payloadHash, boolean hasHeader, String separator, Job job) {}
}
