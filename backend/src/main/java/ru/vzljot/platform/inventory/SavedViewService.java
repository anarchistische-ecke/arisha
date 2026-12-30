package ru.vzljot.platform.inventory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.history.HistoryWriter;
import tools.jackson.databind.ObjectMapper;

@Service
@PreAuthorize("hasAuthority('inventory.read')")
public class SavedViewService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final HistoryWriter history;

    public SavedViewService(JdbcTemplate jdbc, ObjectMapper json, HistoryWriter history) {
        this.jdbc = jdbc; this.json = json; this.history = history;
    }

    public record Request(String name, String resourceType, Map<String, Object> configuration, Integer version, Boolean isDefault) {
        public Request(String name, String resourceType, Map<String, Object> configuration, Integer version) {
            this(name, resourceType, configuration, version, null);
        }
    }
    public record View(UUID id, String name, String resourceType, Map<String, Object> configuration,
                       int version, Instant updatedAt, boolean isDefault) {}

    public List<View> list(UUID owner, String resource) {
        resource(resource);
        return jdbc.query("SELECT * FROM saved_view WHERE user_id = ? AND resource_type = ? ORDER BY lower(name), id",
                this::map, owner, resource);
    }

    @Transactional
    public View save(UUID owner, UUID id, Request request) {
        resource(request.resourceType());
        var name = request.name() == null ? "" : request.name().strip();
        if (name.isEmpty() || name.length() > 200) throw invalid("Название должно содержать от 1 до 200 символов.");
        var settings = settings(request.resourceType(), request.configuration());
        // Serialize each user's writes, including duplicate-name and quota checks.
        jdbc.queryForObject("SELECT id FROM app_user WHERE id = ? FOR UPDATE", UUID.class, owner);
        View before = id == null ? null : owned(owner, id);
        if (before != null) {
            version(before, request.version());
            if (!before.resourceType().equals(request.resourceType())) throw invalid("Тип реестра нельзя изменить.");
        } else if (request.version() != null) throw invalid("Версия не задаётся при создании.");
        boolean isDefault = request.isDefault() != null ? request.isDefault() : before != null && before.isDefault();
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM saved_view WHERE user_id = ? AND resource_type = ?
                    AND lower(name) = lower(?) AND (?::uuid IS NULL OR id <> ?::uuid))
                """, Boolean.class, owner, request.resourceType(), name, id, id)))
            throw new ApiException(HttpStatus.CONFLICT, "SAVED_VIEW_NAME_EXISTS", "Представление с таким названием уже существует.");
        if (before == null) {
            if (jdbc.queryForObject("SELECT count(*) FROM saved_view WHERE user_id = ? AND resource_type = ?",
                    Long.class, owner, request.resourceType()) >= 50)
                throw new ApiException(HttpStatus.CONFLICT, "SAVED_VIEW_LIMIT", "Можно сохранить не более 50 представлений одного реестра.");
            id = UUID.randomUUID();
            if (isDefault) clearOtherDefault(owner, request.resourceType(), id);
            jdbc.update("""
                    INSERT INTO saved_view(id, user_id, resource_type, name, configuration, is_default, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?::jsonb, ?, now(), now())
                    """, id, owner, request.resourceType(), name, json.writeValueAsString(settings), isDefault);
        } else {
            if (isDefault) clearOtherDefault(owner, request.resourceType(), id);
            jdbc.update("""
                    UPDATE saved_view SET name = ?, configuration = ?::jsonb, is_default = ?, version = version + 1, updated_at = now()
                    WHERE id = ? AND user_id = ?
                    """, name, json.writeValueAsString(settings), isDefault, id, owner);
        }
        var after = owned(owner, id);
        event(owner, id, before == null ? "SAVED_VIEW_CREATED" : "SAVED_VIEW_UPDATED", before, after);
        return after;
    }

    @Transactional
    public void delete(UUID owner, UUID id, int version) {
        jdbc.queryForObject("SELECT id FROM app_user WHERE id = ? FOR UPDATE", UUID.class, owner);
        var before = owned(owner, id);
        version(before, version);
        jdbc.update("DELETE FROM saved_view WHERE id = ? AND user_id = ?", id, owner);
        event(owner, id, "SAVED_VIEW_DELETED", before, null);
    }

    private View owned(UUID owner, UUID id) {
        return jdbc.query("SELECT * FROM saved_view WHERE id = ? AND user_id = ?", this::map, id, owner)
                .stream().findFirst().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SAVED_VIEW_NOT_FOUND", "Представление не найдено."));
    }

    private void clearOtherDefault(UUID owner, String resource, UUID selected) {
        var previous = jdbc.query("SELECT * FROM saved_view WHERE user_id = ? AND resource_type = ? AND is_default AND id <> ?",
                this::map, owner, resource, selected);
        for (var before : previous) {
            jdbc.update("UPDATE saved_view SET is_default = false, version = version + 1, updated_at = now() WHERE id = ? AND user_id = ?",
                    before.id(), owner);
            event(owner, before.id(), "SAVED_VIEW_DEFAULT_CLEARED", before, owned(owner, before.id()));
        }
    }

    private void version(View view, Integer expected) {
        if (expected == null || expected < 0) throw invalid("Укажите версию представления.");
        if (view.version() != expected) throw new ApiException(HttpStatus.CONFLICT, "SAVED_VIEW_VERSION_CONFLICT",
                "Представление изменено в другой вкладке. Обновите список перед повторным сохранением.");
    }

    private void resource(String resource) {
        if (!"UUTES".equals(resource) && !"DEVICES".equals(resource)) throw invalid("Тип реестра не поддерживается.");
    }

    static Map<String, Object> settings(String resource, Map<String, Object> source) {
        if (source == null) throw invalid("Укажите настройки представления.");
        var allowed = "UUTES".equals(resource) ? Set.of("q", "zhes", "rso", "operationalState", "readiness", "communicationState", "issueState", "uuteSort", "reviewState", "direction", "density", "hiddenColumns", "columnOrder", "columnWidths", "collapsedGroups") : Set.of("q", "type", "verificationFrom", "verificationTo", "verificationState", "attached", "attachmentState", "direction", "density", "hiddenColumns", "columnOrder", "columnWidths");
        if (!allowed.containsAll(source.keySet())) throw invalid("Настройки содержат неподдерживаемые поля.");
        var result = new LinkedHashMap<String, Object>();
        if (source.get("q") != null) {
            if (!(source.get("q") instanceof String q) || q.length() > 300) throw invalid("Поисковая строка должна содержать не более 300 символов.");
            if (!q.strip().isEmpty()) result.put("q", q.strip());
        }
        for(var key:List.of("zhes","rso","type","verificationFrom","verificationTo","verificationState",
                "operationalState","readiness","communicationState","issueState","uuteSort")) {
            if(source.get(key)!=null) {
                if(!(source.get(key) instanceof String value) || value.length()>300) throw invalid("Неверный справочный фильтр.");
                if(!value.strip().isEmpty()) result.put(key,value.strip());
            }
        }
        if ("UUTES".equals(resource)) {
            new UuteWorkFilter((String) result.get("operationalState"), (String) result.get("readiness"),
                    (String) result.get("communicationState"), (String) result.get("issueState"));
            UuteSort.parse((String) result.get("uuteSort"));
        }
        if("DEVICES".equals(resource)) VerificationFilter.parse((String)result.get("verificationFrom"),
                (String)result.get("verificationTo"),(String)result.get("verificationState"));
        if (source.get("reviewState") != null) {
            var state = source.get("reviewState");
            if (!"REVIEWED".equals(state) && !"AMBIGUOUS".equals(state)) throw invalid("Неверное состояние сопоставления.");
            result.put("reviewState", state);
        }
        if (source.get("attached") != null) {
            if (!(source.get("attached") instanceof Boolean)) throw invalid("Фильтр размещения должен быть логическим значением.");
            result.put("attached", source.get("attached"));
        }
        if (source.get("attachmentState") != null) {
            if (!(source.get("attachmentState") instanceof String state)) throw invalid("Неверное состояние привязок.");
            result.put("attachmentState", AttachmentState.parse(state, (Boolean) source.get("attached")).name());
        }
        if (source.get("direction") != null) {
            var direction = source.get("direction");
            if (!"asc".equals(direction) && !"desc".equals(direction)) throw invalid("Неверное направление сортировки.");
            result.put("direction", direction);
        }
        if (source.get("density") != null) {
            var density = source.get("density");
            if (!"COMPACT".equals(density) && !"COMFORTABLE".equals(density)) throw invalid("Неверная плотность строк.");
            result.put("density", density);
        }
        var columns = "UUTES".equals(resource)
                    ? Set.of("ordinal", "zhes", "rso", "operationalState", "readiness", "communicationState", "deviceCount", "reviewState", "calculatorNumber", "calculatorType", "siCode",
                        "contractNumber", "settlementCenter", "rawSheetAddress", "gupTekAddress", "twoKAddress", "twoKHeatCenterType",
                        "eircErpAddress", "node", "scheme", "mappingSource", "reviewedAt", "sourceUpdatedAt", "sheetSource", "version", "issueFaultSummary", "issueRequiredAction", "issueVerificationResult", "issueMaterialNeed", "issueRequiredEquipment", "issueProcurementStatus", "issueWorkDateSummary")
                    : Set.of("serial", "type", "address", "verification", "attachmentCount");
        var legacyIdentity = "UUTES".equals(resource) ? Set.of("ordinal", "zhes", "rso") : Set.<String>of();
        if (source.get("collapsedGroups") != null) {
            var groups = Set.of("calculator", "reference", "topology", "provenance", "issues", "operations");
            if (!(source.get("collapsedGroups") instanceof List<?> collapsed) || collapsed.size() > groups.size()
                    || collapsed.stream().anyMatch(value -> !(value instanceof String) || !groups.contains(value))
                    || new HashSet<>(collapsed).size() != collapsed.size()) throw invalid("Неверный список свёрнутых групп.");
            result.put("collapsedGroups", List.copyOf(collapsed));
        }
        if (source.get("hiddenColumns") != null) {
            if (!(source.get("hiddenColumns") instanceof java.util.List<?> hidden)
                    || hidden.size() > columns.size() || hidden.stream().anyMatch(value -> !(value instanceof String) || !columns.contains(value))
                    || new java.util.HashSet<>(hidden).size() != hidden.size())
                throw invalid("Неверный список скрытых столбцов. Столбцы идентичности обязательны.");
            result.put("hiddenColumns", hidden.stream().filter(value -> !legacyIdentity.contains(value)).toList());
        }
        if (source.get("columnOrder") != null) {
            if (!(source.get("columnOrder") instanceof java.util.List<?> order)
                    || order.size() > columns.size() || order.stream().anyMatch(value -> !(value instanceof String) || !columns.contains(value))
                    || new HashSet<>(order).size() != order.size()
                    || ("DEVICES".equals(resource) && !order.isEmpty() && order.size() != columns.size()))
                throw invalid("Порядок содержит неизвестные или повторяющиеся столбцы; для приборов укажите все необязательные столбцы.");
            result.put("columnOrder", order.stream().filter(value -> !legacyIdentity.contains(value)).toList());
        }
        if (source.get("columnWidths") != null) {
            if (!(source.get("columnWidths") instanceof Map<?, ?> widths) || !columns.containsAll(widths.keySet())
                    || widths.values().stream().anyMatch(width -> !(width instanceof Integer value) || value < 80 || value > 600))
                throw invalid("Ширина необязательных столбцов должна быть целым числом от 80 до 600 пикселей.");
            var retainedWidths = new LinkedHashMap<String, Object>();
            widths.forEach((key, width) -> { if (!legacyIdentity.contains(key)) retainedWidths.put((String) key, width); });
            result.put("columnWidths", Map.copyOf(retainedWidths));
        }
        return result;
    }

    private static ApiException invalid(String message) { return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_SAVED_VIEW", message); }

    private View map(ResultSet rs, int row) throws SQLException {
        var settings = json.readValue(rs.getString("configuration"), new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
        return new View(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("resource_type"),
                settings, rs.getInt("version"), rs.getTimestamp("updated_at").toInstant(), rs.getBoolean("is_default"));
    }

    private void event(UUID owner, UUID id, String type, View before, View after) {
        var now = Instant.now();
        history.record(new HistoryWriter.Change("SAVED_VIEW", id, type, "APPLICATION", owner,
                now, "EXACT", null, now, before, after, null,
                Map.of("userId", owner, "viewId", id)));
    }
}
