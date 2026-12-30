package ru.vzljot.platform.operations;

import static org.assertj.core.api.Assertions.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false","app.operations.sampling-enabled=false"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperationalActorGuardIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="actor_guard_"+UUID.randomUUID().toString().replace("-","");
    @Autowired JdbcTemplate jdbc;
    @Autowired OperationalActorGuard guard;
    @Autowired PlatformTransactionManager transactions;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));
        r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}
    AuthenticatedUser actor() {
        var user=UUID.randomUUID();var session=UUID.randomUUID();var now=Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES (?,?,?,'synthetic-no-login',false,?,?,?)",
            user,"guard-fixture-"+user,"Synthetic actor guard",now,now,now);
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'OPERATOR',?)",user,now);
        jdbc.update("INSERT INTO application_session(id,token_hash,user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at) VALUES (?,?,?,?,?,?,?)",
            session,UUID.randomUUID().toString().replace("-","").repeat(2),user,now,now,
            Timestamp.from(Instant.now().plusSeconds(300)),Timestamp.from(Instant.now().plusSeconds(3600)));
        return new AuthenticatedUser(user,session,"fixture","Synthetic guard",Set.of(RoleCode.OPERATOR),RoleCode.OPERATOR.permissions(),false);
    }
    void await(CountDownLatch latch) {
        try {if(!latch.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Synthetic transaction timed out");}
        catch(InterruptedException interrupted) {Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}
    }
    @Test void independentOperatorsProceedWhileAdministrationRemainsExcluded() throws Exception {
        var first=actor();var second=actor();var locked=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(2)) {
            var holding=executor.submit(()->new TransactionTemplate(transactions).execute(s->{
                guard.lock(first,"issues.edit");locked.countDown();await(release);return true;
            }));
            try {
                await(locked);
                var independent=executor.submit(()->new TransactionTemplate(transactions).execute(s->{
                    guard.lock(second,"issues.edit");
                    return jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(761330182)",Boolean.class);
                }));
                assertThat(independent.get(5,TimeUnit.SECONDS)).isFalse();
            } finally {release.countDown();}
            assertThat(holding.get(5,TimeUnit.SECONDS)).isTrue();
        }
        Boolean administrationAvailable=new TransactionTemplate(transactions).execute(s->
            jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(761330182)",Boolean.class));
        assertThat(administrationAvailable).isTrue();
    }
    @Test void administrationDemotionCommitsBeforeWaitingActorIsRechecked() throws Exception {
        var actor=actor();var locked=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(2)) {
            var administration=executor.submit(()->new TransactionTemplate(transactions).execute(s->{
                jdbc.queryForObject("SELECT pg_advisory_xact_lock(761330182)",Object.class);
                jdbc.update("UPDATE user_role SET role_code='VIEWER' WHERE user_id=?",actor.userId());
                locked.countDown();await(release);return true;
            }));
            try {
                await(locked);
                var writing=executor.submit(()->{
                    try {new TransactionTemplate(transactions).executeWithoutResult(s->guard.lock(actor,"issues.edit"));return "UNEXPECTED_ALLOWED";}
                    catch(ApiException denied) {return denied.code();}
                });
                var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_locks WHERE locktype='advisory' AND classid=0 AND objid=761330182 AND mode='ShareLock' AND NOT granted)",Boolean.class))) {
                    if(System.nanoTime()>deadline)throw new IllegalStateException("Actor did not wait on administration fence");
                    Thread.sleep(10);
                }
                assertThat(writing.isDone()).isFalse();release.countDown();
                assertThat(writing.get(5,TimeUnit.SECONDS)).isEqualTo("ACCESS_DENIED");
            } finally {release.countDown();}
            assertThat(administration.get(5,TimeUnit.SECONDS)).isTrue();
        }
    }
}
