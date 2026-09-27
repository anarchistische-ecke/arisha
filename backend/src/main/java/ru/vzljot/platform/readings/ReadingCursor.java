package ru.vzljot.platform.readings;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.readings.ReadingModels.Query;

final class ReadingCursor {
    private ReadingCursor() {}

    static String encode(Query query, String mapping, Instant timestamp) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                (fingerprint(query, mapping) + "|" + timestamp).getBytes(StandardCharsets.UTF_8));
    }

    static Instant decode(String cursor, Query query, String mapping) {
        if (cursor == null) return null;
        try {
            if (cursor.length() > 512) throw new IllegalArgumentException();
            var parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 2 || !parts[0].equals(fingerprint(query, mapping))) throw new IllegalArgumentException();
            var timestamp = Instant.parse(parts[1]);
            if (timestamp.isBefore(query.start()) || !timestamp.isBefore(query.end())
                    || !timestamp.equals(timestamp.truncatedTo(ChronoUnit.HOURS))) throw new IllegalArgumentException();
            return timestamp;
        } catch (RuntimeException invalid) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_READING_CURSOR",
                    "Страница показаний устарела или относится к другому запросу. Обновите период.");
        }
    }

    private static String fingerprint(Query query, String mapping) {
        return Sha256.hex(query.deviceId() + "|" + query.start() + "|" + query.end()
                + "|" + String.join(",", query.channels()) + "|" + query.resolution() + "|" + mapping);
    }
}
