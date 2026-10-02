package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class InventoryDiagnosticsMetricsTest {
    @Test void aggregateIsSharedForFiveSecondsAcrossMetersAndNeverQueriesOnRegistration() {
        var repository=mock(InventoryDiagnosticsRepository.class);var metrics=new SimpleMeterRegistry();var tick=new AtomicLong();
        var now=InventorySnapshotTest.NOW;
        when(repository.collect(now)).thenReturn(Map.of("monitored",2.0,"snapshot_age",180.0));
        new InventoryDiagnosticsMetrics(repository,metrics,Clock.fixed(now,ZoneOffset.UTC),tick::get);
        verifyNoInteractions(repository);
        assertThat(metrics.get("vzljot.inventory.monitored").gauge().value()).isEqualTo(2);
        assertThat(metrics.get("vzljot.inventory.snapshot.age").gauge().value()).isEqualTo(180);
        tick.set(4_999_999_999L);
        assertThat(metrics.get("vzljot.inventory.diagnostics.available").gauge().value()).isEqualTo(1);
        verify(repository,times(1)).collect(now);
        tick.incrementAndGet();
        metrics.get("vzljot.inventory.monitored").gauge().value();
        verify(repository,times(2)).collect(now);
    }
    @Test void databaseFailureClearsOldValuesAndRecoversWithoutFalseZeroOrDriverText() {
        var repository=mock(InventoryDiagnosticsRepository.class);var metrics=new SimpleMeterRegistry();var tick=new AtomicLong();
        var now=InventorySnapshotTest.NOW;
        when(repository.collect(now)).thenReturn(Map.of("attempts_failed",2.0))
            .thenThrow(new IllegalStateException("private source host and password"))
            .thenReturn(Map.of("attempts_failed",3.0));
        new InventoryDiagnosticsMetrics(repository,metrics,Clock.fixed(now,ZoneOffset.UTC),tick::get);
        assertThat(metrics.get("vzljot.inventory.attempts").tag("outcome","failed").gauge().value()).isEqualTo(2);
        tick.set(5_000_000_000L);
        assertThat(metrics.get("vzljot.inventory.diagnostics.available").gauge().value()).isZero();
        assertThat(metrics.get("vzljot.inventory.attempts").tag("outcome","failed").gauge().value()).isNaN();
        assertThat(metrics.get("vzljot.inventory.health").tag("state","fresh").gauge().value()).isNaN();
        tick.set(10_000_000_000L);
        assertThat(metrics.get("vzljot.inventory.attempts").tag("outcome","failed").gauge().value()).isEqualTo(3);
        assertThat(metrics.get("vzljot.inventory.diagnostics.available").gauge().value()).isEqualTo(1);
        assertThat(metrics.getMeters()).allSatisfy(m->{
            assertThat(m.getId().getName()).startsWith("vzljot.inventory.");
            assertThat(m.getId().getTags()).allSatisfy(t->assertThat(t.getKey()).isIn("state","outcome"));
        });
    }
}
