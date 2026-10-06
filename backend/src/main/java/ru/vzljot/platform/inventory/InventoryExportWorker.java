package ru.vzljot.platform.inventory;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.reporting.ArtifactStorage;
import tools.jackson.databind.ObjectMapper;
import static ru.vzljot.platform.inventory.InventoryExportModels.*;

@Component
@ConditionalOnProperty(name="app.exports.worker-enabled",havingValue="true",matchIfMissing=true)
class InventoryExportWorker {
    final InventoryExportRepository jobs;final ArtifactStorage storage;final TransactionTemplate transactions;
    final ObjectMapper json;final MeterRegistry metrics;final Clock clock;final AtomicBoolean running=new AtomicBoolean();
    private static final org.slf4j.Logger log=LoggerFactory.getLogger(InventoryExportWorker.class);
    InventoryExportWorker(InventoryExportRepository jobs,ArtifactStorage storage,TransactionTemplate transactions,
        ObjectMapper json,MeterRegistry metrics,Clock clock){this.jobs=jobs;this.storage=storage;this.transactions=transactions;this.json=json;this.metrics=metrics;this.clock=clock;}
    @Scheduled(fixedDelayString="${app.exports.poll-delay-ms:2000}")
    void runOnce(){
        if(!running.compareAndSet(false,true))return;
        try{
            var claimed=transactions.execute(status->{jobs.recoverInterrupted();jobs.expireQueued();return jobs.claim();});
            if(claimed!=null)claimed.ifPresent(this::process);
        }catch(RuntimeException failure){log.warn("Inventory export queue unavailable");}
        finally{running.set(false);}
    }
    private void process(Stored stored){
        Path temporary=null;long started=System.nanoTime();String outcome="FAILED";
        try{
            if(!jobs.permitted(stored.job().requestedBy()))throw InventoryExportService.error(org.springframework.http.HttpStatus.FORBIDDEN,"EXPORT_PERMISSION_REVOKED","Право экспорта отозвано.");
            if(stored.job().inputsExpired()||!stored.job().inputRetainUntil().isAfter(clock.instant()))throw InventoryExportService.error(org.springframework.http.HttpStatus.GONE,"EXPORT_INPUTS_EXPIRED","Срок хранения снимка истёк.");
            var snapshot=jobs.snapshot(stored.job().id(),false);
            if(snapshot.devices().size()!=stored.job().progressTotal()||!Sha256.hex(json.writeValueAsString(snapshot)).equals(stored.job().snapshotSha256()))throw InventoryExportService.error(org.springframework.http.HttpStatus.CONFLICT,"EXPORT_SNAPSHOT_CHANGED","Снимок не прошёл проверку целостности.");
            temporary=storage.temporary(stored.job().id(),stored.runToken());
            var progress=new InventoryExportProgress(snapshot.devices().size(),count->jobs.heartbeat(stored,count),System::nanoTime);
            try(var output=Files.newOutputStream(temporary)){
                DeviceInventoryWorkbook.write(snapshot.devices(),snapshot.capturedAt(),
                    "Сохранённый локальный снимок на момент запроса. Несколько привязок не означают одну выбранную.",output,
                    count->{checkDeadline(started);progress.accept(count);},
                    Map.of("captured_at_utc",snapshot.capturedAt().toString(),"snapshot_sha256",stored.job().snapshotSha256(),"request_sha256",stored.requestHash(),"source_versions",json.writeValueAsString(snapshot.sources())));
            }
            checkDeadline(started);if(!jobs.heartbeat(stored,stored.job().progressTotal()))throw new IllegalStateException("Inventory export claim lost");
            var artifact=storage.publishInventory(stored.job().id(),temporary);
            transactions.executeWithoutResult(status->{
                jobs.lockActor(stored.job().requestedBy());
                if(!jobs.permitted(stored.job().requestedBy()))throw InventoryExportService.error(org.springframework.http.HttpStatus.FORBIDDEN,"EXPORT_PERMISSION_REVOKED","Право экспорта отозвано.");
                if(!stored.job().inputRetainUntil().isAfter(clock.instant()))throw InventoryExportService.error(org.springframework.http.HttpStatus.GONE,"EXPORT_INPUTS_EXPIRED","Срок хранения снимка истёк.");
                checkDeadline(started);jobs.succeed(stored,artifact);
            });
            outcome="SUCCEEDED";
        }catch(Exception failure){
            String code=failure instanceof ApiException api?api.code():"EXPORT_GENERATION_FAILED";
            try{transactions.executeWithoutResult(status->jobs.fail(stored,code));}catch(RuntimeException unavailable){log.warn("Inventory export failure status unavailable jobId={}",stored.job().id());}
            log.warn("Inventory export failed jobId={} code={}",stored.job().id(),code);
        }finally{
            if(temporary!=null)try{Files.deleteIfExists(temporary);}catch(java.io.IOException failure){log.warn("Inventory export temporary cleanup failed jobId={}",stored.job().id());}
            metrics.counter("vzljot.inventory.exports","state",outcome).increment();
            metrics.timer("vzljot.inventory.export.duration","state",outcome).record(System.nanoTime()-started,java.util.concurrent.TimeUnit.NANOSECONDS);
        }
    }
    private static void checkDeadline(long started){if(Thread.currentThread().isInterrupted()||System.nanoTime()-started>java.util.concurrent.TimeUnit.SECONDS.toNanos(60))throw InventoryExportService.error(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"EXPORT_DEADLINE_EXCEEDED","Превышено время формирования файла.");}
    @Scheduled(fixedDelayString="${app.exports.maintenance-delay-ms:3600000}",initialDelayString="${app.exports.maintenance-delay-ms:3600000}")
    void maintain(){
        try{
            for(var artifact:jobs.expiredArtifacts()){storage.delete(artifact);jobs.markExpired(artifact.id());}
            transactions.executeWithoutResult(status->{jobs.expireQueued();jobs.expireInputs();});
            storage.cleanupInventory(jobs::referenced);
        }catch(Exception failure){log.warn("Inventory export retention unavailable");}
    }
}
