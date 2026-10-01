package ru.vzljot.platform.inventory;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InventorySearchController {
    private final InventorySearchService service;
    InventorySearchController(InventorySearchService service) { this.service = service; }

    @GetMapping("/api/v1/search")
    @PreAuthorize("hasAuthority('inventory.read')")
    InventorySearchService.Results search(@RequestParam String q, @RequestParam(defaultValue="5") int limit) {
        return service.search(q, limit);
    }
}
