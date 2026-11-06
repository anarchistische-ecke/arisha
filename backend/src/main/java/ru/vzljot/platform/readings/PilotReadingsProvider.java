package ru.vzljot.platform.readings;

import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.ApiPage.Warning;
import ru.vzljot.platform.pilot.*;
import static ru.vzljot.platform.readings.ReadingModels.*;

/** Immutable, explicitly refreshed SQL snapshots; browser/export requests never query SQL Server. */
@Component
@Profile("!dev")
public class PilotReadingsProvider implements ReadingsProvider {
    private static final List<Channel> CHANNELS=List.of(
            new Channel("t1","Температура t1 (архив)","°C"), new Channel("t2","Температура t2 (архив)","°C"));
    private final JdbcTemplate jdbc;
    private final PilotProperties properties;
    private final Clock clock;
    public PilotReadingsProvider(JdbcTemplate jdbc, PilotProperties properties, Clock clock) {
        this.jdbc=jdbc; this.properties=properties; this.clock=clock;
    }
    @Override public Channels channels(DeviceSource device) {
        if(!properties.enabled() || !PilotSnapshotStore.INSTALLATION.equals(device.installationId())
                || !properties.deviceIds().contains(device.vzljotDeviceId())
                || !PilotSnapshotStore.id("device",device.vzljotDeviceId()).equals(device.id())) throw UnavailableReadingsProvider.unavailable();
        var result=jdbc.query("""
            SELECT period_start,period_end,captured_at FROM pilot_snapshot
            WHERE version=? AND installation_id=? AND schema_fingerprint=?
            """,(r,n)->new Instant[]{r.getTimestamp(1).toInstant(),r.getTimestamp(2).toInstant(),r.getTimestamp(3).toInstant()},
                device.mappingVersion(),device.installationId(),device.schemaFingerprint());
        if(result.isEmpty()) throw UnavailableReadingsProvider.unavailable();
        var times=result.getFirst();
        if (!times[0].equals(properties.start()) || !times[1].equals(properties.end()))
            throw UnavailableReadingsProvider.unavailable();
        var warnings=new ArrayList<Warning>();
        warnings.add(new Warning("PILOT_SNAPSHOT", "Пилотный архив Vzljot. Состояние обновления показано в разделе «Интеграции». Показаны исходные SourceTime в МСК без сдвига; смысл границ интервала ещё проверяется."));
        warnings.add(new Warning("QUALITY_NOT_DECODED", "Флаги качества прибора не расшифрованы: числовые значения имеют качество UNKNOWN, а не OK."));
        if(times[2].isBefore(clock.instant().minusSeconds(600))) warnings.add(new Warning("PILOT_SNAPSHOT_OLD", "Снимок получен более 10 минут назад; это сохранённые данные, не текущий опрос Vzljot."));
        return new Channels(device.id(),device.vzljotDeviceId(),CHANNELS,List.of("RAW_HOURLY"),
                new Source("VZLJOT",PilotGateway.TABLE,device.mappingVersion(),times[2],"Europe/Moscow",3600),
                times[0],times[1],List.copyOf(warnings));
    }
    @Override public List<Row> read(DeviceSource device, Query query, Instant after, int limit) {
        var metadata=channels(device);
        if(query.start().isBefore(metadata.availableStart()) || query.end().isAfter(metadata.availableEnd()))
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"PILOT_PERIOD_OUTSIDE_SNAPSHOT","Выберите период внутри подготовленного пилотного снимка.");
        if(limit<1 || limit>501 || !query.deviceId().equals(device.id()) || query.channels().isEmpty()
                || !List.of("t1","t2").containsAll(query.channels())) throw new IllegalArgumentException("Invalid pilot query");
        var first=query.start().truncatedTo(ChronoUnit.HOURS);
        if(first.isBefore(query.start())) first=first.plus(1,ChronoUnit.HOURS);
        if(after!=null) first=first.isAfter(after)?first:after.plus(1,ChronoUnit.HOURS);
        var end=first.plus(limit,ChronoUnit.HOURS);
        if(end.isAfter(query.end())) end=query.end();
        if(!first.isBefore(end)) return List.of();
        var stored=new HashMap<Instant,Map<String,Value>>();
        jdbc.query("""
            SELECT source_time,t1,t2 FROM pilot_reading
            WHERE snapshot_version=? AND device_id=? AND source_time>=? AND source_time<? ORDER BY source_time
            """,r->{
                var values=new HashMap<String,Value>();
                for(var channel:query.channels()) {
                    var value=r.getBigDecimal(channel);
                    values.put(channel,new Value(value,value==null?Quality.NULL_VALUE:Quality.UNKNOWN));
                }
                stored.put(r.getTimestamp(1).toInstant(),Map.copyOf(values));
            },device.mappingVersion(),device.id(),Timestamp.from(first),Timestamp.from(end));
        var rows=new ArrayList<Row>();
        for(var time=first;time.isBefore(end);time=time.plus(1,ChronoUnit.HOURS)) {
            var values=stored.get(time);
            if(values==null) {
                var missing=new HashMap<String,Value>();
                query.channels().forEach(channel->missing.put(channel,new Value(null,Quality.MISSING_TIMESTAMP)));
                values=Map.copyOf(missing);
            }
            rows.add(new Row(time,values));
        }
        return List.copyOf(rows);
    }
}
