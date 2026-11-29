package ru.vzljot.platform.operations;

import static ru.vzljot.platform.operations.OperationalProfileModels.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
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

@Service
@PreAuthorize("hasAuthority('inventory.read')")
public class OperationalProfileService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final OperationalActorGuard actors;
    private final OperationalDictionaryService dictionaries;
    private final HistoryWriter history;
    private final Clock clock;
    OperationalProfileService(JdbcTemplate jdbc,ObjectMapper json,OperationalActorGuard actors,
        OperationalDictionaryService dictionaries,HistoryWriter history,Clock clock) {
        this.jdbc=jdbc;this.json=json;this.actors=actors;this.dictionaries=dictionaries;this.history=history;this.clock=clock;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Profile get(UUID id) {
        return find(id).orElseThrow(()->new ApiException(HttpStatus.NOT_FOUND,"UUTE_NOT_FOUND","УУТЭ не найден."));
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Optional<Profile> find(UUID id) {
        var bindings=jdbc.queryForList("""
            SELECT b.version,b.active,b.review_state,p.field_values,p.updated_by,p.updated_at
            FROM uute_binding b LEFT JOIN uute_operational_profile p ON p.uute_binding_id=b.id WHERE b.id=?
            """,id);
        if(bindings.isEmpty())return Optional.empty();
        var row=bindings.getFirst();var fields=new TreeMap<String,JsonNode>();
        fields.put("portalLoaded",json.valueToTree("UNKNOWN"));
        if(row.get("field_values")!=null)json.readTree(row.get("field_values").toString()).properties().forEach(e->fields.put(e.getKey(),e.getValue()));
        return Optional.of(new Profile(id,((Number)row.get("version")).intValue(),row.get("field_values")!=null,
            Boolean.TRUE.equals(row.get("active")) && "REVIEWED".equals(row.get("review_state")),Map.copyOf(fields),comparison(fields),
            (UUID)row.get("updated_by"),row.get("updated_at")==null?null:((Timestamp)row.get("updated_at")).toInstant()));
    }

    @Transactional
    @PreAuthorize("hasAuthority('operations.edit')")
    public Profile edit(AuthenticatedUser actor,UUID id,String key,Edit request) {
        actors.lock(actor,"operations.edit");
        if(key==null || !key.matches("[A-Za-z0-9_-]{16,100}") || request==null || request.expectedVersion()==null || request.expectedVersion()<0
            || request.changes()==null || request.changes().isEmpty() || request.changes().size()>OperationalProfileFields.NAMES.size()
            || request.reason()==null || request.reason().isBlank() || request.reason().length()>2000 || request.reason().indexOf('\0')>=0
            || !OperationalProfileFields.NAMES.containsAll(request.changes().keySet()) || json.writeValueAsBytes(request).length>128*1024)throw invalid();
        var hash=Sha256.hex(json.writeValueAsString(canonical(json.valueToTree(List.of(id,request)))));
        var receipts=jdbc.queryForList("SELECT request_sha256,profile_snapshot FROM uute_operational_command WHERE actor_user_id=? AND request_key=?",actor.userId(),key);
        if(!receipts.isEmpty()) {
            if(!hash.equals(receipts.getFirst().get("request_sha256")))throw new ApiException(HttpStatus.CONFLICT,"OPERATIONAL_KEY_REUSED","Этот ключ уже использован для другого изменения.");
            return json.readValue(receipts.getFirst().get("profile_snapshot").toString(),Profile.class);
        }
        jdbc.queryForList("SELECT id FROM uute_binding WHERE id=? FOR UPDATE",id);
        var before=get(id);
        if(before.version()!=request.expectedVersion())throw ApiException.conflict("OPERATIONAL_VERSION_CONFLICT","Профиль изменился после открытия. Ваши изменения не сохранены. Сравните актуальные значения с вашим черновиком.",before);
        if(!before.editable())throw ApiException.conflict("UUTE_MAPPING_REVIEW_REQUIRED","Изменение доступно для действующего УУТЭ с проверенным сопоставлением.",before);
        var fields=new TreeMap<>(before.fields());
        request.changes().forEach((name,value)->{
            var normalized=normalize(name,value,before.fields().get(name));
            if(normalized==null)fields.remove(name);else fields.put(name,normalized);
        });
        if(fields.equals(before.fields()))throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"OPERATIONAL_UNCHANGED","Значения не изменились.");
        var now=Timestamp.from(clock.instant());
        jdbc.update("""
            INSERT INTO uute_operational_profile(uute_binding_id,field_values,updated_by,created_at,updated_at)
            VALUES (?,?::jsonb,?,?,?) ON CONFLICT(uute_binding_id) DO UPDATE SET
              field_values=excluded.field_values,updated_by=excluded.updated_by,updated_at=excluded.updated_at
            """,id,json.writeValueAsString(fields),actor.userId(),now,now);
        jdbc.update("UPDATE uute_binding SET version=version+1,updated_at=? WHERE id=?",now,id);
        var after=get(id);var at=clock.instant();var command=UUID.randomUUID();
        var event=history.record(new HistoryWriter.Change("UUTE",id,"UUTE_OPERATIONAL_PROFILE_CHANGED","APPLICATION",actor.userId(),at,"EXACT",null,at,
            state(before),state(after),Map.of("reason",request.reason().strip(),"commandId",command,
                "valueLabels",Map.of("before",labels(before),"after",labels(after))),Map.of()));
        jdbc.update("""
            INSERT INTO uute_operational_command(id,actor_user_id,request_key,request_sha256,uute_binding_id,applied_version,profile_snapshot,event_id,created_at)
            VALUES (?,?,?,?,?,?,?::jsonb,?,?)
            """,command,actor.userId(),key,hash,id,after.version(),json.writeValueAsString(after),event,now);
        return after;
    }

    private JsonNode normalize(String name,JsonNode value,JsonNode previous) {
        if(value==null || value.isNull() || value.isString() && value.asText().isBlank())
            return name.equals("portalLoaded")?json.valueToTree("UNKNOWN"):null;
        if(OperationalDictionaryService.DICTIONARIES.contains(name)) {
            if(!value.isString() || !value.asText().matches("[A-Z][A-Z0-9_]{0,63}"))throw field(name,"Выберите значение справочника.");
            if(!value.equals(previous) && !dictionaries.active(name,value.asText()))throw field(name,"Значение справочника отсутствует или отключено.");
            return value;
        }
        if(OperationalProfileFields.TEXT.containsKey(name)) {
            if(!value.isString() || value.asText().length()>OperationalProfileFields.TEXT.get(name) || value.asText().indexOf('\0')>=0)
                throw field(name,"Проверьте текст и допустимую длину поля.");
            return value;
        }
        if(OperationalProfileFields.DATES.contains(name))return json.valueToTree(date(name,value).toString());
        if(name.equals("rsoInspectionDates")) {
            if(!value.isArray() || value.size()>100)throw field(name,"Укажите не более 100 дат в формате ГГГГ-ММ-ДД.");
            var dates=new TreeSet<LocalDate>();
            for(var item:value)if(!dates.add(date(name,item)))throw field(name,"Дата инспекции повторяется.");
            return dates.isEmpty()?null:json.valueToTree(dates.stream().map(LocalDate::toString).toList());
        }
        if(name.equals("signalValue")) {
            if(!value.isNumber())throw field(name,"Укажите числовое значение сигнала в дБ.");
            BigDecimal number;
            try {number=new BigDecimal(value.toString());}
            catch(NumberFormatException failure) {throw field(name,"Укажите конечное числовое значение сигнала в дБ.");}
            if(number.precision()>32 || Math.abs((long)number.scale())>12)throw field(name,"Число слишком велико или содержит более 12 знаков после запятой.");
            return json.readTree(number.stripTrailingZeros().toPlainString());
        }
        throw invalid();
    }
    private LocalDate date(String name,JsonNode value) {
        try {
            if(value==null || !value.isString() || !value.asText().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw new DateTimeParseException("Invalid date","",0);
            return LocalDate.parse(value.asText());
        } catch(DateTimeParseException failure) {throw field(name,"Укажите существующую дату в формате ГГГГ-ММ-ДД.");}
    }
    private String comparison(Map<String,JsonNode> fields) {
        if(!fields.containsKey("rsoOutputApplicationDate") || !fields.containsKey("rsoInputApplicationDate"))return "UNKNOWN";
        int result=fields.get("rsoInputApplicationDate").asText().compareTo(fields.get("rsoOutputApplicationDate").asText());
        return result==0?"SAME_DATE":result>0?"INPUT_AFTER_OUTPUT":"OUTPUT_AFTER_INPUT";
    }
    private Map<String,Object> state(Profile profile) {
        var values=new TreeMap<String,Object>();values.putAll(profile.fields());values.put("version",profile.version());return values;
    }
    private Map<String,String> labels(Profile profile) {
        var result=new TreeMap<String,String>();
        for(var name:OperationalProfileFields.DICTIONARIES) {
            var value=profile.fields().get(name);
            if(value!=null && value.isString()) {
                var entry=dictionaries.find(name,value.asText());if(entry!=null)result.put(name,entry.label());
            }
        }
        return result;
    }
    private Object canonical(JsonNode node) {
        if(node.isObject()) {var result=new TreeMap<String,Object>();node.properties().forEach(e->result.put(e.getKey(),canonical(e.getValue())));return result;}
        if(node.isArray()) {var result=new ArrayList<Object>();node.forEach(value->result.add(canonical(value)));return result;}
        return node;
    }
    private ApiException invalid() {return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"OPERATIONAL_INVALID","Проверьте версию, изменяемые поля и причину изменения.");}
    private ApiException field(String name,String message) {return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"OPERATIONAL_FIELD_INVALID",name+": "+message);}
}
