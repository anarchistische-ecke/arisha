package ru.vzljot.platform.inventory;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import tools.jackson.databind.ObjectMapper;

@Service
class ReassignmentPreviewService {
    private static final int MAX_ROWS = 500;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshots;
    private final ObjectProvider<ReassignmentDependencySource> sources;
    private final ReassignmentWritePolicy writes;
    private final ObjectMapper json;

    ReassignmentPreviewService(JdbcTemplate jdbc, PlatformTransactionManager transactions,
            ObjectProvider<ReassignmentDependencySource> sources, ReassignmentWritePolicy writes, ObjectMapper json) {
        this.jdbc = jdbc;
        this.sources = sources;
        this.writes = writes;
        this.json = json;
        snapshots = new TransactionTemplate(transactions);
        snapshots.setReadOnly(true);
        snapshots.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @PreAuthorize("hasAuthority('device.reassign')")
    public Preview preview(UUID deviceId, Request request) {
        validate(request);
        return prepare(deviceId, request).preview();
    }

    static void validate(Request request) {
        if (request == null || request.destinationId() == null || request.effectiveAt() == null
                || request.reason() == null || request.reason().isBlank() || request.reason().length() > 500
                || request.reason().chars().anyMatch(Character::isISOControl)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REASSIGNMENT_INPUT_INVALID",
                "Выберите УУТЭ, время и причину переназначения.");
        }
    }

    Prepared prepare(UUID deviceId, Request request) {
        var saved = local(deviceId, request);
        var inspected = inspectSource(saved);
        String contract = inspected.state() == ReassignmentPreviewRules.State.SOURCE_DEPENDENCIES_CHECKED
            ? writes.contract(saved.plan().installationId()).orElse(null) : null;
        return new Prepared(inspected.withConfirmation(contract == null ? null : saved.planSha256()),
            saved.plan(), contract);
    }

    Snapshot local(UUID deviceId, Request request) {
        return snapshots.execute(status -> snapshot(deviceId, request));
    }

    private Snapshot snapshot(UUID deviceId, Request request) {
        var device = jdbc.query("""
            SELECT installation_id,external_device_id,observed_at FROM vz_device_ref
            WHERE id=? AND active
            """, (rs, row) -> new Device(rs.getObject("installation_id", UUID.class),
                rs.getInt("external_device_id"), rs.getTimestamp("observed_at").toInstant()), deviceId)
            .stream().findFirst().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                "DEVICE_NOT_FOUND", "Действующий прибор не найден."));

        var destination = jdbc.query("""
            SELECT b.id,b.version,n.id AS node_id,n.external_node_id,n.name,a.canonical_full_path
            FROM uute_binding b JOIN vz_node_ref n ON n.id=b.node_id
            LEFT JOIN vz_address_ref a ON a.id=n.address_id
            LEFT JOIN vz_measure_scheme_ref s ON s.id=b.measure_scheme_id
            WHERE b.id=? AND b.active AND b.review_state='REVIEWED' AND b.reviewed_at IS NOT NULL
              AND n.active AND n.installation_id=?
              AND (b.measure_scheme_id IS NULL OR (s.active AND s.node_id=n.id
                    AND s.installation_id=n.installation_id))
            """, (rs, row) -> new DestinationBinding(new Destination(rs.getObject("id", UUID.class),
                rs.getObject("node_id", UUID.class), rs.getInt("external_node_id"), rs.getString("name"),
                rs.getString("canonical_full_path")), rs.getInt("version")),
            request.destinationId(), device.installationId()).stream().findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "REASSIGNMENT_DESTINATION_UNAVAILABLE",
                "Выберите проверенное действующее УУТЭ из той же установки Взлёт."));

        var crossInstallation = Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM vz_node_equip_ref l JOIN vz_node_ref n ON n.id=l.node_id
                WHERE l.device_id=? AND l.active AND (l.installation_id<>? OR n.installation_id<>?))
            """, Boolean.class, deviceId, device.installationId(), device.installationId()));
        if (crossInstallation) throw inconsistentSnapshot();

        var current = bounded(jdbc.query("""
            SELECT l.id,l.external_node_equip_id,n.id AS node_id,n.external_node_id,n.name,a.canonical_full_path
            FROM vz_node_equip_ref l JOIN vz_node_ref n ON n.id=l.node_id
            LEFT JOIN vz_address_ref a ON a.id=n.address_id
            WHERE l.device_id=? AND l.active ORDER BY l.external_node_equip_id,l.id LIMIT ?
            """, (rs, row) -> new Link(rs.getObject("id", UUID.class), rs.getInt("external_node_equip_id"),
                rs.getObject("node_id", UUID.class), rs.getInt("external_node_id"), rs.getString("name"),
                rs.getString("canonical_full_path")), deviceId, MAX_ROWS + 1));

        var schemes = bounded(jdbc.query("""
            SELECT l.id AS link_id,l.node_id AS link_node_id,
                s.id AS scheme_id,s.external_measure_scheme_id,s.node_id AS scheme_node_id,s.name
            FROM vz_node_equip_ref l JOIN vz_measure_scheme_ref s
                ON s.installation_id=l.installation_id AND s.external_node_equip_id=l.external_node_equip_id
            WHERE l.device_id=? AND l.active AND s.active
            ORDER BY s.external_measure_scheme_id,s.id LIMIT ?
            """, (rs, row) -> new SchemeReference(rs.getObject("link_id", UUID.class),
                rs.getObject("link_node_id", UUID.class), rs.getObject("scheme_id", UUID.class),
                rs.getInt("external_measure_scheme_id"), rs.getObject("scheme_node_id", UUID.class), rs.getString("name")),
            deviceId, MAX_ROWS + 1));

        ReassignmentPreviewRules.Result plan;
        try {
            plan = ReassignmentPreviewRules.evaluate(destination.target().nodeId(), current, schemes);
        } catch (IllegalArgumentException inconsistent) {
            throw inconsistentSnapshot();
        }
        var preview = new Preview(deviceId, device.sourceId(), device.observedAt(), destination.target(), request.effectiveAt(),
            request.reason().strip(), current, plan.retained(), plan.retained() == null, plan.removals(), plan.blockers(),
            plan.state(), ParameterEvidence.NOT_IN_SNAPSHOT, null, List.of(), List.of(), false, null);
        var command = new CommandPlan(1, device.installationId(), deviceId, device.sourceId(), device.observedAt(),
            destination.target().id(), destination.version(), destination.target().nodeId(), destination.target().externalNodeId(),
            request.effectiveAt(), request.reason().strip(),
            current.stream().map(link -> new ExpectedLink(link.externalLinkId(), link.externalNodeId())).toList());
        return new Snapshot(preview, command, Sha256.hex(json.writeValueAsString(command)));
    }

    private Preview inspectSource(Snapshot snapshot) {
        var preview = snapshot.preview();
        if (preview.state() != ReassignmentPreviewRules.State.SOURCE_REVIEW_REQUIRED) return preview;
        var source = sources.getIfUnique();
        if (source == null) return preview;
        ReassignmentDependencySource.Evidence result;
        try {
            result = source.inspect(snapshot.plan().installationId(), preview.externalDeviceId(), preview.destination().externalNodeId());
        } catch (ApiException unavailable) {
            return preview.withSource(preview.state(), ParameterEvidence.SOURCE_UNAVAILABLE, null, List.of(), List.of());
        }
        Map<Integer, ReassignmentDependencySource.Link> byId = result.links().stream()
            .collect(Collectors.toMap(ReassignmentDependencySource.Link::attachmentId, Function.identity()));
        if (!result.targetExists() || byId.size() != preview.currentAttachments().size()
                || preview.currentAttachments().stream().anyMatch(link -> {
                    var observed = byId.get(link.externalLinkId());
                    return observed == null || observed.nodeId() != link.externalNodeId();
                })) {
            return preview.withSource(ReassignmentPreviewRules.State.SOURCE_CHANGED, ParameterEvidence.SOURCE_MISMATCH,
                result.checkedAt(), List.of(), List.of());
        }
        var schemes = preview.removedAttachments().stream().filter(link -> byId.get(link.externalLinkId()).schemeReference()).toList();
        var parameters = preview.removedAttachments().stream().filter(link -> byId.get(link.externalLinkId()).parameterReference()).toList();
        var state = ReassignmentPreviewRules.State.SOURCE_DEPENDENCIES_CHECKED;
        if (result.links().stream().anyMatch(ReassignmentDependencySource.Link::inconsistentSchemeNode)) {
            state = ReassignmentPreviewRules.State.SOURCE_INCONSISTENT;
        } else if (!schemes.isEmpty()) {
            state = ReassignmentPreviewRules.State.BLOCKED_BY_SCHEME;
        } else if (!parameters.isEmpty()) {
            state = ReassignmentPreviewRules.State.BLOCKED_BY_PARAMETER;
        }
        return preview.withSource(state, ParameterEvidence.SOURCE_VERIFIED, result.checkedAt(), schemes, parameters);
    }

    private static ApiException inconsistentSnapshot() {
        return new ApiException(HttpStatus.CONFLICT, "REASSIGNMENT_SNAPSHOT_INCONSISTENT",
            "Снимок содержит несовместимые привязки. Обновите реестр.");
    }

    private static <T> List<T> bounded(List<T> evidence) {
        if (evidence.size() > MAX_ROWS) throw new ApiException(HttpStatus.CONFLICT, "REASSIGNMENT_PREVIEW_LIMIT",
            "Слишком много связанных записей для предварительного просмотра.");
        return List.copyOf(evidence);
    }

    record Request(UUID destinationId, Instant effectiveAt, String reason) {}
    record Snapshot(Preview preview, CommandPlan plan, String planSha256) {}
    record Prepared(Preview preview, CommandPlan plan, String contractSha256) {}
    record ExpectedLink(int sourceLinkId, int sourceNodeId) {}
    record CommandPlan(int version, UUID installationId, UUID deviceId, int sourceDeviceId, Instant deviceObservedAt,
                       UUID destinationId, int destinationVersion, UUID destinationNodeId, int sourceDestinationNodeId,
                       Instant effectiveAt, String reason, List<ExpectedLink> currentLinks) {}
    private record DestinationBinding(Destination target, int version) {}
    private record Device(UUID installationId, int sourceId, Instant observedAt) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Destination(UUID id, UUID nodeId, int externalNodeId, String nodeName, String addressPath) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Link(UUID id, int externalLinkId, UUID nodeId, int externalNodeId, String nodeName, String addressPath) {}
    record SchemeReference(UUID linkId, UUID linkNodeId, UUID schemeId, int externalSchemeId, UUID schemeNodeId, String name) {}
    enum ParameterEvidence { NOT_IN_SNAPSHOT, SOURCE_UNAVAILABLE, SOURCE_MISMATCH, SOURCE_VERIFIED }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Preview(UUID deviceId, int externalDeviceId, Instant deviceObservedAt, Destination destination,
                   Instant effectiveAt, String reason, List<Link> currentAttachments, Link retainedAttachment,
                   boolean addsDestination, List<Link> removedAttachments, List<SchemeReference> blockingSchemes,
                   ReassignmentPreviewRules.State state, ParameterEvidence parameterEvidence, Instant sourceCheckedAt,
                   List<Link> blockingSourceSchemeLinks, List<Link> blockingParameterLinks, boolean confirmationAvailable, String previewSha256) {
        Preview withSource(ReassignmentPreviewRules.State state, ParameterEvidence evidence, Instant checkedAt,
                List<Link> schemes, List<Link> parameters) {
            return new Preview(deviceId, externalDeviceId, deviceObservedAt, destination, effectiveAt, reason,
                currentAttachments, retainedAttachment, addsDestination, removedAttachments, blockingSchemes,
                state, evidence, checkedAt, schemes, parameters, confirmationAvailable, previewSha256);
        }
        Preview withConfirmation(String hash) {
            return new Preview(deviceId, externalDeviceId, deviceObservedAt, destination, effectiveAt, reason,
                currentAttachments, retainedAttachment, addsDestination, removedAttachments, blockingSchemes,
                state, parameterEvidence, sourceCheckedAt, blockingSourceSchemeLinks, blockingParameterLinks, hash != null, hash);
        }
    }
}
