package ru.vzljot.platform.identity;

import static org.assertj.core.api.Assertions.*;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.ObjectMapper;
import ru.vzljot.platform.IsolatedSchemaTest;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false","app.security.secure-cookie=false"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UserAdministrationIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="users_test_"+UUID.randomUUID().toString().replace("-", "");
    static final String PASSWORD="Original-staff-password-2026";
    static final String TEMPORARY="Temporary-staff-password-2026";
    static final String REPLACEMENT="Replacement-staff-password-2026";
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper json;
    @Autowired Environment environment;
    @Autowired MutableClock clock;
    UUID adminId,staffId;String adminName,staffName,base;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv().getOrDefault("TEST_POSTGRES_USER","vzljot_app"));
        r.add("spring.datasource.password",()->System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD","vzljot_dev_only"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @BeforeEach void prepare(){
        clock.now.set(Instant.parse("2026-10-01T00:00:00Z"));base="http://127.0.0.1:"+environment.getProperty("local.server.port");
        adminId=seed("ADMINISTRATOR");staffId=seed("VIEWER");adminName=name(adminId);staffName=name(staffId);
    }
    UUID seed(String role){var id=UUID.randomUUID();jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES (?,?,?, ?,false,now(),now(),now())",id,"staff_"+id,"Staff "+id,encoder.encode(PASSWORD));jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,?,now())",id,role);return id;}
    String name(UUID id){return jdbc.queryForObject("SELECT username FROM app_user WHERE id=?",String.class,id);}
    @AfterAll void cleanup(){ stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE");}
    class Browser implements AutoCloseable {
        final CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        final HttpClient client=HttpClient.newBuilder().cookieHandler(cookies).build();
        Browser()throws Exception{request("GET","/api/v1/session",null,true);}
        HttpResponse<String> request(String method,String path,Object data,boolean csrf)throws Exception{
            var b=HttpRequest.newBuilder(URI.create(base+path));
            if(csrf)cookies.getCookieStore().getCookies().stream().filter(c->c.getName().equals("XSRF-TOKEN")).findFirst().ifPresent(c->b.header("X-XSRF-TOKEN",c.getValue()));
            b.method(method,data==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data)));
            if(data!=null)b.header("Content-Type","application/json");return client.send(b.build(),HttpResponse.BodyHandlers.ofString());
        }
        HttpResponse<String> login(String username,String password)throws Exception{return request("POST","/api/v1/session/login",Map.of("username",username,"password",password),true);}
        String proof(String action)throws Exception{var r=request("POST","/api/v1/session/reauthenticate",Map.of("password",PASSWORD,"action",action),true);assertThat(r.statusCode()).isEqualTo(200);return json.readTree(r.body()).path("proof").asText();}
        public void close(){client.close();}
    }
    Browser admin()throws Exception{var b=new Browser();assertThat(b.login(adminName,PASSWORD).statusCode()).isEqualTo(200);return b;}
    UserAdministrationService.Account account(Browser browser,UUID id)throws Exception{var r=browser.request("GET","/api/v1/administration/users/"+id,null,true);assertThat(r.statusCode()).isEqualTo(200);return json.readValue(r.body(),UserAdministrationService.Account.class);}
    Map<String,Object> common(Browser b,UUID id)throws Exception{return new HashMap<>(Map.of("expectedVersion",account(b,id).version(),"reason","Synthetic account lifecycle","reauthenticationProof",b.proof("users.manage")));}
    HttpResponse<String> update(Browser b,UUID id,boolean enabled,List<String> roles)throws Exception{var body=common(b,id);body.putAll(Map.of("enabled",enabled,"roles",roles,"displayName","Updated staff"));return b.request("PUT","/api/v1/administration/users/"+id,body,true);}
    String code(HttpResponse<String> r){return json.readTree(r.body()).path("code").asText();}
    @Test void deniesAnonymousViewerForcedAdminAndMissingCsrf()throws Exception{
        try(var b=new Browser()){assertThat(b.request("GET","/api/v1/administration/users",null,true).statusCode()).isEqualTo(401);b.login(staffName,PASSWORD);assertThat(b.request("GET","/api/v1/administration/users",null,true).statusCode()).isEqualTo(403);assertThat(b.request("GET","/api/v1/administration/users/"+staffId+"/audit",null,true).statusCode()).isEqualTo(403);}
        try(var b=admin()){assertThat(b.request("POST","/api/v1/administration/users",Map.of(),false).statusCode()).isEqualTo(403);jdbc.update("UPDATE app_user SET force_password_change=true WHERE id=?",adminId);var denied=b.request("GET","/api/v1/administration/users",null,true);assertThat(code(denied)).isEqualTo("PASSWORD_CHANGE_REQUIRED");}
    }
    @Test void compromisedCreationDoesNotCreateAccountAuditOrConsumeProof() throws Exception {
        try (var b = admin()) {
            var username = "blocked_create_" + UUID.randomUUID();
            var proof = b.proof("users.manage");
            var body = new HashMap<String,Object>(Map.of("username", username, "displayName", "Policy fixture", "roles", List.of("VIEWER"),
                    "reason", "Password policy fixture", "reauthenticationProof", proof, "temporaryPassword", "123456789012"));
            var response = b.request("POST", "/api/v1/administration/users", body, true);
            assertThat(response.statusCode()).isEqualTo(422); assertThat(code(response)).isEqualTo("PASSWORD_COMPROMISED");
            assertThat(response.body()).doesNotContain("123456789012", proof);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE username=?", Integer.class, username)).isZero();
            body.put("temporaryPassword", TEMPORARY);
            assertThat(b.request("POST", "/api/v1/administration/users", body, true).statusCode()).isEqualTo(201);
        }
    }

    @Test void compromisedResetDoesNotRevokeSessionAlterAccountOrConsumeProof() throws Exception {
        try (var b = admin(); var staff = new Browser()) {
            assertThat(staff.login(staffName, PASSWORD).statusCode()).isEqualTo(200);
            var before = account(b, staffId);
            var hash = jdbc.queryForObject("SELECT password_hash FROM app_user WHERE id=?", String.class, staffId);
            var body = common(b, staffId); body.put("temporaryPassword", "123456789012");
            var path = "/api/v1/administration/users/" + staffId + "/reset-password";
            var response = b.request("POST", path, body, true);
            assertThat(response.statusCode()).isEqualTo(422); assertThat(code(response)).isEqualTo("PASSWORD_COMPROMISED");
            assertThat(account(b, staffId)).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT password_hash FROM app_user WHERE id=?", String.class, staffId)).isEqualTo(hash);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE entity_type='USER' AND entity_id=?", Integer.class, staffId)).isZero();
            assertThat(staff.request("GET", "/api/v1/devices", null, true).statusCode()).isEqualTo(200);
            body.put("temporaryPassword", TEMPORARY);
            assertThat(b.request("POST", path, body, true).statusCode()).isEqualTo(200);
            assertThat(staff.request("GET", "/api/v1/devices", null, true).statusCode()).isEqualTo(401);
        }
    }

    @Test void createsNormalizedAccountRequiresRotationAndNeverReturnsCredentials()throws Exception{
        try(var b=admin();var created=new Browser()){
            var username="new_"+UUID.randomUUID();var proof=b.proof("users.manage");var body=Map.of("username",username.toUpperCase(Locale.ROOT),"displayName","New staff","roles",List.of("VIEWER"),"temporaryPassword",TEMPORARY,"reason","New fixture staff","reauthenticationProof",proof);
            var r=b.request("POST","/api/v1/administration/users",body,true);assertThat(r.statusCode()).isEqualTo(201);assertThat(r.body()).doesNotContain(TEMPORARY,proof,"password_hash","passwordHash");
            var u=json.readValue(r.body(),UserAdministrationService.Account.class);assertThat(u.username()).isEqualTo(username);assertThat(u.forcePasswordChange()).isTrue();
            assertThat(encoder.matches(TEMPORARY,jdbc.queryForObject("SELECT password_hash FROM app_user WHERE id=?",String.class,u.id()))).isTrue();
            created.login(username,TEMPORARY);assertThat(code(created.request("GET","/api/v1/devices",null,true))).isEqualTo("PASSWORD_CHANGE_REQUIRED");
            assertThat(created.request("POST","/api/v1/session/change-password",Map.of("currentPassword",TEMPORARY,"newPassword",REPLACEMENT),true).statusCode()).isEqualTo(200);
            assertThat(created.request("GET","/api/v1/devices",null,true).statusCode()).isEqualTo(200);
            var audit=b.request("GET","/api/v1/administration/users/"+u.id()+"/audit",null,true);assertThat(audit.body()).contains("USER_CREATED","New fixture staff").doesNotContain(TEMPORARY,proof,"passwordHash");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_type='USER' AND aggregate_id=?",Integer.class,u.id())).isEqualTo(1);
        }
    }
    @Test void resetsPasswordClearsLockAndRevokesBothOldSessions()throws Exception{
        try(var b=admin();var one=new Browser();var two=new Browser();var newLogin=new Browser()){
            one.login(staffName,PASSWORD);two.login(staffName,PASSWORD);jdbc.update("UPDATE app_user SET failed_login_count=5,locked_until=? WHERE id=?",Timestamp.from(clock.instant().plusSeconds(900)),staffId);
            var body=common(b,staffId);body.put("temporaryPassword",TEMPORARY);
            assertThat(b.request("POST","/api/v1/administration/users/"+staffId+"/reset-password",body,true).statusCode()).isEqualTo(200);
            assertThat(one.request("GET","/api/v1/devices",null,true).statusCode()).isEqualTo(401);assertThat(two.request("GET","/api/v1/devices",null,true).statusCode()).isEqualTo(401);
            assertThat(newLogin.login(staffName,PASSWORD).statusCode()).isEqualTo(401);assertThat(newLogin.login(staffName,TEMPORARY).statusCode()).isEqualTo(200);
            assertThat(code(newLogin.request("GET","/api/v1/devices",null,true))).isEqualTo("PASSWORD_CHANGE_REQUIRED");assertThat(account(b,staffId).lockedUntil()).isNull();
        }
    }
    @Test void changesRolesDisablesAndReenablesWithoutKeepingOldSessions()throws Exception{
        try(var b=admin();var staff=new Browser();var retry=new Browser()){
            staff.login(staffName,PASSWORD);assertThat(update(b,staffId,true,List.of("REPORT_MANAGER")).statusCode()).isEqualTo(200);
            assertThat(staff.request("GET","/api/v1/devices",null,true).statusCode()).isEqualTo(401);
            staff.login(staffName,PASSWORD);assertThat(staff.request("GET","/api/v1/session",null,true).body()).contains("REPORT_MANAGER","reports.run");
            assertThat(update(b,staffId,false,List.of("VIEWER")).statusCode()).isEqualTo(200);assertThat(staff.request("GET","/api/v1/devices",null,true).statusCode()).isEqualTo(401);
            assertThat(retry.login(staffName,PASSWORD).statusCode()).isEqualTo(401);
            assertThat(update(b,staffId,true,List.of("VIEWER")).statusCode()).isEqualTo(200);assertThat(retry.login(staffName,PASSWORD).statusCode()).isEqualTo(200);
        }
    }
    @Test void enforcesVersionPresenceAndSingleUseSessionActionExpiryProofs()throws Exception{
        try(var b=admin();var second=admin()){
            var body=common(b,staffId);var proof=body.get("reauthenticationProof");body.remove("expectedVersion");assertThat(b.request("POST","/api/v1/administration/users/"+staffId+"/revoke-sessions",body,true).statusCode()).isEqualTo(422);
            body.put("expectedVersion",999);assertThat(code(b.request("POST","/api/v1/administration/users/"+staffId+"/revoke-sessions",body,true))).isEqualTo("VERSION_CONFLICT");
            body.put("expectedVersion",account(b,staffId).version());assertThat(code(second.request("POST","/api/v1/administration/users/"+staffId+"/revoke-sessions",body,true))).isEqualTo("REAUTHENTICATION_REQUIRED");
            assertThat(b.request("POST","/api/v1/administration/users/"+staffId+"/revoke-sessions",body,true).statusCode()).isEqualTo(200);body.put("expectedVersion",account(b,staffId).version());
            assertThat(code(b.request("POST","/api/v1/administration/users/"+staffId+"/revoke-sessions",body,true))).isEqualTo("REAUTHENTICATION_REQUIRED");
            body.put("reauthenticationProof",b.proof("other.action"));assertThat(code(b.request("POST","/api/v1/administration/users/"+staffId+"/revoke-sessions",body,true))).isEqualTo("REAUTHENTICATION_REQUIRED");
            body.put("reauthenticationProof",b.proof("users.manage"));clock.now.set(clock.instant().plusSeconds(301));assertThat(code(b.request("POST","/api/v1/administration/users/"+staffId+"/revoke-sessions",body,true))).isEqualTo("REAUTHENTICATION_REQUIRED");
            assertThat(proof).isNotNull();
        }
    }
    @Test void protectsSelfFromDisableDemotionResetAndCanRevokeOwnSessions()throws Exception{
        try(var b=admin()){
            assertThat(code(update(b,adminId,false,List.of("ADMINISTRATOR")))).isEqualTo("SELF_ACCOUNT_PROTECTED");
            assertThat(code(update(b,adminId,true,List.of("VIEWER")))).isEqualTo("SELF_ACCOUNT_PROTECTED");
            var body=common(b,adminId);body.put("temporaryPassword",TEMPORARY);assertThat(code(b.request("POST","/api/v1/administration/users/"+adminId+"/reset-password",body,true))).isEqualTo("SELF_ACCOUNT_PROTECTED");
            assertThat(b.request("POST","/api/v1/administration/users/"+adminId+"/revoke-sessions",common(b,adminId),true).statusCode()).isEqualTo(200);
            assertThat(b.request("GET","/api/v1/administration/users",null,true).statusCode()).isEqualTo(401);
        }
    }
    @Test void mutuallyDisablingAdminsSerializeAndRecheckCurrentAuthority()throws Exception{
        var secondId=seed("ADMINISTRATOR");try(var one=admin();var two=new Browser()){
            two.login(name(secondId),PASSWORD);var a=common(one,secondId);var b=common(two,adminId);
            a.putAll(Map.of("enabled",false,"roles",List.of("ADMINISTRATOR"),"displayName","Admin two"));b.putAll(Map.of("enabled",false,"roles",List.of("ADMINISTRATOR"),"displayName","Admin one"));
            var ready=new CountDownLatch(1);try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
                var first=pool.submit(()->{ready.await();return one.request("PUT","/api/v1/administration/users/"+secondId,a,true).statusCode();});
                var second=pool.submit(()->{ready.await();return two.request("PUT","/api/v1/administration/users/"+adminId,b,true).statusCode();});ready.countDown();
                assertThat(List.of(first.get(),second.get())).contains(200).allMatch(status->status==200||status==401||status==403);
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE id IN (?,?) AND enabled",Integer.class,adminId,secondId)).isEqualTo(1);
        }
    }
    @Test void auditOutboxFailureRollsBackAccountAndProofConsumption()throws Exception{
        try(var b=admin()){
            var body=common(b,staffId);var before=account(b,staffId);body.putAll(Map.of("enabled",false,"roles",List.of("VIEWER"),"displayName","Must roll back"));
            jdbc.execute("CREATE FUNCTION fail_user_outbox() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.aggregate_type='USER' THEN RAISE EXCEPTION 'fixture outbox failure'; END IF; RETURN NEW; END $$");jdbc.execute("CREATE TRIGGER fail_user_outbox BEFORE INSERT ON outbox_event FOR EACH ROW EXECUTE FUNCTION fail_user_outbox()");
            try{assertThat(b.request("PUT","/api/v1/administration/users/"+staffId,body,true).statusCode()).isEqualTo(500);}finally{jdbc.execute("DROP TRIGGER fail_user_outbox ON outbox_event");jdbc.execute("DROP FUNCTION fail_user_outbox()");}
            assertThat(account(b,staffId)).isEqualTo(before);assertThat(b.request("PUT","/api/v1/administration/users/"+staffId,body,true).statusCode()).isEqualTo(200);
        }
    }
    @Test void validatesInputsProtectsUniquenessAndBoundsListAndAuditCursors()throws Exception{
        try(var b=admin()){
            var body=new HashMap<String,Object>(Map.of("username",staffName.toUpperCase(Locale.ROOT),"displayName","Duplicate","roles",List.of("VIEWER"),"temporaryPassword",TEMPORARY,"reason","Test duplicate","reauthenticationProof",b.proof("users.manage")));
            assertThat(code(b.request("POST","/api/v1/administration/users",body,true))).isEqualTo("USERNAME_EXISTS");
            body.put("username","unique_"+UUID.randomUUID());body.put("roles",List.of());assertThat(b.request("POST","/api/v1/administration/users",body,true).statusCode()).isEqualTo(422);
            var update=common(b,staffId);update.putAll(Map.of("roles",List.of("VIEWER"),"displayName","Missing state"));assertThat(b.request("PUT","/api/v1/administration/users/"+staffId,update,true).statusCode()).isEqualTo(422);
            assertThat(b.request("GET","/api/v1/administration/users?limit=101",null,true).statusCode()).isEqualTo(422);
            var page=b.request("GET","/api/v1/administration/users?limit=1",null,true);var cursor=json.readTree(page.body()).path("nextCursor").asText();assertThat(cursor).isNotBlank();
            assertThat(b.request("GET","/api/v1/administration/users?limit=1&cursor="+cursor,null,true).statusCode()).isEqualTo(200);
            assertThat(b.request("GET","/api/v1/administration/users?q=changed&cursor="+cursor,null,true).statusCode()).isEqualTo(422);
            update(b,staffId,true,List.of("REPORT_MANAGER"));update(b,staffId,true,List.of("VIEWER"));
            var audit=b.request("GET","/api/v1/administration/users/"+staffId+"/audit?limit=1",null,true);var auditCursor=json.readTree(audit.body()).path("nextCursor").asText();
            var next=b.request("GET","/api/v1/administration/users/"+staffId+"/audit?limit=1&cursor="+auditCursor,null,true);assertThat(next.statusCode()).isEqualTo(200);assertThat(json.readTree(next.body()).path("items").get(0).path("id")).isNotEqualTo(json.readTree(audit.body()).path("items").get(0).path("id"));
            assertThat(b.request("GET","/api/v1/administration/users/"+adminId+"/audit?cursor="+auditCursor,null,true).statusCode()).isEqualTo(422);
        }
    }
    @Test void requestDebugStringsRedactSecrets(){
        assertThat(new UserAdministrationService.Create("x","x",TEMPORARY,Set.of(RoleCode.VIEWER),"why","secret-proof").toString()).doesNotContain(TEMPORARY,"secret-proof");
        assertThat(new UserAdministrationService.Reset(0,TEMPORARY,"why","secret-proof").toString()).doesNotContain(TEMPORARY,"secret-proof");
    }
    @TestConfiguration static class Config{@Bean @Primary MutableClock testClock(){return new MutableClock();}}
    static class MutableClock extends Clock{final AtomicReference<Instant> now=new AtomicReference<>(Instant.parse("2026-10-01T00:00:00Z"));public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now.get();}}
}
