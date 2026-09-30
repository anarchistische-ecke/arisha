package ru.vzljot.platform.history;

import java.time.Instant;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@RequestMapping("/api/v1/history")
class HistoryController {
    private final HistoryService service;
    HistoryController(HistoryService service) { this.service = service; }

    @GetMapping
    HistoryService.Page list(@AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required=false) String entityType, @RequestParam(required=false) UUID entityId,
            @RequestParam(required=false) String source, @RequestParam(required=false) String eventType,
            @RequestParam(required=false) String actor, @RequestParam(required=false) String precision,
            @RequestParam(required=false) Instant from, @RequestParam(required=false) Instant to,
            @RequestParam(required=false) String changedField, @RequestParam(required=false) String cursor,
            @RequestParam(defaultValue="50") int limit) {
        return service.list(user == null ? null : user.userId(),
                new HistoryService.Filter(entityType, entityId, source, eventType, actor, precision, from, to, changedField), cursor, limit);
    }
}
