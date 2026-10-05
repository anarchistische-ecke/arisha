package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import ru.vzljot.platform.pilot.PilotSnapshotStore;

@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
class InventoryOwnershipMigrationTest {
    String schema;
    JdbcTemplate jdbc;
    Flyway migration(String target) {
        var config=Flyway.configure().dataSource(System.getenv("TEST_POSTGRES_URL"),System.getenv("TEST_POSTGRES_USER"),System.getenv("TEST_POSTGRES_PASSWORD"))
            .schemas(schema).defaultSchema(schema).locations("classpath:db/migration");
        if(target!=null) config.target(target);
        return config.load();
    }
    @BeforeEach void setup() {
        schema="ownership_migration_"+UUID.randomUUID().toString().replace("-","");
        migration("11").migrate();
        jdbc=new JdbcTemplate(new DriverManagerDataSource(System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+schema,
            System.getenv("TEST_POSTGRES_USER"),System.getenv("TEST_POSTGRES_PASSWORD")));
        jdbc.update("INSERT INTO vzljot_installation(id,installation_code,database_product,recognized_mapping_version,created_at,updated_at) VALUES (?,'PILOT','Microsoft SQL Server','selected',now(),now())",PilotSnapshotStore.INSTALLATION);
        for(var version:new String[]{"selected","newer-unselected"})
            jdbc.update("INSERT INTO pilot_snapshot(version,installation_id,schema_fingerprint,period_start,period_end,captured_at) VALUES (?,?,'fingerprint',now(),now()+interval '1 hour',now())",version,PilotSnapshotStore.INSTALLATION);
        jdbc.update("INSERT INTO pilot_refresh_status(id,last_attempt_at,last_success_at) VALUES (1,now(),now())");
    }
    @AfterEach void cleanup() { if(jdbc!=null) jdbc.execute("DROP SCHEMA "+schema+" CASCADE"); }
    @Test void preservesSelectedReadingPointerAndAssignsExistingWriterOwners() {
        var full=UUID.randomUUID();
        jdbc.update("INSERT INTO vzljot_installation(id,installation_code,database_product,created_at,updated_at) VALUES (?,'FULL','SYNTHETIC_FIXTURE',now(),now())",full);
        jdbc.update("INSERT INTO inventory_snapshot_state(installation_id,attempt_id,last_attempt_at,generation) VALUES (?,?,now(),7)",full,UUID.randomUUID());
        migration(null).migrate();
        assertThat(jdbc.queryForObject("SELECT current_snapshot_version FROM pilot_refresh_status WHERE id=1",String.class)).isEqualTo("selected");
        assertThat(jdbc.queryForObject("SELECT owner FROM inventory_publication_owner WHERE installation_id=?",String.class,PilotSnapshotStore.INSTALLATION)).isEqualTo("PILOT");
        assertThat(jdbc.queryForObject("SELECT owner FROM inventory_publication_owner WHERE installation_id=?",String.class,full)).isEqualTo("FULL");
        assertThat(jdbc.queryForObject("SELECT generation FROM inventory_snapshot_state WHERE installation_id=?",Long.class,full)).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT owner_epoch FROM inventory_snapshot_state WHERE installation_id=?",Long.class,full)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_refresh_runtime",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_activation_control",Integer.class)).isZero();
    }
    @Test void unknownLegacyReadingPointerRemainsUnavailable() {
        jdbc.update("UPDATE vzljot_installation SET recognized_mapping_version='unrecognized' WHERE id=?",PilotSnapshotStore.INSTALLATION);
        migration(null).migrate();
        assertThat(jdbc.queryForObject("SELECT current_snapshot_version FROM pilot_refresh_status WHERE id=1",String.class)).isNull();
    }
    @Test void refusesMixedLegacyInventoryAndRollsBackMigration() {
        jdbc.update("INSERT INTO inventory_snapshot_state(installation_id,attempt_id,last_attempt_at) VALUES (?,?,now())",PilotSnapshotStore.INSTALLATION,UUID.randomUUID());
        assertThatThrownBy(()->migration(null).migrate()).hasStackTraceContaining("INVENTORY_LEGACY_OWNER_CONFLICT");
        assertThat(jdbc.queryForObject("SELECT to_regclass('inventory_publication_owner')::text",String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT max(version::integer) FROM flyway_schema_history WHERE success",Integer.class)).isEqualTo(11);
    }
}
