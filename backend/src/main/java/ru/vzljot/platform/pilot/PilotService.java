package ru.vzljot.platform.pilot;

import org.springframework.stereotype.Service;

@Service
public class PilotService {
    private final PilotProperties properties;
    private final PilotGateway gateway;
    private final PilotSnapshotStore store;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    public PilotService(PilotProperties properties, PilotGateway gateway, PilotSnapshotStore store, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.properties=properties; this.gateway=gateway; this.store=store; this.jdbc=jdbc;
    }
    public synchronized PilotSnapshotStore.Result refresh() {
        if (!properties.enabled()) throw PilotGateway.invalid("PILOT_DISABLED", "Пилот отключён.");
        jdbc.update("INSERT INTO pilot_refresh_status(id,last_attempt_at) VALUES(1,now()) ON CONFLICT(id) DO UPDATE SET last_attempt_at=excluded.last_attempt_at");
        try {
            // No PostgreSQL transaction is held open while querying Windows SQL Server.
            var snapshot=gateway.capture(properties);
            var result=store.save(snapshot,properties);
            return result;
        } catch (RuntimeException failure) {
            jdbc.update("UPDATE pilot_refresh_status SET last_error='PILOT_REFRESH_FAILED' WHERE id=1");
            throw failure;
        }
    }
}
