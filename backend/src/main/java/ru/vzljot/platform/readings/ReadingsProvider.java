package ru.vzljot.platform.readings;

import java.time.Instant;
import java.util.List;
import ru.vzljot.platform.readings.ReadingModels.*;

/** Live adapters must gate on a reviewed schema and accept only mapped channel codes. */
public interface ReadingsProvider {
    Channels channels(DeviceSource device);

    /** Ascending hourly slots, including explicit missing timestamps, in [start, end). */
    List<Row> read(DeviceSource device, Query query, Instant after, int limit);
}
