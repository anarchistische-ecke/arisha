package ru.vzljot.platform.inventory;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.util.function.LongSupplier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;

/** Bounded capture only: workers can never publish a snapshot or write attempt status. */
@Component
@Profile("verification & !production")
class InventoryCaptureExecutor {
    private static final Duration MAX_WAIT=Duration.ofSeconds(60);
    private final long timeoutNanos;
    private final int capacity;
    private final LongSupplier ticker;
    private final Object lifecycle=new Object();
    private final HashMap<UUID,Job> active=new HashMap<>();
    private boolean closed;
    private static final class Job {
        final CompletableFuture<InventorySnapshot> result=new CompletableFuture<>();
        Thread thread;
    }

    public InventoryCaptureExecutor() { this(MAX_WAIT,2); }
    InventoryCaptureExecutor(Duration timeout,int capacity) {
        this(timeout,capacity,System::nanoTime);
    }
    InventoryCaptureExecutor(Duration timeout,int capacity,LongSupplier ticker) {
        if(timeout==null || timeout.isNegative() || timeout.isZero() || timeout.compareTo(MAX_WAIT)>0
                || capacity<1 || capacity>2) throw new IllegalArgumentException("Invalid inventory capture limits");
        this.timeoutNanos=timeout.toNanos();this.capacity=capacity;this.ticker=java.util.Objects.requireNonNull(ticker);
    }

    InventorySnapshot capture(UUID installation,Supplier<InventorySnapshot> source) {
        long started=ticker.getAsLong();
        if(installation==null || source==null) throw InventorySnapshot.failure("INVENTORY_CAPTURE_INVALID");
        if(Thread.currentThread().isInterrupted()) throw InventorySnapshot.failure("INVENTORY_CAPTURE_INTERRUPTED");
        var job=new Job();
        synchronized(lifecycle) {
            if(closed) throw InventorySnapshot.failure("INVENTORY_CAPTURE_STOPPED");
            if(active.containsKey(installation) || active.size()>=capacity)
                throw InventorySnapshot.failure("INVENTORY_CAPTURE_BUSY");
            if(ticker.getAsLong()-started>=timeoutNanos) throw InventorySnapshot.failure("INVENTORY_CAPTURE_TIMEOUT");
            active.put(installation,job);
            // Do not inherit caller transactions, sessions, or other thread-local state.
            try {
                job.thread=Thread.ofPlatform().daemon(true).inheritInheritableThreadLocals(false)
                    .name("inventory-capture").unstarted(()->run(installation,job,source));
                job.thread.start();
            }
            catch(RuntimeException | Error failure) {
                active.remove(installation,job);
                throw InventorySnapshot.failure("INVENTORY_CAPTURE_UNAVAILABLE");
            }
        }
        try {
            long remaining=timeoutNanos-(ticker.getAsLong()-started);
            if(remaining<=0) throw new TimeoutException();
            var snapshot=job.result.get(remaining,TimeUnit.NANOSECONDS);
            // Future.get may return an already completed value after the caller
            // was descheduled. Completion alone cannot override the deadline.
            if(ticker.getAsLong()-started>=timeoutNanos) throw new TimeoutException();
            return snapshot;
        } catch(TimeoutException failure) {
            cancel(job);
            throw InventorySnapshot.failure("INVENTORY_CAPTURE_TIMEOUT");
        } catch(InterruptedException failure) {
            cancel(job);Thread.currentThread().interrupt();
            throw InventorySnapshot.failure("INVENTORY_CAPTURE_INTERRUPTED");
        } catch(ExecutionException failure) {
            throw InventorySnapshot.failure(reason(failure.getCause()));
        } catch(CancellationException failure) {
            throw InventorySnapshot.failure("INVENTORY_CAPTURE_INTERRUPTED");
        }
    }

    private void run(UUID installation,Job job,Supplier<InventorySnapshot> source) {
        InventorySnapshot snapshot=null;
        String failure=null;
        try {
            if(!job.result.isDone()) {
                snapshot=source.get();
                if(snapshot==null) failure="INVENTORY_SNAPSHOT_INVALID";
            }
        } catch(Throwable problem) {
            // Never retain a source/driver exception (including its cause) in the future.
            failure=reason(problem);
        } finally {
            // A timeout does NOT release this slot. Only physical return from the
            // source call permits a replacement, even if interruption was ignored.
            synchronized(lifecycle) { active.remove(installation,job); }
        }
        if(failure==null) job.result.complete(snapshot);
        else job.result.completeExceptionally(InventorySnapshot.failure(failure));
    }

    private static String reason(Throwable failure) {
        return failure instanceof ApiException api && api.code()!=null
            && api.code().matches("(?:INVENTORY|VZLJOT)_[A-Z_]{1,60}") ? api.code() : "INVENTORY_REFRESH_FAILED";
    }
    private static void cancel(Job job) {
        job.result.cancel(false);
        job.thread.interrupt();
    }

    @PreDestroy
    public void close() {
        java.util.List<Job> jobs;
        synchronized(lifecycle) { closed=true;jobs=java.util.List.copyOf(active.values()); }
        for(var job:jobs) {
            job.result.completeExceptionally(InventorySnapshot.failure("INVENTORY_CAPTURE_STOPPED"));
            job.thread.interrupt();
        }
    }
}
