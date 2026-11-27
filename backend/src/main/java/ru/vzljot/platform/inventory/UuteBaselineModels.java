package ru.vzljot.platform.inventory;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Private administrator input; workbook coordinates are provenance, never entity IDs. */
public final class UuteBaselineModels {
    private UuteBaselineModels() {}
    public static final String MAPPING = "uute-sheet-baseline-v1";
    public static final String GOOGLE_2026_11_MAPPING = "uute-sheet-google-2026-11-v2";
    public static final String SHEET = "Текущее состояние УУТЭ";
    public record Evidence(String mappingVersion, String sheet, String workbookSha256,
        String fieldMapSha256, String originalPacketSha256, String decisionsSha256,
        String currentPacketSha256, String revalidationSha256) {}
    public record Inventory(Long generation, Long ownerEpoch, String contentHash, String schemaFingerprint) {}
    public record Binding(String kind, Integer nodeId, Integer schemeId, Integer deviceId, Integer attachmentId) {}
    public record Decision(String reviewer, Instant decidedAt, String reason, String originalRowEvidenceSha256) {}
    public record Cell(String type, JsonNode raw, JsonNode cached) {}
    public record AddressIdentity(Integer id,String name,Integer parentId) {}
    public record DeviceIdentity(String name,String serial,Integer typeId,String typeName) {}
    public record SchemeIdentity(String name,Integer definitionId,LocalDateTime start) {}
    public record ReviewedIdentity(String nodeName,List<AddressIdentity> addresses,DeviceIdentity device,SchemeIdentity scheme) {}
    public record Entry(Integer sourceRow, String rowEvidenceSha256, Binding binding,
        Decision approval, Map<String,Cell> cells,ReviewedIdentity reviewedIdentity) {}
    public record Plan(UUID installationId, Evidence evidence, Inventory inventory, List<Entry> entries) {
        @Override public String toString() { return "Plan[private source evidence]"; }
    }
    public record Apply(Plan plan, String previewSha256, String reauthenticationProof) {
        @Override public String toString() { return "Apply[private evidence and proof redacted]"; }
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Row(Integer sourceRow, UUID bindingId, String state, List<String> reasons) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Preview(String planSha256, String previewSha256, int totalRows, int readyRows,
        boolean canApply, List<String> blockers, List<Row> rows) {}
    public record Receipt(UUID id, UUID installationId, String planSha256, int importedRows, Instant createdAt) {}
}
