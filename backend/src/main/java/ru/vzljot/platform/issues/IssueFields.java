package ru.vzljot.platform.issues;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.operations.OperationalDictionaryService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Typed local issue fields; source identities, lifecycle and resolution are separate commands. */
@Component
public class IssueFields {
    public static final Map<String,Integer> TEXT=Map.of(
        "description",10000,"requiredAction",4000,"workResult",4000,
        "materialRequirement",4000,"equipmentName",300);
    public static final Set<String> DATES=Set.of("dueDate","plannedWorkDate","actualWorkDate");
    public static final Map<String,String> DICTIONARIES=Map.of("categoryCode","issueCategory","procurementCode","issueProcurement");
    public static final List<String> EDITABLE=List.of("categoryCode","priority","description","requiredAction","workResult",
        "dueDate","plannedWorkDate","actualWorkDate","materialRequirement","equipmentName","equipmentQuantity","procurementCode");
    public static final List<String> AUDIT=java.util.stream.Stream.concat(EDITABLE.stream(),
        java.util.stream.Stream.of("uuteId","deviceId","state","assigneeId","detectedAt","resolvedAt","resolutionSummary","verificationResult","version")).toList();
    private final ObjectMapper json;
    private final OperationalDictionaryService dictionaries;
    IssueFields(ObjectMapper json,OperationalDictionaryService dictionaries) {this.json=json;this.dictionaries=dictionaries;}

    public Map<String,JsonNode> apply(Map<String,JsonNode> before,Map<String,JsonNode> changes,boolean creation) {
        if(changes==null || changes.size()>EDITABLE.size() || !new HashSet<>(EDITABLE).containsAll(changes.keySet())
            || json.writeValueAsBytes(changes).length>64*1024)throw invalid("Проверьте изменяемые поля неисправности.");
        var values=new TreeMap<>(before);
        changes.forEach((name,value)->{
            var normalized=normalize(name,value,before.get(name));
            if(normalized==null)values.remove(name);else values.put(name,normalized);
        });
        if(creation && !values.containsKey("priority"))values.put("priority",json.valueToTree("NORMAL"));
        if(!values.containsKey("description"))throw invalid("Опишите неисправность.");
        if(!values.containsKey("priority"))throw invalid("Выберите приоритет неисправности.");
        if(values.containsKey("equipmentQuantity") && !values.containsKey("equipmentName"))
            throw invalid("Укажите наименование оборудования или материала для заданного количества.");
        return Map.copyOf(values);
    }
    private JsonNode normalize(String name,JsonNode value,JsonNode previous) {
        if(value==null || value.isNull() || value.isString() && value.asText().isBlank())return null;
        if(TEXT.containsKey(name)) {
            if(!value.isString() || value.asText().length()>TEXT.get(name) || value.asText().indexOf('\0')>=0)
                throw invalid("Проверьте текст и допустимую длину поля неисправности.");
            return value;
        }
        if(name.equals("priority")) {
            if(!value.isString() || !IssuePolicy.PRIORITIES.contains(value.asText()))throw invalid("Выберите приоритет неисправности.");
            return value;
        }
        if(DICTIONARIES.containsKey(name)) {
            if(!value.isString() || !value.asText().matches("[A-Z][A-Z0-9_]{0,63}")
                || !value.equals(previous) && !dictionaries.active(DICTIONARIES.get(name),value.asText()))
                throw invalid("Выберите действующее значение справочника неисправностей.");
            return value;
        }
        if(DATES.contains(name)) {
            try {
                if(!value.isString() || !value.asText().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw new DateTimeParseException("Invalid date","",0);
                var date=LocalDate.parse(value.asText());if(date.getYear()<1)throw new DateTimeParseException("Invalid year","",0);
                return json.valueToTree(date.toString());
            } catch(DateTimeParseException malformed) {throw invalid("Укажите существующую дату в формате ГГГГ-ММ-ДД.");}
        }
        if(name.equals("equipmentQuantity")) {
            if(!value.isNumber())throw invalid("Укажите положительное числовое количество оборудования или материала.");
            BigDecimal quantity;
            try {quantity=new BigDecimal(value.toString());}
            catch(NumberFormatException invalidNumber) {throw invalid("Укажите конечное числовое количество.");}
            if(quantity.signum()<=0 || quantity.precision()>16 || quantity.scale()>6 || (long)quantity.precision()-quantity.scale()>16)
                throw invalid("Количество должно быть положительным и содержать не более шести знаков после запятой.");
            return json.readTree(quantity.stripTrailingZeros().toPlainString());
        }
        throw invalid("Это поле неисправности защищено от прямого изменения.");
    }
    public static String text(String value,int limit,boolean required,String message) {
        if(required && (value==null || value.isBlank()) || value!=null && (value.length()>limit || value.indexOf('\0')>=0))throw invalid(message);
        return value;
    }
    private static ApiException invalid(String message) {return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_FIELDS_INVALID",message);}
}
