package ru.vzljot.platform.pilot;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;

/** Capture only: a timed-out source worker can neither publish nor update status. */
@Component
class PilotCaptureExecutor {
    private static final Duration MAX_WAIT=Duration.ofSeconds(60);
    private final long timeoutNanos;
    private final LongSupplier ticker;
    private final Object lifecycle=new Object();
    private Job active;
    private boolean closed;
    private static final class Job {
        final CompletableFuture<PilotSnapshot> result=new CompletableFuture<>();
        Thread thread;
    }
    public PilotCaptureExecutor() { this(MAX_WAIT); }
    PilotCaptureExecutor(Duration timeout) { this(timeout,System::nanoTime); }
    PilotCaptureExecutor(Duration timeout,LongSupplier ticker) {
        if(timeout==null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(MAX_WAIT)>0)
            throw new IllegalArgumentException("Invalid pilot capture deadline");
        timeoutNanos=timeout.toNanos();this.ticker=java.util.Objects.requireNonNull(ticker);
    }
    PilotSnapshot capture(Supplier<PilotSnapshot> source) {
        long started=ticker.getAsLong();
        if(source==null) throw failure("PILOT_CAPTURE_INVALID");
        if(Thread.currentThread().isInterrupted()) throw failure("PILOT_CAPTURE_INTERRUPTED");
        var job=new Job();
        synchronized(lifecycle) {
            if(closed) throw failure("PILOT_CAPTURE_STOPPED");
            if(active!=null) throw failure("PILOT_CAPTURE_BUSY");
            if(ticker.getAsLong()-started>=timeoutNanos) throw failure("PILOT_CAPTURE_TIMEOUT");
            active=job;
            try {
                job.thread=Thread.ofPlatform().daemon(true).inheritInheritableThreadLocals(false)
                    .name("pilot-capture").unstarted(()->run(job,source));
                job.thread.start();
            } catch(RuntimeException | Error problem) {
                active=null;throw failure("PILOT_CAPTURE_UNAVAILABLE");
            }
        }
        try {
            long remaining=timeoutNanos-(ticker.getAsLong()-started);
            if(remaining<=0) throw new TimeoutException();
            var snapshot=job.result.get(remaining,TimeUnit.NANOSECONDS);
            if(ticker.getAsLong()-started>=timeoutNanos) throw new TimeoutException();
            return snapshot;
        } catch(TimeoutException problem) {
            cancel(job);throw failure("PILOT_CAPTURE_TIMEOUT");
        } catch(InterruptedException problem) {
            cancel(job);Thread.currentThread().interrupt();throw failure("PILOT_CAPTURE_INTERRUPTED");
        } catch(ExecutionException problem) {
            throw failure(reason(problem.getCause()));
        } catch(CancellationException problem) {
            throw failure("PILOT_CAPTURE_INTERRUPTED");
        }
    }
    private void run(Job job,Supplier<PilotSnapshot> source) {
        PilotSnapshot snapshot=null;String code=null;
        try {
            if(!job.result.isDone()) {
                snapshot=source.get();
                if(snapshot==null) code="PILOT_SNAPSHOT_INVALID";
            }
        } catch(Throwable problem) { code=reason(problem); }
        finally {
            // Cancellation cannot prove a driver has physically stopped. Keep the
            // single slot until source return, including connection/resource cleanup.
            synchronized(lifecycle) { if(active==job) active=null; }
        }
        if(code==null) job.result.complete(snapshot);
        else job.result.completeExceptionally(failure(code));
    }
    private static String reason(Throwable problem) {
        return problem instanceof ApiException api && api.code()!=null
            && api.code().matches("(?:PILOT|VZLJOT)_[A-Z_]{1,60}") ? api.code() : "PILOT_CAPTURE_FAILED";
    }
    private static ApiException failure(String code) {
        return PilotGateway.invalid(code,"Не удалось завершить чтение пилотного архива. Предыдущие данные доступны.");
    }
    private static void cancel(Job job) { job.result.cancel(false);job.thread.interrupt(); }
    @PreDestroy public void close() {
        Job job;
        synchronized(lifecycle) { closed=true;job=active; }
        if(job!=null) {
            job.result.completeExceptionally(failure("PILOT_CAPTURE_STOPPED"));
            job.thread.interrupt();
        }
    }
}
