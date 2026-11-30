package ru.vzljot.platform.sheetbridge;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.issues.IssueFields;
import ru.vzljot.platform.issues.IssuePolicy;
import ru.vzljot.platform.issues.IssueService;
import ru.vzljot.platform.operations.OperationalActorGuard;
import ru.vzljot.platform.operations.OperationalProfileFields;
import ru.vzljot.platform.operations.OperationalProfileService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnProperty(name = "app.sheet-shadow.enabled", havingValue = "true")
@PreAuthorize("hasAuthority('integrations.manage')")
class SheetShadowIntake {
    private static final int MAX_BATCH_ROWS = 500;
    private static final int MAX_LOG_ROW = 100_001;
    private static final long MAX_RETAINED_BYTES = 64L * 1024 * 1024;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;
    private final OperationalActorGuard actors;
    private final OperationalProfileService profiles;
    private final IssueService issues;
    private final String workbookId;
    private final int eventTabId;
    private final Map<Integer, Kind> sourceTabs;
    private final boolean allowActorEmail;

    SheetShadowIntake(JdbcTemplate jdbc, ObjectMapper json, Clock clock, OperationalActorGuard actors,
            OperationalProfileService profiles, IssueService issues,
            @Value("${app.sheet-shadow.workbook-id:}") String workbookId,
            @Value("${app.sheet-shadow.event-tab-id:-1}") int eventTabId,
            @Value("${app.sheet-shadow.uute-tab-id:-1}") int uuteTabId,
            @Value("${app.sheet-shadow.issue-tab-id:-1}") int issueTabId,
            @Value("${app.sheet-shadow.allow-actor-email:false}") boolean allowActorEmail) {
        if (!workbookId.matches("[A-Za-z0-9_-]{10,128}") || eventTabId < 0
                || uuteTabId < -1 || issueTabId < -1 || uuteTabId == issueTabId
                || uuteTabId == eventTabId || issueTabId == eventTabId) {
            throw new IllegalArgumentException("Invalid Sheet shadow workbook configuration");
        }
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.actors = actors;
        this.profiles = profiles;
        this.issues = issues;
        this.workbookId = workbookId;
        this.eventTabId = eventTabId;
        this.allowActorEmail = allowActorEmail;
        var tabs = new HashMap<Integer, Kind>();
        if (uuteTabId >= 0) tabs.put(uuteTabId, Kind.UUTE);
        if (issueTabId >= 0) tabs.put(issueTabId, Kind.ISSUE);
        this.sourceTabs = Map.copyOf(tabs);
    }

    public Checkpoint status() {
        return checkpoint(false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 15)
    public ConflictPage conflicts(int afterLogRow, int limit) {
        if (afterLogRow < 1 || afterLogRow > MAX_LOG_ROW || limit < 1 || limit > 25) {
            throw invalid();
        }
        var rows = SheetShadowConflictRows.list(jdbc, json, workbookId, eventTabId, afterLogRow, limit + 1);
        var items = rows.stream().limit(limit).map(row -> {
            var event = row.event();
            return new Conflict(row.logRow(), event.eventId(), row.kind(), row.state(), event.tabId(),
                event.sourceRow(), event.sourceColumn(), event.recordId(), event.fieldCode(),
                event.baseVersion(), row.versionAtIntake(), event.oldValueKnown(), event.oldRawValue(),
                event.newRawValue(), event.newValueSource(), event.observedAt(), row.ingestedAt(),
                allowActorEmail ? event.actorEmail() : null, applicationValue(row.kind(), event));
        }).toList();
        return new ConflictPage(items, rows.size() > limit ? items.getLast().logRow() : null);
    }

    @Transactional(timeout = 30)
    public IntakeResult ingest(AuthenticatedUser actor, int firstLogRow, JsonNode rows) {
        actors.lock(actor, "integrations.manage");
        if (rows == null || !rows.isArray() || rows.isEmpty() || rows.size() > MAX_BATCH_ROWS
                || firstLogRow < 2 || firstLogRow > MAX_LOG_ROW + 1 - rows.size()) {
            throw invalid();
        }
        var observations = new ArrayList<Observation>();
        try {
            for (JsonNode row : rows) {
                var event = SheetEditEvent.decode(row);
                var kind = sourceTabs.get(event.tabId());
                if (!workbookId.equals(event.workbookId()) || kind == null
                        || (!allowActorEmail && event.actorEmail() != null)
                        || !kind.allows(event.fieldCode())) throw invalid();
                String payload = json.writeValueAsString(event);
                observations.add(new Observation(event, kind, payload, Sha256.hex(payload)));
            }
        } catch (IllegalArgumentException rejectedEvent) {
            throw invalid();
        }

        jdbc.update("""
            INSERT INTO sheet_shadow_checkpoint(workbook_id,event_tab_id) VALUES (?,?)
            ON CONFLICT DO NOTHING
            """, workbookId, eventTabId);
        var before = checkpoint(true);
        if (firstLogRow > before.lastLogRow() + 1) throw logConflict("SHEET_SHADOW_LOG_GAP");
        int last = before.lastLogRow();
        int replayed = 0;
        long retained = before.retainedBytes();
        var states = new EnumMap<State, Integer>(State.class);
        var versions = new HashMap<RecordKey, Current>();
        var ingestedAt = Timestamp.from(clock.instant());

        for (var observation : observations) {
            int logRow = firstLogRow++;
            if (logRow <= before.lastLogRow()) {
                checkReplay(logRow, observation.hash());
                replayed++;
                continue;
            }
            var verdict = classify(observation, versions);
            retained += observation.payload().getBytes(StandardCharsets.UTF_8).length;
            if (retained > MAX_RETAINED_BYTES) {
                throw new ApiException(HttpStatus.CONFLICT, "SHEET_SHADOW_STORAGE_LIMIT",
                    "Достигнут предел хранения наблюдений стенда Google Таблиц.");
            }
            jdbc.update("""
                INSERT INTO sheet_shadow_observation(workbook_id,event_tab_id,log_row,event_id,
                    payload_sha256,payload,target_kind,state,current_version,ingested_at,ingested_by)
                VALUES (?,?,?,?,?,?::jsonb,?,?,?,?,?)
                """, workbookId, eventTabId, logRow, observation.event().eventId(), observation.hash(),
                observation.payload(), observation.kind().name(), verdict.state().name(), verdict.version(),
                ingestedAt, actor.userId());
            states.merge(verdict.state(), 1, Integer::sum);
            last = logRow;
        }
        if (last > before.lastLogRow()) {
            jdbc.update("""
                UPDATE sheet_shadow_checkpoint SET last_log_row=?,retained_bytes=?
                WHERE workbook_id=? AND event_tab_id=?
                """, last, retained, workbookId, eventTabId);
        }
        return new IntakeResult(last, last - before.lastLogRow(), replayed, Map.copyOf(states));
    }

    private Checkpoint checkpoint(boolean lock) {
        return jdbc.query("""
            SELECT last_log_row,retained_bytes FROM sheet_shadow_checkpoint
            WHERE workbook_id=? AND event_tab_id=?
            """ + (lock ? " FOR UPDATE" : ""),
            (rs, row) -> new Checkpoint(rs.getInt(1), rs.getLong(2)), workbookId, eventTabId)
            .stream().findFirst().orElse(new Checkpoint(1, 0));
    }

    private void checkReplay(int logRow, String hash) {
        var hashes = jdbc.queryForList("""
            SELECT payload_sha256 FROM sheet_shadow_observation WHERE workbook_id=? AND event_tab_id=? AND log_row=?
            """, String.class, workbookId, eventTabId, logRow);
        if (hashes.size() != 1 || !hash.equals(hashes.getFirst())) {
            throw logConflict("SHEET_SHADOW_LOG_CHANGED");
        }
    }

    private Verdict classify(Observation observation, Map<RecordKey, Current> versions) {
        var event = observation.event();
        var hashes = jdbc.queryForList("""
            SELECT payload_sha256 FROM sheet_shadow_observation WHERE workbook_id=? AND event_tab_id=? AND event_id=?
            ORDER BY log_row LIMIT 1
            """, String.class, workbookId, eventTabId, event.eventId());
        if (!hashes.isEmpty()) {
            if (!observation.hash().equals(hashes.getFirst())) throw logConflict("SHEET_SHADOW_EVENT_CHANGED");
            return new Verdict(State.DUPLICATE_EVENT, null);
        }
        if (event.bindingState() == SheetEditEvent.BindingState.UNBOUND) return new Verdict(State.UNBOUND, null);
        if (event.newValueSource() == SheetEditEvent.ValueSource.CELL_FORMULA) return new Verdict(State.FORMULA, null);
        var current = versions.computeIfAbsent(new RecordKey(observation.kind(), event.recordId()), this::current);
        if (current.version() == null) return new Verdict(State.TARGET_MISSING, null);
        if (!current.editable()) return new Verdict(State.TARGET_NOT_EDITABLE, current.version());
        int comparison = Integer.compare(event.baseVersion(), current.version());
        State state = comparison < 0 ? State.STALE_BASE : comparison > 0 ? State.BASE_AHEAD : State.VERSION_MATCH;
        return new Verdict(state, current.version());
    }

    private Current current(RecordKey key) {
        if (key.kind() == Kind.UUTE) {
            return profiles.find(key.id()).map(profile -> new Current(profile.version(), profile.editable()))
                .orElse(new Current(null, false));
        }
        return issues.find(key.id()).map(issue -> new Current(issue.version(), !IssuePolicy.terminal(issue.state())))
            .orElse(new Current(null, false));
    }

    private ApplicationValue applicationValue(Kind kind, SheetEditEvent event) {
        if (event.recordId() == null) return null;
        if (kind == Kind.UUTE) {
            return profiles.find(event.recordId()).map(profile -> new ApplicationValue(profile.version(),
                profile.editable(), profile.fields().get(event.fieldCode()), profile.updatedBy(), profile.updatedAt()))
                .orElse(null);
        }
        return issues.find(event.recordId()).map(issue -> new ApplicationValue(issue.version(),
            !IssuePolicy.terminal(issue.state()), issue.fields().get(event.fieldCode()), issue.updatedBy(), issue.updatedAt()))
            .orElse(null);
    }

    static ApiException invalid() {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SHEET_SHADOW_INVALID",
            "Проверьте настройки стенда и формат событий Google Таблиц.");
    }

    private static ApiException logConflict(String code) {
        return new ApiException(HttpStatus.CONFLICT, code,
            "Журнал Google Таблиц изменился или содержит пропуски. Требуется сверка.");
    }

    enum Kind {
        UUTE, ISSUE;

        boolean allows(String code) {
            return this == UUTE
                ? OperationalProfileFields.NAMES.contains(code) && !code.equals("readinessReason")
                : IssueFields.EDITABLE.contains(code);
        }
    }

    enum State {
        VERSION_MATCH, STALE_BASE, BASE_AHEAD, TARGET_MISSING, TARGET_NOT_EDITABLE, UNBOUND, FORMULA, DUPLICATE_EVENT
    }

    record Checkpoint(int lastLogRow, long retainedBytes) {}
    record IntakeResult(int lastLogRow, int ingestedRows, int replayedRows, Map<State, Integer> states) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ConflictPage(List<Conflict> items, Integer nextAfterLogRow) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Conflict(int logRow, UUID eventId, Kind targetKind, State stateAtIntake,
        int sourceTabId, int sourceRow, int sourceColumn, UUID recordId, String fieldCode, Integer baseVersion,
        Integer versionAtIntake, boolean oldValueKnown, String oldRawValue, String incomingRawValue,
        SheetEditEvent.ValueSource incomingValueSource, Instant observedAt, Instant ingestedAt, String sheetActorEmail,
        ApplicationValue currentApplication) {
        @Override public String toString() { return "Conflict[logRow=" + logRow + "]"; }
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ApplicationValue(int version, boolean editable, JsonNode value, UUID updatedBy, Instant updatedAt) {
        @Override public String toString() { return "ApplicationValue[version=" + version + "]"; }
    }
    private record Observation(SheetEditEvent event, Kind kind, String payload, String hash) {}
    private record RecordKey(Kind kind, UUID id) {}
    private record Current(Integer version, boolean editable) {}
    private record Verdict(State state, Integer version) {}
}
