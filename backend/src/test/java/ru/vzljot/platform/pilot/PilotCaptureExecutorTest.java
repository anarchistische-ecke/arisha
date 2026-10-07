package ru.vzljot.platform.pilot;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import ru.vzljot.platform.common.ApiException;

class PilotCaptureExecutorTest {
    final List<PilotCaptureExecutor> executors=new ArrayList<>();
    @AfterEach void cleanup() { executors.forEach(PilotCaptureExecutor::close); }
    PilotCaptureExecutor executor(Duration duration) {
        var executor=new PilotCaptureExecutor(duration);executors.add(executor);return executor;
    }
    static PilotSnapshot snapshot() { return new PilotSnapshot(List.of(),List.of(),List.of(),List.of(),List.of(),"synthetic"); }
    static void fails(String code,Runnable action) {
        var error=assertThrows(ApiException.class,action::run);assertEquals(code,error.code());
        assertNull(error.getCause());assertEquals(0,error.getSuppressed().length);
        assertFalse(error.getMessage().contains("private"));
    }
    static class Stubborn implements Supplier<PilotSnapshot>,AutoCloseable {
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        volatile Thread worker;
        public PilotSnapshot get() {
            worker=Thread.currentThread();entered.countDown();
            while(release.getCount()!=0) try { release.await(); } catch(InterruptedException ignored) { /* stuck driver */ }
            return snapshot();
        }
        public void close() throws InterruptedException {
            release.countDown();if(worker!=null) {worker.join(2000);assertFalse(worker.isAlive());}
        }
    }
    @Test void successfulWorkersDoNotInheritSessionsOrCallerTransactionsAndReleaseTheirSlot() {
        var executor=executor(Duration.ofSeconds(2));var caller=Thread.currentThread();
        var context=new InheritableThreadLocal<String>();context.set("private session");
        try {
            for(int i=0;i<5;i++) assertNotNull(executor.capture(()->{
                assertNotSame(caller,Thread.currentThread());assertTrue(Thread.currentThread().isDaemon());
                assertNull(context.get());assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
                return snapshot();
            }));
        } finally {context.remove();}
    }
    @Test void timedOutSourceCannotStartReplacementsUntilItsPhysicalReturn() throws Exception {
        var executor=executor(Duration.ofMillis(100));
        try(var source=new Stubborn()) {
            assertTimeoutPreemptively(Duration.ofSeconds(2),()->fails("PILOT_CAPTURE_TIMEOUT",()->executor.capture(source)));
            assertEquals(0,source.entered.getCount());assertTrue(source.worker.isAlive());
            var calls=new AtomicInteger();
            for(int i=0;i<30;i++) fails("PILOT_CAPTURE_BUSY",()->executor.capture(()->{calls.incrementAndGet();return snapshot();}));
            assertEquals(0,calls.get());
        }
        assertNotNull(executor.capture(PilotCaptureExecutorTest::snapshot));
    }
    @Test void interruptionReturnsPromptlyPreservesFlagAndKeepsStuckSlot() throws Exception {
        var executor=executor(Duration.ofSeconds(5));var code=new AtomicReference<String>();var interrupted=new AtomicBoolean();
        try(var source=new Stubborn()) {
            var caller=Thread.ofPlatform().start(()->{
                try {executor.capture(source);} catch(ApiException error) {code.set(error.code());interrupted.set(Thread.currentThread().isInterrupted());}
            });
            try {
                assertTrue(source.entered.await(2,TimeUnit.SECONDS));caller.interrupt();caller.join(2000);
                assertFalse(caller.isAlive());assertEquals("PILOT_CAPTURE_INTERRUPTED",code.get());assertTrue(interrupted.get());
                fails("PILOT_CAPTURE_BUSY",()->executor.capture(PilotCaptureExecutorTest::snapshot));
            } finally {caller.interrupt();}
        }
    }
    @Test void shutdownWakesWaitersWithoutWaitingForDriversAndRejectsNewWork() throws Exception {
        var executor=executor(Duration.ofSeconds(5));var code=new AtomicReference<String>();
        try(var source=new Stubborn()) {
            var caller=Thread.ofPlatform().start(()->{
                try {executor.capture(source);} catch(ApiException error) {code.set(error.code());}
            });
            try {
                assertTrue(source.entered.await(2,TimeUnit.SECONDS));assertTimeoutPreemptively(Duration.ofSeconds(1),executor::close);
                caller.join(2000);assertFalse(caller.isAlive());assertEquals("PILOT_CAPTURE_STOPPED",code.get());
                fails("PILOT_CAPTURE_STOPPED",()->executor.capture(PilotCaptureExecutorTest::snapshot));
            } finally {caller.interrupt();}
        }
    }
    @Test void failedOrInvalidSourceResultsStaySanitizedAndDoNotConsumeCapacity() {
        var executor=executor(Duration.ofSeconds(2));
        fails("PILOT_CAPTURE_FAILED",()->executor.capture(()->{throw new IllegalStateException("private password");}));
        fails("VZLJOT_READ_FAILED",()->executor.capture(()->{throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,"VZLJOT_READ_FAILED","private server");}));
        fails("PILOT_UNITS_CHANGED",()->executor.capture(()->{throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,"PILOT_UNITS_CHANGED","private raw unit");}));
        fails("PILOT_CAPTURE_FAILED",()->executor.capture(()->{throw new AssertionError("private adapter");}));
        fails("PILOT_SNAPSHOT_INVALID",()->executor.capture(()->null));
        assertNotNull(executor.capture(PilotCaptureExecutorTest::snapshot));
    }
    @Test void alreadyInterruptedCallNeverStartsSourceWork() {
        var executor=executor(Duration.ofSeconds(2));var called=new AtomicBoolean();Thread.currentThread().interrupt();
        try {
            fails("PILOT_CAPTURE_INTERRUPTED",()->executor.capture(()->{called.set(true);return snapshot();}));
            assertTrue(Thread.currentThread().isInterrupted());assertFalse(called.get());
        } finally {Thread.interrupted();}
    }
    @Test void deadlineCannotExceedSixtySecondsOrBeMissingOrNonpositive() {
        assertThrows(IllegalArgumentException.class,()->new PilotCaptureExecutor(null));
        for(var value:List.of(Duration.ZERO,Duration.ofSeconds(-1),Duration.ofSeconds(61)))
            assertThrows(IllegalArgumentException.class,()->new PilotCaptureExecutor(value));
    }
    @Test void completedResultCannotBypassDeadlineAfterCallerDescheduling() {
        var nanos=new AtomicLong();var ticks=new AtomicInteger();var waiting=new CountDownLatch(1);
        var executor=new PilotCaptureExecutor(Duration.ofSeconds(1),()->{
            long value=nanos.get();if(ticks.incrementAndGet()==3) waiting.countDown();return value;
        });executors.add(executor);
        fails("PILOT_CAPTURE_TIMEOUT",()->executor.capture(()->{
            try {assertTrue(waiting.await(2,TimeUnit.SECONDS));} catch(InterruptedException problem) {throw new AssertionError(problem);}
            nanos.set(TimeUnit.SECONDS.toNanos(1));return snapshot();
        }));
    }
}
