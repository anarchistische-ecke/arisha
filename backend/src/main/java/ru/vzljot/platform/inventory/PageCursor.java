package ru.vzljot.platform.inventory;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;

record PageCursor(String key, UUID id) {
    private static final String SEPARATOR = "\u0000";

    static PageCursor decode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            var decoded = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8);
            var separator = decoded.lastIndexOf(SEPARATOR);
            if (separator < 0) {
                throw new IllegalArgumentException();
            }
            return new PageCursor(decoded.substring(0, separator), UUID.fromString(decoded.substring(separator + 1)));
        } catch (RuntimeException exception) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CURSOR",
                    "Курсор списка имеет неверный формат.");
        }
    }

    static PageCursor decode(String raw, String scope) {
        if (raw == null || raw.isBlank()) return null;
        String prefix = "v1." + scope + ".";
        if (raw.startsWith(prefix) && raw.length() > prefix.length()) return decode(raw.substring(prefix.length()));
        // Previously issued ascending cursors remain usable for their short-lived navigation.
        if (!raw.startsWith("v1.") && ("devices:asc".equals(scope) || "uutes:asc".equals(scope))) return decode(raw);
        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CURSOR",
                "Курсор не соответствует реестру или направлению сортировки. Начните с первой страницы.");
    }

    static String encode(String key, UUID id, String scope) {
        return "v1." + scope + "." + encode(key, id);
    }

    static String encode(String key, UUID id) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((key + SEPARATOR + id).getBytes(StandardCharsets.UTF_8));
    }
}

