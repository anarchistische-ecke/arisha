package ru.vzljot.platform.inventory;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.pilot.PilotSnapshotStore;

/** Shared transaction boundary: a pilot reading refresh cannot reclaim full topology. */
@Component
public class InventoryPublicationOwnership {
    public enum Owner { PILOT, FULL }
    public record Lease(Owner owner,long epoch) {}
    private final JdbcTemplate jdbc;
    public InventoryPublicationOwnership(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    @Transactional(propagation=Propagation.MANDATORY)
    public Lease lock(UUID installation,Owner initialOwner) {
        var current=existing(installation);
        if (current.isPresent()) return current.get();
        boolean eligible=initialOwner==Owner.FULL
            ? Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM vzljot_installation WHERE id=? AND database_product='SYNTHETIC_FIXTURE')",Boolean.class,installation))
            : PilotSnapshotStore.INSTALLATION.equals(installation) && !hasFullPublication(installation);
        if (!eligible) throw InventorySnapshot.failure("INVENTORY_PUBLICATION_OWNER_MISSING");
        jdbc.update("INSERT INTO inventory_publication_owner(installation_id,owner,updated_at) VALUES (?,?,now())",installation,initialOwner.name());
        return new Lease(initialOwner,0);
    }
    /** Lock an existing owner without creating ownership as a side effect of an import. */
    @Transactional(propagation=Propagation.MANDATORY)
    public java.util.Optional<Lease> existing(UUID installation) {
        // Hash collisions only serialize unrelated installations; row checks retain the UUID.
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(7400941, ?)",Object.class,installation.hashCode());
        return jdbc.query("SELECT owner,epoch FROM inventory_publication_owner WHERE installation_id=? FOR UPDATE",
            (rs,row)->new Lease(Owner.valueOf(rs.getString(1)),rs.getLong(2)),installation).stream().findFirst();
    }
    private boolean hasFullPublication(UUID installation) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM inventory_snapshot_state WHERE installation_id=?)
                OR EXISTS(SELECT 1 FROM vz_address_ref WHERE installation_id=? AND source_payload IS NOT NULL)
                OR EXISTS(SELECT 1 FROM vz_node_ref WHERE installation_id=? AND source_payload IS NOT NULL)
                OR EXISTS(SELECT 1 FROM vz_device_ref WHERE installation_id=? AND source_payload IS NOT NULL)
                OR EXISTS(SELECT 1 FROM vz_node_equip_ref WHERE installation_id=? AND source_payload IS NOT NULL)
                OR EXISTS(SELECT 1 FROM vz_measure_scheme_ref WHERE installation_id=? AND source_payload IS NOT NULL)
            """,Boolean.class,installation,installation,installation,installation,installation,installation));
    }
}
