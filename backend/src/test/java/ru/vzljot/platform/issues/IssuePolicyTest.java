package ru.vzljot.platform.issues;

import static org.assertj.core.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.common.ApiException;

class IssuePolicyTest {
    @Test void graphMatchesTheProductStateDiagramIncludingTerminalCancellationAndReopening() {
        var edges=Set.of("OPEN:PLANNED","OPEN:IN_PROGRESS","PLANNED:IN_PROGRESS",
            "OPEN:BLOCKED","PLANNED:BLOCKED","IN_PROGRESS:BLOCKED","BLOCKED:PLANNED","BLOCKED:IN_PROGRESS",
            "OPEN:CANCELLED","PLANNED:CANCELLED","IN_PROGRESS:CANCELLED","BLOCKED:CANCELLED",
            "IN_PROGRESS:RESOLVED","RESOLVED:IN_PROGRESS");
        for(var before:IssuePolicy.STATES)for(var after:IssuePolicy.STATES) {
            if(edges.contains(before+":"+after)) {
                IssuePolicy.transition(before,after,"Проверенный переход","Работы завершены");
                assertThat(IssuePolicy.next(before)).contains(after);
            } else assertThatThrownBy(()->IssuePolicy.transition(before,after,"Причина","Результат"))
                .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("ISSUE_TRANSITION_INVALID"));
        }
        assertThat(IssuePolicy.next("CANCELLED")).isEmpty();
        assertThat(IssuePolicy.next("RESOLVED")).containsExactly("IN_PROGRESS");
    }
    @Test void resolutionAndCancellationCannotSilentlyOmitRequiredEvidence() {
        for(var reason:Arrays.asList(null,"","   ","a".repeat(2001),"bad\0value"))
            assertThatThrownBy(()->IssuePolicy.transition("OPEN","CANCELLED",reason,null))
                .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("ISSUE_REASON_REQUIRED"));
        for(var summary:Arrays.asList(null,"","   "))
            assertThatThrownBy(()->IssuePolicy.transition("IN_PROGRESS","RESOLVED","Восстановлено",summary))
                .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("ISSUE_RESOLUTION_REQUIRED"));
    }
}
