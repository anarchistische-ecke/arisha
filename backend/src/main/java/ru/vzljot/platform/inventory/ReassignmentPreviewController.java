package ru.vzljot.platform.inventory;

import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasAuthority('device.reassign')")
class ReassignmentPreviewController {
    private final ReassignmentPreviewService service;

    ReassignmentPreviewController(ReassignmentPreviewService service) {
        this.service = service;
    }

    @PostMapping(path = "/api/v1/devices/{id}/reassignment-preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ReassignmentPreviewService.Preview> preview(@PathVariable UUID id,
            @RequestBody ReassignmentPreviewService.Request request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.preview(id, request));
    }
}
