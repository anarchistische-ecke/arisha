package ru.vzljot.platform.inventory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.integration.VzljotSqlConnection;

@Component
@Profile("production")
@ConditionalOnProperty(name = {"app.inventory.production.enabled", "app.reassignment.source-review-enabled"}, havingValue = "true")
class MssqlReassignmentDependencySource implements ReassignmentDependencySource {
    static final String QUERY = query();
    private final InventoryProductionPermit permit;
    private final VzljotSqlConnection source;
    private final Clock clock;

    MssqlReassignmentDependencySource(InventoryProductionPermit permit, VzljotSqlConnection source, Clock clock) {
        this.permit = permit;
        this.source = source;
        this.clock = clock;
    }

    @Override
    public Evidence inspect(UUID installationId, int deviceId, int destinationNodeId) {
        permit.guard(installationId);
        return source.read(connection -> read(connection, deviceId, destinationNodeId, clock));
    }

    static Evidence read(Connection connection, int deviceId, int destinationNodeId, Clock clock) throws SQLException {
        connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
        try (var statement = connection.prepareStatement(QUERY)) {
            statement.setQueryTimeout(5);
            statement.setInt(1, destinationNodeId);
            statement.setInt(2, deviceId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next() || !rows.getBoolean(1)) throw unavailable();
                if (!rows.getBoolean(7)) return new Evidence(false, List.of(), clock.instant());
                var links = new ArrayList<Link>();
                var unique = new HashSet<Integer>();
                do {
                    if (!rows.getBoolean(1) || !rows.getBoolean(7)) throw unavailable();
                    var id = rows.getObject(2, Integer.class);
                    var nodeId = rows.getObject(3, Integer.class);
                    if (id == null && nodeId == null && links.isEmpty()) {
                        if (rows.getBoolean(4) || rows.getBoolean(5) || rows.getBoolean(6) || rows.next()) throw unavailable();
                        break;
                    }
                    if (id == null || nodeId == null || !unique.add(id) || links.size() == 500) throw unavailable();
                    links.add(new Link(id, nodeId, rows.getBoolean(4), rows.getBoolean(5), rows.getBoolean(6)));
                } while (rows.next());
                return new Evidence(true, List.copyOf(links), clock.instant());
            }
        }
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REASSIGNMENT_SOURCE_EVIDENCE_UNAVAILABLE",
            "Проверка зависимостей во Взлёт недоступна.");
    }

    private static String query() {
        try (var stream = MssqlReassignmentDependencySource.class.getResourceAsStream("/vzljot/reassignment-dependencies.sql")) {
            if (stream == null) throw new IllegalStateException("Missing source dependency query");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot load source dependency query", failure);
        }
    }
}
