package ru.vzljot.platform.inventory;

import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.LongSupplier;

/** Bounded durable progress without borrowing an interactive connection for
 * every workbook chunk. The final progress update always checks the claim. */
final class InventoryExportProgress implements IntConsumer {
    private final int total;
    private final IntPredicate persist;
    private final LongSupplier nanos;
    private int observed, persisted;
    private long lastSuccess;

    InventoryExportProgress(int total, IntPredicate persist, LongSupplier nanos) {
        if(total<0)throw new IllegalArgumentException("Negative export total");
        this.total=total;this.persist=persist;this.nanos=nanos;lastSuccess=nanos.getAsLong();
    }

    @Override public void accept(int count) {
        if(count<observed||count>total)throw new IllegalArgumentException("Invalid export progress");
        observed=count;
        if(count!=total&&count-persisted<1000&&nanos.getAsLong()-lastSuccess<TimeUnit.SECONDS.toNanos(2))return;
        if(!persist.test(count))throw new IllegalStateException("Inventory export claim lost");
        persisted=count;
        // A blocked database borrow must not immediately trigger another one
        // merely because time elapsed during that successful heartbeat.
        lastSuccess=nanos.getAsLong();
    }
}
