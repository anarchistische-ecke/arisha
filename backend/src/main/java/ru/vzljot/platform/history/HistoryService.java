package ru.vzljot.platform.history;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import ru.vzljot.platform.operations.OperationalProfileFields;
import ru.vzljot.platform.issues.IssueFields;

/** Read boundary: explicitly supported events only, with personal operations owner-scoped. */
@Service
@PreAuthorize("hasAuthority('inventory.read')")
public class HistoryService {
    static final List<String> DEVICE_FIELDS = List.of("externalDeviceId", "name", "serial", "externalTypeId", "typeName", "active", "attachments");
    static final List<String> VIEW_FIELDS = List.of("name", "resourceType", "configuration", "version", "isDefault");
    static final List<String> UUTE_FIELDS = java.util.stream.Stream.concat(java.util.stream.Stream.of("nodeId", "sourceRow", "reviewState", "version"),OperationalProfileFields.NAMES.stream()).toList();
    static final List<String> DICTIONARY_FIELDS = List.of("dictionary","code","label","active","version");
    static final List<String> ISSUE_FIELDS = java.util.stream.Stream.concat(IssueFields.AUDIT.stream(),java.util.stream.Stream.of("commentId","commentBody","workLog")).toList();
    static final Set<String> EVENT_TYPES = Set.of("SOURCE_FIRST_OBSERVED", "SOURCE_CHANGED", "SOURCE_NO_LONGER_OBSERVED", "SOURCE_REOBSERVED",
            "SAVED_VIEW_CREATED", "SAVED_VIEW_UPDATED", "SAVED_VIEW_DELETED", "SAVED_VIEW_DEFAULT_CLEARED",
            "READING_EXPORT_REQUESTED", "READING_EXPORT_SUCCEEDED", "READING_EXPORT_FAILED", "READING_EXPORT_CANCELLED",
            "READING_EXPORT_DOWNLOAD_REQUESTED", "DEVICE_LIST_EXPORT_DOWNLOADED", "UUTE_BASELINE_IMPORTED", "UUTE_OPERATIONAL_PROFILE_CHANGED", "OPERATIONAL_DICTIONARY_CHANGED",
            "INVENTORY_EXPORT_REQUESTED", "INVENTORY_EXPORT_SUCCEEDED", "INVENTORY_EXPORT_FAILED", "INVENTORY_EXPORT_CANCELLED", "INVENTORY_EXPORT_DOWNLOAD_REQUESTED",
            "ISSUE_CREATED","ISSUE_UPDATED","ISSUE_STATE_CHANGED","ISSUE_COMMENT_ADDED","SHEET_SHADOW_CONFLICT_RESOLVED","DEVICE_REASSIGNED");
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public HistoryService(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }

    public record Filter(String entityType, UUID entityId, String source, String eventType, String actor,
                         String precision, Instant from, Instant to, String changedField) {}
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record Page(List<Event> items, String nextCursor) {}
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record Event(UUID id, String entityType, UUID entityId, String eventType, String source,
                        UUID actorUserId, String actorName, String precision, Instant occurredAt,
                        Instant observedAfter, Instant observedAt, List<String> changedFields,
                        JsonNode beforeValues, JsonNode afterValues, JsonNode details) {}

    public Page list(UUID owner, Filter filter, String cursor, int limit) {
        if (owner == null) throw new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Необходима учётная запись приложения.");
        allowed(filter.entityType(), Set.of("DEVICE", "UUTE", "ISSUE", "OPERATIONAL_DICTIONARY", "SAVED_VIEW", "READING_EXPORT", "DEVICE_LIST_EXPORT", "INVENTORY_EXPORT"));
        allowed(filter.source(), Set.of("APPLICATION", "VZLJOT_EXTERNAL"));
        allowed(filter.eventType(), EVENT_TYPES);
        allowed(filter.actor(), Set.of("ME", "UNKNOWN"));
        allowed(filter.precision(), Set.of("EXACT", "OBSERVATION_ONLY"));
        var fields = new HashSet<>(DEVICE_FIELDS); fields.addAll(VIEW_FIELDS); fields.addAll(UUTE_FIELDS); fields.addAll(DICTIONARY_FIELDS);
        fields.addAll(ISSUE_FIELDS);
        allowed(filter.changedField(), fields);
        if (limit < 1 || limit > 100 || (filter.from() != null && filter.to() != null && !filter.from().isBefore(filter.to())))
            throw invalid("Укажите размер страницы от 1 до 100 и возрастающий интервал дат.");
        String scope = Sha256.hex(owner + "|" + filter);
        var sql = new StringBuilder("""
                SELECT e.*, u.display_name AS actor_name FROM change_event e
                LEFT JOIN app_user u ON u.id=e.actor_user_id
                WHERE ((e.entity_type='DEVICE' AND e.source='VZLJOT_EXTERNAL' AND e.precision='OBSERVATION_ONLY'
                         AND e.event_type IN ('SOURCE_FIRST_OBSERVED','SOURCE_CHANGED','SOURCE_NO_LONGER_OBSERVED','SOURCE_REOBSERVED'))
                    OR (e.entity_type='DEVICE' AND e.source='APPLICATION' AND e.event_type='DEVICE_REASSIGNED'
                        AND e.precision IN ('EXACT','OBSERVATION_ONLY') AND e.actor_user_id=?)
                    OR (e.entity_type='UUTE' AND e.source='APPLICATION' AND e.precision='EXACT'
                        AND e.event_type IN ('UUTE_BASELINE_IMPORTED','UUTE_OPERATIONAL_PROFILE_CHANGED','SHEET_SHADOW_CONFLICT_RESOLVED'))
                    OR (e.entity_type='OPERATIONAL_DICTIONARY' AND e.source='APPLICATION' AND e.precision='EXACT'
                        AND e.event_type='OPERATIONAL_DICTIONARY_CHANGED')
                    OR (e.entity_type='ISSUE' AND e.source='APPLICATION' AND e.precision='EXACT'
                        AND e.event_type IN ('ISSUE_CREATED','ISSUE_UPDATED','ISSUE_STATE_CHANGED','ISSUE_COMMENT_ADDED','SHEET_SHADOW_CONFLICT_RESOLVED'))
                    OR (e.source='APPLICATION' AND e.precision='EXACT' AND e.actor_user_id=?
                        AND ((e.entity_type='SAVED_VIEW' AND e.event_type IN ('SAVED_VIEW_CREATED','SAVED_VIEW_UPDATED','SAVED_VIEW_DELETED','SAVED_VIEW_DEFAULT_CLEARED'))
                          OR (e.entity_type='READING_EXPORT' AND e.event_type IN ('READING_EXPORT_REQUESTED','READING_EXPORT_SUCCEEDED','READING_EXPORT_FAILED','READING_EXPORT_CANCELLED','READING_EXPORT_DOWNLOAD_REQUESTED'))
                          OR (e.entity_type='DEVICE_LIST_EXPORT' AND e.event_type='DEVICE_LIST_EXPORT_DOWNLOADED')
                          OR (e.entity_type='INVENTORY_EXPORT' AND e.event_type IN ('INVENTORY_EXPORT_REQUESTED','INVENTORY_EXPORT_SUCCEEDED','INVENTORY_EXPORT_FAILED','INVENTORY_EXPORT_CANCELLED','INVENTORY_EXPORT_DOWNLOAD_REQUESTED')))))
                """);
        var args = new ArrayList<Object>(); args.add(owner); args.add(owner);
        condition(sql, args, "e.entity_type", filter.entityType());
        condition(sql, args, "e.entity_id", filter.entityId());
        condition(sql, args, "e.source", filter.source());
        condition(sql, args, "e.event_type", filter.eventType());
        condition(sql, args, "e.precision", filter.precision());
        if ("ME".equals(filter.actor())) condition(sql, args, "e.actor_user_id", owner);
        if ("UNKNOWN".equals(filter.actor())) sql.append(" AND e.actor_user_id IS NULL");
        if (filter.from() != null) { sql.append(" AND e.observed_at>=?"); args.add(Timestamp.from(filter.from())); }
        if (filter.to() != null) { sql.append(" AND e.observed_at<?"); args.add(Timestamp.from(filter.to())); }
        if (filter.changedField() != null) {
            // Parameterized field code; fields absent from both states (or explicit nulls) are unchanged.
            sql.append(" AND (coalesce(e.before_values->?, 'null'::jsonb) IS DISTINCT FROM coalesce(e.after_values->?, 'null'::jsonb)");
            args.add(filter.changedField()); args.add(filter.changedField());
            if ("attachments".equals(filter.changedField())) {
                sql.append(" OR (e.event_type='DEVICE_REASSIGNED' AND jsonb_typeof(e.before_values)='array'"
                    + " AND e.before_values IS DISTINCT FROM e.after_values)");
            }
            sql.append(")");
        }
        if (cursor != null) {
            try {
                String prefix = "v1." + scope + ".";
                if (cursor.length() > 512 || !cursor.startsWith(prefix)) throw new IllegalArgumentException();
                var parts = new String(Base64.getUrlDecoder().decode(cursor.substring(prefix.length())), StandardCharsets.UTF_8).split("\\|", -1);
                if (parts.length != 2) throw new IllegalArgumentException();
                sql.append(" AND (e.observed_at,e.id)<(?,?)");
                args.add(Timestamp.from(Instant.parse(parts[0]))); args.add(UUID.fromString(parts[1]));
            } catch (RuntimeException error) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CURSOR", "Курсор истории недействителен. Начните с первой страницы.");
            }
        }
        sql.append(" ORDER BY e.observed_at DESC,e.id DESC LIMIT ?"); args.add(limit + 1);
        var rows = jdbc.query(sql.toString(), this::event, args.toArray());
        var page = rows.stream().limit(limit).toList();
        String next = null;
        if (rows.size() > limit) {
            var last = page.getLast();
            next = "v1." + scope + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(
                    (last.observedAt() + "|" + last.id()).getBytes(StandardCharsets.UTF_8));
        }
        return new Page(page, next);
    }

    private Event event(ResultSet rs, int row) throws SQLException {
        String entity = rs.getString("entity_type");
        var eventType = rs.getString("event_type");
        var before = state(entity, eventType, tree(rs.getString("before_values")));
        var after = state(entity, eventType, tree(rs.getString("after_values")));
        var fields = "DEVICE".equals(entity) ? DEVICE_FIELDS : "SAVED_VIEW".equals(entity) ? VIEW_FIELDS : "UUTE".equals(entity) ? UUTE_FIELDS : "ISSUE".equals(entity) ? ISSUE_FIELDS : "OPERATIONAL_DICTIONARY".equals(entity) ? DICTIONARY_FIELDS : List.<String>of();
        var changed = fields.stream().filter(field -> !Objects.equals(before == null ? null : before.get(field), after == null ? null : after.get(field))).toList();
        String precision = rs.getString("precision");
        return new Event(rs.getObject("id", UUID.class), entity, rs.getObject("entity_id", UUID.class), eventType,
                rs.getString("source"), rs.getObject("actor_user_id", UUID.class), rs.getString("actor_name"), precision,
                "EXACT".equals(precision) ? rs.getTimestamp("occurred_at").toInstant() : null,
                rs.getTimestamp("observed_after") == null ? null : rs.getTimestamp("observed_after").toInstant(),
                rs.getTimestamp("observed_at").toInstant(), changed, before, after,
                details(eventType,tree(rs.getString("metadata"))));
    }

    private JsonNode state(String entity, String eventType, JsonNode input) {
        if (input == null || input.isNull()) return null;
        if ("UUTE".equals(entity)) return pick(input, UUTE_FIELDS);
        if ("OPERATIONAL_DICTIONARY".equals(entity)) return pick(input, DICTIONARY_FIELDS);
        if ("ISSUE".equals(entity)) return pick(input, ISSUE_FIELDS);
        if ("DEVICE".equals(entity)) {
            var result = pick(input, DEVICE_FIELDS);
            var attachments = json.createArrayNode();
            var raw = input.get("attachments");
            if ("DEVICE_REASSIGNED".equals(eventType) && input.isArray()) {
                input.forEach(link -> {
                    var legacy = json.createObjectNode();
                    if (link.has("sourceLinkId")) legacy.set("externalAttachmentId", link.get("sourceLinkId"));
                    if (link.has("sourceNodeId")) legacy.set("externalNodeId", link.get("sourceNodeId"));
                    attachments.add(legacy);
                });
            } else if (raw != null && raw.isArray()) raw.forEach(a -> attachments.add(pick(a,
                    List.of("externalAttachmentId", "externalNodeId", "nodeName", "addressPath"))));
            result.set("attachments", attachments);
            return result;
        }
        if ("SAVED_VIEW".equals(entity)) {
            var result = pick(input, VIEW_FIELDS);
            var configuration = input.get("configuration");
            if (configuration != null && configuration.isObject()) {
                var settings = pick(configuration, List.of("q", "reviewState", "direction", "density", "hiddenColumns", "columnOrder", "attached", "attachmentState"));
                if (configuration.has("columnWidths")) settings.set("columnWidths", pick(configuration.get("columnWidths"),
                        List.of("ordinal", "zhes", "rso", "deviceCount", "reviewState", "serial", "type", "address", "verification", "attachmentCount")));
                result.set("configuration", settings);
            }
            return result;
        }
        return null; // Export payloads and future aggregate schemas are not exposed.
    }

    private tools.jackson.databind.node.ObjectNode pick(JsonNode input, List<String> keys) {
        var result = json.createObjectNode();
        if (input != null && input.isObject()) for (var key : keys) if (input.has(key)) result.set(key, input.get(key));
        return result;
    }
    private JsonNode details(String event,JsonNode input) {
        var result=pick(input,List.of("rows","sha256","format","code","state","artifactId","snapshotSha256","importId","reason","commandId"));
        var labels=input==null?null:input.get("valueLabels");
        var labelFields="UUTE_OPERATIONAL_PROFILE_CHANGED".equals(event)?OperationalProfileFields.DICTIONARIES
            : Set.of("ISSUE_CREATED","ISSUE_UPDATED","ISSUE_STATE_CHANGED","ISSUE_COMMENT_ADDED").contains(event)?Set.of("categoryCode","procurementCode","assigneeId"):Set.<String>of();
        if(labelFields.contains("assigneeId") && input!=null) {
            var number=input.get("issueNumber");if(number!=null && number.isIntegralNumber())result.set("issueNumber",number);
            var uute=input.get("uuteId");if(uute!=null && uute.isString())try {UUID.fromString(uute.asText());result.set("uuteId",uute);}catch(IllegalArgumentException ignored) {}
        }
        if(!labelFields.isEmpty() && labels!=null && labels.isObject()) {
            var safe=json.createObjectNode();
            for(var side:List.of("before","after")) {
                var values=labels.get(side);var selected=json.createObjectNode();
                if(values!=null && values.isObject())for(var field:labelFields) {
                    var value=values.get(field);
                    if(value!=null && value.isString() && value.asText().length()<=300)selected.set(field,value);
                }
                safe.set(side,selected);
            }
            result.set("valueLabels",safe);
        }
        return result;
    }
    private JsonNode tree(String value) { return value == null ? null : json.readTree(value); }
    private static void condition(StringBuilder sql, List<Object> args, String column, Object value) {
        if (value != null) { sql.append(" AND ").append(column).append("=?"); args.add(value); }
    }
    private static void allowed(String value, Set<String> values) { if (value != null && !values.contains(value)) throw invalid("Неподдерживаемый фильтр истории."); }
    private static ApiException invalid(String message) { return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", message); }
}
