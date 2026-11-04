package ru.vzljot.platform.operations;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class OperationalProfileModels {
    private OperationalProfileModels() {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Profile(UUID uuteId,int version,boolean initialized,boolean editable,
        Map<String,JsonNode> fields,String applicationDateComparison,UUID updatedBy,Instant updatedAt) {}
    public record Edit(Integer expectedVersion,Map<String,JsonNode> changes,String reason) {
        @Override public String toString() {return "Edit[operational values redacted]";}
    }
    public record DictionaryEntry(String dictionary,String code,String label,boolean active,int version,Instant updatedAt) {}
    public record DictionaryEdit(Integer expectedVersion,String label,Boolean active,String reason) {}
    public record Dictionaries(List<DictionaryEntry> items) {}
}
