package ru.vzljot.platform.inventory;

import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@Profile("production")
@ConditionalOnProperty(name="app.inventory.production.enabled",havingValue="true")
@RequestMapping("/api/v1/administration/inventory/{installation}")
@PreAuthorize("hasAuthority('integrations.manage')")
class InventoryProductionController {
    private final InventoryProductionOwnership ownership;private final InventoryProductionRefresh refresh;
    InventoryProductionController(InventoryProductionOwnership ownership,InventoryProductionRefresh refresh) {this.ownership=ownership;this.refresh=refresh;}
    public record Control(@NotNull @Min(0) Long expectedEpoch,@NotBlank @Pattern(regexp="[a-f0-9]{64}") String expectedPolicyHash,
            @NotBlank @Size(max=200) String reauthenticationProof,@NotBlank @Size(max=500) String reason) {
        @Override public String toString() {return "InventoryControl[proof redacted]";}
    }
    public record Refresh(@NotNull @Min(0) Long expectedEpoch,@NotBlank @Size(max=200) String reauthenticationProof,@NotBlank @Size(max=500) String reason) {
        @Override public String toString() {return "InventoryRefresh[proof redacted]";}
    }
    public record Transition(long ownerEpoch) {}
    @GetMapping InventoryProductionRefresh.View status(@PathVariable UUID installation) {return refresh.status(installation);}
    @PostMapping("/handoff") Transition handoff(@PathVariable UUID installation,@Valid @RequestBody Control input,Authentication actor) {
        return new Transition(ownership.handoff((AuthenticatedUser)actor.getPrincipal(),installation,input.expectedEpoch(),input.expectedPolicyHash(),input.reauthenticationProof(),input.reason()));
    }
    @PostMapping("/pause") Transition pause(@PathVariable UUID installation,@Valid @RequestBody Control input,Authentication actor) {
        return new Transition(ownership.pause((AuthenticatedUser)actor.getPrincipal(),installation,input.expectedEpoch(),input.expectedPolicyHash(),input.reauthenticationProof(),input.reason()));
    }
    @PostMapping("/resume") Transition resume(@PathVariable UUID installation,@Valid @RequestBody Control input,Authentication actor) {
        return new Transition(ownership.resume((AuthenticatedUser)actor.getPrincipal(),installation,input.expectedEpoch(),input.expectedPolicyHash(),input.reauthenticationProof(),input.reason()));
    }
    @PostMapping("/refresh") InventorySnapshotPublisher.Result refresh(@PathVariable UUID installation,@Valid @RequestBody Refresh input,Authentication actor) {
        return refresh.refresh((AuthenticatedUser)actor.getPrincipal(),installation,input.expectedEpoch(),input.reauthenticationProof(),input.reason());
    }
}
