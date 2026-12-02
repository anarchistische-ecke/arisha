package ru.vzljot.platform.inventory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.history.HistoryWriter;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.CommandPlan;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
class ReassignmentCommandEvidence {
    private final ObjectMapper json;
    private final HistoryWriter history;
    private final ReassignmentPublications publications;

    ReassignmentCommandEvidence(ObjectMapper json, HistoryWriter history, ReassignmentPublications publications) {
        this.json = json;
        this.history = history;
        this.publications = publications;
    }

    CommandPlan plan(Claim claim) {
        if (!claim.planHash().equals(Sha256.hex(claim.planJson()))) return null;
        try {
            var plan = json.readValue(claim.planJson(), CommandPlan.class);
            return plan != null && plan.version() == 1 && claim.device().equals(plan.deviceId())
                && plan.installationId() != null && plan.currentLinks() != null ? plan : null;
        } catch (JacksonException invalid) {
            return null;
        }
    }

    boolean matchesContract(ReassignmentWriteGateway gateway, CommandPlan plan, Claim claim) {
        try {
            return ReassignmentWritePolicy.contract(gateway, plan.installationId()).filter(claim.contractHash()::equals).isPresent();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static boolean digestValid(String hash) {
        return hash != null && hash.matches("[0-9a-f]{64}");
    }

    static boolean readbackMatches(CommandPlan plan, List<ExpectedLink> links) {
        if (links == null || links.size() != 1) return false;
        var link = links.getFirst();
        if (link == null || link.sourceLinkId() <= 0 || link.sourceNodeId() != plan.sourceDestinationNodeId()) return false;
        return plan.currentLinks().stream().filter(current -> current.sourceNodeId() == plan.sourceDestinationNodeId())
            .findFirst().map(link::equals)
            .orElseGet(() -> plan.currentLinks().stream().noneMatch(current -> current.sourceLinkId() == link.sourceLinkId()));
    }

    UUID audit(Claim claim, CommandPlan plan, List<ExpectedLink> links, Instant now, String hash, UUID reviewer) {
        var metadata = new LinkedHashMap<String, Object>();
        metadata.put("commandId", claim.id());
        metadata.put("destinationId", plan.destinationId());
        metadata.put("effectiveAt", plan.effectiveAt());
        metadata.put("reason", plan.reason());
        metadata.put("sourceEvidenceSha256", hash);
        if (reviewer != null) metadata.put("reviewerId", reviewer);

        var event = history.record(new HistoryWriter.Change("DEVICE", claim.device(), "DEVICE_REASSIGNED",
            "APPLICATION", claim.owner(), now, reviewer == null ? "EXACT" : "OBSERVATION_ONLY",
            reviewer == null ? null : claim.startedAt(), now, attachmentState(plan.currentLinks()), attachmentState(links), metadata,
            Map.of("commandId", claim.id())));
        publications.enqueue(claim.id(), event, plan, links.getFirst(), now);
        return event;
    }

    private static Map<String, ?> attachmentState(List<ExpectedLink> links) {
        return Map.of("attachments", links.stream().map(link -> Map.of("externalAttachmentId", link.sourceLinkId(),
            "externalNodeId", link.sourceNodeId())).toList());
    }

    static Claim mapClaim(ResultSet rs, int row) throws SQLException {
        return new Claim(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class),
            rs.getObject("device_id", UUID.class), rs.getObject("attempt_id", UUID.class), rs.getString("plan_json"),
            rs.getString("plan_sha256"), rs.getString("contract_sha256"), rs.getTimestamp("started_at").toInstant(),
            rs.getTimestamp("lease_until").toInstant());
    }

    record Claim(UUID id, UUID owner, UUID device, UUID attempt, String planJson, String planHash,
                 String contractHash, Instant startedAt, Instant deadline) {}
}
