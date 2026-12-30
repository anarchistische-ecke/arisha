package ru.vzljot.platform.inventory;

import static ru.vzljot.platform.inventory.InventoryModels.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
// Composite row mappers fetch related rows through this JdbcTemplate. Bind one
// connection to the whole read so nested queries cannot exhaust the pool while
// every concurrent reader holds its outer result-set connection.
@Transactional(readOnly = true)
class InventoryRepository {
    private final JdbcTemplate jdbc;

    boolean initialUuteImportPending() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT NOT EXISTS(SELECT 1 FROM uute_binding)
               AND NOT EXISTS(SELECT 1 FROM uute_baseline_import)
            """,Boolean.class));
    }

    InventoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Slice<AddressSummary> addresses(String query, PageCursor cursor, int limit) {
        var where = new StringBuilder(" WHERE a.active = true");
        var args = new ArrayList<Object>();
        if (!query.isBlank()) {
            where.append(" AND (lower(a.canonical_full_path) LIKE ? OR CAST(a.external_address_id AS text) = ?)");
            args.add("%" + query.toLowerCase() + "%");
            args.add(query);
        }
        if (cursor != null) {
            where.append(" AND (lower(a.name), a.id) > (?, ?)");
            args.add(cursor.key());
            args.add(cursor.id());
        }
        var sql = """
                SELECT a.id, a.external_address_id, a.name, a.canonical_full_path, a.parent_id,
                       (SELECT count(*) FROM vz_address_ref child WHERE child.parent_id = a.id AND child.active) child_count,
                       (SELECT count(*) FROM vz_node_ref n WHERE n.address_id = a.id AND n.active) node_count,
                       a.source_updated_at
                FROM vz_address_ref a
                """ + where + " ORDER BY lower(a.name), a.id LIMIT ?";
        args.add(limit + 1);
        var items = jdbc.query(sql, this::mapAddressSummary, args.toArray());
        return slice(items, limit, item -> PageCursor.encode(item.name().toLowerCase(), item.id()));
    }

    long addressCount(String query) {
        if (query.isBlank()) {
            return jdbc.queryForObject("SELECT count(*) FROM vz_address_ref WHERE active", Long.class);
        }
        return jdbc.queryForObject("""
                SELECT count(*) FROM vz_address_ref
                WHERE active AND (lower(canonical_full_path) LIKE ? OR CAST(external_address_id AS text) = ?)
                """, Long.class, "%" + query.toLowerCase() + "%", query);
    }

    Optional<AddressDetail> address(UUID id) {
        return jdbc.query("""
                SELECT a.id, a.external_address_id, a.name, a.canonical_full_path, a.parent_id,
                       a.parent_external_address_id, a.active, a.source_updated_at,
                       CASE WHEN a.active THEN GREATEST(a.observed_at, i.last_successful_connection_at) ELSE a.observed_at END observed_at,
                       (SELECT count(*) FROM vz_address_ref child WHERE child.parent_id = a.id AND child.active) child_count,
                       (SELECT count(*) FROM vz_node_ref n WHERE n.address_id = a.id AND n.active) node_count
                FROM vz_address_ref a
                LEFT JOIN vzljot_installation i ON i.id = a.installation_id AND i.recognized_mapping_version = 'inventory-topology-v1'
                WHERE a.id = ?
                """, (rs, row) -> new AddressDetail(
                uuid(rs, "id"), rs.getInt("external_address_id"), rs.getString("name"),
                rs.getString("canonical_full_path"), uuidNullable(rs, "parent_id"),
                integer(rs, "parent_external_address_id"), rs.getBoolean("active"),
                rs.getInt("child_count"), rs.getInt("node_count"), instant(rs, "source_updated_at"),
                instant(rs, "observed_at")), id).stream().findFirst();
    }

    Slice<NodeSummary> nodesForAddress(UUID addressId, PageCursor cursor, int limit) {
        var cursorClause = cursor == null ? "" : " AND (lower(n.name), n.id) > (?, ?)";
        var args = new ArrayList<Object>();
        args.add(addressId);
        if (cursor != null) {
            args.add(cursor.key());
            args.add(cursor.id());
        }
        args.add(limit + 1);
        var items = jdbc.query("""
                SELECT n.id, n.external_node_id, n.address_id, n.name, n.node_type, n.hidden,
                       (SELECT count(*) FROM vz_measure_scheme_ref ms WHERE ms.node_id = n.id AND ms.active) scheme_count,
                       (SELECT count(*) FROM vz_node_equip_ref ne WHERE ne.node_id = n.id AND ne.active) device_count,
                       n.source_updated_at
                FROM vz_node_ref n WHERE n.address_id = ? AND n.active
                """ + cursorClause + " ORDER BY lower(n.name), n.id LIMIT ?", this::mapNodeSummary, args.toArray());
        return slice(items, limit, item -> PageCursor.encode(item.name().toLowerCase(), item.id()));
    }

    long nodeCountForAddress(UUID addressId) {
        return jdbc.queryForObject("SELECT count(*) FROM vz_node_ref WHERE address_id = ? AND active", Long.class, addressId);
    }

    Optional<NodeDetail> node(UUID id) {
        var result = jdbc.query("""
                SELECT n.id, n.external_node_id, n.address_id, a.canonical_full_path,
                       n.external_consumer_id, n.name, n.node_type, n.note, n.hidden,
                       (SELECT count(*) FROM vz_measure_scheme_ref ms WHERE ms.node_id = n.id AND ms.active) scheme_count,
                       (SELECT count(*) FROM vz_node_equip_ref ne WHERE ne.node_id = n.id AND ne.active) device_count,
                       n.source_row_version, n.active, n.source_updated_at,
                       CASE WHEN n.active THEN GREATEST(n.observed_at, i.last_successful_connection_at) ELSE n.observed_at END observed_at
                FROM vz_node_ref n LEFT JOIN vz_address_ref a ON a.id = n.address_id
                LEFT JOIN vzljot_installation i ON i.id = n.installation_id AND i.recognized_mapping_version = 'inventory-topology-v1'
                WHERE n.id = ?
                """, (rs, row) -> new NodeDetail(
                uuid(rs, "id"), rs.getInt("external_node_id"), uuidNullable(rs, "address_id"),
                rs.getString("canonical_full_path"), integer(rs, "external_consumer_id"),
                rs.getString("name"), rs.getString("node_type"), rs.getString("note"),
                rs.getBoolean("hidden"), rs.getInt("scheme_count"), rs.getInt("device_count"),
                integer(rs, "source_row_version"), rs.getBoolean("active"),
                instant(rs, "source_updated_at"), instant(rs, "observed_at"), schemesForNode(id)), id);
        return result.stream().findFirst();
    }

    List<MeteringSchemeSummary> schemesForNode(UUID nodeId) {
        return jdbc.query("""
                SELECT id, external_measure_scheme_id, node_id, external_scheme_definition_id,
                       external_node_equip_id, name, active_from, active_to, excluded, active, source_updated_at
                FROM vz_measure_scheme_ref WHERE node_id = ? ORDER BY lower(name), id
                """, this::mapScheme, nodeId);
    }

    Optional<MeteringSchemeSummary> scheme(UUID id) {
        return jdbc.query("""
                SELECT id, external_measure_scheme_id, node_id, external_scheme_definition_id,
                       external_node_equip_id, name, active_from, active_to, excluded, active, source_updated_at
                FROM vz_measure_scheme_ref WHERE id = ?
                """, this::mapScheme, id).stream().findFirst();
    }

    private static final String UUTE_FROM = """
            FROM uute_binding ub
            JOIN vz_node_ref n ON n.id = ub.node_id
            LEFT JOIN vz_address_ref a ON a.id = n.address_id
            LEFT JOIN uute_reference_profile p ON p.uute_binding_id = ub.id
            LEFT JOIN uute_operational_profile op ON op.uute_binding_id = ub.id
            """;

    private StringBuilder uuteWhere(String query, String zhes, String rso, String reviewState,
                                    UuteWorkFilter work, List<Object> args) {
        var where = new StringBuilder(" WHERE ub.active = true");
        if (!query.isBlank()) {
            where.append(" AND (lower(a.canonical_full_path) LIKE ? OR lower(n.name) LIKE ? OR lower(coalesce(p.contract_number,'')) LIKE ? OR CAST(n.external_node_id AS text) = ?)");
            var like = "%" + query.toLowerCase() + "%";
            args.add(like); args.add(like); args.add(like); args.add(query);
        }
        addCaseInsensitiveFilter(where, args, "p.zhes", zhes);
        addCaseInsensitiveFilter(where, args, "p.rso", rso);
        if (reviewState != null && !reviewState.isBlank()) {
            where.append(" AND ub.review_state = ?");
            args.add(reviewState);
        }
        work.appendTo(where, args);
        return where;
    }

    private record SortedUute(UuteSummary item, String key) {}

    Slice<UuteSummary> uutes(String query, String zhes, String rso, String reviewState, UuteWorkFilter work,
                             PageCursor cursor, int limit, UuteSort sort, RegistryOrder order) {
        var args = new ArrayList<Object>();
        var where = uuteWhere(query, zhes, rso, reviewState, work, args);
        if (cursor != null) {
            where.append(" AND (").append(sort.sql).append(", ub.id)").append(order.comparison()).append("(?, ?)");
            args.add(sort.cursorValue(cursor));
            args.add(cursor.id());
        }
        args.add(limit + 1);
        var sql = """
                SELECT ub.id, p.legacy_display_ordinal, a.canonical_full_path, p.zhes, p.rso,
                       p.contract_number, p.settlement_center, p.raw_sheet_address, p.gup_tek_address,
                       p.two_k_address, p.eirc_erp_address, p.two_k_heat_center_type,
                       p.raw_calculator_number, p.si_code, p.calculator_type_text,
                       p.source_sheet_name, p.source_row_number, ub.mapping_source, ub.reviewed_at,
                       n.name node_name, n.external_node_id, ms.name scheme_name,
                       ms.external_measure_scheme_id, ub.review_state, ub.version,
                       (SELECT count(*) FROM vz_node_equip_ref ne WHERE ne.node_id = n.id AND ne.active) device_count,
                       greatest(n.source_updated_at, a.source_updated_at, ms.source_updated_at) source_updated_at,
                       coalesce(ops_state.label,op.field_values->>'operationalState') operational_state_label,
                       coalesce(ready.label,op.field_values->>'readiness') readiness_label,
                       coalesce(comm.label,op.field_values->>'communicationState') communication_state_label,
                       %s sort_key
                """.formatted(sort.sql) + UUTE_FROM + """
                LEFT JOIN vz_measure_scheme_ref ms ON ms.id = ub.measure_scheme_id
                LEFT JOIN operational_dictionary ops_state ON ops_state.dictionary_key = 'operationalState'
                    AND ops_state.entry_code = op.field_values->>'operationalState'
                LEFT JOIN operational_dictionary ready ON ready.dictionary_key = 'readiness'
                    AND ready.entry_code = op.field_values->>'readiness'
                LEFT JOIN operational_dictionary comm ON comm.dictionary_key = 'communicationState'
                    AND comm.entry_code = op.field_values->>'communicationState'
                """ + where + " ORDER BY sort_key " + order.name() + ", ub.id " + order.name() + " LIMIT ?";
        var rows = jdbc.query(sql, (rs, row) -> new SortedUute(mapUuteSummary(rs, row), rs.getString("sort_key")),
                args.toArray());
        var page = slice(rows, limit, row -> PageCursor.encode(row.key(), row.item().id(), sort.scope(order)));
        return new Slice<>(page.items().stream().map(SortedUute::item).toList(), page.nextCursor());
    }

    long uuteCount(String query, String zhes, String rso, String reviewState, UuteWorkFilter work) {
        var args = new ArrayList<Object>();
        var where = uuteWhere(query, zhes, rso, reviewState, work, args);
        return jdbc.queryForObject("SELECT count(*) " + UUTE_FROM + where, Long.class, args.toArray());
    }

    Optional<UuteDetail> uute(UUID id) {
        return jdbc.query("""
                SELECT ub.id, ub.review_state, ub.mapping_source, ub.reviewed_at, ub.version,
                       p.legacy_display_ordinal, p.contract_number, p.settlement_center, p.zhes, p.rso,
                       p.raw_sheet_address, p.gup_tek_address, p.two_k_address, p.eirc_erp_address,
                       p.two_k_heat_center_type, p.raw_calculator_number, p.si_code,
                       p.calculator_type_text, p.source_sheet_name, p.source_row_number,
                       n.id node_id, n.external_node_id, n.name node_name, n.node_type,
                       a.id address_id, a.external_address_id, a.canonical_full_path,
                       greatest(n.source_updated_at, a.source_updated_at, ms.source_updated_at) source_updated_at,
                       ub.measure_scheme_id, ms.external_measure_scheme_id scheme_external_id,
                       ms.node_id scheme_node_id, ms.external_scheme_definition_id scheme_definition_id,
                       ms.external_node_equip_id scheme_node_equip_id, ms.name scheme_name,
                       ms.active_from scheme_active_from, ms.active_to scheme_active_to,
                       ms.excluded scheme_excluded, ms.active scheme_active,
                       ms.source_updated_at scheme_source_updated_at,
                       d.id device_id, d.external_device_id device_external_device_id, d.name device_name,
                       d.serial device_serial, d.type_name device_type_name, d.modification_name device_modification_name,
                       d.last_verification_date device_last_verification_date,
                       d.next_verification_date device_next_verification_date,
                       d.source_updated_at device_source_updated_at, a.canonical_full_path device_primary_address,
                       (SELECT count(*) FROM vz_node_equip_ref all_ne
                         WHERE all_ne.device_id = d.id AND all_ne.active) device_attachment_count
                FROM uute_binding ub
                JOIN vz_node_ref n ON n.id = ub.node_id
                LEFT JOIN vz_address_ref a ON a.id = n.address_id
                LEFT JOIN vz_measure_scheme_ref ms ON ms.id = ub.measure_scheme_id
                LEFT JOIN uute_reference_profile p ON p.uute_binding_id = ub.id
                LEFT JOIN LATERAL (
                    SELECT linked.*
                    FROM vz_node_equip_ref ne
                    JOIN vz_device_ref linked ON linked.id = ne.device_id AND linked.active
                    WHERE ne.node_id = n.id AND ne.active
                ) d ON true
                WHERE ub.id = ?
                ORDER BY lower(d.name), d.id
                """, rs -> {
            if (!rs.next()) {
                return Optional.empty();
            }
            var schemeId = uuidNullable(rs, "measure_scheme_id");
            var reference = mapReferenceProfile(rs);
            var node = new NodeIdentity(uuid(rs, "node_id"), rs.getInt("external_node_id"),
                    rs.getString("node_name"), rs.getString("node_type"), uuidNullable(rs, "address_id"),
                    rs.getInt("external_address_id"), rs.getString("canonical_full_path"));
            var scheme = schemeId == null ? null : new MeteringSchemeSummary(schemeId,rs.getInt("scheme_external_id"),
                    uuid(rs,"scheme_node_id"),rs.getInt("scheme_definition_id"),integer(rs,"scheme_node_equip_id"),
                    rs.getString("scheme_name"),localDate(rs,"scheme_active_from"),localDate(rs,"scheme_active_to"),
                    rs.getBoolean("scheme_excluded"),rs.getBoolean("scheme_active"),instant(rs,"scheme_source_updated_at"));
            var bindingId = uuid(rs, "id");
            var reviewState = rs.getString("review_state");
            var mappingSource = rs.getString("mapping_source");
            var reviewedAt = instant(rs, "reviewed_at");
            var version = rs.getInt("version");
            var sourceUpdatedAt = instant(rs, "source_updated_at");
            var devices = new ArrayList<DeviceSummary>();
            do {
                if (rs.getObject("device_id") != null) {
                    devices.add(mapDeviceSummary(rs, "device_"));
                }
            } while (rs.next());
            return Optional.of(new UuteDetail(bindingId, reviewState, mappingSource, reviewedAt, version,
                    reference, node, scheme, List.copyOf(devices), sourceUpdatedAt));
        }, id);
    }

    DevicePage devices(String query, String type, Boolean attached, AttachmentState attachmentState,
                       PageCursor cursor, int limit, RegistryOrder order, VerificationFilter verification) {
        var where = new StringBuilder(" WHERE d.active = true");
        var args = new ArrayList<Object>();
        if (!query.isBlank()) {
            where.append(" AND (lower(d.name) LIKE ? OR lower(coalesce(d.serial,'')) LIKE ? OR d.normalized_serial = ? OR CAST(d.external_device_id AS text) = ?)");
            var like = "%" + query.toLowerCase() + "%";
            args.add(like); args.add(like); args.add(query.toUpperCase().replaceAll("\\s+", "")); args.add(query);
        }
        addCaseInsensitiveFilter(where, args, "d.type_name", type);
        attachmentFilter(where, attached, attachmentState);
        verificationFilter(where,args,verification);
        String pageFilter = "";
        if (cursor != null) {
            pageFilter = "WHERE (sort_key, id) " + order.comparison() + " (?, ?)";
            args.add(cursor.key());
            args.add(cursor.id());
        }
        args.add(limit + 1);
        return jdbc.query("""
                WITH filtered AS MATERIALIZED (
                    SELECT d.id, lower(d.name) AS sort_key FROM vz_device_ref d %s
                ), page AS (
                    SELECT id, sort_key FROM filtered %s ORDER BY sort_key %s, id %s LIMIT ?
                )
                SELECT d.id, d.external_device_id, d.name, d.serial, d.type_name, d.modification_name,
                       d.last_verification_date, d.next_verification_date, d.source_updated_at,
                       (SELECT count(*) FROM vz_node_equip_ref ne WHERE ne.device_id = d.id AND ne.active) attachment_count,
                       (SELECT a.canonical_full_path FROM vz_node_equip_ref ne
                         JOIN vz_node_ref n ON n.id = ne.node_id LEFT JOIN vz_address_ref a ON a.id = n.address_id
                         WHERE ne.device_id = d.id AND ne.active ORDER BY a.canonical_full_path LIMIT 1) primary_address,
                       totals.total_estimate
                FROM (SELECT count(*) AS total_estimate FROM filtered) totals
                LEFT JOIN page ON true
                LEFT JOIN vz_device_ref d ON d.id = page.id
                ORDER BY page.sort_key %s, page.id %s
                """.formatted(where, pageFilter, order.name(), order.name(), order.name(), order.name()), rs -> {
            if (!rs.next()) {
                throw new IllegalStateException("Device page total is missing");
            }
            long total = rs.getLong("total_estimate");
            var items = new ArrayList<DeviceSummary>();
            do {
                if (rs.getObject("id") != null) {
                    items.add(mapDeviceSummary(rs, items.size()));
                }
            } while (rs.next());
            var page = slice(items, limit, item -> PageCursor.encode(
                    item.name().toLowerCase(java.util.Locale.ROOT), item.id(), order.scope("devices")));
            return new DevicePage(page.items(), page.nextCursor(), total);
        }, args.toArray());
    }

    List<DeviceSummary> selectedDevices(List<UUID> ids) {
        var placeholders = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        return jdbc.query("""
                SELECT d.id, d.external_device_id, d.name, d.serial, d.type_name, d.modification_name,
                       d.last_verification_date, d.next_verification_date, d.source_updated_at,
                       (SELECT count(*) FROM vz_node_equip_ref ne WHERE ne.device_id = d.id AND ne.active) attachment_count,
                       (SELECT a.canonical_full_path FROM vz_node_equip_ref ne
                         JOIN vz_node_ref n ON n.id = ne.node_id LEFT JOIN vz_address_ref a ON a.id = n.address_id
                         WHERE ne.device_id = d.id AND ne.active ORDER BY a.canonical_full_path LIMIT 1) primary_address
                FROM vz_device_ref d WHERE d.active AND d.id IN (
                """ + placeholders + ") ORDER BY lower(d.name), d.id", this::mapDeviceSummary, ids.toArray());
    }

    private void verificationFilter(StringBuilder where,List<Object> args,VerificationFilter filter) {
        if("MISSING".equals(filter.state())) where.append(" AND d.next_verification_date IS NULL");
        if("DATED".equals(filter.state())) where.append(" AND d.next_verification_date IS NOT NULL");
        if(filter.from()!=null) { where.append(" AND d.next_verification_date >= ?");args.add(filter.from()); }
        if(filter.to()!=null) { where.append(" AND d.next_verification_date <= ?");args.add(filter.to()); }
    }

    private void attachmentFilter(StringBuilder where, Boolean attached, AttachmentState state) {
        if (state != null) {
            if(state==AttachmentState.UNATTACHED)
                where.append(" AND NOT EXISTS (SELECT 1 FROM vz_node_equip_ref ne WHERE ne.device_id=d.id AND ne.active)");
            else
                // Aggregate the active relation once, rather than executing a
                // correlated count for every device in both page and total.
                where.append(" AND d.id IN (SELECT ne.device_id FROM vz_node_equip_ref ne WHERE ne.active GROUP BY ne.device_id HAVING count(*)")
                    .append(state==AttachmentState.SINGLE ? "=1)" : ">1)");
        } else if (attached != null) {
            where.append(attached ? " AND EXISTS" : " AND NOT EXISTS")
                    .append(" (SELECT 1 FROM vz_node_equip_ref ne WHERE ne.device_id = d.id AND ne.active)");
        }
    }

    Optional<DeviceDetail> device(UUID id) {
        return jdbc.query("""
                SELECT vz_device_ref.id, external_device_id, name, serial, normalized_serial, external_type_id,
                       type_name, external_modification_id, modification_name, last_verification_date,
                       next_verification_date,
                       (SELECT count(*) FROM vz_node_equip_ref ne WHERE ne.device_id = vz_device_ref.id AND ne.active) attachment_count,
                       (SELECT a.canonical_full_path FROM vz_node_equip_ref ne
                         JOIN vz_node_ref n ON n.id = ne.node_id LEFT JOIN vz_address_ref a ON a.id = n.address_id
                         WHERE ne.device_id = vz_device_ref.id AND ne.active ORDER BY a.canonical_full_path LIMIT 1) primary_address,
                       vz_device_ref.active, vz_device_ref.source_updated_at,
                       CASE WHEN vz_device_ref.active THEN GREATEST(vz_device_ref.observed_at, i.last_successful_connection_at) ELSE vz_device_ref.observed_at END observed_at
                FROM vz_device_ref
                LEFT JOIN vzljot_installation i ON i.id = vz_device_ref.installation_id AND i.recognized_mapping_version = 'inventory-topology-v1'
                WHERE vz_device_ref.id = ?
                """, (rs, row) -> new DeviceDetail(uuid(rs, "id"), rs.getInt("external_device_id"),
                rs.getString("name"), rs.getString("serial"), rs.getString("normalized_serial"),
                integer(rs, "external_type_id"), rs.getString("type_name"), integer(rs, "external_modification_id"),
                rs.getString("modification_name"), localDate(rs, "last_verification_date"),
                localDate(rs, "next_verification_date"), rs.getInt("attachment_count"),
                rs.getString("primary_address"), rs.getBoolean("active"),
                instant(rs, "source_updated_at"), instant(rs, "observed_at"), locationsForDevice(id)), id)
                .stream().findFirst();
    }

    List<DeviceLocation> locationsForDevice(UUID deviceId) {
        return jdbc.query("""
                SELECT ne.id node_equip_id, ne.external_node_equip_id, n.id node_id, n.external_node_id,
                       n.name node_name, a.id address_id, a.canonical_full_path, ub.id uute_id,
                       GREATEST(ne.observed_at, i.last_successful_connection_at) observed_at
                FROM vz_node_equip_ref ne
                JOIN vz_node_ref n ON n.id = ne.node_id
                LEFT JOIN vz_address_ref a ON a.id = n.address_id
                LEFT JOIN uute_binding ub ON ub.node_id = n.id AND ub.active
                LEFT JOIN vzljot_installation i ON i.id = ne.installation_id AND i.recognized_mapping_version = 'inventory-topology-v1'
                WHERE ne.device_id = ? AND ne.active ORDER BY a.canonical_full_path, n.name
                """, (rs, row) -> new DeviceLocation(uuid(rs, "node_equip_id"),
                rs.getInt("external_node_equip_id"), uuid(rs, "node_id"), rs.getInt("external_node_id"),
                rs.getString("node_name"), uuidNullable(rs, "address_id"), rs.getString("canonical_full_path"),
                uuidNullable(rs, "uute_id"), instant(rs, "observed_at")), deviceId);
    }

    private AddressSummary mapAddressSummary(ResultSet rs, int row) throws SQLException {
        return new AddressSummary(uuid(rs, "id"), rs.getInt("external_address_id"), rs.getString("name"),
                rs.getString("canonical_full_path"), uuidNullable(rs, "parent_id"),
                rs.getInt("child_count"), rs.getInt("node_count"), instant(rs, "source_updated_at"));
    }

    private NodeSummary mapNodeSummary(ResultSet rs, int row) throws SQLException {
        return new NodeSummary(uuid(rs, "id"), rs.getInt("external_node_id"), uuidNullable(rs, "address_id"),
                rs.getString("name"), rs.getString("node_type"), rs.getBoolean("hidden"),
                rs.getInt("scheme_count"), rs.getInt("device_count"), instant(rs, "source_updated_at"));
    }

    private MeteringSchemeSummary mapScheme(ResultSet rs, int row) throws SQLException {
        return new MeteringSchemeSummary(uuid(rs, "id"), rs.getInt("external_measure_scheme_id"),
                uuid(rs, "node_id"), rs.getInt("external_scheme_definition_id"),
                integer(rs, "external_node_equip_id"), rs.getString("name"), localDate(rs, "active_from"),
                localDate(rs, "active_to"), rs.getBoolean("excluded"), rs.getBoolean("active"),
                instant(rs, "source_updated_at"));
    }

    private UuteSummary mapUuteSummary(ResultSet rs, int row) throws SQLException {
        return new UuteSummary(uuid(rs, "id"), integer(rs, "legacy_display_ordinal"),
                rs.getString("canonical_full_path"), rs.getString("zhes"), rs.getString("rso"),
                rs.getString("node_name"), rs.getInt("external_node_id"), rs.getString("scheme_name"),
                integer(rs, "external_measure_scheme_id"), rs.getString("review_state"),
                rs.getInt("device_count"), rs.getInt("version"), instant(rs, "source_updated_at"),
                mapReferenceProfile(rs), rs.getString("mapping_source"), instant(rs, "reviewed_at"),
                rs.getString("operational_state_label"), rs.getString("readiness_label"),
                rs.getString("communication_state_label"));
    }

    private ReferenceProfile mapReferenceProfile(ResultSet rs) throws SQLException {
        return new ReferenceProfile(integer(rs, "legacy_display_ordinal"),
                rs.getString("contract_number"), rs.getString("settlement_center"),
                rs.getString("zhes"), rs.getString("rso"), rs.getString("raw_sheet_address"),
                rs.getString("gup_tek_address"), rs.getString("two_k_address"),
                rs.getString("eirc_erp_address"), rs.getString("two_k_heat_center_type"),
                rs.getString("raw_calculator_number"), rs.getString("si_code"),
                rs.getString("calculator_type_text"), rs.getString("source_sheet_name"),
                integer(rs, "source_row_number"));
    }

    private DeviceSummary mapDeviceSummary(ResultSet rs, int row) throws SQLException {
        return mapDeviceSummary(rs, "");
    }

    private DeviceSummary mapDeviceSummary(ResultSet rs, String prefix) throws SQLException {
        return new DeviceSummary(uuid(rs, prefix + "id"), rs.getInt(prefix + "external_device_id"),
                rs.getString(prefix + "name"), rs.getString(prefix + "serial"),
                rs.getString(prefix + "type_name"), rs.getString(prefix + "modification_name"),
                localDate(rs, prefix + "last_verification_date"), localDate(rs, prefix + "next_verification_date"),
                rs.getInt(prefix + "attachment_count"), rs.getString(prefix + "primary_address"),
                instant(rs, prefix + "source_updated_at"));
    }

    private void addCaseInsensitiveFilter(StringBuilder where, List<Object> args, String column, String value) {
        if (value != null && !value.isBlank()) {
            where.append(" AND lower(").append(column).append(") = ?");
            args.add(value.toLowerCase());
        }
    }

    private <T> Slice<T> slice(List<T> rows, int limit, CursorEncoder<T> encoder) {
        if (rows.size() <= limit) {
            return new Slice<>(List.copyOf(rows), null);
        }
        var items = List.copyOf(rows.subList(0, limit));
        return new Slice<>(items, encoder.encode(items.getLast()));
    }

    private UUID uuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    private UUID uuidNullable(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    private Integer integer(ResultSet rs, String column) throws SQLException {
        var value = rs.getObject(column);
        return value == null ? null : ((Number) value).intValue();
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private java.time.LocalDate localDate(ResultSet rs, String column) throws SQLException {
        var value = rs.getDate(column);
        return value == null ? null : value.toLocalDate();
    }

    record Slice<T>(List<T> items, String nextCursor) {}
    record DevicePage(List<DeviceSummary> items, String nextCursor, long total) {}
    private interface CursorEncoder<T> { String encode(T item); }
}
