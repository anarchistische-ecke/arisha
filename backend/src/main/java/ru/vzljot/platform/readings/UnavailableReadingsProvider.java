package ru.vzljot.platform.readings;

import java.time.Instant;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.readings.ReadingModels.*;

class UnavailableReadingsProvider implements ReadingsProvider {
    static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "READINGS_SOURCE_UNAVAILABLE",
                "Чтение архива недоступно: схема источника и каналы ещё не проверены.");
    }

    public Channels channels(DeviceSource device) { throw unavailable(); }
    public List<Row> read(DeviceSource device, Query query, Instant after, int limit) { throw unavailable(); }
}
