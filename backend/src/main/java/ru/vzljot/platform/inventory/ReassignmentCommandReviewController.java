package ru.vzljot.platform.inventory;

import java.util.List;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@RequestMapping("/api/v1/administration/reassignment-command-reviews")
@PreAuthorize("hasAuthority('integrations.manage')")
class ReassignmentCommandReviewController {
    private final ReassignmentCommandReviews reviews;

    ReassignmentCommandReviewController(ReassignmentCommandReviews reviews) {
        this.reviews = reviews;
    }

    @GetMapping
    public ResponseEntity<List<ReassignmentCommandReviews.Pending>> pending(@RequestParam(required = false) UUID afterId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.pending(afterId));
    }

    @PostMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ReassignmentCommandReviews.Receipt> resolve(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID id, @RequestBody ReassignmentCommandReviews.Request input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.resolve(actor, id, input));
    }
}
