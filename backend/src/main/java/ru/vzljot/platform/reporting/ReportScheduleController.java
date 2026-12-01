package ru.vzljot.platform.reporting;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@RequestMapping("/api/v1/report-schedules")
class ReportScheduleController {
    private final ReportScheduleService service;

    ReportScheduleController(ReportScheduleService service) {
        this.service = service;
    }

    @GetMapping
    ResponseEntity<ReportScheduleService.Catalog> list(@AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(actor));
    }

    @PostMapping
    ResponseEntity<ReportScheduleService.View> create(@AuthenticationPrincipal AuthenticatedUser actor,
            @Valid @RequestBody ReportScheduleService.Input input) {
        var schedule = service.create(actor, input);
        return ResponseEntity.created(URI.create("/api/v1/report-schedules/" + schedule.id()))
            .cacheControl(CacheControl.noStore()).body(schedule);
    }

    @GetMapping("/{id}")
    ResponseEntity<ReportScheduleService.View> get(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(actor, id));
    }

    @PutMapping("/{id}")
    ResponseEntity<ReportScheduleService.View> update(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id,
            @Valid @RequestBody Update input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(service.update(actor, id, input.version(), input.schedule()));
    }

    @PostMapping("/{id}/enable")
    ResponseEntity<ReportScheduleService.View> enable(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id,
            @Valid @RequestBody Version input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.toggle(actor, id, input.version(), true));
    }

    @PostMapping("/{id}/disable")
    ResponseEntity<ReportScheduleService.View> disable(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id,
            @Valid @RequestBody Version input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.toggle(actor, id, input.version(), false));
    }

    record Update(@NotNull @Min(1) Integer version, @Valid @NotNull ReportScheduleService.Input schedule) {}
    record Version(@NotNull @Min(1) Integer version) {}
}
