package ru.vzljot.platform.inventory;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;

@Service
class ReassignmentPreviewService {
    private static final int MAX_ROWS = 500;
    private final JdbcTemplate jdbc;

    ReassignmentPreviewService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PreAuthorize("hasAuthority('device.reassign')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preview preview(UUID deviceId, Request request) {
        if (request == null || request.destinationId() == null || request.effectiveAt() == null
                || request.reason() == null || request.reason().isBlank() || request.reason().length() > 500
                || request.reason().chars().anyMatch(Character::isISOControl)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REASSIGNMENT_INPUT_INVALID",
                "Выберите УУТЭ, время и причину переназначения.");
        }

        var device = jdbc.query("""
            SELECT installation_id,external_device_id,observed_at FROM vz_device_ref
            WHERE id=? AND active
            """, (rs, row) -> new Device(rs.getObject("installation_id", UUID.class),
                rs.getInt("external_device_id"), rs.getTimestamp("observed_at").toInstant()), deviceId)
            .stream().findFirst().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                "DEVICE_NOT_FOUND", "Действующий прибор не найден."));

        var destination = jdbc.query("""
            SELECT b.id,n.id AS node_id,n.external_node_id,n.name,a.canonical_full_path
            FROM uute_binding b JOIN vz_node_ref n ON n.id=b.node_id
            LEFT JOIN vz_address_ref a ON a.id=n.address_id
            LEFT JOIN vz_measure_scheme_ref s ON s.id=b.measure_scheme_id
            WHERE b.id=? AND b.active AND b.review_state='REVIEWED' AND b.reviewed_at IS NOT NULL
              AND n.active AND n.installation_id=?
              AND (b.measure_scheme_id IS NULL OR (s.active AND s.node_id=n.id
                    AND s.installation_id=n.installation_id))
            """, (rs, row) -> new Destination(rs.getObject("id", UUID.class), rs.getObject("node_id", UUID.class),
                rs.getInt("external_node_id"), rs.getString("name"), rs.getString("canonical_full_path")),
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
            plan = ReassignmentPreviewRules.evaluate(destination.nodeId(), current, schemes);
        } catch (IllegalArgumentException inconsistent) {
            throw inconsistentSnapshot();
        }
        return new Preview(deviceId, device.sourceId(), device.observedAt(), destination, request.effectiveAt(),
            request.reason().strip(), current, plan.retained(), plan.retained() == null, plan.removals(), plan.blockers(),
            plan.state(), "NOT_IN_SNAPSHOT", false);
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
    private record Device(UUID installationId, int sourceId, Instant observedAt) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Destination(UUID id, UUID nodeId, int externalNodeId, String nodeName, String addressPath) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Link(UUID id, int externalLinkId, UUID nodeId, int externalNodeId, String nodeName, String addressPath) {}
    record SchemeReference(UUID linkId, UUID linkNodeId, UUID schemeId, int externalSchemeId, UUID schemeNodeId, String name) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Preview(UUID deviceId, int externalDeviceId, Instant deviceObservedAt, Destination destination,
                   Instant effectiveAt, String reason, List<Link> currentAttachments, Link retainedAttachment,
                   boolean addsDestination, List<Link> removedAttachments, List<SchemeReference> blockingSchemes,
                   ReassignmentPreviewRules.State state, String parameterEvidence, boolean confirmationAvailable) {}
}
