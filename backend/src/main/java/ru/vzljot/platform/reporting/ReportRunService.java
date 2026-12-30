package ru.vzljot.platform.reporting;

import java.io.IOException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.operations.OperationalActorGuard;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
@PreAuthorize("hasAuthority('reports.run')")
class ReportRunService {
    private static final String KEY_PATTERN = "[A-Za-z0-9._:-]{1,120}";
    private static final int MAX_ITEMS = 200;
    private final ReportRunRepository jobs;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final ReportRunInputs inputs;
    private final OperationalActorGuard actors;
    private final ArtifactStorage storage;
    private final boolean enabled;

    ReportRunService(ReportRunRepository jobs, ObjectMapper json, TransactionTemplate tx,
            ReportRunInputs inputs, OperationalActorGuard actors, ArtifactStorage storage,
            @Value("${app.tgk01.comparison-enabled:false}") boolean enabled) {
        this.jobs = jobs;
        this.json = json;
        this.tx = tx;
        this.inputs = inputs;
        this.actors = actors;
        this.storage = storage;
        this.enabled = enabled;
    }

    public ReportRunRepository.View create(AuthenticatedUser actor, String key, Request input) {
        if (key == null || !key.matches(KEY_PATTERN)) throw invalid("Укажите корректный ключ повторного запроса.");
        var request = canonical(input);
        String requestHash = Sha256.hex(json.writeValueAsString(request));
        var previous = jobs.replay(actor.userId(), key);
        if (previous.isPresent()) return replay(previous.get(), requestHash);
        if (!enabled) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REPORT_COMPARISON_DISABLED",
            "Сравнительные запуски TGK01 отключены.");
        capacity(actor.userId());

        var prepared = inputs.prepare(request);

        return tx.execute(status -> {
            actors.lock(actor, "reports.run");
            var concurrent = jobs.replay(actor.userId(), key);
            if (concurrent.isPresent()) return replay(concurrent.get(), requestHash);
            capacity(actor.userId());
            return jobs.create(actor.userId(), request.profileId(), key, requestHash, prepared.content(), prepared.sha256(), prepared.count());
        });
    }

    public List<ReportRunRepository.View> recent(AuthenticatedUser actor) {
        return jobs.recent(actor.userId());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public JobPage list(AuthenticatedUser actor, String scope, String state, String cursor, int limit) {
        if (!"mine".equals(scope) || limit < 1 || limit > 100 || (state != null &&
                !List.of("ACTIVE", "QUEUED", "RUNNING", "SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED").contains(state))) {
            throw invalid("Проверьте фильтры и размер страницы заданий (1–100).");
        }
        UUID owner = actor.userId();
        var before = cursor == null ? null : boundary(owner, state, cursor);
        var rows = jobs.list(owner, state, before, limit + 1);
        var next = rows.size() > limit ? cursorFor(owner, state, rows.get(limit - 1).id()) : null;
        return new JobPage(rows.subList(0, Math.min(rows.size(), limit)), next, jobs.activeCount(owner));
    }

    private static String cursorFor(UUID owner, String state, UUID id) {
        return id + "." + Sha256.hex("report-jobs-v1|" + owner + "|" + state + "|" + id);
    }

    private ReportRunRepository.View boundary(UUID owner, String state, String cursor) {
        UUID id;
        try {
            if (cursor.length() != 101) throw new IllegalArgumentException();
            id = UUID.fromString(cursor.substring(0, 36));
            if (!cursorFor(owner, state, id).equals(cursor)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException malformed) {
            throw invalidCursor();
        }
        // The original queue time is immutable. A later state change must not move the page boundary.
        return jobs.find(id, owner).orElseThrow(ReportRunService::invalidCursor);
    }

    private static ApiException invalidCursor() {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CURSOR",
            "Курсор заданий недействителен. Начните с первой страницы.");
    }

    public ReportRunRepository.View get(AuthenticatedUser actor, UUID id) {
        return jobs.find(id, actor.userId()).orElseThrow(ReportRunService::notFound);
    }

    public ReportRunRepository.View cancel(AuthenticatedUser actor, UUID id) {
        return tx.execute(status -> {
            actors.lock(actor, "reports.run");
            boolean cancelled = jobs.cancel(id, actor.userId());
            var result = get(actor, id);
            if (!cancelled && !result.state().equals("CANCELLED")) {
                throw new ApiException(HttpStatus.CONFLICT, "REPORT_NOT_CANCELLABLE", "Задание уже завершено.");
            }
            return result;
        });
    }

    @PreAuthorize("hasAuthority('reports.run') and hasAuthority('reports.download')")
    public ExportModels.Artifact artifact(AuthenticatedUser actor, UUID id) {
        return jobs.artifact(id, actor.userId()).orElseThrow(ReportRunService::notFound);
    }

    public Availability availability() {
        return new Availability(enabled);
    }

    @PreAuthorize("hasAuthority('reports.run') and hasAuthority('reports.download')")
    public ReportRunRepository.ManifestBytes manifest(AuthenticatedUser actor, UUID id) {
        return verifiedManifest(artifact(actor, id));
    }

    @PreAuthorize("hasAuthority('reports.run') and hasAuthority('reports.download')")
    public ReportRunRepository.ManifestBytes item(AuthenticatedUser actor, UUID id, int selectionId) {
        var artifact = artifact(actor, id);
        ReportRunManifest manifest;
        try {
            manifest = json.readValue(verifiedManifest(artifact).content(), ReportRunManifest.class);
        } catch (JacksonException invalid) {
            throw invalidArtifact();
        }
        if (!id.equals(manifest.runId())) throw invalidArtifact();
        var item = manifest.items().stream().filter(entry -> entry.selectionId() == selectionId && entry.archivePath() != null)
            .findFirst().orElseThrow(ReportRunService::notFound);
        var canonicalPath = "items/" + selectionId + ".txt";
        if (!canonicalPath.equals(item.archivePath()) || item.sizeBytes() == null || item.sha256() == null) {
            throw invalidArtifact();
        }
        var content = archiveEntry(artifact, canonicalPath, 16 * 1024 * 1024);
        if (content.length != item.sizeBytes() || !Sha256.hex(content).equals(item.sha256())) throw invalidArtifact();
        return new ReportRunRepository.ManifestBytes(content, item.sha256());
    }

    private ReportRunRepository.ManifestBytes verifiedManifest(ExportModels.Artifact artifact) {
        storage.ensureRetained(artifact);
        var retained = jobs.manifest(artifact.jobId());
        if (retained.isPresent()) {
            var manifest = retained.get();
            if (!Sha256.hex(manifest.content()).equals(manifest.sha256())) throw invalidArtifact();
            return manifest;
        }
        // V28 comparison archives predate the separate manifest table.
        var content = archiveEntry(artifact, "manifest.json", 1024 * 1024);
        return new ReportRunRepository.ManifestBytes(content, Sha256.hex(content));
    }

    private byte[] archiveEntry(ExportModels.Artifact artifact, String path, int maximum) {
        try (var archive = new ZipInputStream(storage.verifiedStream(artifact))) {
            for (var entry = archive.getNextEntry(); entry != null; entry = archive.getNextEntry()) {
                if (path.equals(entry.getName()) && !entry.isDirectory()) {
                    byte[] content = archive.readNBytes(maximum + 1);
                    if (content.length <= maximum) return content;
                    break;
                }
            }
        } catch (IOException failure) {
            throw invalidArtifact();
        }
        throw invalidArtifact();
    }

    private static ApiException invalidArtifact() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ARTIFACT_UNAVAILABLE",
            "Файл не прошёл проверку целостности.");
    }

    private void capacity(UUID owner) {
        if (jobs.activeCount(owner) >= 5) throw new ApiException(HttpStatus.CONFLICT, "REPORT_QUEUE_LIMIT",
            "Дождитесь завершения одного из пяти активных заданий.");
    }

    static Request canonical(Request request) {
        if (request == null || request.profileId() == null || request.start() == null || request.endInclusive() == null
                || request.start().getYear() < 1 || request.endInclusive().getYear() > 9999
                || request.start().isAfter(request.endInclusive())
                || ChronoUnit.DAYS.between(request.start(), request.endInclusive()) > 365) {
            throw invalid("Выберите профиль и период до 366 календарных дней.");
        }
        var devices = request.deviceIds() == null ? List.<Integer>of() : request.deviceIds();
        if (devices.size() > MAX_ITEMS || devices.stream().anyMatch(id -> id == null || id < 1)) {
            throw invalid("Проверьте список приборов.");
        }
        var settings = new TreeMap<String, String>();
        if (request.settings() != null) {
            if (request.settings().size() > 25) throw invalid("Слишком много настроек профиля.");
            request.settings().forEach((key, value) -> {
                if (value == null || value.length() > 4096 || value.codePoints().anyMatch(c -> c < 32 && c != '\t' || c == 127)) {
                    throw invalid("Проверьте значения настроек профиля.");
                }
                settings.put(key, value);
            });
        }
        return new Request(request.profileId(), request.start(), request.endInclusive(),
            List.copyOf(new TreeSet<>(devices)), java.util.Collections.unmodifiableMap(settings));
    }

    private static ReportRunRepository.View replay(ReportRunRepository.Stored previous, String hash) {
        if (!previous.requestSha256().equals(hash)) throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
            "Этот ключ уже использован для другого запуска TGK01.");
        return previous.view();
    }

    static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "REPORT_NOT_FOUND", "Задание или профиль отчёта не найдены.");
    }

    static ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REPORT_INPUT_INVALID", message);
    }

    record JobPage(List<ReportRunRepository.View> items, String nextCursor, long activeCount) {}
    record Availability(boolean comparisonEnabled) {}
    record Request(UUID profileId, LocalDate start, LocalDate endInclusive, List<Integer> deviceIds, Map<String, String> settings) {}
    record Selection(int id, Tgk01ReportRenderer.Equipment equipment) {}
    record Inputs(String referenceCommit, LocalDate start, LocalDate endInclusive, Map<String, String> settings, List<Selection> equipment) {}
}
