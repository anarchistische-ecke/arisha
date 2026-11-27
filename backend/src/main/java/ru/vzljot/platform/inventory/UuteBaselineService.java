package ru.vzljot.platform.inventory;

import static ru.vzljot.platform.inventory.UuteBaselineModels.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reviewed business bindings only. Never creates topology, ownership or source approvals. */
@Service
@PreAuthorize("hasAuthority('inventory.import')")
public class UuteBaselineService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final HistoryWriter history;
    private final InventoryPublicationOwnership ownership;
    private final Clock clock;
    private static final int MAX_ROWS=5000, MAX_BYTES=8*1024*1024;
    private static final String ACTION="inventory.import";
    private static final Set<String> COLUMNS=columns(44), GOOGLE_2026_11_COLUMNS=columns(45);
    UuteBaselineService(JdbcTemplate jdbc,ObjectMapper json,HistoryWriter history,
                        InventoryPublicationOwnership ownership,Clock clock) {
        this.jdbc=jdbc;this.json=json;this.history=history;this.ownership=ownership;this.clock=clock;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Preview preview(AuthenticatedUser actor,Plan plan) {
        actor(actor,false);validate(plan);return evaluate(plan);
    }

    @Transactional
    public Receipt apply(AuthenticatedUser actor,String requestKey,Apply request) {
        actor(actor,true);
        if(request==null || requestKey==null || !requestKey.matches("[A-Za-z0-9_-]{16,100}"))throw invalid();
        var plan=request.plan();validate(plan);var planHash=hash(plan);
        var previous=jdbc.query("SELECT * FROM uute_baseline_import WHERE actor_user_id=? AND request_key=?",
            (rs,n)->new Receipt(rs.getObject("id",UUID.class),rs.getObject("installation_id",UUID.class),
                rs.getString("plan_sha256"),rs.getInt("row_count"),rs.getTimestamp("created_at").toInstant()),actor.userId(),requestKey);
        if(!previous.isEmpty()) {
            if(!previous.getFirst().planSha256().equals(planHash))throw conflict("UUTE_IMPORT_KEY_REUSED");
            return previous.getFirst();
        }
        var owner=ownership.existing(plan.installationId());
        if(owner.isEmpty() || owner.get().owner()!=InventoryPublicationOwnership.Owner.FULL)
            throw conflict("UUTE_IMPORT_FULL_INVENTORY_REQUIRED");
        jdbc.queryForList("SELECT installation_id FROM inventory_snapshot_state WHERE installation_id=? FOR UPDATE",plan.installationId());
        var preview=evaluate(plan);
        if(!preview.canApply())throw new ApiException(HttpStatus.CONFLICT,"UUTE_IMPORT_BLOCKED",
            "Импорт не выполнен. Исправьте замечания предварительной проверки.");
        if(request.previewSha256()==null || !request.previewSha256().equals(preview.previewSha256()))throw conflict("UUTE_IMPORT_PREVIEW_CHANGED");
        var proof=request.reauthenticationProof();
        if(proof==null || proof.length()>200 || jdbc.update("""
            UPDATE reauthentication_proof SET consumed_at=? WHERE proof_hash=? AND session_id=?
              AND action='inventory.import' AND consumed_at IS NULL AND expires_at>?
            """,ts(),Sha256.hex(proof),actor.sessionId(),ts())!=1)
            throw new ApiException(HttpStatus.FORBIDDEN,"REAUTHENTICATION_REQUIRED","Повторно подтвердите пароль администратора для импорта.");
        var batch=UUID.randomUUID();var now=clock.instant();
        jdbc.update("""
            INSERT INTO uute_baseline_import(id,installation_id,actor_user_id,request_key,plan_sha256,preview_sha256,
              inventory_generation,owner_epoch,source_evidence,row_count,created_at)
            VALUES (?,?,?,?,?,?,?,?,?::jsonb,?,?)
            """,batch,plan.installationId(),actor.userId(),requestKey,planHash,preview.previewSha256(),
            plan.inventory().generation(),plan.inventory().ownerEpoch(),json.writeValueAsString(plan.evidence()),plan.entries().size(),ts());
        for(var entry:plan.entries()) {
            var id=bindingId(plan.installationId(),entry.binding());
            var node=InventorySnapshotPublisher.id(plan.installationId(),"node",entry.binding().nodeId());
            var scheme=entry.binding().schemeId()==null?null:InventorySnapshotPublisher.id(plan.installationId(),"scheme",entry.binding().schemeId());
            // The external reviewer is retained verbatim in the receipt. Import actor is not impersonated as that reviewer.
            jdbc.update("""
                INSERT INTO uute_binding(id,node_id,measure_scheme_id,review_state,mapping_source,reviewed_at,active,created_at,updated_at)
                VALUES (?,?,?,'REVIEWED','SHEET_BASELINE',?,true,?,?)
                """,id,node,scheme,Timestamp.from(entry.approval().decidedAt()),ts(),ts());
            var raw=Map.of("mappingVersion",plan.evidence().mappingVersion(),"importId",batch,"evidence",plan.evidence(),"approval",entry.approval(),"cells",entry.cells(),"reviewedIdentity",entry.reviewedIdentity());
            jdbc.update("""
                INSERT INTO uute_reference_profile(uute_binding_id,legacy_display_ordinal,contract_number,settlement_center,
                  zhes,rso,raw_sheet_address,gup_tek_address,two_k_address,eirc_erp_address,two_k_heat_center_type,
                  raw_calculator_number,si_code,calculator_type_text,raw_import,source_sheet_name,source_row_number,
                  projected_at,created_at,updated_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,?,?,?)
                """,id,ordinal(entry),value(entry,"B"),value(entry,"C"),value(entry,"D"),value(entry,"E"),value(entry,"F"),
                value(entry,"G"),value(entry,"H"),value(entry,"K"),value(entry,"I"),value(entry,"L"),value(entry,"R"),
                value(entry,"S"),json.writeValueAsString(raw),SHEET,entry.sourceRow(),ts(),ts(),ts());
            jdbc.update("""
                INSERT INTO uute_baseline_import_row(import_id,uute_binding_id,source_row,row_evidence_sha256,original_decision,source_cells)
                VALUES (?,?,?,?,?::jsonb,?::jsonb)
                """,batch,id,entry.sourceRow(),entry.rowEvidenceSha256(),json.writeValueAsString(entry.approval()),json.writeValueAsString(entry.cells()));
            history.record(new HistoryWriter.Change("UUTE",id,"UUTE_BASELINE_IMPORTED","APPLICATION",actor.userId(),now,"EXACT",null,now,null,
                Map.of("nodeId",node,"sourceRow",entry.sourceRow(),"reviewState","REVIEWED"),
                Map.of("importId",batch,"workbookSha256",plan.evidence().workbookSha256(),"originalReviewer",entry.approval().reviewer()),Map.of()));
        }
        return jdbc.queryForObject("SELECT id,installation_id,plan_sha256,row_count,created_at FROM uute_baseline_import WHERE id=?",
            (rs,n)->new Receipt(rs.getObject("id",UUID.class),rs.getObject("installation_id",UUID.class),
                rs.getString("plan_sha256"),rs.getInt("row_count"),rs.getTimestamp("created_at").toInstant()),batch);
    }

    private Preview evaluate(Plan plan) {
        var blockers=new ArrayList<String>();
        var owners=jdbc.queryForList("SELECT owner,epoch FROM inventory_publication_owner WHERE installation_id=?",plan.installationId());
        if(owners.isEmpty() || !"FULL".equals(owners.getFirst().get("owner")))blockers.add("FULL_INVENTORY_REQUIRED");
        else if(((Number)owners.getFirst().get("epoch")).longValue()!=plan.inventory().ownerEpoch())blockers.add("OWNER_EPOCH_CHANGED");
        var pointers=jdbc.queryForList("SELECT generation,content_hash,schema_fingerprint,last_success_at,last_error,owner_epoch FROM inventory_snapshot_state WHERE installation_id=?",plan.installationId());
        if(pointers.isEmpty() || pointers.getFirst().get("last_success_at")==null)blockers.add("INVENTORY_NOT_PUBLISHED");
        else {
            var pointer=pointers.getFirst();var expected=plan.inventory();
            if(((Number)pointer.get("generation")).longValue()!=expected.generation()
                || ((Number)pointer.get("owner_epoch")).longValue()!=expected.ownerEpoch()
                || !Objects.equals(pointer.get("content_hash"),expected.contentHash())
                || !Objects.equals(pointer.get("schema_fingerprint"),expected.schemaFingerprint()))blockers.add("INVENTORY_SNAPSHOT_CHANGED");
            if(pointer.get("last_error")!=null)blockers.add("INVENTORY_REFRESH_FAILED");
        }
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM uute_baseline_import WHERE installation_id=? AND plan_sha256=?)",Boolean.class,plan.installationId(),hash(plan))))
            blockers.add("BASELINE_ALREADY_IMPORTED");
        var rows=new ArrayList<Row>();
        for(var entry:plan.entries()) {
            var issues=new ArrayList<String>();var binding=entry.binding();
            var targets=jdbc.queryForList("""
                SELECT n.id node_id,n.name node_name,d.id device_id,d.name device_name,d.external_type_id,d.type_name,
                  a.id attachment_id,s.id scheme_id,s.node_id scheme_node_id,s.external_node_equip_id,s.active scheme_active,d.serial,
                  s.active_to,s.excluded,s.name scheme_name,s.external_scheme_definition_id,s.active_from,s.source_payload->>'start' scheme_start
                FROM vz_node_ref n JOIN vz_device_ref d ON d.installation_id=n.installation_id AND d.external_device_id=? AND d.active
                JOIN vz_node_equip_ref a ON a.installation_id=n.installation_id AND a.node_id=n.id AND a.device_id=d.id AND a.external_node_equip_id=? AND a.active
                LEFT JOIN vz_measure_scheme_ref s ON s.installation_id=n.installation_id AND s.external_measure_scheme_id=?
                WHERE n.installation_id=? AND n.external_node_id=? AND n.active
                """,binding.deviceId(),binding.attachmentId(),binding.schemeId(),plan.installationId(),binding.nodeId());
            if(targets.size()!=1)issues.add("REVIEWED_SOURCE_RELATION_MISSING");
            else {
                var target=targets.getFirst();
                if(!serial(value(entry,"L")).equals(serial(Objects.toString(target.get("serial"),""))))
                    issues.add("REVIEWED_DEVICE_SERIAL_CHANGED");
                if(!identityMatches(entry.reviewedIdentity(),target))issues.add("REVIEWED_SOURCE_IDENTITY_CHANGED");
                if(binding.schemeId()!=null && (
                    target.get("scheme_id")==null || !Objects.equals(target.get("external_node_equip_id"),binding.attachmentId())
                    || !Objects.equals(target.get("scheme_node_id"),target.get("node_id"))
                    || !Boolean.TRUE.equals(target.get("scheme_active")) || target.get("active_to")!=null
                    || Boolean.TRUE.equals(target.get("excluded"))))issues.add("REVIEWED_SCHEME_RELATION_CHANGED");
            }
            if(Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM uute_binding b JOIN vz_node_ref n ON n.id=b.node_id
                LEFT JOIN vz_measure_scheme_ref s ON s.id=b.measure_scheme_id
                WHERE n.installation_id=? AND n.external_node_id=? AND s.external_measure_scheme_id IS NOT DISTINCT FROM ?)
                """,Boolean.class,plan.installationId(),binding.nodeId(),binding.schemeId())))issues.add("EXISTING_BUSINESS_BINDING");
            rows.add(new Row(entry.sourceRow(),bindingId(plan.installationId(),binding),issues.isEmpty()?"READY":"BLOCKED",List.copyOf(issues)));
        }
        int ready=(int)rows.stream().filter(row->row.reasons().isEmpty()).count();
        var planHash=hash(plan);var digest=hash(List.of(planHash,blockers,rows));
        return new Preview(planHash,digest,rows.size(),ready,blockers.isEmpty() && ready==rows.size(),List.copyOf(blockers),List.copyOf(rows));
    }

    private void actor(AuthenticatedUser actor,boolean lock) {
        if(actor==null)throw new ApiException(HttpStatus.UNAUTHORIZED,"AUTHENTICATION_REQUIRED","Требуется вход в систему.");
        if(lock)jdbc.queryForObject("SELECT pg_advisory_xact_lock(761330182)",Object.class);
        var rows=jdbc.queryForList("""
            SELECT u.id FROM app_user u JOIN application_session s ON s.user_id=u.id
            WHERE u.id=? AND s.id=? AND u.enabled AND NOT u.force_password_change
              AND s.revoked_at IS NULL AND s.idle_expires_at>? AND s.absolute_expires_at>?
              AND EXISTS(SELECT 1 FROM user_role r WHERE r.user_id=u.id AND r.role_code='ADMINISTRATOR')
            """+(lock?" FOR UPDATE OF u,s":""),actor.userId(),actor.sessionId(),ts(),ts());
        if(rows.size()!=1)throw new ApiException(HttpStatus.FORBIDDEN,"ACCESS_DENIED","Нужна действующая сессия администратора.");
    }

    private void validate(Plan plan) {
        if(plan==null || plan.installationId()==null || plan.evidence()==null || plan.inventory()==null
            || plan.entries()==null || plan.entries().isEmpty() || plan.entries().size()>MAX_ROWS)throw invalid();
        var evidence=plan.evidence();var inventory=plan.inventory();
        if(!SHEET.equals(evidence.sheet()) || inventory.generation()==null || inventory.generation()<1
            || inventory.ownerEpoch()==null || inventory.ownerEpoch()<0)throw invalid();
        var columns=switch(optional(evidence.mappingVersion())) {
            case MAPPING -> COLUMNS;
            case GOOGLE_2026_11_MAPPING -> GOOGLE_2026_11_COLUMNS;
            default -> throw invalid();
        };
        for(var value:List.of(optional(evidence.workbookSha256()),optional(evidence.fieldMapSha256()),optional(evidence.originalPacketSha256()),
            optional(evidence.decisionsSha256()),optional(evidence.currentPacketSha256()),optional(evidence.revalidationSha256()),optional(inventory.contentHash()),optional(inventory.schemaFingerprint())))sha(value);
        var sourceRows=new HashSet<Integer>();var targets=new HashSet<UUID>();
        for(var entry:plan.entries()) {
            if(entry==null || entry.sourceRow()==null || entry.sourceRow()<2 || !sourceRows.add(entry.sourceRow())
                || entry.binding()==null || entry.approval()==null || entry.cells()==null || !entry.cells().keySet().equals(columns) || entry.reviewedIdentity()==null)throw invalid();
            sha(entry.rowEvidenceSha256());sha(entry.approval().originalRowEvidenceSha256());
            var approval=entry.approval();
            if(approval.decidedAt()==null || approval.decidedAt().isAfter(clock.instant()))throw invalid();
            text(approval.reviewer(),300,true);text(approval.reason(),2000,true);
            var binding=entry.binding();
            if(!Set.of("NODE","MEASURE_SCHEME","NODE_AND_SCHEME").contains(optional(binding.kind()))
                || binding.nodeId()==null || binding.nodeId()<1 || binding.deviceId()==null || binding.deviceId()<1
                || binding.attachmentId()==null || binding.attachmentId()<1 || binding.schemeId()!=null && binding.schemeId()<1
                || "NODE".equals(binding.kind())!=(binding.schemeId()==null) || !targets.add(bindingId(plan.installationId(),binding)))throw invalid();
            var reviewed=entry.reviewedIdentity();text(reviewed.nodeName(),500,false);
            if(reviewed.device()==null || reviewed.device().typeId()==null || reviewed.device().typeId()<1
                || reviewed.addresses()==null || reviewed.addresses().size()>256 || (reviewed.scheme()==null)!=(binding.schemeId()==null))throw invalid();
            text(reviewed.device().name(),500,false);text(reviewed.device().serial(),300,false);text(reviewed.device().typeName(),300,false);
            var ancestors=new HashSet<Integer>();
            for(var address:reviewed.addresses()) {
                if(address==null || address.id()==null || address.id()<1 || !ancestors.add(address.id()) || address.parentId()!=null && address.parentId()<1)throw invalid();
                text(address.name(),500,false);
            }
            if(reviewed.scheme()!=null) {
                if(reviewed.scheme().definitionId()==null || reviewed.scheme().definitionId()<1)throw invalid();
                text(reviewed.scheme().name(),500,false);
            }
            for(var cell:entry.cells().values()) {
                if(cell==null || !Set.of("s","n","b","d","f","e","blank").contains(optional(cell.type())))throw invalid();
                scalar(cell.raw());scalar(cell.cached());
                var raw=cell.raw();
                if("f".equals(cell.type())) {
                    if(raw==null || !raw.isString() || !raw.asText().startsWith("="))throw invalid();
                } else {
                    if(cell.cached()!=null && !cell.cached().isNull())throw invalid();
                    if(raw!=null && !raw.isNull() && switch(cell.type()) {
                        case "n" -> !raw.isNumber(); case "b" -> !raw.isBoolean();
                        case "s","d","e" -> !raw.isString(); default -> true;
                    })throw invalid();
                }
            }
            var separator=entry.cells().get("J").raw();
            if(separator!=null && !separator.isNull() && (!separator.isString() || !separator.asText().isBlank()))throw invalid();
            for(var column:List.of("B","C","D","E","I","L","R","S"))text(value(entry,column),Set.of("B","D","E").contains(column)?200:column.equals("R")?100:300,false);
            for(var column:List.of("F","G","H","K"))text(value(entry,column),10000,false);
        }
        if(json.writeValueAsBytes(plan).length>MAX_BYTES)throw invalid();
    }
    private void scalar(JsonNode node) {
        if(node!=null && (!node.isValueNode() || node.isString() && (node.asText().length()>20000 || node.asText().indexOf('\0')>=0)
            || node.isNumber() && !Double.isFinite(node.asDouble())))throw invalid();
    }
    private boolean identityMatches(ReviewedIdentity expected,Map<String,Object> actual) {
        var device=expected.device();
        if(!Objects.equals(expected.nodeName(),actual.get("node_name")) || !Objects.equals(device.name(),actual.get("device_name"))
            || !Objects.equals(device.serial(),actual.get("serial")) || !Objects.equals(device.typeId(),actual.get("external_type_id"))
            || !Objects.equals(device.typeName(),actual.get("type_name")))return false;
        var addresses=jdbc.query("""
            WITH RECURSIVE path AS (
              SELECT a.id,a.parent_id,a.external_address_id,a.parent_external_address_id,a.name,0 depth
              FROM vz_node_ref n JOIN vz_address_ref a ON a.id=n.address_id AND a.active WHERE n.id=?
              UNION ALL SELECT a.id,a.parent_id,a.external_address_id,a.parent_external_address_id,a.name,p.depth+1
              FROM path p JOIN vz_address_ref a ON a.id=p.parent_id AND a.active WHERE p.depth<256
            ) SELECT external_address_id,name,parent_external_address_id FROM path ORDER BY depth
            """,(rs,n)->new AddressIdentity(rs.getInt(1),rs.getString(2),rs.getObject(3,Integer.class)),actual.get("node_id"));
        if(!addresses.equals(expected.addresses()))return false;
        if(expected.scheme()==null)return true;
        var scheme=expected.scheme();
        if(!Objects.equals(scheme.name(),actual.get("scheme_name")) || !Objects.equals(scheme.definitionId(),actual.get("external_scheme_definition_id")))return false;
        try {
            var text=(String)actual.get("scheme_start");var start=text==null?null:LocalDateTime.parse(text);
            var date=actual.get("active_from")==null?null:((java.sql.Date)actual.get("active_from")).toLocalDate();
            return Objects.equals(scheme.start(),start) && Objects.equals(scheme.start()==null?null:scheme.start().toLocalDate(),date);
        } catch(DateTimeParseException malformed) {return false;}
    }
    private static Set<String> columns(int count) {
        var result=new HashSet<String>();for(int i=1;i<=count;i++)result.add(i<=26?String.valueOf((char)('A'+i-1)):"A"+(char)('A'+i-27));return Set.copyOf(result);
    }
    static UUID bindingId(UUID installation,Binding binding) {
        return UUID.nameUUIDFromBytes((installation+"/uute/"+binding.nodeId()+"/"+Objects.toString(binding.schemeId(),"NODE")).getBytes(StandardCharsets.UTF_8));
    }
    private Integer ordinal(Entry entry) {
        try{return new BigDecimal(value(entry,"A")).intValueExact();}catch(NumberFormatException|ArithmeticException ignored){return null;}
    }
    static String value(Entry entry,String column) {
        var cell=entry.cells().get(column);var node="f".equals(cell.type())?cell.cached():cell.raw();
        if(node==null || node.isNull())return "";
        return node.isString()?node.asText():node.isNumber()?new BigDecimal(node.toString()).stripTrailingZeros().toPlainString():node.toString();
    }
    private static String serial(String value) {
        return Normalizer.normalize(value,Normalizer.Form.NFKC).replaceAll("\\s+","").toUpperCase(Locale.ROOT);
    }
    private Object canonical(JsonNode node) {
        if(node.isObject()) {var result=new TreeMap<String,Object>();node.properties().forEach(entry->result.put(entry.getKey(),canonical(entry.getValue())));return result;}
        if(node.isArray()) {var result=new ArrayList<Object>();node.forEach(value->result.add(canonical(value)));return result;}
        return node;
    }
    private String hash(Object value) {return Sha256.hex(json.writeValueAsString(canonical(json.valueToTree(value))));}
    private Timestamp ts() {return Timestamp.from(clock.instant());}
    private static String optional(String value) {return value==null?"":value;}
    private void sha(String value) {if(value==null || !value.matches("[a-f0-9]{64}"))throw invalid();}
    private void text(String value,int max,boolean required) {if(value==null || value.length()>max || value.indexOf('\0')>=0 || required && value.isBlank())throw invalid();}
    private ApiException invalid() {return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"UUTE_IMPORT_INVALID","Проверьте формат плана импорта и данные решения.");}
    private ApiException conflict(String code) {return new ApiException(HttpStatus.CONFLICT,code,"Импорт не выполнен. Обновите план и предварительную проверку.");}
}
