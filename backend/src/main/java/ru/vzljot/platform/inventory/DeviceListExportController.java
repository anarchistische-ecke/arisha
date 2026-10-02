package ru.vzljot.platform.inventory;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.identity.AuthenticatedUser;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/devices")
class DeviceListExportController {
    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final DeviceListExportService service;

    DeviceListExportController(DeviceListExportService service) { this.service = service; }

    @GetMapping("/export.xlsx")
    @PreAuthorize("hasAuthority('inventory.read')")
    ResponseEntity<byte[]> export(@RequestParam(required = false) String q,
                                  @RequestParam(required = false) String type,
                                  @RequestParam(required = false) Boolean attached,
                                  @RequestParam(required = false) String attachmentState,
                                  @RequestParam(required = false) String sort,
                                  @RequestParam(required = false) String direction,
                                  @RequestParam(required = false) String verificationFrom,
                                  @RequestParam(required = false) String verificationTo,
                                  @RequestParam(required = false) String verificationState,
                                  @AuthenticationPrincipal AuthenticatedUser actor) {
        return response(service.create(q, type, attached, attachmentState, sort, direction, actor,verificationFrom,verificationTo,verificationState));
    }

    record SelectedRequest(List<UUID> deviceIds) {}

    @PostMapping("/export.xlsx")
    @PreAuthorize("hasAuthority('inventory.read')")
    ResponseEntity<byte[]> exportSelected(@RequestBody SelectedRequest request,
                                          @AuthenticationPrincipal AuthenticatedUser actor) {
        return response(service.createSelected(request.deviceIds(), actor));
    }

    private ResponseEntity<byte[]> response(DeviceListExportService.Export result) {
        return ResponseEntity.ok().contentType(XLSX)
                .contentLength(result.content().length)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(result.filename()).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-SHA256", result.sha256())
                .body(result.content());
    }
}
