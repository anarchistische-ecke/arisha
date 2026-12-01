package ru.vzljot.platform.reporting;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
class ReportScheduleRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    ReportScheduleRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    List<Schedule> recent(UUID owner) {
        return jdbc.query("SELECT * FROM report_schedule WHERE owner_id=? ORDER BY created_at DESC,id DESC LIMIT 100",
            this::row, owner);
    }

    Optional<Schedule> find(UUID owner, UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM report_schedule WHERE owner_id=? AND id=?" + (lock ? " FOR UPDATE" : ""),
            this::row, owner, id).stream().findFirst();
    }

    Schedule insert(UUID owner, Configuration settings) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO report_schedule(id,owner_id,profile_id,name,day_of_month,run_time,time_zone,selection_json,settings_json,
                enabled,version,created_at,updated_at)
            VALUES(?,?,?,?,?,?,?,?,?,false,1,clock_timestamp(),clock_timestamp())
            """, id, owner, settings.profileId(), settings.name(), settings.rule().day(), settings.rule().time(),
            settings.rule().zone().getId(), json.writeValueAsString(settings.deviceIds()), json.writeValueAsString(settings.settings()));
        return find(owner, id, false).orElseThrow();
    }

    void update(Schedule existing, Configuration config, Tgk01MonthlySchedule.Occurrence next) {
        jdbc.update("""
            UPDATE report_schedule SET profile_id=?,name=?,day_of_month=?,run_time=?,time_zone=?,selection_json=?,settings_json=?,
                enabled=?,next_run_at=?,next_period_start=?,next_period_end_exclusive=?,retry_at=NULL,error_code=NULL,
                version=version+1,updated_at=clock_timestamp()
            WHERE id=?
            """, config.profileId(), config.name(), config.rule().day(), config.rule().time(), config.rule().zone().getId(),
            json.writeValueAsString(config.deviceIds()), json.writeValueAsString(config.settings()), next != null,
            timestamp(next), start(next), end(next), existing.id());
    }

    List<Schedule> due(Instant now) {
        return jdbc.query("""
            SELECT * FROM report_schedule WHERE enabled AND COALESCE(retry_at,next_run_at)<=?
            ORDER BY COALESCE(retry_at,next_run_at),id LIMIT 5
            """, this::row, Timestamp.from(now));
    }

    boolean advance(Schedule expected, Tgk01MonthlySchedule.Occurrence next, Instant now) {
        return jdbc.update("""
            UPDATE report_schedule SET next_run_at=?,next_period_start=?,next_period_end_exclusive=?,retry_at=NULL,
                error_code=NULL,last_run_at=?
            WHERE id=? AND version=? AND enabled AND next_run_at=? AND COALESCE(retry_at,next_run_at)<=?
            """, timestamp(next), start(next), end(next), timestamp(expected.next()), expected.id(), expected.version(),
            timestamp(expected.next()), Timestamp.from(now)) == 1;
    }

    void retry(Schedule expected, String error, Instant after, Instant now) {
        jdbc.update("""
            UPDATE report_schedule SET retry_at=?,error_code=?
            WHERE id=? AND version=? AND enabled AND next_run_at=? AND COALESCE(retry_at,next_run_at)<=?
            """, Timestamp.from(after), error, expected.id(), expected.version(), timestamp(expected.next()), Timestamp.from(now));
    }

    void stop(Schedule expected, String error) {
        jdbc.update("""
            UPDATE report_schedule SET enabled=false,next_run_at=NULL,next_period_start=NULL,next_period_end_exclusive=NULL,
                retry_at=NULL,error_code=?,version=version+1,updated_at=clock_timestamp()
            WHERE id=? AND version=? AND enabled AND next_run_at=?
            """, error, expected.id(), expected.version(), timestamp(expected.next()));
    }

    private Schedule row(ResultSet rs, int row) throws SQLException {
        var rule = new ReportSchedulePreviewController.Rule(rs.getInt("day_of_month"),
            rs.getObject("run_time", LocalTime.class), ZoneId.of(rs.getString("time_zone")));
        var config = new Configuration(rs.getObject("profile_id", UUID.class), rs.getString("name"), rule,
            json.readValue(rs.getString("selection_json"), new TypeReference<List<Integer>>() {}),
            json.readValue(rs.getString("settings_json"), new TypeReference<Map<String, String>>() {}));
        Instant nextRun = time(rs, "next_run_at");
        var next = nextRun == null ? null : new Tgk01MonthlySchedule.Occurrence(nextRun,
            rs.getObject("next_period_start", LocalDate.class), rs.getObject("next_period_end_exclusive", LocalDate.class));
        return new Schedule(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class), config,
            rs.getInt("version"), next, time(rs, "retry_at"), time(rs, "last_run_at"), rs.getString("error_code"));
    }

    private static Instant time(ResultSet rs, String column) throws SQLException {
        var value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Timestamp timestamp(Tgk01MonthlySchedule.Occurrence occurrence) {
        return occurrence == null ? null : Timestamp.from(occurrence.runAt());
    }

    private static LocalDate start(Tgk01MonthlySchedule.Occurrence occurrence) {
        return occurrence == null ? null : occurrence.periodStart();
    }

    private static LocalDate end(Tgk01MonthlySchedule.Occurrence occurrence) {
        return occurrence == null ? null : occurrence.periodEndExclusive();
    }

    record Configuration(UUID profileId, String name, ReportSchedulePreviewController.Rule rule, List<Integer> deviceIds,
                         Map<String, String> settings) {}
    record Schedule(UUID id, UUID owner, Configuration config, int version, Tgk01MonthlySchedule.Occurrence next,
                    Instant retryAt, Instant lastRunAt, String errorCode) {}
}
