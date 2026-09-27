package ru.vzljot.platform.integration;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class IntegrationStatusController {
    private final IntegrationStatusService service;

    public IntegrationStatusController(IntegrationStatusService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/integration-health")
    @PreAuthorize("hasAuthority('inventory.read')")
    public IntegrationStatusService.Status health() {
        return service.status();
    }
}
