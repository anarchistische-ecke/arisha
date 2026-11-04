package ru.vzljot.platform.inventory;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.vzljot.platform.identity.AuthenticatedUser;
import static ru.vzljot.platform.inventory.UuteBaselineModels.*;

@RestController
@RequestMapping("/api/v1/administration/uute-imports")
class UuteBaselineController {
    private final UuteBaselineService service;
    UuteBaselineController(UuteBaselineService service) { this.service = service; }
    @PostMapping("/preview")
    Preview preview(@AuthenticationPrincipal AuthenticatedUser actor, @RequestBody Plan plan) {
        return service.preview(actor, plan);
    }
    @PostMapping
    Receipt apply(@AuthenticationPrincipal AuthenticatedUser actor,
                  @RequestHeader("Idempotency-Key") String key, @RequestBody Apply request) {
        return service.apply(actor, key, request);
    }
}
