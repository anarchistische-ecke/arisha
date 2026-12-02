package ru.vzljot.platform.inventory;

import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@PreAuthorize("hasAuthority('device.reassign')")
class ReassignmentPreviewController {
    private final ReassignmentPreviewService service;
    private final ReassignmentCommands commands;

    ReassignmentPreviewController(ReassignmentPreviewService service, ReassignmentCommands commands) {
        this.service = service;
        this.commands = commands;
    }

    @PostMapping(path = "/api/v1/devices/{id}/reassignment-preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ReassignmentPreviewService.Preview> preview(@PathVariable UUID id,
            @RequestBody ReassignmentPreviewService.Request request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.preview(id, request));
    }

    @PostMapping(path = "/api/v1/devices/{id}/reassignment-confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ReassignmentCommands.Receipt> confirm(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") String key, @RequestBody ReassignmentCommands.Request request) {
        var receipt = commands.confirm(actor, id, key, request);
        return ResponseEntity.created(URI.create("/api/v1/devices/" + id + "/reassignment-commands/" + receipt.id()))
            .cacheControl(CacheControl.noStore()).body(receipt);
    }

    @GetMapping("/api/v1/devices/{id}/reassignment-commands")
    ResponseEntity<ReassignmentCommands.Recent> recent(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(commands.recent(actor, id));
    }

    @GetMapping("/api/v1/devices/{id}/reassignment-commands/{receipt}")
    ResponseEntity<ReassignmentCommands.Receipt> receipt(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID id, @PathVariable UUID receipt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(commands.get(actor, id, receipt));
    }
}
