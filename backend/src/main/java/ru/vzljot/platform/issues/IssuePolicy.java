package ru.vzljot.platform.issues;

import java.util.*;
import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;

/** The exact state graph in product scope section 5.6; codes are not dictionaries. */
public final class IssuePolicy {
    private IssuePolicy() {}
    public static final Set<String> STATES=Set.of("OPEN","PLANNED","IN_PROGRESS","BLOCKED","RESOLVED","CANCELLED");
    public static final Set<String> PRIORITIES=Set.of("LOW","NORMAL","HIGH","CRITICAL");
    private static final Map<String,Set<String>> NEXT=Map.of(
        "OPEN",Set.of("PLANNED","IN_PROGRESS","BLOCKED","CANCELLED"),
        "PLANNED",Set.of("IN_PROGRESS","BLOCKED","CANCELLED"),
        "IN_PROGRESS",Set.of("BLOCKED","RESOLVED","CANCELLED"),
        "BLOCKED",Set.of("PLANNED","IN_PROGRESS","CANCELLED"),
        "RESOLVED",Set.of("IN_PROGRESS"),"CANCELLED",Set.of());
    public static List<String> next(String state) {
        if(state==null || !STATES.contains(state))throw invalid();
        return NEXT.get(state).stream().sorted().toList();
    }
    public static boolean terminal(String state) {return Set.of("RESOLVED","CANCELLED").contains(state);}
    public static void transition(String before,String after,String reason,String resolutionSummary) {
        if(before==null || after==null || !STATES.contains(before) || !NEXT.get(before).contains(after))throw invalid();
        if(reason==null || reason.isBlank() || reason.length()>2000 || reason.indexOf('\0')>=0)
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_REASON_REQUIRED","Укажите причину изменения состояния.");
        if("RESOLVED".equals(after) && (resolutionSummary==null || resolutionSummary.isBlank()))
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_RESOLUTION_REQUIRED","Опишите результат устранения неисправности.");
        if(resolutionSummary!=null && (resolutionSummary.length()>4000 || resolutionSummary.indexOf('\0')>=0))
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_RESOLUTION_INVALID","Проверьте текст результата устранения неисправности.");
    }
    private static ApiException invalid() {return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_TRANSITION_INVALID","Этот переход состояния недоступен.");}
}
