package ru.vzljot.platform.reporting;

import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@RequestMapping("/api/v1/report-runs")
class ReportRunController {
    private final ReportRunService service;
    private final ArtifactStorage storage;

    ReportRunController(ReportRunService service, ArtifactStorage storage) {
        this.service = service;
        this.storage = storage;
    }

    @PostMapping
    ResponseEntity<ReportRunRepository.View> create(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestHeader("Idempotency-Key") String key, @RequestBody ReportRunService.Request input) {
        var run = service.create(actor, key, input);
        return ResponseEntity.accepted().location(URI.create("/api/v1/report-runs/" + run.id()))
            .cacheControl(CacheControl.noStore()).body(run);
    }

    @GetMapping
    ResponseEntity<List<ReportRunRepository.View>> recent(@AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.recent(actor));
    }

    @GetMapping("/jobs")
    ResponseEntity<ReportRunService.JobPage> jobs(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(defaultValue = "mine") String scope, @RequestParam(required = false) String state,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "25") int limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(actor, scope, state, cursor, limit));
    }

    @GetMapping("/availability")
    ResponseEntity<ReportRunService.Availability> availability() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.availability());
    }

    @GetMapping("/{id}")
    ResponseEntity<ReportRunRepository.View> get(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(actor, id));
    }

    @PostMapping("/{id}/cancel")
    ResponseEntity<ReportRunRepository.View> cancel(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.cancel(actor, id));
    }

    @GetMapping("/{id}/manifest")
    ResponseEntity<byte[]> manifest(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id) {
        var manifest = service.manifest(actor, id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
            .header("X-Artifact-SHA256", manifest.sha256()).body(manifest.content());
    }

    @GetMapping("/{id}/items/{selectionId}/download")
    ResponseEntity<byte[]> item(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id,
            @PathVariable int selectionId) {
        var item = service.item(actor, id, selectionId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType("text/plain;charset=UTF-8"))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("tgk01-" + selectionId + ".txt").build().toString())
            .header("X-Artifact-SHA256", item.sha256()).body(item.content());
    }

    @GetMapping("/{id}/download")
    ResponseEntity<InputStreamResource> download(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id) {
        var artifact = service.artifact(actor, id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(MediaType.parseMediaType(artifact.mediaType())).contentLength(artifact.sizeBytes())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(artifact.filename()).build().toString())
            .header("X-Artifact-SHA256", artifact.sha256()).body(new InputStreamResource(storage.verifiedStream(artifact)));
    }
}
