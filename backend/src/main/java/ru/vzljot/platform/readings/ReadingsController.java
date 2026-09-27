package ru.vzljot.platform.readings;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.readings.ReadingModels.*;

@RestController
@RequestMapping("/api/v1/devices/{id}")
@PreAuthorize("hasAuthority('readings.read')")
public class ReadingsController {
    private final ReadingsService service;

    public ReadingsController(ReadingsService service) { this.service = service; }

    @GetMapping("/reading-channels")
    public Channels channels(@PathVariable UUID id) { return service.channels(id); }

    @GetMapping("/readings")
    public Page readings(@PathVariable UUID id, @RequestParam Instant start, @RequestParam Instant end,
                         @RequestParam(required = false) List<String> channels,
                         @RequestParam(defaultValue = "RAW_HOURLY") String resolution,
                         @RequestParam(required = false) String cursor,
                         @RequestParam(defaultValue = "200") int limit) {
        return service.read(id, start, end, channels, resolution, cursor, limit);
    }
}
