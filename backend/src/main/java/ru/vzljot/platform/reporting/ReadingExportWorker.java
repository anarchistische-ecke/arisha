package ru.vzljot.platform.reporting;

import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.readings.ReadingsService;
import ru.vzljot.platform.reporting.ExportModels.StoredJob;

@Component
@ConditionalOnProperty(name = "app.exports.worker-enabled", havingValue = "true", matchIfMissing = true)
class ReadingExportWorker {
    private static final Logger log = LoggerFactory.getLogger(ReadingExportWorker.class);
    private final ExportRepository repository;
    private final ArtifactStorage storage;
    private final ReadingsService readings;
    private final TransactionTemplate transactions;
    private final MeterRegistry metrics;

    ReadingExportWorker(ExportRepository repository, ArtifactStorage storage, ReadingsService readings,
                        TransactionTemplate transactions, MeterRegistry metrics) {
        this.repository = repository; this.storage = storage; this.readings = readings;
        this.transactions = transactions; this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${app.exports.poll-delay-ms:2000}")
    void runOnce() {
        try {
            Optional<StoredJob> claimed = transactions.execute(status -> {
                repository.recoverInterrupted();
                return repository.claim();
            });
            if (claimed != null) claimed.ifPresent(this::process);
        } catch (RuntimeException failure) {
            log.error("Reading export queue unavailable", failure);
        }
    }

    private void process(StoredJob stored) {
        var job = stored.job();
        Path temporary = null;
        long started = System.nanoTime();
        String outcome = "FAILED";
        try {
            if (!repository.requesterCanExport(job.requestedBy())) {
                throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "EXPORT_PERMISSION_REVOKED", "У автора задания больше нет права экспорта.");
            }
            temporary = storage.temporary(job.id(), stored.runToken());
            long count = 0;
            try (ReadingFileWriter writer = job.format().equals("XLSX")
                    ? new ReadingXlsxWriter(Files.newOutputStream(temporary), job.sourceSnapshot(), job.query().channels())
                    : new ReadingCsvWriter(Files.newBufferedWriter(temporary, StandardCharsets.UTF_8), job.sourceSnapshot(), job.query().channels())) {
                String cursor = null;
                do {
                    if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("Worker interrupted");
                    var page = readings.exportPage(job.query(), cursor, job.sourceSnapshot().source().mappingVersion());
                    count += page.items().size();
                    if (page.totalEstimate() != job.progressTotal() || count > job.progressTotal()
                            || page.items().isEmpty() && page.nextCursor() != null) throw new IllegalStateException("Export page inconsistent");
                    writer.write(page.items());
                    if (!repository.heartbeat(job.id(), stored.runToken(), count)) throw new IllegalStateException("Export claim lost");
                    cursor = page.nextCursor();
                } while (cursor != null);
                if (count != job.progressTotal()) throw new IllegalStateException("Export incomplete");
                writer.finish();
            }
            var artifact = storage.publish(job.id(), temporary, job.format());
            long finalCount = count;
            transactions.executeWithoutResult(status -> repository.succeed(stored, artifact, finalCount));
            outcome = "SUCCEEDED";
            log.info("Reading export succeeded jobId={} rows={} artifactId={}", job.id(), count, artifact.id());
        } catch (Exception failure) {
            String code = failure instanceof ApiException api ? api.code() : "EXPORT_GENERATION_FAILED";
            String message = failure instanceof ApiException api ? api.getMessage() : "Не удалось создать файл. Проверьте источник и хранилище, затем создайте новое задание.";
            transactions.executeWithoutResult(status -> repository.fail(stored, code, message));
            log.warn("Reading export failed jobId={} code={}", job.id(), code, failure);
        } finally {
            // A final file may have committed despite a connection failure. Orphan cleanup checks the database after 24h.
            if (temporary != null) try { Files.deleteIfExists(temporary); } catch (java.io.IOException failure) { log.warn("Export temporary file cleanup failed jobId={}", job.id()); }
            metrics.counter("vzljot.reading.exports", "state", outcome).increment();
            metrics.timer("vzljot.reading.export.duration", "state", outcome).record(System.nanoTime() - started, java.util.concurrent.TimeUnit.NANOSECONDS);
        }
    }

    @Scheduled(fixedDelayString = "${app.exports.maintenance-delay-ms:3600000}", initialDelayString = "${app.exports.maintenance-delay-ms:3600000}")
    void maintain() {
        try {
            for (var artifact : repository.expiredArtifacts()) {
                storage.delete(artifact);
                repository.markExpired(artifact.id());
            }
            storage.cleanup(repository);
        } catch (Exception failure) {
            log.warn("Reading export retention failed", failure);
        }
    }
}
