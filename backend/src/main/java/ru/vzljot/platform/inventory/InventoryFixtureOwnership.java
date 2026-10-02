package ru.vzljot.platform.inventory;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static ru.vzljot.platform.inventory.InventoryPublicationOwnership.Owner.*;

/** One-way handoff in a labelled disposable fixture. Never registered in production. */
@Service
@Profile("verification & !production")
@PreAuthorize("hasAuthority('integrations.manage')")
public class InventoryFixtureOwnership {
    private final JdbcTemplate jdbc;
    private final InventoryRefreshState state;
    private final InventoryPublicationOwnership ownership;
    InventoryFixtureOwnership(JdbcTemplate jdbc,InventoryRefreshState state,InventoryPublicationOwnership ownership) {
        this.jdbc=jdbc;this.state=state;this.ownership=ownership;
    }
    @Transactional
    public long handoffFixture(UUID installation,long expectedEpoch) {
        state.guard(installation);
        var lease=ownership.lock(installation,FULL);
        if(lease.owner()!=PILOT || lease.epoch()!=expectedEpoch) throw InventorySnapshot.failure("INVENTORY_PUBLICATION_OWNER_CONFLICT");
        return jdbc.queryForObject("""
            UPDATE inventory_publication_owner SET owner='FULL',epoch=epoch+1,updated_at=now()
            WHERE installation_id=? RETURNING epoch
            """,Long.class,installation);
    }
}
