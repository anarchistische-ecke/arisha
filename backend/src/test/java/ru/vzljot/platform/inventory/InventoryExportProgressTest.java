package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class InventoryExportProgressTest {
    @Test void fullRepresentativeWorkbookHasFiveFencedProgressWritesInsteadOfFortyFive(){
        var updates=new ArrayList<Integer>();var now=new AtomicLong();
        var progress=new InventoryExportProgress(4494,n->{updates.add(n);return true;},now::get);
        for(int n=100;n<=4400;n+=100)progress.accept(n);
        progress.accept(4494);
        assertThat(updates).containsExactly(1000,2000,3000,4000,4494);
    }
    @Test void slowGenerationStillRenewsTheLeaseAndSlowBorrowDoesNotCauseImmediateChurn(){
        var updates=new ArrayList<Integer>();var now=new AtomicLong();
        var progress=new InventoryExportProgress(4494,n->{updates.add(n);now.addAndGet(TimeUnit.SECONDS.toNanos(3));return true;},now::get);
        now.set(TimeUnit.SECONDS.toNanos(2));progress.accept(100);progress.accept(200);
        assertThat(updates).containsExactly(100);
        now.addAndGet(TimeUnit.SECONDS.toNanos(2));progress.accept(300);
        assertThat(updates).containsExactly(100,300);
    }
    @Test void finalUpdateChecksLostClaimsEvenForSmallOrEmptyWorkbooks(){
        for(var total:List.of(0,1,99)){
            var progress=new InventoryExportProgress(total,n->false,()->0);
            assertThatThrownBy(()->progress.accept(total)).isInstanceOf(IllegalStateException.class).hasMessage("Inventory export claim lost");
        }
    }
    @Test void backwardOrOversizedProgressCannotReachPersistence(){
        var progress=new InventoryExportProgress(4494,n->{throw new AssertionError("Invalid progress reached database");},()->0);
        progress.accept(100);
        assertThatThrownBy(()->progress.accept(99)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->progress.accept(4495)).isInstanceOf(IllegalArgumentException.class);
    }
}
