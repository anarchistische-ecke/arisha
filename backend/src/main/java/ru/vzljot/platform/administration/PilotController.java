package ru.vzljot.platform.administration;

import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import ru.vzljot.platform.pilot.*;

@RestController
@RequestMapping("/api/v1/administration/pilot")
@PreAuthorize("hasAuthority('integrations.manage')")
public class PilotController {
    private final PilotGateway gateway;
    private final PilotService service;
    private final PilotProperties properties;
    public PilotController(PilotGateway gateway, PilotService service, PilotProperties properties) {
        this.gateway=gateway; this.service=service; this.properties=properties;
    }
    @GetMapping public PilotProperties settings() { return properties; }
    @GetMapping("/candidates") public List<PilotGateway.Candidate> candidates() { return gateway.candidates(); }
    @PostMapping("/refresh") public PilotSnapshotStore.Result refresh() { return service.refresh(); }
}
