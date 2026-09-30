package ru.vzljot.platform.reporting;

import java.io.InputStream;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.readings.ReadingModels.Query;
import ru.vzljot.platform.readings.ReadingsService;
import ru.vzljot.platform.reporting.ExportModels.*;
import tools.jackson.databind.ObjectMapper;

@Service
public class ReadingExportService {
    private final ExportRepository repository;
    private final ReadingsService readings;
    private final ArtifactStorage storage;
    private final ObjectMapper json;

    ReadingExportService(ExportRepository repository, ReadingsService readings, ArtifactStorage storage, ObjectMapper json) {
        this.repository = repository; this.readings = readings; this.storage = storage; this.json = json;
    }

    @Transactional
    @PreAuthorize("hasAuthority('readings.export')")
    public Job create(UUID deviceId, Request request, String key, AuthenticatedUser actor) {
        if (actor == null || actor.forcePasswordChange() || !repository.requesterCanExport(actor.userId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EXPORT_NOT_PERMITTED", "Недостаточно прав для создания экспорта.");
        }
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,120}")) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_IDEMPOTENCY_KEY", "Укажите корректный ключ повторного запроса.");
        }
        if (!"CSV".equals(request.format()) && !"XLSX".equals(request.format())) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "EXPORT_FORMAT_UNSUPPORTED", "Доступен экспорт CSV или XLSX.");
        var canonical = new Query(deviceId, request.start(), request.end(), request.channels().stream().distinct().sorted().toList(), request.resolution());
        var hash = Sha256.hex(request.format() + "|" + json.writeValueAsString(canonical));
        repository.lockRequest(actor.userId(), key);
        var previous = repository.findReplay(actor.userId(), key);
        if (previous.isPresent()) {
            if (!previous.get().requestHash().equals(hash)) {
                throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "Этот ключ уже использован для другого экспорта.");
            }
            return previous.get().job();
        }
        var query = readings.validateExport(deviceId, request.start(), request.end(), canonical.channels(), request.resolution());
        var source = readings.channels(deviceId);
        var first = query.start().truncatedTo(ChronoUnit.HOURS);
        if (first.isBefore(query.start())) first = first.plus(1, ChronoUnit.HOURS);
        var total = first.isBefore(query.end()) ? Duration.between(first, query.end().minusNanos(1)).toHours() + 1 : 0;
        var id = repository.insert(actor.userId(), key, hash, query, source, total, request.format());
        return repository.find(id).orElseThrow().job();
    }

    @PreAuthorize("hasAuthority('readings.read')")
    public List<Job> recent(UUID deviceId) { return repository.recent(deviceId); }

    @PreAuthorize("hasAuthority('readings.read')")
    public Job get(UUID id) { return stored(id).job(); }

    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    @PreAuthorize("hasAuthority('readings.read')")
    public JobPage list(AuthenticatedUser actor, String scope, String state, String cursor, int limit) {
        if (actor == null || actor.forcePasswordChange()) throw new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Необходима учётная запись приложения.");
        if (!("mine".equals(scope) || "all".equals(scope)) || (state != null && !List.of("ACTIVE", "QUEUED", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED").contains(state)) || limit<1 || limit>100)
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", "Проверьте фильтры и размер страницы заданий (1–100).");
        String prefix = "v1." + Sha256.hex(actor.userId()+"|"+scope+"|"+state) + ".";
        java.time.Instant before = null; UUID beforeId = null;
        if (cursor != null) try {
            if (cursor.length()>512 || !cursor.startsWith(prefix)) throw new IllegalArgumentException();
            var parts = new String(java.util.Base64.getUrlDecoder().decode(cursor.substring(prefix.length())), java.nio.charset.StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length!=2) throw new IllegalArgumentException();
            before=java.time.Instant.parse(parts[0]); beforeId=UUID.fromString(parts[1]);
        } catch (RuntimeException error) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CURSOR", "Курсор заданий недействителен. Начните с первой страницы.");
        }
        return repository.list(actor.userId(), scope, state, before, beforeId, limit, job -> prefix+
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString((job.queuedAt()+"|"+job.id()).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Transactional
    @PreAuthorize("hasAuthority('readings.export')")
    public Job cancel(UUID id, AuthenticatedUser actor) {
        var job = stored(id).job();
        if (actor == null || actor.forcePasswordChange() || (!actor.userId().equals(job.requestedBy()) && !actor.permissions().contains("integrations.manage"))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EXPORT_CANCEL_NOT_PERMITTED", "Отменить экспорт может его автор или администратор.");
        }
        if (job.state().equals("CANCELLED")) return job;
        if (!repository.cancel(id, actor.userId())) {
            throw new ApiException(HttpStatus.CONFLICT, "EXPORT_NOT_CANCELLABLE", "Отменить можно только задание в очереди.");
        }
        return stored(id).job();
    }

    @PreAuthorize("hasAuthority('reports.download')")
    public Download download(UUID id, AuthenticatedUser actor) {
        var artifact = repository.artifact(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Файл не найден."));
        var input = storage.verifiedStream(artifact);
        try {
            repository.audit(artifact.jobId(), actor.userId(), "READING_EXPORT_DOWNLOAD_REQUESTED", java.util.Map.of("artifactId", id));
            return new Download(artifact, input);
        } catch (RuntimeException failure) {
            try { input.close(); } catch (java.io.IOException ignored) {}
            throw failure;
        }
    }

    private StoredJob stored(UUID id) {
        return repository.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Задание не найдено."));
    }

    public record Download(Artifact artifact, InputStream input) {}
}
