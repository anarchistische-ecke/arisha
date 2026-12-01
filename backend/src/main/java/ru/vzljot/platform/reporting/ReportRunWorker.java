package ru.vzljot.platform.reporting;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.integration.VzljotSqlConnection;
import tools.jackson.databind.ObjectMapper;

@Component
class ReportRunWorker {
    private static final org.slf4j.Logger log = LoggerFactory.getLogger(ReportRunWorker.class);
    private static final long MAX_ITEM_BYTES = 16L * 1024 * 1024;
    private static final long MAX_UNCOMPRESSED_BYTES = 128L * 1024 * 1024;
    private final ReportRunRepository jobs;
    private final Tgk01ReportRenderer renderer;
    private final VzljotSqlConnection source;
    private final ArtifactStorage storage;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final boolean enabled;

    ReportRunWorker(ReportRunRepository jobs, Tgk01ReportRenderer renderer, VzljotSqlConnection source, ArtifactStorage storage,
            ObjectMapper json, TransactionTemplate tx, @Value("${app.tgk01.comparison-enabled:false}") boolean enabled) {
        this.jobs = jobs;
        this.renderer = renderer;
        this.source = source;
        this.storage = storage;
        this.json = json;
        this.tx = tx;
        this.enabled = enabled;
    }

    @Scheduled(scheduler = "tgk01Scheduler", fixedDelayString = "${app.tgk01.poll-delay-ms:5000}", initialDelayString = "${app.tgk01.poll-delay-ms:5000}")
    void runOnce() {
        jobs.recover();
        if (enabled) jobs.claim().ifPresent(this::process);
    }

    private void process(ReportRunRepository.Claim claim) {
        Path temporary = null;
        try {
            if (!jobs.requesterCanRun(claim.owner())) {
                jobs.complete(claim, "FAILED", "REPORT_PERMISSION_REVOKED", null);
                return;
            }
            if (!Sha256.hex(claim.inputs()).equals(claim.inputsHash())) {
                jobs.complete(claim, "FAILED", "REPORT_INPUTS_CHANGED", null);
                return;
            }
            var inputs = json.readValue(claim.inputs(), ReportRunService.Inputs.class);
            if (inputs.equipment().size() != claim.count()) {
                jobs.complete(claim, "FAILED", "REPORT_INPUTS_CHANGED", null);
                return;
            }
            temporary = storage.temporary(claim.id(), claim.token());
            var items = new ArrayList<Item>();
            long used = 0;
            try (var zip = new ZipOutputStream(Files.newOutputStream(temporary))) {
                for (var selection : inputs.equipment()) {
                    if (!jobs.heartbeat(claim)) return;
                    var rendered = append(claim.id(), inputs, selection, zip, MAX_UNCOMPRESSED_BYTES - used);
                    used += rendered.sizeBytes() == null ? 0 : rendered.sizeBytes();
                    items.add(rendered);
                }
                byte[] manifest = json.writeValueAsBytes(new Manifest(claim.id(), claim.inputsHash(), "COMPARISON",
                    inputs.referenceCommit(), inputs.start().toString(), inputs.endInclusive().toString(), inputs.settings(), items));
                zip.putNextEntry(entry("manifest.json"));
                zip.write(manifest);
                zip.closeEntry();
            }
            if (!jobs.heartbeat(claim)) return;
            long succeeded = items.stream().filter(item -> item.errorCode() == null).count();
            String state = succeeded == items.size() ? "SUCCEEDED" : succeeded == 0 ? "FAILED" : "PARTIAL";
            String error = succeeded == 0 ? "REPORT_NO_SUCCESSFUL_ITEMS" : null;
            var artifact = storage.publishTgk01(claim.id(), temporary);
            boolean accepted = Boolean.TRUE.equals(tx.execute(status -> {
                jobs.lockAccounts();
                if (!jobs.requesterCanRun(claim.owner())) {
                    jobs.complete(claim, "FAILED", "REPORT_PERMISSION_REVOKED", null);
                    return false;
                }
                return jobs.complete(claim, state, error, artifact);
            }));
            if (!accepted) storage.delete(artifact);
        } catch (Exception failure) {
            jobs.complete(claim, "FAILED", "REPORT_GENERATION_FAILED", null);
            log.warn("TGK01 report run failed runId={} category={}", claim.id(), failure.getClass().getSimpleName());
        } finally {
            if (temporary != null) try {
                Files.deleteIfExists(temporary);
            } catch (IOException failure) {
                log.warn("TGK01 temporary file cleanup failed runId={}", claim.id());
            }
        }
    }

    private Item append(UUID run, ReportRunService.Inputs inputs, ReportRunService.Selection selection,
                        ZipOutputStream zip, long remaining) throws Exception {
        var equipment = selection.equipment();
        String name = Tgk01TextWriter.referenceFilename(equipment.name());
        Path path = storage.temporary(run, UUID.randomUUID());
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            Tgk01ReportRenderer.Rendered rendered;
            try (var output = new DigestOutputStream(new LimitedOutput(Files.newOutputStream(path),
                    Math.min(MAX_ITEM_BYTES, remaining)), digest)) {
                rendered = source.read(connection -> {
                    try {
                        return renderer.render(connection, inputs.referenceCommit(), equipment, inputs.start(),
                            inputs.endInclusive(), inputs.settings(), output);
                    } catch (IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                });
            } catch (ApiException | IllegalArgumentException rejected) {
                String error = rejected instanceof ApiException api ? api.code() : "REPORT_ITEM_UNSUPPORTED_OR_INVALID";
                return new Item(selection.id(), equipment.externalId(), name, null, null, null, null, error);
            } catch (UncheckedIOException failure) {
                if (failure.getCause() instanceof SizeLimit) {
                    return new Item(selection.id(), equipment.externalId(), name, null, null, null, null, "REPORT_FILE_LIMIT");
                }
                throw failure;
            }
            String archivePath = "items/" + selection.id() + ".txt";
            long size = Files.size(path);
            zip.putNextEntry(entry(archivePath));
            Files.copy(path, zip);
            zip.closeEntry();
            return new Item(selection.id(), equipment.externalId(), rendered.referenceFilename(), archivePath,
                rendered.rowCount(), size, HexFormat.of().formatHex(digest.digest()), null);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static ZipEntry entry(String name) {
        var entry = new ZipEntry(name);
        entry.setTime(0);
        return entry;
    }

    @Scheduled(scheduler = "tgk01Scheduler", fixedDelay = 3600000, initialDelay = 3600000)
    void maintain() throws IOException {
        for (var artifact : jobs.expired()) {
            storage.delete(artifact);
            jobs.expire(artifact.id());
        }
        storage.cleanupTgk01(jobs::referenced);
    }

    record Manifest(UUID runId, String inputsSha256, String mode, String referenceCommit, String start,
                    String endInclusive, Map<String, String> settings, List<Item> items) {}
    record Item(int selectionId, int externalDeviceId, String referenceFilename, String archivePath,
                Long rowCount, Long sizeBytes, String sha256, String errorCode) {}

    private static final class LimitedOutput extends FilterOutputStream {
        private long remaining;

        LimitedOutput(OutputStream output, long remaining) {
            super(output);
            this.remaining = remaining;
        }

        @Override public void write(int value) throws IOException {
            reserve(1);
            out.write(value);
        }

        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            reserve(length);
            out.write(bytes, offset, length);
        }

        private void reserve(int size) throws IOException {
            if (size > remaining) throw new SizeLimit();
            remaining -= size;
        }
    }

    private static final class SizeLimit extends IOException {}
}
