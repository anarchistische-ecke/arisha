package ru.vzljot.platform.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class IntegrationStatusServiceTest {
    static final Instant NOW = Instant.parse("2026-09-21T12:00:00Z");

    @Test
    void emptySnapshotDoesNotInventTimestamps() {
        var snapshot = IntegrationStatusService.snapshot(0, 0, null, null, NOW);
        assertThat(snapshot.origin()).isEqualTo("EMPTY");
        assertThat(snapshot.freshness()).isEqualTo("EMPTY");
        assertThat(snapshot.oldestObservedAt()).isNull();
    }

    @Test
    void staleBoundaryUsesOldestObservationEvenWhenNewestIsFresh() {
        assertThat(IntegrationStatusService.snapshot(18, 18, NOW.minusSeconds(600), NOW, NOW).freshness()).isEqualTo("FRESH");
        var stale = IntegrationStatusService.snapshot(18, 18, NOW.minusSeconds(601), NOW, NOW);
        assertThat(stale.freshness()).isEqualTo("STALE");
        assertThat(stale.origin()).isEqualTo("SYNTHETIC");
    }

    @Test
    void distinguishesMixedAndRealSnapshotsAndUnknownClockEvidence() {
        assertThat(IntegrationStatusService.snapshot(19, 18, NOW, NOW, NOW).origin()).isEqualTo("MIXED");
        assertThat(IntegrationStatusService.snapshot(1, 0, NOW, NOW, NOW).origin()).isEqualTo("SNAPSHOT");
        assertThat(IntegrationStatusService.snapshot(1, 0, NOW, NOW.plusSeconds(1), NOW).freshness()).isEqualTo("UNKNOWN");
        assertThat(IntegrationStatusService.snapshot(1, 0, null, null, NOW).freshness()).isEqualTo("UNKNOWN");
    }

    @Test
    void enabledFlagsCannotMakeUnimplementedAdaptersOrWritesAvailable() {
        var status = status(new IntegrationProperties(true, true, true), NOW);
        assertThat(status.state()).isEqualTo("UNAVAILABLE");
        assertThat(status.connectors()).extracting(IntegrationStatusService.Connector::state)
                .containsExactly("UNAVAILABLE", "DISABLED", "UNAVAILABLE");
        assertThat(status.connectors().get(1).reasonCode()).isEqualTo("WRITE_GATE_LOCKED");
    }

    @Test
    void disabledConnectorsRemainDisabledEvenWithFreshSyntheticSnapshot() {
        assertThat(status(new IntegrationProperties(false, false, false), NOW).state()).isEqualTo("DISABLED");
        assertThat(status(new IntegrationProperties(false, false, false), NOW.minusSeconds(601)).state()).isEqualTo("STALE");
    }

    private IntegrationStatusService.Status status(IntegrationProperties properties, Instant oldest) {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), org.mockito.ArgumentMatchers.<RowMapper<IntegrationStatusService.Snapshot>>any()))
                .thenReturn(IntegrationStatusService.snapshot(18, 18, oldest, NOW, NOW));
        return new IntegrationStatusService(jdbc, properties, Clock.fixed(NOW, ZoneOffset.UTC), new ru.vzljot.platform.pilot.PilotProperties(false, java.util.List.of(), null, null)).status();
    }
}
