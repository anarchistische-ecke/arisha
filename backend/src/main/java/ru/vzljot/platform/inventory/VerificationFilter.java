package ru.vzljot.platform.inventory;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;

/** Inclusive dates in the retained source projection; no inferred expiry or timezone conversion. */
record VerificationFilter(LocalDate from, LocalDate to, String state) {
    static final VerificationFilter ALL = new VerificationFilter(null,null,null);
    static VerificationFilter parse(String from,String to,String state) {
        var start=date(from);var end=date(to);
        state=state==null || state.isBlank()?null:state;
        if (state!=null && !state.equals("DATED") && !state.equals("MISSING")
                || start!=null && end!=null && start.isAfter(end)
                || "MISSING".equals(state) && (start!=null || end!=null)) throw invalid();
        return new VerificationFilter(start,end,state);
    }
    private static LocalDate date(String value) {
        if(value==null || value.isBlank()) return null;
        if(!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || value.startsWith("0000")) throw invalid();
        try { return LocalDate.parse(value); } catch(DateTimeParseException failure) { throw invalid(); }
    }
    private static ApiException invalid() {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"INVALID_VERIFICATION_FILTER",
                "Укажите корректные даты поверки от и до. Фильтр неизвестной даты нельзя сочетать с диапазоном.");
    }
}
