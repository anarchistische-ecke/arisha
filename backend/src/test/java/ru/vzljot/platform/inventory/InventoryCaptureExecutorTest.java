package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import ru.vzljot.platform.common.ApiException;

class InventoryCaptureExecutorTest {
    final List<InventoryCaptureExecutor> executors=new ArrayList<>();
    @AfterEach void cleanup() { executors.forEach(InventoryCaptureExecutor::close); }
    InventoryCaptureExecutor executor(Duration timeout,int slots) {
        var executor=new InventoryCaptureExecutor(timeout,slots);executors.add(executor);return executor;
    }
    static InventorySnapshot snapshot() {
        return InventorySnapshotTest.snapshot(List.of(),List.of(),List.of(),List.of(),List.of());
    }
    static void fails(String code,Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(ApiException.class,error->{
            assertThat(error.code()).isEqualTo(code);
            assertThat(error.getCause()).isNull();assertThat(error.getSuppressed()).isEmpty();
            assertThat(error.getMessage()).doesNotContain("private");
        });
    }
    static class StubbornSource implements Supplier<InventorySnapshot>,AutoCloseable {
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        volatile Thread worker;
        final Supplier<InventorySnapshot> value;
        StubbornSource() { this(InventoryCaptureExecutorTest::snapshot); }
        StubbornSource(Supplier<InventorySnapshot> value) { this.value=value; }
        @Override public InventorySnapshot get() {
            worker=Thread.currentThread();entered.countDown();
            while(release.getCount()!=0) {
                try { release.await(); } catch(InterruptedException ignored) { /* Model a driver ignoring cancellation. */ }
            }
            return value.get();
        }
        @Override public void close() throws InterruptedException {
            release.countDown();if(worker!=null) { worker.join(2000);assertThat(worker.isAlive()).isFalse(); }
        }
    }
    @Test void successfulCaptureDoesNotInheritCallerContextAndReleasesItsSlot() {
        var executor=executor(Duration.ofSeconds(2),1);var installation=UUID.randomUUID();
        var inherited=new InheritableThreadLocal<String>();inherited.set("private session");
        var caller=Thread.currentThread();
        try {
            for(int n=0;n<20;n++) assertThat(executor.capture(installation,()->{
                assertThat(Thread.currentThread()).isNotSameAs(caller);
                assertThat(Thread.currentThread().isDaemon()).isTrue();
                assertThat(inherited.get()).isNull();return snapshot();
            })).isNotNull();
        } finally { inherited.remove(); }
    }
    @Test void timeoutKeepsInstallationOccupiedUntilPhysicalReturnAndDiscardsLateResult() throws Exception {
        var executor=executor(Duration.ofMillis(100),2);var installation=UUID.randomUUID();
        try(var source=new StubbornSource()) {
            assertTimeoutPreemptively(Duration.ofSeconds(2),()->fails("INVENTORY_CAPTURE_TIMEOUT",()->executor.capture(installation,source)));
            assertThat(source.entered.getCount()).isZero();assertThat(source.worker.isAlive()).isTrue();
            var called=new AtomicBoolean();
            fails("INVENTORY_CAPTURE_BUSY",()->executor.capture(installation,()->{called.set(true);return snapshot();}));
            assertThat(called).isFalse();
            assertThat(executor.capture(UUID.randomUUID(),InventoryCaptureExecutorTest::snapshot)).isNotNull();
        }
        assertThat(executor.capture(installation,InventoryCaptureExecutorTest::snapshot)).isNotNull();
    }
    @Test void hungCallsCannotCreateUnboundedWorkersOrQueuedCaptures() throws Exception {
        var executor=executor(Duration.ofMillis(100),2);
        try(var first=new StubbornSource();var second=new StubbornSource()) {
            fails("INVENTORY_CAPTURE_TIMEOUT",()->executor.capture(UUID.randomUUID(),first));
            fails("INVENTORY_CAPTURE_TIMEOUT",()->executor.capture(UUID.randomUUID(),second));
            var calls=new AtomicInteger();
            for(int n=0;n<30;n++) fails("INVENTORY_CAPTURE_BUSY",()->executor.capture(UUID.randomUUID(),()->{
                calls.incrementAndGet();return snapshot();
            }));
            assertThat(calls).hasValue(0);assertThat(first.worker).isNotSameAs(second.worker);
        }
        assertThat(executor.capture(UUID.randomUUID(),InventoryCaptureExecutorTest::snapshot)).isNotNull();
    }
    @Test void interruptionReturnsPromptlyPreservesFlagAndDoesNotFreeAStuckWorker() throws Exception {
        var executor=executor(Duration.ofSeconds(5),1);var installation=UUID.randomUUID();
        var code=new AtomicReference<String>();var interrupted=new AtomicBoolean();
        try(var source=new StubbornSource()) {
            var caller=Thread.ofPlatform().start(()->{
                try { executor.capture(installation,source); }
                catch(ApiException error) { code.set(error.code());interrupted.set(Thread.currentThread().isInterrupted()); }
            });
            try {
                assertThat(source.entered.await(2,TimeUnit.SECONDS)).isTrue();caller.interrupt();caller.join(2000);
                assertThat(caller.isAlive()).isFalse();assertThat(code).hasValue("INVENTORY_CAPTURE_INTERRUPTED");
                assertThat(interrupted).isTrue();
                fails("INVENTORY_CAPTURE_BUSY",()->executor.capture(installation,InventoryCaptureExecutorTest::snapshot));
            } finally { caller.interrupt(); }
        }
    }
    @Test void shutdownWakesWaitersRejectsNewCallsAndDoesNotWaitForStubbornSource() throws Exception {
        var executor=executor(Duration.ofSeconds(5),1);var code=new AtomicReference<String>();
        try(var source=new StubbornSource()) {
            var caller=Thread.ofPlatform().start(()->{
                try { executor.capture(UUID.randomUUID(),source); }
                catch(ApiException error) { code.set(error.code()); }
            });
            try {
                assertThat(source.entered.await(2,TimeUnit.SECONDS)).isTrue();
                assertTimeoutPreemptively(Duration.ofSeconds(1),executor::close);caller.join(2000);
                assertThat(caller.isAlive()).isFalse();assertThat(code).hasValue("INVENTORY_CAPTURE_STOPPED");
                fails("INVENTORY_CAPTURE_STOPPED",()->executor.capture(UUID.randomUUID(),InventoryCaptureExecutorTest::snapshot));
            } finally { caller.interrupt(); }
        }
    }
    @Test void sourceErrorsAreSanitizedAndDoNotConsumeCapacity() {
        var executor=executor(Duration.ofSeconds(2),1);var installation=UUID.randomUUID();
        fails("INVENTORY_REFRESH_FAILED",()->executor.capture(installation,()->{throw new IllegalStateException("private driver credentials");}));
        fails("INVENTORY_SCHEMA_CHANGED",()->executor.capture(installation,()->{
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,"INVENTORY_SCHEMA_CHANGED","private raw source");
        }));
        fails("INVENTORY_REFRESH_FAILED",()->executor.capture(installation,()->{throw new AssertionError("private adapter failure");}));
        fails("INVENTORY_SNAPSHOT_INVALID",()->executor.capture(installation,()->null));
        assertThat(executor.capture(installation,InventoryCaptureExecutorTest::snapshot)).isNotNull();
    }
    @Test void alreadyInterruptedCallerDoesNotStartSourceWork() {
        var executor=executor(Duration.ofSeconds(2),1);var called=new AtomicBoolean();
        Thread.currentThread().interrupt();
        try {
            fails("INVENTORY_CAPTURE_INTERRUPTED",()->executor.capture(UUID.randomUUID(),()->{called.set(true);return snapshot();}));
            assertThat(Thread.currentThread().isInterrupted()).isTrue();assertThat(called).isFalse();
        } finally { Thread.interrupted(); }
    }
    @Test void limitsCannotExceedPublicationLeaseBudgetOrWorkerBound() {
        for(var timeout:List.of(Duration.ZERO,Duration.ofSeconds(-1),Duration.ofSeconds(61)))
            assertThatThrownBy(()->new InventoryCaptureExecutor(timeout,1)).isInstanceOf(IllegalArgumentException.class);
        for(int slots:List.of(0,3))
            assertThatThrownBy(()->new InventoryCaptureExecutor(Duration.ofSeconds(1),slots)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void completedResultCannotBypassDeadlineWhenCallerWasDescheduled() {
        var nanos=new AtomicLong();var ticks=new AtomicInteger();var waiting=new CountDownLatch(1);
        var executor=new InventoryCaptureExecutor(Duration.ofSeconds(1),1,()->{
            long value=nanos.get();if(ticks.incrementAndGet()==3) waiting.countDown();return value;
        });
        executors.add(executor);
        fails("INVENTORY_CAPTURE_TIMEOUT",()->executor.capture(UUID.randomUUID(),()->{
            try { assertThat(waiting.await(2,TimeUnit.SECONDS)).isTrue(); }
            catch(InterruptedException failure) { throw new AssertionError(failure); }
            nanos.set(TimeUnit.SECONDS.toNanos(1));return snapshot();
        }));
    }
}
