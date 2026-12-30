package ru.vzljot.platform.issues;

import static org.assertj.core.api.Assertions.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.history.HistoryWriter;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false","app.operations.sampling-enabled=false",
    "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IssueSchemaIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="issues_schema_"+UUID.randomUUID().toString().replace("-","");
    @Autowired JdbcTemplate jdbc;
    @Autowired HistoryWriter history;
    UUID issue,user,uute;
    Instant now=Instant.parse("2026-11-04T16:00:00Z");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));
        r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}
    @BeforeEach void setup() {
        user=UUID.randomUUID();issue=UUID.randomUUID();
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES (?,?,?,'not-a-login-password',false,?,?,?)",
            user,"issue-fixture-"+user,"Synthetic issue author",Timestamp.from(now),Timestamp.from(now),Timestamp.from(now));
        uute=jdbc.queryForObject("SELECT id FROM uute_binding WHERE active AND review_state='REVIEWED' ORDER BY id LIMIT 1",UUID.class);
        jdbc.update("""
            INSERT INTO issue(id,uute_binding_id,state,field_values,detected_at,origin,created_by,updated_by,created_at,updated_at)
            VALUES (?,?,'OPEN','{"description":"Synthetic fault","priority":"NORMAL"}',?,'APPLICATION',?,?,?,?)
            """,issue,uute,Timestamp.from(now),user,user,Timestamp.from(now),Timestamp.from(now));
    }
    UUID event(String type) {
        return history.record(new HistoryWriter.Change("ISSUE",issue,type,"APPLICATION",user,now,"EXACT",null,now,
            null,Map.of("state","OPEN"),Map.of("reason","Synthetic schema verification"),Map.of()));
    }
    @Test void commentsTransitionsAndReceiptsCannotBeRewrittenOrErased() {
        var comment=UUID.randomUUID();var transition=UUID.randomUUID();var command=UUID.randomUUID();
        jdbc.update("INSERT INTO issue_comment(id,issue_id,author_user_id,body,work_log,source,event_id,created_at) VALUES (?,?,?,'Synthetic work log',true,'APPLICATION',?,?)",
            comment,issue,user,event("ISSUE_COMMENT_ADDED"),Timestamp.from(now));
        jdbc.update("INSERT INTO issue_transition(id,issue_id,from_state,to_state,actor_user_id,reason,event_id,created_at) VALUES (?,?,'OPEN','IN_PROGRESS',?,'Synthetic transition',?,?)",
            transition,issue,user,event("ISSUE_STATE_CHANGED"),Timestamp.from(now));
        jdbc.update("INSERT INTO issue_command(id,actor_user_id,request_key,request_sha256,issue_id,response_snapshot,event_id,created_at) VALUES (?,?,? ,?,?, '{}'::jsonb,?,?)",
            command,user,"synthetic-request-"+command,"a".repeat(64),issue,event("ISSUE_UPDATED"),Timestamp.from(now));
        for(var table:List.of("issue_comment","issue_transition","issue_command")) {
            assertThatThrownBy(()->jdbc.update("UPDATE "+table+" SET created_at=created_at WHERE issue_id=?",issue)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(()->jdbc.update("DELETE FROM "+table+" WHERE issue_id=?",issue)).isInstanceOf(DataAccessException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE issue_id=?",Integer.class,issue)).isEqualTo(1);
        }
        assertThatThrownBy(()->jdbc.update("DELETE FROM issue WHERE id=?",issue)).isInstanceOf(DataAccessException.class);
    }
    @Test void resolutionRequiresBothSummaryAndTimestampAndReopeningClearsTimestamp() {
        assertThatThrownBy(()->jdbc.update("UPDATE issue SET state='RESOLVED' WHERE id=?",issue)).isInstanceOf(DataAccessException.class);
        jdbc.update("UPDATE issue SET state='IN_PROGRESS' WHERE id=?",issue);
        assertThatThrownBy(()->jdbc.update("UPDATE issue SET state='RESOLVED',resolved_at=? WHERE id=?",Timestamp.from(now),issue)).isInstanceOf(DataAccessException.class);
        jdbc.update("UPDATE issue SET state='RESOLVED',resolved_at=?,field_values=field_values || '{\"resolutionSummary\":\"Synthetic restored operation\"}'::jsonb WHERE id=?",Timestamp.from(now),issue);
        assertThatThrownBy(()->jdbc.update("UPDATE issue SET state='IN_PROGRESS' WHERE id=?",issue)).isInstanceOf(DataAccessException.class);
        jdbc.update("UPDATE issue SET state='IN_PROGRESS',resolved_at=NULL WHERE id=?",issue);
        assertThat(jdbc.queryForObject("SELECT resolved_at IS NULL FROM issue WHERE id=?",Boolean.class,issue)).isTrue();
    }
    @Test void invalidGraphEdgesAndEmptyReasonsCannotBeRecorded() {
        for(var before:IssuePolicy.STATES)for(var after:IssuePolicy.STATES)
            assertThat(jdbc.queryForObject("SELECT issue_transition_allowed(?::varchar,?::varchar)",Boolean.class,before,after))
                .isEqualTo(IssuePolicy.next(before).contains(after));
        for(var edge:List.of("OPEN:RESOLVED","CANCELLED:OPEN","RESOLVED:OPEN","OPEN:OPEN","UNKNOWN:OPEN")) {
            var parts=edge.split(":");
            assertThatThrownBy(()->jdbc.update("INSERT INTO issue_transition(id,issue_id,from_state,to_state,actor_user_id,reason,event_id,created_at) VALUES (?,?,?,?,?,'Synthetic reason',?,?)",
                UUID.randomUUID(),issue,parts[0],parts[1],user,event("ISSUE_STATE_CHANGED"),Timestamp.from(now))).isInstanceOf(DataAccessException.class);
        }
        assertThatThrownBy(()->jdbc.update("INSERT INTO issue_transition(id,issue_id,from_state,to_state,actor_user_id,reason,event_id,created_at) VALUES (?,?,'OPEN','CANCELLED',?,' ',?,?)",
            UUID.randomUUID(),issue,user,event("ISSUE_STATE_CHANGED"),Timestamp.from(now))).isInstanceOf(DataAccessException.class);
    }
    @Test void externalAuthorUncertaintyIsRepresentableWithoutInventingALocalAuthor() {
        assertThatThrownBy(()->jdbc.update("INSERT INTO issue_comment(id,issue_id,body,work_log,source,event_id,created_at) VALUES (?,?,'Synthetic comment',false,'APPLICATION',?,?)",
            UUID.randomUUID(),issue,event("ISSUE_COMMENT_ADDED"),Timestamp.from(now))).isInstanceOf(DataAccessException.class);
        var external=UUID.randomUUID();
        jdbc.update("INSERT INTO issue_comment(id,issue_id,body,work_log,source,event_id,created_at) VALUES (?,?,'Synthetic retained external comment',false,'SHEET_LIVE',?,?)",
            external,issue,event("ISSUE_COMMENT_IMPORTED"),Timestamp.from(now));
        assertThat(jdbc.queryForObject("SELECT author_user_id IS NULL FROM issue_comment WHERE id=?",Boolean.class,external)).isTrue();
    }
}
