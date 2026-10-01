package ru.vzljot.platform.identity;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/administration/users")
@PreAuthorize("hasAuthority('users.manage')")
class UserAdministrationController {
    private final UserAdministrationService service;
    UserAdministrationController(UserAdministrationService service){this.service=service;}
    @GetMapping UserAdministrationService.Page list(@AuthenticationPrincipal AuthenticatedUser actor,
        @RequestParam(required=false)String q,@RequestParam(required=false)String cursor,@RequestParam(defaultValue="25")int limit){return service.list(actor,q,cursor,limit);}
    @GetMapping("/{id}") UserAdministrationService.Account get(@AuthenticationPrincipal AuthenticatedUser actor,@PathVariable UUID id){return service.get(actor,id);}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) UserAdministrationService.Account create(@AuthenticationPrincipal AuthenticatedUser actor,@RequestBody UserAdministrationService.Create input){return service.create(actor,input);}
    @PutMapping("/{id}") UserAdministrationService.Account update(@AuthenticationPrincipal AuthenticatedUser actor,@PathVariable UUID id,@RequestBody UserAdministrationService.Update input){return service.update(actor,id,input);}
    @PostMapping("/{id}/reset-password") UserAdministrationService.Account reset(@AuthenticationPrincipal AuthenticatedUser actor,@PathVariable UUID id,@RequestBody UserAdministrationService.Reset input){return service.reset(actor,id,input);}
    @PostMapping("/{id}/revoke-sessions") UserAdministrationService.Account revoke(@AuthenticationPrincipal AuthenticatedUser actor,@PathVariable UUID id,@RequestBody UserAdministrationService.Revoke input){return service.revoke(actor,id,input);}
    @GetMapping("/{id}/audit") UserAdministrationService.AuditPage audit(@AuthenticationPrincipal AuthenticatedUser actor,@PathVariable UUID id,@RequestParam(required=false)String cursor,@RequestParam(defaultValue="25")int limit){return service.audit(actor,id,cursor,limit);}
}
