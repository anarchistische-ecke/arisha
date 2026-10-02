package ru.vzljot.platform.readings;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import ru.vzljot.platform.readings.ReadingModels.DeviceSource;
import ru.vzljot.platform.pilot.PilotSnapshotStore;

@Repository
class ReadingDeviceRepository {
    private final JdbcTemplate jdbc;

    ReadingDeviceRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Optional<DeviceSource> find(UUID id) {
        return jdbc.query("""
                SELECT d.id, d.installation_id, d.external_device_id,
                       CASE WHEN d.installation_id=? THEN p.schema_fingerprint ELSE i.schema_fingerprint END schema_fingerprint,
                       CASE WHEN d.installation_id=? THEN p.version ELSE i.recognized_mapping_version END recognized_mapping_version
                FROM vz_device_ref d JOIN vzljot_installation i ON i.id = d.installation_id
                LEFT JOIN pilot_refresh_status status ON d.installation_id=? AND status.id=1
                LEFT JOIN pilot_snapshot p ON p.version=status.current_snapshot_version AND p.installation_id=d.installation_id
                WHERE d.id = ? AND d.active
                """, (rs, row) -> new DeviceSource(rs.getObject("id", UUID.class),
                rs.getObject("installation_id", UUID.class), rs.getInt("external_device_id"),
                rs.getString("schema_fingerprint"), rs.getString("recognized_mapping_version")), PilotSnapshotStore.INSTALLATION,PilotSnapshotStore.INSTALLATION,PilotSnapshotStore.INSTALLATION,id)
                .stream().findFirst();
    }
}
