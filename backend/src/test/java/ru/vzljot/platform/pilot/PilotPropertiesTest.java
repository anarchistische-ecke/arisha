package ru.vzljot.platform.pilot;
import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
class PilotPropertiesTest {
    @Test void enabledPilotRequiresBoundedExplicitScope() {
        var start=Instant.parse("2026-09-20T00:00:00Z");
        assertDoesNotThrow(()->new PilotProperties(false,null,null,null));
        assertThrows(IllegalArgumentException.class,()->new PilotProperties(true,List.of(),start,start.plusSeconds(3600)));
        assertThrows(IllegalArgumentException.class,()->new PilotProperties(true,List.of(1,1),start,start.plusSeconds(3600)));
        assertThrows(IllegalArgumentException.class,()->new PilotProperties(true,List.of(1),start,start.plusSeconds(32*86400)));
        assertThrows(IllegalArgumentException.class,()->new PilotProperties(true,List.of(1),start.plusSeconds(1),start.plusSeconds(3600)));
    }
    @Test void acceptsExactlyThirtyOneDaysWithoutWideningTheDeviceOrHourBoundary() {
        var start=Instant.parse("2026-09-20T00:00:00Z");
        assertEquals(744,new PilotProperties(true,List.of(1,2,3),start,start.plusSeconds(31*86400)).hours());
        assertEquals(168,new PilotProperties(true,List.of(1),start,start.plusSeconds(7*86400)).hours());
        assertThrows(IllegalArgumentException.class,()->new PilotProperties(true,List.of(1),start,start.plusSeconds(31*86400+3600)));
        assertThrows(IllegalArgumentException.class,()->new PilotProperties(true,List.of(1,2,3,4),start,start.plusSeconds(3600)));
    }
}
