package ru.vzljot.platform.reporting;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@RequestMapping("/api/v1")
public class JobEventsController {
    private final JobEvents events;
    JobEventsController(JobEvents events) { this.events = events; }
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAuthority('readings.read')")
    public ResponseEntity<SseEmitter> events(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(defaultValue="mine") String scope) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").header("X-Accel-Buffering", "no")
                .body(events.subscribe(actor, scope));
    }
}
