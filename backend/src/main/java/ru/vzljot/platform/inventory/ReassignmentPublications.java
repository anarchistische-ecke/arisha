package ru.vzljot.platform.inventory;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.CommandPlan;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;

@Component
@Transactional(propagation = Propagation.MANDATORY)
class ReassignmentPublications {
    private final JdbcTemplate jdbc;

    ReassignmentPublications(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void enqueue(UUID command, UUID event, CommandPlan plan, ExpectedLink link, Instant verifiedAt) {
        jdbc.update("""
            INSERT INTO device_reassignment_publication
                (command_id,change_event_id,installation_id,source_device_id,source_link_id,source_node_id,verified_at)
            VALUES (?,?,?,?,?,?,?)
            """, command, event, plan.installationId(), plan.sourceDeviceId(), link.sourceLinkId(),
                link.sourceNodeId(), Timestamp.from(verifiedAt));
    }

    /** Uses the active topology written by this FULL publisher in the same transaction. */
    void observe(UUID installation, long generation, Instant captureStartedAt, Instant observedAt) {
        jdbc.update("""
            WITH due AS (
                SELECT p.command_id, p.installation_id,p.source_device_id,p.source_link_id,p.source_node_id
                FROM device_reassignment_publication p
                WHERE p.installation_id=? AND p.state IN ('PENDING','DIFFERENT') AND p.verified_at<?
                  AND (p.snapshot_generation IS NULL OR p.snapshot_generation<?)
                ORDER BY p.snapshot_generation ASC NULLS FIRST,p.verified_at,p.command_id
                LIMIT 500
            ), compared AS (
                SELECT due.command_id, (
                    SELECT count(*)=1 AND bool_and(l.external_node_equip_id=due.source_link_id
                                                   AND COALESCE(n.external_node_id=due.source_node_id,false))
                    FROM vz_device_ref d
                    JOIN vz_node_equip_ref l ON l.device_id=d.id AND l.installation_id=d.installation_id AND l.active
                    LEFT JOIN vz_node_ref n ON n.id=l.node_id AND n.installation_id=d.installation_id AND n.active
                    WHERE d.installation_id=due.installation_id AND d.external_device_id=due.source_device_id AND d.active
                ) AS matches
                FROM due
            )
            UPDATE device_reassignment_publication p
            SET state=CASE WHEN compared.matches THEN 'PUBLISHED' ELSE 'DIFFERENT' END,
                snapshot_generation=?,capture_started_at=?,observed_at=?
            FROM compared WHERE p.command_id=compared.command_id
            """, installation, Timestamp.from(captureStartedAt), generation, generation, Timestamp.from(captureStartedAt),
                Timestamp.from(observedAt));
    }
}
