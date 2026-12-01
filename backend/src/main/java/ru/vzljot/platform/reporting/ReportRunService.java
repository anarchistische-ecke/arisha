package ru.vzljot.platform.reporting;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.integration.VzljotSqlConnection;
import ru.vzljot.platform.operations.OperationalActorGuard;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
@PreAuthorize("hasAuthority('reports.run')")
class ReportRunService {
    private static final String KEY_PATTERN = "[A-Za-z0-9._:-]{1,120}";
    private static final int MAX_ITEMS = 200;
    private final ReportRunRepository jobs;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final VzljotSqlConnection source;
    private final OperationalActorGuard actors;
    private final ArtifactStorage storage;
    private final boolean enabled;

    ReportRunService(ReportRunRepository jobs, JdbcTemplate jdbc, ObjectMapper json, TransactionTemplate tx,
            VzljotSqlConnection source, OperationalActorGuard actors, ArtifactStorage storage,
            @Value("${app.tgk01.comparison-enabled:false}") boolean enabled) {
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.json = json;
        this.tx = tx;
        this.source = source;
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

        var profile = jdbc.query("""
            SELECT reference_commit,definition FROM report_profile WHERE id=? AND code='TGK01'
            """, (rs, row) -> new Profile(rs.getString("reference_commit"),
                json.readValue(rs.getString("definition"), ReportProfileController.Definition.class)), request.profileId())
            .stream().findFirst().orElseThrow(ReportRunService::notFound);
        if (!profile.definition().configurationKeys().containsAll(request.settings().keySet())) {
            throw invalid("Настройки содержат неизвестные параметры профиля TGK01.");
        }
        var equipment = capture(request.deviceIds());
        var frozen = new Inputs(profile.commit(), request.start(), request.endInclusive(), request.settings(), equipment);
        String serialized = json.writeValueAsString(frozen);
        if (serialized.getBytes(StandardCharsets.UTF_8).length > 1024 * 1024) throw invalid("Слишком большой снимок задания.");

        return tx.execute(status -> {
            actors.lock(actor, "reports.run");
            var concurrent = jobs.replay(actor.userId(), key);
            if (concurrent.isPresent()) return replay(concurrent.get(), requestHash);
            capacity(actor.userId());
            return jobs.create(actor.userId(), request.profileId(), key, requestHash, serialized, Sha256.hex(serialized), equipment.size());
        });
    }

    public List<ReportRunRepository.View> recent(AuthenticatedUser actor) {
        return jobs.recent(actor.userId());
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

    private List<Selection> capture(List<Integer> devices) {
        String sql = """
            SELECT TOP (201) helper.ID,device.Id,device.Name,kind.Name,helper.SchemeMeasure,
                helper.EquipTypeActual,helper.SchemeMeasureActual,helper.SerialNumber
            FROM dbo.EquipTGK01 helper
                JOIN dbo.Equip device ON device.Id=helper.EquipID
                JOIN dbo.EquipType kind ON kind.Id=device.EquipTypeId
            """ + (devices.isEmpty() ? "" : " WHERE device.Id IN (" + String.join(",", java.util.Collections.nCopies(devices.size(), "?")) + ") ")
            + " ORDER BY device.Id,helper.ID";

        var result = source.read(connection -> {
            var selections = new ArrayList<Selection>();
            try (var query = connection.prepareStatement(sql)) {
                query.setQueryTimeout(15);
                for (int i = 0; i < devices.size(); i++) query.setInt(i + 1, devices.get(i));
                try (var rows = query.executeQuery()) {
                    while (rows.next()) {
                        var title = new Tgk01TextWriter.Title(rows.getString(6), rows.getString(7), rows.getString(8));
                        var equipment = new Tgk01ReportRenderer.Equipment(rows.getInt(2), rows.getString(3),
                            rows.getString(4), scheme(rows.getString(5)), title);
                        selections.add(new Selection(rows.getInt(1), equipment));
                    }
                }
            }
            return selections;
        });
        if (result.isEmpty() || result.size() > MAX_ITEMS) throw invalid("Нужно выбрать от 1 до 200 строк оборудования TGK01.");
        var captured = result.stream().map(item -> item.equipment().externalId()).collect(java.util.stream.Collectors.toSet());
        if (!captured.containsAll(devices)) throw invalid("Некоторые выбранные приборы отсутствуют в справочнике TGK01.");
        return List.copyOf(result);
    }

    private static String scheme(String raw) {
        if (raw == null) return null;
        return switch (raw.trim()) {
            case "СИ-1" -> "SI-1";
            case "СИ-4" -> "SI-4";
            case "СИ-5" -> "SI-5";
            default -> null;
        };
    }

    private void capacity(UUID owner) {
        if (jobs.activeCount(owner) >= 5) throw new ApiException(HttpStatus.CONFLICT, "REPORT_QUEUE_LIMIT",
            "Дождитесь завершения одного из пяти активных заданий.");
    }

    private static Request canonical(Request request) {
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

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REPORT_INPUT_INVALID", message);
    }

    record Availability(boolean comparisonEnabled) {}
    record Request(UUID profileId, LocalDate start, LocalDate endInclusive, List<Integer> deviceIds, Map<String, String> settings) {}
    record Selection(int id, Tgk01ReportRenderer.Equipment equipment) {}
    record Inputs(String referenceCommit, LocalDate start, LocalDate endInclusive, Map<String, String> settings, List<Selection> equipment) {}
    private record Profile(String commit, ReportProfileController.Definition definition) {}
}
