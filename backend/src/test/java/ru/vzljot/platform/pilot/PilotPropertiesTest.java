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
        assertThrows(IllegalArgumentException.class,()->new PilotProperties(true,List.of(1),start,start.plusSeconds(8*86400)));
        assertThrows(IllegalArgumentException.class,()->new PilotProperties(true,List.of(1),start.plusSeconds(1),start.plusSeconds(3600)));
    }
}
