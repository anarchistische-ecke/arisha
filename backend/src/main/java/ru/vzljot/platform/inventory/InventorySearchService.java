package ru.vzljot.platform.inventory;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;

/** Bounded search of the local read model. Never queries an external connector. */
@Service
class InventorySearchService {
    private final JdbcTemplate jdbc;
    InventorySearchService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @PreAuthorize("hasAuthority('inventory.read')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Results search(String query, int limit) {
        var q = query == null ? "" : query.strip();
        if (q.isEmpty() || q.length() > 120 || q.codePoints().anyMatch(Character::isISOControl)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_SEARCH_QUERY",
                    "Введите от 1 до 120 символов без управляющих знаков.");
        }
        if (limit < 1 || limit > 10) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_PAGE_LIMIT",
                    "Число результатов в каждой группе должно быть от 1 до 10.");
        }
        var pattern = "%" + q.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%")
                .replace("_", "!_") + "%";
        return new Results(q, List.of(
                group("ADDRESS", """
                    SELECT a.id, a.canonical_full_path title, 'Address ' || a.external_address_id subtitle,
                           GREATEST(a.observed_at, i.last_successful_connection_at) observed_at, a.installation_id
                    FROM vz_address_ref a
                    LEFT JOIN vzljot_installation i ON i.id = a.installation_id AND i.recognized_mapping_version = 'inventory-topology-v1'
                    WHERE a.active AND (lower(a.canonical_full_path) LIKE ? ESCAPE '!'
                        OR a.external_address_id::text = ? OR a.id::text = ?)
                    ORDER BY lower(a.canonical_full_path), a.id LIMIT ?
                    """, pattern, q, limit),
                group("UUTE", """
                    SELECT ub.id, coalesce(a.canonical_full_path,n.name) title,
                           n.name || ' · Node ' || n.external_node_id ||
                           coalesce(' · MeasureScheme ' || ms.external_measure_scheme_id,'') subtitle,
                           GREATEST(n.observed_at, i.last_successful_connection_at) observed_at, n.installation_id
                    FROM uute_binding ub JOIN vz_node_ref n ON n.id=ub.node_id AND n.active
                    LEFT JOIN vz_address_ref a ON a.id=n.address_id
                    LEFT JOIN vz_measure_scheme_ref ms ON ms.id=ub.measure_scheme_id
                    LEFT JOIN uute_reference_profile p ON p.uute_binding_id=ub.id
                    LEFT JOIN vzljot_installation i ON i.id = n.installation_id AND i.recognized_mapping_version = 'inventory-topology-v1'
                    WHERE ub.active AND ub.review_state='REVIEWED'
                        AND (a.id IS NULL OR a.active) AND (ms.id IS NULL OR ms.active)
                        AND (lower(coalesce(a.canonical_full_path,'') || ' ' || n.name || ' ' ||
                            coalesce(p.contract_number,'')) LIKE ? ESCAPE '!'
                            OR n.external_node_id::text = ? OR ub.id::text = ?)
                    ORDER BY lower(coalesce(a.canonical_full_path,n.name)), ub.id LIMIT ?
                    """, pattern, q, limit),
                group("DEVICE", """
                    SELECT d.id, d.name title,
                           'Equip ' || d.external_device_id || ' · ' || coalesce(d.serial,'Без серийного номера') subtitle,
                           GREATEST(d.observed_at, i.last_successful_connection_at) observed_at, d.installation_id
                    FROM vz_device_ref d
                    LEFT JOIN vzljot_installation i ON i.id = d.installation_id AND i.recognized_mapping_version = 'inventory-topology-v1'
                    WHERE d.active AND (lower(d.name || ' ' || coalesce(d.serial,'') || ' ' ||
                            coalesce(d.type_name,'')) LIKE ? ESCAPE '!'
                        OR d.external_device_id::text = ? OR d.id::text = ?)
                    ORDER BY lower(d.name), d.id LIMIT ?
                    """, pattern, q, limit),
                group("ISSUE", """
                    SELECT issue.id, 'INC-' || issue.sequence_number || ' · ' ||
                           left(issue.field_values->>'description',160) title,
                           concat_ws(' · ',a.canonical_full_path,n.name,d.name,d.serial) subtitle,
                           issue.updated_at observed_at,n.installation_id
                    FROM issue JOIN uute_binding b ON b.id=issue.uute_binding_id
                    JOIN vz_node_ref n ON n.id=b.node_id
                    LEFT JOIN vz_address_ref a ON a.id=n.address_id
                    LEFT JOIN vz_device_ref d ON d.id=issue.device_id
                    WHERE lower(concat_ws(' ','INC-' || issue.sequence_number,
                        issue.field_values->>'description',a.canonical_full_path,n.name,d.name,d.serial)) LIKE ? ESCAPE '!'
                        OR issue.id::text=? OR issue.sequence_number::text=?
                    ORDER BY issue.updated_at DESC,issue.id DESC LIMIT ?
                    """, pattern, q, limit)));
    }

    private Group group(String kind, String sql, String pattern, String q, int limit) {
        var items = jdbc.query(connection -> {
            var statement = connection.prepareStatement(sql);
            statement.setQueryTimeout(3);
            statement.setString(1, pattern); statement.setString(2, q); statement.setString(3, q);
            statement.setInt(4, limit + 1);
            return statement;
        }, (rs, row) -> new Match(rs.getObject("id", UUID.class), rs.getString("title"),
                rs.getString("subtitle"), rs.getTimestamp("observed_at").toInstant(),
                rs.getObject("installation_id", UUID.class).equals(UUID.fromString("10000000-0000-0000-0000-000000000001"))));
        return new Group(kind, List.copyOf(items.subList(0, Math.min(limit, items.size()))), items.size() > limit);
    }

    record Results(String query, List<Group> groups) {}
    record Group(String kind, List<Match> items, boolean hasMore) {}
    record Match(UUID id, String title, String subtitle, Instant observedAt, boolean synthetic) {}
}
