package ru.vzljot.platform.reporting;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.reporting.ExportModels.*;

@RestController
@RequestMapping("/api/v1")
public class ReadingExportController {
    private final ReadingExportService service;

    public ReadingExportController(ReadingExportService service) { this.service = service; }

    @PostMapping("/devices/{id}/reading-exports")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Job create(@PathVariable UUID id, @Valid @RequestBody Request request,
                      @RequestHeader("Idempotency-Key") String key, @AuthenticationPrincipal AuthenticatedUser user) {
        return service.create(id, request, key, user);
    }

    @GetMapping("/devices/{id}/reading-exports")
    public List<Job> recent(@PathVariable UUID id) { return service.recent(id); }

    @GetMapping("/jobs/{id}")
    public Job get(@PathVariable UUID id) { return service.get(id); }

    @GetMapping("/jobs")
    public JobPage list(@AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue="mine") String scope, @RequestParam(required=false) String state,
            @RequestParam(required=false) String cursor, @RequestParam(defaultValue="25") int limit) {
        return service.list(user, scope, state, cursor, limit);
    }

    @PostMapping("/jobs/{id}/cancel")
    public Job cancel(@PathVariable UUID id, @AuthenticationPrincipal AuthenticatedUser user) { return service.cancel(id, user); }

    @GetMapping("/artifacts/{id}/download")
    public ResponseEntity<InputStreamResource> download(@PathVariable UUID id, @AuthenticationPrincipal AuthenticatedUser user) {
        var download = service.download(id, user);
        var artifact = download.artifact();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(artifact.mediaType()))
                .contentLength(artifact.sizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(artifact.filename()).build().toString())
                .header("X-Artifact-SHA256", artifact.sha256())
                .body(new InputStreamResource(download.input()));
    }
}
