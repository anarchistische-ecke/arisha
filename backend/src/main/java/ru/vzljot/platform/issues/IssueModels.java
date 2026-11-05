package ru.vzljot.platform.issues;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.*;
import tools.jackson.databind.JsonNode;

public final class IssueModels {
    private IssueModels() {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Issue(UUID id,long number,UUID uuteId,UUID deviceId,String state,UUID assigneeId,String assigneeName,
        Map<String,JsonNode> fields,int version,Instant detectedAt,Instant resolvedAt,String origin,
        UUID createdBy,UUID updatedBy,Instant createdAt,Instant updatedAt,List<String> allowedTransitions) {}
    public record Create(UUID uuteId,UUID deviceId,UUID assigneeId,Instant detectedAt,Map<String,JsonNode> fields,String reason) {
        @Override public String toString() {return "Create[issue content redacted]";}
    }
    public record Edit(Integer expectedVersion,Map<String,JsonNode> changes,Boolean changeAssignee,UUID assigneeId,String reason) {
        @Override public String toString() {return "Edit[issue content redacted]";}
    }
    public record Transition(Integer expectedVersion,String state,String reason,String resolutionSummary,String verificationResult) {
        @Override public String toString() {return "Transition[issue content redacted]";}
    }
    public record CommentRequest(Integer expectedVersion,String body,Boolean workLog) {
        @Override public String toString() {return "CommentRequest[content redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Comment(UUID id,UUID issueId,UUID authorUserId,String body,boolean workLog,String source,Instant createdAt,Integer issueVersion) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Summary(UUID id,long number,UUID uuteId,UUID deviceId,String address,String nodeName,String schemeName,
        String deviceName,String deviceSerial,String description,String state,String priority,String categoryCode,String categoryLabel,
        UUID assigneeId,String assigneeName,String dueDate,boolean overdue,int version,Instant createdAt) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Page<T>(List<T> items,String nextCursor,long totalEstimate) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CommentEntry(Comment comment,String authorName) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record TransitionEntry(UUID id,String fromState,String toState,UUID actorUserId,String actorName,String source,
        String reason,String resolutionSummary,String verificationResult,Instant createdAt) {}
    public record Assignee(UUID id,String username,String displayName,boolean assignable) {}
    public record Assignees(List<Assignee> items,boolean hasMore) {}
}
