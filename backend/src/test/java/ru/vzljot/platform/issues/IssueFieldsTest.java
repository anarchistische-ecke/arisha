package ru.vzljot.platform.issues;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.operations.OperationalDictionaryService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class IssueFieldsTest {
    final JsonMapper json=JsonMapper.builder().build();
    final OperationalDictionaryService dictionaries=mock(OperationalDictionaryService.class);
    final IssueFields fields=new IssueFields(json,dictionaries);
    Map<String,JsonNode> values(String raw) {
        var result=new HashMap<String,JsonNode>();json.readTree(raw).properties().forEach(e->result.put(e.getKey(),e.getValue()));return result;
    }
    Map<String,JsonNode> initial() {return values("{\"description\":\"Synthetic fault\",\"priority\":\"NORMAL\"}");}
    @Test void newIssueHasExplicitDefaultPriorityAndDoesNotInventOtherFacts() {
        assertThat(fields.apply(Map.of(),values("{\"description\":\"Synthetic fault\"}"),true)).isEqualTo(initial());
        assertThatThrownBy(()->fields.apply(Map.of(),Map.of(),true)).isInstanceOf(ApiException.class);
    }
    @Test void invalidOrProtectedFieldsCannotBecomeUncontrolledJson() {
        for(var raw:List.of("{\"state\":\"RESOLVED\"}","{\"uuteId\":\"other\"}","{\"assigneeId\":null}",
            "{\"resolutionSummary\":\"skip lifecycle\"}","{\"priority\":\"URGENT\"}","{\"description\":{}}",
            "{\"description\":null}","{\"dueDate\":\"2026-02-30\"}","{\"dueDate\":\"0000-01-01\"}",
            "{\"dueDate\":\"2026-11-04T00:00:00Z\"}"))
            assertThatThrownBy(()->fields.apply(initial(),values(raw),false)).isInstanceOf(ApiException.class);
    }
    @Test void quantitiesArePositiveBoundedAndDoNotLoseTheirMaterialIdentity() {
        var one=fields.apply(initial(),values("{\"equipmentName\":\"Synthetic cable\",\"equipmentQuantity\":1.0}"),false);
        assertThat(one.get("equipmentQuantity").toString()).isEqualTo("1");
        assertThat(fields.apply(initial(),values("{\"equipmentName\":\"Cable\",\"equipmentQuantity\":1e7}"),false))
            .isEqualTo(fields.apply(initial(),values("{\"equipmentName\":\"Cable\",\"equipmentQuantity\":10000000}"),false));
        for(var raw:List.of("{\"equipmentQuantity\":1}","{\"equipmentName\":\"Cable\",\"equipmentQuantity\":0}",
            "{\"equipmentName\":\"Cable\",\"equipmentQuantity\":-1}","{\"equipmentName\":\"Cable\",\"equipmentQuantity\":1e100}",
            "{\"equipmentName\":\"Cable\",\"equipmentQuantity\":1.0000001}"))
            assertThatThrownBy(()->fields.apply(initial(),values(raw),false)).isInstanceOf(ApiException.class);
    }
    @Test void retiredDictionaryReferenceRemainsReadableButCannotBeNewlySelected() {
        var before=initial();before.put("categoryCode",json.valueToTree("RETIRED"));
        assertThat(fields.apply(before,values("{\"categoryCode\":\"RETIRED\",\"workResult\":\"Synthetic work\"}"),false))
            .containsEntry("categoryCode",json.valueToTree("RETIRED"));
        verifyNoInteractions(dictionaries);
        assertThatThrownBy(()->fields.apply(initial(),values("{\"categoryCode\":\"RETIRED\"}"),false)).isInstanceOf(ApiException.class);
        when(dictionaries.active("issueCategory","APPROVED")).thenReturn(true);
        assertThat(fields.apply(initial(),values("{\"categoryCode\":\"APPROVED\"}"),false)).containsEntry("categoryCode",json.valueToTree("APPROVED"));
    }
    @Test void explicitClearPreservesUnrelatedFieldsAndCalendarDatesRemainLocal() {
        var before=initial();before.put("requiredAction",json.valueToTree("Synthetic action"));
        var after=fields.apply(before,values("{\"requiredAction\":null,\"dueDate\":\"2026-11-05\"}"),false);
        assertThat(after).doesNotContainKey("requiredAction").containsEntry("dueDate",json.valueToTree("2026-11-05"))
            .containsEntry("description",before.get("description"));
        assertThat(before).containsKey("requiredAction");
    }
}
