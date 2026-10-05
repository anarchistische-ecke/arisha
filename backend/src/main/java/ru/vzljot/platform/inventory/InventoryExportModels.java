package ru.vzljot.platform.inventory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import jakarta.validation.constraints.*;
import ru.vzljot.platform.reporting.ExportModels.ArtifactSummary;

final class InventoryExportModels {
    private InventoryExportModels() {}
    record Request(@NotBlank String mode,@Size(max=500) List<@NotNull UUID> deviceIds,
        @Size(max=255) String q,@Size(max=150) String type,Boolean attached,@Size(max=20) String attachmentState,
        @Size(max=20) String sort,@Size(max=10) String direction,@Size(max=10) String verificationFrom,
        @Size(max=10) String verificationTo,@Size(max=20) String verificationState) {}
    record Inputs(String mode,int selectedCount,String q,String type,Boolean attached,String attachmentState,
        String sort,String direction,String verificationFrom,String verificationTo,String verificationState) {}
    record Source(UUID installationId,String owner,Long ownerEpoch,String mappingVersion,String contentHash,
        String schemaFingerprint,Instant lastSuccessAt) {}
    record Snapshot(Instant capturedAt,List<InventoryModels.DeviceSummary> devices,List<Source> sources) {
        Snapshot { devices=List.copyOf(devices);sources=List.copyOf(sources); }
    }
    record Metadata(Instant capturedAt,List<Source> sources) {}
    record Job(UUID id,String type,String format,UUID requestedBy,String state,int progressCurrent,int progressTotal,
        Instant queuedAt,Instant startedAt,Instant finishedAt,Instant heartbeatAt,Inputs inputs,Metadata source,
        String snapshotSha256,Instant inputRetainUntil,boolean inputsExpired,String errorCode,String resultSummary,
        ArtifactSummary artifact) {}
    record Item(Job job) {}
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    record Page(List<Item> items,String nextCursor,long activeCount) {}
    record Stored(Job job,Request request,String requestHash,UUID runToken) {}
}
