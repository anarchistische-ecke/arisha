package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.identity.*;
import ru.vzljot.platform.readings.ReadingsService;
import ru.vzljot.platform.reporting.ExportModels.*;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false"})
@ActiveProfiles("dev")
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL", matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JobEventsIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="events_test_"+UUID.randomUUID().toString().replace("-", "");
    static final UUID DEVICE=UUID.fromString("50000000-0000-0000-0000-000000000001");
    @Autowired JdbcTemplate jdbc;
    @Autowired IdentityService identity;
    @Autowired PasswordEncoder encoder;
    @Autowired JobEvents events;
    @Autowired ReadingExportService exports;
    @Autowired ReadingsService readings;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;
    final HttpClient client=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    final ExecutorService readers=Executors.newVirtualThreadPerTaskExecutor();
    final List<IdentityService.LoginResult> accounts=new ArrayList<>();
    final List<Stream> streams=new ArrayList<>();
    String passwordHash;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }
    @BeforeAll void setup() { passwordHash=encoder.encode("Disposable-fixture-password"); }
    @AfterEach void release() throws Exception {
        accounts.forEach(account -> identity.logout(account.token()));
        for(var stream:streams) stream.close();
        await(() -> events.connectionCount()==0);
        accounts.clear(); streams.clear(); SecurityContextHolder.clearContext();
    }
    @AfterAll void cleanup() { readers.shutdownNow(); stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE"); }

    IdentityService.LoginResult account(String role) {
        var id=UUID.randomUUID();String name="sse-"+id;
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES(?,?,?, ?,false,now(),now(),now())",id,name,"Disposable stream viewer",passwordHash);
        if(role!=null) jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES(?,?,now())",id,role);
        var login=identity.login(name,"Disposable-fixture-password",null,null);accounts.add(login);return login;
    }
    Job create(IdentityService.LoginResult author) {
        var principal=author.user();
        var auth=UsernamePasswordAuthenticationToken.authenticated(principal,null,principal.permissions().stream().map(SimpleGrantedAuthority::new).toList());
        SecurityContextHolder.getContext().setAuthentication(auth);
        try {
            var end=readings.channels(DEVICE).availableEnd();
            return exports.create(DEVICE,new Request(end.minusSeconds(86400),end,List.of("T1"),"RAW_HOURLY","CSV"),UUID.randomUUID().toString(),principal);
        } finally { SecurityContextHolder.clearContext(); }
    }
    HttpRequest request(String path, String token) {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1"+path)).timeout(Duration.ofSeconds(10));
        if(token!=null) builder.header("Cookie","VZLJOT_SESSION="+token);
        return builder.build();
    }
    Stream open(IdentityService.LoginResult login,String scope) throws Exception {
        var response=client.send(request("/events?scope="+scope,login.token()),HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
        assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        var stream=new Stream(response.body());streams.add(stream);return stream;
    }
    void await(java.util.function.BooleanSupplier condition) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(!condition.getAsBoolean() && System.nanoTime()<deadline) Thread.sleep(50);
        assertThat(condition.getAsBoolean()).isTrue();
    }
    record Frame(String event,String data) {}
    class Stream implements AutoCloseable {
        final InputStream input; final BufferedReader reader;
        Stream(InputStream input) { this.input=input; this.reader=new BufferedReader(new InputStreamReader(input,java.nio.charset.StandardCharsets.UTF_8)); }
        Frame next() throws Exception {
            var future=readers.submit(() -> {
                String event="message",data="",line;
                while((line=reader.readLine())!=null) {
                    if(line.isEmpty() && !data.isEmpty()) return new Frame(event,data);
                    if(line.startsWith("event:")) event=line.substring(6).strip();
                    if(line.startsWith("data:")) data+=line.substring(5).stripLeading();
                }
                return null;
            });
            try { return future.get(8,TimeUnit.SECONDS); }
            catch(TimeoutException error) { input.close(); future.cancel(true); throw error; }
        }
        public void close() throws IOException { input.close(); }
    }

    @Test void guardsAdmissionAndNeverAcceptsTokensInQueryParameters() throws Exception {
        assertThat(client.send(request("/events",null),HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        var viewer=account("VIEWER");
        assertThat(client.send(request("/events?token="+viewer.token(),null),HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        assertThat(client.send(request("/events?scope=invalid",viewer.token()),HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(422);
        var noRead=account(null);
        assertThat(client.send(request("/events",noRead.token()),HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        jdbc.update("UPDATE app_user SET force_password_change=true WHERE id=?",viewer.user().userId());
        assertThat(client.send(request("/events",viewer.token()),HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
    }

    @Test void scopesHintsAndRefetchesCommittedStateOnReconnect() throws Exception {
        var author=account("DEVICE_MANAGER"); var viewer=account("VIEWER");
        var mine=open(viewer,"mine");
        var initial=json.readTree(mine.next().data());
        assertThat(initial.get("resync").asBoolean()).isTrue();
        assertThat(initial.get("jobId")==null || initial.get("jobId").isNull()).isTrue();
        var all=open(viewer,"all"); all.next();
        var job=create(author);
        var frame=all.next();assertThat(frame.event()).isEqualTo("jobs-changed");
        var hint=json.readTree(frame.data());
        assertThat(hint.get("jobId").asString()).isEqualTo(job.id().toString());
        assertThat(hint.get("scope").asString()).isEqualTo("all");
        assertThat(frame.data()).doesNotContain("parameters","sourceSnapshot","password","filename",author.user().username());
        assertThat(jdbc.queryForList("SELECT revision FROM reading_export_signal WHERE scope_key=?",Long.class,viewer.user().userId().toString())).isEmpty();
        var reconnect=client.send(HttpRequest.newBuilder(request("/events?scope=all",viewer.token()).uri()).header("Cookie","VZLJOT_SESSION="+viewer.token()).header("Last-Event-ID","untrusted-old-id").build(),HttpResponse.BodyHandlers.ofInputStream());
        var resumed=new Stream(reconnect.body());streams.add(resumed);
        assertThat(json.readTree(resumed.next().data()).get("resync").asBoolean()).isTrue();
        var state=client.send(request("/jobs/"+job.id(),viewer.token()),HttpResponse.BodyHandlers.ofString());
        assertThat(json.readTree(state.body()).get("state").asString()).isEqualTo("QUEUED");
    }

    @ParameterizedTest @ValueSource(strings={"logout","disabled","idle","absolute","roles","password"})
    void rechecksRevocationAndExpiryWithoutKeepingIdleSessionsAlive(String reason) throws Exception {
        var viewer=account("VIEWER");var stream=open(viewer,"mine");stream.next();
        var sessionId=viewer.user().sessionId();
        var idle=jdbc.queryForObject("SELECT idle_expires_at FROM application_session WHERE id=?",java.sql.Timestamp.class,sessionId);
        assertThat(identity.currentSession(sessionId)).isPresent();
        assertThat(jdbc.queryForObject("SELECT idle_expires_at FROM application_session WHERE id=?",java.sql.Timestamp.class,sessionId)).isEqualTo(idle);
        switch(reason) {
            case "logout" -> identity.logout(viewer.token());
            case "disabled" -> jdbc.update("UPDATE app_user SET enabled=false WHERE id=?",viewer.user().userId());
            case "idle" -> jdbc.update("UPDATE application_session SET idle_expires_at=now()-interval '1 second' WHERE id=?",sessionId);
            case "absolute" -> jdbc.update("UPDATE application_session SET absolute_expires_at=now()-interval '1 second' WHERE id=?",sessionId);
            case "roles" -> jdbc.update("DELETE FROM user_role WHERE user_id=?",viewer.user().userId());
            case "password" -> jdbc.update("UPDATE app_user SET force_password_change=true WHERE id=?",viewer.user().userId());
        }
        var revoked=stream.next();assertThat(revoked.event()).isEqualTo("access-revoked");
        assertThat(json.readTree(revoked.data()).get("code").asString()).isEqualTo(reason.equals("roles")?"ACCESS_DENIED":reason.equals("password")?"PASSWORD_CHANGE_REQUIRED":"AUTHENTICATION_REQUIRED");
        assertThat(stream.next()).isNull();
        assertThat(client.send(request("/events",viewer.token()),HttpResponse.BodyHandlers.ofString()).statusCode()).isIn(401,403);
    }

    @Test void boundsPerSessionConnectionsAndReleasesThemAfterLogout() throws Exception {
        var viewer=account("VIEWER");
        for(int i=0;i<4;i++) open(viewer,"mine").next();
        var denied=client.send(request("/events",viewer.token()),HttpResponse.BodyHandlers.ofString());
        assertThat(denied.statusCode()).isEqualTo(429);
        identity.logout(viewer.token());
        for(var stream:streams) assertThat(stream.next().event()).isEqualTo("access-revoked");
        await(() -> events.connectionCount()==0);
    }

    @Test void twentyFiveConcurrentSessionsReceiveCommittedInvalidations() throws Exception {
        var author=account("DEVICE_MANAGER");
        for(int i=0;i<25;i++) open(account("VIEWER"),"all").next();
        long started=System.nanoTime();var job=create(author);
        for(var stream:streams) assertThat(json.readTree(stream.next().data()).get("jobId").asString()).isEqualTo(job.id().toString());
        long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
        assertThat(elapsed).isLessThan(8000);
        System.out.println("25-session SSE invalidation elapsed_ms="+elapsed);
    }
}
