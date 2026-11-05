package ru.vzljot.platform.issues;

import static ru.vzljot.platform.issues.IssueModels.*;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.vzljot.platform.history.HistoryService;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@RequestMapping("/api/v1/issues")
class IssueController {
    private final IssueService issues;
    private final IssueReadService read;
    private final HistoryService history;
    private final IssueRollupService rollups;
    IssueController(IssueService issues,IssueReadService read,HistoryService history,IssueRollupService rollups) {this.issues=issues;this.read=read;this.history=history;this.rollups=rollups;}
    @GetMapping Page<Summary> list(@RequestParam(required=false) String q,@RequestParam(required=false) UUID uuteId,
        @RequestParam(required=false) UUID deviceId,@RequestParam(required=false) UUID assigneeId,@RequestParam(required=false) String priority,
        @RequestParam(required=false) String state,@RequestParam(required=false) String category,@RequestParam(required=false) String zhes,
        @RequestParam(required=false) String rso,@RequestParam(required=false) String dueFrom,@RequestParam(required=false) String dueTo,
        @RequestParam(required=false) String due,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="50") int limit) {
        return read.list(new IssueReadService.Filter(q,uuteId,deviceId,assigneeId,priority,state,category,zhes,rso,dueFrom,dueTo,due),cursor,limit);
    }
    @GetMapping("/rollups") IssueRollupService.Batch rollups(@RequestParam String entityType,@RequestParam java.util.List<UUID> ids) {return rollups.get(entityType,ids);}
    @GetMapping("/assignees") Assignees assignees(@RequestParam(required=false) String q) {return read.assignees(q);}
    @GetMapping("/{id}") Issue get(@PathVariable UUID id) {return issues.get(id);}
    @PostMapping Issue create(@AuthenticationPrincipal AuthenticatedUser actor,@RequestHeader("Idempotency-Key") String key,@RequestBody Create request) {return issues.create(actor,key,request);}
    @PatchMapping("/{id}") Issue edit(@PathVariable UUID id,@AuthenticationPrincipal AuthenticatedUser actor,@RequestHeader("Idempotency-Key") String key,@RequestBody Edit request) {return issues.edit(actor,id,key,request);}
    @PostMapping("/{id}/transitions") Issue transition(@PathVariable UUID id,@AuthenticationPrincipal AuthenticatedUser actor,@RequestHeader("Idempotency-Key") String key,@RequestBody Transition request) {return issues.transition(actor,id,key,request);}
    @GetMapping("/{id}/transitions") Page<TransitionEntry> transitions(@PathVariable UUID id,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="25") int limit) {return read.transitions(id,cursor,limit);}
    @PostMapping("/{id}/comments") Comment comment(@PathVariable UUID id,@AuthenticationPrincipal AuthenticatedUser actor,@RequestHeader("Idempotency-Key") String key,@RequestBody CommentRequest request) {return issues.comment(actor,id,key,request);}
    @GetMapping("/{id}/comments") Page<CommentEntry> comments(@PathVariable UUID id,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="25") int limit) {return read.comments(id,cursor,limit);}
    @GetMapping("/{id}/history") HistoryService.Page history(@PathVariable UUID id,@AuthenticationPrincipal AuthenticatedUser actor,
        @RequestParam(required=false) String cursor,@RequestParam(defaultValue="25") int limit) {
        issues.get(id);return history.list(actor.userId(),new HistoryService.Filter("ISSUE",id,null,null,null,null,null,null,null),cursor,limit);
    }
}
