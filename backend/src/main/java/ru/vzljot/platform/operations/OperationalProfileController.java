package ru.vzljot.platform.operations;

import static ru.vzljot.platform.operations.OperationalProfileModels.*;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@RequestMapping("/api/v1")
class OperationalProfileController {
    private final OperationalProfileService profiles;
    private final OperationalDictionaryService dictionaries;
    OperationalProfileController(OperationalProfileService profiles,OperationalDictionaryService dictionaries) {this.profiles=profiles;this.dictionaries=dictionaries;}
    @GetMapping("/uutes/{id}/operational-profile") Profile get(@PathVariable UUID id) {return profiles.get(id);}
    @PatchMapping("/uutes/{id}/operational-profile") Profile edit(@PathVariable UUID id,@AuthenticationPrincipal AuthenticatedUser actor,
        @RequestHeader("Idempotency-Key") String key,@RequestBody Edit request) {return profiles.edit(actor,id,key,request);}
    @GetMapping("/operational-dictionaries") Dictionaries list() {return dictionaries.list();}
    @PutMapping("/operational-dictionaries/{dictionary}/{code}") DictionaryEntry dictionary(@PathVariable String dictionary,@PathVariable String code,
        @AuthenticationPrincipal AuthenticatedUser actor,@RequestBody DictionaryEdit request) {return dictionaries.save(actor,dictionary,code,request);}
}
