package ru.vzljot.platform.pilot;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;

class PilotRefreshSchedulerTest {
    @Test void failedCycleDoesNotStopFollowingCycle() {
        var service=mock(PilotService.class);
        when(service.refreshScheduled()).thenThrow(new IllegalStateException("source unavailable"))
                .thenReturn(new PilotSnapshotStore.Result("v",1,1,java.time.Instant.EPOCH));
        var scheduler=new PilotRefreshScheduler(service);
        assertDoesNotThrow(scheduler::refresh);
        assertDoesNotThrow(scheduler::refresh);
        verify(service,times(2)).refreshScheduled();
    }
}
