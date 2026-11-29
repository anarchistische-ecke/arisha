package ru.vzljot.platform.administration;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class OperationalModels {
    private OperationalModels() {}
    record MetricValue(boolean available,Double value) {}
    record JobQueue(long queued,long running,long failedLastDay,long succeededLastDay,long cancelledLastDay,
                 Double oldestQueuedAgeSeconds,Double oldestRunningAgeSeconds,long staleRunning) {}
    record Snapshot(Instant sampledAt,String state,Map<String,MetricValue> http,Map<String,MetricValue> jvm,
                    Map<String,JobQueue> jobs,long outboxPending,Double outboxOldestAgeSeconds,
                    Map<String,MetricValue> inventory,List<String> reasonCodes) {}
    record History(List<Snapshot> items,String nextCursor) {}
    record Alert(UUID id,String code,String transition,Instant createdAt,Instant deliveredAt,Instant supersededAt,
                 int attemptCount,Instant nextAttemptAt,String lastError) {}
    record Delivery(List<Alert> items,long pendingCount,String destination) {}
    record Claim(UUID id,UUID token,int attempt,String code,String transition,Instant createdAt) {}
}
