package ru.vzljot.platform.inventory;

import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;

/** Counts current source links; MULTIPLE is an anomaly, never a chosen current location. */
enum AttachmentState {
    UNATTACHED, SINGLE, MULTIPLE;

    static AttachmentState parse(String value, Boolean attached) {
        if (value == null) return null;
        if (attached != null) throw invalid("Укажите только один фильтр размещения: attached или attachmentState.");
        try {
            return valueOf(value);
        } catch (IllegalArgumentException ex) {
            throw invalid("Неизвестное состояние привязок прибора.");
        }
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "UNSUPPORTED_FILTER_VALUE", message);
    }
}
