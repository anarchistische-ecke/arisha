package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ru.vzljot.platform.IsolatedSchemaTest;

/** A single physical connection must be sufficient for each composite detail.
 * No test transaction hides a nested borrow in a JDBC row mapper. */
@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false",
    "app.operations.sampling-enabled=false","spring.datasource.hikari.maximum-pool-size=2",
    "spring.datasource.hikari.minimum-idle=1",
    "spring.datasource.hikari.connection-timeout=1000",
    "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InventoryDetailPoolIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="inventory_detail_pool_"+UUID.randomUUID().toString().replace("-","");
    @Autowired InventoryRepository inventory;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.zaxxer.hikari.HikariDataSource pool;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv().getOrDefault("TEST_POSTGRES_USER","vzljot_app"));
        r.add("spring.datasource.password",()->System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD","vzljot_dev_only"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @AfterAll void cleanup(){ stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}
    @BeforeAll void restrictPoolAfterFlyway() throws InterruptedException {
        // Flyway itself needs two connections while acquiring its migration
        // lock. Restrict only the application readers after migrations finish.
        pool.setMaximumPoolSize(1);pool.getHikariPoolMXBean().softEvictConnections();
        for(int i=0;i<100&&pool.getHikariPoolMXBean().getTotalConnections()>1;i++)Thread.sleep(10);
        assertThat(pool.getHikariPoolMXBean().getTotalConnections()).isLessThanOrEqualTo(1);
    }

    UUID first(String table){return jdbc.queryForObject("SELECT id FROM "+table+" ORDER BY id LIMIT 1",UUID.class);}

    @Test void deviceDetailDoesNotBorrowASecondConnection(){
        var id=first("vz_device_ref");var value=inventory.device(id).orElseThrow();
        assertThat(value.id()).isEqualTo(id);
        assertThat(value.currentAttachments()).isNotEmpty();
        assertThat(value.attachmentCount()).isPositive();
    }

    @Test void nodeDetailRetainsSchemesWithOneConnection(){
        var id=jdbc.queryForObject("SELECT node_id FROM vz_measure_scheme_ref ORDER BY id LIMIT 1",UUID.class);
        var value=inventory.node(id).orElseThrow();
        assertThat(value.id()).isEqualTo(id);assertThat(value.meteringSchemes()).isNotEmpty();
        assertThat(value.meteringSchemes()).allSatisfy(s->assertThat(s.nodeId()).isEqualTo(id));
    }

    @Test void uuteDetailRetainsNodeSchemeAndDevicesWithOneConnection(){
        var id=first("uute_binding");var value=inventory.uute(id).orElseThrow();
        assertThat(value.id()).isEqualTo(id);assertThat(value.meteringScheme()).isNotNull();
        assertThat(value.meteringScheme().nodeId()).isEqualTo(value.node().id());
        assertThat(value.devices()).isNotEmpty();
    }

    @Test void uuteSchemeKeepsItsOwnSourceTimeDatesAndInactiveExcludedState(){
        var id=first("uute_binding");
        var scheme=jdbc.queryForObject("SELECT measure_scheme_id FROM uute_binding WHERE id=?",UUID.class,id);
        jdbc.update("UPDATE vz_measure_scheme_ref SET name='=Retained scheme',external_scheme_definition_id=3333,external_node_equip_id=4444,"
            +"active_from=DATE '2020-01-02',active_to=DATE '2021-03-04',excluded=true,active=false,source_updated_at=TIMESTAMPTZ '2020-01-02T03:04:05Z' WHERE id=?",scheme);
        var value=inventory.uute(id).orElseThrow().meteringScheme();
        assertThat(value.id()).isEqualTo(scheme);assertThat(value.name()).isEqualTo("=Retained scheme");
        assertThat(value.vzljotSchemeDefinitionId()).isEqualTo(3333);assertThat(value.vzljotNodeEquipId()).isEqualTo(4444);
        assertThat(value.activeFrom()).isEqualTo(java.time.LocalDate.parse("2020-01-02"));
        assertThat(value.activeTo()).isEqualTo(java.time.LocalDate.parse("2021-03-04"));
        assertThat(value.excluded()).isTrue();assertThat(value.active()).isFalse();
        assertThat(value.sourceUpdatedAt()).isEqualTo(java.time.Instant.parse("2020-01-02T03:04:05Z"));
    }

    @Test void twentyFiveConcurrentCompositeReadersShareTheBoundedPool() throws Exception {
        var device=first("vz_device_ref");var node=first("vz_node_ref");var uute=first("uute_binding");
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(25)){
            var futures=new ArrayList<java.util.concurrent.Future<Boolean>>();
            for(int i=0;i<25;i++)futures.add(pool.submit(()->{
                if(!start.await(5,TimeUnit.SECONDS))throw new IllegalStateException("Readers did not start together");
                return inventory.device(device).orElseThrow().id().equals(device)
                    && inventory.node(node).orElseThrow().id().equals(node)
                    && inventory.uute(uute).orElseThrow().id().equals(uute);
            }));
            start.countDown();
            for(var future:futures)assertThat(future.get(20,TimeUnit.SECONDS)).isTrue();
        }
    }
}
