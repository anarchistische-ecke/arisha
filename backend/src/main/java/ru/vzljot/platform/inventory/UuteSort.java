package ru.vzljot.platform.inventory;

import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;

/** Fixed expressions also produce the exact PostgreSQL key used by the next page. */
enum UuteSort {
    ADDRESS("address", "lower(coalesce(a.canonical_full_path,''))"),
    ZHES("zhes", "lower(coalesce(p.zhes,''))"),
    RSO("rso", "lower(coalesce(p.rso,''))"),
    CONDITION("operationalState", "lower(coalesce(ops_state.label,op.field_values->>'operationalState',''))"),
    READINESS("readiness", "lower(coalesce(ready.label,op.field_values->>'readiness',''))"),
    COMMUNICATION("communicationState", "lower(coalesce(comm.label,op.field_values->>'communicationState',''))"),
    OPEN_ISSUES("openIssues", "(SELECT count(*) FROM issue i WHERE i.uute_binding_id=ub.id AND "
            + UuteWorkFilter.ACTIVE_ISSUE + ")");

    final String field;
    final String sql;

    UuteSort(String field, String sql) {
        this.field = field;
        this.sql = sql;
    }

    static UuteSort parse(String field) {
        if (field == null || field.isBlank()) return ADDRESS;
        for (var sort : values()) if (sort.field.equals(field)) return sort;
        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "UNSUPPORTED_SORT_FIELD",
                "Поле сортировки не поддерживается для этого списка.");
    }

    String scope(RegistryOrder order) {
        return order.scope(this == ADDRESS ? "uutes" : "uutes:" + field);
    }

    Object cursorValue(PageCursor cursor) {
        if (this != OPEN_ISSUES) return cursor.key();
        try {
            long count = Long.parseLong(cursor.key());
            if (count >= 0) return count;
        } catch (NumberFormatException ignored) {
            // The cursor is supplied by the client.
        }
        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CURSOR", "Неверный курсор списка УУТЭ.");
    }
}
