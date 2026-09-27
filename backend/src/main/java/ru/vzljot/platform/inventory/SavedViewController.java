package ru.vzljot.platform.inventory;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@RequestMapping("/api/v1/saved-views")
@org.springframework.security.access.prepost.PreAuthorize("hasAuthority('inventory.read')")
class SavedViewController {
    private final SavedViewService service;
    SavedViewController(SavedViewService service) { this.service = service; }

    @GetMapping
    List<SavedViewService.View> list(@AuthenticationPrincipal AuthenticatedUser user, @RequestParam String resourceType) {
        return service.list(user.userId(), resourceType);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    SavedViewService.View create(@AuthenticationPrincipal AuthenticatedUser user, @RequestBody SavedViewService.Request request) {
        return service.save(user.userId(), null, request);
    }

    @PutMapping("/{id}")
    SavedViewService.View update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                               @RequestBody SavedViewService.Request request) {
        return service.save(user.userId(), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id, @RequestParam int version) {
        service.delete(user.userId(), id, version);
    }
}
