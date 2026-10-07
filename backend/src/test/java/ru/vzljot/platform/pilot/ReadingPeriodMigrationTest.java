package ru.vzljot.platform.pilot;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
class ReadingPeriodMigrationTest {
    @Test void versionSixteenUpgradePreservesSevenDaySnapshotsAndPointerWhileAcceptingExactlyThirtyOneDays() {
        String schema="period_migration_"+UUID.randomUUID().toString().replace("-","");
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+schema,
            System.getenv("TEST_POSTGRES_USER"),System.getenv("TEST_POSTGRES_PASSWORD")));
        var config=Flyway.configure().dataSource(System.getenv("TEST_POSTGRES_URL"),System.getenv("TEST_POSTGRES_USER"),System.getenv("TEST_POSTGRES_PASSWORD"))
            .schemas(schema).defaultSchema(schema).locations("classpath:db/migration");
        try {
            config.target("16").load().migrate();
            jdbc.update("INSERT INTO vzljot_installation(id,installation_code,database_product,created_at,updated_at) VALUES (?,'SYNTHETIC','SYNTHETIC',now(),now())",PilotSnapshotStore.INSTALLATION);
            jdbc.update("INSERT INTO pilot_snapshot VALUES('seven-day',?,'fingerprint','2026-09-01T00:00:00Z','2026-09-08T00:00:00Z',now())",PilotSnapshotStore.INSTALLATION);
            jdbc.update("INSERT INTO pilot_refresh_status(id,last_attempt_at,last_success_at,current_snapshot_version) VALUES(1,now(),now(),'seven-day')");
            assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO pilot_snapshot VALUES('old-refusal',?,'fingerprint','2026-09-01T00:00:00Z','2026-10-02T00:00:00Z',now())",PilotSnapshotStore.INSTALLATION));
            config.target("17").load().migrate();
            assertEquals("seven-day",jdbc.queryForObject("SELECT current_snapshot_version FROM pilot_refresh_status",String.class));
            assertEquals(7,jdbc.queryForObject("SELECT extract(day FROM period_end-period_start)::integer FROM pilot_snapshot WHERE version='seven-day'",Integer.class));
            jdbc.update("INSERT INTO pilot_snapshot VALUES('thirty-one-day',?,'fingerprint','2026-09-01T00:00:00Z','2026-10-02T00:00:00Z',now())",PilotSnapshotStore.INSTALLATION);
            assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO pilot_snapshot VALUES('new-refusal',?,'fingerprint','2026-09-01T00:00:00Z','2026-10-02T01:00:00Z',now())",PilotSnapshotStore.INSTALLATION));
            assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM pilot_snapshot",Integer.class));
        } finally {jdbc.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");}
    }
}
