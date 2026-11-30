package ru.vzljot.platform.sheetbridge;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import ru.vzljot.platform.history.HistoryWriter;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.issues.IssueFields;
import ru.vzljot.platform.issues.IssueModels;
import ru.vzljot.platform.issues.IssuePolicy;
import ru.vzljot.platform.issues.IssueService;
import ru.vzljot.platform.operations.OperationalActorGuard;
import ru.vzljot.platform.operations.OperationalProfileFields;
import ru.vzljot.platform.operations.OperationalProfileModels;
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
    private final HistoryWriter history;
    private final SheetShadowProjection projection;
    private final SheetProjectionDecision projectionDecisions;
    private final String workbookId;
    private final int eventTabId;
    private final Map<Integer, Kind> sourceTabs;
    private final boolean allowActorEmail;
    private final boolean resolutionEnabled;

    SheetShadowIntake(JdbcTemplate jdbc, ObjectMapper json, Clock clock, OperationalActorGuard actors,
            OperationalProfileService profiles, IssueService issues, HistoryWriter history, SheetShadowProjection projection,
            SheetProjectionDecision projectionDecisions,
            @Value("${app.sheet-shadow.workbook-id:}") String workbookId,
            @Value("${app.sheet-shadow.event-tab-id:-1}") int eventTabId,
            @Value("${app.sheet-shadow.uute-tab-id:-1}") int uuteTabId,
            @Value("${app.sheet-shadow.issue-tab-id:-1}") int issueTabId,
            @Value("${app.sheet-shadow.allow-actor-email:false}") boolean allowActorEmail,
            @Value("${app.sheet-shadow.resolution-enabled:false}") boolean resolutionEnabled) {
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
        this.history = history;
        this.projection = projection;
        this.projectionDecisions = projectionDecisions;
        this.workbookId = workbookId;
        this.eventTabId = eventTabId;
        this.allowActorEmail = allowActorEmail;
        this.resolutionEnabled = resolutionEnabled;
        var tabs = new HashMap<Integer, Kind>();
        if (uuteTabId >= 0) tabs.put(uuteTabId, Kind.UUTE);
        if (issueTabId >= 0) tabs.put(issueTabId, Kind.ISSUE);
        this.sourceTabs = Map.copyOf(tabs);
    }

    public Checkpoint status() {
        return checkpoint(false);
    }

    @PreAuthorize("hasAuthority('integrations.manage') and hasAuthority('sheet_conflicts.resolve')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 15)
    public SheetProjectionDecision.Receipt projectionDecision(String workbook, int tab, UUID historyId) {
        requireResolutionEnabled();
        if (!workbookId.equals(workbook) || !sourceTabs.containsKey(tab)) throw invalid();
        var receipt = projectionDecisions.find(workbookId, eventTabId, tab, historyId);
        if (receipt == null || !sourceTabs.get(tab).name().equals(receipt.targetKind())
                || receipt.recordId() == null || !sourceTabs.get(tab).allows(receipt.fieldCode())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SHEET_SHADOW_DECISION_NOT_FOUND",
                "Решение для проекции Google Таблиц не найдено.");
        }
        return receipt;
    }

    @PreAuthorize("hasAuthority('sheets.intake')")
    public RunnerCheckpoint runnerStatus(String expectedWorkbook, int expectedEventTab) {
        requireRunnerTarget(expectedWorkbook, expectedEventTab);
        return new RunnerCheckpoint(workbookId, eventTabId, checkpoint(false).lastLogRow());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 20)
    @PreAuthorize("hasAnyAuthority('integrations.manage', 'sheets.reconcile')")
    public SheetShadowProjection.Comparison compareProjection(JsonNode body) {
        var tab = body == null ? null : body.path("tabId");
        if (body == null || !body.isObject() || body.size() != 4 || !tab.isIntegralNumber()
                || !tab.canConvertToInt() || !body.path("workbookId").isString()
                || !workbookId.equals(body.path("workbookId").asText())) throw invalid();
        var kind = sourceTabs.get(tab.intValue());
        if (kind == null) throw invalid();
        return projection.compare(workbookId, eventTabId, kind, tab.intValue(), body.path("fieldCodes"),
            body.path("rows"), resolutionEnabled);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 15)
    public ConflictPage conflicts(int afterLogRow, int limit) {
        if (afterLogRow < 1 || afterLogRow > MAX_LOG_ROW || limit < 1 || limit > 25) {
            throw invalid();
        }
        var rows = SheetShadowConflictRows.list(jdbc, json, workbookId, eventTabId, afterLogRow, limit + 1);
        var items = rows.stream().limit(limit).map(row -> {
            var event = row.event();
            var current = applicationValue(row.kind(), event);
            return new Conflict(row.logRow(), event.eventId(), row.kind(), row.state(), event.tabId(),
                event.sourceRow(), event.sourceColumn(), event.recordId(), event.fieldCode(),
                event.baseVersion(), row.versionAtIntake(), event.oldValueKnown(), event.oldRawValue(),
                event.newRawValue(), event.newValueSource(), event.observedAt(), row.ingestedAt(),
                allowActorEmail ? event.actorEmail() : null, current, row.resolution(), availableChoices(row, current));
        }).toList();
        return new ConflictPage(items, rows.size() > limit ? items.getLast().logRow() : null);
    }

    private List<Choice> availableChoices(SheetShadowConflictRows.Row row, ApplicationValue current) {
        var event = row.event();
        if (!resolutionEnabled || row.resolution() != null || current == null
                || sourceTabs.get(event.tabId()) != row.kind() || !row.kind().allows(event.fieldCode())) return List.of();
        if (!current.editable()) return List.of(Choice.KEEP_APPLICATION);
        return canUseSheet(row.kind(), event)
            ? List.of(Choice.KEEP_APPLICATION, Choice.USE_SHEET, Choice.USE_CORRECTED)
            : List.of(Choice.KEEP_APPLICATION, Choice.USE_CORRECTED);
    }

    @PreAuthorize("hasAuthority('integrations.manage') and hasAuthority('sheet_conflicts.resolve')")
    @Transactional(timeout = 20)
    public Resolution resolve(AuthenticatedUser actor, int logRow, JsonNode body) {
        requireResolutionEnabled();
        actors.lock(actor, "integrations.manage");
        actors.lock(actor, "sheet_conflicts.resolve");
        if (logRow < 2 || logRow > MAX_LOG_ROW) throw invalid();
        var request = resolutionRequest(body);
        var hash = Sha256.hex(json.writeValueAsString(request));
        // Serialize decisions for this log without acquiring an UPDATE lock on immutable observations.
        checkpoint(true);
        var row = SheetShadowConflictRows.find(jdbc, json, workbookId, eventTabId, logRow);
        if (row == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SHEET_SHADOW_CONFLICT_NOT_FOUND",
                "Конфликт Google Таблиц не найден.");
        }
        var prior = row.resolution();
        if (prior != null) {
            if (prior.resolvedBy().equals(actor.userId()) && hash.equals(row.requestHash())) return prior;
            throw ApiException.conflict("SHEET_SHADOW_ALREADY_RESOLVED", "По этому событию уже принято решение.", prior);
        }
        var event = row.event();
        if (event.recordId() == null || sourceTabs.get(event.tabId()) != row.kind()
                || !row.kind().allows(event.fieldCode())) throw notResolvable();
        var before = lockVersion(row.kind(), event.recordId(), event.fieldCode(), request.expectedVersion());
        var sheetValue = canUseSheet(row.kind(), event) ? event.newRawValue() : null;
        var after = applyResolution(actor, row.kind(), event.recordId(), event.fieldCode(), sheetValue, request, before);
        var at = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var historyEvent = history.record(new HistoryWriter.Change(row.kind().name(), event.recordId(),
            "SHEET_SHADOW_CONFLICT_RESOLVED", "APPLICATION", actor.userId(), at, "EXACT", null, at,
            fieldValue(event.fieldCode(), before), fieldValue(event.fieldCode(), after),
            Map.of("sheetEventId", event.eventId(), "sheetObservedAt", event.observedAt(), "logRow", logRow,
                "choice", request.choice(), "field", event.fieldCode(), "reason", request.reason()), Map.of()));
        jdbc.update("""
            INSERT INTO sheet_shadow_resolution(workbook_id,event_tab_id,log_row,choice,request_sha256,
                version_before,version_after,resolved_by,resolved_at,history_event_id)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """, workbookId, eventTabId, logRow, request.choice().name(), hash, before.version(), after.version(),
            actor.userId(), Timestamp.from(at), historyEvent);
        return new Resolution(request.choice(), before.version(), after.version(), actor.userId(), at, historyEvent);
    }

    @PreAuthorize("hasAuthority('integrations.manage') and hasAuthority('sheet_conflicts.resolve')")
    @Transactional(timeout = 25)
    public Resolution resolveDetected(AuthenticatedUser actor, JsonNode body) {
        requireResolutionEnabled();
        actors.lock(actor, "integrations.manage");
        actors.lock(actor, "sheet_conflicts.resolve");
        var finding = detection(body);
        var kind = sourceTabs.get(finding.tab());
        var decision = finding.decision();
        var fingerprint = Sha256.hex(json.writeValueAsString(List.of(finding.tab(), finding.id(), finding.field(),
            decision.expectedVersion(), finding.raw())));
        var requestHash = Sha256.hex(json.writeValueAsString(List.of(fingerprint, finding.row(), decision)));
        ensureCheckpoint();
        checkpoint(true);
        var prior = jdbc.query("""
            SELECT request_sha256,choice,version_before,version_after,resolved_by,resolved_at,history_event_id
            FROM sheet_shadow_detected_resolution
            WHERE workbook_id=? AND event_tab_id=? AND finding_sha256=?
            """, (rs, n) -> new DetectedReceipt(rs.getString(1),
                new Resolution(Choice.valueOf(rs.getString(2)), rs.getInt(3), rs.getInt(4),
                    rs.getObject(5, UUID.class), rs.getTimestamp(6).toInstant(), rs.getObject(7, UUID.class))),
            workbookId, eventTabId, fingerprint).stream().findFirst().orElse(null);
        if (prior != null) {
            if (prior.resolution().resolvedBy().equals(actor.userId()) && requestHash.equals(prior.requestHash())) {
                return prior.resolution();
            }
            throw ApiException.conflict("SHEET_SHADOW_ALREADY_RESOLVED", "По этому расхождению уже принято решение.",
                prior.resolution());
        }
        var before = lockVersion(kind, finding.id(), finding.field(), decision.expectedVersion());
        var sample = json.createObjectNode().put("row", finding.row()).put("recordId", finding.id().toString())
            .put("version", decision.expectedVersion());
        sample.putObject("cells").set(finding.field(), finding.observed());
        var comparison = projection.compare(workbookId, eventTabId, kind, finding.tab(),
            json.createArrayNode().add(finding.field()), json.createArrayNode().add(sample), false);
        var evidence = comparison.rows().getFirst().cells().get(finding.field());
        if (evidence == null || evidence.editEvidence() != SheetShadowProjection.EditEvidence.UNEXPLAINED_EDIT) {
            throw new ApiException(HttpStatus.CONFLICT, "SHEET_SHADOW_FINDING_CHANGED",
                "Расхождение изменилось или уже зарегистрировано. Выполните сверку повторно.");
        }
        var sheetValue = safeLiteral(kind, finding.field(), finding.raw()) ? finding.raw() : null;
        var after = applyResolution(actor, kind, finding.id(), finding.field(), sheetValue, decision, before);
        var at = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var historyEvent = history.record(new HistoryWriter.Change(kind.name(), finding.id(),
            "SHEET_SHADOW_CONFLICT_RESOLVED", "APPLICATION", actor.userId(), at, "EXACT", null, at,
            fieldValue(finding.field(), before), fieldValue(finding.field(), after),
            Map.of("evidenceSource", "RECONCILIATION_REVIEW", "findingSha256", fingerprint,
                "sheetTabId", finding.tab(), "sheetRow", finding.row(), "choice", decision.choice(),
                "field", finding.field(), "reason", decision.reason()), Map.of()));
        jdbc.update("""
            INSERT INTO sheet_shadow_detected_resolution(workbook_id,event_tab_id,finding_sha256,choice,request_sha256,
                observed_raw,version_before,version_after,resolved_by,resolved_at,history_event_id)
            VALUES (?,?,?,?,?,?,?,?,?,?,?)
            """, workbookId, eventTabId, fingerprint, decision.choice().name(), requestHash, finding.raw(), before.version(),
            after.version(), actor.userId(), Timestamp.from(at), historyEvent);
        return new Resolution(decision.choice(), before.version(), after.version(), actor.userId(), at, historyEvent);
    }

    private Detection detection(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 7 || !body.path("workbookId").isString()
                || !workbookId.equals(body.path("workbookId").asText())) {
            throw invalid();
        }
        var tab = body.path("tabId");
        var row = body.path("row");
        var field = body.path("fieldCode");
        var record = body.path("recordId");
        var observed = body.path("observed");
        if (!tab.isIntegralNumber() || !tab.canConvertToInt() || !row.isIntegralNumber() || !row.canConvertToInt()
                || row.intValue() < 2 || row.intValue() > MAX_LOG_ROW || !field.isString()
                || !record.isString() || record.asText().length() != 36
                || !observed.isNull() && (!observed.isObject() || observed.size() != 1
                    || !observed.path("stringValue").isString())) throw invalid();
        var kind = sourceTabs.get(tab.intValue());
        String raw = observed.isNull() ? "" : observed.path("stringValue").asText();
        if (kind == null || !kind.allows(field.asText()) || raw.length() > 50_000
                || raw.codePoints().anyMatch(value -> value == 0
                    || value >= Character.MIN_SURROGATE && value <= Character.MAX_SURROGATE)) throw invalid();
        UUID id;
        try {
            id = UUID.fromString(record.asText());
        } catch (IllegalArgumentException invalidId) {
            throw invalid();
        }
        if (!id.toString().equalsIgnoreCase(record.asText())) throw invalid();
        return new Detection(tab.intValue(), row.intValue(), id, field.asText(), observed, raw,
            resolutionRequest(body.path("decision")));
    }

    private ApplicationValue lockVersion(Kind kind, UUID id, String field, int version) {
        String lock = kind == Kind.UUTE ? "SELECT id FROM uute_binding WHERE id=? FOR UPDATE"
            : "SELECT id FROM issue WHERE id=? FOR UPDATE";
        if (jdbc.queryForList(lock, id).isEmpty()) throw notResolvable();
        var before = applicationValue(kind, id, field);
        if (before == null) throw notResolvable();
        if (before.version() != version) {
            throw ApiException.conflict("SHEET_SHADOW_VERSION_CONFLICT",
                "Запись изменилась. Сравните значения перед подтверждением.", before);
        }
        return before;
    }

    void requireResolutionEnabled() {
        if (!resolutionEnabled) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SHEET_SHADOW_RESOLUTION_DISABLED",
                "Разрешение конфликтов Google Таблиц отключено.");
        }
    }

    private static ResolutionRequest resolutionRequest(JsonNode body) {
        if (body == null || !body.isObject()) throw invalid();
        var choice = body.path("choice");
        var version = body.path("expectedVersion");
        var reason = body.path("reason");
        if (!choice.isString() || !version.isIntegralNumber() || !version.canConvertToInt()
                || version.intValue() < 0 || !reason.isString() || reason.asText().isBlank()
                || reason.asText().length() > 2_000 || reason.asText().indexOf('\0') >= 0) throw invalid();
        Choice selected;
        try {
            selected = Choice.valueOf(choice.asText());
        } catch (IllegalArgumentException unknown) {
            throw invalid();
        }
        var corrected = body.get("correctedValue");
        boolean hasCorrection = selected == Choice.USE_CORRECTED;
        if (body.size() != (hasCorrection ? 4 : 3) || hasCorrection != (corrected != null)) throw invalid();
        if (hasCorrection && !corrected.isValueNode()
                && !(corrected.isArray() && corrected.valueStream().allMatch(JsonNode::isString))) throw invalid();
        return new ResolutionRequest(selected, version.intValue(), reason.asText().strip(), corrected);
    }

    private ApplicationValue applyResolution(AuthenticatedUser actor, Kind kind, UUID id, String field,
            String sheetValue, ResolutionRequest request, ApplicationValue before) {
        if (request.choice() == Choice.KEEP_APPLICATION) return before;
        if (!before.editable()) throw notResolvable();
        var value = request.correctedValue();
        if (request.choice() == Choice.USE_SHEET) {
            if (sheetValue == null) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SHEET_SHADOW_CORRECTION_REQUIRED",
                    "Для этого события введите проверенное значение или сохраните значение приложения.");
            }
            value = json.valueToTree(sheetValue);
        }
        if (Objects.equals(value, before.value()) || value.isNull() && before.value() == null) return before;
        var changes = Map.of(field, value);
        var key = "sheet-resolution-" + UUID.randomUUID();
        if (kind == Kind.UUTE) {
            var updated = profiles.edit(actor, id, key,
                new OperationalProfileModels.Edit(before.version(), changes, request.reason()));
            return new ApplicationValue(updated.version(), updated.editable(), updated.fields().get(field),
                updated.updatedBy(), updated.updatedAt());
        }
        var updated = issues.edit(actor, id, key,
            new IssueModels.Edit(before.version(), changes, false, null, request.reason()));
        return new ApplicationValue(updated.version(), !IssuePolicy.terminal(updated.state()),
            updated.fields().get(field), updated.updatedBy(), updated.updatedAt());
    }

    private static boolean canUseSheet(Kind kind, SheetEditEvent event) {
        return event.newValueSource() == SheetEditEvent.ValueSource.EDIT_EVENT
            && safeLiteral(kind, event.fieldCode(), event.newRawValue());
    }

    static boolean safeLiteral(Kind kind, String field, String raw) {
        var text = kind == Kind.UUTE ? OperationalProfileFields.TEXT : IssueFields.TEXT;
        return text.containsKey(field) && !raw.isBlank() && !raw.stripLeading().startsWith("=")
            && raw.length() <= text.get(field);
    }

    private Map<String, Object> fieldValue(String fieldCode, ApplicationValue snapshot) {
        return Map.of("version", snapshot.version(), fieldCode,
            snapshot.value() == null ? json.getNodeFactory().nullNode() : snapshot.value());
    }

    private static ApiException notResolvable() {
        return new ApiException(HttpStatus.CONFLICT, "SHEET_SHADOW_NOT_RESOLVABLE",
            "Это событие нельзя разрешить для текущей записи.");
    }

    @Transactional(timeout = 30)
    public IntakeResult ingest(AuthenticatedUser actor, int firstLogRow, JsonNode rows) {
        actors.lock(actor, "integrations.manage");
        return ingestRows(actor.userId(), firstLogRow, rows);
    }

    @Transactional(timeout = 30)
    @PreAuthorize("hasAuthority('sheets.intake')")
    public IntakeResult ingestRunner(String expectedWorkbook, int expectedEventTab, int firstLogRow, JsonNode rows) {
        requireRunnerTarget(expectedWorkbook, expectedEventTab);
        return ingestRows(null, firstLogRow, rows);
    }

    private void requireRunnerTarget(String expectedWorkbook, int expectedEventTab) {
        if (!workbookId.equals(expectedWorkbook) || eventTabId != expectedEventTab) throw invalid();
    }

    private IntakeResult ingestRows(UUID administrator, int firstLogRow, JsonNode rows) {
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

        ensureCheckpoint();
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
                    payload_sha256,payload,target_kind,state,current_version,ingested_at,ingested_by,ingest_source)
                VALUES (?,?,?,?,?,?::jsonb,?,?,?,?,?,?)
                """, workbookId, eventTabId, logRow, observation.event().eventId(), observation.hash(),
                observation.payload(), observation.kind().name(), verdict.state().name(), verdict.version(),
                ingestedAt, administrator, administrator == null ? "STAGING_RUNNER" : "ADMINISTRATOR");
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

    private void ensureCheckpoint() {
        jdbc.update("""
            INSERT INTO sheet_shadow_checkpoint(workbook_id,event_tab_id) VALUES (?,?)
            ON CONFLICT DO NOTHING
            """, workbookId, eventTabId);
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
        return event.recordId() == null ? null : applicationValue(kind, event.recordId(), event.fieldCode());
    }

    private ApplicationValue applicationValue(Kind kind, UUID id, String field) {
        if (kind == Kind.UUTE) {
            return profiles.find(id).map(profile -> new ApplicationValue(profile.version(),
                profile.editable(), profile.fields().get(field), profile.updatedBy(), profile.updatedAt()))
                .orElse(null);
        }
        return issues.find(id).map(issue -> new ApplicationValue(issue.version(),
            !IssuePolicy.terminal(issue.state()), issue.fields().get(field), issue.updatedBy(), issue.updatedAt()))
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
    record RunnerCheckpoint(String workbookId, int eventTabId, int lastLogRow) {}
    record IntakeResult(int lastLogRow, int ingestedRows, int replayedRows, Map<State, Integer> states) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ConflictPage(List<Conflict> items, Integer nextAfterLogRow) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Conflict(int logRow, UUID eventId, Kind targetKind, State stateAtIntake,
        int sourceTabId, int sourceRow, int sourceColumn, UUID recordId, String fieldCode, Integer baseVersion,
        Integer versionAtIntake, boolean oldValueKnown, String oldRawValue, String incomingRawValue,
        SheetEditEvent.ValueSource incomingValueSource, Instant observedAt, Instant ingestedAt, String sheetActorEmail,
        ApplicationValue currentApplication, Resolution resolution, List<Choice> availableChoices) {
        @Override public String toString() { return "Conflict[logRow=" + logRow + "]"; }
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ApplicationValue(int version, boolean editable, JsonNode value, UUID updatedBy, Instant updatedAt) {
        @Override public String toString() { return "ApplicationValue[version=" + version + "]"; }
    }
    enum Choice { KEEP_APPLICATION, USE_SHEET, USE_CORRECTED }
    record Resolution(Choice choice, int versionBefore, int versionAfter, UUID resolvedBy, Instant resolvedAt,
        UUID historyEventId) {}
    private record ResolutionRequest(Choice choice, int expectedVersion, String reason, JsonNode correctedValue) {}
    private record Detection(int tab, int row, UUID id, String field, JsonNode observed, String raw,
        ResolutionRequest decision) {}
    private record DetectedReceipt(String requestHash, Resolution resolution) {}
    private record Observation(SheetEditEvent event, Kind kind, String payload, String hash) {}
    private record RecordKey(Kind kind, UUID id) {}
    private record Current(Integer version, boolean editable) {}
    private record Verdict(State state, Integer version) {}
}
