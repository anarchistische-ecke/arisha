package ru.vzljot.platform.inventory;

import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.vzljot.platform.identity.AuthenticatedUser;
import static ru.vzljot.platform.inventory.InventoryExportModels.*;

@RestController
@RequestMapping("/api/v1")
class InventoryExportController {
    final InventoryExportService exports;InventoryExportController(InventoryExportService exports){this.exports=exports;}
    @PostMapping("/inventory-export-jobs") @ResponseStatus(HttpStatus.ACCEPTED)
    Job create(@Valid @RequestBody Request input,@RequestHeader("Idempotency-Key") String key,@AuthenticationPrincipal AuthenticatedUser actor){return exports.create(input,key,actor);}
    @GetMapping("/inventory-export-jobs")
    Page list(@AuthenticationPrincipal AuthenticatedUser actor,@RequestParam(defaultValue="mine") String scope,
        @RequestParam(required=false) String state,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="25") int limit){return exports.list(actor,scope,state,cursor,limit);}
    @GetMapping("/inventory-export-jobs/{id}") Job get(@PathVariable UUID id,@AuthenticationPrincipal AuthenticatedUser actor){return exports.get(id,actor);}
    @PostMapping("/inventory-export-jobs/{id}/cancel") Job cancel(@PathVariable UUID id,@AuthenticationPrincipal AuthenticatedUser actor){return exports.cancel(id,actor);}
    @PostMapping("/inventory-export-jobs/{id}/retry") @ResponseStatus(HttpStatus.ACCEPTED)
    Job retry(@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@AuthenticationPrincipal AuthenticatedUser actor){return exports.retry(id,key,actor);}
    @GetMapping("/inventory-export-artifacts/{id}/download")
    ResponseEntity<InputStreamResource> download(@PathVariable UUID id,@AuthenticationPrincipal AuthenticatedUser actor){
        var download=exports.download(id,actor);var artifact=download.artifact();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(artifact.mediaType())).contentLength(artifact.sizeBytes())
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(artifact.filename()).build().toString())
            .header(HttpHeaders.CACHE_CONTROL,"no-store").header("X-Artifact-SHA256",artifact.sha256()).body(new InputStreamResource(download.input()));
    }
}
